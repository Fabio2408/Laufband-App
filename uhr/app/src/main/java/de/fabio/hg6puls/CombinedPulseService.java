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
import android.bluetooth.le.AdvertisingSet;
import android.bluetooth.le.AdvertisingSetCallback;
import android.bluetooth.le.AdvertisingSetParameters;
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
import java.util.Arrays;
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
public class CombinedPulseService extends Service implements SensorEventListener {
    static final UUID HR_SERVICE = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
    static final UUID HR_MEASUREMENT = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
    static final UUID BODY_LOCATION = UUID.fromString("00002a38-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    // Fernsteuerung: Uhr meldet Tasten (CMD, Notify), Handy schickt den Tacho-Zustand (STATE, Write)
    static final UUID REMOTE_SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    static final UUID REMOTE_CMD = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    static final UUID REMOTE_STATE = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb");
    static final String CHANNEL = "puls";
    static final String ACTION_STOP = "de.fabio.hg6puls.COMBINED_STOP";
    static final String ACTION_PULSE_OFF = "de.fabio.hg6puls.PULSE_OFF";
    static final String ACTION_AS20_ON = "de.fabio.hg6puls.AS20_ON";
    static final String ACTION_AS20_OFF = "de.fabio.hg6puls.AS20_OFF";
    static final String ACTION_AS20_SWITCH = "de.fabio.hg6puls.AS20_SWITCH";
    static final String AS20_NAME = "AS20Remote_PAIR";
    static final int NOTE_ID = 1;
    static final long SEND_MS = 1000;          // einmal pro Sekunde senden, wie ein Brustgurt
    static final long SENSOR_QUIET_MS = 20000; // so lange ohne Sensorwert: Sensor neu anmelden
    static final long STALE_MS = 60000;        // älter als das: Wert nicht mehr senden

    // Zustand für die Anzeige in der App
    static volatile boolean running = false; // Puls aktiv, nicht Lebensdauer des GATT-Servers
    static volatile boolean serviceAlive = false, as20Enabled = false, as20Gehen = false;
    static volatile boolean as20Advertising = false;
    static volatile int as20Listeners = 0;
    static volatile String as20State = "Gestoppt", as20Last = "–";
    private static final ArrayDeque<String> as20Log = new ArrayDeque<>();
    static volatile int bpm = 0;
    static volatile long bpmAt = 0;
    static volatile boolean contact = true;
    static volatile int links = 0, listeners = 0;
    static volatile String state = "";
    static final ArrayDeque<String> log = new ArrayDeque<>();

    // Fernsteuerung: Zustand vom Handy, vom Tacho-Bildschirm gelesen
    static volatile boolean remotePhone = false, remoteRunning = false, remoteTreadmill = false;
    static volatile int remoteSpeed = 0, remoteTarget = 0, remoteMax = 600;
    private static CombinedPulseService self;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SensorManager sensors;
    private Sensor hrSensor;
    private volatile long sensorAt = 0;
    private PowerManager.WakeLock wake;
    private BluetoothManager bm;
    private BluetoothGattServer server;
    private BluetoothGattCharacteristic hrChar;
    private BluetoothLeAdvertiser advertiser;
    private boolean advertising = false, withName = true, receiverOn = false, gattReady = false;
    private AdvertiseCallback pulseAdv;
    private AdvertisingSetCallback as20Adv;
    private BluetoothAdapter adapter;
    private String previousName;
    private int bleGeneration = 0;
    private final Set<BluetoothDevice> as20Subs = new HashSet<>(), aeSubs = new HashSet<>();
    private BluetoothGattCharacteristic as20Char;
    private final ArrayDeque<BluetoothGattService> serviceQueue = new ArrayDeque<>();
    private final ArrayDeque<PendingNotify> notifyQueue = new ArrayDeque<>();
    private PendingNotify inFlight;
    private static final class PendingNotify {
        final BluetoothDevice device;
        final BluetoothGattCharacteristic characteristic;
        final byte[] data;
        PendingNotify(BluetoothDevice d, BluetoothGattCharacteristic c, byte[] v) {
            device=d; characteristic=c; data=v.clone();
        }
    }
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

    static void as20Note(String msg) {
        note("AS20: "+msg);
        synchronized(as20Log) {
            as20Log.addFirst(new SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(new Date())+" "+msg);
            while(as20Log.size()>60) as20Log.removeLast();
        }
    }
    static List<String> as20Lines() {
        synchronized(as20Log) { return new ArrayList<>(as20Log); }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!WatchMode.combined(this) || PulseService.running) { stopSelf(); return START_NOT_STICKY; }
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_AS20_SWITCH.equals(action)) {
            if (serviceAlive && as20Enabled) switchAs20();
            return as20Enabled ? START_NOT_STICKY : START_STICKY;
        }
        if (ACTION_PULSE_OFF.equals(action) || ACTION_AS20_OFF.equals(action)) {
            if (!serviceAlive) { stopSelf(); return START_NOT_STICKY; }
            if (ACTION_PULSE_OFF.equals(action)) {
                running = false;
                stopSensor();
                stopPulseAdvertising();
                notifyQueue.removeIf(n -> HR_MEASUREMENT.equals(n.characteristic.getUuid()) || REMOTE_CMD.equals(n.characteristic.getUuid()));
                note("Puls pausiert");
            } else {
                as20Enabled = false;
                stopAs20Advertising();
                notifyQueue.removeIf(n -> As20Profile.STATUS.equals(n.characteristic.getUuid()));
                as20State = "Pausiert";
                as20Note("Simulation pausiert; bestehende Verbindungen bleiben, solange Puls läuft");
            }
            if (!running && !as20Enabled) {
                stopSelf();
                return START_NOT_STICKY;
            }
            goForeground();
            return as20Enabled ? START_NOT_STICKY : START_STICKY;
        }

