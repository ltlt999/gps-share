package com.gpsbt.transfer.rx;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.Handler;
import android.os.Looper;

import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.state.NmeaLog;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.UUID;

public final class BluetoothNmeaClient implements ReceiveLink {

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final long RECONNECT_DELAY_MILLIS = 5000L;

    private final BluetoothAdapter adapter;
    private final String mac;
    private final String label;
    private final UUID uuid;
    private final ReceiveLink.Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final NmeaStreamPump pump;

    private volatile boolean running;
    private BluetoothSocket socket;

    public BluetoothNmeaClient(BluetoothAdapter adapter, String mac, String label,
                               UUID uuid, ReceiveLink.Callback callback) {
        this.adapter = adapter;
        this.mac = mac;
        this.label = label == null || label.isEmpty() ? mac : label;
        this.uuid = uuid;
        this.callback = callback;
        this.pump = new NmeaStreamPump(new NmeaStreamPump.Listener() {
            @Override
            public void onSentence(String line) {
                NmeaLog.sentence(line);
            }

            @Override
            public void onSnapshot(NmeaInput snapshot) {
                if (running) {
                    callback.onLocation(snapshot);
                }
            }

            @Override
            public void onProgress(long bytes, long sentences) {
                if (running) {
                    callback.onProgress(bytes, sentences);
                }
            }
        }, main);
    }

    @Override
    public String currentTarget() {
        return label;
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                connectLoop();
            }
        }, "bt-nmea-client").start();
    }

    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        BluetoothSocket current = socket;
        socket = null;
        closeQuietly(current);
    }

    private void connectLoop() {
        while (running) {
            if (adapter == null) {
                postConnection(false, "本机没有蓝牙硬件");
                sleepQuietly(RECONNECT_DELAY_MILLIS);
                continue;
            }
            if (!adapter.isEnabled()) {
                postConnection(false, "蓝牙未开启，等待开启…");
                sleepQuietly(RECONNECT_DELAY_MILLIS);
                continue;
            }
            String failure = null;
            String crash = null;
            BluetoothSocket created = null;
            try {
                BluetoothDevice device = adapter.getRemoteDevice(mac);
                created = device.createInsecureRfcommSocketToServiceRecord(uuid);
                created.connect();
                socket = created;
                pump.resetParser();
                postConnection(true, "已连接 " + label);
                readLoop(created);
            } catch (IllegalArgumentException e) {
                failure = "设备地址无效";
            } catch (SecurityException e) {
                failure = "缺少蓝牙连接权限";
            } catch (IOException e) {
                failure = e.getMessage();
            } catch (RuntimeException e) {
                LogBus.get().log(LogBus.Level.ERROR, "接收异常：" + e);
                crash = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                closeQuietly(created);
                socket = null;
            }
            if (!running) {
                return;
            }
            postConnection(false, failure != null
                    ? "连不上 " + label + "（" + failure + "），5 秒后重试"
                    : (crash == null
                            ? "连接已断开，5 秒后重连"
                            : "接收异常（" + crash + "），5 秒后重连"));
            sleepQuietly(RECONNECT_DELAY_MILLIS);
        }
    }

    private void readLoop(BluetoothSocket active) throws IOException {
        pump.pump(active.getInputStream());
    }

    private void postConnection(final boolean connected, final String message) {
        LogBus.get().log(connected ? LogBus.Level.INFO : LogBus.Level.WARN, "接收：" + message);
        main.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    callback.onConnectionChanged(connected, message);
                }
            }
        });
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
    }

    private static void closeQuietly(BluetoothSocket target) {
        if (target == null) {
            return;
        }
        try {
            target.close();
        } catch (IOException ignored) {
        }
    }
}
