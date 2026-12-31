package com.gpsbt.transfer.rx;

import com.gpsbt.transfer.nmea.NmeaInput;

public interface ReceiveLink {

    interface Callback {

        void onConnectionChanged(boolean connected, String message);

        void onLocation(NmeaInput location);

        void onProgress(long bytes, long sentences);
    }

    void start();

    void stop();

    String currentTarget();
}
