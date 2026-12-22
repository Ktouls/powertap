package io.github.ktouls.powertap;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * Thin wrapper around a root shell ("su -c"). KernelSU / Magisk / SuperSU are all supported:
 * we probe the common su locations once and remember the one that works.
 */
public final class RootShell {
    private static final String TAG = "PowerTap";
    private static final String[] SU_CANDIDATES = {
            "/system/bin/su", "su", "/system/xbin/su",
            "/data/adb/ksu/bin/su", "/data/adb/magisk/su", "/su/bin/su"
    };

    private static volatile String sSuPath;
    private static volatile Boolean sGranted;
    private static volatile long sLastAttempt;

    private static final class Result {
        final boolean ran;
        final int code;
        final String out;

        Result(boolean ran, int code, String out) {
            this.ran = ran;
            this.code = code;
            this.out = out;
        }
    }

    private RootShell() {}

    /** Last known state without touching su: null = not probed yet, FALSE = denied, TRUE = granted. */
    public static Boolean grantedCached() {
        return sGranted;
    }

    public static String suPath() {
        String p = sSuPath;
        return p != null ? p : "su";
    }

    private static Result run(String[] argv, long timeoutMs) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            p = pb.start();
            final InputStream is = p.getInputStream();
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                } catch (Throwable ignored) {
                }
            }, "powertap-root-reader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroy();
                try {
                    p.waitFor(300, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                }
                return new Result(false, -1, bos.toString("UTF-8"));
            }
            reader.join(300);
            return new Result(true, p.exitValue(), bos.toString("UTF-8").trim());
        } catch (Throwable t) {
            Log.w(TAG, "spawn failed " + argv[0] + ": " + t);
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return new Result(false, -1, "");
        }
    }

    private static boolean attemptRoot(long timeoutMs) {
        sLastAttempt = SystemClock.elapsedRealtime();
        for (String su : SU_CANDIDATES) {
            Result r = run(new String[]{su, "-c", "id -u"}, timeoutMs);
            Log.i(TAG, "probe " + su + " ran=" + r.ran + " code=" + r.code + " out=" + r.out);
            if (!r.ran) {
                // Binary not found / could not start: try the next candidate.
                continue;
            }
            String first = r.out == null ? "" : r.out.trim();
            int nl = first.indexOf('\n');
            if (nl >= 0) first = first.substring(0, nl).trim();
            if (r.code == 0 && "0".equals(first)) {
                sSuPath = su;
                sGranted = true;
                Log.i(TAG, "root granted via " + su);
                return true;
            }
            // su exists but the request was denied or failed: do not hammer other su binaries.
            break;
        }
        sGranted = false;
        Log.w(TAG, "root not granted");
        return false;
    }

    /** Try to obtain root (may display the root manager's prompt). Throttled after a denial. */
    public static synchronized boolean isRoot() {
        if (Boolean.TRUE.equals(sGranted)) return true;
        long now = SystemClock.elapsedRealtime();
        if (sGranted != null && now - sLastAttempt < 15000L) return false;
        return attemptRoot(30000L);
    }

    /** Explicit request from the UI: bypass the throttle. */
    public static synchronized boolean requestRoot(long timeoutMs) {
        if (Boolean.TRUE.equals(sGranted)) return true;
        return attemptRoot(timeoutMs);
    }

    /** Runs a command through root and returns its merged stdout/stderr. */
    public static String exec(String command, long timeoutMs) {
        if (!isRoot()) return "";
        Result r = run(new String[]{suPath(), "-c", command}, timeoutMs);
        return r.out == null ? "" : r.out;
    }

    /** Quotes a string as a single shell argument. */
    public static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** Grants the runtime permissions the app needs (CAMERA for the torch) and relaxes battery limits. */
    public static void setupPermissions(Context ctx) {
        if (!isRoot()) return;
        String pkg = ctx.getPackageName();
        exec("pm grant " + pkg + " android.permission.CAMERA", 6000L);
        exec("pm grant " + pkg + " android.permission.POST_NOTIFICATIONS", 6000L);
        exec("dumpsys deviceidle whitelist +" + pkg, 6000L);
        exec("appops set " + pkg + " RUN_IN_BACKGROUND allow", 6000L);
    }
}
