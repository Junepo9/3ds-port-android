package com.junepo9.ports3ds.core;

/**
 * What the core can and cannot do, kept in the app so the screen never claims more than
 * the code delivers. The loader stage is the only one implemented so far.
 */
public final class CoreStatus {

    public static final String VERSION = "0.2-core";

    public static final String[] STAGES = {
            "loader: NCSD/NCCH/ExeFS parsing", "done in this build",
            "ARM11 CPU (2x MPCore) interpreter", "not implemented",
            "ARM9 CPU (system core) interpreter", "not implemented",
            "memory map + MMU", "not implemented",
            "GPU (PICA200) command stream", "not implemented",
            "audio (DSP)", "not implemented",
            "input -> HID service", "frontend only",
    };

    private CoreStatus() {
    }

    /** Two-column report: subsystem, state. */
    public static String report() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < STAGES.length; i += 2) {
            sb.append(STAGES[i]).append(": ").append(STAGES[i + 1]).append('\n');
        }
        return sb.toString();
    }

    /** One line the frontend can show without lying. */
    public static String headline(CartImage.Report report) {
        if (report == null) {
            return "core " + VERSION + " · loader ready · no CPU yet";
        }
        if (!CartImage.isBootable(report)) {
            return "core " + VERSION + " · file not bootable";
        }
        return "core " + VERSION + " · loader read the game · no CPU yet";
    }

    /** The exact reason a boot stops here, shown after a successful load. */
    public static String bootBlocker(CartImage.Report report) {
        if (report == null) {
            return "No game file loaded.";
        }
        CartImage.Partition p = report.executable();
        if (p == null) {
            return "This file has no executable partition a core could start.";
        }
        if (p.encrypted) {
            return "This partition is encrypted. Decryption needs the console's keys, which "
                    + "this app does not ship, ask for, or store.";
        }
        return "The loader found " + (p.productCode == null ? "this title" : p.productCode)
                + " but there is no CPU emulation yet, so execution stops here. "
                + "The next core stage is the ARM11 interpreter.";
    }
}
