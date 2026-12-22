package io.github.ktouls.powertap;

import android.content.Context;
import android.util.Log;

/**
 * Shizuku (adb-shell, uid 2000) watchdog: a detached shell loop in /data/local/tmp
 * that restarts PowerTapService when the app process is killed by the system.
 * Used for non-root devices where Shizuku is authorized.  Respects force-stop
 * (PackageManager stopped=true) and exits when the app is disabled / uninstalled.
 */
public final class ShizukuWatchdog {
    private static final String TAG = "PowerTap";
    private static final String SCRIPT = "/data/local/tmp/powertap_watchdog.sh";
    private static final String FLAG = "/data/local/tmp/powertap_watchdog.on";
    private static final String PID = "/data/local/tmp/powertap_watchdog.pid";

    private ShizukuWatchdog() {}

    public static synchronized void start(Context ctx) {
        if (!ShizukuShell.isUsable()) return;
        try {
            String pkg = ctx.getPackageName();
            String body = ""
                    + "#!/system/bin/sh\n"
                    + "PKG=" + RootShell.quote(pkg) + "\n"
                    + "FLAG=" + FLAG + "\n"
                    + "PIDF=" + PID + "\n"
                    + "echo $$ > \"$PIDF\"\n"
                    + "trap 'rm -f \"$PIDF\"' EXIT\n"
                    + "while true; do\n"
                    + "  [ -f \"$FLAG\" ] || break\n"
                    + "  [ \"$(cat \"$FLAG\" 2>/dev/null)\" = \"1\" ] || break\n"
                    + "  pm path \"$PKG\" >/dev/null 2>&1 || break\n"
                    + "  if ! pidof \"$PKG\" >/dev/null 2>&1; then\n"
                    + "    if dumpsys package \"$PKG\" 2>/dev/null | grep -q \"stopped=true\"; then break; fi\n"
                    + "    am start-foreground-service -n \"$PKG/.PowerTapService\" >/dev/null 2>&1\n"
                    + "    echo \"$(date '+%m-%d %H:%M:%S') restart\" >> /data/local/tmp/powertap_watchdog.log\n"
                    + "    sleep 2\n"
                    + "  fi\n"
                    + "  sleep 3\n"
                    + "done\n";

            String cmd = "printf '%s' " + RootShell.quote(body) + " > " + SCRIPT
                    + "; chmod 700 " + SCRIPT
                    + "; if [ -f " + PID + " ]; then kill $(cat " + PID + ") 2>/dev/null; fi"
                    + "; echo 1 > " + FLAG
                    + "; nohup /system/bin/sh " + SCRIPT + " </dev/null >/dev/null 2>&1 &";
            ShizukuShell.exec(cmd, 5000L);
            Log.i(TAG, "shizuku watchdog started");
        } catch (Throwable t) {
            Log.w(TAG, "shizuku watchdog start failed", t);
        }
    }

    public static synchronized void stop(Context ctx) {
        if (!ShizukuShell.isUsable()) {
            // Still clear the flag if possible; if Shizuku is gone the watchdog will exit on its own if its shell dies.
            return;
        }
        try {
            String cmd = "echo 0 > " + FLAG
                    + "; if [ -f " + PID + " ]; then kill $(cat " + PID + ") 2>/dev/null; rm -f " + PID + "; fi";
            ShizukuShell.exec(cmd, 3000L);
            Log.i(TAG, "shizuku watchdog stopped");
        } catch (Throwable ignored) {
        }
    }
}
