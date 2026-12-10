package de.fabio.hg6puls;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import androidx.core.app.NotificationCompat;
import androidx.wear.ongoing.OngoingActivity;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Liest den Puls der Uhr und sendet ihn wie ein Bluetooth-Brustgurt (Heart Rate Service 0x180D).
 * Läuft als Vordergrunddienst mit Wake-Lock, damit die Uhr ihn nicht in den Standby schickt.
 */
public class PulseService extends Service implements SensorEventListener {
    static final UUID HR_SERVICE = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
    static final UUID HR_MEASUREMENT = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
    static final UUID BODY_LOCATION = UUID.fromString("00002a38-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    // Fernsteuerung: Uhr meldet Tasten (CMD, Notify), Handy schickt den Tacho-Zustand (STATE, Write)
    static final UUID REMOTE_SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    static final UUID REMOTE_CMD = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    static final UUID REMOTE_STATE = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb");
    static final String CHANNEL = "puls";
    static final String ACTION_STOP = "de.fabio.hg6puls.STOP";
    static final int NOTE_ID = 1;
    static final long SEND_MS = 1000;          // einmal pro Sekunde senden, wie ein Brustgurt
    static final long SENSOR_QUIET_MS = 20000; // so lange ohne Sensorwert: Sensor neu anmelden
    static final long STALE_MS = 60000;        // älter als das: Wert nicht mehr senden

    // Zustand für die Anzeige in der App
    static volatile boolean running = false;
    static volatile int bpm = 0;
    static volatile long bpmAt = 0;
    static volatile boolean contact = true;
    static volatile int links = 0, listeners = 0;
    static volatile String state = "";
    static final ArrayDeque<String> log = new ArrayDeque<>();

    // Fernsteuerung: Zustand vom Handy, vom Tacho-Bildschirm gelesen
    static volatile boolean remotePhone = false, remoteRunning = false, remoteTreadmill = false;
    static volatile int remoteSpeed = 0, remoteTarget = 0, remoteMax = 600;
    private static PulseService self;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SensorManager sensors;
    private Sensor hrSensor;
    private volatile long sensorAt = 0;
    private PowerManager.WakeLock wake;
    private BluetoothManager bm;
    private BluetoothGattServer server;
    private BluetoothGattCharacteristic hrChar;
    private BluetoothLeAdvertiser advertiser;
    private boolean advertising = false, withName = true, receiverOn = false;
    private String problem = null;
    private final Set<BluetoothDevice> connected = new HashSet<>();
    private final Set<BluetoothDevice> subscribed = new HashSet<>();
    private BluetoothGattCharacteristic cmdChar;         // Tasten der Uhr -> Handy
    private BluetoothGattService remoteSvc;
    private final Set<BluetoothDevice> cmdSubs = new HashSet<>();   // Handys, die auf Tasten hören
    private int cmdSeq = 0;

    static void note(String msg) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(new Date()) + " " + msg;
        synchronized (log) {
            log.addFirst(line);
            while (log.size() > 80) log.removeLast();
        }
        Log.i("HG6Puls", msg);
    }

