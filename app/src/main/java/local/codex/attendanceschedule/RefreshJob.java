package local.codex.attendanceschedule;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RefreshJob extends JobService {
    private static final int JOB_ID = 19;
    private static final long DAY_MILLIS = 24L * 60 * 60 * 1000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static boolean fetching;

    private JobParameters active;

    static void ensureScheduled(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(JOB_ID) == null) {
            scheduler.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, RefreshJob.class))
                    .setPeriodic(DAY_MILLIS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build());
        }
    }

    static boolean isFetching() {
        return fetching;
    }

    static void fetch(Context context, Runnable finished) {
        if (fetching) {
            return;
        }
        fetching = true;
        Context app = context.getApplicationContext();
        NETWORK.execute(() -> {
            try {
                WorkdayCalendar.refresh(app);
            } finally {
                MAIN.post(() -> {
                    fetching = false;
                    try {
                        ScheduleController.reschedule(app);
                    } finally {
                        if (finished != null) {
                            finished.run();
                        }
                    }
                });
            }
        });
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (isFetching()) {
            return false;
        }
        active = params;
        fetch(this, () -> {
            if (active == params) {
                active = null;
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (active == params) {
            active = null;
        }
        return true;
    }
}
