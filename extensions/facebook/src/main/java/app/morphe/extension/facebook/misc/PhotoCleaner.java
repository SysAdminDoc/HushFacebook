/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;

import androidx.annotation.Nullable;

/**
 * Copies a photo without the details stored beside its picture: EXIF (place, time, camera, maker
 * note, thumbnail), XMP, IPTC, comments, text and anything after the end of the picture. The
 * picture's own data is copied byte for byte, so nothing is encoded again.
 *
 * <p>Two things that change how the picture looks stay: its color profile, and the rotation tag
 * when the photo is stored turned. The tag goes into a new EXIF block that holds nothing else.
 *
 * <p>JPEG, PNG and WebP are read piece by piece and only pieces known to be part of the picture are
 * copied, so a kind of block nobody has heard of is left out too. A HEIC or AVIF photo keeps its
 * details at places its own index points to, so it's told apart here ({@link Kind#OTHER}) and left to
 * the caller. Plain Java, no Android class.
 */
final class PhotoCleaner {
    /** The kinds of photo told apart by their first bytes. */
    enum Kind {
        JPEG(".jpg"), PNG(".png"), WEBP(".webp"),
        /** HEIC, AVIF, TIFF and raw photos: a photo, but not one this class can copy. */
        OTHER(".jpg");

        /** The ending a copy's name gets. A photo of another kind becomes a JPEG. */
        final String ending;

        Kind(String ending) {
            this.ending = ending;
        }
    }

    /** How many first bytes {@link #kind} needs. */
    static final int HEAD = 12;

    /** The rotation tags that turn or mirror a picture. 1 is upright, which needs no tag. */
    private static final int FIRST_TURN = 2, LAST_TURN = 8;

    private static final int BUFFER = 65536;

    /** An EXIF block larger than this isn't read for its rotation tag. A JPEG can't hold one. */
    private static final int MOST_EXIF = 4 << 20;

    private static final byte[] PNG_START = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** The PNG chunks that make up the picture, its colors or its animation. */
    private static final Set<String> PNG_PICTURE = new HashSet<>(Arrays.asList(
            "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT", "bKGD", "pHYs", "hIST",
            "sPLT", "acTL", "fcTL", "fdAT", "cICP", "mDCV", "mDCv", "cLLI", "cLLi"));

    /** The WebP chunks that make up the picture, its colors or its animation. */
    private static final Set<String> WEBP_PICTURE = new HashSet<>(Arrays.asList(
            "VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP"));

    /** The marks of a HEIC or AVIF photo, as the file names its own kind. */
    private static final Set<String> HEIF_BRANDS = new HashSet<>(Arrays.asList(
            "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs", "mif1", "mif2", "mif3", "msf1", "miaf",
            "avif", "avis", "avci", "avcs", "crx "));

    private PhotoCleaner() {
    }

    /** The kind of photo whose first [length] bytes [head] holds, or null when it isn't a photo. */
    @Nullable
    static Kind kind(byte[] head, int length) {
        if (length >= 3 && head[0] == (byte) 0xFF && head[1] == (byte) 0xD8 && head[2] == (byte) 0xFF) return Kind.JPEG;
        if (length >= 8 && startsWith(head, PNG_START)) return Kind.PNG;
        if (length < HEAD) return null;
        if (text(head, 0).equals("RIFF") && text(head, 8).equals("WEBP")) return Kind.WEBP;
        // An MP4 starts the same way and names another brand, so videos aren't photos here.
        if (text(head, 4).equals("ftyp") && HEIF_BRANDS.contains(text(head, 8))) return Kind.OTHER;
        boolean tiff = head[0] == 'I' && head[1] == 'I' && head[2] == 42 && head[3] == 0
                || head[0] == 'M' && head[1] == 'M' && head[2] == 0 && head[3] == 42;
        return tiff ? Kind.OTHER : null;
    }

