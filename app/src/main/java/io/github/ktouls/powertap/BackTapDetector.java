package io.github.ktouls.powertap;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * Accelerometer based "back tap" detector (轻敲手机背面).
 *
 * A tap is a short, sharp dynamic-acceleration impulse that follows a quiet period.
 * Taps are combined into double / triple tap gestures.  The service only keeps the
 * sensor registered while the screen is on and at least one back-tap action is set.
 */
public class BackTapDetector implements SensorEventListener {
    public interface Listener {
        void onBackTap(int count); // 2 or 3
    }

    private static final String TAG = "PowerTap";

    private static final float TAP_PEAK = 5.5f;       // m/s^2 dynamic peak
    private static final float QUIET_LEVEL = 1.2f;    // below this is "quiet"
    private static final long IMPULSE_MAX_MS = 140;   // max impulse duration
    private static final long QUIET_FIRST_MS = 120;   // quiet required before the first tap
    private static final long QUIET_BETWEEN_MS = 20;  // quiet required between chained taps
    private static final long RISE_MAX_MS = 90;       // time from quiet->motion to peak
    private static final long TAP_GAP_MAX_MS = 420;   // max gap between consecutive taps
    private static final long TRIPLE_WAIT_MS = 360;   // wait for a 3rd tap when triple is configured

    private final Context app;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SensorManager sm;
    private Sensor sensor;
    private boolean running;

    // detection state
    private float gMag = 9.81f;
    private boolean motion;
    private long motionStart;
    private long quietSince;
    private long quietBefore;
    private boolean burstUsed;
    private boolean inImpulse;
    private long impulseStart;
    private float impulsePeak;

    // tap sequence state
    private int tapCount;
    private long lastTapTime;
    private Runnable doubleTask;
    private Runnable resetTask;

    public BackTapDetector(Context ctx, Listener listener) {
        this.app = ctx.getApplicationContext();
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        if (sm == null) sm = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        if (sensor == null) sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (sensor == null) return;
        gMag = 9.81f;
        motion = false;
        inImpulse = false;
        burstUsed = false;
        quietSince = SystemClock.uptimeMillis();
        tapCount = 0;
        cancelTasks();
        boolean ok = sm.registerListener(this, sensor, 10000, handler);
        running = ok;
        Log.i(TAG, "backtap sensor " + (ok ? "started" : "register failed"));
    }

    public void stop() {
        if (!running) return;
        running = false;
        if (sm != null) sm.unregisterListener(this);
        cancelTasks();
        tapCount = 0;
        Log.i(TAG, "backtap sensor stopped");
    }

    public boolean isRunning() {
        return running;
    }

    private void cancelTasks() {
        handler.removeCallbacksAndMessages(null);
        doubleTask = null;
        resetTask = null;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        float mag = (float) Math.sqrt(x * x + y * y + z * z);
        long now = SystemClock.uptimeMillis();
        gMag = gMag * 0.92f + mag * 0.08f;
        float dyn = Math.abs(mag - gMag);

        if (dyn < QUIET_LEVEL) {
            if (motion) {
                motion = false;
                burstUsed = false;
                quietSince = now;
            }
            if (inImpulse) finishImpulse(now);
        } else {
            if (!motion) {
                motion = true;
                motionStart = now;
                quietBefore = now - quietSince;
                burstUsed = false;
            }
            if (!inImpulse && !burstUsed && dyn > TAP_PEAK && (now - motionStart) <= RISE_MAX_MS) {
                long need = tapCount >= 1 ? QUIET_BETWEEN_MS : QUIET_FIRST_MS;
                if (quietBefore >= need) {
                    inImpulse = true;
                    impulseStart = now;
                    impulsePeak = dyn;
                    burstUsed = true;
                }
            }
            if (inImpulse) {
                if (dyn > impulsePeak) impulsePeak = dyn;
                if ((now - impulseStart) > IMPULSE_MAX_MS) finishImpulse(now);
            }
        }
    }

    private void finishImpulse(long now) {
        inImpulse = false;
        long dur = now - impulseStart;
        if (impulsePeak >= TAP_PEAK && dur <= IMPULSE_MAX_MS) {
            handleTap(now, impulsePeak, dur);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void handleTap(long now, float peak, long dur) {
        Log.i(TAG, "btap impulse peak=" + String.format(java.util.Locale.US, "%.1f", peak)
                + " dur=" + dur + "ms count=" + (tapCount + 1));
        if (tapCount >= 1 && tapCount < 3 && now - lastTapTime <= TAP_GAP_MAX_MS) {
            tapCount++;
        } else {
            tapCount = 1;
        }
        lastTapTime = now;

        if (tapCount == 1) {
            scheduleReset();
        } else if (tapCount == 2) {
            cancelReset();
            boolean tripleEnabled = !Prefs.ACTION_NONE.equals(Prefs.getAction(app, Prefs.TRIGGER_BACK3));
            if (tripleEnabled) {
                cancelDouble();
                doubleTask = new Runnable() {
                    @Override
                    public void run() {
                        doubleTask = null;
                        if (tapCount == 2) {
                            tapCount = 0;
                            listener.onBackTap(2);
                        }
                    }
                };
                handler.postDelayed(doubleTask, TRIPLE_WAIT_MS);
            } else {
                tapCount = 0;
                listener.onBackTap(2);
            }
        } else if (tapCount == 3) {
            cancelDouble();
            cancelReset();
            tapCount = 0;
            listener.onBackTap(3);
        } else {
            tapCount = 0;
        }
    }

    private void scheduleReset() {
        cancelReset();
        resetTask = new Runnable() {
            @Override
            public void run() {
                resetTask = null;
                if (tapCount == 1 && SystemClock.uptimeMillis() - lastTapTime >= TAP_GAP_MAX_MS) {
                    tapCount = 0;
                }
            }
        };
        handler.postDelayed(resetTask, TAP_GAP_MAX_MS + 30);
    }

    private void cancelReset() {
        if (resetTask != null) {
            handler.removeCallbacks(resetTask);
            resetTask = null;
        }
    }

    private void cancelDouble() {
        if (doubleTask != null) {
            handler.removeCallbacks(doubleTask);
            doubleTask = null;
        }
    }
}
