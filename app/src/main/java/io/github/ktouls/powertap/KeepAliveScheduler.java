package io.github.ktouls.powertap;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/**
 * Keep-alive helpers: a 60 second AlarmManager heartbeat and a 15 minute JobScheduler job
 * that both make sure the foreground service (and root helper) is still alive.
 */
public final class KeepAliveScheduler {
    private static final String TAG = "PowerTap";
    private static final int ALARM_REQUEST = 2001;
    private static final int JOB_ID = 2002;
    private static final long ALARM_INTERVAL_MS = 60_000L;
    private static final long JOB_INTERVAL_MS = 15 * 60_000L;

    private KeepAliveScheduler() {}

    public static void schedule(Context ctx) {
        scheduleAlarm(ctx);
        scheduleJob(ctx);
    }

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, KeepAliveReceiver.class).setAction(KeepAliveReceiver.ACTION_HEARTBEAT);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, ALARM_REQUEST, i, flags);
    }

    private static void scheduleAlarm(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmIntent(ctx);
            long trigger = SystemClock.elapsedRealtime() + ALARM_INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
            }
        } catch (Throwable t) {
            Log.w(TAG, "schedule alarm failed", t);
        }
    }

    private static void scheduleJob(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, KeepAliveJobService.class))
                    .setPersisted(true)
                    .setPeriodic(JOB_INTERVAL_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE);
            if (Build.VERSION.SDK_INT >= 24) {
                b.setImportantWhileForeground(false);
            }
            js.schedule(b.build());
        } catch (Throwable t) {
            Log.w(TAG, "schedule job failed", t);
        }
    }

    public static void cancel(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(alarmIntent(ctx));
        } catch (Throwable ignored) {
        }
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) {
        }
    }
}