        boolean wantAs20 = ACTION_AS20_ON.equals(action);
        boolean startPulse = !wantAs20 && !running;
        boolean startAs20 = wantAs20 && !as20Enabled;
        if (wantAs20) as20Enabled = true; else running = true;
        try {
            goForeground();
        } catch (RuntimeException e) {
            note("Start nicht möglich: " + e.getMessage());
            as20State = "Dienststart fehlgeschlagen";
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!serviceAlive) {
            serviceAlive = true;
            self = this;
            problem = null;
            as20Gehen = false;
            as20Last = "–";
            PowerManager pm = getSystemService(PowerManager.class);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hg6puls:senden");
            wake.acquire(4 * 60 * 60 * 1000L);
            IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(btState, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(btState, f);
            receiverOn = true;
            if (startPulse) startSensor();
            startBle();
            handler.post(tick);
        } else {
            if (startPulse) startSensor();
            syncAdvertising();
        }
        if (startAs20) {
            as20Note("Simulation aktiv");
            refreshAs20State();
            // Existing subscribers are retained when toggling in the shared service.
            if (as20Listeners > 0) sendAs20Current();
        }
        // Do not automatically replay experimental AS20 traffic after process death.
        return as20Enabled ? START_NOT_STICKY : START_STICKY;
    }

    // Bildschirm, zu dem die laufende Aktivität zurückführt (Puls oder Tacho)
    static volatile Class<?> screen = MainActivity.class;

    /** Vom gerade sichtbaren Bildschirm aufgerufen, damit die laufende Aktivität dorthin zurückführt. */
    static void showing(Class<?> s) {
        if (screen == s) return;
        screen = s;
        CombinedPulseService svc = self;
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
                new Intent(this, CombinedPulseService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_heart)
                .setContentTitle("HG6 Puls")
                .setContentText(running && as20Enabled ? "Puls + AS20 aktiv" : as20Enabled ? "AS20 aktiv" : "Sendet deinen Puls")
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .setContentIntent(open)
                .addAction(0, "Alles stoppen", stop);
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
        if (!serviceAlive) return;
        try {
            getSystemService(NotificationManager.class).notify(NOTE_ID, buildNotification());
        } catch (RuntimeException e) {
            note("Hinweis aktualisieren fehlgeschlagen: " + e.getMessage());
        }
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Puls und AS20", NotificationManager.IMPORTANCE_LOW));
        Notification n = buildNotification();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (running && Build.VERSION.SDK_INT >= 34) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH;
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
        try { listen(); }
        catch (RuntimeException e) { problem = "Pulssensor: "+e.getMessage(); hrSensor = null; note(problem); }
    }

