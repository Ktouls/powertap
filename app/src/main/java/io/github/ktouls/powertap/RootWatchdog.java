package io.github.ktouls.powertap;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Root watchdog daemon: a detached root shell loop (outside the app process) that
 * brings the foreground service back within a few seconds if the app process is killed
 * by the system / OEM task killer.  It respects an explicit user "force stop"
 * (PackageManager stopped=true) and exits when the app is disabled or uninstalled.
 */
public final class RootWatchdog {
    private static final String TAG = "PowerTap";
    private static final String SCRIPT = "watchdog.sh";
    private static final String FLAG = "watchdog.enabled";
    private static final String PID = "watchdog.pid";

    private RootWatchdog() {}

    private static void writeFile(File f, String content) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(content.getBytes("UTF-8"));
            out.flush();
        } catch (Throwable t) {
            Log.w(TAG, "write " + f.getName() + " failed", t);
        } finally {
            if (out != null) try {
                out.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static synchronized void start(Context ctx) {
        if (!Boolean.TRUE.equals(RootShell.grantedCached())) return;
        try {
            Context app = ctx.getApplicationContext();
            File dir = app.getFilesDir();
            String pkg = app.getPackageName();
            File flag = new File(dir, FLAG);
            File script = new File(dir, SCRIPT);
            File pid = new File(dir, PID);
            writeFile(flag, "1");

            String d = shellQuote(dir.getAbsolutePath());
            String p = shellQuote(pkg);
            String body = ""
                    + "#!/system/bin/sh\n"
                    + "DIR=" + d + "\n"
                    + "PKG=" + p + "\n"
                    + "echo $$ > \"$DIR/" + PID + "\"\n"
                    + "trap 'rm -f \"$DIR/" + PID + "\"' EXIT\n"
                    + "while true; do\n"
                    + "  [ -f \"$DIR/" + FLAG + "\" ] || break\n"
                    + "  [ \"$(cat \"$DIR/" + FLAG + "\" 2>/dev/null)\" = \"1\" ] || break\n"
                    + "  if ! pm path \"$PKG\" >/dev/null 2>&1; then break; fi\n"
                    + "  if ! pidof \"$PKG\" >/dev/null 2>&1; then\n"
                    + "    if dumpsys package \"$PKG\" 2>/dev/null | grep -q \"stopped=true\"; then break; fi\n"
                    + "    am start-foreground-service -n \"$PKG/.PowerTapService\" >/dev/null 2>&1\n"
                    + "    echo \"$(date '+%m-%d %H:%M:%S') restart\" >> \"$DIR/watchdog.log\"\n"
                    + "    sleep 2\n"
                    + "  fi\n"
                    + "  sleep 3\n"
                    + "done\n";
            writeFile(script, body);

            // Stop any previous instance of this script first.
            killByPidFile(pid);
            // Detach from the app process; nohup keeps it alive after the app is killed.
            String cmd = "nohup /system/bin/sh " + shellQuote(script.getAbsolutePath())
                    + " </dev/null >/dev/null 2>&1 &";
            RootShell.exec(cmd, 4000L);
            Log.i(TAG, "root watchdog started");
        } catch (Throwable t) {
            Log.w(TAG, "root watchdog start failed", t);
        }
    }

    public static synchronized void stop(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            File dir = app.getFilesDir();
            writeFile(new File(dir, FLAG), "0");
            killByPidFile(new File(dir, PID));
            if (Boolean.TRUE.equals(RootShell.grantedCached())) {
                Log.i(TAG, "root watchdog stopped");
            }
        } catch (Throwable ignored) {
        }
    }

    private static void killByPidFile(File pidFile) {
        if (!pidFile.exists()) return;
        if (!Boolean.TRUE.equals(RootShell.grantedCached())) return;
        String p = shellQuote(pidFile.getAbsolutePath());
        RootShell.exec("if [ -f " + p + " ]; then kill $(cat " + p + ") 2>/dev/null; fi; rm -f " + p, 3000L);
    }
}
