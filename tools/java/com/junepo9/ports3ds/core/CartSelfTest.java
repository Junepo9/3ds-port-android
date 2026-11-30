package com.junepo9.ports3ds.core;

import java.util.Arrays;

/**
 * Runs the real loader against a synthetic cartridge image, on a plain JVM.
 *
 * The image it builds has the same layout as a retail NCSD: an NCSD header with a
 * partition table, one NCCH partition with an exheader, an ExeFS with .code and banner
 * sections, and a RomFS region. If parsing drifts, this fails before the APK is built.
 */
public final class CartSelfTest {

    private static int failures;

    public static void main(String[] args) throws Exception {
        byte[] img = buildImage();
        CartImage.Report r = CartImage.probe(new MemorySource(img));

        check("container", "NCSD", r.container);
        check("size", img.length, (int) r.size);
        check("media id", "00000000ABCDEF01", CartImage.hex(r.mediaId, 16));
        check("used partitions", 1, r.partitions.size());

        CartImage.Partition p = r.executable();
        check("executable found", true, p != null);
        if (p != null) {
            check("kind", "NCCH", p.kind);
            check("product code", "CTR-P-AJRE", p.productCode);
            check("maker code", "CT", p.makerCode);
            check("title id", "0004000000123400", CartImage.hex(p.programId, 16));
            check("content type", "application", p.contentType);
            check("cleartext", true, p.noCrypto);
            check("exheader", 0x400, (int) p.exheaderSize);
            check("exefs offset", 0x800, (int) p.exefsOffset);
            check("exefs size", 0x2000, (int) p.exefsSize);
            check("romfs size", 0x6000, (int) p.romfsSize);
            check("compressed code", false, p.compressedCode);
            check("sections", 2, p.sections.size());
            CartImage.Section code = p.section(".code");
            check(".code present", true, code != null);
            if (code != null) {
                check(".code size", 0x1000, (int) code.size);
            }
            check("bootable", true, CartImage.isBootable(r));
            check("no problem", null, p.problem);
        }

        CartImage.Report junk = CartImage.probe(new MemorySource(new byte[0x1000]));
        check("junk container", "not a 3DS cartridge container", junk.container);

        byte[] bare = new byte[0x20000];
        Arrays.fill(bare, (byte) 0);
        System.arraycopy(img, 0x2000, bare, 0, 0x8000);
        CartImage.Report single = CartImage.probe(new MemorySource(bare));
        check("bare NCCH container", "NCCH", single.container);
        check("bare NCCH title", "0004000000123400",
                CartImage.hex(single.executable().programId, 16));

        if (failures > 0) {
            System.out.println("CORE SELF-TEST FAILED: " + failures + " check(s)");
            System.exit(1);
        }
        System.out.println("CORE SELF-TEST PASSED: NCSD, NCCH and ExeFS parsing verified");
    }

    /** A 0x22000-byte image: NCSD header, then the program partition at unit 0x10. */
    private static byte[] buildImage() {
        byte[] img = new byte[0x22000];
        int partBase = 0x2000;

        ascii(img, 0x100, "NCSD");
        u32(img, 0x104, img.length / CartImage.MEDIA_UNIT);
        u64(img, 0x108, 0x00000000ABCDEF01L);
        // Partition 0: executable, at unit 0x10, 0xC0 units long.
        u32(img, 0x120, 0x10);
        u32(img, 0x124, 0xC0);

        // NCCH header.
        ascii(img, partBase + 0x100, "NCCH");
        u32(img, partBase + 0x104, 0xC0);
        u64(img, partBase + 0x108, 0x0000000000000001L);
        ascii(img, partBase + 0x110, "CT");
        u64(img, partBase + 0x118, 0x0004000000123400L);
        ascii(img, partBase + 0x150, "CTR-P-AJRE");
        u32(img, partBase + 0x180, 0x400);
        img[partBase + 0x188 + 6] = 0;     // content unit size: 0x200
        img[partBase + 0x188 + 7] = 0x04;  // no crypto
        u32(img, partBase + 0x1A0, 0x04);  // ExeFS at 0x800
        u32(img, partBase + 0x1A4, 0x10);  // ExeFS size 0x2000
        u32(img, partBase + 0x1B0, 0x14);  // RomFS at 0x2800
        u32(img, partBase + 0x1B4, 0x30);  // RomFS size 0x6000

        // Exheader: flag byte 0x0D bit 0 is "CompressExefsCode", left clear.
        int exh = partBase + 0x200;
        ascii(img, exh, "CtrApp");
        img[exh + 0x0D] = 0;

        // ExeFS header: .code at 0, banner after it.
        int exefs = partBase + 0x800;
        ascii(img, exefs, ".code");
        u32(img, exefs + 8, 0x00);
        u32(img, exefs + 12, 0x1000);
        ascii(img, exefs + 16, "banner");
        u32(img, exefs + 24, 0x1000);
        u32(img, exefs + 28, 0x40);

        return img;
    }

    private static void ascii(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) {
            b[off + i] = (byte) s.charAt(i);
        }
    }

    private static void u32(byte[] b, int off, long v) {
        for (int i = 0; i < 4; i++) {
            b[off + i] = (byte) ((v >> (8 * i)) & 0xFF);
        }
    }

    private static void u64(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) {
            b[off + i] = (byte) ((v >> (8 * i)) & 0xFF);
        }
    }

    private static void check(String what, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what + ": expected " + expected + ", got " + actual);
        }
    }

    private static final class MemorySource implements CartImage.Source {
        private final byte[] data;

        MemorySource(byte[] data) {
            this.data = data;
        }

        @Override
        public long size() {
            return data.length;
        }

        @Override
        public int read(long position, byte[] dst, int length) {
            if (position >= data.length) {
                return -1;
            }
            int n = (int) Math.min(length, data.length - position);
            System.arraycopy(data, (int) position, dst, 0, n);
            return n;
        }

        @Override
        public void close() {
        }
    }
}
