package com.gpsbt.transfer.rx;

import com.gpsbt.transfer.nmea.NmeaChecksum;
import com.gpsbt.transfer.nmea.NmeaGenerator;
import com.gpsbt.transfer.nmea.NmeaInput;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class NmeaParser {

    private static final double KNOTS_TO_MS = 1.0d / NmeaGenerator.MS_TO_KNOTS;
    private static final int MIN_SENTENCE_FIELD_LENGTH = 5;

    private static final class SatEntry {
        final int prn;
        final int elevation;
        final int azimuth;
        final int snr;
        final String talker;
        boolean used;

        SatEntry(int prn, int elevation, int azimuth, int snr, String talker) {
            this.prn = prn;
            this.elevation = elevation;
            this.azimuth = azimuth;
            this.snr = snr;
            this.talker = talker;
        }
    }

    private final NmeaInput state = new NmeaInput();
    private final List<SatEntry> entries = new ArrayList<>();
    private final Set<Integer> usedPrns = new HashSet<>();
    private final Clock clock;
    private boolean hasFix;

    private boolean positionPending;

    private long pendingSinceMillis;

    private boolean pendingHasShare;

    private float metaAccuracyM = Float.NaN;

    private boolean seenShareInFrame;

    private boolean senderSendsShare;

    public interface Clock {
        long nowMillis();
    }

    public static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nowMillis() {
            return System.currentTimeMillis();
        }
    };

    public NmeaParser() {
        this(SYSTEM_CLOCK);
    }

    public NmeaParser(Clock clock) {
        this.clock = clock == null ? SYSTEM_CLOCK : clock;
    }

    public void reset() {
        state.valid = false;
        state.utcMillis = 0L;
        state.latitude = 0d;
        state.longitude = 0d;
        state.altitudeM = 0d;
        state.speedMps = 0d;
        state.bearingDeg = 0d;
        state.accuracyM = Float.NaN;
        state.satellitesUsed = 0;
        state.clearSats();
        entries.clear();
        usedPrns.clear();
        hasFix = false;
        positionPending = false;
        pendingSinceMillis = 0L;
        pendingHasShare = false;
        metaAccuracyM = Float.NaN;
        seenShareInFrame = false;
        senderSendsShare = false;
        state.seq = 0L;
        state.ageMillis = 0L;
        state.source = NmeaInput.Source.NONE;
        state.verticalAccuracyM = Float.NaN;
        state.speedAccuracyMps = Float.NaN;
        state.bearingAccuracyDeg = Float.NaN;
    }

    public NmeaInput accept(String line) {
        if (line == null) {
            return null;
        }
        String text = line.trim();
        if (text.isEmpty() || text.charAt(0) != '$') {
            return null;
        }
        String body = verifiedBody(text);
        if (body == null) {
            return null;
        }
        String[] f = body.split(",", -1);
        if (f.length == 0 || f[0].length() < MIN_SENTENCE_FIELD_LENGTH) {
            return null;
        }
        String head = f[0].toUpperCase(Locale.US);
        if ("GPSSHARE".equals(head)) {
            NmeaInput deferred = flushPendingPosition();
            seenShareInFrame = true;
            senderSendsShare = true;
            applyShare(f);
            return deferred;
        }
        String type = head.substring(head.length() - 3);
        if ("GGA".equals(type)) {
            NmeaInput deferred = flushPendingPosition();
            boolean hadShare = seenShareInFrame;
            if (!hadShare) {
                metaAccuracyM = Float.NaN;
            }
            seenShareInFrame = false;
            entries.clear();
            usedPrns.clear();
            if (applyGga(f)) {
                hasFix = true;
            }
            positionPending = true;
            pendingSinceMillis = clock.nowMillis();
            pendingHasShare = hadShare;
            return deferred;
        }
        if ("RMC".equals(type)) {
            if (applyRmc(f)) {
                hasFix = true;
            }
            positionPending = false;
            return publishPosition();
        }
        if ("GSA".equals(type)) {
            applyGsa(f);
            return null;
        }
        if ("GSV".equals(type)) {
            applyGsv(f);
            return publishSatellites();
        }
        return null;
    }

    private NmeaInput publishPosition() {
        if (!hasFix) {
            return null;
        }
        NmeaInput snap = state.copy();
        snap.clearSats();
        snap.withSatellites = false;
        applyMetaAccuracy(snap);
        return snap;
    }

    private NmeaInput publishSatellites() {
        if (!hasFix) {
            return null;
        }
        NmeaInput snap = state.copy();
        snap.clearSats();
        for (SatEntry entry : entries) {
            snap.addSat(new NmeaInput.Sat(entry.prn, entry.elevation, entry.azimuth,
                    entry.snr, entry.used, entry.talker));
        }
        snap.withSatellites = true;
        applyMetaAccuracy(snap);
        return snap;
    }

    private void applyMetaAccuracy(NmeaInput snap) {
        if (!Float.isNaN(metaAccuracyM)) {
            snap.accuracyM = metaAccuracyM;
        }
    }

    private NmeaInput flushPendingPosition() {
        if (!positionPending) {
            return null;
        }
        positionPending = false;
        NmeaInput snap = publishPosition();
        if (snap != null && pendingHasShare) {
            long waited = clock.nowMillis() - pendingSinceMillis;
            if (waited > 0L) {
                snap.ageMillis += waited;
            }
        }
        return snap;
    }

    private static String verifiedBody(String sentence) {
        int star = sentence.indexOf('*');
        if (star <= 1) {
            return null;
        }
        String body = sentence.substring(1, star);
        String given = sentence.substring(star + 1).trim();
        if (given.length() < 2) {
            return null;
        }
        String expected = NmeaChecksum.toHex(NmeaChecksum.xor(body));
        return expected.equalsIgnoreCase(given.substring(0, 2)) ? body : null;
    }

    private boolean applyGga(String[] f) {
        if (f.length < 10) {
            return false;
        }
        state.valid = parseInt(f[6], 0) > 0;
        long time = parseUtcTime(f[1]);
        if (time > 0) {
            state.utcMillis = time;
        }
        double lat = parseCoordinate(f[2], f[3], false);
        double lon = parseCoordinate(f[4], f[5], true);
        if (!Double.isNaN(lat)) {
            state.latitude = lat;
        }
        if (!Double.isNaN(lon)) {
            state.longitude = lon;
        }
        state.satellitesUsed = Math.max(0, parseInt(f[7], 0));
        state.altitudeM = parseDouble(f[9], 0d);
        if (senderSendsShare) {
            state.accuracyM = Float.NaN;
        } else {
            double hdop = parseDouble(f[8], Double.NaN);
            state.accuracyM = Double.isNaN(hdop) ? Float.NaN : (float) (hdop * 5.0d);
        }
        return true;
    }

    private boolean applyRmc(String[] f) {
        if (f.length < 10) {
            return false;
        }
        boolean active = "A".equalsIgnoreCase(f[2]);
        state.valid = active;
        long time = parseUtcTime(f[1]);
        long date = parseUtcDate(f[9]);
        if (time > 0 && date > 0) {
            state.utcMillis = date + time;
        } else if (time > 0) {
            state.utcMillis = time;
        }
        double lat = parseCoordinate(f[3], f[4], false);
        double lon = parseCoordinate(f[5], f[6], true);
        if (!Double.isNaN(lat)) {
            state.latitude = lat;
        }
        if (!Double.isNaN(lon)) {
            state.longitude = lon;
        }
        double knots = parseDouble(f[7], 0d);
        state.speedMps = active ? Math.max(0d, knots * KNOTS_TO_MS) : 0d;
        double course = parseDouble(f[8], 0d);
        state.bearingDeg = active ? normalize360(course) : 0d;
        return true;
    }

    private void applyGsv(String[] f) {
        if (f.length < 4) {
            return;
        }
        String talker = f[0].length() >= 2 ? f[0].substring(0, 2) : null;
        for (int i = 4; i + 3 < f.length; i += 4) {
            int prn = parseInt(f[i], -1);
            if (prn <= 0) {
                continue;
            }
            SatEntry entry = new SatEntry(prn, parseInt(f[i + 1], 0),
                    parseInt(f[i + 2], 0), parseInt(f[i + 3], 0), talker);
            entry.used = usedPrns.contains(prn);
            entries.add(entry);
        }
    }

    private void applyGsa(String[] f) {
        if (f.length < 3) {
            return;
        }
        usedPrns.clear();
        for (int i = 3; i < f.length && i <= 14; i++) {
            int prn = parseInt(f[i], -1);
            if (prn > 0) {
                usedPrns.add(prn);
            }
        }
        for (SatEntry entry : entries) {
            entry.used = usedPrns.contains(entry.prn);
        }
    }

    private void applyShare(String[] f) {
        state.seq = 0L;
        state.ageMillis = 0L;
        state.source = NmeaInput.Source.NONE;
        state.verticalAccuracyM = Float.NaN;
        state.speedAccuracyMps = Float.NaN;
        state.bearingAccuracyDeg = Float.NaN;
        metaAccuracyM = Float.NaN;
        for (int i = 2; i < f.length; i++) {
            String field = f[i];
            if (field == null || field.isEmpty()) {
                continue;
            }
            int eq = field.indexOf('=');
            if (eq <= 0 || eq == field.length() - 1) {
                continue;
            }
            String key = field.substring(0, eq).trim().toUpperCase(Locale.US);
            String value = field.substring(eq + 1).trim();
            if ("SEQ".equals(key)) {
                state.seq = (long) parseDouble(value, 0d);
            } else if ("AGE".equals(key)) {
                state.ageMillis = (long) parseDouble(value, 0d);
            } else if ("SRC".equals(key)) {
                state.source = NmeaInput.Source.fromWire(value);
            } else if ("ACC".equals(key)) {
                metaAccuracyM = parseFiniteFloat(value);
            } else if ("VACC".equals(key)) {
                state.verticalAccuracyM = parseFiniteFloat(value);
            } else if ("SACC".equals(key)) {
                state.speedAccuracyMps = parseFiniteFloat(value);
            } else if ("BACC".equals(key)) {
                state.bearingAccuracyDeg = parseFiniteFloat(value);
            }
        }
    }

    private static float parseFiniteFloat(String value) {
        double parsed = parseDouble(value, Double.NaN);
        if (!Double.isFinite(parsed)) {
            return Float.NaN;
        }
        float result = (float) parsed;
        return Float.isFinite(result) ? result : Float.NaN;
    }

    private static double parseCoordinate(String value, String hemisphere, boolean longitude) {
        if (value == null || value.trim().isEmpty()) {
            return Double.NaN;
        }
        double raw;
        try {
            raw = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
        double degrees = Math.floor(raw / 100.0d);
        double minutes = raw - degrees * 100.0d;
        double result = degrees + minutes / 60.0d;
        if (hemisphere != null) {
            String h = hemisphere.trim().toUpperCase(Locale.US);
            if ("S".equals(h) || "W".equals(h)) {
                result = -result;
            }
        }
        return result;
    }

    private static long parseUtcTime(String value) {
        if (value == null || value.length() < 6) {
            return 0L;
        }
        try {
            int hour = Integer.parseInt(value.substring(0, 2));
            int minute = Integer.parseInt(value.substring(2, 4));
            int second = Integer.parseInt(value.substring(4, 6));
            long millis = (long) hour * 3600_000L + (long) minute * 60_000L + second * 1000L;
            if (value.length() > 7) {
                double fraction = Double.parseDouble("0" + value.substring(6));
                millis += Math.round(fraction * 1000.0d);
            }
            return millis;
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static long parseUtcDate(String value) {
        if (value == null || value.length() < 6) {
            return 0L;
        }
        try {
            int day = Integer.parseInt(value.substring(0, 2));
            int month = Integer.parseInt(value.substring(2, 4));
            int year = 2000 + Integer.parseInt(value.substring(4, 6));
            java.util.Calendar calendar = java.util.Calendar.getInstance(
                    java.util.TimeZone.getTimeZone("UTC"), Locale.US);
            calendar.clear();
            calendar.set(year, month - 1, day, 0, 0, 0);
            return calendar.getTimeInMillis();
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String value, double fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double normalize360(double value) {
        double v = value % 360.0d;
        return v < 0 ? v + 360.0d : v;
    }
}
