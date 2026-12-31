package com.gpsbt.transfer.rx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.gpsbt.transfer.nmea.NmeaGenerator;
import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.nmea.NmeaSentenceType;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class NmeaParserTest {

    private static final double LAT = 31.230416d;
    private static final double LON = 121.473701d;
    private static final long UTC = 1695512345000L;

    private NmeaParser parser;
    private NmeaGenerator generator;

    @Before
    public void setUp() {
        parser = new NmeaParser();
        generator = new NmeaGenerator(1.0f);
    }

    private static NmeaInput sample() {
        NmeaInput in = new NmeaInput();
        in.valid = true;
        in.utcMillis = UTC;
        in.latitude = LAT;
        in.longitude = LON;
        in.altitudeM = 12.5d;
        in.speedMps = 10.0d;
        in.bearingDeg = 87.0d;
        in.satellitesUsed = 7;
        in.addSat(new NmeaInput.Sat(3, 45, 120, 42, true, "GP"));
        in.addSat(new NmeaInput.Sat(14, 12, 300, 28, true, "GP"));
        in.addSat(new NmeaInput.Sat(22, 70, 40, 0, false, "GP"));
        return in;
    }

    @Test
    public void roundTripThroughGenerator() {
        NmeaInput source = sample();
        Set<NmeaSentenceType> all = EnumSet.allOf(NmeaSentenceType.class);
        String frame = generator.buildFrame(source, all, 0L);

        NmeaInput parsed = null;
        for (String line : frame.split("\r\n")) {
            NmeaInput snapshot = parser.accept(line);
            if (snapshot != null) {
                parsed = snapshot;
            }
        }

        assertNotNull(parsed);
        assertTrue(parsed.valid);
        assertEquals(LAT, parsed.latitude, 1e-4);
        assertEquals(LON, parsed.longitude, 1e-4);
        assertEquals(12.5d, parsed.altitudeM, 0.1d);
        assertEquals(10.0d, parsed.speedMps, 0.1d);
        assertEquals(87.0d, parsed.bearingDeg, 0.1d);
        assertEquals(7, parsed.satellitesUsed);
        assertEquals(3, parsed.satellitesInView());
    }

    @Test
    public void gsvFeedsSatelliteListWithTalker() {
        NmeaInput source = sample();
        String frame = generator.buildFrame(source, EnumSet.of(NmeaSentenceType.GSV), 0L);

        parser.accept(generator.gga(source));
        NmeaInput parsed = null;
        for (String line : frame.split("\r\n")) {
            parsed = parser.accept(line);
        }
        assertNotNull(parsed);
        assertEquals(3, parsed.satellitesInView());
        assertEquals(3, parsed.satellites().get(0).prn);
        assertEquals(42, parsed.satellites().get(0).snr);
        assertEquals("GP", parsed.satellites().get(0).talker);
    }

    @Test
    public void gsaMarksUsedSatellites() {
        NmeaInput source = sample();
        parser.accept(generator.gga(source));
        for (String line : generator.gsa(source).split("\r\n")) {
            parser.accept(line);
        }
        NmeaInput parsed = null;
        for (String line : generator.gsv(source)) {
            parsed = parser.accept(line);
        }
        assertNotNull(parsed);
        assertEquals(2, countUsed(parsed));
    }

    private static int countUsed(NmeaInput input) {
        int used = 0;
        for (NmeaInput.Sat sat : input.satellites()) {
            if (sat.used) {
                used++;
            }
        }
        return used;
    }

    @Test
    public void southAndWestHemispheresAreNegative() {
        NmeaInput source = new NmeaInput();
        source.valid = true;
        source.utcMillis = UTC;
        source.latitude = -33.8688d;
        source.longitude = -151.2093d;
        source.satellitesUsed = 4;

        parser.accept(generator.gga(source));
        NmeaInput parsed = null;
        for (String line : generator.gsv(sample())) {
            parsed = parser.accept(line);
        }

        assertNotNull(parsed);
        assertEquals(-33.8688d, parsed.latitude, 1e-4);
        assertEquals(-151.2093d, parsed.longitude, 1e-4);
    }

    @Test
    public void invalidFixIsReportedAsInvalid() {
        NmeaInput source = new NmeaInput();
        source.valid = false;
        source.utcMillis = UTC;

        parser.accept(generator.gga(source));
        NmeaInput parsed = null;
        for (String line : generator.gsv(sample())) {
            parsed = parser.accept(line);
        }
        assertNotNull(parsed);
        assertTrue(!parsed.valid);
    }

    @Test
    public void badChecksumIsRejected() {
        String good = generator.gga(sample());
        String broken = good.substring(0, good.length() - 5) + "00\r\n";

        assertNull(parser.accept(broken));
    }

    @Test
    public void unrecognisedAndEmptyLinesAreIgnored() {
        assertNull(parser.accept(""));
        assertNull(parser.accept("   "));
        assertNull(parser.accept("不是 NMEA"));
        assertNull(parser.accept(null));
        assertNull(parser.accept("$GPVTG,87.0,T,,10.0,N,18.5,K,A*05"));
    }

    @Test
    public void resetClearsAccumulatedState() {
        parser.accept(generator.gga(sample()));
        parser.reset();

        parser.accept(generator.gga(new NmeaInput()));
        NmeaInput parsed = null;
        for (String line : generator.gsv(sample())) {
            parsed = parser.accept(line);
        }
        assertNotNull(parsed);
        assertTrue(!parsed.valid);
    }

    @Test
    public void ggaClearsAccumulatedSatellitesBetweenCycles() {
        NmeaInput source = sample();
        for (int i = 0; i < 3; i++) {
            parser.accept(generator.gga(source));
            NmeaInput parsed = null;
            for (String line : generator.gsv(source)) {
                parsed = parser.accept(line);
            }
            assertNotNull("第 " + (i + 1) + " 轮 GSV 应发布快照", parsed);
            assertEquals("第 " + (i + 1) + " 轮累积到的卫星数", 3, parsed.satellitesInView());
        }
    }


    private String share(NmeaInput in, long seq, long ageMillis, NmeaInput.Source src) {
        in.seq = seq;
        in.source = src;
        return generator.gpsShare(in, ageMillis);
    }

    @Test
    public void parsesGpsShareMetadata() {
        NmeaInput in = sample();
        in.accuracyM = 12.5f;
        in.verticalAccuracyM = 8.0f;
        in.speedAccuracyMps = 0.8f;
        in.bearingAccuracyDeg = 15.0f;

        parser.accept(share(in, 77L, 842L, NmeaInput.Source.NET));

        NmeaInput snap = parser.accept(generator.rmc(in));
        assertNotNull(snap);
        assertEquals(77L, snap.seq);
        assertEquals(842L, snap.ageMillis);
        assertEquals(NmeaInput.Source.NET, snap.source);
        assertEquals(12.5f, snap.accuracyM, 0.001f);
        assertEquals(8.0f, snap.verticalAccuracyM, 0.001f);
        assertEquals(0.8f, snap.speedAccuracyMps, 0.001f);
        assertEquals(15.0f, snap.bearingAccuracyDeg, 0.001f);
    }

    @Test
    public void gpsShareAccuracyBeatsHdopFallback() {
        NmeaInput shareIn = sample();
        shareIn.accuracyM = 12.5f;
        NmeaInput ggaIn = sample();
        ggaIn.accuracyM = 5.0f;

        parser.accept(share(shareIn, 1L, 100L, NmeaInput.Source.GPS));
        parser.accept(generator.gga(ggaIn));
        NmeaInput snap = parser.accept(generator.rmc(ggaIn));

        assertNotNull(snap);
        assertEquals(12.5f, snap.accuracyM, 0.001f);
    }

    @Test
    public void hdopFallbackStillAppliesWithoutShare() {
        NmeaInput in = sample();
        in.accuracyM = 5.0f;
        parser.accept(generator.gga(in));
        NmeaInput snap = parser.accept(generator.rmc(in));

        assertNotNull(snap);
        assertEquals(5.0f, snap.accuracyM, 0.001f);
    }

    @Test
    public void shareMetadataDoesNotLeakIntoNextFrame() {
        NmeaInput first = sample();
        first.accuracyM = 12.5f;
        first.verticalAccuracyM = 8.0f;

        parser.accept(share(first, 1L, 100L, NmeaInput.Source.GPS));
        NmeaInput snap1 = parser.accept(generator.rmc(first));
        assertNotNull(snap1);
        assertEquals(8.0f, snap1.verticalAccuracyM, 0.001f);

        NmeaInput second = sample();
        second.accuracyM = 12.5f;
        second.verticalAccuracyM = Float.NaN;

        parser.accept(share(second, 2L, 120L, NmeaInput.Source.GPS));
        NmeaInput snap2 = parser.accept(generator.rmc(second));

        assertNotNull(snap2);
        assertTrue("上一帧的垂直精度不该泄漏到这一帧",
                Float.isNaN(snap2.verticalAccuracyM));
        assertEquals(12.5f, snap2.accuracyM, 0.001f);
        assertEquals(2L, snap2.seq);
    }

    @Test
    public void nonFiniteAccuracyOnWireIsTreatedAsUnknown() {
        NmeaInput in = sample();
        String body = "GPSSHARE,1,SEQ=9,ACC=Infinity,AGE=30,SRC=GPS";
        String crafted = "$" + body + "*"
                + com.gpsbt.transfer.nmea.NmeaChecksum.toHex(
                        com.gpsbt.transfer.nmea.NmeaChecksum.xor(body));

        parser.accept(crafted);
        NmeaInput snap = parser.accept(generator.rmc(in));

        assertNotNull(snap);
        assertTrue("Infinity 不是精度", Float.isNaN(snap.accuracyM));
        assertEquals(9L, snap.seq);
        assertEquals(30L, snap.ageMillis);
    }


    @Test
    public void positionPublishedOnRmcExactlyOnce() {
        NmeaInput in = sample();
        Set<NmeaSentenceType> all = EnumSet.allOf(NmeaSentenceType.class);
        String frame = generator.buildFrame(in, all, 100L);

        List<NmeaInput> publishes = new ArrayList<>();
        for (String line : frame.split("\r\n")) {
            NmeaInput snap = parser.accept(line);
            if (snap != null) {
                publishes.add(snap);
            }
        }

        assertEquals(2, publishes.size());
        assertFalse(publishes.get(0).withSatellites);
        assertTrue(publishes.get(1).withSatellites);
    }

    @Test
    public void ggaDoesNotPublishLeftoverAnyMore() {
        NmeaInput in = sample();
        assertNull(parser.accept(generator.gga(in)));
    }

    @Test
    public void positionWithoutRmcIsPublishedAtNextFrameStart() {
        NmeaInput in = sample();
        assertNull(parser.accept(generator.gga(in)));
        NmeaInput snap = parser.accept(share(in, 2L, 50L, NmeaInput.Source.GPS));
        assertNotNull(snap);
        assertEquals(in.latitude, snap.latitude, 1e-4);
    }


    @Test
    public void v2SenderSayingAccuracyUnknownIsNotGivenAFabricatedOne() {
        NmeaInput shareIn = sample();
        shareIn.accuracyM = Float.NaN;
        NmeaInput ggaIn = sample();
        ggaIn.accuracyM = 5.0f;

        parser.accept(share(shareIn, 1L, 100L, NmeaInput.Source.GPS));
        parser.accept(generator.gga(ggaIn));
        NmeaInput snap = parser.accept(generator.rmc(ggaIn));

        assertNotNull(snap);
        assertTrue("发送端明说精度未知，接收端不许编一个出来",
                Float.isNaN(snap.accuracyM));
    }

    @Test
    public void v2SenderWithAccuracyStillWins() {
        NmeaInput shareIn = sample();
        shareIn.accuracyM = 12.5f;
        NmeaInput ggaIn = sample();
        ggaIn.accuracyM = 5.0f;

        parser.accept(share(shareIn, 1L, 100L, NmeaInput.Source.GPS));
        parser.accept(generator.gga(ggaIn));
        NmeaInput snap = parser.accept(generator.rmc(ggaIn));

        assertNotNull(snap);
        assertEquals(12.5f, snap.accuracyM, 0.001f);
    }


    private static final class FakeClock implements NmeaParser.Clock {
        long now = 1_000_000L;

        @Override
        public long nowMillis() {
            return now;
        }
    }

    @Test
    public void deferredPositionCarriesTheWaitTimeInItsAge() {
        FakeClock clock = new FakeClock();
        NmeaParser clocked = new NmeaParser(clock);
        NmeaInput in = sample();

        clocked.accept(share(in, 1L, 0L, NmeaInput.Source.GPS));
        clocked.accept(generator.gga(in));
        clock.now = 1_001_000L;
        NmeaInput snap = clocked.accept(share(in, 2L, 1000L, NmeaInput.Source.GPS));

        assertNotNull(snap);
        assertEquals(1000L, snap.ageMillis);
    }

    @Test
    public void deferredPositionFromLegacySenderKeepsAgeZero() {
        FakeClock clock = new FakeClock();
        NmeaParser clocked = new NmeaParser(clock);
        NmeaInput in = sample();

        clocked.accept(generator.gga(in));
        clock.now = 1_001_000L;
        NmeaInput snap = clocked.accept(generator.gga(in));

        assertNotNull(snap);
        assertEquals(0L, snap.ageMillis);
    }

    @Test
    public void positionPublishedOnRmcIsNotDelayed() {
        FakeClock clock = new FakeClock();
        NmeaParser clocked = new NmeaParser(clock);
        NmeaInput in = sample();

        clocked.accept(share(in, 1L, 300L, NmeaInput.Source.GPS));
        clocked.accept(generator.gga(in));
        clock.now = 1_005_000L;
        NmeaInput snap = clocked.accept(generator.rmc(in));

        assertNotNull(snap);
        assertEquals(300L, snap.ageMillis);
    }

    @Test
    public void positionIsPublishedOnlyOncePerCycle() {
        NmeaInput in = sample();
        Set<NmeaSentenceType> all = EnumSet.allOf(NmeaSentenceType.class);

        for (int cycle = 0; cycle < 2; cycle++) {
            String frame = generator.buildFrame(in, all, 100L);
            int positionPublishes = 0;
            for (String line : frame.split("\r\n")) {
                NmeaInput snap = parser.accept(line);
                if (snap != null && !snap.withSatellites) {
                    positionPublishes++;
                }
            }
            assertEquals("第 " + (cycle + 1) + " 帧的位置发布次数", 1, positionPublishes);
        }
    }
}
