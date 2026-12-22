package io.github.ktouls.powertap;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

/**
 * Foreground service that owns the power key through the root helper "powertapd".
 *
 * Key handling (all on the main thread):
 *   single press  -> re-inject KEYCODE_POWER through root, so the system does its normal thing
 *                    (turn screen off / wake up)
 *   double press  -> run the configured action
 *   long press    -> show our power menu (shutdown / reboot)
 */
public class PowerTapService extends Service {
    private static final String TAG = "PowerTap";

    public static final String ACTION_START = "io.github.ktouls.powertap.action.START";
    public static final String ACTION_STOP = "io.github.ktouls.powertap.action.STOP";

    private static final String CHANNEL_ID = "powertap_status";
    private static final int NOTIFICATION_ID = 1001;
    private static final long LONG_PRESS_MS = 550L;

    private static volatile boolean sHelperRunning;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread helperThread;
    private volatile boolean wantRunning;
    private volatile Process helperProcess;

    // Power key state machine, touched only on the main thread.
    private boolean keyDown;
    private boolean longFired;
    private boolean doubleFired;
    private boolean waitingSecond;
    private boolean ignoreThisPress;
    private long upAt;
    private long suppressUntil;
    private Runnable longTask;
    private Runnable singleTask;

    public static boolean isHelperRunning() {
        return sHelperRunning;
    }

    public static void start(Context ctx) {
        try {
            Intent i = new Intent(ctx, PowerTapService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "service start failed", t);
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.startService(new Intent(ctx, PowerTapService.class).setAction(ACTION_STOP));
        } catch (Throwable t) {
            try {
                ctx.stopService(new Intent(ctx, PowerTapService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Torch.init(this);
        goForeground();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            Prefs.setEnabled(this, false);
            wantRunning = false;
            stopHelper();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        wantRunning = Prefs.getEnabled(this);
        if (wantRunning) startHelperIfNeeded();
        else stopHelper();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        wantRunning = false;
        stopHelper();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------------------------------------------------------------------------------------
    // Foreground notification
    // ---------------------------------------------------------------------------------------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.notif_channel_desc));
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void goForeground() {
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed", t);
        }
    }

    private Notification buildNotification() {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), piFlags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PowerTapService.class).setAction(ACTION_STOP), piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_power)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        getString(R.string.notif_stop), stop).build());
        return b.build();
    }

    // ---------------------------------------------------------------------------------------------
    // Root helper process (powertapd)
    // ---------------------------------------------------------------------------------------------

    private synchronized void startHelperIfNeeded() {
        if (!wantRunning) return;
        if (helperThread != null && helperThread.isAlive()) return;
        helperThread = new Thread(this::helperLoop, "powertap-helper");
        helperThread.start();
    }

    private void stopHelper() {
        Process p = helperProcess;
        helperProcess = null;
        if (p != null) {
            try {
                p.destroy();
            } catch (Throwable ignored) {
            }
        }
        sHelperRunning = false;
    }

    private void helperLoop() {
        if (!RootShell.isRoot()) {
            Log.w(TAG, "helper: root not granted");
            return;
        }
        RootShell.setupPermissions(this);

        String path = getApplicationInfo().nativeLibraryDir + "/libpowertapd.so";
        if (!new File(path).exists()) {
            Log.e(TAG, "helper binary missing: " + path);
            return;
        }

        while (wantRunning) {
            Process p = null;
            try {
                ProcessBuilder pb = new ProcessBuilder(RootShell.suPath(), "-c", path);
                pb.redirectErrorStream(true);
                p = pb.start();
                helperProcess = p;
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("READY")) {
                        sHelperRunning = true;
                        Log.i(TAG, "helper " + line);
                    } else if (line.startsWith("GRABBED") || line.startsWith("ERR")) {
                        Log.i(TAG, "helper " + line);
                    } else if (line.equals("PWR DOWN")) {
                        main.post(this::onPowerDown);
                    } else if (line.equals("PWR UP")) {
                        main.post(this::onPowerUp);
                    } else if (!line.trim().isEmpty()) {
                        Log.i(TAG, "helper-out: " + line);
                    }
                }
                int code = p.waitFor();
                Log.i(TAG, "helper exited code=" + code);
            } catch (Throwable t) {
                Log.e(TAG, "helper error", t);
            }
            sHelperRunning = false;
            helperProcess = null;
            if (!wantRunning) break;
            if (!Boolean.TRUE.equals(RootShell.grantedCached())) break;
            try {
                Thread.sleep(1500L);
            } catch (InterruptedException e) {
                break;
            }
        }
        sHelperRunning = false;
        Log.i(TAG, "helper loop finished");
    }

    // ---------------------------------------------------------------------------------------------
    // Power key logic
    // ---------------------------------------------------------------------------------------------

    private void onPowerDown() {
        if (!wantRunning || !sHelperRunning) return;
        long now = SystemClock.uptimeMillis();
        if (now < suppressUntil) {
            ignoreThisPress = true;
            return;
        }
        int win = Prefs.getWindowMs(this);
        if (waitingSecond && now - upAt <= win) {
            // Second press inside the window -> double press.
            waitingSecond = false;
            removeTask(singleTask);
            singleTask = null;
            removeTask(longTask);
            longTask = null;
            doubleFired = true;
            keyDown = true;
            longFired = false;
            suppressUntil = now + win;
            Log.i(TAG, "power double press");
            ActionExecutor.executeAsync(this, Prefs.getAction(this), Prefs.getCustomUri(this));
            return;
        }
        // New first press.
        waitingSecond = false;
        removeTask(singleTask);
        singleTask = null;
        keyDown = true;
        longFired = false;
        doubleFired = false;
        final Runnable lt = new Runnable() {
            @Override
            public void run() {
                if (keyDown && !doubleFired && !longFired) {
                    longFired = true;
                    onLongPress();
                }
            }
        };
        longTask = lt;
        main.postDelayed(lt, LONG_PRESS_MS);
    }

    private void onPowerUp() {
        if (ignoreThisPress) {
            ignoreThisPress = false;
            return;
        }
        long now = SystemClock.uptimeMillis();
        keyDown = false;
        removeTask(longTask);
        longTask = null;
        if (longFired) {
            longFired = false;
            return;
        }
        if (doubleFired) {
            doubleFired = false;
            return;
        }
        waitingSecond = true;
        upAt = now;
        final int win = Prefs.getWindowMs(this);
        final Runnable st = new Runnable() {
            @Override
            public void run() {
                if (waitingSecond) {
                    waitingSecond = false;
                    singleTask = null;
                    onSinglePress();
                }
            }
        };
        singleTask = st;
        main.postDelayed(st, win);
    }

    private void removeTask(Runnable r) {
        if (r != null) main.removeCallbacks(r);
    }

    private void onSinglePress() {
        Log.i(TAG, "power single press");
        RootShell.exec("input keyevent 26", 5000L); // KEYCODE_POWER -> normal system behaviour
    }

    private void onLongPress() {
        Log.i(TAG, "power long press");
        RootShell.exec("input keyevent 224", 5000L); // make sure the screen is on
        RootShell.exec("am start -n " + getPackageName() + "/io.github.ktouls.powertap.PowerMenuActivity", 5000L);
    }
}
