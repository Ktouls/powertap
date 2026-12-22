package io.github.ktouls.powertap;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Executes a configured action.
 *
 * Two modes:
 *  - Root mode: uses root "am start" / "input" (wakes the screen, bypasses background-start limits).
 *  - Non-root mode: starts the Intent directly from the app process; used together with the
 *    AccessibilityService (whose binding exempts the app from background activity start limits
 *    on most systems) and the accelerometer back-tap detector.
 */
public final class ActionExecutor {
    private static final String TAG = "PowerTap";

    public static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";
    public static final String PKG_WECHAT = "com.tencent.mm";
    public static final String PKG_MIPAY = "com.miui.tsmclient";

    private static final String URI_ALIPAY_PAY =
            "alipays://platformapi/startapp?appId=20000056&source=shortcut";
    private static final String URI_ALIPAY_BUS =
            "alipays://platformapi/startapp?appId=20002047&chInfo=xiaomi_wallet_kjzm&scene=busMetro";

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    private ActionExecutor() {}

    public static void executeAsync(final Context context, final String action, final String customUri) {
        EXEC.execute(() -> {
            try {
                execute(context, action, customUri);
            } catch (Throwable t) {
                Log.e(TAG, "action failed", t);
            }
        });
    }

    public static void execute(Context context, String action, String customUri) {
        Context app = context.getApplicationContext();
        if (action == null) action = Prefs.getAction(app);
        if (Prefs.ACTION_NONE.equals(action)) return;
        if (Prefs.ACTION_TORCH.equals(action)) {
            Torch.toggle(app);
            return;
        }

        boolean rootMode = Boolean.TRUE.equals(RootShell.grantedCached());
        if (rootMode) {
            executeRoot(app, action, customUri);
        } else if (ShizukuShell.isUsable()) {
            executeShizuku(app, action, customUri);
        } else {
            executeDirect(app, action, customUri);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Root path
    // ---------------------------------------------------------------------------------------------

    private static void executeRoot(Context app, String action, String customUri) {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
        boolean interactive = pm != null && pm.isInteractive();
        if (!interactive) {
            RootShell.exec("input keyevent 224", 5000L); // KEYCODE_WAKEUP
            sleep(350);
        }
        if (km != null && km.isKeyguardLocked()) {
            RootShell.exec("wm dismiss-keyguard", 5000L);
            sleep(200);
        }
        String cmd = buildCommand(app, action, customUri);
        if (cmd == null) return;
        String out = RootShell.exec(cmd, 10000L);
        Log.i(TAG, "run: " + cmd + (out.isEmpty() ? "" : " => " + out.replace('\n', ' ')));
    }

    /** Shizuku mode: same shell commands as root mode, but executed with adb-shell privileges. */
    private static void executeShizuku(Context app, String action, String customUri) {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
        boolean interactive = pm != null && pm.isInteractive();
        if (!interactive) {
            ShizukuShell.exec("input keyevent 224", 5000L);
            sleep(350);
        }
        if (km != null && km.isKeyguardLocked()) {
            ShizukuShell.exec("wm dismiss-keyguard", 5000L);
            sleep(200);
        }
        String cmd = buildCommand(app, action, customUri);
        if (cmd == null) return;
        String out = ShizukuShell.exec(cmd, 10000L);
        Log.i(TAG, "shizuku run: " + cmd + (out.isEmpty() ? "" : " => " + out.replace('\n', ' ')));
    }

    /** Transit / door-card action: Mi Wallet when present, otherwise Alipay transit code. */
    private static String buildTransitRootCommand(Context app) {
        if (installed(app, PKG_MIPAY)) {
            return "am start -a com.miui.intent.action.DOUBLE_CLICK -p " + PKG_MIPAY
                    + " --ez StartActivityWhenLocked true --es event_source double_click_power";
        }
        if (installed(app, PKG_ALIPAY)) {
            return "am start -a android.intent.action.VIEW -p " + PKG_ALIPAY
                    + " -d " + RootShell.quote(URI_ALIPAY_BUS);
        }
        toast(app, "未找到可用的公交 / 门卡 / 钱包应用");
        return null;
    }

    private static String buildCommand(Context app, String action, String customUri) {
        switch (action) {
            case Prefs.ACTION_CAMERA:
                return "am start -a android.media.action.STILL_IMAGE_CAMERA";
            case Prefs.ACTION_MI_PAY: {
                String c = buildTransitRootCommand(app);
                return c;
            }
            case Prefs.ACTION_ALIPAY_PAY:
                if (!installed(app, PKG_ALIPAY)) {
                    toast(app, "未安装支付宝");
                    return null;
                }
                return "am start -a android.intent.action.VIEW"
                        + " -n " + PKG_ALIPAY + "/com.eg.android.AlipayGphone.FastStartActivity"
                        + " -d " + RootShell.quote(URI_ALIPAY_PAY);
            case Prefs.ACTION_ALIPAY_BUS:
                if (!installed(app, PKG_ALIPAY)) {
                    toast(app, "未安装支付宝");
                    return null;
                }
                return "am start -a android.intent.action.VIEW -p " + PKG_ALIPAY
                        + " -d " + RootShell.quote(URI_ALIPAY_BUS);
            case Prefs.ACTION_WECHAT_PAY:
                if (!installed(app, PKG_WECHAT)) {
                    toast(app, "未安装微信");
                    return null;
                }
                return "am start -a android.intent.action.VIEW"
                        + " -n " + PKG_WECHAT + "/com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"
                        + " --ei key_entry_scene 2";
            case Prefs.ACTION_CUSTOM: {
                String v = customUri == null ? "" : customUri.trim();
                if (v.isEmpty()) {
                    toast(app, "自定义动作未填写");
                    return null;
                }
                if (v.contains("://")) {
                    return "am start -a android.intent.action.VIEW -d " + RootShell.quote(v);
                }
                Intent li = app.getPackageManager().getLaunchIntentForPackage(v);
                if (li == null || li.getComponent() == null) {
                    toast(app, "未找到可启动的应用：" + v);
                    return null;
                }
                return "am start -n " + li.getComponent().flattenToShortString();
            }
            default:
                return null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Non-root path (AccessibilityService / back tap)
    // ---------------------------------------------------------------------------------------------

    private static void executeDirect(Context app, String action, String customUri) {
        Intent intent = buildIntent(app, action, customUri);
        if (intent == null) return;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            app.startActivity(intent);
            Log.i(TAG, "startActivity: " + intent);
        } catch (Throwable t) {
            Log.e(TAG, "startActivity failed", t);
            toast(app, "无法启动：" + t.getClass().getSimpleName());
        }
    }

    private static Intent buildIntent(Context app, String action, String customUri) {
        switch (action) {
            case Prefs.ACTION_CAMERA:
                return new Intent("android.media.action.STILL_IMAGE_CAMERA");
            case Prefs.ACTION_MI_PAY:
                if (installed(app, PKG_MIPAY)) {
                    return new Intent("com.miui.intent.action.DOUBLE_CLICK")
                            .setPackage(PKG_MIPAY)
                            .putExtra("StartActivityWhenLocked", true)
                            .putExtra("event_source", "double_click_power");
                }
                if (installed(app, PKG_ALIPAY)) {
                    return new Intent(Intent.ACTION_VIEW)
                            .setPackage(PKG_ALIPAY)
                            .setData(Uri.parse(URI_ALIPAY_BUS));
                }
                toast(app, "未找到可用的公交 / 门卡 / 钱包应用");
                return null;
            case Prefs.ACTION_ALIPAY_PAY:
                if (!installed(app, PKG_ALIPAY)) {
                    toast(app, "未安装支付宝");
                    return null;
                }
                return new Intent(Intent.ACTION_VIEW)
                        .setComponent(new ComponentName(PKG_ALIPAY, "com.eg.android.AlipayGphone.FastStartActivity"))
                        .setData(Uri.parse(URI_ALIPAY_PAY));
            case Prefs.ACTION_ALIPAY_BUS:
                if (!installed(app, PKG_ALIPAY)) {
                    toast(app, "未安装支付宝");
                    return null;
                }
                return new Intent(Intent.ACTION_VIEW)
                        .setPackage(PKG_ALIPAY)
                        .setData(Uri.parse(URI_ALIPAY_BUS));
            case Prefs.ACTION_WECHAT_PAY:
                if (!installed(app, PKG_WECHAT)) {
                    toast(app, "未安装微信");
                    return null;
                }
                return new Intent(Intent.ACTION_VIEW)
                        .setComponent(new ComponentName(PKG_WECHAT,
                                "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"))
                        .putExtra("key_entry_scene", 2);
            case Prefs.ACTION_CUSTOM: {
                String v = customUri == null ? "" : customUri.trim();
                if (v.isEmpty()) {
                    toast(app, "自定义动作未填写");
                    return null;
                }
                if (v.contains("://")) {
                    return new Intent(Intent.ACTION_VIEW, Uri.parse(v));
                }
                Intent li = app.getPackageManager().getLaunchIntentForPackage(v);
                if (li == null) {
                    toast(app, "未找到可启动的应用：" + v);
                    return null;
                }
                return li;
            }
            default:
                return null;
        }
    }

    private static boolean installed(Context app, String pkg) {
        try {
            app.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    public static void toast(Context ctx, final String msg) {
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
            }
        });
    }
}
