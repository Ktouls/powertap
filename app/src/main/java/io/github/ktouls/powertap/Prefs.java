package io.github.ktouls.powertap;

import android.content.Context;
import android.content.SharedPreferences;

/** SharedPreferences wrapper for all settings of PowerTap. */
public final class Prefs {
    private static final String FILE = "powertap";

    private static final String K_ACTION = "action";
    private static final String K_CUSTOM_URI = "custom_uri";
    private static final String K_WINDOW_MS = "double_window_ms";
    private static final String K_ENABLED = "enabled";

    public static final String ACTION_ALIPAY_PAY = "alipay_pay";
    public static final String ACTION_ALIPAY_BUS = "alipay_bus";
    public static final String ACTION_WECHAT_PAY = "wechat_pay";
    public static final String ACTION_CUSTOM = "custom";
    public static final String ACTION_NONE = "none";

    public static final String DEFAULT_CUSTOM_URI = "";
    public static final int DEFAULT_WINDOW_MS = 350;
    public static final int MIN_WINDOW_MS = 120;
    public static final int MAX_WINDOW_MS = 800;

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean getEnabled(Context ctx) {
        return sp(ctx).getBoolean(K_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean(K_ENABLED, v).apply();
    }

    public static String getAction(Context ctx) {
        String v = sp(ctx).getString(K_ACTION, ACTION_NONE);
        // Older versions had extra MIUI-style actions; treat them as "none".
        if (ACTION_ALIPAY_PAY.equals(v) || ACTION_ALIPAY_BUS.equals(v)
                || ACTION_WECHAT_PAY.equals(v) || ACTION_CUSTOM.equals(v)
                || ACTION_NONE.equals(v)) {
            return v;
        }
        return ACTION_NONE;
    }

    public static void setAction(Context ctx, String v) {
        sp(ctx).edit().putString(K_ACTION, v).apply();
    }

    public static String getCustomUri(Context ctx) {
        return sp(ctx).getString(K_CUSTOM_URI, DEFAULT_CUSTOM_URI);
    }

    public static void setCustomUri(Context ctx, String v) {
        sp(ctx).edit().putString(K_CUSTOM_URI, v == null ? "" : v).apply();
    }

    public static int getWindowMs(Context ctx) {
        int v = sp(ctx).getInt(K_WINDOW_MS, DEFAULT_WINDOW_MS);
        if (v < MIN_WINDOW_MS) v = MIN_WINDOW_MS;
        if (v > MAX_WINDOW_MS) v = MAX_WINDOW_MS;
        return v;
    }

    public static void setWindowMs(Context ctx, int v) {
        if (v < MIN_WINDOW_MS) v = MIN_WINDOW_MS;
        if (v > MAX_WINDOW_MS) v = MAX_WINDOW_MS;
        sp(ctx).edit().putInt(K_WINDOW_MS, v).apply();
    }
}
