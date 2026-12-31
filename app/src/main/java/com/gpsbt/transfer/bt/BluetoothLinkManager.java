package com.gpsbt.transfer.bt;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import com.gpsbt.transfer.link.Link;
import com.gpsbt.transfer.link.Peer;
import com.gpsbt.transfer.util.Prefs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class BluetoothLinkManager implements Link {

    private static final UUID FALLBACK_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final BluetoothAdapter adapter;
    private final String serviceName;
    private final UUID uuid;
    private final ConnectionMode mode;
    private final BluetoothDevice target;
    private final Link.Listener listener;
    private volatile Peer currentPeer;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean stopping;
    private AcceptThread acceptThread;
    private ConnectThread connectThread;
    private ReadThread readThread;
    private BluetoothSocket socket;
    private OutputStream out;

    public BluetoothLinkManager(BluetoothAdapter adapter,
                                String serviceName, UUID uuid,
                                ConnectionMode mode, BluetoothDevice target,
                                Link.Listener listener) {
        this.serviceName = serviceName == null || serviceName.trim().isEmpty()
                ? Prefs.DEFAULT_SERVICE_NAME : serviceName;
        this.adapter = adapter;
        this.uuid = uuid == null ? FALLBACK_UUID : uuid;
        this.mode = mode == null ? ConnectionMode.SERVER : mode;
        this.target = target;
        this.listener = listener;
    }

    public static boolean hasBondedListPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isBluetoothAvailable() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        return adapter != null && adapter.isEnabled();
    }

    public boolean isEnabled() {
        return adapter != null && adapter.isEnabled();
    }

    public static List<BluetoothDevice> bondedDevices(Context context) {
        String required = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? Manifest.permission.BLUETOOTH_CONNECT
                : Manifest.permission.BLUETOOTH;
        if (ContextCompat.checkSelfPermission(context, required) != PackageManager.PERMISSION_GRANTED) {
            return Collections.emptyList();
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            return Collections.emptyList();
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        List<BluetoothDevice> result = new ArrayList<BluetoothDevice>(bonded);
        Collections.sort(result, new Comparator<BluetoothDevice>() {
            @Override
            public int compare(BluetoothDevice left, BluetoothDevice right) {
                return displayName(left).compareToIgnoreCase(displayName(right));
            }
        });
        return result;
    }

    public static String displayName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.isEmpty() ? device.getAddress() : name;
        } catch (SecurityException e) {
            return device.getAddress();
        }
    }

    @Override
    public boolean isConnected() {
        return socket != null && socket.isConnected() && out != null;
    }

    @Override
    public void start() {
        if (mode == ConnectionMode.CLIENT) {
            startClient(target);
        } else {
            startServer();
        }
    }


    private void startServer() {
        if (adapter == null) {
            postState(Link.State.FAILED, "设备不支持蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            postState(Link.State.FAILED, "蓝牙未开启，请在系统设置中开启");
            return;
        }
        stopping = false;
        acceptThread = new AcceptThread();
        acceptThread.start();
    }


    private void startClient(BluetoothDevice device) {
        if (adapter == null || device == null) {
            postState(Link.State.FAILED, "设备不支持蓝牙或目标设备无效");
            return;
        }
        if (!adapter.isEnabled()) {
            postState(Link.State.FAILED, "蓝牙未开启，请在系统设置中开启");
            return;
        }
        stopping = false;
        postState(Link.State.CONNECTING, "正在连接 " + displayName(device));
        connectThread = new ConnectThread(device);
        connectThread.start();
    }


    @Override
    public synchronized void write(byte[] data) throws IOException {
        OutputStream stream = out;
        BluetoothSocket current = socket;
        if (stream == null || current == null || !current.isConnected()) {
            throw new IOException("蓝牙未连接");
        }
        try {
            stream.write(data);
            stream.flush();
        } catch (IOException e) {
            brokenConnection(current);
            throw e;
        }
    }

    private synchronized void brokenConnection(BluetoothSocket failed) {
        if (socket != failed) {
            return;
        }
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
            out = null;
        }
        closeQuietlySocket(failed);
        socket = null;
    }


    @Override
    public synchronized void stop() {
        stopping = true;
        closeSocket();
        currentPeer = null;
        if (acceptThread != null) {
            acceptThread.cancel();
            acceptThread = null;
        }
        if (connectThread != null) {
            connectThread.cancel();
            connectThread = null;
        }
        postState(Link.State.IDLE, "蓝牙链路已关闭");
    }

    private synchronized void closeSocket() {
        if (readThread != null) {
            readThread.shutdown();
            readThread = null;
        }
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
            out = null;
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
    }

    @Override
    public synchronized void resetConnection() {
        closeSocket();
    }

    private synchronized void attach(BluetoothSocket accepted) {
        if (stopping) {
            closeQuietlySocket(accepted);
            return;
        }
        closeSocket();
        socket = accepted;
        InputStream in;
        try {
            out = accepted.getOutputStream();
            in = accepted.getInputStream();
        } catch (IOException e) {
            closeSocket();
            postState(Link.State.FAILED, "获取流失败：" + e.getMessage());
            return;
        }
        readThread = new ReadThread(in);
        readThread.start();
        BluetoothDevice device = accepted.getRemoteDevice();
        String name = device == null ? "未知设备" : displayName(device);
        String mac = device == null ? "" : device.getAddress();
        Peer peer = new Peer(name, mac, System.currentTimeMillis());
        currentPeer = peer;
        postState(Link.State.CONNECTED, "已连接 " + name);
        listener.onPeerJoined(peer);
    }

    private final class ReadThread extends Thread {
        private final InputStream in;
        private volatile boolean running = true;

        ReadThread(InputStream in) {
            this.in = in;
        }

        void shutdown() {
            running = false;
        }

        @Override
        public void run() {
            byte[] buffer = new byte[256];
            while (running && !stopping) {
                int length;
                try {
                    length = in.read(buffer);
                } catch (IOException e) {
                    postDisconnected("读取中断：" + e.getMessage());
                    return;
                }
                if (length < 0) {
                    postDisconnected("接收端已断开连接");
                    return;
                }
            }
        }

        private void postDisconnected(final String message) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (running && !stopping) {
                        listener.onPeerLeft(currentPeer, message);
                    }
                }
            });
        }
    }

    private static void closeQuietlySocket(BluetoothSocket target) {
        if (target == null) {
            return;
        }
        try {
            target.close();
        } catch (IOException ignored) {
        }
    }

    private void postState(final Link.State state, final String message) {
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onState(state, message);
            }
        });
    }

    private final class AcceptThread extends Thread {
        private BluetoothServerSocket server;

        @Override
        public void run() {
            try {
                server = adapter.listenUsingInsecureRfcommWithServiceRecord(serviceName, uuid);
            } catch (SecurityException e) {
                postState(Link.State.FAILED, "缺少蓝牙连接权限");
                return;
            } catch (IOException e) {
                postState(Link.State.FAILED, "创建蓝牙服务失败：" + e.getMessage());
                return;
            }
            postState(Link.State.WAITING, "蓝牙服务已开启，等待设备连接");
            while (!stopping) {
                BluetoothSocket accepted;
                try {
                    accepted = server.accept();
                } catch (IOException e) {
                    if (!stopping) {
                        postState(Link.State.FAILED, "监听中断：" + e.getMessage());
                    }
                    break;
                }
                if (stopping || accepted == null) {
                    closeQuietlySocket(accepted);
                    break;
                }
                attach(accepted);
            }
            closeServer();
        }

        void cancel() {
            closeServer();
        }

        private void closeServer() {
            if (server != null) {
                try {
                    server.close();
                } catch (IOException ignored) {
                }
                server = null;
            }
        }

        private void closeQuietly(BluetoothSocket target) {
            if (target == null) {
                return;
            }
            try {
                target.close();
            } catch (IOException ignored) {
            }
        }
    }

    private final class ConnectThread extends Thread {
        private final BluetoothDevice device;
        private BluetoothSocket target;

        ConnectThread(BluetoothDevice device) {
            this.device = device;
        }

        @Override
        public void run() {
            try {
                target = device.createInsecureRfcommSocketToServiceRecord(uuid);
                target.connect();
            } catch (SecurityException e) {
                postState(Link.State.FAILED, "缺少蓝牙连接权限");
                return;
            } catch (IOException e) {
                postState(Link.State.FAILED, "连接失败：" + e.getMessage());
                closeQuietly();
                return;
            }
            if (stopping) {
                closeQuietly();
                return;
            }
            attach(target);
        }

        void cancel() {
            closeQuietly();
        }

        private void closeQuietly() {
            if (target != null) {
                try {
                    target.close();
                } catch (IOException ignored) {
                }
                target = null;
            }
        }
    }
}
