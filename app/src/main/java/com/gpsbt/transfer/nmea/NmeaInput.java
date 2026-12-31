package com.gpsbt.transfer.nmea;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class NmeaInput {

    public boolean valid;
    public long utcMillis;
    public double latitude;
    public double longitude;
    public double altitudeM;
    public double speedMps;
    public double bearingDeg;
    public float accuracyM = Float.NaN;

    public enum Source {
        NONE, GPS, NET;

        public String wire() {
            switch (this) {
                case GPS:
                    return "GPS";
                case NET:
                    return "NET";
                default:
                    return "NONE";
            }
        }

        public static Source fromWire(String value) {
            if (value == null) {
                return NONE;
            }
            String normalized = value.trim().toUpperCase(Locale.US);
            if ("GPS".equals(normalized)) {
                return GPS;
            }
            if ("NET".equals(normalized)) {
                return NET;
            }
            return NONE;
        }
    }

    public Source source = Source.NONE;
    public long seq;
    public long ageMillis;
    public long fixElapsedRealtimeNanos;
    public float verticalAccuracyM = Float.NaN;
    public float speedAccuracyMps = Float.NaN;
    public float bearingAccuracyDeg = Float.NaN;
    public transient boolean withSatellites;

    public int satellitesUsed;

    private final List<Sat> satellites = new ArrayList<>();

    public static final class Sat {
        public final int prn;
        public final int elevationDeg;
        public final int azimuthDeg;
        public final int snr;
        public final boolean used;
        public final String talker;

        public Sat(int prn, int elevationDeg, int azimuthDeg, int snr, boolean used) {
            this(prn, elevationDeg, azimuthDeg, snr, used, null);
        }

        public Sat(int prn, int elevationDeg, int azimuthDeg, int snr, boolean used, String talker) {
            this.prn = prn;
            this.elevationDeg = elevationDeg;
            this.azimuthDeg = azimuthDeg;
            this.snr = snr;
            this.used = used;
            this.talker = talker;
        }
    }

    public void addSat(Sat sat) {
        satellites.add(sat);
    }

    public void clearSats() {
        satellites.clear();
    }

    public List<Sat> satellites() {
        return Collections.unmodifiableList(satellites);
    }

    public int satellitesInView() {
        return satellites.size();
    }

    public NmeaInput copy() {
        NmeaInput copy = new NmeaInput();
        copy.valid = valid;
        copy.utcMillis = utcMillis;
        copy.latitude = latitude;
        copy.longitude = longitude;
        copy.altitudeM = altitudeM;
        copy.speedMps = speedMps;
        copy.bearingDeg = bearingDeg;
        copy.accuracyM = accuracyM;
        copy.satellitesUsed = satellitesUsed;
        copy.source = source;
        copy.seq = seq;
        copy.ageMillis = ageMillis;
        copy.fixElapsedRealtimeNanos = fixElapsedRealtimeNanos;
        copy.verticalAccuracyM = verticalAccuracyM;
        copy.speedAccuracyMps = speedAccuracyMps;
        copy.bearingAccuracyDeg = bearingAccuracyDeg;
        copy.withSatellites = withSatellites;
        for (Sat sat : satellites) {
            copy.addSat(sat);
        }
        return copy;
    }

    public long computeAgeMillis(long nowElapsedRealtimeNanos, long nowWallMillis) {
        if (fixElapsedRealtimeNanos > 0 && nowElapsedRealtimeNanos > fixElapsedRealtimeNanos) {
            return (nowElapsedRealtimeNanos - fixElapsedRealtimeNanos) / 1_000_000L;
        }
        if (utcMillis > 0) {
            return Math.max(0L, nowWallMillis - utcMillis);
        }
        return 0L;
    }
}
