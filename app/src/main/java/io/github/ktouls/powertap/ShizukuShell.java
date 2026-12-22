package io.github.ktouls.powertap;

import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;

/**
 * Optional Shizuku bridge for devices without root: gives the app ADB-shell level
 * privileges (uid 2000) to run "am start", "input keyevent", "wm dismiss-keyguard", etc.
 *
 * The Shizuku SDK is bundled under app/libs.  Permission must be granted by the user
 * through the Shizuku manager (requestPermission shows Shizuku's own dialog).
 */
public final class ShizukuShell {
    private static final String TAG = "PowerTap";
    public static final int PERMISSION_REQUEST_CODE = 1001;

    private static volatile long sLastPing;
    private static volatile boolean sPingResult;

    private ShizukuShell() {}

    public static boolean ping() {
        long now = SystemClock.uptimeMillis();
        if (now - sLastPing > 1500L || now < sLastPing) {
            try {
                sPingResult = Shizuku.pingBinder();
            } catch (Throwable t) {
                sPingResult = false;
            }
            sLastPing = now;
        }
        return sPingResult;
    }

    public static boolean isPermissionGranted() {
        try {
            if (!ping()) return false;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when Shizuku is running and this app has been granted permission. */
    public static boolean isUsable() {
        return isPermissionGranted();
    }

    public static void requestPermission() {
        try {
            if (ping()) Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
        } catch (Throwable t) {
            Log.w(TAG, "shizuku requestPermission failed", t);
        }
    }

    private static Process newProcess(String command) throws Throwable {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", command}, null, null);
    }

    /** Runs a shell command with Shizuku privileges; returns merged stdout (empty on failure). */
    public static String exec(String command, long timeoutMs) {
        if (!isPermissionGranted()) return "";
        Process p = null;
        try {
            p = newProcess(command);
            final InputStream is = p.getInputStream();
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                } catch (Throwable ignored) {
                }
            }, "powertap-shizuku-reader");
            reader.setDaemon(true);
            reader.start();

            long deadline = SystemClock.uptimeMillis() + timeoutMs;
            boolean finished = false;
            while (SystemClock.uptimeMillis() < deadline) {
                try {
                    p.exitValue();
                    finished = true;
                    break;
                } catch (IllegalThreadStateException e) {
                    try {
                        Thread.sleep(20L);
                    } catch (InterruptedException ie) {
                        break;
                    }
                }
            }
            if (!finished) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            reader.join(200L);
            return bos.toString("UTF-8").trim();
        } catch (Throwable t) {
            Log.w(TAG, "shizuku exec failed: " + command, t);
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return "";
        }
    }
}
