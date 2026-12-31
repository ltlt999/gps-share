package com.gpsbt.transfer.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import android.Manifest;

import com.gpsbt.transfer.MainActivity;
import com.gpsbt.transfer.boot.BootNotifier;
import com.gpsbt.transfer.boot.ServiceWatchdog;
import com.gpsbt.transfer.R;
import com.gpsbt.transfer.bt.BluetoothLinkManager;
import com.gpsbt.transfer.bt.ConnectionMode;
import com.gpsbt.transfer.engine.LocationProvider;
import com.gpsbt.transfer.engine.TransmitEngine;
import com.gpsbt.transfer.link.Link;
import com.gpsbt.transfer.link.Peer;
import com.gpsbt.transfer.link.Transport;
import com.gpsbt.transfer.net.DiscoveryBroadcaster;
import com.gpsbt.transfer.net.NetLinkManager;
import com.gpsbt.transfer.nmea.NmeaGenerator;
import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.nmea.NmeaSentenceType;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.state.NmeaLog;
import com.gpsbt.transfer.state.TransmitterState;
import com.gpsbt.transfer.state.TransmitStats;
import com.gpsbt.transfer.ui.view.SatelliteRadarView;
import com.gpsbt.transfer.util.Formatters;
import com.gpsbt.transfer.util.Prefs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class GpsOutputService extends Service {

    public static final String ACTION_START = "com.gpsbt.transfer.action.START";
    public static final String ACTION_STOP = "com.gpsbt.transfer.action.STOP";
    public static final String EXTRA_MODE = "com.gpsbt.transfer.extra.MODE";
    public static final String EXTRA_DEVICE_MAC = "com.gpsbt.transfer.extra.DEVICE_MAC";
    public static final String EXTRA_FROM_BOOT = "com.gpsbt.transfer.extra.FROM_BOOT";
    public static final String EXTRA_FROM_UI = "com.gpsbt.transfer.extra.FROM_UI";

    private static final int NOTIFICATION_ID = 1001;
    private static final String CHANNEL_ID = "gps_bt_output";

    private static final long BG_FIX_TIMEOUT_MS = 20000L;
    private static final int BT_WAIT_MAX_ATTEMPTS = 60;

    private static volatile boolean running;
    private volatile String runningConfig = "";

    private ScheduledExecutorService sendExecutor;
    private ScheduledFuture<?> keepaliveFuture;
    private final java.util.concurrent.atomic.AtomicBoolean sendScheduled =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile long fixSeq;
    private volatile long lastFixTimeMillis;
    private final com.gpsbt.transfer.util.FixRateMeter fixRateMeter =
            new com.gpsbt.transfer.util.FixRateMeter();
    private ScheduledExecutorService relinkExecutor;
    private long lastNotificationAt;

    private Prefs prefs;
    private LocationProvider locationProvider;
    private TransmitEngine engine;
    private Link link;
    private DiscoveryBroadcaster discovery;
    private TransmitStats stats;
    private TransmitterState state;
    private volatile ConnectionMode mode = ConnectionMode.SERVER;
    private volatile String deviceMac;
    private volatile boolean fromBoot;
    private volatile boolean uiStarted;
    private volatile boolean fixReceived;
    private volatile long startedAt;
    private volatile long linkNotReadyLoggedAt;

    public static void start(Context context, ConnectionMode mode, String deviceMac) {
        Intent intent = new Intent(context, GpsOutputService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_MODE, (mode == null ? ConnectionMode.SERVER : mode).name());
        intent.putExtra(EXTRA_DEVICE_MAC, deviceMac);
        Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent);
        } else {
            app.startService(intent);
        }
    }

    public static void startFromBoot(Context context, ConnectionMode mode, String deviceMac) {
        Intent intent = new Intent(context, GpsOutputService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_FROM_BOOT, true);
        intent.putExtra(EXTRA_MODE, (mode == null ? ConnectionMode.SERVER : mode).name());
        intent.putExtra(EXTRA_DEVICE_MAC, deviceMac);
        Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent);
        } else {
            app.startService(intent);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    public static String prerequisiteFailure(Context context) {
        if (!LocationProvider.hasPermission(context)) {
            return context.getString(R.string.boot_reason_location);
        }
        Prefs prefs = Prefs.get(context);
        if (prefs.getTransport() != Transport.BLUETOOTH) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            return context.getString(R.string.boot_reason_bluetooth_permission);
        }
        if (BluetoothAdapter.getDefaultAdapter() == null) {
            return context.getString(R.string.boot_reason_no_bluetooth);
        }
        if (prefs.getMode() == ConnectionMode.CLIENT) {
            String mac = prefs.getLastDeviceMac();
            if (mac == null || mac.isEmpty()) {
                return context.getString(R.string.boot_reason_no_device);
            }
        }
        return null;
    }

    public static void startFromUi(Context context, ConnectionMode mode, String deviceMac) {
        Intent intent = new Intent(context, GpsOutputService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_FROM_BOOT, true);
        intent.putExtra(EXTRA_FROM_UI, true);
        intent.putExtra(EXTRA_MODE, (mode == null ? ConnectionMode.SERVER : mode).name());
        intent.putExtra(EXTRA_DEVICE_MAC, deviceMac);
        Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent);
        } else {
            app.startService(intent);
        }
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, GpsOutputService.class);
        intent.setAction(ACTION_STOP);
        context.getApplicationContext().startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = Prefs.get(this);
        state = TransmitterState.get();
        stats = new TransmitStats();
        createChannel();
        state.setStats(stats);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean systemRestart = intent == null;
        if (!systemRestart && !ACTION_START.equals(intent.getAction())) {
            LogBus.get().log(LogBus.Level.INFO, "用户停止传输");
            stopSelfSafely(true);
            return START_NOT_STICKY;
        }

        if (systemRestart) {
            LogBus.get().log(LogBus.Level.INFO, "发送服务被系统回收，按上次配置自动恢复");
            mode = prefs.getMode();
            deviceMac = prefs.getLastDeviceMac();
            fromBoot = true;
            uiStarted = false;
        } else {
            try {
                mode = ConnectionMode.valueOf(intent.getStringExtra(EXTRA_MODE));
            } catch (RuntimeException e) {
                mode = ConnectionMode.SERVER;
            }
            deviceMac = intent.getStringExtra(EXTRA_DEVICE_MAC);
            fromBoot = intent.getBooleanExtra(EXTRA_FROM_BOOT, false);
            uiStarted = intent.getBooleanExtra(EXTRA_FROM_UI, false);
        }

        String blocked = prerequisiteFailure(this);
        if (blocked != null) {
            BootNotifier.reportBlocked(this, blocked);
            stopSelf();
            return START_NOT_STICKY;
        }

        String config = currentConfig();
        if (running && config.equals(runningConfig)) {
            LogBus.get().log(LogBus.Level.INFO, "发送配置未变，忽略重复的启动请求");
            return START_NOT_STICKY;
        }

        try {
            goForeground();
        } catch (SecurityException e) {
            LogBus.get().log(LogBus.Level.ERROR, "前台服务启动被拒绝：" + e.getMessage());
            BootNotifier.reportBlocked(this, getString(R.string.boot_reason_location));
            stopSelf();
            return START_NOT_STICKY;
        }
        startedAt = System.currentTimeMillis();
        fixReceived = false;
        running = true;
        runningConfig = config;

        if (!startPipeline()) {
            stopSelfSafely(false);
            return START_NOT_STICKY;
        }

        prefs.setServiceWanted(true);
        ServiceWatchdog.schedule(this);
        return START_STICKY;
    }

    private boolean startPipeline() {
        if (!LocationProvider.hasPermission(this)) {
            failStart(getString(R.string.boot_reason_location));
            return false;
        }
        if (prefs.getTransport() == Transport.WIFI) {
            return startTransmission(null);
        }

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            failStart(getString(R.string.boot_reason_no_bluetooth));
            return false;
        }
        if (mode == ConnectionMode.CLIENT && (deviceMac == null || deviceMac.isEmpty())) {
            failStart(getString(R.string.boot_reason_no_device));
            return false;
        }

        if (!adapter.isEnabled()) {
            if (!fromBoot) {
                failStart(getString(R.string.boot_reason_bluetooth_off));
                return false;
            }
            state.setPhase(TransmitterState.Phase.RUNNING);
            state.setMode(mode);
            state.setConfig(prefs.getServiceName(), prefs.getUuid(), prefs.getRateHz());
            state.setStatusText("等待蓝牙开启…");
            LogBus.get().log(LogBus.Level.INFO, "等待蓝牙开启…");
            waitForBluetooth(adapter);
            return true;
        }
        return startTransmission(adapter);
    }

    private void failStart(String reason) {
        state.setStatusText(reason + "，无法开始传输");
        LogBus.get().log(LogBus.Level.ERROR, "启动失败：" + reason);
        if (fromBoot) {
            BootNotifier.notifyBlocked(this, reason);
        }
    }

    private void waitForBluetooth(final BluetoothAdapter adapter) {
        final java.util.concurrent.ScheduledExecutorService waiter =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        waiter.scheduleWithFixedDelay(new Runnable() {
            private int attempts;

            @Override
            public void run() {
                attempts++;
                if (adapter.isEnabled()) {
                    waiter.shutdownNow();
                    if (!startTransmission(adapter)) {
                        stopSelfSafely(false);
                    }
                    return;
                }
                if (attempts >= BT_WAIT_MAX_ATTEMPTS) {
                    waiter.shutdownNow();
                    LogBus.get().log(LogBus.Level.WARN, "开机自动传输未启动：蓝牙未开启");
                    BootNotifier.notifyBlocked(GpsOutputService.this,
                            getString(R.string.boot_reason_bluetooth_off));
                    stopSelfSafely(false);
                }
            }
        }, 2, 2, java.util.concurrent.TimeUnit.SECONDS);
    }

    private String currentConfig() {
        if (prefs.getTransport() == Transport.WIFI) {
            return "WIFI:" + prefs.getWifiPort()
                    + ":" + prefs.isDiscoveryEnabled() + ":" + prefs.getDiscoveryPort();
        }
        return "BT:" + mode + ":" + deviceMac
                + ":" + prefs.getServiceName() + ":" + prefs.getUuid();
    }

    private boolean startTransmission(BluetoothAdapter adapter) {
        boolean wifi = prefs.getTransport() == Transport.WIFI;
        stopExistingPipeline();

        state.setPhase(TransmitterState.Phase.RUNNING);
        state.setMode(mode);
        state.setConfig(prefs.getServiceName(), prefs.getUuid(), prefs.getRateHz());
        state.setStatusText(wifi
                ? "WiFi 服务启动中…"
                : (mode == ConnectionMode.SERVER ? "蓝牙服务启动中…" : "正在连接设备…"));

        Set<NmeaSentenceType> configured = prefs.getSentences();
        final Set<NmeaSentenceType> enabled =
                configured.isEmpty() ? NmeaSentenceType.all() : configured;
        final NmeaGenerator generator = new NmeaGenerator(prefs.getDefaultHdop());

        engine = new TransmitEngine(new TransmitEngine.Sink() {
            @Override
            public void write(byte[] data, int length) throws IOException {
                byte[] payload = new byte[length];
                System.arraycopy(data, 0, payload, 0, length);
                link.write(payload);
            }
        }, generator, enabled, prefs.getStaleMillis());
        stats.reset();
        fixRateMeter.reset();
        lastFixTimeMillis = 0L;

        locationProvider = new LocationProvider(this);
        locationProvider.start(prefs.isAllowNetwork(), 1000 / Math.max(1, prefs.getRateHz()),
                locationCallback);

        startScheduler();
        if (!connectLink(adapter)) {
            return false;
        }
        LogBus.get().log(LogBus.Level.INFO,
                "传输已启动，模式：" + (mode == ConnectionMode.SERVER ? "等待被连接" : "主动连接"));
        return true;
    }

    private synchronized void stopExistingPipeline() {
        stopRelink();
        stopDiscovery();
        if (link != null) {
            link.stop();
            link = null;
        }
        if (locationProvider != null) {
            locationProvider.stop();
            locationProvider = null;
        }
        stopScheduler();
        state.setPeers(null);
    }

    private boolean connectLink(BluetoothAdapter adapter) {
        if (prefs.getTransport() == Transport.WIFI) {
            link = new NetLinkManager(prefs.getWifiPort(), linkListener);
            link.start();
            startDiscovery();
            return true;
        }
        BluetoothDevice device = null;
        if (mode == ConnectionMode.CLIENT) {
            if (adapter == null) {
                state.setStatusText("蓝牙不可用");
                return false;
            }
            try {
                device = adapter.getRemoteDevice(deviceMac);
            } catch (IllegalArgumentException e) {
                state.setStatusText("目标设备地址无效：" + deviceMac);
                LogBus.get().log(LogBus.Level.ERROR, "目标设备地址无效：" + deviceMac);
                return false;
            }
            state.setPendingDevice(new TransmitterState.Device(
                    BluetoothLinkManager.displayName(device), deviceMac));
        }
        link = new BluetoothLinkManager(adapter, prefs.getServiceName(),
                UUID.fromString(prefs.getUuid()), mode, device, linkListener);
        if (mode == ConnectionMode.SERVER) {
            state.setStatusText("蓝牙服务启动中…");
        }
        link.start();
        return true;
    }

    private void startDiscovery() {
        if (!prefs.isDiscoveryEnabled()) {
            return;
        }
        discovery = new DiscoveryBroadcaster(prefs.getServiceName(),
                prefs.getWifiPort(), prefs.getDiscoveryPort());
        discovery.start();
    }

    private void stopDiscovery() {
        if (discovery != null) {
            discovery.stop();
            discovery = null;
        }
    }

    private void scheduleRelink() {
        if (!running) {
            return;
        }
        stopRelink();
        state.setPeers(null);
        state.setBt(TransmitterState.Bt.WAITING);
        state.setStatusText("蓝牙链路中断，5 秒后重新建立");
        LogBus.get().log(LogBus.Level.WARN, "蓝牙链路中断，5 秒后重新建立");
        relinkExecutor = Executors.newSingleThreadScheduledExecutor();
        relinkExecutor.schedule(new Runnable() {
            @Override
            public void run() {
                if (!running) {
                    return;
                }
                if (link != null) {
                    link.stop();
                    link = null;
                }
                if (prefs.getTransport() == Transport.WIFI) {
                    if (!connectLink(null)) {
                        stopSelfSafely(false);
                    }
                    return;
                }
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    state.setStatusText("蓝牙未开启，等待重新开启…");
                    LogBus.get().log(LogBus.Level.WARN, "蓝牙未开启，继续等待");
                    scheduleRelink();
                    return;
                }
                if (!connectLink(adapter)) {
                    stopSelfSafely(false);
                }
            }
        }, 5, TimeUnit.SECONDS);
    }

    private void stopRelink() {
        if (relinkExecutor != null) {
            relinkExecutor.shutdownNow();
            relinkExecutor = null;
        }
    }

    private void startScheduler() {
        stopScheduler();
        sendExecutor = Executors.newSingleThreadScheduledExecutor();
        keepaliveFuture = sendExecutor.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                tickKeepalive();
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    private void stopScheduler() {
        if (keepaliveFuture != null) {
            keepaliveFuture.cancel(false);
            keepaliveFuture = null;
        }
        if (sendExecutor != null) {
            sendExecutor.shutdownNow();
            sendExecutor = null;
        }
        sendScheduled.set(false);
    }

    private void requestSend() {
        if (!running) {
            return;
        }
        if (sendScheduled.compareAndSet(false, true)) {
            ScheduledExecutorService executor = sendExecutor;
            if (executor == null) {
                sendScheduled.set(false);
                return;
            }
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        drainSends();
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                sendScheduled.set(false);
            }
        }
    }

    private void drainSends() {
        try {
            while (running) {
                TransmitEngine current = engine;
                Link currentLink = link;
                if (current == null || currentLink == null || !currentLink.isConnected()) {
                    return;
                }
                long nowMillis = System.currentTimeMillis();
                long nowElapsed = SystemClock.elapsedRealtimeNanos();
                List<String> sentences;
                try {
                    sentences = current.tick(nowMillis, nowElapsed);
                } catch (IOException e) {
                    handleWriteFailure(e);
                    return;
                }
                if (sentences.isEmpty()) {
                    if (!current.hasPending()) {
                        return;
                    }
                    continue;
                }
                stats.rateHz = current.rateHz(nowMillis);
                maybeUpdateNotification(nowMillis);
                for (String sentence : sentences) {
                    logSentence(sentence);
                }
                stats.sentences = current.sentences();
                stats.bytes = current.bytes();
            }
        } finally {
            sendScheduled.set(false);
            TransmitEngine current = engine;
            if (running && current != null && current.hasPending() && isLinkReady()) {
                requestSend();
            }
        }
    }

    private boolean isLinkReady() {
        Link currentLink = link;
        return currentLink != null && currentLink.isConnected();
    }

    private void tickKeepalive() {
        long nowMillis = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtimeNanos();
        boolean bgBlocked = fromBoot && !uiStarted
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        if (bgBlocked && !fixReceived && nowMillis - startedAt > BG_FIX_TIMEOUT_MS) {
            LogBus.get().log(LogBus.Level.WARN, "后台启动的服务无法获取定位，降级为一键开始");
            notifyLocationRestricted();
            stopSelfSafely(false);
            return;
        }
        TransmitEngine current = engine;
        Link currentLink = link;
        if (current == null || currentLink == null || !currentLink.isConnected()) {
            if (nowMillis - linkNotReadyLoggedAt > 30000L) {
                linkNotReadyLoggedAt = nowMillis;
                LogBus.get().log(LogBus.Level.WARN,
                        linkLabel() + "未就绪，暂停发送（等待接收端连接）");
            }
            return;
        }
        linkNotReadyLoggedAt = 0;
        if (current.hasPending()) {
            requestSend();
        }
        try {
            String keepalive = current.tickKeepalive(nowMillis, nowElapsed);
            if (keepalive != null) {
                logSentence(keepalive);
            }
            stats.sentences = current.sentences();
            stats.bytes = current.bytes();
        } catch (IOException e) {
            handleWriteFailure(e);
        }
    }

    private void handleWriteFailure(IOException e) {
        LogBus.get().log(LogBus.Level.ERROR, "发送失败：" + e.getMessage());
        if (mode == ConnectionMode.SERVER) {
            Link currentLink = link;
            if (currentLink != null) {
                currentLink.resetConnection();
            }
            state.setPeers(null);
            state.setBt(TransmitterState.Bt.WAITING);
            state.setStatusText("链路中断，等待接收端重新连接");
            refreshNotification();
        } else {
            scheduleRelink();
        }
    }

    private static void logSentence(String sentence) {
        NmeaLog.sentence(sentence);
    }

    private final LocationProvider.Callback locationCallback = new LocationProvider.Callback() {
        @Override
        public void onFix(NmeaInput input) {
            fixReceived = true;
            LocationProvider provider = locationProvider;
            final NmeaInput full = provider == null ? input : provider.withSatellites(input);
            if (full.utcMillis > 0L && full.utcMillis == lastFixTimeMillis) {
                return;
            }
            lastFixTimeMillis = full.utcMillis;
            full.seq = ++fixSeq;
            fixRateMeter.onFix(System.currentTimeMillis());
            stats.fixRateHz = fixRateMeter.rateHz();
            TransmitEngine current = engine;
            if (current != null) {
                current.publish(full);
                requestSend();
            }

            TransmitterState.Fix fix = new TransmitterState.Fix();
            fix.valid = full.valid;
            fix.satellitesInView = full.satellitesInView();
            fix.satellitesUsed = full.satellitesUsed;
            fix.latitude = full.latitude;
            fix.longitude = full.longitude;
            fix.altitudeM = full.altitudeM;
            fix.speedMps = full.speedMps;
            fix.bearingDeg = full.bearingDeg;
            fix.accuracyM = full.accuracyM;
            fix.source = full.source == null ? "" : full.source.wire();
            fix.ageMillis = full.computeAgeMillis(SystemClock.elapsedRealtimeNanos(),
                    System.currentTimeMillis());
            fix.fixAt = System.currentTimeMillis();
            state.setFix(fix);

            List<SatelliteRadarView.Sat> converted = new ArrayList<SatelliteRadarView.Sat>();
            for (NmeaInput.Sat sat : full.satellites()) {
                converted.add(new SatelliteRadarView.Sat(sat.prn, sat.elevationDeg,
                        sat.azimuthDeg, sat.snr, sat.used, sat.talker));
            }
            state.setSatellites(converted);
        }

        @Override
        public void onStatus(String message) {
            state.setStatusText(message);
            LogBus.get().log(LogBus.Level.INFO, message);
        }

        @Override
        public void onSatelliteUpdate(int inView, int used) {
            LogBus.get().log(LogBus.Level.SAT, "卫星：可见 " + inView + "，用于定位 " + used);
        }
    };

    private final Link.Listener linkListener = new Link.Listener() {
        @Override
        public void onState(Link.State linkState, String message) {
            state.setBt(mapBt(linkState));
            state.setStatusText(message);
            LogBus.get().log(mapLevel(linkState), linkLabel() + "：" + message);
            if (linkState == Link.State.FAILED) {
                stopSelfSafely(false);
                return;
            }
            refreshNotification();
        }

        @Override
        public void onPeerJoined(Peer peer) {
            state.addPeer(peer);
            state.setPendingDevice(null);
            if (stats.startedAt == 0) {
                stats.startedAt = System.currentTimeMillis();
            }
            LogBus.get().log(LogBus.Level.INFO,
                    linkLabel() + "已连接 " + peer.name + "（" + peer.address + "）");
            refreshNotification();
        }

        @Override
        public void onPeerLeft(Peer peer, String reason) {
            LogBus.get().log(LogBus.Level.WARN, linkLabel() + "已断开：" + reason);
            state.removePeer(peer);
            if (state.peers().isEmpty()) {
                stats.startedAt = 0L;
            }
            if (mode == ConnectionMode.SERVER && prefs.getTransport() == Transport.BLUETOOTH) {
                Link currentLink = link;
                if (currentLink != null) {
                    currentLink.resetConnection();
                }
                state.setBt(TransmitterState.Bt.WAITING);
                state.setStatusText("蓝牙已断开，等待接收端重新连接");
                refreshNotification();
            } else if (prefs.getTransport() == Transport.WIFI) {
                state.setStatusText(peerCountText());
                refreshNotification();
            } else {
                state.setStatusText("蓝牙连接已断开，尝试重新连接");
                scheduleRelink();
            }
        }
    };

    private static TransmitterState.Bt mapBt(Link.State value) {
        switch (value) {
            case WAITING:
                return TransmitterState.Bt.WAITING;
            case CONNECTING:
                return TransmitterState.Bt.CONNECTING;
            case CONNECTED:
                return TransmitterState.Bt.CONNECTED;
            case FAILED:
                return TransmitterState.Bt.FAILED;
            case DISCONNECTED:
                return TransmitterState.Bt.DISCONNECTED;
            case IDLE:
            default:
                return TransmitterState.Bt.IDLE;
        }
    }

    private static LogBus.Level mapLevel(Link.State value) {
        switch (value) {
            case FAILED:
                return LogBus.Level.ERROR;
            case DISCONNECTED:
                return LogBus.Level.WARN;
            default:
                return LogBus.Level.INFO;
        }
    }

    private String linkLabel() {
        return prefs.getTransport() == Transport.WIFI ? "WiFi" : "蓝牙";
    }

    private String peerCountText() {
        int count = state.peers().size();
        return count == 0
                ? "接收端已断开，继续等待连接"
                : "接收端 " + count + " 台在线";
    }


    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_transmit_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.channel_transmit_desc));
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
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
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
        TransmitterState.Bt bt = state.bt();
        TransmitterState.Fix fix = state.fix();
        String title;
        if (bt == TransmitterState.Bt.CONNECTED) {
            title = getString(R.string.notif_sending);
        } else if (bt == TransmitterState.Bt.WAITING || bt == TransmitterState.Bt.CONNECTING) {
            title = getString(R.string.notif_waiting);
        } else if (fix != null && fix.valid) {
            title = getString(R.string.notif_sending);
        } else {
            title = getString(R.string.notif_no_fix);
        }
        TransmitterState.Device device = state.connectedDevice();
        StringBuilder text = new StringBuilder();
        if (device != null) {
            text.append(getString(R.string.notif_connected_to, device.name));
        } else {
            text.append(state.statusText());
        }
        text.append("　");
        if (fix != null && fix.valid) {
            text.append(Formatters.latitude(fix.latitude))
                    .append("　").append(Formatters.longitude(fix.longitude));
        }
        long sent = stats.sentences;
        long started = stats.startedAt;
        text.append("　").append(getString(R.string.notif_stats, sent,
                Formatters.duration(started == 0 ? -1 : System.currentTimeMillis() - started)));

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, GpsOutputService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopAction = PendingIntent.getService(this, 1, stopIntent,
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

    private void notifyLocationRestricted() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        Intent intent = new Intent(this, GpsOutputService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_FROM_BOOT, false);
        intent.putExtra(EXTRA_MODE, mode.name());
        intent.putExtra(EXTRA_DEVICE_MAC, deviceMac);
        PendingIntent action = PendingIntent.getService(this, 2, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_satellite)
                .setContentTitle(getString(R.string.notif_restricted_title))
                .setContentText(getString(R.string.notif_restricted_body))
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(getString(R.string.notif_restricted_body)))
                .setAutoCancel(true)
                .addAction(0, getString(R.string.notif_action_start), action)
                .build();
        manager.notify(3001, notification);
    }

    private void maybeUpdateNotification(long now) {
        if (now - lastNotificationAt < 2000L) {
            return;
        }
        lastNotificationAt = now;
        refreshNotification();
    }

    private synchronized void stopSelfSafely(boolean userRequested) {
        if (userRequested) {
            prefs.setServiceWanted(false);
            ServiceWatchdog.cancel(this);
        }
        running = false;
        runningConfig = "";
        stopRelink();
        stopDiscovery();
        if (locationProvider != null) {
            locationProvider.stop();
            locationProvider = null;
        }
        if (link != null) {
            link.stop();
            link = null;
        }
        stopScheduler();
        engine = null;
        state.resetForStop();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopSelfSafely(false);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
