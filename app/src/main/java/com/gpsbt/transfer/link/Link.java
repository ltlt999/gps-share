package com.gpsbt.transfer.link;

import java.io.IOException;

public interface Link {

    enum State { IDLE, WAITING, CONNECTING, CONNECTED, FAILED, DISCONNECTED }

    interface Listener {

        void onState(State state, String message);

        void onPeerJoined(Peer peer);

        void onPeerLeft(Peer peer, String reason);
    }

    void start();

    void stop();

    void write(byte[] data) throws IOException;

    boolean isConnected();

    void resetConnection();
}
