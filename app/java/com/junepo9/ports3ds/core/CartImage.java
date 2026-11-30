package com.junepo9.ports3ds.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The first real stage of the emulator core: it walks a 3DS cartridge image the way a
 * core has to before it can execute anything.
 *
 * <pre>
 *   file -> NCSD header -> partition table -> NCCH header -> ExeFS header -> .code section
 * </pre>
 *
 * Field offsets follow 3dbrew's NCCH and ExeFS documentation. This class is deliberately
 * free of Android imports: the desktop self-test in tools/ runs the exact same code, so a
 * parsing bug shows up before the APK is ever installed.
 *
 * It reads headers only, by seeking. Nothing is loaded into memory and no decryption is
 * attempted: an encrypted retail image is reported as encrypted and stopped at, because
 * unwrapping it needs the console's keys, which this project does not ship or ask for.
 */
public final class CartImage {

    /** A seekable view of the user's selected file. */
    public interface Source {
        long size();

        /** Reads up to {@code length} bytes at {@code position}; returns -1 at end of file. */
        int read(long position, byte[] dst, int length) throws IOException;

        void close();
    }

    public static final int MEDIA_UNIT = 0x200;
    private static final int HEADER = 0x200;
    private static final String[] CONTENT_TYPES =
            {"application", "system update", "manual", "child", "trial"};

    public static final class Section {
        public final String name;
        public final long offset;
        public final long size;

        Section(String name, long offset, long size) {
            this.name = name;
            this.offset = offset;
            this.size = size;
        }
    }

    public static final class Partition {
        public int index;
        public long base;
        public long size;
        public boolean encrypted;
        public String kind = "unrecognised";
        public String contentType = "unknown";
        public String makerCode = "";
        public String productCode;
        public long programId;
        public int version;
        public long exheaderSize;
        public long exefsOffset;
        public long exefsSize;
        public long romfsOffset;
        public long romfsSize;
        public int contentUnit;
        public boolean noCrypto;
        public boolean compressedCode;
        public String problem;
        public final List<Section> sections = new ArrayList<Section>();

        public Section section(String name) {
            for (int i = 0; i < sections.size(); i++) {
                if (sections.get(i).name.equals(name)) {
                    return sections.get(i);
                }
            }
            return null;
        }

        public String label() {
            if (contentType != null && !"unknown".equals(contentType)) {
                return contentType;
            }
            return index == 0 ? "executable" : "partition " + index;
        }
    }

    public static final class Report {
        public String container = "not a 3DS cartridge container";
        public long size = -1;
        public long mediaId;
        public long declaredSize;
        public String problem;
        public final List<Partition> partitions = new ArrayList<Partition>();

        /** The partition a core would boot: the first one that has an NCCH header. */
        public Partition executable() {
            for (int i = 0; i < partitions.size(); i++) {
                Partition p = partitions.get(i);
                if ("NCCH".equals(p.kind) && p.programId != 0) {
                    return p;
                }
            }
            for (int i = 0; i < partitions.size(); i++) {
                if ("NCCH".equals(partitions.get(i).kind)) {
                    return partitions.get(i);
                }
            }
            return null;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(container);
            if (size >= 0) {
                sb.append(" · ").append(bytes(size));
            }
            sb.append('\n');
            if ("NCSD".equals(container)) {
                sb.append("media id 0x").append(hex(mediaId, 16)).append('\n');
                int used = 0;
                for (int i = 0; i < partitions.size(); i++) {
                    if (partitions.get(i).size > 0) {
                        used++;
                    }
                }
                sb.append(used).append(used == 1 ? " used partition" : " used partitions").append('\n');
            }
            if (problem != null) {
                sb.append("! ").append(problem).append('\n');
            }
            for (int i = 0; i < partitions.size(); i++) {
                Partition p = partitions.get(i);
                if (p.size <= 0) {
                    continue;
                }
                sb.append('\n').append(p.label())
                        .append(" · ").append(p.kind)
                        .append(p.encrypted ? " · encrypted" : " · cleartext")
                        .append('\n');
                if (p.productCode != null && p.productCode.length() > 0) {
                    sb.append("product code ").append(p.productCode);
                    if (p.makerCode.length() > 0) {
                        sb.append(" · maker ").append(p.makerCode);
                    }
                    sb.append('\n');
                }
                if (p.programId != 0) {
                    sb.append("title id 0x").append(hex(p.programId, 16))
                            .append(" · v").append(p.version).append('\n');
                }
                if (p.exefsSize > 0) {
                    sb.append("exheader ").append(bytes(p.exheaderSize))
                            .append(" · exefs ").append(bytes(p.exefsSize))
                            .append(" · romfs ").append(bytes(p.romfsSize)).append('\n');
                }
                if (p.sections.size() > 0) {
                    for (int s = 0; s < p.sections.size(); s++) {
                        Section sec = p.sections.get(s);
                        sb.append("  ").append(sec.name).append(' ').append(bytes(sec.size)).append('\n');
                    }
                }
                if (p.exefsSize > 0) {
                    sb.append("code compressed: ").append(p.compressedCode ? "yes" : "no")
                            .append(" · crypto: ").append(p.noCrypto ? "none" : "enabled")
                            .append('\n');
                }
                if (p.problem != null) {
                    sb.append("! ").append(p.problem).append('\n');
                }
            }
            return sb.toString();
        }
    }

