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
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that owns the power key through the root helper "powertapd".
 *
 * Power key gestures (main thread):
 *   single  -> inject KEY_POWER through the root helper's uinput device (lock / wake)
 *   double  -> run the double-press action (if a triple action is configured, waits for a 3rd press)
 *   triple  -> run the triple-press action
 *   long    -> our power menu (shutdown / reboot)
 *   volume + power -> inject KEY_SYSRQ (system screenshot)
 *
 * Back taps (double / triple) are detected by {@link BackTapDetector}.
 */
public class PowerTapService extends Service {
    private static final String TAG = "PowerTap";

    public static final String ACTION_START = "io.github.ktouls.powertap.action.START";
    public static final String ACTION_STOP = "io.github.ktouls.powertap.action.STOP";

    private static final String CHANNEL_ID = "powertap_status";
    private static final int NOTIFICATION_ID = 1001;
    private static final long LONG_PRESS_MS = 550L;

    private static volatile boolean sHelperRunning;
    private static volatile boolean sUinputReady;
    private static volatile boolean sServiceAlive;
    private static volatile boolean sShizukuSetupDone;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService actionExec = Executors.newSingleThreadExecutor();
    private Thread helperThread;
    private volatile boolean wantRunning;
    private volatile Process helperProcess;

    // Power key state machine, touched only on the main thread.
    private boolean keyDown;
    private boolean longFired;
    private boolean doubleFired;
    private boolean tripleFired;
    private boolean waitingSecond;
    private boolean waitingThird;
    private int clickCount;
    private long firstDownAt;
    private long secondDownAt;
    private Runnable longTask;
    private Runnable singleTask;
    private Runnable doubleTask;

    // Back tap detector.
    private BackTapDetector backTap;
    private long lastA11yAutoTry;

    public static boolean isHelperRunning() {
        return sHelperRunning;
    }

