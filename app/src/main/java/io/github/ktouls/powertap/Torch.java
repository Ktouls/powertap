package io.github.ktouls.powertap;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Generic torch (手电筒) toggling through CameraManager; CAMERA permission is granted via root. */
final class Torch {
    private static final String TAG = "PowerTap";
    private static boolean sRegistered;
    private static boolean sOn;
    private static String sTorchId;

    private Torch() {}

    static synchronized void init(Context context) {
        if (sRegistered) return;
        final Context app = context.getApplicationContext();
        try {
            final CameraManager cm = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            cm.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override
                public void onTorchModeChanged(String cameraId, boolean enabled) {
                    if (enabled) {
                        sTorchId = cameraId;
                        sOn = true;
                    } else if (cameraId.equals(sTorchId)) {
                        sOn = false;
                    }
                }

                @Override
                public void onTorchModeUnavailable(String cameraId) {
                    if (cameraId.equals(sTorchId)) sOn = false;
                }
            }, new Handler(Looper.getMainLooper()));
            sRegistered = true;
        } catch (Throwable t) {
            Log.w(TAG, "torch callback init failed", t);
        }
    }

    static void toggle(Context context) {
        Context app = context.getApplicationContext();
        init(app);
        if (app.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            RootShell.exec("pm grant " + app.getPackageName() + " android.permission.CAMERA", 6000L);
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
            }
        }
        try {
            CameraManager cm = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                ActionExecutor.toast(app, "无法访问相机服务");
                return;
            }
            String id = pickTorchCamera(cm);
            if (id == null) {
                ActionExecutor.toast(app, "未找到闪光灯");
                return;
            }
            boolean target = !sOn;
            cm.setTorchMode(id, target);
            sTorchId = id;
            Log.i(TAG, "torch -> " + target + " (" + id + ")");
        } catch (Throwable t) {
            Log.e(TAG, "torch toggle failed", t);
            ActionExecutor.toast(app, "手电筒切换失败：" + t.getClass().getSimpleName());
        }
    }

    private static String pickTorchCamera(CameraManager cm) throws Exception {
        for (String id : cm.getCameraIdList()) {
            Boolean hasFlash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (Boolean.TRUE.equals(hasFlash)) return id;
        }
        return null;
    }
}