    /**
     * Writes [from] to [to] without its details. Answers whether anything was left out, so a photo
     * that had nothing to take can go on as it is.
     *
     * @throws IOException for a photo that breaks its format's rules, or a kind this can't copy. What
     *                     [to] holds then isn't a photo to use.
     */
    static boolean clean(Kind kind, File from, File to) throws IOException {
        if (kind == Kind.WEBP) return webp(from, to);
        if (kind == Kind.OTHER) throw new IOException("not a kind this can copy");
        try (Reader in = new Reader(from);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(to), BUFFER)) {
            return kind == Kind.PNG ? png(new DataInputStream(in), out) : jpeg(in, out);
        }
    }

    // ---- JPEG -----------------------------------------------------------------------------------

    private static boolean jpeg(Reader in, OutputStream out) throws IOException {
        if (in.read() != 0xFF || in.read() != 0xD8) throw new IOException("not a JPEG");
        DataInputStream data = new DataInputStream(in);
        out.write(0xFF);
        out.write(0xD8);
        boolean removed = false;
        boolean turned = false;
        boolean scanned = false;
        int marker = 0;
        while (true) {
            if (marker == 0) {
                // Stray bytes before a marker are skipped, as JPEG readers do, and not copied.
                int skipped = 0;
                int value = in.read();
                while (value != 0xFF) {
                    if (value < 0) {
                        if (!scanned) throw new EOFException("the photo ends before its picture");
                        // Cut off between two pieces: what's there is the whole picture there is.
                        return removed || skipped > 0;
                    }
                    skipped++;
                    value = in.read();
                }
                if (skipped > 0) removed = true;
                do marker = in.read(); while (marker == 0xFF);
                if (marker < 0) {
                    if (!scanned) throw new EOFException("the photo ends before its picture");
                    return removed;
                }
                if (marker == 0) {
                    removed = true;
                    continue;
                }
            }
            if (marker == 0xD9) {
                if (!scanned) throw new IOException("the photo has no picture");
                out.write(0xFF);
                out.write(0xD9);
                // A motion photo's video, a gain map and a second picture follow the end, each with details of its own.
                return in.read() >= 0 || removed;
            }
            if (!known(marker)) throw new IOException("marker " + Integer.toHexString(marker));
            byte[] segment;
            try {
                int length = data.readUnsignedShort();
                if (length < 2) throw new IOException("bad segment length");
                segment = new byte[length - 2];
                data.readFully(segment);
            } catch (EOFException cut) {
                // A progressive photo cut short between two scans still shows the ones before.
                if (scanned) return true;
                throw cut;
            }
            byte[] kept = keptSegment(marker, segment, turned);
            if (kept != segment) removed = true;
            if (kept != null) {
                if (marker == 0xE1) turned = true;
                out.write(0xFF);
                out.write(marker);
                out.write((kept.length + 2) >> 8);
                out.write(kept.length + 2);
                out.write(kept);
            }
            if (marker == 0xDA) {
                scanned = true;
                marker = scan(in, out);
                if (marker < 0) return removed;
            } else {
                marker = 0;
            }
        }
    }

    /** The tables, frame, scan, application and comment markers a photo is made of, each with a length after it. */
    private static boolean known(int marker) {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC8 || marker >= 0xDA && marker <= 0xEF || marker == 0xFE;
    }

    /** What to copy of a JPEG [segment]: itself, something smaller in its place, or null for nothing. */
    @Nullable
    private static byte[] keptSegment(int marker, byte[] segment, boolean turned) {
        switch (marker) {
            case 0xE0:
                // The base JFIF segment says how dense the picture is and can hold a small copy of it.
                if (!startsWith(segment, "JFIF\0") || segment.length < 14) return null;
                if (segment.length == 14 && segment[12] == 0 && segment[13] == 0) return segment;
                byte[] base = Arrays.copyOf(segment, 14);
                base[12] = base[13] = 0;
                return base;
            case 0xE1:
                if (turned || !startsWith(segment, "Exif\0")) return null;
                int turn = turn(segment, 6);
                if (turn == 0) return null;
                byte[] only = concat(new byte[]{'E', 'x', 'i', 'f', 0, 0}, turnOnly(turn));
                return Arrays.equals(only, segment) ? segment : only;
            case 0xE2:
                return startsWith(segment, "ICC_PROFILE\0") ? segment : null;
            case 0xEE:
                // Adobe's segment says how the colors are stored.
                return startsWith(segment, "Adobe") ? segment : null;
            default:
                return marker >= 0xE0 ? null : segment;
        }
    }

    /**
     * Copies a scan's data up to the marker that ends it and answers that marker, or -1 for a scan
     * the file ends in, as a photo cut short does.
     */
    private static int scan(Reader in, OutputStream out) throws IOException {
        while (in.copyToMarker(out)) {
            int next;
            do next = in.read(); while (next == 0xFF);
            if (next < 0) return -1;
            // A stuffed zero or a restart mark belongs to the scan.
            if (next != 0 && (next < 0xD0 || next > 0xD7)) return next;
            out.write(0xFF);
            out.write(next);
        }
        return -1;
    }

    // ---- PNG ------------------------------------------------------------------------------------

    private static boolean png(DataInputStream in, OutputStream out) throws IOException {
        byte[] start = new byte[8];
        in.readFully(start);
        if (!Arrays.equals(start, PNG_START)) throw new IOException("not a PNG");
        out.write(start);
        boolean removed = false;
        boolean turned = false;
        while (true) {
            int length = in.readInt();
            if (length < 0) throw new IOException("bad chunk length");
            byte[] name = new byte[4];
            in.readFully(name);
            String type = text(name, 0);
            if (PNG_PICTURE.contains(type)) {
                out.write(ints(length));
                out.write(name);
                // The data and its checksum.
                copy(in, out, length + 4L);
                if (type.equals("IEND")) return in.read() >= 0 || removed;
                continue;
            }
            if (Character.isUpperCase(type.charAt(0))) throw new IOException("the picture needs a chunk this doesn't know");
            if (type.equals("eXIf") && !turned && length <= MOST_EXIF) {
                byte[] exif = new byte[length];
                in.readFully(exif);
                copy(in, null, 4);
                int turn = turn(exif, 0);
                byte[] only = turn == 0 ? null : turnOnly(turn);
                if (only != null) {
                    turned = true;
                    out.write(ints(only.length));
                    CRC32 sum = new CRC32();
                    sum.update(name);
                    sum.update(only);
                    out.write(name);
                    out.write(only);
                    out.write(ints((int) sum.getValue()));
                }
                removed |= !Arrays.equals(only, exif);
                continue;
            }
            copy(in, null, length + 4L);
            removed = true;
        }
    }

    // ---- WebP -----------------------------------------------------------------------------------

    /** The header's marks for an EXIF and an XMP chunk. */
    private static final int WEBP_EXIF = 8, WEBP_XMP = 4;

    private static boolean webp(File from, File to) throws IOException {
        boolean removed = false;
        boolean turned = false;
        long marks = -1;
        int marked = 0;
        try (DataInputStream in = new DataInputStream(new Reader(from));
             RandomAccessFile file = new RandomAccessFile(to, "rw")) {
            file.setLength(0);
            byte[] head = new byte[HEAD];
            in.readFully(head);
            if (kind(head, HEAD) != Kind.WEBP) throw new IOException("not a WebP");
            file.write(head);
            // The size counts from the word WEBP on.
            long left = littleInt(head, 4) - 4;
            OutputStream out = new BufferedOutputStream(new FileOutputStream(file.getFD()), BUFFER);
            long written = HEAD;
            boolean picture = false;
            while (left >= 8) {
                byte[] chunk = new byte[8];
                in.readFully(chunk);
                String type = text(chunk, 0);
                long length = littleInt(chunk, 4);
                long padded = length + (length & 1);
                left -= 8 + padded;
                if (left < -1) throw new IOException("a chunk runs past the end");
                if (type.equals("VP8X") && length >= 10 && marks < 0) {
                    marks = written + 8;
                    marked = in.readUnsignedByte();
                    out.write(chunk);
                    out.write(marked);
                    copy(in, out, padded - 1);
                    written += 8 + padded;
                } else if (WEBP_PICTURE.contains(type)) {
                    picture |= type.startsWith("VP8") || type.equals("ANMF");
                    out.write(chunk);
                    // A last chunk without the zero that pads it is read as if it had one.
                    copy(in, out, length);
                    if (padded != length) {
                        in.read();
                        out.write(0);
                    }
                    written += 8 + padded;
                } else if (type.equals("EXIF") && !turned && marks >= 0 && length <= MOST_EXIF) {
                    byte[] exif = new byte[(int) length];
                    in.readFully(exif);
                    if (padded != length) in.read();
                    // Some apps write JPEG's six letters first.
                    int turn = turn(exif, startsWith(exif, "Exif\0") ? 6 : 0);
                    byte[] only = turn == 0 ? null : turnOnly(turn);
                    if (only != null) {
                        turned = true;
                        out.write(chunk, 0, 4);
                        out.write(new byte[]{(byte) only.length, 0, 0, 0});
                        out.write(only);
                        written += 8 + only.length;
                    }
                    removed |= !Arrays.equals(only, exif);
                } else {
                    copy(in, null, length);
                    if (padded != length) in.read();
                    removed = true;
                }
            }
            if (!picture) throw new IOException("the photo has no picture");
            removed |= in.read() >= 0;
            out.flush();
            long size = written - 8;
            file.seek(4);
            file.write(new byte[]{(byte) size, (byte) (size >> 8), (byte) (size >> 16), (byte) (size >> 24)});
            if (marks >= 0) {
                int now = marked & ~(WEBP_EXIF | WEBP_XMP) | (turned ? WEBP_EXIF : 0);
                file.seek(marks);
                file.write(now);
            }
        }
        return removed;
    }

    // ---- The rotation tag -----------------------------------------------------------------------

    /**
     * How the EXIF data that starts at [start] of [block] turns the picture, 2 to 8, or 0 when it
     * doesn't, has no such tag or can't be read. Never throws.
     */
    static int turn(byte[] block, int start) {
        if (block.length - start < 8) return 0;
        boolean little = block[start] == 'I' && block[start + 1] == 'I';
        if (!little && (block[start] != 'M' || block[start + 1] != 'M')) return 0;
        if (number(block, start + 2, 2, little) != 42) return 0;
        long directory = start + number(block, start + 4, 4, little);
        if (directory > block.length - 2) return 0;
        long entries = number(block, (int) directory, 2, little);
        for (long i = 0, at = directory + 2; i < entries && at <= block.length - 12; i++, at += 12) {
            int entry = (int) at;
            if (number(block, entry, 2, little) != 0x0112) continue;
            // A short, as the standard has it, or a long from a careless app.
            long type = number(block, entry + 2, 2, little);
            long turn = type == 3 ? number(block, entry + 8, 2, little) : type == 4 ? number(block, entry + 8, 4, little) : 0;
            return turn >= FIRST_TURN && turn <= LAST_TURN ? (int) turn : 0;
        }
        return 0;
    }

    /** EXIF data that holds the rotation tag and nothing else. */
    static byte[] turnOnly(int turn) {
        return new byte[]{'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
                0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) turn, 0, 0, 0, 0, 0, 0};
    }

    // ---- Bytes ----------------------------------------------------------------------------------

    /**
     * Reads a file through a buffer, without the lock BufferedInputStream takes for every byte, and
     * hands a run of picture data on in one go: a camera's photo is mostly that.
     */
    private static final class Reader extends InputStream {
        private final InputStream file;
        private final byte[] buffer = new byte[BUFFER];
        private int at, end;

        Reader(File from) throws IOException {
            file = new FileInputStream(from);
        }

        private boolean more() throws IOException {
            if (at < end) return true;
            at = 0;
            end = Math.max(0, file.read(buffer));
            return end > 0;
        }

        @Override public int read() throws IOException {
            return more() ? buffer[at++] & 0xFF : -1;
        }

        @Override public int read(byte[] to, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (!more()) return -1;
            int size = Math.min(length, end - at);
            System.arraycopy(buffer, at, to, offset, size);
            at += size;
            return size;
        }

        /** Copies what comes before the next 0xFF and reads past that byte. False when the file ends first. */
        boolean copyToMarker(OutputStream out) throws IOException {
            while (more()) {
                int from = at;
                while (at < end && buffer[at] != (byte) 0xFF) at++;
                out.write(buffer, from, at - from);
                if (at < end) {
                    at++;
                    return true;
                }
            }
            return false;
        }

        @Override public void close() throws IOException {
            file.close();
        }
    }

    /** Copies exactly [length] bytes, or skips them when [out] is null. */
    private static void copy(InputStream in, @Nullable OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[(int) Math.min(BUFFER, Math.max(1, length))];
        for (long left = length; left > 0; ) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (read < 0) throw new EOFException("the photo ends early");
            if (out != null) out.write(buffer, 0, read);
            left -= read;
        }
    }

    private static long number(byte[] from, int at, int size, boolean little) {
        long value = 0;
        for (int i = 0; i < size; i++) value = value << 8 | from[at + (little ? size - 1 - i : i)] & 0xFF;
        return value;
    }

    private static long littleInt(byte[] from, int at) {
        return number(from, at, 4, true);
    }

    private static byte[] ints(int value) {
        return new byte[]{(byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value};
    }

    private static String text(byte[] from, int at) {
        return new String(from, at, 4, StandardCharsets.ISO_8859_1);
    }

    private static boolean startsWith(byte[] from, String start) {
        return startsWith(from, start.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static boolean startsWith(byte[] from, byte[] start) {
        if (from.length < start.length) return false;
        for (int i = 0; i < start.length; i++) if (from[i] != start[i]) return false;
        return true;
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] both = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, both, first.length, second.length);
        return both;
    }
}