    private CartImage() {
    }

    /** True when this file starts with a container a core can boot from. */
    public static boolean isBootable(Report r) {
        Partition p = r == null ? null : r.executable();
        return p != null && p.programId != 0 && p.section(".code") != null;
    }

    public static Report probe(Source source) {
        Report r = new Report();
        try {
            r.size = source.size();
        } catch (Exception ignored) {
        }
        byte[] head = readAt(source, 0, HEADER);
        if (head == null) {
            r.container = "file could not be read";
            return r;
        }

        if (magic(head, 0x100).equals("NCSD")) {
            r.container = "NCSD";
            r.mediaId = u64(head, 0x108);
            r.declaredSize = u32(head, 0x104) * (long) MEDIA_UNIT;
            if (r.size > 0 && r.declaredSize > r.size) {
                r.problem = "header claims " + bytes(r.declaredSize)
                        + " but the file is " + bytes(r.size) + " (trimmed dump?)";
            }
            for (int i = 0; i < 8; i++) {
                Partition p = new Partition();
                p.index = i;
                p.base = u32(head, 0x120 + i * 8) * (long) MEDIA_UNIT;
                p.size = u32(head, 0x124 + i * 8) * (long) MEDIA_UNIT;
                if (p.size > 0) {
                    parseNcch(source, p);
                    r.partitions.add(p);
                }
            }
            if (r.partitions.isEmpty()) {
                r.problem = "partition table is empty";
            }
            return r;
        }

        if (magic(head, 0x100).equals("NCCH")) {
            r.container = "NCCH";
            Partition p = new Partition();
            p.index = 0;
            p.base = 0;
            p.size = r.size;
            parseNcch(source, p);
            r.partitions.add(p);
            return r;
        }

        if ((head[0] & 0xFF) == 0x20 && (head[1] & 0xFF) == 0x20
                && head[2] == 0 && head[3] == 0) {
            r.container = "CIA";
            r.problem = "CIA archives are a container of NCCH parts with a different table; "
                    + "convert to .3ds/.cci or load a partition directly";
            return r;
        }
        return r;
    }

