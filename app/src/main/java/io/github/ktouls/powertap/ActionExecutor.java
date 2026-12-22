package io.github.ktouls.powertap;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Executes the configured double-press action.
 *
 * Everything that needs a privileged context (starting activities from background,
 * waking the screen, dismissing an insecure keyguard) is done through root "am" / "input".
 */
public final class ActionExecutor {
    private static final String TAG = "PowerTap";

    public static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";
    public static final String PKG_WECHAT = "com.tencent.mm";
    public static final String PKG_MIPAY = "com.miui.tsmclient";

    // Deep links / components taken from MIUI's own ShortCutActionsUtils implementation.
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

        // Make sure the screen is on, and try to get past an insecure keyguard.
        boolean camera = Prefs.ACTION_CAMERA.equals(action);
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
        boolean interactive = pm != null && pm.isInteractive();
        if (!interactive) {
            RootShell.exec("input keyevent 224", 5000L); // KEYCODE_WAKEUP
            sleep(350);
        }
        if (!camera && km != null && km.isKeyguardLocked()) {
            RootShell.exec("wm dismiss-keyguard", 5000L);
            sleep(200);
        }

        String cmd = buildCommand(app, action, customUri);
        if (cmd == null) return;
        String out = RootShell.exec(cmd, 10000L);
        Log.i(TAG, "run: " + cmd + (out.isEmpty() ? "" : " => " + out.replace('\n', ' ')));
    }

    private static String buildCommand(Context app, String action, String customUri) {
        switch (action) {
            case Prefs.ACTION_CAMERA:
                return "am start -a android.media.action.STILL_IMAGE_CAMERA"
                        + " --ez ShowCameraWhenLocked true"
                        + " --ez StartActivityWhenLocked true"
                        + " --es com.android.systemui.camera_launch_source power_double_tap";
            case Prefs.ACTION_MI_PAY:
                if (!installed(app, PKG_MIPAY)) {
                    toast(app, "未安装小米钱包（公交 / Mi Pay / 门卡）");
                    return null;
                }
                return "am start -a com.miui.intent.action.DOUBLE_CLICK -p " + PKG_MIPAY
                        + " --ez StartActivityWhenLocked true --es event_source double_click_power";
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
                // Plain package name: launch its launcher activity.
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
