package com.gpsbt.transfer.net;

import android.os.Handler;
import android.os.Looper;

import com.gpsbt.transfer.link.Link;
import com.gpsbt.transfer.link.Peer;
import com.gpsbt.transfer.state.LogBus;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

public final class NetLinkManager implements Link {

    private static final int READ_BUFFER = 256;
    private static final long PEER_IDLE_TIMEOUT_MILLIS = 20000L;
    private static final long SWEEP_INTERVAL_MILLIS = 5000L;

    private final int port;
    private final Link.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PeerRegistry registry = new PeerRegistry();

    private volatile boolean stopping;
    private volatile boolean started;
    private volatile ServerSocket server;
    private Thread acceptThread;
    private Thread sweepThread;

    public NetLinkManager(int port, Link.Listener listener) {
        this.port = port;
        this.listener = listener;
    }

    @Override
    public void start() {
        if (started) {
            return;
        }
        started = true;
        stopping = false;
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "net-accept");
        acceptThread.start();
        sweepThread = new Thread(new Runnable() {
            @Override
            public void run() {
                sweepLoop();
            }
        }, "net-sweep");
        sweepThread.setDaemon(true);
        sweepThread.start();
    }

    private void sweepLoop() {
        while (!stopping) {
            try {
                Thread.sleep(SWEEP_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                return;
            }
            long now = System.currentTimeMillis();
            for (PeerRegistry.Client client : registry.snapshot()) {
                long last = client.lastReceivedAt();
                if (last <= 0 || now - last <= PEER_IDLE_TIMEOUT_MILLIS) {
                    continue;
                }
                registry.remove(client);
                client.close();
                LogBus.get().log(LogBus.Level.WARN,
                        "WiFi 接收端心跳超时，已断开：" + client.address());
                postPeerLeft(client.address());
            }
        }
    }

    @Override
    public void stop() {
        if (!started) {
            return;
        }
        started = false;
        stopping = true;
        closeServer();
        registry.closeAll();
        postState(Link.State.IDLE, "WiFi 服务已关闭");
    }

    @Override
    public void write(byte[] data) {
        registry.broadcast(data);
    }

    @Override
    public boolean isConnected() {
        return !registry.isEmpty();
    }

    @Override
    public void resetConnection() {
        List<PeerRegistry.Client> dropped = registry.snapshot();
        registry.closeAll();
        for (PeerRegistry.Client client : dropped) {
            postPeerLeft(client.address());
        }
    }

    public int port() {
        return port;
    }

    private void postPeerLeft(final String address) {
        final Peer peer = new Peer(address, address, 0L);
        main.post(new Runnable() {
            @Override
            public void run() {
                if (stopping) {
                    return;
                }
                listener.onPeerLeft(peer, "接收端已断开");
            }
        });
    }


    private void acceptLoop() {
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            server = socket;
        } catch (IOException e) {
            postState(Link.State.FAILED, "WiFi 服务启动失败：" + e.getMessage());
            return;
        }
        postState(Link.State.WAITING, "WiFi 服务已开启，等待接收端连接（端口 " + port + "）");
        while (!stopping) {
            Socket accepted;
            try {
                accepted = server.accept();
            } catch (IOException e) {
                if (!stopping) {
                    postState(Link.State.FAILED, "WiFi 监听中断：" + e.getMessage());
                }
                break;
            }
            if (stopping || accepted == null) {
                closeQuietly(accepted);
                break;
            }
            attach(accepted);
        }
        closeServer();
    }

    private void attach(Socket socket) {
        if (stopping) {
            closeQuietly(socket);
            return;
        }
        String address = socket.getInetAddress() == null
                ? "未知地址" : socket.getInetAddress().getHostAddress();
        String label = address + ":" + socket.getPort();
        TcpClient client = new TcpClient(socket, label);
        if (!client.openStreams()) {
            return;
        }
        if (stopping) {
            closeQuietly(socket);
            return;
        }
        registry.add(client);
        final Peer peer = new Peer(label, label, System.currentTimeMillis());
        main.post(new Runnable() {
            @Override
            public void run() {
                if (stopping) {
                    return;
                }
                postStateInternal(Link.State.CONNECTED, "接收端已连接：" + peer.address);
                listener.onPeerJoined(peer);
            }
        });
        LogBus.get().log(LogBus.Level.INFO, "WiFi 接收端接入：" + label);
        client.startReader();
    }

    private void closeServer() {
        ServerSocket socket = server;
        server = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }


    private void postState(final Link.State state, final String message) {
        main.post(new Runnable() {
            @Override
            public void run() {
                postStateInternal(state, message);
            }
        });
    }

    private void postStateInternal(Link.State state, String message) {
        listener.onState(state, message);
    }

    private final class TcpClient implements PeerRegistry.Client {

        private final Socket socket;
        private final String address;
        private OutputStream out;
        private InputStream in;
        private Thread reader;
        private volatile boolean alive = true;
        private volatile long lastReceivedAt;

        TcpClient(Socket socket, String address) {
            this.socket = socket;
            this.address = address;
        }

        @Override
        public String address() {
            return address;
        }

        @Override
        public long lastReceivedAt() {
            return lastReceivedAt;
        }

        boolean openStreams() {
            try {
                out = socket.getOutputStream();
                in = socket.getInputStream();
            } catch (IOException e) {
                LogBus.get().log(LogBus.Level.WARN, "WiFi 取流失败：" + e.getMessage());
                close();
                return false;
            }
            return true;
        }

        void startReader() {
            reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    readLoop();
                }
            }, "net-read-" + address);
            reader.start();
        }

        @Override
        public void write(byte[] data) throws IOException {
            OutputStream stream = out;
            if (stream == null || !alive) {
                throw new IOException("接收端已断开");
            }
            stream.write(data);
            stream.flush();
        }

        @Override
        public void close() {
            if (!alive) {
                return;
            }
            alive = false;
            closeQuietly(socket);
        }

        private void readLoop() {
            byte[] buffer = new byte[READ_BUFFER];
            while (alive && !stopping) {
                int length;
                try {
                    length = in.read(buffer);
                } catch (IOException e) {
                    break;
                }
                if (length < 0) {
                    break;
                }
                lastReceivedAt = System.currentTimeMillis();
            }
            if (!alive || stopping) {
                return;
            }
            alive = false;
            registry.remove(this);
            closeQuietly(socket);
            LogBus.get().log(LogBus.Level.WARN, "WiFi 接收端断开：" + address);
            postPeerLeft(address);
        }
    }
}
