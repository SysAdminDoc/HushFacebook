/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A video MediaMuxer joined has its index after its samples, which an app reading only the start of
 * the file calls corrupted (#611). It goes into the gallery with the index first and every sample
 * where the index says, read back by {@link PlainMp4ForTests}, which is written apart from it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class IndexFirstTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static final byte[][] PICTURE = samples(12, 700, 11);
    private static final byte[][] SOUND = samples(20, 90, 53);

    @Test
    public void aVideoMediaMuxerJoinedGoesInWithItsIndexFirst() throws IOException {
        byte[] joined = movie(false, false);
        assertEquals("the stand-in isn't shaped like MediaMuxer's", Arrays.asList("ftyp", "mdat", "moov"),
                PlainMp4ForTests.read(joined).topLevel);

        byte[] saved = publish(joined);

        PlainMp4ForTests.Movie movie = PlainMp4ForTests.read(saved);
        assertEquals(Arrays.asList("ftyp", "moov", "mdat"), movie.topLevel);
        assertEquals(joined.length, saved.length);
        assertSamples(movie);
    }

    @Test
    public void wideChunkOffsetsMoveToo() throws IOException {
        byte[] saved = publish(movie(true, false));

        PlainMp4ForTests.Movie movie = PlainMp4ForTests.read(saved);
        assertEquals(Arrays.asList("ftyp", "moov", "mdat"), movie.topLevel);
        assertSamples(movie);
    }

    @Test
    public void aVideoWithItsIndexFirstAlreadyGoesInByteForByte() throws IOException {
        byte[] first = movie(false, true);
        assertEquals(Arrays.asList("ftyp", "moov", "mdat"), PlainMp4ForTests.read(first).topLevel);

        assertArrayEquals(first, publish(first));
    }

    @Test
    public void aFileItCantFollowGoesInAsItIs() throws IOException {
        byte[] cut = Arrays.copyOf(movie(false, false), movie(false, false).length - 3);
        assertArrayEquals("a cut-off index was moved", cut, publish(cut));

        byte[] intoTheHeader = movie(false, false);
        ByteBuffer bytes = ByteBuffer.wrap(intoTheHeader);
        int moov = bytes.getInt(0) + bytes.getInt(bytes.getInt(0));
        int table = find(intoTheHeader, moov, "stco");
        // The picture's first chunk offset, after the box header, version, flags and count, pointed into the ftyp.
        bytes.putInt(table + 16, 4);
        assertArrayEquals("an index pointing outside the samples was moved", intoTheHeader, publish(intoTheHeader));

        byte[] photo = movie(false, false);
        File file = temp.newFile();
        Files.write(file.toPath(), photo);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Downloader.Result result = Downloader.publish(file, "image/jpeg", new Sink(out), Downloader.SILENT);
        assertTrue(result.toString(), result.ok());
        assertArrayEquals("a file saved as something else was moved", photo, out.toByteArray());
    }

    // ------------------------------------------------------------------ fixtures

    private byte[] publish(byte[] body) throws IOException {
        File file = temp.newFile();
        Files.write(file.toPath(), body);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Downloader.Result result = Downloader.publish(file, "video/mp4", new Sink(out), Downloader.SILENT);
        assertTrue(result.toString(), result.ok());
        return out.toByteArray();
    }

    /** Each track's samples, read through the saved index, are the ones the movie was built from. */
    private static void assertSamples(PlainMp4ForTests.Movie movie) {
        assertEquals(2, movie.tracks.size());
        byte[][][] expected = {PICTURE, SOUND};
        for (int t = 0; t < 2; t++) {
            PlainMp4ForTests.Track track = movie.tracks.get(t);
            assertEquals(expected[t].length, track.count());
            for (int i = 0; i < track.count(); i++) {
                byte[] read = Arrays.copyOfRange(movie.file, (int) track.offsets[i], (int) track.offsets[i] + track.sizes[i]);
                assertArrayEquals(track.handler + " sample " + i, expected[t][i], read);
            }
        }
    }

    private static byte[][] samples(int count, int size, int seed) {
        byte[][] samples = new byte[count][];
        for (int i = 0; i < count; i++) {
            samples[i] = new byte[size + i * 7];
            for (int j = 0; j < samples[i].length; j++) samples[i][j] = (byte) (seed * (i + 1) + j * 31);
        }
        return samples;
    }

    /**
     * A two-track video with each sample its own chunk: ftyp, mdat, moov as MediaMuxer lays it out,
     * or ftyp, moov, mdat with [indexFirst]. With [wide], the chunk offsets are 64-bit.
     */
    private static byte[] movie(boolean wide, boolean indexFirst) {
        byte[] ftyp = box("ftyp", concat(ascii("mp42"), u32(0), ascii("isom"), ascii("mp42")));
        int moovSize = moov(wide, new long[PICTURE.length], new long[SOUND.length]).length;
        long data = ftyp.length + (indexFirst ? moovSize : 0) + 8;
        long[] pictureAt = new long[PICTURE.length];
        long[] soundAt = new long[SOUND.length];
        ByteArrayOutputStream mdat = new ByteArrayOutputStream();
        for (int i = 0; i < PICTURE.length; i++) {
            pictureAt[i] = data + mdat.size();
            mdat.write(PICTURE[i], 0, PICTURE[i].length);
        }
        for (int i = 0; i < SOUND.length; i++) {
            soundAt[i] = data + mdat.size();
            mdat.write(SOUND[i], 0, SOUND[i].length);
        }
        byte[] samples = box("mdat", mdat.toByteArray());
        byte[] moov = moov(wide, pictureAt, soundAt);
        return indexFirst ? concat(ftyp, moov, samples) : concat(ftyp, samples, moov);
    }

    private static byte[] moov(boolean wide, long[] pictureAt, long[] soundAt) {
        byte[] mvhd = box("mvhd", concat(u32(0), u32(0), u32(0), u32(1000), u32(1200), u32(0x00010000),
                new byte[2 + 10 + 36 + 24], u32(3)));
        return box("moov", concat(mvhd, trak(1, "vide", "avc1", 30, 3, PICTURE, pictureAt, wide),
                trak(2, "soun", "mp4a", 1000, 50, SOUND, soundAt, wide)));
    }

    private static byte[] trak(int id, String handler, String entry, int timescale, int delta, byte[][] samples,
            long[] at, boolean wide) {
        int count = samples.length;
        byte[] tkhd = box("tkhd", concat(u32(7), u32(0), u32(0), u32(id), u32(0), u32(1200), new byte[8],
                new byte[2 + 2], new byte[2 + 2], new byte[36], u32(id == 1 ? 64 << 16 : 0), u32(id == 1 ? 48 << 16 : 0)));
        byte[] mdhd = box("mdhd", concat(u32(0), u32(0), u32(0), u32(timescale), u32((long) count * delta), new byte[4]));
        byte[] hdlr = box("hdlr", concat(u32(0), u32(0), ascii(handler), new byte[12], "Handle\0".getBytes(StandardCharsets.US_ASCII)));
        byte[] dinf = box("dinf", box("dref", concat(u32(0), u32(1), box("url ", u32(1)))));
        byte[] stsd = box("stsd", concat(u32(0), u32(1), box(entry, new byte[8])));
        byte[] stts = box("stts", concat(u32(0), u32(1), u32(count), u32(delta)));
        byte[] stsc = box("stsc", concat(u32(0), u32(1), u32(1), u32(1), u32(1)));
        List<byte[]> sizes = new ArrayList<>();
        sizes.add(u32(0));
        sizes.add(u32(0));
        sizes.add(u32(count));
        for (byte[] sample : samples) sizes.add(u32(sample.length));
        byte[] stsz = box("stsz", concat(sizes.toArray(new byte[0][])));
        List<byte[]> offsets = new ArrayList<>();
        offsets.add(u32(0));
        offsets.add(u32(count));
        for (long offset : at) offsets.add(wide ? u64(offset) : u32(offset));
        byte[] chunks = box(wide ? "co64" : "stco", concat(offsets.toArray(new byte[0][])));
        byte[] stbl = box("stbl", concat(stsd, stts, stsc, stsz, chunks));
        byte[] minf = box("minf", concat(dinf, stbl));
        return box("trak", concat(tkhd, box("mdia", concat(mdhd, hdlr, minf))));
    }

    /** Where the first [type] box from [from] on starts. */
    private static int find(byte[] file, int from, String type) {
        byte[] name = ascii(type);
        outer:
        for (int i = from + 4; i + 4 <= file.length; i++) {
            for (int j = 0; j < 4; j++) {
                if (file[i + j] != name[j]) continue outer;
            }
            return i - 4;
        }
        throw new AssertionError("no " + type);
    }

    private static byte[] box(String type, byte[] payload) {
        return concat(u32(8 + payload.length), ascii(type), payload);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] u32(long value) {
        return ByteBuffer.allocate(4).putInt((int) value).array();
    }

    private static byte[] u64(long value) {
        return ByteBuffer.allocate(8).putLong(value).array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    private static final class Sink implements Downloader.Sink {
        private final ByteArrayOutputStream out;

        Sink(ByteArrayOutputStream out) {
            this.out = out;
        }

        @Override
        public OutputStream open(String mime) {
            return out;
        }

        @Override
        public void commit() {
        }

        @Override
        public void abandon() {
        }
    }
}
