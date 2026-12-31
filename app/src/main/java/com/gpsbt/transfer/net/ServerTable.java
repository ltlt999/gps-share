package com.gpsbt.transfer.net;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ServerTable {

    public static final class Server {
        public final String host;
        public final int port;
        public final String name;
        public final long lastSeenAt;

        Server(String host, int port, String name, long lastSeenAt) {
            this.host = host;
            this.port = port;
            this.name = name == null ? "" : name;
            this.lastSeenAt = lastSeenAt;
        }

        public String key() {
            return host + ":" + port;
        }
    }

    private final long ttlMillis;
    private final Map<String, Server> servers = new LinkedHashMap<>();

    public ServerTable(long ttlMillis) {
        this.ttlMillis = Math.max(1L, ttlMillis);
    }

    public synchronized void upsert(String host, int port, String name, long now) {
        if (host == null || host.trim().isEmpty() || port <= 0 || port > 65535) {
            return;
        }
        Server server = new Server(host.trim(), port, name, now);
        servers.put(server.key(), server);
    }

    public synchronized List<Server> snapshot(long now) {
        List<Server> alive = new ArrayList<>();
        List<String> expired = new ArrayList<>();
        for (Server server : servers.values()) {
            if (now - server.lastSeenAt > ttlMillis) {
                expired.add(server.key());
            } else {
                alive.add(server);
            }
        }
        for (String key : expired) {
            servers.remove(key);
        }
        Collections.sort(alive, new Comparator<Server>() {
            @Override
            public int compare(Server left, Server right) {
                int byHost = left.host.compareTo(right.host);
                return byHost != 0 ? byHost : Integer.compare(left.port, right.port);
            }
        });
        return alive;
    }

    public synchronized int size() {
        return servers.size();
    }

    public synchronized void clear() {
        servers.clear();
    }
}