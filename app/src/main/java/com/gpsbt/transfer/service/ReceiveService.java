package com.gpsbt.transfer.service;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.gpsbt.transfer.MainActivity;
import com.gpsbt.transfer.R;
import com.gpsbt.transfer.boot.BootNotifier;
import com.gpsbt.transfer.boot.ServiceWatchdog;
import com.gpsbt.transfer.bt.BluetoothLinkManager;
import com.gpsbt.transfer.engine.LocationProvider;
import com.gpsbt.transfer.link.Peer;
import com.gpsbt.transfer.link.Transport;
import com.gpsbt.transfer.net.NetworkTargets;
import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.rx.BluetoothNmeaClient;
import com.gpsbt.transfer.rx.MockLocationInjector;
import com.gpsbt.transfer.rx.NmeaClient;
import com.gpsbt.transfer.rx.ReceiveLink;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.state.TransmitStats;
import com.gpsbt.transfer.state.TransmitterState;
import com.gpsbt.transfer.ui.view.SatelliteRadarView;
import com.gpsbt.transfer.util.Formatters;
import com.gpsbt.transfer.util.Prefs;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ReceiveService extends Service {

    public static final String ACTION_START = "com.gpsbt.transfer.action.RECEIVE_START";
    public static final String ACTION_STOP = "com.gpsbt.transfer.action.RECEIVE_STOP";
    public static final String EXTRA_HOST = "com.gpsbt.transfer.extra.HOST";
    public static final String EXTRA_PORT = "com.gpsbt.transfer.extra.PORT";

    private static final int NOTIFICATION_ID = 1002;
    private static final String CHANNEL_ID = "gps_share_receive";

    private static volatile boolean running;
    private static volatile ReceiveService instance;

    private Prefs prefs;
    private TransmitterState state;
    private TransmitStats stats;
    private ReceiveLink client;
    private MockLocationInjector injector;
    private final MockLocationInjector.FailureListener injectionFailureListener =
            new MockLocationInjector.FailureListener() {
                @Override
                public void onInjectionFailed(String message) {
                    LogBus.get().log(LogBus.Level.ERROR, "定位注入连续失败：" + message);
                    state.setStatusText(getString(R.string.receive_inject_failed));
                    injectionFailed = true;
                    refreshNotification();
                }
            };
    private volatile boolean injectionFailed;
    private String host;
    private int port;
    private boolean stopped;
    private String runningConfig = "";
    private String bluetoothTargetLabel = "";
    private long rateWindowStart;
    private long rateWindowPositions;
    private long lastNotificationAt;

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context context, String host, int port) {
        Intent intent = new Intent(context, ReceiveService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_PORT, port);
        Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent);
        } else {
            app.startService(intent);
        }
    }

    public static void stop(Context context) {
        ReceiveService local = instance;
        if (local == null) {
            LogBus.get().log(LogBus.Level.INFO, "接收本就未在运行，无需停止");
            return;
        }
        local.stopSelfSafely(true);
    }

    public static String prerequisiteFailure(Context context) {
        if (!LocationProvider.hasPermission(context)) {
            return context.getString(R.string.boot_reason_location);
        }
        Prefs prefs = Prefs.get(context);
        if (prefs.getTransport() == Transport.BLUETOOTH) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                return context.getString(R.string.boot_reason_bluetooth_permission);
            }
            if (BluetoothAdapter.getDefaultAdapter() == null) {
                return context.getString(R.string.boot_reason_no_bluetooth);
            }
            if (prefs.getReceiveDeviceMac().isEmpty()) {
                return context.getString(R.string.receive_device_required);
            }
        }
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = Prefs.get(this);
        state = TransmitterState.get();
        stats = new TransmitStats();
        state.setStats(stats);
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean systemRestart = intent == null;
        if (!systemRestart && !ACTION_START.equals(intent.getAction())) {
            LogBus.get().log(LogBus.Level.INFO, "用户停止接收");
            stopSelfSafely(true);
            return START_NOT_STICKY;
        }
        if (systemRestart) {
            LogBus.get().log(LogBus.Level.INFO, "接收服务被系统回收，按上次配置自动恢复");
            host = prefs.getLastServerHost();
            port = prefs.getLastServerPort();
        } else {
            host = intent.getStringExtra(EXTRA_HOST);
            if (host == null) {
                host = "";
            }
            host = host.trim();
            port = intent.getIntExtra(EXTRA_PORT, prefs.getLastServerPort());
        }

        String blocked = prerequisiteFailure(this);
        if (blocked != null) {
            LogBus.get().log(LogBus.Level.ERROR, "接收无法启动：" + blocked);
            BootNotifier.reportBlocked(this, blocked);
            stopSelf();
            return START_NOT_STICKY;
        }

        String config = currentConfig();
        if (running && config.equals(runningConfig)) {
            LogBus.get().log(LogBus.Level.INFO, "接收配置未变，忽略重复的启动请求");
            return START_NOT_STICKY;
        }

        try {
            goForeground();
        } catch (SecurityException e) {
            LogBus.get().log(LogBus.Level.ERROR, "前台服务启动被拒绝：" + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }

        stopExisting();
        stopped = false;
        running = true;
        runningConfig = config;
        state.setPhase(TransmitterState.Phase.RUNNING);
        state.setStatusText(initialStatus());

        injector = new MockLocationInjector(this);
        injector.setFailureListener(injectionFailureListener);
        if (!injector.start()) {
            state.setStatusText(getString(R.string.receive_mock_denied));
        } else {
            state.setStatusText(host.isEmpty() && prefs.getTransport() != Transport.BLUETOOTH
                    ? "已就绪，正在等待热点连接…" : "已就绪，" + initialStatus());
        }

        client = createLink();
        client.start();
        refreshNotification();

        prefs.setServiceWanted(true);
        ServiceWatchdog.schedule(this);
        return START_STICKY;
    }

    private void stopExisting() {
        if (client != null) {
            client.stop();
            client = null;
        }
        if (injector != null) {
            injector.stop();
            injector = null;
        }
        state.setPeers(null);
        rateWindowStart = 0L;
        rateWindowPositions = 0L;
        stats.rateHz = 0d;
        stats.sentences = 0L;
        stats.bytes = 0L;
        stats.frames = 0L;
        stats.startedAt = 0L;
    }

    private void updateReceiveRate(long now) {
        if (rateWindowStart == 0L) {
            rateWindowStart = now;
            rateWindowPositions = stats.frames;
            return;
        }
        long elapsed = now - rateWindowStart;
        if (elapsed >= 1000L) {
            stats.rateHz = (stats.frames - rateWindowPositions) * 1000.0d / elapsed;
            rateWindowStart = now;
            rateWindowPositions = stats.frames;
        }
    }

    private ReceiveLink createLink() {
        if (prefs.getTransport() == Transport.BLUETOOTH) {
            String mac = prefs.getReceiveDeviceMac();
            bluetoothTargetLabel = deviceLabel(mac);
            return new BluetoothNmeaClient(BluetoothAdapter.getDefaultAdapter(), mac,
                    bluetoothTargetLabel, UUID.fromString(prefs.getUuid()), callback);
        }
        return new NmeaClient(targetProvider, port, callback);
    }

    private String currentConfig() {
        if (prefs.getTransport() == Transport.BLUETOOTH) {
            return "BT:" + prefs.getReceiveDeviceMac() + ":" + prefs.getUuid();
        }
        return "WIFI:" + port + ":" + host;
    }

    private String deviceLabel(String mac) {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter != null) {
                return BluetoothLinkManager.displayName(adapter.getRemoteDevice(mac));
            }
        } catch (RuntimeException ignored) {
        }
        return mac;
    }

    private String targetLabel() {
        if (prefs.getTransport() == Transport.BLUETOOTH) {
            return bluetoothTargetLabel;
        }
        ReceiveLink current = client;
        String address = current == null ? host : current.currentTarget();
        if (address == null || address.isEmpty()) {
            address = host;
        }
        return address == null || address.isEmpty() ? "" : address + ":" + port;
    }

    private String initialStatus() {
        if (prefs.getTransport() == Transport.BLUETOOTH) {
            String mac = prefs.getReceiveDeviceMac();
            return mac.isEmpty() ? "请先在下方选择发送端设备" : "正在连接 " + deviceLabel(mac);
        }
        return host.isEmpty() ? "正在等待热点连接…" : "正在连接 " + host + ":" + port;
    }

    private final NmeaClient.TargetProvider targetProvider = new NmeaClient.TargetProvider() {
        @Override
        public List<String> targets() {
            List<String> targets = new ArrayList<>();
            for (String discovered : state.discoveredHosts()) {
                if (discovered != null && !discovered.isEmpty() && !targets.contains(discovered)) {
                    targets.add(discovered);
                }
            }
            String remembered = prefs.getLastServerHost();
            if (remembered != null && !remembered.isEmpty() && !targets.contains(remembered)) {
                targets.add(remembered);
            }
            String gateway = NetworkTargets.defaultGateway(ReceiveService.this);
            if (!gateway.isEmpty() && !targets.contains(gateway)) {
                targets.add(gateway);
            }
            return targets;
        }
    };

    private final ReceiveLink.Callback callback = new ReceiveLink.Callback() {
        @Override
        public void onConnectionChanged(boolean connected, String message) {
            state.setBt(connected ? TransmitterState.Bt.CONNECTED : TransmitterState.Bt.WAITING);
            state.setStatusText(message);
            if (connected) {
                String label = targetLabel();
                state.addPeer(new Peer(label, label, System.currentTimeMillis()));
                if (stats.startedAt == 0) {
                    stats.startedAt = System.currentTimeMillis();
                }
            } else {
                state.setPeers(null);
                stats.startedAt = 0L;
                if (injector != null) {
                    injector.resetPolicy();
                }
            }
            refreshNotification();
        }

        @Override
        public void onProgress(long bytes, long sentences) {
            stats.bytes = bytes;
            stats.sentences = sentences;
            updateReceiveRate(System.currentTimeMillis());
            long now = System.currentTimeMillis();
            if (now - lastNotificationAt >= 1000L) {
                lastNotificationAt = now;
                refreshNotification();
            }
        }

        @Override
        public void onLocation(NmeaInput location) {
            if (!location.withSatellites) {
                stats.frames++;
            }
            updateReceiveRate(System.currentTimeMillis());
            if (injector != null) {
                injector.inject(location);
                if (injectionFailed && injector.lastWriteSucceeded()) {
                    injectionFailed = false;
                }
            }
            TransmitterState.Fix fix = new TransmitterState.Fix();
            fix.valid = location.valid;
            fix.satellitesInView = location.satellitesInView();
            fix.satellitesUsed = location.satellitesUsed;
            fix.latitude = location.latitude;
            fix.longitude = location.longitude;
            fix.altitudeM = location.altitudeM;
            fix.speedMps = location.speedMps;
            fix.bearingDeg = location.bearingDeg;
            fix.accuracyM = location.accuracyM;
            fix.source = location.source == null ? "" : location.source.wire();
            fix.ageMillis = location.ageMillis;
            fix.fixAt = System.currentTimeMillis();
            state.setFix(fix);

            if (location.withSatellites) {
                List<SatelliteRadarView.Sat> converted = new ArrayList<SatelliteRadarView.Sat>();
                for (NmeaInput.Sat sat : location.satellites()) {
                    converted.add(new SatelliteRadarView.Sat(sat.prn, sat.elevationDeg,
                            sat.azimuthDeg, sat.snr, sat.used, sat.talker));
                }
                state.setSatellites(converted);
            }
            refreshNotification();
        }
    };


    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_receive_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.channel_receive_desc));
        channel.setShowBadge(false);
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private void goForeground() {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void refreshNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        TransmitterState.Fix fix = state.fix();
        String title;
        if (injectionFailed) {
            title = getString(R.string.receive_inject_failed);
        } else {
            title = state.bt() == TransmitterState.Bt.CONNECTED
                    ? getString(R.string.receive_notif_receiving)
                    : getString(R.string.receive_notif_waiting);
        }
        StringBuilder text = new StringBuilder();
        text.append(client == null ? "" : client.currentTarget());
        if (fix != null && fix.valid) {
            text.append("　").append(Formatters.latitude(fix.latitude))
                    .append("　").append(Formatters.longitude(fix.longitude));
            long age = System.currentTimeMillis() - fix.fixAt;
            if (fix.fixAt > 0L && age > 5000L) {
                text.append("　").append(getString(R.string.stat_latency_stale,
                        String.format(java.util.Locale.US, "%.0f", age / 1000.0d)));
            }
        }
        text.append("　").append(getString(R.string.receive_notif_stats,
                stats.sentences,
                Formatters.duration(stats.startedAt > 0
                        ? System.currentTimeMillis() - stats.startedAt : -1L)));

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, ReceiveService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopAction = PendingIntent.getService(this, 3, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_satellite)
                .setContentTitle(title)
                .setContentText(text.toString())
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text.toString()))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(content)
                .addAction(0, getString(R.string.notif_action_stop), stopAction)
                .build();
    }

    private synchronized void stopSelfSafely(boolean userRequested) {
        if (stopped) {
            return;
        }
        stopped = true;
        if (userRequested) {
            prefs.setServiceWanted(false);
            ServiceWatchdog.cancel(this);
        }
        running = false;
        runningConfig = "";
        stopExisting();
        state.resetForStop();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopSelfSafely(false);
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
