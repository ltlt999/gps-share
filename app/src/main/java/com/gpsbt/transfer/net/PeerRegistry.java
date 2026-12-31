package com.gpsbt.transfer.net;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class PeerRegistry {

    public interface Client {

        String address();

        void write(byte[] data) throws IOException;

        void close();

        long lastReceivedAt();
    }

    private final List<Client> clients = new CopyOnWriteArrayList<>();

    public void add(Client client) {
        if (client != null) {
            clients.add(client);
        }
    }

    public boolean remove(Client client) {
        return client != null && clients.remove(client);
    }

    public int size() {
        return clients.size();
    }

    public boolean isEmpty() {
        return clients.isEmpty();
    }

    public List<Client> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(clients));
    }

    public void broadcast(byte[] data) {
        for (Client client : clients) {
            try {
                client.write(data);
            } catch (Exception e) {
                clients.remove(client);
                closeQuietly(client);
            }
        }
    }

    public void closeAll() {
        for (Client client : clients) {
            closeQuietly(client);
        }
        clients.clear();
    }

    private static void closeQuietly(Client client) {
        try {
            client.close();
        } catch (Exception ignored) {
        }
    }
}
