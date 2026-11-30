package com.junepo9.ports3ds;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Locale;

/** Device report used for the roadmap's device matrix. */
public final class DeviceInfo {

    private DeviceInfo() {
    }

    public static String report(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sb.append("SoC: ").append(safe(Build.SOC_MANUFACTURER)).append(' ')
                    .append(safe(Build.SOC_MODEL)).append('\n');
        }
        sb.append("ABI: ").append(join(Build.SUPPORTED_ABIS)).append('\n');
        sb.append("Cores: ").append(Runtime.getRuntime().availableProcessors()).append('\n');

        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                sb.append("RAM: ").append(MainActivity.sizeText(mi.totalMem)).append('\n');
                sb.append("OpenGL ES: ")
                        .append(glesVersion(am.getDeviceConfigurationInfo().reqGlEsVersion))
                        .append('\n');
            }
        } catch (Exception ignored) {
        }

        PackageManager pm = context.getPackageManager();
        sb.append("Vulkan: ")
                .append(pm.hasSystemFeature("android.hardware.vulkan.version") ? "present" : "not reported")
                .append('\n');
        sb.append("64-bit only: ")
                .append(Build.SUPPORTED_64_BIT_ABIS.length > 0 ? "yes" : "no")
                .append('\n');
        sb.append('\n')
                .append("Report this on the repository's device matrix issue when you\n")
                .append("measure frame times — see ROADMAP.md milestone M1.");
        return sb.toString();
    }

    private static String glesVersion(int packed) {
        if (packed == 0) {
            return "unknown";
        }
        return (packed >> 16) + "." + (packed & 0xFFFF);
    }

    private static String safe(String s) {
        return s == null ? "unknown" : s;
    }

    private static String join(String[] parts) {
        if (parts == null || parts.length == 0) {
            return "unknown";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    /** Locale-stable helper so reports compare cleanly across devices. */
    static String oneDecimal(float v) {
        return String.format(Locale.US, "%.1f", v);
    }
}
