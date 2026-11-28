/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;

/**
 * Puts a saved video's index in front of its picture and sound (#611).
 *
 * <p>An MP4's index, its {@code moov} box, says where every frame and every bit of sound lies in the
 * file. MediaMuxer writes it last, after the {@code mdat} that holds them, so a video it joined
 * starts with tens of megabytes of samples and no word of what they are. Players seek to the end
 * for the index and play it, but an app that reads only the start of a file, to check it before
 * editing it or to stream it, finds nothing it knows and calls the video corrupted. A video from a
 * phone's camera or the web has the index first, and so does what {@link Mp4Join} writes.
 *
 * <p>So a video whose index comes after its samples goes into the gallery reordered as it's copied
 * there: its {@code ftyp}, then its {@code moov}, then everything that came between them, then
 * anything after the {@code moov}. The samples move by the size of the index, so each chunk offset
 * in the index's {@code stco} and {@code co64} tables that points into them moves by that much too.
 * Nothing else changes, and the file stays the same size.
 *
 * <p>A file this doesn't fully understand is copied as it is: no {@code ftyp} first, a box that runs
 * past the end, a fragmented file, more than one {@code moov}, an index over {@link #MAX_MOOV}
 * bytes, one holding offsets of another kind ({@code saio}, {@code iloc}), or a chunk offset that
 * would no longer fit a 32-bit {@code stco} entry.
 */
final class IndexFirst {

    private IndexFirst() {}

    /** The largest index moved. MediaMuxer's for a long video are well under a megabyte. */
    static final int MAX_MOOV = 16 * 1024 * 1024;

    private static final int BUFFER = 64 * 1024;

    private static final int FTYP = type("ftyp");
    private static final int MOOV = type("moov");
    private static final int MDAT = type("mdat");
    private static final int MOOF = type("moof");
    private static final int TRAK = type("trak");
    private static final int MDIA = type("mdia");
    private static final int MINF = type("minf");
    private static final int STBL = type("stbl");
    private static final int STCO = type("stco");
    private static final int CO64 = type("co64");
    private static final int SAIO = type("saio");
    private static final int ILOC = type("iloc");

    /** A video's copy with its index first: the moved index and where the parts it goes between lie. */
    static final class Plan {
        /** Where the {@code ftyp} ends and the moved index goes. */
        final long ftypEnd;
        /** The index, its chunk offsets moved. */
        final byte[] moov;
        final long moovStart;
        final long moovEnd;
        final long length;

        Plan(long ftypEnd, byte[] moov, long moovStart, long moovEnd, long length) {
            this.ftypEnd = ftypEnd;
            this.moov = moov;
            this.moovStart = moovStart;
            this.moovEnd = moovEnd;
            this.length = length;
        }
    }

