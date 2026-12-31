package com.gpsbt.transfer.nmea;

import java.util.Locale;

public final class NmeaChecksum {

    private NmeaChecksum() {
    }

    public static int xor(String body) {
        int checksum = 0;
        for (int i = 0; i < body.length(); i++) {
            checksum ^= body.charAt(i) & 0xFF;
        }
        return checksum & 0xFF;
    }

    public static String toHex(int value) {
        return String.format(Locale.US, "%02X", value & 0xFF);
    }

    public static String withChecksum(String sentence) {
        String body = sentence.startsWith("$") ? sentence.substring(1) : sentence;
        return sentence + "*" + toHex(xor(body)) + "\r\n";
    }
}
