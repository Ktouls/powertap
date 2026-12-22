package io.github.ktouls.powertap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Heartbeat: restarts the service / root helper if the system killed the app. */
public class KeepAliveReceiver extends BroadcastReceiver {
    private static final String TAG = "PowerTap";
    public static final String ACTION_HEARTBEAT = "io.github.ktouls.powertap.action.HEARTBEAT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Prefs.getEnabled(context)) {
            KeepAliveScheduler.cancel(context);
            return;
        }
        // Schedule the next heartbeat first.
        KeepAliveScheduler.schedule(context);
        if (PowerTapService.isServiceAlive()) return;

        Log.i(TAG, "keepalive heartbeat: service not alive, restarting");
        try {
            PowerTapService.start(context);
        } catch (Throwable t) {
            Log.w(TAG, "keepalive start service failed", t);
        }
        // If FGS background-start was blocked and we have root/Shizuku, start it from shell.
        if (Boolean.TRUE.equals(RootShell.grantedCached())) {
            final String cmd = "am start-foreground-service -n " + context.getPackageName()
                    + "/io.github.ktouls.powertap.PowerTapService";
            new Thread(() -> RootShell.exec(cmd, 4000L), "powertap-heartbeat-root").start();
        } else if (ShizukuShell.isUsable()) {
            final String cmd = "am start-foreground-service -n " + context.getPackageName()
                    + "/io.github.ktouls.powertap.PowerTapService";
            new Thread(() -> ShizukuShell.exec(cmd, 4000L), "powertap-heartbeat-shizuku").start();
        }
    }
}