    private void stopSensor() {
        if(sensors!=null) sensors.unregisterListener(this);
        hrSensor=null;
        bpm=0; bpmAt=0; contact=true;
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
        if(!running) return;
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

    private boolean ensureName() {
        if(adapter == null) return false;
        String name = adapter.getName();
        if(AS20_NAME.equals(name)) return true;
        if(name == null) return false;
        if(previousName == null) {
            previousName = name;
            getSharedPreferences("sharedBle", MODE_PRIVATE).edit().putString("previousName", name).commit();
        }
        boolean ok = adapter.setName(AS20_NAME);
        if(!ok) as20Note("Bluetooth-Name konnte nicht geändert werden");
        return ok;
    }

    private void startBle() {
        bm = getSystemService(BluetoothManager.class);
        adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            problem = "Bluetooth ist aus";
            as20State = problem;
            note(problem);
            return;
        }
        try {
            if(previousName == null) previousName = getSharedPreferences("sharedBle", MODE_PRIVATE).getString("previousName", null);
            if(previousName == null && AS20_NAME.equals(adapter.getName())) previousName = MainActivity.ORIGINAL_NAME;
            // Recover an interrupted session without losing the original name.
            if(previousName != null && !AS20_NAME.equals(adapter.getName())) {
                previousName = adapter.getName();
                getSharedPreferences("sharedBle", MODE_PRIVATE).edit().putString("previousName", previousName).commit();
            }
            ensureName();
            int gen = ++bleGeneration;
            server = bm.openGattServer(this, makeGattCallback(gen));
            if (server == null) { bleError("Bluetooth-Dienst nicht verfügbar"); return; }
            advertiser = adapter.getBluetoothLeAdvertiser();
            gattReady=false;
            serviceQueue.clear();
            // Register AS20 services first and in the captured order, then HR + phone relay.
            serviceQueue.add(As20Profile.deviceInformation());
            BluetoothGattService as20 = As20Profile.channel(As20Profile.SERVICE, As20Profile.WRITE, As20Profile.STATUS);
            as20Char=as20.getCharacteristic(As20Profile.STATUS);
            serviceQueue.add(as20);
            serviceQueue.add(As20Profile.channel(As20Profile.AE_SERVICE, As20Profile.AE_WRITE, As20Profile.AE_NOTIFY));
            BluetoothGattService svc = new BluetoothGattService(HR_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            hrChar = As20Profile.notifyCharacteristic(HR_MEASUREMENT);
            svc.addCharacteristic(hrChar);
            svc.addCharacteristic(new BluetoothGattCharacteristic(BODY_LOCATION, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
            serviceQueue.add(svc);
            cmdChar = As20Profile.notifyCharacteristic(REMOTE_CMD);
            BluetoothGattCharacteristic stateChar = new BluetoothGattCharacteristic(REMOTE_STATE,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            remoteSvc = new BluetoothGattService(REMOTE_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            remoteSvc.addCharacteristic(cmdChar);
            remoteSvc.addCharacteristic(stateChar);
            serviceQueue.add(remoteSvc);
            addNextService();
        } catch (RuntimeException e) { bleError("Bluetooth-Start: "+e.getMessage()); }
    }

    private void bleError(String message) {
        problem=message;
        as20State=message;
        as20Note(message);
    }

    private void addNextService() {
        if(server==null) return;
        BluetoothGattService next=serviceQueue.pollFirst();
        if(next==null) {
            gattReady=true;
            note("Gemeinsamer GATT-Server bereit");
            syncAdvertising();
            return;
        }
        try { if(!server.addService(next)) bleError("Dienst nicht registriert: "+As20Profile.shortId(next.getUuid())); }
        catch(RuntimeException e) { bleError("Dienst: "+e.getMessage()); }
    }

    private void syncAdvertising() {
        if(!serviceAlive || !gattReady || advertiser==null) return;
        // Exact captured AS20 payload, plus a separate advertisement for the existing HR client.
        if(as20Enabled) advertiseAs20(20);
        if(running) advertise();
    }

    private void advertise() {
        if (!serviceAlive || !running || !gattReady || advertiser == null || pulseAdv != null) return;
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true).setTimeout(0).build();
        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false).setIncludeTxPowerLevel(false)
                .addServiceUuid(new ParcelUuid(HR_SERVICE)).build();
        AdvertiseData scan = new AdvertiseData.Builder().setIncludeDeviceName(withName).build();
        final BluetoothLeAdvertiser source=advertiser;
        pulseAdv=new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                handler.post(()->{if(pulseAdv==this) {advertising=true; note("Sichtbar als Pulsgurt");}});
            }
            @Override public void onStartFailure(int code) {
                handler.post(()->{
                    if(pulseAdv!=this) return;
                    pulseAdv=null; advertising=false;
                    note("Puls-Advertising Fehler "+code);
                    if(code==ADVERTISE_FAILED_DATA_TOO_LARGE && withName) {
                        withName=false;
                        advertise();
                    } else handler.postDelayed(CombinedPulseService.this::advertise,5000);
                });
            }
        };
        try { source.startAdvertising(settings,data,scan,pulseAdv); }
        catch(RuntimeException e) { pulseAdv=null; note("Puls-Advertising: "+e.getMessage()); }
    }

    private void stopPulseAdvertising() {
        AdvertiseCallback cb=pulseAdv;
        pulseAdv=null; advertising=false;
        if(cb!=null && advertiser!=null) try {advertiser.stopAdvertising(cb);} catch(RuntimeException ignored){}
    }

    private void advertiseAs20(int remaining) {
        if(!serviceAlive || !as20Enabled || !gattReady || advertiser==null || as20Adv!=null) return;
        try {
            if(!AS20_NAME.equals(adapter.getName())) {
                if(remaining>0) handler.postDelayed(()->advertiseAs20(remaining-1),250);
                else {as20State="AS20-Name nicht übernommen"; as20Note(as20State);}
                return;
            }
            AdvertisingSetParameters params=new AdvertisingSetParameters.Builder()
                .setLegacyMode(true).setConnectable(true).setScannable(true)
                .setInterval(800).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM).build();
            AdvertiseData data=new AdvertiseData.Builder().setIncludeDeviceName(true)
                .addServiceUuid(new ParcelUuid(As20Profile.ADVERTISING)).build();
            as20Adv=new AdvertisingSetCallback() {
                @Override public void onAdvertisingSetStarted(AdvertisingSet set,int power,int result) {
                    handler.post(()->{
                        if(as20Adv!=this) return;
                        if(result!=ADVERTISE_SUCCESS) {
                            as20Adv=null; as20Advertising=false;
                            as20State="AS20-Advertising Fehler "+result;
                            as20Note(as20State);
                            return;
                        }
                        as20Advertising=true;
                        as20Note("AS20Remote_PAIR · AF30 · 500 ms");
                        refreshAs20State();
                    });
                }
            };
            advertiser.startAdvertisingSet(params,data,null,null,null,as20Adv);
        } catch(RuntimeException e) {
            as20Adv=null; as20Advertising=false;
            as20State="AS20-Advertising: "+e.getMessage();
            as20Note(as20State);
        }
    }

