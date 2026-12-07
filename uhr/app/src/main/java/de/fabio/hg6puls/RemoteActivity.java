package de.fabio.hg6puls;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;

 /** Diagnostic: switch between two captured FFF9 status packets. */
public class RemoteActivity extends Activity {
    private static final String NAME = "AS20Remote_PAIR";
    private static final UUID CCCD = uuid("2902");
    private static final UUID STATUS_CHAR = uuid("FFF9");
    // Observed without pressing a button; semantic meaning and cadence unverified.
    private static final byte[] LAUFEN = {(byte)0xB1,0x0C,0x07,0,0,0,0,0,0,0,(byte)0xBA};
    private static final byte[] GEHEN = {(byte)0xB1,0x0C,0x07,0,0,0,0x03,0,0,0,(byte)0xB9};
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> logs = new ArrayDeque<>();
    private TextView status, log;
    private Button toggle, modeButton;
    private TextView modeLabel, subscriptionLabel;
    private CheckBox keepName;
    private Session session;
    private boolean visible;

    private static UUID uuid(String s) {
        return UUID.fromString("0000"+s+"-0000-1000-8000-00805f9b34fb");
    }
    private static String hex(byte[] data) {
        if (data == null) return "";
        StringBuilder b = new StringBuilder();
        for (byte x : data) b.append(String.format(Locale.ROOT,"%02X ", x & 255));
        return b.toString().trim();
    }
    private static String shortId(UUID id) { return id.toString().substring(4,8).toUpperCase(Locale.ROOT); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int p = Math.round(getResources().getDisplayMetrics().widthPixels * .13f);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(p,p,p,p);
        TextView title = new TextView(this);
        title.setText("AS20 · BLE-Test"); title.setTextSize(17);
        box.addView(title);
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setText("Gestoppt");
        box.addView(status);
        keepName = new CheckBox(this);
        keepName.setText("Uhrnamen behalten");
        keepName.setChecked(false);
        box.addView(keepName);
        subscriptionLabel = new TextView(this);
        subscriptionLabel.setGravity(Gravity.CENTER);
        box.addView(subscriptionLabel);
        toggle = new Button(this);
        toggle.setAllCaps(false); toggle.setText("Start");
        toggle.setOnClickListener(v -> { if(session != null) stop("Gestoppt"); else requestStart(); });
        box.addView(toggle);
        modeLabel = new TextView(this);
        modeLabel.setGravity(Gravity.CENTER);
        modeLabel.setText("Teststatus: Laufen (BA)");
        box.addView(modeLabel);
        modeButton = new Button(this);
        modeButton.setAllCaps(false);
        modeButton.setOnClickListener(v -> {
            Session s = session;
            if(s != null && s.hasStatusSubscriber()) s.switchMode();
        });
        box.addView(modeButton);
        updateModeUi();
        Button back = new Button(this);
        back.setAllCaps(false); back.setText("Zurück"); back.setOnClickListener(v -> finish());
        box.addView(back);
        log = new TextView(this);
        log.setTextSize(11);
        box.addView(log);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box); setContentView(scroll);
        note("Erkennung + zwei FFF9-Teststatus.");
    }
    @Override protected void onStart() { super.onStart(); visible = true; }
    @Override protected void onStop() { visible = false; stop("Gestoppt"); super.onStop(); }
    @Override protected void onDestroy() { stop("Gestoppt"); super.onDestroy(); }
    private void note(String msg) {
        android.util.Log.i("AS20RemoteTest", msg);
        logs.addFirst(new java.text.SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(new Date())+" "+msg);
        while(logs.size()>60) logs.removeLast();
        if(log!=null) log.setText(String.join("\n",logs));
    }
    private void updateModeUi() {
        if(modeButton == null || modeLabel == null) return;
        Session s = session;
        boolean gehen = s != null && s.gehen;
        modeLabel.setText("Teststatus: " + (gehen ? "Gehen (B9)" : "Laufen (BA)"));
        modeButton.setText(gehen ? "Zu Laufen wechseln" : "Zu Gehen wechseln");
        boolean subscribed = s != null && s.hasStatusSubscriber();
        modeButton.setEnabled(subscribed);
        if(subscriptionLabel != null) subscriptionLabel.setText("FFF9: " + (subscribed ? "aktiv" : "nicht abonniert"));
    }
    private void requestStart() {
        if (PulseService.running) { note("Bitte zuerst Puls stoppen."); return; }
        if (Build.VERSION.SDK_INT >= 31 &&
            (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED ||
             checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)!=PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE}, 7);
            return;
        }
        start();
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] r) {
        super.onRequestPermissionsResult(code,p,r);
        if(code==7 && r.length==2 && r[0]==PackageManager.PERMISSION_GRANTED && r[1]==PackageManager.PERMISSION_GRANTED && visible) start();
        else if(code==7) note("Bluetooth-Berechtigung fehlt.");
    }
    private void start() {
        if (!visible || session!=null || PulseService.running) return;
        Session s = new Session(keepName.isChecked());
        session = s;
        keepName.setEnabled(false);
        toggle.setText("Stopp");
        status.setText("Starte …");
        try { s.begin(); } catch(RuntimeException e) { stop("Fehler: "+e); }
    }
    private void stop(String why) {
        Session s = session;
        session = null;
        if(s!=null) { s.close(); note(why); }
        if(status!=null) status.setText(why);
        if(toggle!=null) toggle.setText("Start");
        if(keepName!=null) keepName.setEnabled(true);
        updateModeUi();
    }
    private final class Session {
        BluetoothAdapter adapter;
        BluetoothGattServer server;
        BluetoothLeAdvertiser advertiser;
        String oldName, advertisedName;
        final boolean keepWatchName;
        Session(boolean keepWatchName) { this.keepWatchName = keepWatchName; }
        boolean renamed, advertising, advRequested;
        boolean gehen = false;
        final Set<BluetoothDevice> clients = new HashSet<>();
        final Map<String,byte[]> subscriptions = new HashMap<>();
        boolean active() { return session==this; }
        boolean subscribed(BluetoothDevice d) {
            return Arrays.equals(subscriptions.get(d.getAddress()+"/"+STATUS_CHAR),new byte[]{1,0});
        }
        boolean hasStatusSubscriber() {
            if(!active() || server == null) return false;
            for(BluetoothDevice d:clients) if(subscribed(d)) return true;
            return false;
        }
        void switchMode() {
            if(!hasStatusSubscriber()) return;
            BluetoothGattService svc = server.getService(uuid("FFF0"));
            BluetoothGattCharacteristic characteristic = svc==null ? null : svc.getCharacteristic(STATUS_CHAR);
            if(characteristic==null) { note("FFF9 nicht verfügbar"); return; }
            gehen = !gehen;
            note("Teststatus: "+(gehen ? "Gehen" : "Laufen"));
            for(BluetoothDevice d:clients) if(subscribed(d)) sendObserved(d,characteristic);
            updateModeUi();
        }
        void begin() {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            adapter = manager==null?null:manager.getAdapter();
            if(adapter==null || !adapter.isEnabled()) { stop("Bluetooth aus"); return; }
            advertiser=adapter.getBluetoothLeAdvertiser();
            if(advertiser==null) { stop("Advertising nicht verfügbar"); return; }
            // Recover an interrupted name change before taking a new snapshot.
            String pending=getPreferences(MODE_PRIVATE).getString("oldName",null);
            if(pending!=null && NAME.equals(adapter.getName())) {
                if(!adapter.setName(pending)) { stop("Alten Namen manuell zurücksetzen"); return; }
                getPreferences(MODE_PRIVATE).edit().remove("oldName").apply();
                stop("Name wiederhergestellt – erneut starten"); return;
            }
            oldName=adapter.getName();
            if(oldName==null) { stop("Bluetooth-Name nicht lesbar"); return; }
            if(keepWatchName && oldName.toUpperCase(Locale.ROOT).startsWith("AS20REMOTE")) { stop("Erst Uhrnamen im Hauptmenü zurücksetzen"); return; }
            advertisedName = keepWatchName ? oldName : NAME;
            if(!keepWatchName && !NAME.equals(oldName)) {
                getPreferences(MODE_PRIVATE).edit().putString("oldName",oldName).commit();
                renamed=adapter.setName(NAME);
                if(!renamed) { getPreferences(MODE_PRIVATE).edit().remove("oldName").apply(); stop("Namensänderung abgelehnt"); return; }
            }
            server=manager.openGattServer(RemoteActivity.this,gatt);
            if(server==null) { stop("GATT nicht verfügbar"); return; }
            if(!server.addService(deviceInformation())) stop("180A konnte nicht registriert werden");
            ui.postDelayed(()->{if(active()&&!advertising) stop("Start-Timeout");},15000);
        }
        // Exact single-byte values from nRF Connect; other strings reproduce the displayed values.
        byte[] information(UUID id) {
            switch(shortId(id)) {
                case "2A29": return new byte[]{0x26};
                case "2A24": return new byte[]{(byte)0xFE};
                case "2A25": return ascii("REMOTE");
                case "2A27": return ascii("AS20_Rev07");
                case "2A26":
                case "2A28": return ascii("3.00.52");
                case "2A23": return new byte[]{0x31,0x43,0x3A,0x31,0x43,0x3A,0x45,0x43,0x3A,0x39,0x34,0x3A,0x36,0x32,0x3A,0x30,0x46,0x00};
                default: return null;
            }
        }
        byte[] ascii(String value) { return value.getBytes(java.nio.charset.StandardCharsets.US_ASCII); }
        BluetoothGattService deviceInformation() {
            BluetoothGattService s=new BluetoothGattService(uuid("180A"),BluetoothGattService.SERVICE_TYPE_PRIMARY);
            for(String id:new String[]{"2A29","2A24","2A25","2A27","2A26","2A28","2A23"}) {
                s.addCharacteristic(new BluetoothGattCharacteristic(uuid(id),BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ));
            }
            return s;
        }
        BluetoothGattService service(String svc,String write,String notify) {
            BluetoothGattService s=new BluetoothGattService(uuid(svc),BluetoothGattService.SERVICE_TYPE_PRIMARY);
            s.addCharacteristic(new BluetoothGattCharacteristic(uuid(write),BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,BluetoothGattCharacteristic.PERMISSION_WRITE));
            BluetoothGattCharacteristic n=new BluetoothGattCharacteristic(uuid(notify),BluetoothGattCharacteristic.PROPERTY_NOTIFY,0);
            n.addDescriptor(new BluetoothGattDescriptor(CCCD,BluetoothGattDescriptor.PERMISSION_READ|BluetoothGattDescriptor.PERMISSION_WRITE));
            s.addCharacteristic(n);
            return s;
        }
        void advertise(int remaining) {
            if(!active() || advertising || advRequested) return;
            try {
                if(!advertisedName.equals(adapter.getName())) {
                    if(remaining>0) ui.postDelayed(()->advertise(remaining-1),250);
                    else stop("Gewählter Name nicht übernommen");
                    return;
                }
                AdvertisingSetParameters params = new AdvertisingSetParameters.Builder()
                    .setLegacyMode(true).setConnectable(true).setScannable(true)
                    .setInterval(800).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM).build();
                AdvertiseData data=new AdvertiseData.Builder().setIncludeDeviceName(true)
                    .addServiceUuid(new ParcelUuid(uuid("AF30"))).build();
                advRequested=true;
                advertiser.startAdvertisingSet(params,data,null,null,null,adv);
            } catch(RuntimeException e) { stop("Advertising: "+e); }
        }
        final AdvertisingSetCallback adv=new AdvertisingSetCallback() {
            @Override public void onAdvertisingSetStarted(AdvertisingSet set,int power,int result) {
                ui.post(()->{
                    if(!active()) return;
                    if(result!=ADVERTISE_SUCCESS) { stop("Advertising Fehler "+result); return; }
                    advertising=true; status.setText("Sichtbar · AF30");
                    note("Name: "+advertisedName+" · Legacy · 500 ms");
                });
            }
        };
        final BluetoothGattServerCallback gatt=new BluetoothGattServerCallback() {
            @Override public void onServiceAdded(int result,BluetoothGattService s) {
                ui.post(()->{
                    if(!active()) return;
                    try {
                        if(result!=BluetoothGatt.GATT_SUCCESS) { stop("GATT Fehler "+result); return; }
                        note("Dienst "+shortId(s.getUuid())+" bereit");
                        if(uuid("180A").equals(s.getUuid())) {
                            if(!server.addService(service("FFF0","FFF8","FFF9"))) stop("FFF0 konnte nicht registriert werden");
                        } else if(uuid("FFF0").equals(s.getUuid())) {
                            if(!server.addService(service("AE00","AE01","AE02"))) stop("AE00 konnte nicht registriert werden");
                        } else if(uuid("AE00").equals(s.getUuid())) advertise(20);
                    } catch(RuntimeException e) { stop("GATT: "+e); }
                });
            }
            @Override public void onConnectionStateChange(BluetoothDevice d,int result,int state) {
                ui.post(()->{
                    if(!active()) return;
                    if(state==BluetoothProfile.STATE_CONNECTED) {
                        clients.add(d); note("Verbunden: "+d.getAddress());
                    } else if(state==BluetoothProfile.STATE_DISCONNECTED) {
                        clients.remove(d); subscriptions.keySet().removeIf(k->k.startsWith(d.getAddress()+"/"));
                        note("Getrennt: "+d.getAddress()+" ("+result+")");
                    }
                    status.setText(clients.isEmpty()?"Sichtbar · AF30":"Verbunden: "+clients.size());
                    updateModeUi();
                });
            }
            @Override public void onNotificationSent(BluetoothDevice d,int result) {
                ui.post(()->{if(active()) note("Notify Ergebnis: "+result);});
            }
            @Override public void onMtuChanged(BluetoothDevice d,int mtu) {
                ui.post(()->{if(active()) note("MTU "+mtu);});
            }
            @Override public void onCharacteristicReadRequest(BluetoothDevice d,int id,int offset,BluetoothGattCharacteristic c) {
                ui.post(()->{
                    if(!active()) return;
                    byte[] data=uuid("180A").equals(c.getService().getUuid())?information(c.getUuid()):null;
                    note("Lesen "+shortId(c.getUuid())+": "+hex(data));
                    if(data==null) respond(d,id,BluetoothGatt.GATT_READ_NOT_PERMITTED,offset,null);
                    else if(offset<0 || offset>data.length) respond(d,id,BluetoothGatt.GATT_INVALID_OFFSET,offset,null);
                    else respond(d,id,BluetoothGatt.GATT_SUCCESS,offset,Arrays.copyOfRange(data,offset,data.length));
                });
            }
            @Override public void onCharacteristicWriteRequest(BluetoothDevice d,int id,BluetoothGattCharacteristic c,boolean prepared,boolean response,int offset,byte[] value) {
                byte[] copy=value==null?new byte[0]:value.clone();
                ui.post(()->{
                    if(!active()) return;
                    note("Write "+shortId(c.getUuid())+": "+hex(copy));
                    if(response) respond(d,id,prepared?BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED:offset!=0?BluetoothGatt.GATT_INVALID_OFFSET:BluetoothGatt.GATT_SUCCESS,offset,null);
                });
            }
            @Override public void onDescriptorWriteRequest(BluetoothDevice d,int id,BluetoothGattDescriptor desc,boolean prepared,boolean response,int offset,byte[] value) {
                byte[] copy=value==null?new byte[0]:value.clone();
                ui.post(()->{
                    if(!active()) return;
                    String key=d.getAddress()+"/"+desc.getCharacteristic().getUuid();
                    int result=BluetoothGatt.GATT_SUCCESS;
                    if(prepared) result=BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                    else if(offset!=0) result=BluetoothGatt.GATT_INVALID_OFFSET;
                    else if(!CCCD.equals(desc.getUuid()) || !(Arrays.equals(copy,new byte[]{0,0})||Arrays.equals(copy,new byte[]{1,0}))) result=BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                    boolean wasEnabled=Arrays.equals(subscriptions.get(key),new byte[]{1,0});
                    if(result==BluetoothGatt.GATT_SUCCESS) subscriptions.put(key,copy);
                    note("CCCD "+shortId(desc.getCharacteristic().getUuid())+": "+hex(copy));
                    if(response) respond(d,id,result,offset,null);
                    updateModeUi();
                    if(result==BluetoothGatt.GATT_SUCCESS && !wasEnabled && STATUS_CHAR.equals(desc.getCharacteristic().getUuid()) && Arrays.equals(copy,new byte[]{1,0})) {
                        ui.postDelayed(()->{
                            if(active() && Arrays.equals(subscriptions.get(key),new byte[]{1,0})) sendObserved(d,desc.getCharacteristic());
                        },150);
                    }
                });
            }
            @Override public void onDescriptorReadRequest(BluetoothDevice d,int id,int offset,BluetoothGattDescriptor desc) {
                ui.post(()->{
                    if(!active()) return;
                    byte[] data=subscriptions.getOrDefault(d.getAddress()+"/"+desc.getCharacteristic().getUuid(),new byte[]{0,0});
                    note("CCCD lesen "+shortId(desc.getCharacteristic().getUuid()));
                    if(offset<0 || offset>data.length) respond(d,id,BluetoothGatt.GATT_INVALID_OFFSET,offset,null);
                    else respond(d,id,BluetoothGatt.GATT_SUCCESS,offset,Arrays.copyOfRange(data,offset,data.length));
                });
            }
            @Override public void onExecuteWrite(BluetoothDevice d,int id,boolean execute) {
                ui.post(()->{if(active()) respond(d,id,BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,0,null);});
            }
        };
        void sendObserved(BluetoothDevice d,BluetoothGattCharacteristic characteristic) {
            if(server==null) return;
            byte[] data = gehen ? GEHEN : LAUFEN;
            try {
                boolean queued;
                if(Build.VERSION.SDK_INT>=33) {
                    queued=server.notifyCharacteristicChanged(d,characteristic,false,data.clone())==0;
                } else {
                    characteristic.setValue(data.clone());
                    queued=server.notifyCharacteristicChanged(d,characteristic,false);
                }
                note("FFF9 "+(queued?"Notify angefordert: ":"Notify fehlgeschlagen: ")+hex(data));
            } catch(RuntimeException e) { note("FFF9 Notify: "+e); }
        }
        void respond(BluetoothDevice d,int id,int result,int offset,byte[] value) {
            try { if(server!=null) server.sendResponse(d,id,result,offset,value); }
            catch(RuntimeException e) { note("Antwort: "+e); }
        }
        void close() {
            try {if(advertiser!=null) advertiser.stopAdvertisingSet(adv);} catch(RuntimeException e){note("Advertising stop: "+e);}
            if(server!=null) {
                for(BluetoothDevice d:clients) try {server.cancelConnection(d);}catch(RuntimeException ignored){}
                try {server.close();}catch(RuntimeException e){note("GATT stop: "+e);}
            }
            if(renamed && adapter!=null) try {
                // A rename affects the entire watch; restore the actual previous name.
                if(NAME.equals(adapter.getName()) || oldName.equals(adapter.getName())) {
                    if(adapter.setName(oldName)) {getPreferences(MODE_PRIVATE).edit().remove("oldName").apply();note("Name zurückgesetzt: "+oldName);}
                    else note("Name manuell zurücksetzen: "+oldName);
                } else note("Name inzwischen geändert; nicht überschrieben");
            } catch(RuntimeException e) {note("Name manuell zurücksetzen: "+oldName);}
        }
    }
}
