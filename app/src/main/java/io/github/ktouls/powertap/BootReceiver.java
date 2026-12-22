package io.github.ktouls.powertap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Restarts the takeover service after boot / app update. */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "PowerTap";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            try {
                if (Prefs.getEnabled(context)) {
                    KeepAliveScheduler.schedule(context);
                    PowerTapService.start(context);
                }
            } catch (Throwable t) {
                Log.w(TAG, "boot start failed", t);
            }
        }
    }
}
