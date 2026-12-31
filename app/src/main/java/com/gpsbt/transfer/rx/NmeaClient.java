package com.gpsbt.transfer.rx;

import android.os.Handler;
import android.os.Looper;

import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.state.NmeaLog;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.List;

public final class NmeaClient implements ReceiveLink {

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final long RECONNECT_DELAY_MILLIS = 5000L;
    private static final int CONNECT_TIMEOUT_MILLIS = 5000;
    private static final byte[] HEARTBEAT = "#GPSSHARE-HB\n".getBytes(ASCII);
    private static final long HEARTBEAT_INTERVAL_MILLIS = 5000L;

    public interface TargetProvider {
        List<String> targets();
    }

    private final TargetProvider provider;
    private final int port;
    private final ReceiveLink.Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final NmeaStreamPump pump;

    private volatile boolean running;
    private Socket socket;
    private volatile String currentHost = "";

    public NmeaClient(TargetProvider provider, int port, ReceiveLink.Callback callback) {
        this.provider = provider;
        this.port = port;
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
        return currentHost;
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
        }, "nmea-client").start();
    }

    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        closeSocket();
    }

    private void connectLoop() {
        int index = 0;
        while (running) {
            List<String> hosts = provider.targets();
            if (hosts == null || hosts.isEmpty()) {
                postConnection(false, "还没有可用的发送端地址（等待热点连接…）");
                sleepQuietly(RECONNECT_DELAY_MILLIS);
                continue;
            }
            String target = hosts.get(index % hosts.size());
            currentHost = target;
            Thread heartbeat = null;
            String failure = null;
            String crash = null;
            try {
                Socket created = new Socket();
                created.connect(new InetSocketAddress(target, port), CONNECT_TIMEOUT_MILLIS);
                socket = created;
                pump.resetParser();
                postConnection(true, "已连接 " + target + ":" + port);
                heartbeat = startHeartbeat(created);
                readLoop(created);
            } catch (IOException e) {
                failure = e.getMessage();
            } catch (RuntimeException e) {
                LogBus.get().log(LogBus.Level.ERROR, "接收异常：" + e);
                crash = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                if (heartbeat != null) {
                    heartbeat.interrupt();
                }
                closeSocket();
            }
            if (!running) {
                return;
            }
            if (failure != null) {
                index++;
            }
            postConnection(false, failure != null
                    ? "连不上 " + target + "（" + failure + "），5 秒后换地址重试"
                    : (crash == null
                            ? "连接已断开，5 秒后重连"
                            : "接收异常（" + crash + "），5 秒后重连"));
            sleepQuietly(RECONNECT_DELAY_MILLIS);
        }
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
    }

    private void readLoop(Socket active) throws IOException {
        pump.pump(active.getInputStream());
    }

    private Thread startHeartbeat(final Socket active) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running && !active.isClosed()) {
                    try {
                        active.getOutputStream().write(HEARTBEAT);
                        active.getOutputStream().flush();
                    } catch (IOException e) {
                        return;
                    }
                    try {
                        Thread.sleep(HEARTBEAT_INTERVAL_MILLIS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "nmea-heartbeat");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void postConnection(final boolean connected, final String message) {
        if (!connected) {
            LogBus.get().log(LogBus.Level.WARN, "接收：" + message);
        } else {
            LogBus.get().log(LogBus.Level.INFO, "接收：" + message);
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    callback.onConnectionChanged(connected, message);
                }
            }
        });
    }

    private void closeSocket() {
        Socket current = socket;
        socket = null;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
            }
        }
    }
}
