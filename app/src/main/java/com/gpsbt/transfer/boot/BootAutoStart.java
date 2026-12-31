package com.gpsbt.transfer.boot;

import android.content.Context;

import com.gpsbt.transfer.link.Role;
import com.gpsbt.transfer.service.GpsOutputService;
import com.gpsbt.transfer.service.ReceiveService;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.util.Prefs;

public final class BootAutoStart {

    private static volatile boolean attempted;

    private BootAutoStart() {
    }

    static boolean shouldAutoStart(boolean switchOn, boolean alreadyAttempted,
                                   boolean serviceRunning, boolean prereqOk) {
        if (!switchOn) {
            return false;
        }
        if (alreadyAttempted) {
            return false;
        }
        if (!prereqOk) {
            return false;
        }
        return !serviceRunning;
    }

    public static boolean tryStart(Context context) {
        Prefs prefs = Prefs.get(context);
        if (!prefs.isAutoStartOnBoot()) {
            return false;
        }

        if (prefs.getRole() == Role.RECEIVE) {
            String receiveBlocked = ReceiveService.prerequisiteFailure(context);
            if (receiveBlocked != null) {
                BootNotifier.reportBlocked(context, receiveBlocked);
                return false;
            }
            if (attempted || ReceiveService.isRunning()) {
                return false;
            }
            attempted = true;
            LogBus.get().log(LogBus.Level.INFO, "界面冷启动，自动开始接收");
            ReceiveService.start(context, prefs.getLastServerHost(), prefs.getLastServerPort());
            return true;
        }

        String blocked = GpsOutputService.prerequisiteFailure(context);
        if (blocked != null) {
            BootNotifier.reportBlocked(context, blocked);
            return false;
        }

        if (!shouldAutoStart(true, attempted, GpsOutputService.isRunning(), true)) {
            return false;
        }
        attempted = true;

        LogBus.get().log(LogBus.Level.INFO, "界面冷启动，自动开始传输");
        GpsOutputService.startFromUi(context, prefs.getMode(), prefs.getLastDeviceMac());
        return true;
    }
}
