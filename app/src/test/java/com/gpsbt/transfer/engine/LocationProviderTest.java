package com.gpsbt.transfer.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.gpsbt.transfer.nmea.NmeaInput;

import org.junit.Test;

public class LocationProviderTest {

    private static final long SEC = 1000L;

    @Test
    public void networkFixSuppressedWhileGpsHealthy() {
        assertFalse(LocationProvider.shouldEmitNetworkFix(
                100_000L, 90_000L, 103_000L, 10 * SEC));
    }

    @Test
    public void networkFixEmittedAfterGpsSilence() {
        assertTrue(LocationProvider.shouldEmitNetworkFix(
                100_000L, 90_000L, 111_000L, 10 * SEC));
    }

    @Test
    public void networkFixWaitsFromStartWhenNoGpsEver() {
        assertFalse(LocationProvider.shouldEmitNetworkFix(
                0L, 100_000L, 105_000L, 10 * SEC));
        assertTrue(LocationProvider.shouldEmitNetworkFix(
                0L, 100_000L, 111_000L, 10 * SEC));
    }

    @Test
    public void boundaryIsInclusive() {
        assertFalse(LocationProvider.shouldEmitNetworkFix(
                0L, 0L, 10 * SEC, 10 * SEC));
        assertTrue(LocationProvider.shouldEmitNetworkFix(
                0L, 0L, 10 * SEC + 1, 10 * SEC));
    }


    @Test
    public void keepsRealFixTimeInsteadOfNow() {
        NmeaInput input = new NmeaInput();
        long fixTime = 1_700_000_000_000L;

        LocationProvider.applyFixMetadata(input, fixTime, 5_000_000_000L,
                12.5f, 8f, 0.8f, 15f, 1_700_000_000_900L);

        assertEquals(fixTime, input.utcMillis);
        assertEquals(5_000_000_000L, input.fixElapsedRealtimeNanos);
    }

    @Test
    public void fallsBackToNowWhenFixTimeMissing() {
        NmeaInput input = new NmeaInput();

        LocationProvider.applyFixMetadata(input, 0L, 0L,
                Float.NaN, Float.NaN, Float.NaN, Float.NaN, 1_700_000_000_900L);

        assertEquals(1_700_000_000_900L, input.utcMillis);
        assertEquals(0L, input.fixElapsedRealtimeNanos);
    }

    @Test
    public void carriesThreeDimensionalAccuracy() {
        NmeaInput input = new NmeaInput();

        LocationProvider.applyFixMetadata(input, 1_700_000_000_000L, 0L,
                12.5f, 8f, 0.8f, 15f, 1_700_000_000_900L);

        assertEquals(12.5f, input.accuracyM, 0.001f);
        assertEquals(8f, input.verticalAccuracyM, 0.001f);
        assertEquals(0.8f, input.speedAccuracyMps, 0.001f);
        assertEquals(15f, input.bearingAccuracyDeg, 0.001f);
    }

    @Test
    public void keepsUnknownAccuracyAsNaN() {
        NmeaInput input = new NmeaInput();

        LocationProvider.applyFixMetadata(input, 1_700_000_000_000L, 0L,
                Float.NaN, Float.NaN, Float.NaN, Float.NaN, 1_700_000_000_900L);

        assertTrue(Float.isNaN(input.accuracyM));
        assertTrue(Float.isNaN(input.verticalAccuracyM));
        assertTrue(Float.isNaN(input.speedAccuracyMps));
        assertTrue(Float.isNaN(input.bearingAccuracyDeg));
    }

    @Test
    public void accuracyApisAreGuardedBelowApi26() {
        android.location.Location location = new android.location.Location("gps");

        assertTrue(Float.isNaN(LocationProvider.verticalAccuracy(location, 25)));
        assertTrue(Float.isNaN(LocationProvider.speedAccuracy(location, 25)));
        assertTrue(Float.isNaN(LocationProvider.bearingAccuracy(location, 25)));
        assertTrue(Float.isNaN(LocationProvider.verticalAccuracy(location, 26)));
        assertTrue(Float.isNaN(LocationProvider.speedAccuracy(location, 26)));
        assertTrue(Float.isNaN(LocationProvider.bearingAccuracy(location, 26)));
    }
}
