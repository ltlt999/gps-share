package com.gpsbt.transfer.boot;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import com.gpsbt.transfer.link.Role;
import com.gpsbt.transfer.service.GpsOutputService;
import com.gpsbt.transfer.service.ReceiveService;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.util.Prefs;

public class ServiceWatchdog extends JobService {

    private static final int JOB_ID = 3001;
    private static final long INTERVAL_MILLIS = 15 * 60 * 1000L;

    public static void schedule(Context context) {
        JobScheduler scheduler =
                (JobScheduler) context.getApplicationContext()
                        .getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) {
            return;
        }
        JobInfo job = new JobInfo.Builder(JOB_ID,
                new ComponentName(context.getApplicationContext(), ServiceWatchdog.class))
                .setPersisted(true)
                .setPeriodic(INTERVAL_MILLIS)
                .build();
        scheduler.schedule(job);
    }

    public static void cancel(Context context) {
        JobScheduler scheduler =
                (JobScheduler) context.getApplicationContext()
                        .getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler != null) {
            scheduler.cancel(JOB_ID);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        Prefs prefs = Prefs.get(this);
        if (!prefs.isServiceWanted()) {
            return false;
        }
        if (prefs.getRole() == Role.RECEIVE) {
            if (!ReceiveService.isRunning()) {
                String blocked = ReceiveService.prerequisiteFailure(this);
                if (blocked == null) {
                    LogBus.get().log(LogBus.Level.WARN, "看门狗：接收服务已不在运行，自动拉起");
                    ReceiveService.start(this, prefs.getLastServerHost(), prefs.getLastServerPort());
                }
            }
        } else if (!GpsOutputService.isRunning()) {
            String blocked = GpsOutputService.prerequisiteFailure(this);
            if (blocked == null) {
                LogBus.get().log(LogBus.Level.WARN, "看门狗：发送服务已不在运行，自动拉起");
                GpsOutputService.startFromBoot(this, prefs.getMode(), prefs.getLastDeviceMac());
            }
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
