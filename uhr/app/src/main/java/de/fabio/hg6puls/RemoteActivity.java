package de.fabio.hg6puls;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;

/** View only. The shared foreground service owns all Bluetooth resources. */
public class RemoteActivity extends Activity {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private TextView status,modeLabel,subscriptionLabel,last,log;
    private Button toggle,modeButton;
    private boolean visible;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int p=Math.round(getResources().getDisplayMetrics().widthPixels*.13f);
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(p,p,p,p);
        TextView title=new TextView(this); title.setText("AS20 · Paralleltest"); title.setTextSize(17);
        box.addView(title);
        status=label(box); subscriptionLabel=label(box);
        toggle=new Button(this); toggle.setAllCaps(false);
        toggle.setOnClickListener(v->{
            if(PulseService.as20Enabled) send(PulseService.ACTION_AS20_OFF);
            else requestStart();
        }); box.addView(toggle);
        modeLabel=label(box);
        modeButton=new Button(this); modeButton.setAllCaps(false);
        modeButton.setOnClickListener(v->send(PulseService.ACTION_AS20_SWITCH));
        box.addView(modeButton);
        Button back=new Button(this); back.setAllCaps(false); back.setText("Zurück"); back.setOnClickListener(v->finish());
        box.addView(back);
        last=label(box); last.setTextSize(11);
        log=label(box); log.setTextSize(11);
        ScrollView scroll=new ScrollView(this); scroll.addView(box);setContentView(scroll);
        render();
    }

    private TextView label(LinearLayout box) {
        TextView t=new TextView(this);t.setGravity(Gravity.CENTER);box.addView(t);return t;
    }

    @Override protected void onResume() {super.onResume();visible=true;ui.post(poll);}
    @Override protected void onPause() {visible=false;ui.removeCallbacks(poll);super.onPause();}
    private final Runnable poll=new Runnable() {
        @Override public void run() {render();if(visible) ui.postDelayed(this,400);}
    };

    private void render() {
        status.setText(PulseService.as20Enabled?PulseService.as20State:"AS20 aus");
        subscriptionLabel.setText("Puls: "+(PulseService.running?"an":"aus")+" · FFF9: "+(PulseService.as20Listeners>0?"abonniert":"nicht abonniert"));
        toggle.setText(PulseService.as20Enabled?"AS20 pausieren":"AS20 starten");
        modeLabel.setText("Teststatus: "+(PulseService.as20Gehen?"Gehen (B9)":"Laufen (BA)"));
        modeButton.setText(PulseService.as20Gehen?"Zu Laufen wechseln":"Zu Gehen wechseln");
        modeButton.setEnabled(PulseService.as20Enabled && PulseService.as20Listeners>0);
        last.setText("Letztes Paket: "+PulseService.as20Last);
        log.setText(String.join("\n",PulseService.as20Lines()));
    }

    private boolean btGranted() {
        return Build.VERSION.SDK_INT<31 || (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED);
    }
    private void requestStart() {
        if(!btGranted()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE},7);return;
        }
        send(PulseService.ACTION_AS20_ON);
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] r) {
        super.onRequestPermissionsResult(code,p,r);
        if(code==7 && btGranted()) send(PulseService.ACTION_AS20_ON);
        else if(code==7) Toast.makeText(this,"Bluetooth-Berechtigung fehlt",Toast.LENGTH_SHORT).show();
    }
    private void send(String action) {
        Intent intent=new Intent(this,PulseService.class).setAction(action);
        try {
            if(PulseService.ACTION_AS20_ON.equals(action)) startForegroundService(intent);
            else if(PulseService.serviceAlive) startService(intent);
        } catch(RuntimeException e) {Toast.makeText(this,"Dienst: "+e.getMessage(),Toast.LENGTH_LONG).show();}
        ui.postDelayed(this::render,250);
    }
}
