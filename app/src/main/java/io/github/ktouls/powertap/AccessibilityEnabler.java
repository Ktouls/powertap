package io.github.ktouls.powertap;

import android.content.Context;

/**
 * Enables this app's accessibility service through Shizuku (adb-shell privileges):
 * appends the component to Settings.Secure.enabled_accessibility_services and sets
 * accessibility_enabled = 1, preserving all other enabled services.
 */
public final class AccessibilityEnabler {
    private AccessibilityEnabler() {}

    /** Returns true if Shizuku was usable and the enable command was attempted. */
    public static boolean ensureEnabled(Context ctx) {
        if (PowerKeyAccessibilityService.isConnected()) return true;
        if (!ShizukuShell.isUsable()) return false;
        Context app = ctx.getApplicationContext();
        String comp = app.getPackageName() + "/" + PowerKeyAccessibilityService.class.getName();
        String cur = ShizukuShell.exec("settings get secure enabled_accessibility_services", 4000L);
        String trimmed = cur == null ? "" : cur.trim();
        boolean present = false;
        if (!trimmed.isEmpty() && !"null".equals(trimmed)) {
            for (String s : trimmed.split(":")) {
                if (s.trim().equals(comp)) {
                    present = true;
                    break;
                }
            }
        }
        if (!present) {
            String list = (trimmed.isEmpty() || "null".equals(trimmed)) ? comp : trimmed + ":" + comp;
            ShizukuShell.exec("settings put secure enabled_accessibility_services "
                    + RootShell.quote(list), 4000L);
        }
        ShizukuShell.exec("settings put secure accessibility_enabled 1", 4000L);
        return true;
    }
}
