package io.github.ktouls.powertap;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Non-root fallback: observes the power key through the accessibility key-event filter.
 *
 * The events are only observed (never consumed), so single press, long press and the
 * volume+power screenshot keep their native system behaviour.  Double / triple press
 * simply trigger the configured actions.  Root mode (the EVIOCGRAB helper) has priority;
 * this service ignores key events while the root helper is running.
 *
 * Note: some OEM ROMs (e.g. HyperOS) do not deliver KEYCODE_POWER to accessibility key
 * filters.  On such devices the accessibility mode can only provide back-tap gestures.
 */
public class PowerKeyAccessibilityService extends AccessibilityService {
    private static final String TAG = "PowerTap";
    private static volatile boolean sConnected;

    private final Handler main = new Handler(Looper.getMainLooper());

    private boolean waitingSecond;
    private boolean waitingThird;
    private long firstDownAt;
    private long secondDownAt;
    private int clickCount;
    private Runnable resetTask;
    private Runnable doubleTask;

    public static boolean isConnected() {
        return sConnected;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
        sConnected = true;
        Log.i(TAG, "a11y connected");
        // The system restarts a bound accessibility service process; make sure our service comes back too.
        try {
            if (Prefs.getEnabled(this)) PowerTapService.start(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        if (!sConnected) return false;
        if (event.getKeyCode() != KeyEvent.KEYCODE_POWER) return false;
        // Root helper has priority for the power key.
        if (PowerTapService.isHelperRunning()) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            onPowerDown();
        }
        // Never consume: let the system handle single press / long press / screenshots.
        return false;
    }

    private void onPowerDown() {
        long now = SystemClock.uptimeMillis();
        final int win = Prefs.getWindowMs(this);
        boolean tripleConfigured = !Prefs.ACTION_NONE.equals(
                Prefs.getAction(this, Prefs.TRIGGER_TRIPLE));

        if (waitingSecond && now - firstDownAt <= win) {
            waitingSecond = false;
            removeTask(resetTask);
            resetTask = null;
            secondDownAt = now;
            clickCount = 2;
            if (tripleConfigured) {
                waitingThird = true;
                postDoubleTimer(win);
            } else {
                clickCount = 0;
                fire(Prefs.TRIGGER_DOUBLE);
            }
            return;
        }
        if (waitingThird && now - secondDownAt <= win) {
            waitingThird = false;
            removeTask(doubleTask);
            doubleTask = null;
            clickCount = 0;
            fire(Prefs.TRIGGER_TRIPLE);
            return;
        }

        // New first press.
        waitingSecond = false;
        waitingThird = false;
        removeTask(resetTask);
        removeTask(doubleTask);
        resetTask = null;
        doubleTask = null;
        clickCount = 1;
        firstDownAt = now;
        waitingSecond = true;
        resetTask = new Runnable() {
            @Override
            public void run() {
                resetTask = null;
                if (waitingSecond) {
                    waitingSecond = false;
                    clickCount = 0;
                }
            }
        };
        main.postDelayed(resetTask, win);
    }

    private void postDoubleTimer(long delayMs) {
        removeTask(doubleTask);
        doubleTask = new Runnable() {
            @Override
            public void run() {
                doubleTask = null;
                if (waitingThird) {
                    waitingThird = false;
                    clickCount = 0;
                    fire(Prefs.TRIGGER_DOUBLE);
                }
            }
        };
        main.postDelayed(doubleTask, delayMs);
    }

    private void fire(String trigger) {
        String action = Prefs.getAction(this, trigger);
        if (Prefs.ACTION_NONE.equals(action)) return;
        Log.i(TAG, "a11y power " + trigger + " press");
        ActionExecutor.executeAsync(this, action, Prefs.getCustomUri(this, trigger));
    }

    private void removeTask(Runnable r) {
        if (r != null) main.removeCallbacks(r);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        sConnected = false;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
