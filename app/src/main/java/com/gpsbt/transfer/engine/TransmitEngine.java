package com.gpsbt.transfer.engine;

import com.gpsbt.transfer.nmea.NmeaGenerator;
import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.nmea.NmeaSentenceType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Set;

public final class TransmitEngine {

    public interface Sink {
        void write(byte[] data, int length) throws IOException;
    }

    private final Sink sink;
    private final NmeaGenerator generator;
    private final Set<NmeaSentenceType> enabled;
    private final long staleMillis;

    private final Deque<NmeaInput> queue = new ArrayDeque<>();
    private volatile NmeaInput lastSent;

    private volatile long sentences;
    private volatile long frames;
    private volatile long bytes;
    private volatile long startedAt;
    private volatile long lastFrameAt;

    public TransmitEngine(Sink sink, NmeaGenerator generator,
                          Set<NmeaSentenceType> enabled, long staleMillis) {
        this.sink = sink;
        this.generator = generator;
        this.enabled = enabled;
        this.staleMillis = staleMillis;
    }

    public void publish(NmeaInput input) {
        if (input == null) {
            return;
        }
        synchronized (queue) {
            queue.addLast(input);
        }
    }

    public boolean hasPending() {
        synchronized (queue) {
            return !queue.isEmpty();
        }
    }

    public List<String> tick(long nowMillis, long nowElapsedNanos) throws IOException {
        NmeaInput input;
        synchronized (queue) {
            input = queue.pollFirst();
        }
        if (input == null) {
            return Collections.emptyList();
        }
        long age = input.computeAgeMillis(nowElapsedNanos, nowMillis);
        if (age > staleMillis) {
            return Collections.emptyList();
        }
        String frame = generator.buildFrame(input, enabled, age);
        byte[] data = frame.getBytes(StandardCharsets.US_ASCII);
        if (data.length > 0) {
            sink.write(data, data.length);
        }
        if (startedAt == 0) {
            startedAt = nowMillis;
        }
        lastFrameAt = nowMillis;
        lastSent = input;
        frames++;
        sentences += countSentences(frame);
        bytes += data.length;

        List<String> result = new ArrayList<>();
        for (String line : frame.split("\r\n")) {
            if (!line.isEmpty()) {
                result.add(line + "\r\n");
            }
        }
        return result;
    }

    public String tickKeepalive(long nowMillis, long nowElapsedNanos) throws IOException {
        NmeaInput last = lastSent;
        long age = last == null ? 0L : last.computeAgeMillis(nowElapsedNanos, nowMillis);
        String frame = generator.keepaliveFrame(last, age, nowMillis);
        byte[] data = frame.getBytes(StandardCharsets.US_ASCII);
        sink.write(data, data.length);
        sentences += countSentences(frame);
        bytes += data.length;
        lastFrameAt = nowMillis;
        return frame.trim();
    }

    public long sentences() {
        return sentences;
    }

    public long frames() {
        return frames;
    }

    public long bytes() {
        return bytes;
    }

    public double rateHz(long nowMillis) {
        if (startedAt == 0 || nowMillis <= startedAt) {
            return 0d;
        }
        return frames * 1000.0 / (nowMillis - startedAt);
    }

    public void resetCounters() {
        sentences = 0;
        frames = 0;
        bytes = 0;
        startedAt = 0;
        lastFrameAt = 0;
    }

    private static int countSentences(String frame) {
        int count = 0;
        for (String line : frame.split("\r\n")) {
            if (!line.isEmpty()) {
                count++;
            }
        }
        return count;
    }
}
