package com.gpsbt.transfer.state;

import java.util.Locale;

public final class NmeaLog {

    private NmeaLog() {
    }

    public static void sentence(String sentence) {
        String text = sentence == null ? "" : sentence.trim();
        if (text.isEmpty()) {
            return;
        }
        LogBus.get().log(isSatellite(text.toUpperCase(Locale.US))
                ? LogBus.Level.SAT : LogBus.Level.DATA, text);
    }

    public static boolean isSatellite(String upperCaseSentence) {
        return upperCaseSentence.contains("GSV") || upperCaseSentence.contains("GSA");
    }
}
