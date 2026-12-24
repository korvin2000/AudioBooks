package com.fanok.audiobooks.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.net.FakeUri;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException;
import androidx.media3.datasource.TransferListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class FullBodyDataSourceTest {

    /** Announces {@code length} on every open and then delivers {@code delivered} bytes, one per read. */
    private static final class Body implements DataSource {
        private final long length;
        private final int delivered;
        private int left;

        Body(long length, int delivered) {
            this.length = length;
            this.delivered = delivered;
        }

        @Override
        public long open(DataSpec dataSpec) {
            left = delivered;
            return length;
        }

        @Override
        public int read(byte[] buffer, int offset, int readLength) {
            if (left == 0) {
                return C.RESULT_END_OF_INPUT;
            }
            left--;
            return 1;
        }

        @Override
        public void addTransferListener(TransferListener transferListener) {
        }

        @Override
        public Uri getUri() {
            return null;
        }

        @Override
        public void close() {
        }
    }

    /**
     * Media3's OkHttpDataSource on the server of slushat-knigi's audio: a range gets at most {@link #PART} bytes of
     * the {@link #FILE}, a request from byte 0 without a length gets it whole, one from its end is never answered.
     */
    private static final class PartServer implements DataSource {
        static final int PART = 10;
        static final byte[] FILE = new byte[34];

        static {
            for (int i = 0; i < FILE.length; i++) {
                FILE[i] = (byte) i;
            }
        }

        final List<Long> asked = new ArrayList<>();
        /** The requested position whose body is cut after a byte, -1 for none. */
        long cutAt = -1;
        private String range;
        private int at;
        private int end;

        @Override
        public long open(DataSpec spec) {
            asked.add(spec.position);
            assertTrue("asked past the end", spec.position < FILE.length);
            at = (int) spec.position;
            boolean whole = at == 0 && spec.length == C.LENGTH_UNSET;
            end = whole ? FILE.length : Math.min(FILE.length, at + PART);
            if (spec.length != C.LENGTH_UNSET) {
                end = (int) Math.min(end, at + spec.length);
            }
            range = whole ? null : "bytes " + at + "-" + (end - 1) + "/" + FILE.length;
            long length = spec.length != C.LENGTH_UNSET ? spec.length : end - at;
            if (spec.position == cutAt) {
                end = at + 1;
            }
            return length;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            int read = Math.min(length, end - at);
            if (read == 0) {
                return C.RESULT_END_OF_INPUT;
            }
            System.arraycopy(FILE, at, buffer, offset, read);
            at += read;
            return read;
        }

        @Override
        public Map<String, List<String>> getResponseHeaders() {
            return range == null ? Collections.<String, List<String>>emptyMap()
                    : Collections.singletonMap("Content-Range", Collections.singletonList(range));
        }

        @Override
        public void addTransferListener(TransferListener transferListener) {
        }

        @Override
        public Uri getUri() {
            return null;
        }

        @Override
        public void close() {
        }
    }

    private static DataSpec spec(long position, long length) {
        return new DataSpec(FakeUri.create(), position, length);
    }

    private static byte[] body(DataSource source) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[7];
        int read;
        while ((read = source.read(buffer, 0, buffer.length)) != C.RESULT_END_OF_INPUT) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static byte[] file(int from, int to) {
        return Arrays.copyOfRange(PartServer.FILE, from, to);
    }

    @Test
    public void aRangeAnsweredInPartsReadsToTheEndOfTheResource() throws IOException {
        PartServer server = new PartServer();
        FullBodyDataSource source = new FullBodyDataSource(server);
        assertEquals(31, source.open(spec(3, C.LENGTH_UNSET)));
        assertArrayEquals(file(3, 34), body(source));
        assertEquals(Arrays.asList(3L, 13L, 23L, 33L), server.asked);
        assertEquals(C.RESULT_END_OF_INPUT, source.read(new byte[1], 0, 1));
    }

    @Test
    public void partsThatEndExactlyAtTheEndAskNothingPastIt() throws IOException {
        PartServer server = new PartServer();
        FullBodyDataSource source = new FullBodyDataSource(server);
        assertEquals(20, source.open(spec(14, C.LENGTH_UNSET)));
        assertArrayEquals(file(14, 34), body(source));
        assertEquals(Arrays.asList(14L, 24L), server.asked);
    }

    @Test
    public void aRangeWithALengthAnsweredInPartsReadsToItsOwnEnd() throws IOException {
        PartServer server = new PartServer();
        FullBodyDataSource source = new FullBodyDataSource(server);
        assertEquals(15, source.open(spec(5, 15)));
        assertArrayEquals(file(5, 20), body(source));
        assertEquals(Arrays.asList(5L, 15L), server.asked);
    }

    @Test
    public void aWholeAnswerIsOneRequest() throws IOException {
        PartServer server = new PartServer();
        FullBodyDataSource source = new FullBodyDataSource(server);
        assertEquals(34, source.open(spec(0, C.LENGTH_UNSET)));
        assertArrayEquals(PartServer.FILE, body(source));
        assertEquals(Collections.singletonList(0L), server.asked);
    }

    @Test
    public void aPartCutShortIsANetworkErrorAndTheNextRequestGoesOn() throws IOException {
        PartServer server = new PartServer();
        server.cutAt = 13;
        FullBodyDataSource source = new FullBodyDataSource(server);
        source.open(spec(3, C.LENGTH_UNSET));
        assertThrows(HttpDataSourceException.class, () -> body(source));
        //Media3 asks again from where its extractor stopped
        assertEquals(20, source.open(spec(14, C.LENGTH_UNSET)));
        assertArrayEquals(file(14, 34), body(source));
    }

    /**
     * Opens the source and reads {@code count} bytes, short of its end; the address and the position of a cut are given
     * to {@link FullBodyDataSource#isCutAgain}.
     */
    private static FullBodyDataSource read(FullBodyDataSource source, int count) throws IOException {
        source.open(null);
        byte[] buffer = new byte[1];
        for (int i = 0; i < count; i++) {
            assertEquals(1, source.read(buffer, 0, 1));
        }
        return source;
    }

    private static int readToEnd(FullBodyDataSource source) throws IOException {
        source.open(null);
        byte[] buffer = new byte[8];
        int total = 0;
        int read;
        while ((read = source.read(buffer, 0, buffer.length)) != C.RESULT_END_OF_INPUT) {
            total += read;
        }
        return total;
    }

    @Test
    public void aBodyOfItsAnnouncedLengthOrWithoutOneEnds() throws IOException {
        assertEquals(10, readToEnd(new FullBodyDataSource(new Body(10, 10))));
        assertEquals(4, readToEnd(new FullBodyDataSource(new Body(C.LENGTH_UNSET, 4))));
        assertEquals(0, readToEnd(new FullBodyDataSource(new Body(C.LENGTH_UNSET, 0))));
    }

    @Test
    public void theSameCutTwiceIsTheEndOfTheResource() throws IOException {
        FullBodyDataSource source = new FullBodyDataSource(new Body(10, 4));
        //cut at byte 4: a network error, asked again
        assertFalse(read(source, 4).isCutAgain("a", 0));
        //Media3 asks again from where its extractor stopped, byte 2 here: the body ends at byte 4 again
        assertTrue(read(source, 2).isCutAgain("a", 2));
    }

    @Test
    public void cutsAtDifferentBytesAreAskedAgain() throws IOException {
        FullBodyDataSource source = new FullBodyDataSource(new Body(10, 4));
        assertFalse(read(source, 4).isCutAgain("a", 0));
        assertFalse(read(source, 4).isCutAgain("a", 3));
        assertFalse(read(source, 4).isCutAgain("a", 6));
    }

    @Test
    public void anEmptyBodyWithAnAnnouncedLengthIsACut() throws IOException {
        FullBodyDataSource source = new FullBodyDataSource(new Body(10, 0));
        assertFalse(read(source, 0).isCutAgain("a", 5));
        //still nothing at byte 5: the resource ends there
        assertTrue(read(source, 0).isCutAgain("a", 5));
    }

    @Test
    public void cutsOfOtherAddressesAtTheSameByteAreAskedAgain() throws IOException {
        //HLS reads all the segments of a track through one source
        FullBodyDataSource source = new FullBodyDataSource(new Body(10, 4));
        assertFalse(read(source, 4).isCutAgain("segment1", 0));
        assertFalse(read(source, 4).isCutAgain("segment2", 0));
    }
}
