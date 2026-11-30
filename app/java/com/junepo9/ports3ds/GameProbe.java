package com.junepo9.ports3ds;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.InputStream;
import java.util.Locale;

/**
 * Reads the first 64 KiB of a user-selected file and reports what container it is.
 *
 * This is honest file inspection, not emulation: it identifies NCSD cartridge images,
 * bare NCCH partitions and (heuristically) CIA packages, and pulls the product code and
 * program ID out of the NCCH header when one is present.
 */
public final class GameProbe {

    public static final class Result {
        public String name = "selected file";
        public long size = -1;
        public String container = "unrecognised container";
        public String productCode;
        public String programId;
        public String problem;

        public String describe() {
            StringBuilder sb = new StringBuilder(container);
            if (productCode != null) {
                sb.append(" · ").append(productCode);
            }
            if (programId != null) {
                sb.append(" · id ").append(programId);
            }
            if (problem != null) {
                sb.append(" · ").append(problem);
            }
            return sb.toString();
        }
    }

    private static final int HEAD_BYTES = 0x10000;
    private static final int NCSD_MAGIC_OFFSET = 0x100;
    private static final int FIRST_PARTITION_UNITS_OFFSET = 0x120;
    private static final int NCCH_MAGIC_OFFSET = 0x100;
    private static final int NCCH_PROGRAM_ID_OFFSET = 0x118;
    private static final int NCCH_PRODUCT_CODE_OFFSET = 0x150;

    private GameProbe() {
    }

    public static Result inspect(ContentResolver cr, Uri uri) {
        Result r = new Result();

        Cursor c = null;
        try {
            c = cr.query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = c.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                    r.name = c.getString(nameIdx);
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    r.size = c.getLong(sizeIdx);
                }
            }
        } catch (Exception e) {
            r.problem = "name unavailable";
        } finally {
            if (c != null) {
                c.close();
            }
        }

        byte[] head = new byte[HEAD_BYTES];
        int got = 0;
        InputStream in = null;
        try {
            in = cr.openInputStream(uri);
            if (in == null) {
                r.problem = "file could not be opened";
                return r;
            }
            int n;
            while (got < head.length && (n = in.read(head, got, head.length - got)) > 0) {
                got += n;
            }
        } catch (Exception e) {
            r.problem = "read failed (" + e.getClass().getSimpleName() + ")";
            return r;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }

        if (r.size < 0) {
            r.size = got;
        }

        if (got < 0x200) {
            r.container = "file too small to be a 3DS image";
            return r;
        }

        long firstPartition = 0;
        long base = -1;
        if (matches(head, NCSD_MAGIC_OFFSET, "NCSD")) {
            r.container = "NCSD cartridge image";
            firstPartition = u32(head, FIRST_PARTITION_UNITS_OFFSET);
            base = firstPartition * 512L;
        } else if (matches(head, NCCH_MAGIC_OFFSET, "NCCH")) {
            r.container = "NCCH partition";
            base = 0;
        } else if ((head[0] & 0xFF) == 0x20 && (head[1] & 0xFF) == 0x20
                && head[2] == 0 && head[3] == 0) {
            // CIA has no magic; a 0x2020 header size with a zero type/version is its
            // fingerprint. Reported as likely, never as certain.
            r.container = "CIA package (likely)";
            r.problem = "contents are encrypted";
            return r;
        } else {
            r.container = "not a 3DS image";
            return r;
        }

        if (base < 0 || base + NCCH_PRODUCT_CODE_OFFSET + 16 > got) {
            if (base >= 0) {
                r.problem = "header beyond first 64 KB";
            }
            return r;
        }
        int b = (int) base;
        if (!matches(head, b + NCCH_MAGIC_OFFSET, "NCCH")) {
            r.problem = "first partition is not NCCH";
            return r;
        }

        String code = ascii(head, b + NCCH_PRODUCT_CODE_OFFSET, 16);
        if (code.length() > 0) {
            r.productCode = code;
        }
        r.programId = hexId(head, b + NCCH_PROGRAM_ID_OFFSET);
        return r;
    }

    private static boolean matches(byte[] buf, int offset, String ascii) {
        if (offset < 0 || offset + ascii.length() > buf.length) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if ((buf[offset + i] & 0xFF) != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static long u32(byte[] buf, int offset) {
        if (offset + 4 > buf.length) {
            return 0;
        }
        return ((long) (buf[offset] & 0xFF))
                | ((long) (buf[offset + 1] & 0xFF) << 8)
                | ((long) (buf[offset + 2] & 0xFF) << 16)
                | ((long) (buf[offset + 3] & 0xFF) << 24);
    }

    private static String ascii(byte[] buf, int offset, int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            int v = buf[offset + i] & 0xFF;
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

    private static String hexId(byte[] buf, int offset) {
        long lo = 0;
        for (int i = 7; i >= 0; i--) {
            lo = (lo << 8) | (buf[offset + i] & 0xFFL);
        }
        if (lo == 0) {
            return null;
        }
        return "0x" + String.format(Locale.US, "%08X", lo);
    }
}
