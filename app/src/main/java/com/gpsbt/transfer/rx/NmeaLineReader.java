package com.gpsbt.transfer.rx;

import java.io.IOException;
import java.io.InputStream;

public final class NmeaLineReader {

    private final InputStream in;
    private final byte[] buffer = new byte[1024];
    private final StringBuilder pending = new StringBuilder();
    private long bytesRead;
    private long lineCount;

    public NmeaLineReader(InputStream in) {
        this.in = in;
    }

    public String readLine() throws IOException {
        while (true) {
            int newline = pending.indexOf("\n");
            if (newline >= 0) {
                String raw = pending.substring(0, newline);
                pending.delete(0, newline + 1);
                return count(raw);
            }
            int read = in.read(buffer);
            if (read < 0) {
                if (pending.length() == 0) {
                    return null;
                }
                String raw = pending.toString();
                pending.setLength(0);
                return count(raw);
            }
            bytesRead += read;
            for (int i = 0; i < read; i++) {
                pending.append((char) (buffer[i] & 0xFF));
            }
        }
    }

    private String count(String raw) {
        String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
        lineCount++;
        return line;
    }

    public long bytesRead() {
        return bytesRead;
    }

    public long lineCount() {
        return lineCount;
    }
}
