package io.github.ktouls.powertap;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

/** Minimal power menu shown on a long press of the power key: shutdown / reboot / cancel. */
public class PowerMenuActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        final String[] items = new String[]{
                getString(R.string.power_menu_shutdown),
                getString(R.string.power_menu_reboot),
                getString(R.string.power_menu_cancel)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.power_menu_title)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) runRoot("svc power shutdown");
                    else if (which == 1) runRoot("svc power reboot");
                    finish();
                })
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private void runRoot(final String command) {
        new Thread(() -> {
            try {
                Thread.sleep(350L);
            } catch (InterruptedException ignored) {
            }
            RootShell.exec(command, 8000L);
        }, "powertap-power-menu").start();
    }
}
