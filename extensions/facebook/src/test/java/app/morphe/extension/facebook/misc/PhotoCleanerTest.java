/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * What {@link PhotoCleaner} keeps of a photo and what it leaves out, byte for byte, on photos put
 * together here piece by piece: the kinds cameras and phones write, and broken ones.
 */
public class PhotoCleanerTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** Text only the details hold, looked for in every clean copy. */
    static final String SECRET = "GPS 52.5200N 13.4050E";

    private static final byte[] START = {(byte) 0xFF, (byte) 0xD8};
    private static final byte[] END = {(byte) 0xFF, (byte) 0xD9};
    private static final byte[] JFIF = segment(0xE0, join(text("JFIF\0"), bytes(1, 1, 0, 0, 72, 0, 72, 0, 0)));
    private static final byte[] TABLES = segment(0xDB, bytes(0, 1, 2, 3));
    private static final byte[] FRAME = segment(0xC0, bytes(8, 0, 4, 0, 6, 1, 1, 0x11, 0));
    private static final byte[] PROGRESSIVE = segment(0xC2, bytes(8, 0, 4, 0, 6, 1, 1, 0x11, 0));
    private static final byte[] CODES = segment(0xC4, bytes(0, 9, 9));
    /** A scan with a stuffed 0xFF, a restart mark and bytes that look like nothing else. */
    private static final byte[] SCAN = join(segment(0xDA, bytes(1, 1, 0, 0, 63, 0)), bytes(1, 0xFF, 0, 7, 0xFF, 0xD0, 9, 0xFF, 0xD7, 4));

    static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) bytes[i] = (byte) values[i];
        return bytes;
    }

    static byte[] text(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] part : parts) all.write(part, 0, part.length);
        return all.toByteArray();
    }

    static byte[] segment(int marker, byte[] data) {
        return join(bytes(0xFF, marker, (data.length + 2) >> 8, data.length + 2), data);
    }

    /** EXIF data as a camera writes it: the rotation tag, then a text standing for the rest. */
    static byte[] tiff(boolean little, int turn) {
        byte[] head = little
                ? bytes('I', 'I', 42, 0, 8, 0, 0, 0, 2, 0,
                        0x0F, 0x01, 2, 0, 4, 0, 0, 0, 'A', 'c', 'm', 0,
                        0x12, 0x01, 3, 0, 1, 0, 0, 0, turn, 0, 0, 0, 0, 0, 0, 0)
                : bytes('M', 'M', 0, 42, 0, 0, 0, 8, 0, 2,
                        0x01, 0x0F, 0, 2, 0, 0, 0, 4, 'A', 'c', 'm', 0,
                        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, turn, 0, 0, 0, 0, 0, 0);
        return join(head, text(SECRET));
    }

    static byte[] exif(byte[] tiff) {
        return segment(0xE1, join(text("Exif\0\0"), tiff));
    }

    /** A whole photo from a phone held upright: rotation 6, EXIF, XMP and all. */
    static byte[] phonePhoto() {
        return join(START, exif(tiff(false, 6)), xmp(), TABLES, FRAME, CODES, SCAN, END);
    }

    static byte[] plainPhoto() {
        return join(START, JFIF, TABLES, FRAME, CODES, SCAN, END);
    }

    private static byte[] xmp() {
        return segment(0xE1, text("http://ns.adobe.com/xap/1.0/\0<x:xmpmeta>" + SECRET + "</x:xmpmeta>"));
    }

    private static byte[] turnSegment(int turn) {
        return segment(0xE1, join(text("Exif\0\0"), PhotoCleaner.turnOnly(turn)));
    }

    private File file(byte[] bytes) throws IOException {
        File file = folder.newFile();
        Files.write(file.toPath(), bytes);
        return file;
    }

    /** Cleans [photo], checks what the answer said about it, and gives the copy's bytes. */
    private byte[] clean(PhotoCleaner.Kind kind, byte[] photo, boolean removes) throws IOException {
        File from = file(photo);
        File to = new File(folder.getRoot(), "copy-" + System.nanoTime());
        assertEquals("the kind", kind, PhotoCleaner.kind(Arrays.copyOf(photo, PhotoCleaner.HEAD), Math.min(photo.length, PhotoCleaner.HEAD)));
        assertEquals("whether anything was left out", removes, PhotoCleaner.clean(kind, from, to));
        assertArrayEquals("the original was written to", photo, Files.readAllBytes(from.toPath()));
        byte[] copy = Files.readAllBytes(to.toPath());
        assertFalse("the copy still holds the details", new String(copy, StandardCharsets.ISO_8859_1).contains(SECRET));
        if (!removes) assertArrayEquals("nothing left out, so the same bytes", photo, copy);
        return copy;
    }

    private void refuses(PhotoCleaner.Kind kind, byte[] photo) throws IOException {
        File from = file(photo);
        File to = new File(folder.getRoot(), "refused-" + System.nanoTime());
        assertThrows(IOException.class, () -> PhotoCleaner.clean(kind, from, to));
    }

    // ---- JPEG -----------------------------------------------------------------------------------

    @Test
    public void aJpegWithoutDetailsComesOutTheSame() throws IOException {
        clean(PhotoCleaner.Kind.JPEG, plainPhoto(), false);
    }

    @Test
    public void everyBlockOfDetailsGoesAndThePictureStaysByteForByte() throws IOException {
        byte[] icc = segment(0xE2, join(text("ICC_PROFILE\0"), bytes(1, 1), text("profile")));
        byte[] adobe = segment(0xEE, join(text("Adobe"), bytes(0, 100, 0, 0, 0, 0, 1)));
        byte[] photo = join(START, JFIF, exif(tiff(true, 1)), xmp(), icc,
                segment(0xE2, text("MPF\0" + SECRET)), segment(0xE5, text(SECRET)),
                segment(0xED, text("Photoshop 3.0\0008BIM" + SECRET)), adobe, segment(0xFE, text(SECRET)),
                TABLES, FRAME, CODES, SCAN, END);
        assertArrayEquals(join(START, JFIF, icc, adobe, TABLES, FRAME, CODES, SCAN, END),
                clean(PhotoCleaner.Kind.JPEG, photo, true));
    }

    /** XMP too long for one block goes on in extended ones, under another name. */
    @Test
    public void extendedXmpAndASecondExifGoToo() throws IOException {
        byte[] extended = segment(0xE1, text("http://ns.adobe.com/xmp/extension/\0" + SECRET));
        byte[] photo = join(START, exif(tiff(true, 6)), xmp(), extended, extended, exif(tiff(true, 3)), TABLES, FRAME, CODES, SCAN, END);
        assertArrayEquals("the first block's rotation stands", join(START, turnSegment(6), TABLES, FRAME, CODES, SCAN, END),
                clean(PhotoCleaner.Kind.JPEG, photo, true));
    }

    @Test
    public void aTurnedPhotoKeepsItsRotationAndNothingElse() throws IOException {
        for (boolean little : new boolean[]{true, false}) {
            for (int turn = 2; turn <= 8; turn++) {
                byte[] photo = join(START, exif(tiff(little, turn)), TABLES, FRAME, CODES, SCAN, END);
                byte[] copy = clean(PhotoCleaner.Kind.JPEG, photo, true);
                assertArrayEquals("rotation " + turn, join(START, turnSegment(turn), TABLES, FRAME, CODES, SCAN, END), copy);
                clean(PhotoCleaner.Kind.JPEG, copy, false);
            }
        }
    }

    @Test
    public void anUprightPhotoOrAnUnreadableTagNeedsNone() throws IOException {
        byte[] stripped = join(START, TABLES, FRAME, CODES, SCAN, END);
        for (int turn : new int[]{0, 1, 9}) {
            assertArrayEquals("rotation " + turn, stripped, clean(PhotoCleaner.Kind.JPEG,
                    join(START, exif(tiff(false, turn)), TABLES, FRAME, CODES, SCAN, END), true));
        }
        // The directory's place points past the end.
        byte[] lost = tiff(true, 6);
        lost[4] = lost[5] = lost[6] = lost[7] = (byte) 0xFF;
        assertArrayEquals(stripped, clean(PhotoCleaner.Kind.JPEG, join(START, exif(lost), TABLES, FRAME, CODES, SCAN, END), true));
    }

    @Test
    public void aProgressivePhotoKeepsEveryScan() throws IOException {
        byte[] picture = join(TABLES, PROGRESSIVE, CODES, SCAN, CODES, SCAN, CODES, SCAN);
        assertArrayEquals(join(START, turnSegment(8), picture, END),
                clean(PhotoCleaner.Kind.JPEG, join(START, exif(tiff(true, 8)), xmp(), picture, END), true));
        assertArrayEquals("details between two scans", join(START, picture, END), clean(PhotoCleaner.Kind.JPEG,
                join(START, TABLES, PROGRESSIVE, CODES, SCAN, segment(0xFE, text(SECRET)), CODES, SCAN, CODES, SCAN, END), true));
    }

    /** A motion photo's video and a second picture come after the end, each with details of its own. */
    @Test
    public void whatFollowsTheEndGoes() throws IOException {
        assertArrayEquals(plainPhoto(), clean(PhotoCleaner.Kind.JPEG, join(plainPhoto(), text("ftypmp42" + SECRET)), true));
        assertArrayEquals(plainPhoto(), clean(PhotoCleaner.Kind.JPEG, join(plainPhoto(), phonePhoto()), true));
    }

    @Test
    public void theSmallCopyInsideJfifGoes() throws IOException {
        byte[] small = segment(0xE0, join(text("JFIF\0"), bytes(1, 1, 0, 0, 72, 0, 72, 1, 1, 9, 9, 9)));
        byte[] extra = segment(0xE0, join(text("JFXX\0"), bytes(0x10), text(SECRET)));
        assertArrayEquals(plainPhoto(), clean(PhotoCleaner.Kind.JPEG,
                join(START, small, extra, TABLES, FRAME, CODES, SCAN, END), true));
    }

    @Test
    public void fillAndStrayBytesBetweenBlocksAreRead() throws IOException {
        byte[] photo = join(START, JFIF, bytes(0xFF, 0xFF), TABLES, bytes(0, 0, 3), FRAME, CODES, SCAN, END);
        assertArrayEquals(plainPhoto(), clean(PhotoCleaner.Kind.JPEG, photo, true));
    }

    /** A photo cut short in its picture still shows most of it, here as in Facebook. */
    @Test
    public void aPhotoCutShortInItsPictureIsCleaned() throws IOException {
        byte[] whole = join(START, exif(tiff(true, 1)), TABLES, FRAME, CODES, SCAN);
        assertArrayEquals(join(START, TABLES, FRAME, CODES, SCAN), clean(PhotoCleaner.Kind.JPEG, whole, true));
        assertArrayEquals("cut in the block after a scan", join(START, TABLES, FRAME, CODES, SCAN),
                clean(PhotoCleaner.Kind.JPEG, join(START, TABLES, FRAME, CODES, SCAN, bytes(0xFF, 0xE1, 0x20, 0), text(SECRET)), true));
    }

    @Test
    public void aBrokenJpegIsRefused() throws IOException {
        refuses(PhotoCleaner.Kind.JPEG, START);
        refuses(PhotoCleaner.Kind.JPEG, join(START, exif(tiff(true, 6))));
        refuses(PhotoCleaner.Kind.JPEG, Arrays.copyOf(phonePhoto(), 30));
        refuses(PhotoCleaner.Kind.JPEG, join(START, TABLES, FRAME, END));
        refuses(PhotoCleaner.Kind.JPEG, join(START, bytes(0xFF, 0xE1, 0, 1), SCAN, END));
        refuses(PhotoCleaner.Kind.JPEG, join(START, bytes(0xFF, 0x02, 0, 4, 1, 1), FRAME, SCAN, END));
    }

    /** The data runs past the buffer the file is read through, with a mark right on its edge. */
    @Test
    public void aLargePhotoIsCopiedWhole() throws IOException {
        byte[] data = new byte[200_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31 % 251);
        for (int at : new int[]{65_000, 131_000, 196_000}) {
            for (int i = 0; i < 600; i += 2) {
                data[at + i] = (byte) 0xFF;
                data[at + i + 1] = 0;
            }
        }
        byte[] picture = join(TABLES, FRAME, CODES, segment(0xDA, bytes(1, 1, 0, 0, 63, 0)), data, END);
        assertArrayEquals(join(START, turnSegment(3), picture),
                clean(PhotoCleaner.Kind.JPEG, join(START, exif(tiff(true, 3)), picture), true));
    }

    // ---- PNG ------------------------------------------------------------------------------------

    private static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', 13, 10, 0x1A, 10);

    private static byte[] big(int value) {
        return bytes(value >> 24, value >> 16, value >> 8, value);
    }

    private static byte[] chunk(String type, byte[] data) {
        CRC32 sum = new CRC32();
        sum.update(text(type));
        sum.update(data);
        return join(big(data.length), text(type), data, big((int) sum.getValue()));
    }

    private static final byte[] HEADER = chunk("IHDR", bytes(0, 0, 0, 6, 0, 0, 0, 4, 8, 2, 0, 0, 0));
    private static final byte[] PIXELS = chunk("IDAT", bytes(0x78, 1, 2, 3, 4));
    private static final byte[] LAST = chunk("IEND", new byte[0]);

    @Test
    public void aPngKeepsItsPictureAndColorsAndLosesItsText() throws IOException {
        byte[] colors = chunk("iCCP", text("name\0\0profile"));
        byte[] photo = join(PNG, HEADER, colors, chunk("tEXt", text("Comment\0" + SECRET)),
                chunk("zTXt", text("Raw\0\0" + SECRET)), chunk("iTXt", text("XML:com.adobe.xmp\0\0\0\0\0" + SECRET)),
                chunk("tIME", bytes(7, 0xEA, 12, 31, 1, 2, 3)), chunk("caBX", text(SECRET)), PIXELS, PIXELS, LAST, text(SECRET));
        assertArrayEquals(join(PNG, HEADER, colors, PIXELS, PIXELS, LAST), clean(PhotoCleaner.Kind.PNG, photo, true));
        clean(PhotoCleaner.Kind.PNG, join(PNG, HEADER, colors, PIXELS, LAST), false);
    }

    @Test
    public void aTurnedPngKeepsItsRotationWithItsOwnChecksum() throws IOException {
        byte[] copy = clean(PhotoCleaner.Kind.PNG, join(PNG, HEADER, chunk("eXIf", tiff(false, 6)), PIXELS, LAST), true);
        assertArrayEquals(join(PNG, HEADER, chunk("eXIf", PhotoCleaner.turnOnly(6)), PIXELS, LAST), copy);
        clean(PhotoCleaner.Kind.PNG, copy, false);
        assertArrayEquals("upright", join(PNG, HEADER, PIXELS, LAST), clean(PhotoCleaner.Kind.PNG,
                join(PNG, HEADER, chunk("eXIf", tiff(false, 1)), PIXELS, LAST), true));
    }

    @Test
    public void aBrokenPngIsRefused() throws IOException {
        refuses(PhotoCleaner.Kind.PNG, join(PNG, HEADER, PIXELS));
        refuses(PhotoCleaner.Kind.PNG, Arrays.copyOf(join(PNG, HEADER, PIXELS, LAST), 60));
        refuses(PhotoCleaner.Kind.PNG, join(PNG, HEADER, chunk("NEWP", bytes(1)), PIXELS, LAST));
        refuses(PhotoCleaner.Kind.PNG, join(PNG, HEADER, bytes(0xFF, 0, 0, 0), text("IDAT")));
    }

    // ---- WebP -----------------------------------------------------------------------------------

    private static byte[] small(int value) {
        return bytes(value, value >> 8, value >> 16, value >> 24);
    }

    private static byte[] piece(String type, byte[] data) {
        return join(text(type), small(data.length), data, new byte[data.length & 1]);
    }

    private static byte[] webp(byte[]... pieces) {
        byte[] all = join(pieces);
        return join(text("RIFF"), small(all.length + 4), text("WEBP"), all);
    }

    /** The extended header, with its marks: 0x20 a color profile, 0x10 alpha, 8 EXIF, 4 XMP. */
    private static byte[] marks(int marks) {
        return piece("VP8X", bytes(marks, 0, 0, 0, 5, 0, 0, 3, 0, 0));
    }

    private static final byte[] WEBP_PIXELS = piece("VP8 ", bytes(1, 2, 3, 4, 5));

    @Test
    public void aWebpLosesItsDetailsTheirMarksAndItsOldSize() throws IOException {
        byte[] colors = piece("ICCP", text("profile"));
        byte[] photo = join(webp(marks(0x2C), colors, WEBP_PIXELS, piece("EXIF", tiff(true, 1)), piece("XMP ", text(SECRET)),
                piece("junk", text(SECRET))), text(SECRET));
        assertArrayEquals(webp(marks(0x20), colors, WEBP_PIXELS), clean(PhotoCleaner.Kind.WEBP, photo, true));
        clean(PhotoCleaner.Kind.WEBP, webp(marks(0x20), colors, WEBP_PIXELS), false);
        clean(PhotoCleaner.Kind.WEBP, webp(WEBP_PIXELS), false);
        clean(PhotoCleaner.Kind.WEBP, webp(piece("VP8L", bytes(0x2F, 1))), false);
    }

    @Test
    public void aTurnedWebpKeepsItsRotation() throws IOException {
        byte[] expected = webp(marks(8), WEBP_PIXELS, piece("EXIF", PhotoCleaner.turnOnly(5)));
        assertArrayEquals(expected, clean(PhotoCleaner.Kind.WEBP,
                webp(marks(0x0C), WEBP_PIXELS, piece("EXIF", tiff(true, 5)), piece("XMP ", text(SECRET))), true));
        assertArrayEquals("with JPEG's letters in front", expected, clean(PhotoCleaner.Kind.WEBP,
                webp(marks(8), WEBP_PIXELS, piece("EXIF", join(text("Exif\0\0"), tiff(false, 5)))), true));
        clean(PhotoCleaner.Kind.WEBP, expected, false);
    }

    @Test
    public void aBrokenWebpIsRefused() throws IOException {
        refuses(PhotoCleaner.Kind.WEBP, webp(marks(8), piece("EXIF", tiff(true, 1))));
        byte[] whole = webp(marks(0), WEBP_PIXELS);
        refuses(PhotoCleaner.Kind.WEBP, Arrays.copyOf(whole, whole.length - 4));
        byte[] tooLong = webp(WEBP_PIXELS);
        tooLong[16] = 100;
        refuses(PhotoCleaner.Kind.WEBP, tooLong);
    }

    // ---- Kinds ----------------------------------------------------------------------------------

    private static PhotoCleaner.Kind kind(byte[] head) {
        return PhotoCleaner.kind(Arrays.copyOf(head, PhotoCleaner.HEAD), Math.min(head.length, PhotoCleaner.HEAD));
    }

    @Test
    public void heicAvifAndTiffArePhotosThisCantCopy() throws IOException {
        for (String brand : new String[]{"heic", "mif1", "avif"}) {
            byte[] photo = join(bytes(0, 0, 0, 24), text("ftyp" + brand), new byte[20]);
            assertEquals(brand, PhotoCleaner.Kind.OTHER, kind(photo));
            refuses(PhotoCleaner.Kind.OTHER, photo);
        }
        assertEquals(PhotoCleaner.Kind.OTHER, kind(tiff(true, 1)));
        assertEquals(PhotoCleaner.Kind.OTHER, kind(tiff(false, 1)));
    }

    @Test
    public void videosAndEverythingElseArentPhotos() {
        for (String brand : new String[]{"isom", "mp42", "qt  ", "3gp4", "M4A "}) {
            assertNull(brand, kind(join(bytes(0, 0, 0, 24), text("ftyp" + brand), new byte[20])));
        }
        assertNull("WebM", kind(join(bytes(0x1A, 0x45, 0xDF, 0xA3), new byte[20])));
        assertNull("a GIF", kind(text("GIF89a          ")));
        assertNull("form data", kind(text("{\"name\":\"value\"}")));
        assertNull("a sound", kind(join(text("RIFF"), small(40), text("WAVE"))));
        assertNull("nothing", kind(new byte[0]));
        assertNull("two bytes", kind(START));
        assertTrue("three are enough for a JPEG", kind(bytes(0xFF, 0xD8, 0xFF)) == PhotoCleaner.Kind.JPEG);
    }
}