    static List<String> lines(int n) {
        List<String> out = new ArrayList<>();
        synchronized (log) {
            for (String l : log) {
                if (out.size() >= n) break;
                out.add(l);
            }
        }
        return out;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (WatchMode.combined(this) || CombinedPulseService.serviceAlive) { stopSelf(); return START_NOT_STICKY; }
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        try {
            goForeground();
        } catch (RuntimeException e) {
            note("Start nicht möglich: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        self = this;
        problem = null;
        note(intent == null ? "Vom System neu gestartet" : "Gestartet");
        PowerManager pm = getSystemService(PowerManager.class);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hg6puls:senden");
        wake.acquire(4 * 60 * 60 * 1000L);
        IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(btState, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(btState, f);
        receiverOn = true;
        startSensor();
        startBle();
        handler.post(tick);
        return START_STICKY;
    }

    // Bildschirm, zu dem die laufende Aktivität zurückführt (Puls oder Tacho)
    static volatile Class<?> screen = MainActivity.class;

    /** Vom gerade sichtbaren Bildschirm aufgerufen, damit die laufende Aktivität dorthin zurückführt. */
    static void showing(Class<?> s) {
        if (screen == s) return;
        screen = s;
        PulseService svc = self;
        if (svc != null) svc.handler.post(svc::refreshNotification);
    }

    private Notification buildNotification() {
        Class<?> target = screen;
        Intent back = new Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Wie vom Startbildschirm: holt die laufende App nach vorn, ohne sie neu aufzubauen
        if (target == MainActivity.class) back.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PendingIntent open = PendingIntent.getActivity(this, 0, back,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PulseService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_heart)
                .setContentTitle("HG6 Puls")
                .setContentText("Sendet deinen Puls")
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .setContentIntent(open)
                .addAction(0, "Stopp", stop);
        // Laufende Aktivität (ab Wear OS 5): hält die App während des Trainings sichtbar, statt nach
        // einer Weile zum Ziffernblatt zu wechseln. Auf dem Ziffernblatt erscheint ein Herz, das zurückführt.
        try {
            new OngoingActivity.Builder(getApplicationContext(), NOTE_ID, b)
                    .setStaticIcon(R.drawable.ic_heart)
                    .setTouchIntent(open)
                    .build()
                    .apply(getApplicationContext());
        } catch (RuntimeException e) {
            note("Laufende Aktivität nicht möglich: " + e.getMessage());
        }
        return b.build();
    }

    private void refreshNotification() {
        if (!running) return;
        try {
            getSystemService(NotificationManager.class).notify(NOTE_ID, buildNotification());
        } catch (RuntimeException e) {
            note("Hinweis aktualisieren fehlgeschlagen: " + e.getMessage());
        }
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Puls senden", NotificationManager.IMPORTANCE_LOW));
        Notification n = buildNotification();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (Build.VERSION.SDK_INT >= 34) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH;
        try {
            startForeground(NOTE_ID, n, type);
        } catch (RuntimeException e) {
            note("Vordergrund mit Pulssensor-Typ abgelehnt: " + e.getMessage());
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        }
    }

    // ---------- Pulssensor ----------

    private void startSensor() {
        sensors = getSystemService(SensorManager.class);
        hrSensor = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE);
        if (hrSensor == null) {
            problem = "Kein Pulssensor gefunden";
            note(problem);
            return;
        }
        listen();
    }

    private void listen() {
        boolean ok = sensors.registerListener(this, hrSensor, SensorManager.SENSOR_DELAY_FASTEST, 0);
        sensorAt = SystemClock.elapsedRealtime();
        if (!ok) {
            problem = "Pulssensor gesperrt. Berechtigung prüfen.";
            note(problem);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        sensorAt = SystemClock.elapsedRealtime();
        int v = Math.round(e.values[0]);
        boolean touch = e.accuracy != SensorManager.SENSOR_STATUS_NO_CONTACT && v > 0;
        if (touch != contact) note(touch ? "Hautkontakt wieder da" : "Kein Hautkontakt");
        contact = touch;
        if (!touch) return;
        if (bpm == 0) note("Erster Pulswert " + v);
        bpm = v;
        bpmAt = System.currentTimeMillis();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---------- Bluetooth: Pulsgurt nach Standard ----------

    private void startBle() {
        if (!WatchMode.restoreStandardName(this)) { problem = "Uhrname nicht wiederhergestellt"; note(problem); return; }
        bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            problem = "Bluetooth ist aus";
            note(problem);
            return;
        }
        try {
            server = bm.openGattServer(this, gattCallback);
            if (server == null) {
                problem = "Bluetooth-Dienst nicht verfügbar";
                note(problem);
                return;
            }
            BluetoothGattService svc = new BluetoothGattService(HR_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            hrChar = new BluetoothGattCharacteristic(HR_MEASUREMENT, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            hrChar.addDescriptor(new BluetoothGattDescriptor(CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
            BluetoothGattCharacteristic location = new BluetoothGattCharacteristic(BODY_LOCATION,
                    BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ);
            svc.addCharacteristic(hrChar);
            svc.addCharacteristic(location);
            // Fernsteuerdienst, wird nach dem Pulsdienst hinzugefügt (ein Dienst zur Zeit)
            cmdChar = new BluetoothGattCharacteristic(REMOTE_CMD,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            cmdChar.addDescriptor(new BluetoothGattDescriptor(CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
            BluetoothGattCharacteristic stateChar = new BluetoothGattCharacteristic(REMOTE_STATE,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            remoteSvc = new BluetoothGattService(REMOTE_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            remoteSvc.addCharacteristic(cmdChar);
            remoteSvc.addCharacteristic(stateChar);
            advertiser = adapter.getBluetoothLeAdvertiser();
            server.addService(svc);              // weiter in onServiceAdded
        } catch (SecurityException e) {
            problem = "Bluetooth-Berechtigung fehlt";
            note(problem + ": " + e.getMessage());
        }
    }

    private void advertise() {
        if (advertiser == null || advertising) return;
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(new ParcelUuid(HR_SERVICE))
                .build();
        AdvertiseData scan = new AdvertiseData.Builder().setIncludeDeviceName(withName).build();
        try {
            advertiser.startAdvertising(settings, data, scan, advCallback);
        } catch (RuntimeException e) {
            note("Sichtbar werden nicht möglich: " + e.getMessage());
        }
    }

    private void restartAdvertising() {
        try {
            if (advertiser != null) advertiser.stopAdvertising(advCallback);
        } catch (RuntimeException e) {
            // Bluetooth gerade aus
        }
        advertising = false;
        handler.postDelayed(this::advertise, 300);
    }

    private boolean seen = false;
    private final AdvertiseCallback advCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            advertising = true;
            if (!seen) note("Sichtbar als Pulsgurt");
            seen = true;
        }

        @Override
        public void onStartFailure(int errorCode) {
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                advertising = true;
                return;
            }
            advertising = false;
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE && withName) {
                withName = false;              // Name der Uhr zu lang: ohne Namen werben
                note("Name zu lang, werbe ohne Namen");
                handler.post(PulseService.this::advertise);
                return;
            }
            note("Sichtbar werden fehlgeschlagen (Code " + errorCode + ")");
            handler.postDelayed(PulseService.this::advertise, 5000);
        }
    };

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            handler.post(() -> {
                if (HR_SERVICE.equals(service.getUuid())) {
                    note(status == BluetoothGatt.GATT_SUCCESS ? "Pulsdienst bereit" : "Pulsdienst fehlgeschlagen (" + status + ")");
                    BluetoothGattServer s = server;
                    if (s != null && remoteSvc != null) {
                        try { s.addService(remoteSvc); return; } catch (SecurityException e) { /* dann ohne Fernsteuerung */ }
                    }
                    advertise();
                } else {                                   // Fernsteuerdienst fertig
                    advertise();
                }
            });
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            handler.post(() -> {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    synchronized (subscribed) { connected.add(device); }
                    note("Verbunden (" + device.getAddress() + ")");
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    synchronized (subscribed) {
                        connected.remove(device);
                        subscribed.remove(device);
                        cmdSubs.remove(device);
                        remotePhone = !cmdSubs.isEmpty();
                    }
                    note("Getrennt (" + device.getAddress() + ", Status " + status + ")");
                    restartAdvertising();
                }
            });
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId, BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            if (CCCD.equals(descriptor.getUuid())) {
                boolean on = value != null && value.length > 0 && (value[0] & 1) != 0;
                boolean cmd = descriptor.getCharacteristic() != null
                        && REMOTE_CMD.equals(descriptor.getCharacteristic().getUuid());
                synchronized (subscribed) {
                    Set<BluetoothDevice> set = cmd ? cmdSubs : subscribed;
                    if (on) set.add(device); else set.remove(device);
                    if (cmd) remotePhone = !cmdSubs.isEmpty();
                }
                handler.post(() -> note((cmd ? "Fernsteuerung: Handy " : "Puls: Empfänger ")
                        + (on ? "hört zu" : "hört nicht mehr zu")));
            }
            if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null);
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            handler.post(() -> note("Paketgröße " + mtu));
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattDescriptor descriptor) {
            boolean on;
            synchronized (subscribed) { on = subscribed.contains(device); }
            respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0,
                    on ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattCharacteristic c) {
            handler.post(() -> note("Leseanfrage " + c.getUuid().toString().substring(4, 8)));
            if (BODY_LOCATION.equals(c.getUuid())) respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, new byte[]{2});   // Handgelenk
            else respond(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, 0, null);
        }

        // Tacho-Zustand vom Handy: [Flags, Tempo, Ziel, Höchsttempo] je 0,01 km/h
        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic c,
                                                 boolean prep, boolean responseNeeded, int offset, byte[] value) {
            if (REMOTE_STATE.equals(c.getUuid()) && value != null && value.length >= 7) {
                int flags = value[0] & 0xff;
                remoteRunning = (flags & 1) != 0;
                remoteTreadmill = (flags & 2) != 0;
                remoteSpeed = u16(value, 1);
                remoteTarget = u16(value, 3);
                remoteMax = u16(value, 5);
            }
            if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null);
        }
    };

    private static int u16(byte[] v, int i) {
        return (v[i] & 0xff) | ((v[i + 1] & 0xff) << 8);
    }

    // Taste von der Uhr an das/die hörenden Handys senden
    static void sendCommand(int cmd) {
        PulseService s = self;
        if (s != null) s.notifyCmd(cmd);
    }

    private void notifyCmd(int cmd) {
        BluetoothGattServer s = server;
        BluetoothGattCharacteristic c = cmdChar;
        if (s == null || c == null) return;
        byte[] data = new byte[]{(byte) (++cmdSeq & 0xff), (byte) cmd};
        List<BluetoothDevice> targets;
        synchronized (subscribed) { targets = new ArrayList<>(cmdSubs); }
        for (BluetoothDevice d : targets) {
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    s.notifyCharacteristicChanged(d, c, false, data);
                } else {
                    c.setValue(data);
                    s.notifyCharacteristicChanged(d, c, false);
                }
            } catch (RuntimeException e) {
                note("Taste senden fehlgeschlagen: " + e.getMessage());
            }
        }
    }

    private void respond(BluetoothDevice device, int requestId, int status, int offset, byte[] value) {
        try {
            BluetoothGattServer s = server;
            if (s != null) s.sendResponse(device, requestId, status, offset, value);
        } catch (SecurityException e) {
            note("Antwort nicht erlaubt: " + e.getMessage());
        }
    }

    // Pulswert senden: Flags (Kontakt erkannt bzw. nicht), dann 8 oder 16 Bit
    private void send(int value, boolean touch) {
        BluetoothGattServer s = server;
        BluetoothGattCharacteristic c = hrChar;
        if (s == null || c == null) return;
        byte flags = (byte) (touch ? 0x06 : 0x04);
        byte[] data = value < 256
                ? new byte[]{flags, (byte) value}
                : new byte[]{(byte) (flags | 1), (byte) (value & 0xff), (byte) (value >> 8)};
        List<BluetoothDevice> targets;
        synchronized (subscribed) { targets = new ArrayList<>(subscribed); }
        for (BluetoothDevice d : targets) {
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    s.notifyCharacteristicChanged(d, c, false, data);
                } else {
                    c.setValue(data);
                    s.notifyCharacteristicChanged(d, c, false);
                }
            } catch (RuntimeException e) {
                note("Senden fehlgeschlagen: " + e.getMessage());
            }
        }
    }

    private void closeBle() {
        try {
            if (advertiser != null) advertiser.stopAdvertising(advCallback);
        } catch (RuntimeException e) {
            // Bluetooth schon aus
        }
        try {
            BluetoothGattServer s = server;
            if (s != null) {
                List<BluetoothDevice> all;
                synchronized (subscribed) { all = new ArrayList<>(connected); }
                for (BluetoothDevice d : all) s.cancelConnection(d);
                s.close();
            }
        } catch (RuntimeException e) {
            // Bluetooth schon aus
        }
        server = null;
        hrChar = null;
        advertiser = null;
        advertising = false;
        synchronized (subscribed) {
            connected.clear();
            subscribed.clear();
            cmdSubs.clear();
            remotePhone = false;
        }
        cmdChar = null;
        remoteSvc = null;
    }

    // Bluetooth am Uhr-Handy-Paar aus- und wieder eingeschaltet: Dienst neu aufbauen
    private final BroadcastReceiver btState = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
            if (s == BluetoothAdapter.STATE_OFF) {
                note("Bluetooth aus");
                closeBle();
                problem = "Bluetooth ist aus";
            } else if (s == BluetoothAdapter.STATE_ON) {
                note("Bluetooth wieder an");
                problem = null;
                closeBle();
                startBle();
            }
        }
    };

    // ---------- Takt: jede Sekunde senden und Zustand aktualisieren ----------

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (hrSensor != null && now - sensorAt > SENSOR_QUIET_MS) {
                sensors.unregisterListener(PulseService.this);
                listen();
                note("Pulssensor still, neu angemeldet");
            }
            boolean fresh = bpm > 0 && System.currentTimeMillis() - bpmAt < STALE_MS;
            if (!contact) send(0, false);             // Verbindung halten, Empfänger sieht „kein Kontakt“
            else if (fresh) send(bpm, true);
            int n, m;
            synchronized (subscribed) {
                n = connected.size();
                m = subscribed.size();
            }
            links = n;
            listeners = m;
            state = problem != null ? problem
                    : !contact ? "Kein Hautkontakt"
                    : m > 0 ? "Sendet an " + m + (m == 1 ? " Gerät" : " Geräte")
                    : n > 0 ? "Verbunden, wartet"
                    : advertising ? "Bereit. In der Laufband-App aufs Herz tippen."
                    : "Starte …";
            handler.postDelayed(this, SEND_MS);
        }
    };

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (sensors != null) sensors.unregisterListener(this);
        if (receiverOn) {
            unregisterReceiver(btState);
            receiverOn = false;
        }
        closeBle();
        if (wake != null && wake.isHeld()) wake.release();
        if (self == this) self = null;
        bpm = 0;
        links = listeners = 0;
        remotePhone = remoteRunning = remoteTreadmill = false;
        state = "Gestoppt";
        note("Gestoppt");
        super.onDestroy();
    }
}
