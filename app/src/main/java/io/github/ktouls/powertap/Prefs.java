package io.github.ktouls.powertap;

import android.content.Context;
import android.content.SharedPreferences;

/** SharedPreferences wrapper for all settings of PowerTap. */
public final class Prefs {
    private static final String FILE = "powertap";

    private static final String K_ENABLED = "enabled";
    private static final String K_WINDOW_MS = "double_window_ms";

    public static final String ACTION_MI_PAY = "mi_pay";
    public static final String ACTION_CAMERA = "camera";
    public static final String ACTION_TORCH = "torch";
    public static final String ACTION_ALIPAY_PAY = "alipay_pay";
    public static final String ACTION_ALIPAY_BUS = "alipay_bus";
    public static final String ACTION_WECHAT_PAY = "wechat_pay";
    public static final String ACTION_CUSTOM = "custom";
    public static final String ACTION_NONE = "none";

    /** Triggers that can each have their own action. */
    public static final String TRIGGER_DOUBLE = "double";   // double press power key (legacy keys: action / custom_uri)
    public static final String TRIGGER_TRIPLE = "triple";   // triple press power key
    public static final String TRIGGER_BACK2 = "back2";     // double tap on the back
    public static final String TRIGGER_BACK3 = "back3";     // triple tap on the back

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

    private static String actionKey(String trigger) {
        return TRIGGER_DOUBLE.equals(trigger) ? "action" : "action_" + trigger;
    }

    private static String uriKey(String trigger) {
        return TRIGGER_DOUBLE.equals(trigger) ? "custom_uri" : "custom_uri_" + trigger;
    }

    private static boolean isKnownAction(String v) {
        return ACTION_MI_PAY.equals(v) || ACTION_CAMERA.equals(v) || ACTION_TORCH.equals(v)
                || ACTION_ALIPAY_PAY.equals(v) || ACTION_ALIPAY_BUS.equals(v)
                || ACTION_WECHAT_PAY.equals(v) || ACTION_CUSTOM.equals(v)
                || ACTION_NONE.equals(v);
    }

    public static String getAction(Context ctx, String trigger) {
        String v = sp(ctx).getString(actionKey(trigger), ACTION_NONE);
        return isKnownAction(v) ? v : ACTION_NONE;
    }

    public static void setAction(Context ctx, String trigger, String v) {
        sp(ctx).edit().putString(actionKey(trigger), isKnownAction(v) ? v : ACTION_NONE).apply();
    }

    public static String getCustomUri(Context ctx, String trigger) {
        return sp(ctx).getString(uriKey(trigger), "");
    }

    public static void setCustomUri(Context ctx, String trigger, String v) {
        sp(ctx).edit().putString(uriKey(trigger), v == null ? "" : v).apply();
    }

    /** Backwards-compatible helpers for the double-press trigger. */
    public static String getAction(Context ctx) {
        return getAction(ctx, TRIGGER_DOUBLE);
    }

    public static String getCustomUri(Context ctx) {
        return getCustomUri(ctx, TRIGGER_DOUBLE);
    }
}
