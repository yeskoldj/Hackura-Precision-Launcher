package com.ysk.hackuracast;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Lightweight daily background update check using Android's native JobScheduler.
 * Runs at most once every 24h when internet is available, zero persistent background wake cost.
 */
public final class UpdateCheckJobService extends JobService {
    static final int JOB_ID = 4042;

    @Override
    public boolean onStartJob(final JobParameters params) {
        AppUpdater.checkAsync(getApplicationContext(), false, new Runnable() {
            @Override public void run() {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true; // reschedule if interrupted
    }
}
