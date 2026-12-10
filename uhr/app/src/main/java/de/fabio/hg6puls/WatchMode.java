package de.fabio.hg6puls;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.os.Handler;
import android.os.Looper;
import java.util.List;

/** Exclusive selection of two foreground services. Standard is the default. */
final class WatchMode {
    static boolean switching;
    static boolean combined(Context c) {
        return c.getSharedPreferences("watchMode",Context.MODE_PRIVATE).getBoolean("combined",false);
    }
    static boolean anyActive() {return PulseService.running || CombinedPulseService.serviceAlive;}
    static boolean running(Context c) {return combined(c)?CombinedPulseService.running:PulseService.running;}
    static int bpm(Context c) {return combined(c)?CombinedPulseService.bpm:PulseService.bpm;}
    static long bpmAt(Context c) {return combined(c)?CombinedPulseService.bpmAt:PulseService.bpmAt;}
    static boolean contact(Context c) {return combined(c)?CombinedPulseService.contact:PulseService.contact;}
    static String state(Context c) {return combined(c)?CombinedPulseService.state:PulseService.state;}
    static List<String> lines(Context c,int n) {return combined(c)?CombinedPulseService.lines(n):PulseService.lines(n);}
    static boolean remotePhone(Context c) {return combined(c)?CombinedPulseService.remotePhone:PulseService.remotePhone;}
    static boolean remoteTreadmill(Context c) {return combined(c)?CombinedPulseService.remoteTreadmill:PulseService.remoteTreadmill;}
    static boolean remoteRunning(Context c) {return combined(c)?CombinedPulseService.remoteRunning:PulseService.remoteRunning;}
    static int remoteSpeed(Context c) {return combined(c)?CombinedPulseService.remoteSpeed:PulseService.remoteSpeed;}
    static int remoteTarget(Context c) {return combined(c)?CombinedPulseService.remoteTarget:PulseService.remoteTarget;}
    static int remoteMax(Context c) {return combined(c)?CombinedPulseService.remoteMax:PulseService.remoteMax;}
    static void showing(Context c,Class<?> screen) {
        if(combined(c)) CombinedPulseService.showing(screen); else PulseService.showing(screen);
    }
    static void sendCommand(Context c,int cmd) {
        if(switching) return;
        if(combined(c)) CombinedPulseService.sendCommand(cmd); else PulseService.sendCommand(cmd);
    }

    static void startPulse(Context c) {
        if(switching) return;
        if(combined(c)) {
            if(PulseService.running) return;
            c.startForegroundService(new Intent(c,CombinedPulseService.class));
        } else {
            if(CombinedPulseService.serviceAlive) return;
            c.startForegroundService(new Intent(c,PulseService.class));
        }
    }
    static void stopPulse(Context c) {
        if(combined(c)) c.startService(new Intent(c,CombinedPulseService.class).setAction(CombinedPulseService.ACTION_PULSE_OFF));
        else c.stopService(new Intent(c,PulseService.class));
    }

    static void change(Context c,boolean combined) {
        if(switching || combined(c)==combined) return;
        switching=true;
        Context app=c.getApplicationContext();
        if(!app.getSharedPreferences("watchMode",Context.MODE_PRIVATE).edit().putBoolean("combined",combined).commit()) {
            switching=false;
            return;
        }
        app.stopService(new Intent(app,PulseService.class));
        app.stopService(new Intent(app,CombinedPulseService.class));
        Handler h=new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if(anyActive()) {h.postDelayed(this,250);return;}
                if(!combined) restoreStandardName(app);
                switching=false;
            }
        },800);
    }

    /** Only undo the AS20 alias left by a previous combined session; don't rename ordinary watches. */
    static boolean restoreStandardName(Context c) {
        if(combined(c) || CombinedPulseService.serviceAlive) return false;
        SharedPreferences p=c.getSharedPreferences("sharedBle",Context.MODE_PRIVATE);
        try {
            BluetoothManager manager=c.getSystemService(BluetoothManager.class);
            BluetoothAdapter a=manager==null?null:manager.getAdapter();
            if(a==null) return false;
            if(!a.isEnabled()) return true;
            String current=a.getName();
            if(current==null) return false;
            if(!CombinedPulseService.AS20_NAME.equals(current)) {
                p.edit().remove("previousName").apply();
                return true;
            }
            String previous=p.getString("previousName",MainActivity.ORIGINAL_NAME);
            if(previous==null || CombinedPulseService.AS20_NAME.equals(previous)) previous=MainActivity.ORIGINAL_NAME;
            return a.setName(previous);
        } catch(RuntimeException e) {
            PulseService.note("Uhrname: "+e.getMessage());
            return false;
        }
    }
}