    private void stopAs20Advertising() {
        AdvertisingSetCallback cb=as20Adv;
        as20Adv=null; as20Advertising=false;
        if(cb!=null && advertiser!=null) try {advertiser.stopAdvertisingSet(cb);} catch(RuntimeException ignored){}
    }

    private void refreshAs20State() {
        as20Listeners=as20Subs.size();
        if(!as20Enabled) as20State="Pausiert";
        else if(as20Listeners>0) as20State="FFF9 aktiv · "+as20Listeners;
        else if(as20Advertising) as20State="Sichtbar · warte auf FFF9";
        else if(as20Adv!=null || !gattReady) as20State="Starte …";
    }

    private Set<BluetoothDevice> subscription(UUID id) {
        if(HR_MEASUREMENT.equals(id)) return subscribed;
        if(REMOTE_CMD.equals(id)) return cmdSubs;
        if(As20Profile.STATUS.equals(id)) return as20Subs;
        if(As20Profile.AE_NOTIFY.equals(id)) return aeSubs;
        return null;
    }

    private void switchAs20() {
        if(!as20Enabled || as20Subs.isEmpty() || as20Char==null) return;
        as20Gehen=!as20Gehen;
        as20Note("Teststatus: "+(as20Gehen?"Gehen":"Laufen"));
        sendAs20Current();
    }

