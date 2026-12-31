package com.gpsbt.transfer.boot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.gpsbt.transfer.link.Role;
import com.gpsbt.transfer.service.GpsOutputService;
import com.gpsbt.transfer.service.ReceiveService;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.util.Prefs;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class BootReceiver extends BroadcastReceiver {

    private static final Set<String> BOOT_ACTIONS = new HashSet<String>(Arrays.asList(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"));

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null || !BOOT_ACTIONS.contains(action)) {
            return;
        }
        Prefs prefs = Prefs.get(context);
        if (!prefs.isAutoStartOnBoot()) {
            LogBus.get().log(LogBus.Level.INFO, "开机自动传输未开启，跳过");
            return;
        }

        boolean receive = prefs.getRole() == Role.RECEIVE;
        if (receive ? ReceiveService.isRunning() : GpsOutputService.isRunning()) {
            LogBus.get().log(LogBus.Level.INFO, "传输已在运行，跳过重复启动");
            return;
        }

        String blocked = receive
                ? ReceiveService.prerequisiteFailure(context)
                : GpsOutputService.prerequisiteFailure(context);
        if (blocked != null) {
            BootNotifier.reportBlocked(context, blocked);
            return;
        }

        LogBus.get().log(LogBus.Level.INFO, "收到开机广播（" + action + "），启动自动"
                + (receive ? "接收" : "传输"));
        if (receive) {
            ReceiveService.start(context, prefs.getLastServerHost(), prefs.getLastServerPort());
        } else {
            GpsOutputService.startFromBoot(context, prefs.getMode(), prefs.getLastDeviceMac());
        }
    }
}
