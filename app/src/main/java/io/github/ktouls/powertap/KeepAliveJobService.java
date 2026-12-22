package io.github.ktouls.powertap;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;

/** Periodic JobScheduler job (15 min) that revives the foreground service if it was killed. */
public class KeepAliveJobService extends JobService {
    private static final String TAG = "PowerTap";

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            if (Prefs.getEnabled(this)) {
                KeepAliveScheduler.schedule(this);
                if (!PowerTapService.isServiceAlive()) {
                    Log.i(TAG, "keepalive job: service not alive, restarting");
                    PowerTapService.start(this);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "keepalive job failed", t);
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