    /**
     * How to copy [file] with its index first, or null to copy it as it is: its index is first
     * already, it has none, or it's a file this doesn't fully understand.
     */
    @Nullable
    static Plan plan(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            byte[] header = new byte[16];
            long at = 0;
            long ftypEnd = -1;
            long moovStart = -1;
            long moovEnd = -1;
            boolean samplesFirst = false;
            while (at < length) {
                if (length - at < 8) return null;
                in.seek(at);
                in.readFully(header, 0, 8);
                long size = u32(header, 0);
                int type = s32(header, 4);
                int headerSize = 8;
                if (size == 1) {
                    if (length - at < 16) return null;
                    in.readFully(header, 8, 8);
                    size = s64(header, 8);
                    headerSize = 16;
                } else if (size == 0) {
                    size = length - at;
                }
                if (size < headerSize || size > length - at) return null;
                if (at == 0) {
                    if (type != FTYP) return null;
                    ftypEnd = size;
                } else if (type == MOOV) {
                    if (moovStart >= 0) return null;
                    moovStart = at;
                    moovEnd = at + size;
                } else if (type == MOOF) {
                    return null;
                } else if (type == MDAT && moovStart < 0) {
                    samplesFirst = true;
                }
                at += size;
            }
            if (moovStart < 0 || !samplesFirst) return null;
            long moovSize = moovEnd - moovStart;
            if (moovSize > MAX_MOOV) return null;
            byte[] moov = new byte[(int) moovSize];
            in.seek(moovStart);
            in.readFully(moov);
            if (holds(moov, SAIO) || holds(moov, ILOC)) return null;
            int moovHeader = u32(moov, 0) == 1 ? 16 : 8;
            if (!move(moov, moovHeader, moov.length, moovSize, ftypEnd, moovStart)) return null;
            return new Plan(ftypEnd, moov, moovStart, moovEnd, length);
        }
    }

    /**
     * Copies [file] into [out], with its index first when [plan] isn't null. False when [progress]
     * was cancelled partway.
     */
    static boolean copy(File file, @Nullable Plan plan, OutputStream out, Downloader.Progress progress) throws IOException {
        byte[] buffer = new byte[BUFFER];
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            if (plan == null) return copy(in, 0, in.length(), out, buffer, progress);
            if (in.length() != plan.length) throw new IOException("the video changed after it was read");
            if (!copy(in, 0, plan.ftypEnd, out, buffer, progress)) return false;
            out.write(plan.moov);
            if (progress.cancelled()) return false;
            if (!copy(in, plan.ftypEnd, plan.moovStart, out, buffer, progress)) return false;
            return copy(in, plan.moovEnd, plan.length, out, buffer, progress);
        }
    }

    private static boolean copy(RandomAccessFile in, long from, long to, OutputStream out, byte[] buffer,
            Downloader.Progress progress) throws IOException {
        in.seek(from);
        long left = to - from;
        while (left > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (read < 0) throw new IOException("the video ended early");
            out.write(buffer, 0, read);
            left -= read;
            if (progress.cancelled()) return false;
        }
        return true;
    }

    /**
     * Moves each chunk offset in the boxes of [box] from [from] to [to] by [by], when it points
     * between the {@code ftyp}'s end [samples] and the index's old start [index]. False when an
     * offset points anywhere else before the index's old end, a box doesn't fit its parent, or a
     * 32-bit offset would overflow.
     */
    private static boolean move(byte[] box, int from, int to, long by, long samples, long index) {
        int at = from;
        while (at < to) {
            if (to - at < 8) return false;
            long size = u32(box, at);
            int type = s32(box, at + 4);
            int headerSize = 8;
            if (size == 1) {
                if (to - at < 16) return false;
                size = s64(box, at + 8);
                headerSize = 16;
            }
            if (size < headerSize || size > to - at) return false;
            int end = at + (int) size;
            int body = at + headerSize;
            if (type == TRAK || type == MDIA || type == MINF || type == STBL) {
                if (!move(box, body, end, by, samples, index)) return false;
            } else if (type == STCO || type == CO64) {
                int wide = type == CO64 ? 8 : 4;
                if (end - body < 8) return false;
                long count = u32(box, body + 4);
                if (count * wide > end - body - 8) return false;
                for (int i = 0; i < count; i++) {
                    int entry = body + 8 + i * wide;
                    long offset = wide == 8 ? s64(box, entry) : u32(box, entry);
                    if (offset >= samples && offset < index) {
                        offset += by;
                    } else if (offset < index + by) {
                        // In the ftyp, or in the index itself: not a sample anywhere.
                        return false;
                    }
                    if (wide == 4) {
                        if (offset > 0xFFFFFFFFL) return false;
                        put32(box, entry, offset);
                    } else {
                        put64(box, entry, offset);
                    }
                }
            }
            at = end;
        }
        return true;
    }

    /** Whether [type]'s name shows up anywhere in [bytes]: a box of that type might be in them. */
    private static boolean holds(byte[] bytes, int type) {
        for (int i = 0; i + 4 <= bytes.length; i++) {
            if (s32(bytes, i) == type) return true;
        }
        return false;
    }

    private static int type(String name) {
        return (name.charAt(0) << 24) | (name.charAt(1) << 16) | (name.charAt(2) << 8) | name.charAt(3);
    }

    private static int s32(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }

    private static long u32(byte[] b, int at) {
        return s32(b, at) & 0xFFFFFFFFL;
    }

    private static long s64(byte[] b, int at) {
        return (u32(b, at) << 32) | u32(b, at + 4);
    }

    private static void put32(byte[] b, int at, long value) {
        b[at] = (byte) (value >>> 24);
        b[at + 1] = (byte) (value >>> 16);
        b[at + 2] = (byte) (value >>> 8);
        b[at + 3] = (byte) value;
    }

    private static void put64(byte[] b, int at, long value) {
        put32(b, at, value >>> 32);
        put32(b, at + 4, value);
    }
}