    public static boolean isServiceAlive() {
        return sServiceAlive;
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
        sServiceAlive = true;
        sShizukuSetupDone = false;
        createChannel();
        goForeground();
        backTap = new BackTapDetector(this, this::onBackTap);
        KeepAliveScheduler.schedule(this);
        main.postDelayed(sensorTick, 1500L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            Prefs.setEnabled(this, false);
            wantRunning = false;
            KeepAliveScheduler.cancel(this);
            RootWatchdog.stop(this);
            ShizukuWatchdog.stop(this);
            stopHelper();
            if (backTap != null) backTap.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        wantRunning = Prefs.getEnabled(this);
        if (wantRunning) {
            KeepAliveScheduler.schedule(this);
            startHelperIfNeeded();
        } else {
            stopHelper();
        }
        refreshBackTap();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sServiceAlive = false;
        wantRunning = false;
        stopHelper();
        main.removeCallbacksAndMessages(null);
        if (backTap != null) backTap.stop();
        actionExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (Prefs.getEnabled(this)) {
            KeepAliveScheduler.schedule(this);
            Log.i(TAG, "task removed, keepalive rescheduled");
        }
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
        sUinputReady = false;
    }

    private void helperLoop() {
        if (!RootShell.isRoot()) {
            Log.w(TAG, "helper: root not granted");
            return;
        }
        RootShell.setupPermissions(this);
        RootWatchdog.start(this);

        String path = getApplicationInfo().nativeLibraryDir + "/libpowertapd.so";
        if (!new File(path).exists()) {
            Log.e(TAG, "helper binary missing: " + path);
            return;
        }

        while (wantRunning) {
            Process p = null;
            try {
                ProcessBuilder pb = new ProcessBuilder(RootShell.suPath(), "-c",
                        path + " " + android.os.Process.myPid() + " " + android.os.Process.myUid());
                pb.redirectErrorStream(true);
                p = pb.start();
                helperProcess = p;
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.equals("UINPUT OK")) {
                        sUinputReady = true;
                        Log.i(TAG, "helper uinput ready");
                    } else if (line.startsWith("UINPUT ERR")) {
                        sUinputReady = false;
                        Log.w(TAG, "helper " + line);
                    } else if (line.startsWith("READY")) {
                        sHelperRunning = true;
                        Log.i(TAG, "helper " + line);
                    } else if (line.startsWith("GRABBED") || line.startsWith("ERR")) {
                        Log.i(TAG, "helper " + line);
                    } else if (line.equals("THAW")) {
                        // The app was frozen by an OEM freezer; the root helper just unfroze it.
                    } else if (line.equals("PWR DOWN")) {
                        main.post(this::onPowerDown);
                    } else if (line.equals("PWR UP")) {
                        main.post(this::onPowerUp);
                    } else if (line.equals("CHORD")) {
                        main.post(this::onChordPressed);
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
            sUinputReady = false;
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

    /** Sends a one-line command ("PWR" / "SYSRQ") to the helper's fast uinput injector. */
    private synchronized boolean helperCommand(String cmd) {
        Process p = helperProcess;
        if (p == null || !sUinputReady) return false;
        try {
            java.io.OutputStream os = p.getOutputStream();
            os.write((cmd + "\n").getBytes());
            os.flush();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "helperCommand failed: " + cmd, t);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Power key logic
    // ---------------------------------------------------------------------------------------------

    private void scheduleLong() {
        removeTask(longTask);
        longTask = null;
        final Runnable lt = new Runnable() {
            @Override
            public void run() {
                if (keyDown && !doubleFired && !tripleFired) {
                    longFired = true;
                    waitingSecond = false;
                    waitingThird = false;
                    clickCount = 0;
                    removeTask(singleTask);
                    singleTask = null;
                    removeTask(doubleTask);
                    doubleTask = null;
                    onLongPress();
                }
            }
        };
        longTask = lt;
        main.postDelayed(lt, LONG_PRESS_MS);
    }

    private void onPowerDown() {
        if (!wantRunning || !sHelperRunning) return;
        long now = SystemClock.uptimeMillis();
        int win = Prefs.getWindowMs(this);
        boolean tripleConfigured = !Prefs.ACTION_NONE.equals(
                Prefs.getAction(this, Prefs.TRIGGER_TRIPLE));

        if (waitingSecond && now - firstDownAt <= win) {
            // Second press inside the window.
            waitingSecond = false;
            removeTask(singleTask);
            singleTask = null;
            clickCount = 2;
            keyDown = true;
            longFired = false;
            secondDownAt = now;
            scheduleLong();
            if (tripleConfigured) {
                // Defer the double action until we know whether a 3rd press follows.
                waitingThird = true;
                return;
            }
            doubleFired = true;
            waitingThird = false;
            Log.i(TAG, "power double press");
            runTrigger(Prefs.TRIGGER_DOUBLE);
            return;
        }

        if (waitingThird && now - secondDownAt <= win) {
            // Third press inside the window -> triple action.
            waitingThird = false;
            removeTask(doubleTask);
            doubleTask = null;
            clickCount = 3;
            keyDown = true;
            longFired = false;
            tripleFired = true;
            Log.i(TAG, "power triple press");
            runTrigger(Prefs.TRIGGER_TRIPLE);
            return;
        }

        // New first press.
        waitingSecond = false;
        waitingThird = false;
        clickCount = 1;
        removeTask(singleTask);
        singleTask = null;
        removeTask(doubleTask);
        doubleTask = null;
        keyDown = true;
        longFired = false;
        doubleFired = false;
        tripleFired = false;
        firstDownAt = now;
        scheduleLong();
    }

    private void onPowerUp() {
        long now = SystemClock.uptimeMillis();
        keyDown = false;
        removeTask(longTask);
        longTask = null;
        if (longFired) {
            longFired = false;
            resetSequence();
            return;
        }
        if (doubleFired) {
            doubleFired = false;
            resetSequence();
            return;
        }
        if (tripleFired) {
            tripleFired = false;
            resetSequence();
            return;
        }
        final int win = Prefs.getWindowMs(this);

        if (waitingThird) {
            // Second press released; wait for a possible 3rd press.
            final long remaining = secondDownAt + win - now;
            if (remaining <= 0L) {
                waitingThird = false;
                fireDelayedDouble();
                resetSequence();
                return;
            }
            removeTask(doubleTask);
            doubleTask = new Runnable() {
                @Override
                public void run() {
                    if (waitingThird) {
                        waitingThird = false;
                        doubleTask = null;
                        fireDelayedDouble();
                        resetSequence();
                    }
                }
            };
            main.postDelayed(doubleTask, remaining);
            return;
        }

        // First press released: wait for a possible second press.
        final long remaining = firstDownAt + win - now;
        if (remaining <= 0L) {
            onSinglePress();
            resetSequence();
            return;
        }
        waitingSecond = true;
        removeTask(singleTask);
        singleTask = new Runnable() {
            @Override
            public void run() {
                if (waitingSecond) {
                    waitingSecond = false;
                    singleTask = null;
                    onSinglePress();
                    resetSequence();
                }
            }
        };
        main.postDelayed(singleTask, remaining);
    }

    private void fireDelayedDouble() {
        Log.i(TAG, "power double press");
        runTrigger(Prefs.TRIGGER_DOUBLE);
    }

    private void runTrigger(String trigger) {
        String action = Prefs.getAction(this, trigger);
        if (Prefs.ACTION_NONE.equals(action)) return;
        ActionExecutor.executeAsync(this, action, Prefs.getCustomUri(this, trigger));
    }

    private void resetSequence() {
        keyDown = false;
        waitingSecond = false;
        waitingThird = false;
        clickCount = 0;
        longFired = false;
        doubleFired = false;
        tripleFired = false;
        removeTask(longTask);
        longTask = null;
        removeTask(singleTask);
        singleTask = null;
        removeTask(doubleTask);
        doubleTask = null;
    }

    private void removeTask(Runnable r) {
        if (r != null) main.removeCallbacks(r);
    }

    private void onSinglePress() {
        Log.i(TAG, "power single press");
        // Fast path: let the root helper inject KEY_POWER through /dev/uinput.
        if (helperCommand("PWR")) return;
        actionExec.execute(() -> RootShell.exec("input keyevent 26", 5000L));
    }

    private void onLongPress() {
        Log.i(TAG, "power long press");
        final String cmd = "am start -n " + getPackageName()
                + "/io.github.ktouls.powertap.PowerMenuActivity";
        actionExec.execute(() -> {
            RootShell.exec("input keyevent 224", 5000L); // make sure the screen is on
            RootShell.exec(cmd, 5000L);
        });
    }

    /** Volume key + Power together: let the system take a screenshot (KEYCODE_SYSRQ). */
    private void onChordPressed() {
        Log.i(TAG, "power chord (volume + power) -> screenshot");
        resetSequence();
        if (helperCommand("SYSRQ")) return;
        actionExec.execute(() -> RootShell.exec("input keyevent 120", 5000L));
    }

    // ---------------------------------------------------------------------------------------------
    // Back tap (accelerometer)
    // ---------------------------------------------------------------------------------------------

    private final Runnable sensorTick = new Runnable() {
        @Override
        public void run() {
            refreshBackTap();
            maybeAutoEnableAccessibility();
            maybeShizukuSetup();
            main.postDelayed(this, 1500L);
        }
    };

    /** One-time Shizuku setup: battery whitelist / appops / permissions (keep-alive support). */
    private void maybeShizukuSetup() {
        if (sShizukuSetupDone) return;
        if (!ShizukuShell.isUsable()) return;
        sShizukuSetupDone = true;
        actionExec.execute(() -> {
            String pkg = getPackageName();
            ShizukuShell.exec("pm grant " + pkg + " android.permission.CAMERA", 4000L);
            ShizukuShell.exec("pm grant " + pkg + " android.permission.POST_NOTIFICATIONS", 4000L);
            ShizukuShell.exec("dumpsys deviceidle whitelist +" + pkg, 4000L);
            ShizukuShell.exec("appops set " + pkg + " RUN_IN_BACKGROUND allow", 4000L);
            ShizukuShell.exec("appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow", 4000L);
            ShizukuShell.exec("appops set " + pkg + " SCHEDULE_EXACT_ALARM allow", 4000L);
            ShizukuWatchdog.start(this);
            Log.i(TAG, "shizuku setup done");
        });
    }

    /** When Shizuku is authorized and our accessibility service is off, enable it via Shizuku. */
    private void maybeAutoEnableAccessibility() {
        if (PowerKeyAccessibilityService.isConnected()) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastA11yAutoTry < 4000L) return;
        if (!ShizukuShell.isUsable()) return;
        lastA11yAutoTry = now;
        actionExec.execute(() -> {
            boolean ok = AccessibilityEnabler.ensureEnabled(this);
            Log.i(TAG, "a11y auto-enable via shizuku: " + ok);
        });
    }

    private void refreshBackTap() {
        if (backTap == null) return;
        boolean want = wantRunning && Prefs.getEnabled(this);
        if (want) {
            boolean b2 = !Prefs.ACTION_NONE.equals(Prefs.getAction(this, Prefs.TRIGGER_BACK2));
            boolean b3 = !Prefs.ACTION_NONE.equals(Prefs.getAction(this, Prefs.TRIGGER_BACK3));
            want = b2 || b3;
        }
        if (want) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null || !pm.isInteractive()) want = false;
        }
        if (want) backTap.start();
        else backTap.stop();
    }

    private void onBackTap(int count) {
        final String trigger = count == 3 ? Prefs.TRIGGER_BACK3 : Prefs.TRIGGER_BACK2;
        Log.i(TAG, "backtap gesture count=" + count);
        runTrigger(trigger);
    }
}
