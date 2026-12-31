package com.gpsbt.transfer.rx;

import android.os.Handler;

import com.gpsbt.transfer.nmea.NmeaInput;

import java.io.IOException;
import java.io.InputStream;

final class NmeaStreamPump {

    private static final long PROGRESS_INTERVAL_MILLIS = 200L;

    interface Listener {
        void onSentence(String line);

        void onSnapshot(NmeaInput snapshot);

        void onProgress(long bytes, long sentences);
    }

    private final NmeaParser parser = new NmeaParser();
    private final Listener listener;
    private final Handler main;

    private volatile long totalBytes;
    private volatile long totalSentences;
    private long lastReportedAt;

    NmeaStreamPump(Listener listener, Handler main) {
        this.listener = listener;
        this.main = main;
    }

    void resetParser() {
        parser.reset();
    }

    void pump(InputStream in) throws IOException {
        NmeaLineReader reader = new NmeaLineReader(in);
        final long baseBytes = totalBytes;
        final long baseSentences = totalSentences;
        String line;
        while ((line = reader.readLine()) != null) {
            totalBytes = baseBytes + reader.bytesRead();
            totalSentences = baseSentences + reader.lineCount();
            listener.onSentence(line);
            reportProgress(false);
            final NmeaInput parsed = parser.accept(line);
            if (parsed != null) {
                final NmeaInput snapshot = parsed;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onSnapshot(snapshot);
                    }
                });
            }
        }
        totalBytes = baseBytes + reader.bytesRead();
        totalSentences = baseSentences + reader.lineCount();
        reportProgress(true);
    }

    private void reportProgress(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastReportedAt < PROGRESS_INTERVAL_MILLIS) {
            return;
        }
        lastReportedAt = now;
        final long bytes = totalBytes;
        final long sentences = totalSentences;
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onProgress(bytes, sentences);
            }
        });
    }
}
