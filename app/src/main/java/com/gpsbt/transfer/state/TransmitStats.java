package com.gpsbt.transfer.state;

public final class TransmitStats {

    public volatile long sentences;
    public volatile long frames;
    public volatile long bytes;
    public volatile long lastFrameAt;
    public volatile long startedAt;
    public volatile double rateHz;
    public volatile double fixRateHz;

    public void reset() {
        sentences = 0;
        frames = 0;
        bytes = 0;
        lastFrameAt = 0;
        startedAt = 0;
        rateHz = 0;
        fixRateHz = 0;
    }
}
