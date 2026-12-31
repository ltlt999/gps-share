package com.gpsbt.transfer.rx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class NmeaLineReaderTest {

    private static final String KEEPALIVE =
            "$GPSSHARE,1,SEQ=7,AGE=1200,SRC=GPS*4E\r\n"
                    + "$GPZDA,123456.00,23,09,26,00,00*5B\r\n";

    @Test
    public void countsLinesAndBytes() throws IOException {
        byte[] raw = KEEPALIVE.getBytes(StandardCharsets.US_ASCII);
        NmeaLineReader reader = new NmeaLineReader(new ByteArrayInputStream(raw));

        assertEquals("$GPSSHARE,1,SEQ=7,AGE=1200,SRC=GPS*4E", reader.readLine());
        assertEquals("$GPZDA,123456.00,23,09,26,00,00*5B", reader.readLine());
        assertNull(reader.readLine());

        assertEquals(2L, reader.lineCount());
        assertEquals(raw.length, reader.bytesRead());
    }

    @Test
    public void countsKeepaliveOnlyTraffic() throws IOException {
        byte[] raw = KEEPALIVE.getBytes(StandardCharsets.US_ASCII);
        NmeaLineReader reader = new NmeaLineReader(new ByteArrayInputStream(raw));

        String line = reader.readLine();
        assertEquals("$GPSSHARE,1,SEQ=7,AGE=1200,SRC=GPS*4E", line);
        assertEquals(1L, reader.lineCount());
        assertTrue(reader.bytesRead() > 0L);
    }

    @Test
    public void countsEveryLineEvenOnesTheParserIgnores() throws IOException {
        String raw = "$GPVTG,87.0,T,,10.0,N,18.5,K,A*05\r\n"
                + "$GPGGA,123456.00,3113.8250,N,12128.4220,E,1,07,1.0,10.0,M,,M,,*00\r\n";
        NmeaLineReader reader = new NmeaLineReader(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));

        assertEquals("$GPVTG,87.0,T,,10.0,N,18.5,K,A*05", reader.readLine());
        assertEquals("$GPGGA,123456.00,3113.8250,N,12128.4220,E,1,07,1.0,10.0,M,,M,,*00",
                reader.readLine());
        assertNull(reader.readLine());
        assertEquals(2L, reader.lineCount());
    }

    @Test
    public void keepsTrailingPartialLine() throws IOException {
        String raw = "$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E\r\n$GPZDA,1234";
        NmeaLineReader reader = new NmeaLineReader(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));

        assertEquals("$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E", reader.readLine());
        assertEquals("$GPZDA,1234", reader.readLine());
        assertNull(reader.readLine());
        assertEquals(2L, reader.lineCount());
    }

    @Test
    public void handlesLinesWithoutCarriageReturn() throws IOException {
        String raw = "$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E\n";
        NmeaLineReader reader = new NmeaLineReader(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));

        assertEquals("$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E", reader.readLine());
        assertNull(reader.readLine());
        assertEquals(1L, reader.lineCount());
        assertEquals(raw.getBytes(StandardCharsets.US_ASCII).length, reader.bytesRead());
    }

    @Test
    public void reassemblesLinesSplitAcrossReads() throws IOException {
        String raw = "$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E\r\n";
        NmeaLineReader reader = new NmeaLineReader(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)) {
                    @Override
                    public int read(byte[] b, int off, int len) {
                        return super.read(b, off, Math.min(len, 7));
                    }
                });

        assertEquals("$GPSSHARE,1,SEQ=7,AGE=0,SRC=GPS*4E", reader.readLine());
        assertNull(reader.readLine());
        assertEquals(1L, reader.lineCount());
        assertEquals(raw.getBytes(StandardCharsets.US_ASCII).length, reader.bytesRead());
    }

    @Test
    public void emptyStreamYieldsNothing() throws IOException {
        NmeaLineReader reader = new NmeaLineReader(new ByteArrayInputStream(new byte[0]));
        assertNull(reader.readLine());
        assertEquals(0L, reader.lineCount());
        assertEquals(0L, reader.bytesRead());
    }
}
