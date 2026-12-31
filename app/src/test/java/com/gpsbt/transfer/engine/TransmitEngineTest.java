package com.gpsbt.transfer.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.gpsbt.transfer.nmea.NmeaGenerator;
import com.gpsbt.transfer.nmea.NmeaInput;
import com.gpsbt.transfer.nmea.NmeaSentenceType;

import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class TransmitEngineTest {

    private final List<byte[]> written = new ArrayList<>();
    private TransmitEngine engine;

    private TransmitEngine.Sink sink = new TransmitEngine.Sink() {
        @Override
        public void write(byte[] data, int length) {
            byte[] copy = new byte[length];
            System.arraycopy(data, 0, copy, 0, length);
            written.add(copy);
        }
    };

    private final NmeaGenerator generator = new NmeaGenerator(1.0f);

    @Before
    public void setUp() throws IOException {
        written.clear();
        engine = new TransmitEngine(sink, generator, NmeaSentenceType.all(), 5000L);
    }

    private NmeaInput sample(long utcMillis) {
        NmeaInput in = new NmeaInput();
        in.valid = true;
        in.utcMillis = utcMillis;
        in.latitude = 31.230416;
        in.longitude = 121.473701;
        in.altitudeM = 12.5;
        in.speedMps = 5.14444;
        in.bearingDeg = 87.0;
        in.accuracyM = 5.0f;
        in.satellitesUsed = 1;
        in.addSat(new NmeaInput.Sat(3, 45, 120, 42, true));
        return in;
    }

    private String frameText(int index) {
        return new String(written.get(index), StandardCharsets.US_ASCII);
    }

    @Test
    public void tickWithoutInputWritesNothing() throws IOException {
        assertTrue(engine.tick(1000L, 0L).isEmpty());
        assertTrue(written.isEmpty());
        assertFalse(engine.hasPending());
    }

    @Test
    public void tickWritesFrameOnce() throws IOException {
        engine.publish(sample(1000L));
        List<String> sentences = engine.tick(2000L, 0L);
        assertEquals(6, sentences.size());
        assertEquals(1, written.size());
        assertEquals(6, engine.sentences());
        assertEquals(1, engine.frames());
        assertTrue(engine.bytes() > 0);
        assertFalse(engine.hasPending());
    }

    @Test
    public void frameCarriesFixTimeNotSendTime() throws IOException {
        engine.publish(sample(1000L));
        List<String> sentences = engine.tick(2000L, 0L);

        assertTrue(sentences.get(1).startsWith("$GPGGA,000001.00,"));
        assertFalse(sentences.get(1).startsWith("$GPGGA,000002.00,"));
    }

    @Test
    public void frameTimeFollowsTheFixNotTheClock() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        written.clear();

        engine.publish(sample(3000L));
        engine.tick(4000L, 0L);

        assertTrue(frameText(0).contains("$GPGGA,000003.00,"));
    }

    @Test
    public void frameCarriesRealAge() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);

        String frame = frameText(0);
        assertTrue(frame.contains(",AGE=1000"));
    }

    @Test
    public void agePrefersElapsedRealtime() throws IOException {
        NmeaInput in = sample(1000L);
        in.fixElapsedRealtimeNanos = 5_000_000_000L;
        engine.publish(in);
        engine.tick(999_999_999L, 5_842_000_000L);

        assertTrue(frameText(0).contains(",AGE=842"));
    }

    @Test
    public void repeatedTicksDoNotResendSameFix() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        engine.tick(3000L, 0L);
        engine.tick(4000L, 0L);
        assertEquals(1, written.size());
        assertEquals(6, engine.sentences());
    }

    @Test
    public void queueKeepsEveryFix() throws IOException {
        engine.publish(sample(1000L));
        engine.publish(sample(2000L));
        engine.publish(sample(3000L));

        engine.tick(4000L, 0L);
        engine.tick(4000L, 0L);
        engine.tick(4000L, 0L);

        assertEquals(3, written.size());
        assertEquals(18, engine.sentences());
        assertFalse(engine.hasPending());
    }

    @Test
    public void staleInputSuppressesOutput() throws IOException {
        engine.publish(sample(1000L));
        assertTrue(engine.tick(7000L, 0L).isEmpty());
        assertTrue(written.isEmpty());
        assertEquals(0, engine.sentences());
        assertFalse(engine.hasPending());
    }

    @Test
    public void onlyGgaWhenSentenceDisabled() throws IOException {
        engine = new TransmitEngine(sink, generator, Collections.singleton(NmeaSentenceType.GGA), 5000L);
        engine.publish(sample(1000L));
        assertEquals(2, engine.tick(2000L, 0L).size());
        assertEquals(2, engine.sentences());
    }

    @Test
    public void countersResetAndRateComputed() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        assertEquals(0.1, engine.rateHz(12000L), 0.01);
        engine.resetCounters();
        assertEquals(0, engine.sentences());
        assertEquals(0, engine.frames());
        assertEquals(0, engine.bytes());
        assertEquals(0.0, engine.rateHz(12000L), 0.01);
    }

    @Test
    public void sinkReceivesAsciiBytesEndingWithCrLf() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        String text = frameText(0);
        assertTrue(text.endsWith("\r\n"));
        assertTrue(text.contains("$GPGGA,"));
    }


    @Test
    public void keepaliveCarriesLastFixMetadata() throws IOException {
        NmeaInput in = sample(1000L);
        in.seq = 9L;
        in.source = NmeaInput.Source.GPS;
        engine.publish(in);
        engine.tick(2000L, 0L);
        written.clear();

        engine.tickKeepalive(5000L, 0L);

        String keepalive = frameText(0);
        assertTrue(keepalive.startsWith("$GPSSHARE,"));
        assertTrue(keepalive.contains("SEQ=9"));
        assertTrue(keepalive.contains("SRC=GPS"));
        assertTrue(keepalive.contains(",AGE=4000"));
        assertTrue(keepalive.contains("$GPZDA"));
    }

    @Test
    public void keepaliveAgeGrowsWithTime() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        written.clear();

        engine.tickKeepalive(3000L, 0L);
        engine.tickKeepalive(6000L, 0L);

        assertTrue(frameText(0).contains(",AGE=2000"));
        assertTrue(frameText(1).contains(",AGE=5000"));
    }

    @Test
    public void keepaliveWithoutAnyFixSendsOnlyZda() throws IOException {
        engine.tickKeepalive(2000L, 0L);

        String keepalive = frameText(0);
        assertFalse(keepalive.contains("$GPSSHARE"));
        assertTrue(keepalive.startsWith("$GPZDA,"));
    }

    @Test
    public void keepaliveDoesNotCountAsPositionFrame() throws IOException {
        engine.publish(sample(1000L));
        engine.tick(2000L, 0L);
        long framesAfterTick = engine.frames();

        engine.tickKeepalive(3000L, 0L);

        assertEquals(framesAfterTick, engine.frames());
    }
}