    private static void parseNcch(Source source, Partition p) {
        byte[] h = p.base >= 0 ? readAt(source, p.base, HEADER) : null;
        if (h == null) {
            p.kind = "unreadable";
            p.problem = "header outside the file";
            return;
        }
        if (!magic(h, 0x100).equals("NCCH")) {
            p.kind = "no NCCH header";
            return;
        }
        p.kind = "NCCH";
        p.version = u16(h, 0x112);
        p.programId = u64(h, 0x118);
        p.productCode = ascii(h, 0x150, 16);
        p.makerCode = ascii(h, 0x110, 2);
        p.exheaderSize = u32(h, 0x180);
        int unitShift = h[0x188 + 6] & 0xFF;
        int cryptoFlags = h[0x188 + 7] & 0xFF;
        p.noCrypto = (cryptoFlags & 0x04) != 0;
        p.encrypted = !p.noCrypto;
        if (unitShift > 3) {
            unitShift = 0;
        }
        p.contentUnit = MEDIA_UNIT << unitShift;
        long unit = p.contentUnit;
        p.exefsOffset = u32(h, 0x1A0) * unit;
        p.exefsSize = u32(h, 0x1A4) * unit;
        p.romfsOffset = u32(h, 0x1B0) * unit;
        p.romfsSize = u32(h, 0x1B4) * unit;
        int contentType = (h[0x188 + 5] >> 2) & 0x07;
        p.contentType = contentType < CONTENT_TYPES.length ? CONTENT_TYPES[contentType] : "unknown";

        if (p.productCode != null && p.productCode.endsWith("CTAP")) {
            p.contentType = "manual";
        }

        byte[] exh = p.exheaderSize >= 0x10 ? readAt(source, p.base + HEADER, 0x10) : null;
        if (exh != null) {
            p.compressedCode = ((exh[0x0D] & 0xFF) & 0x01) != 0;
        }

        if (p.exefsSize <= 0) {
            p.problem = "no ExeFS in this partition";
            return;
        }
        if (p.exefsSize > 0x40 * 1024 * 1024L) {
            p.problem = "ExeFS size looks corrupt";
            return;
        }
        byte[] e = readAt(source, p.base + p.exefsOffset, HEADER);
        if (e == null) {
            p.problem = "ExeFS header outside the file";
            return;
        }
        for (int i = 0; i < 10; i++) {
            String name = ascii(e, i * 16, 8);
            long off = u32(e, i * 16 + 8);
            long len = u32(e, i * 16 + 12);
            if (name.length() == 0 || len == 0) {
                continue;
            }
            if (0x200 + off + len > p.exefsSize + 0x200) {
                p.problem = "ExeFS entry " + name + " runs past the end of ExeFS";
                continue;
            }
            p.sections.add(new Section(name, off, len));
        }
        if (p.section(".code") == null) {
            p.problem = "no .code section: this partition cannot be executed";
        }
    }

    private static byte[] readAt(Source source, long position, int length) {
        if (position < 0) {
            return null;
        }
        byte[] buf = new byte[length];
        int got = 0;
        try {
            while (got < length) {
                int n = source.read(position + got, buf, length - got);
                if (n <= 0) {
                    break;
                }
                got += n;
            }
        } catch (IOException e) {
            return null;
        }
        return got == length ? buf : null;
    }

    private static String magic(byte[] b, int off) {
        return ascii(b, off, 4);
    }

    private static int u16(byte[] b, int off) {
        if (off + 2 > b.length) {
            return 0;
        }
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int off) {
        if (off + 4 > b.length) {
            return 0;
        }
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }

    private static long u64(byte[] b, int off) {
        if (off + 8 > b.length) {
            return 0;
        }
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (b[off + i] & 0xFFL);
        }
        return v;
    }

    private static String ascii(byte[] b, int off, int len) {
        if (off < 0 || off + len > b.length) {
            return "";
        }
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            int v = b[off + i] & 0xFF;
            if (v == 0) {
                break;
            }
            if (v < 0x20 || v > 0x7E) {
                return "";
            }
            sb.append((char) v);
        }
        return sb.toString().trim();
    }

    static String hex(long value, int digits) {
        return String.format(Locale.US, "%0" + digits + "X", value);
    }

    public static String bytes(long v) {
        if (v < 0) {
            return "unknown";
        }
        if (v >= 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.2f GB", v / (1024.0 * 1024 * 1024));
        }
        if (v >= 1024L * 1024) {
            return String.format(Locale.US, "%.1f MB", v / (1024.0 * 1024));
        }
        if (v >= 1024) {
            return String.format(Locale.US, "%.1f KB", v / 1024.0);
        }
        return v + " B";
    }
}
