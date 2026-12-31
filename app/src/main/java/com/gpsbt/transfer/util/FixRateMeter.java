package com.gpsbt.transfer.util;

import java.util.ArrayDeque;

public final class FixRateMeter {

    private static final int MAX_SAMPLES = 32;

    private final ArrayDeque<Long> samples = new ArrayDeque<>();

    public synchronized void onFix(long fixAtMillis) {
        Long last = samples.peekLast();
        if (last != null && last.longValue() == fixAtMillis) {
            return;
        }
        samples.addLast(Long.valueOf(fixAtMillis));
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
    }

    public synchronized double rateHz() {
        if (samples.size() < 2) {
            return 0d;
        }
        long first = samples.peekFirst().longValue();
        long last = samples.peekLast().longValue();
        long span = last - first;
        if (span <= 0L) {
            return 0d;
        }
        return (samples.size() - 1) * 1000.0d / span;
    }

    public synchronized void reset() {
        samples.clear();
    }
}