    private void sendAs20Current() {
        if(!as20Enabled || as20Char==null) return;
        for(BluetoothDevice d:new ArrayList<>(as20Subs))
            enqueue(d,as20Char,as20Gehen?As20Profile.GEHEN:As20Profile.LAUFEN);
    }

    private BluetoothGattServerCallback makeGattCallback(final int gen) {
        return new BluetoothGattServerCallback() {
            private boolean valid() {return gen==bleGeneration && server!=null && serviceAlive;}
            @Override public void onServiceAdded(int status,BluetoothGattService svc) {
                handler.post(()->{
                    if(!valid()) return;
                    if(status!=BluetoothGatt.GATT_SUCCESS) {bleError("GATT Fehler "+status+" / "+As20Profile.shortId(svc.getUuid())); return;}
                    note("Dienst "+As20Profile.shortId(svc.getUuid())+" bereit");
                    addNextService();
                });
            }
            @Override public void onConnectionStateChange(BluetoothDevice d,int status,int newState) {
                handler.post(()->{
                    if(!valid()) return;
                    if(newState==BluetoothProfile.STATE_CONNECTED) {
                        synchronized(subscribed) {connected.add(d);}
                        as20Note("Verbunden: "+d.getAddress());
                    } else if(newState==BluetoothProfile.STATE_DISCONNECTED) {
                        boolean wasAs20=as20Subs.remove(d) | aeSubs.remove(d);
                        synchronized(subscribed) {
                            connected.remove(d); subscribed.remove(d); cmdSubs.remove(d);
                            remotePhone=!cmdSubs.isEmpty();
                            if(!remotePhone) {remoteRunning=false; remoteTreadmill=false; remoteSpeed=0; remoteTarget=0;}
                        }
                        notifyQueue.removeIf(n->n.device.equals(d));
                        if(inFlight!=null && inFlight.device.equals(d)) {inFlight=null; pump();}
                        as20Note("Getrennt: "+d.getAddress()+" ("+status+")");
                        // Restart only advertisements, not the shared GATT database or other clients.
                        if(running && subscribed.isEmpty() && cmdSubs.isEmpty()) {stopPulseAdvertising(); handler.postDelayed(CombinedPulseService.this::advertise,300);}
                        if(as20Enabled && (wasAs20 || connected.isEmpty()) && as20Subs.isEmpty()) {
                            as20Gehen=false;
                            stopAs20Advertising();
                            handler.postDelayed(()->advertiseAs20(20),400);
                        }
                    }
                    refreshAs20State();
                });
            }
            @Override public void onDescriptorWriteRequest(BluetoothDevice d,int requestId,BluetoothGattDescriptor desc,
                    boolean prepared,boolean responseNeeded,int offset,byte[] value) {
                byte[] copy=value==null?new byte[0]:value.clone();
                handler.post(()->{
                    if(!valid()) return;
                    UUID id=desc.getCharacteristic().getUuid();
                    Set<BluetoothDevice> set=subscription(id);
                    int result=BluetoothGatt.GATT_SUCCESS;
                    boolean on=Arrays.equals(copy,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    boolean off=Arrays.equals(copy,BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
                    if(prepared || set==null || !CCCD.equals(desc.getUuid()) || (!on&&!off)) result=BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                    else if(offset!=0) result=BluetoothGatt.GATT_INVALID_OFFSET;
                    boolean first=false;
                    if(result==BluetoothGatt.GATT_SUCCESS) {
                        synchronized(subscribed) {
                            if(on) first=set.add(d); else set.remove(d);
                            if(REMOTE_CMD.equals(id)) remotePhone=!cmdSubs.isEmpty();
                        }
                        if(off) notifyQueue.removeIf(n->n.device.equals(d)&&n.characteristic.getUuid().equals(id));
                        if(As20Profile.STATUS.equals(id)||As20Profile.AE_NOTIFY.equals(id))
                            as20Note("CCCD "+As20Profile.shortId(id)+": "+As20Profile.hex(copy));
                        else note("CCCD "+As20Profile.shortId(id)+": "+(on?"aktiv":"aus"));
                    }
                    if(responseNeeded) respond(d,requestId,result,offset,null);
                    refreshAs20State();
                    if(first && on && As20Profile.STATUS.equals(id) && as20Enabled) {
                        handler.postDelayed(()->{
                            if(valid() && as20Enabled && as20Subs.contains(d) && as20Char!=null)
                                enqueue(d,as20Char,As20Profile.LAUFEN);
                        },150);
                    }
                });
            }
            @Override public void onDescriptorReadRequest(BluetoothDevice d,int id,int offset,BluetoothGattDescriptor desc) {
                handler.post(()->{
                    if(!valid()) return;
                    Set<BluetoothDevice> set=subscription(desc.getCharacteristic().getUuid());
                    if(set==null || !CCCD.equals(desc.getUuid())) {respond(d,id,BluetoothGatt.GATT_READ_NOT_PERMITTED,offset,null);return;}
                    byte[] data=set.contains(d)?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
                    readValue(d,id,offset,data);
                });
            }
            @Override public void onCharacteristicReadRequest(BluetoothDevice d,int id,int offset,BluetoothGattCharacteristic characteristic) {
                handler.post(()->{
                    if(!valid()) return;
                    UUID uuid=characteristic.getUuid();
                    byte[] data=BODY_LOCATION.equals(uuid)?new byte[]{2}:
                        As20Profile.INFO.equals(characteristic.getService().getUuid())?As20Profile.information(uuid):null;
                    if(As20Profile.INFO.equals(characteristic.getService().getUuid())) as20Note("Lesen "+As20Profile.shortId(uuid)+": "+As20Profile.hex(data));
                    readValue(d,id,offset,data);
                });
            }
            @Override public void onCharacteristicWriteRequest(BluetoothDevice d,int id,BluetoothGattCharacteristic characteristic,
                    boolean prepared,boolean responseNeeded,int offset,byte[] value) {
                byte[] copy=value==null?new byte[0]:value.clone();
                handler.post(()->{
                    if(!valid()) return;
                    UUID uuid=characteristic.getUuid();
                    int result=BluetoothGatt.GATT_SUCCESS;
                    if(prepared) result=BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                    else if(offset!=0) result=BluetoothGatt.GATT_INVALID_OFFSET;
                    else if(REMOTE_STATE.equals(uuid) && copy.length>=7) {
                        int flags=copy[0]&0xff;
                        remoteRunning=(flags&1)!=0; remoteTreadmill=(flags&2)!=0;
                        remoteSpeed=u16(copy,1); remoteTarget=u16(copy,3); remoteMax=u16(copy,5);
                    } else if(As20Profile.WRITE.equals(uuid)||As20Profile.AE_WRITE.equals(uuid)) {
                        as20Note("Write "+As20Profile.shortId(uuid)+": "+As20Profile.hex(copy));
                    } else result=BluetoothGatt.GATT_WRITE_NOT_PERMITTED;
                    if(responseNeeded) respond(d,id,result,offset,null);
                });
            }
            @Override public void onExecuteWrite(BluetoothDevice d,int id,boolean execute) {
                handler.post(()->{if(valid()) respond(d,id,BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,0,null);});
            }
            @Override public void onMtuChanged(BluetoothDevice d,int mtu) {
                handler.post(()->{if(valid()) as20Note("MTU "+mtu);});
            }
            @Override public void onNotificationSent(BluetoothDevice d,int status) {
                handler.post(()->{
                    if(!valid() || inFlight==null || !inFlight.device.equals(d)) return;
                    PendingNotify sent=inFlight; inFlight=null;
                    if(As20Profile.STATUS.equals(sent.characteristic.getUuid())) {
                        as20Last=As20Profile.hex(sent.data)+" · Ergebnis "+status;
                        as20Note("FFF9 Notify Ergebnis: "+status+" · "+As20Profile.hex(sent.data));
                    } else if(status!=BluetoothGatt.GATT_SUCCESS) note("Notify Fehler "+status+" / "+As20Profile.shortId(sent.characteristic.getUuid()));
                    pump();
                });
            }
        };
    }

    private void readValue(BluetoothDevice d,int id,int offset,byte[] value) {
        if(value==null) respond(d,id,BluetoothGatt.GATT_READ_NOT_PERMITTED,offset,null);
        else if(offset<0 || offset>value.length) respond(d,id,BluetoothGatt.GATT_INVALID_OFFSET,offset,null);
        else respond(d,id,BluetoothGatt.GATT_SUCCESS,offset,Arrays.copyOfRange(value,offset,value.length));
    }

    private void enqueue(BluetoothDevice d,BluetoothGattCharacteristic characteristic,byte[] data) {
        if(server==null || characteristic==null) return;
        UUID id=characteristic.getUuid();
        if(HR_MEASUREMENT.equals(id)) notifyQueue.removeIf(n->n.device.equals(d)&&HR_MEASUREMENT.equals(n.characteristic.getUuid()));
        if(notifyQueue.size()>=32) {note("Notify-Warteschlange voll");return;}
        PendingNotify n=new PendingNotify(d,characteristic,data);
        if(HR_MEASUREMENT.equals(id)) notifyQueue.addLast(n); else notifyQueue.addFirst(n);
        pump();
    }

    private void pump() {
        if(server==null || inFlight!=null) return;
        while(!notifyQueue.isEmpty()) {
            PendingNotify n=notifyQueue.removeFirst();
            UUID id=n.characteristic.getUuid();
            Set<BluetoothDevice> set=subscription(id);
            if(set==null || !set.contains(n.device) || (HR_MEASUREMENT.equals(id)&&!running) ||
                (REMOTE_CMD.equals(id)&&!running) || (As20Profile.STATUS.equals(id)&&!as20Enabled)) continue;
            try {
                boolean queued;
                if(Build.VERSION.SDK_INT>=33) queued=server.notifyCharacteristicChanged(n.device,n.characteristic,false,n.data)==0;
                else {n.characteristic.setValue(n.data);queued=server.notifyCharacteristicChanged(n.device,n.characteristic,false);}
                if(!queued) {note("Notify abgelehnt: "+As20Profile.shortId(id)); continue;}
                inFlight=n;
                if(As20Profile.STATUS.equals(id)) {
                    as20Last=As20Profile.hex(n.data)+" · angefordert";
                    as20Note("FFF9 Notify angefordert: "+As20Profile.hex(n.data));
                }
                handler.postDelayed(()->{
                    if(inFlight==n) {inFlight=null;note("Notify-Timeout "+As20Profile.shortId(id));pump();}
                },3000);
                return;
            } catch(RuntimeException e) {note("Notify: "+e.getMessage());}
        }
    }

    private static int u16(byte[] v, int i) {
        return (v[i] & 0xff) | ((v[i + 1] & 0xff) << 8);
    }

    // Taste von der Uhr an das/die hörenden Handys senden
    static void sendCommand(int cmd) {
        CombinedPulseService s = self;
        if (s != null) s.notifyCmd(cmd);
    }

    private void notifyCmd(int cmd) {
        if(!running || server==null || cmdChar==null) return;
        byte[] data=new byte[]{(byte)(++cmdSeq&0xff),(byte)cmd};
        List<BluetoothDevice> targets;
        synchronized(subscribed) {targets=new ArrayList<>(cmdSubs);}
        for(BluetoothDevice d:targets) enqueue(d,cmdChar,data);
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
        if(!running || server==null || hrChar==null) return;
        byte flags = (byte)(touch ? 0x06 : 0x04);
        byte[] data = value < 256 ? new byte[]{flags,(byte)value}
                : new byte[]{(byte)(flags|1),(byte)(value&0xff),(byte)(value>>8)};
        List<BluetoothDevice> targets;
        synchronized(subscribed) {targets=new ArrayList<>(subscribed);}
        for(BluetoothDevice d:targets) enqueue(d,hrChar,data);
    }

    private void closeBle() {
        ++bleGeneration;
        gattReady=false;
        stopPulseAdvertising();
        stopAs20Advertising();
        BluetoothGattServer s=server;
        server=null;
        if(s!=null) {
            for(BluetoothDevice d:new ArrayList<>(connected)) try {s.cancelConnection(d);} catch(RuntimeException ignored){}
            try {s.close();} catch(RuntimeException ignored){}
        }
        serviceQueue.clear(); notifyQueue.clear(); inFlight=null;
        hrChar=null; cmdChar=null; remoteSvc=null; as20Char=null; advertiser=null;
        synchronized(subscribed) {connected.clear(); subscribed.clear(); cmdSubs.clear(); remotePhone=false;}
        as20Subs.clear(); aeSubs.clear(); as20Listeners=0;
        remoteRunning=false; remoteTreadmill=false; remoteSpeed=0; remoteTarget=0;
    }

    private void restoreName() {
        if(previousName==null || adapter==null) return;
        try {
            if(!AS20_NAME.equals(adapter.getName()) || adapter.setName(previousName))
                getSharedPreferences("sharedBle",MODE_PRIVATE).edit().remove("previousName").apply();
            else as20Note("Uhrnamen manuell zurücksetzen");
        } catch(RuntimeException e) {as20Note("Uhrnamen manuell zurücksetzen");}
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
                as20State = problem;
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
            if (running && hrSensor != null && now - sensorAt > SENSOR_QUIET_MS) {
                sensors.unregisterListener(CombinedPulseService.this);
                try {listen(); note("Pulssensor still, neu angemeldet");}
                catch(RuntimeException e) {problem="Pulssensor: "+e.getMessage();hrSensor=null;note(problem);}
            }
            boolean fresh = bpm > 0 && System.currentTimeMillis() - bpmAt < STALE_MS;
            if (running && !contact) send(0, false);             // Verbindung halten, Empfänger sieht „kein Kontakt“
            else if (running && fresh) send(bpm, true);
            int n, m;
            synchronized (subscribed) {
                n = connected.size();
                m = subscribed.size();
            }
            links = n;
            listeners = m;
            state = !running ? "Puls pausiert" : problem != null ? problem
                    : !contact ? "Kein Hautkontakt"
                    : m > 0 ? "Sendet an " + m + (m == 1 ? " Gerät" : " Geräte")
                    : n > 0 ? "Verbunden, wartet"
                    : advertising ? "Bereit. In der Laufband-App aufs Herz tippen."
                    : "Starte …";
            if(serviceAlive) handler.postDelayed(this, SEND_MS);
        }
    };

    @Override
    public void onDestroy() {
        running = false;
        as20Enabled=false; serviceAlive=false;
        handler.removeCallbacksAndMessages(null);
        if (sensors != null) sensors.unregisterListener(this);
        if (receiverOn) {
            unregisterReceiver(btState);
            receiverOn = false;
        }
        closeBle();
        restoreName();
        as20State="Gestoppt"; as20Gehen=false;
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
