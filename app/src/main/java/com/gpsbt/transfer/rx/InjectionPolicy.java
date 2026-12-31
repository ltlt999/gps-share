package com.gpsbt.transfer.rx;

import com.gpsbt.transfer.nmea.NmeaInput;

import java.util.Locale;

public final class InjectionPolicy {

    public static final long MAX_AGE_MILLIS = 5000L;

    private static final float MIN_ACCURACY_M = 0.1f;
    private static final float MAX_ACCURACY_M = 100000f;

    private static final long MAX_PLAUSIBLE_AGE_MILLIS = 60000L;

    public enum Decision {
        INJECT,
        DUPLICATE,
        SATELLITES_ONLY,
        INVALID,
        EXPIRED,
        OUT_OF_RANGE
    }

    public static final class Payload {
        public double latitude;
        public double longitude;
        public double altitudeM;
        public double speedMps;
        public double bearingDeg;
        public float accuracyM = Float.NaN;
        public float verticalAccuracyM = Float.NaN;
        public float speedAccuracyMps = Float.NaN;
        public float bearingAccuracyDeg = Float.NaN;
        public long timeMillis;
        public long elapsedRealtimeNanos;
    }

    private String lastIdentity;

    public synchronized void reset() {
        lastIdentity = null;
    }

    public static String identityOf(NmeaInput in) {
        if (in.seq > 0L) {
            return "seq:" + in.seq;
        }
        return String.format(Locale.US, "fallback:%.6f,%.6f,%d",
                in.latitude, in.longitude, in.utcMillis);
    }

    public synchronized Decision decide(NmeaInput in) {
        if (in == null) {
            return Decision.INVALID;
        }
        if (in.withSatellites) {
            return Decision.SATELLITES_ONLY;
        }
        String identity = identityOf(in);
        if (identity.equals(lastIdentity)) {
            return Decision.DUPLICATE;
        }
        if (!in.valid) {
            return Decision.INVALID;
        }
        if (in.ageMillis > MAX_AGE_MILLIS) {
            return Decision.EXPIRED;
        }
        if (!inRange(in)) {
            return Decision.OUT_OF_RANGE;
        }
        lastIdentity = identity;
        return Decision.INJECT;
    }

    private static boolean inRange(NmeaInput in) {
        if (Double.isNaN(in.latitude) || in.latitude < -90d || in.latitude > 90d) {
            return false;
        }
        if (Double.isNaN(in.longitude) || in.longitude < -180d || in.longitude > 180d) {
            return false;
        }
        if (!Float.isNaN(in.accuracyM)
                && (in.accuracyM < MIN_ACCURACY_M || in.accuracyM > MAX_ACCURACY_M)) {
            return false;
        }
        return in.ageMillis >= 0L && in.ageMillis <= MAX_PLAUSIBLE_AGE_MILLIS;
    }

    public static Payload payloadOf(NmeaInput in, long nowWallMillis, long nowElapsedNanos) {
        Payload payload = new Payload();
        payload.latitude = in.latitude;
        payload.longitude = in.longitude;
        payload.altitudeM = in.altitudeM;
        payload.speedMps = in.speedMps;
        payload.bearingDeg = in.bearingDeg;
        payload.accuracyM = in.accuracyM;
        payload.verticalAccuracyM = in.verticalAccuracyM;
        payload.speedAccuracyMps = in.speedAccuracyMps;
        payload.bearingAccuracyDeg = in.bearingAccuracyDeg;
        long age = Math.max(0L, in.ageMillis);
        payload.timeMillis = nowWallMillis - age;
        payload.elapsedRealtimeNanos = nowElapsedNanos > 0L
                ? nowElapsedNanos - age * 1_000_000L
                : 0L;
        return payload;
    }
}
