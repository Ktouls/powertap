package io.github.ktouls.powertap;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.net.Uri;
import android.provider.Settings;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Main settings screen of PowerTap. */
public class MainActivity extends Activity {
    private static final String[] ACTION_KEYS = {
            Prefs.ACTION_MI_PAY, Prefs.ACTION_CAMERA, Prefs.ACTION_TORCH,
            Prefs.ACTION_ALIPAY_PAY, Prefs.ACTION_ALIPAY_BUS, Prefs.ACTION_WECHAT_PAY,
            Prefs.ACTION_CUSTOM, Prefs.ACTION_NONE
    };
    private static final String[] TRIGGERS = {
            Prefs.TRIGGER_DOUBLE, Prefs.TRIGGER_TRIPLE,
            Prefs.TRIGGER_BACK2, Prefs.TRIGGER_BACK3
    };

    private Switch swEnable;
    private TextView statusRoot;
    private TextView statusA11y;
    private TextView statusShizuku;
    private TextView statusKeepAlive;
    private TextView statusService;
    private TextView tvWindowLabel;
    private TextView tvAbout;
    private View rowKeepAlive;
    private SeekBar seekWindow;
    private Button btnAccessibility;
    private Button btnShizuku;
    private View[] rows;
    private TextView[] rowValues;

    private boolean binding;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            ui.postDelayed(this, 800L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        requestNotificationPermission();
        findViews();
        try {
            String ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            ((TextView) findViewById(R.id.tv_version)).setText(ver);
        } catch (Throwable ignored) {
        }
        initListeners();
        loadPrefs();
        ensureService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadPrefs();
        ensureCameraPermissionIfNeeded();
        ensureService();
        ui.removeCallbacks(statusTick);
        ui.post(statusTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(statusTick);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Starts the takeover service (works in both root and accessibility modes). */
    private void ensureService() {
        if (!Prefs.getEnabled(this)) return;
        PowerTapService.start(this);
    }

    private void findViews() {
        statusRoot = findViewById(R.id.status_root);
        statusA11y = findViewById(R.id.status_a11y);
        statusShizuku = findViewById(R.id.status_shizuku);
        statusService = findViewById(R.id.status_service);
        statusKeepAlive = findViewById(R.id.status_keepalive);
        swEnable = findViewById(R.id.sw_enable);
        tvWindowLabel = findViewById(R.id.tv_window_label);
        seekWindow = findViewById(R.id.seek_window);
        btnAccessibility = findViewById(R.id.btn_accessibility);
        btnShizuku = findViewById(R.id.btn_shizuku);
        tvAbout = findViewById(R.id.tv_about);
        rowKeepAlive = findViewById(R.id.row_keepalive);
        rows = new View[]{
                findViewById(R.id.row_double), findViewById(R.id.row_triple),
                findViewById(R.id.row_back2), findViewById(R.id.row_back3)
        };
        rowValues = new TextView[]{
                findViewById(R.id.row_double_value), findViewById(R.id.row_triple_value),
                findViewById(R.id.row_back2_value), findViewById(R.id.row_back3_value)
        };
    }

    private void initListeners() {
        swEnable.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        swEnable.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{getColor(R.color.accent), getColor(R.color.switch_track_off)}));
        swEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setEnabled(this, isChecked);
            if (isChecked) {
                PowerTapService.start(this);
            } else {
                PowerTapService.stop(this);
            }
            refreshStatus();
        });

        for (int i = 0; i < rows.length; i++) {
            final String trigger = TRIGGERS[i];
            rows[i].setOnClickListener(v -> showActionChooser(trigger));
        }

        findViewById(R.id.tv_project).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.project_url))));
            } catch (Throwable t) {
                toast(getString(R.string.project_url));
            }
        });

        seekWindow.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int ms = Prefs.MIN_WINDOW_MS + progress;
                tvWindowLabel.setText(getString(R.string.interval_value, ms));
                if (!binding) Prefs.setWindowMs(MainActivity.this, ms);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        btnAccessibility.setOnClickListener(v -> {
            if (ShizukuShell.isUsable()) {
                toast("正在通过 Shizuku 开启无障碍服务…");
                new Thread(() -> {
                    AccessibilityEnabler.ensureEnabled(MainActivity.this);
                }, "powertap-a11y-enable").start();
                return;
            }
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Throwable t) {
                toast("无法打开无障碍设置：" + t.getClass().getSimpleName());
            }
        });

        rowKeepAlive.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Throwable t) {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
                } catch (Throwable ignored) {
                }
            }
        });

        btnShizuku.setOnClickListener(v -> {
            if (!ShizukuShell.ping()) {
                toast("Shizuku 未运行");
            } else if (ShizukuShell.isPermissionGranted()) {
                toast("Shizuku 已授权");
            } else {
                ShizukuShell.requestPermission();
            }
        });
    }

    private void loadPrefs() {
        binding = true;
        swEnable.setChecked(Prefs.getEnabled(this));
        int ms = Prefs.getWindowMs(this);
        seekWindow.setProgress(ms - Prefs.MIN_WINDOW_MS);
        tvWindowLabel.setText(getString(R.string.interval_value, ms));
        binding = false;
        refreshRows();
    }

    private void refreshRows() {
        for (int i = 0; i < TRIGGERS.length; i++) {
            rowValues[i].setText(describeAction(TRIGGERS[i]));
        }
    }

    private CharSequence describeAction(String trigger) {
        String a = Prefs.getAction(this, trigger);
        if (Prefs.ACTION_NONE.equals(a)) return getString(R.string.value_none);
        if (Prefs.ACTION_CUSTOM.equals(a)) {
            String uri = Prefs.getCustomUri(this, trigger);
            return uri.isEmpty() ? getString(R.string.action_custom) : uri;
        }
        int res = actionLabelRes(a);
        return res == 0 ? getString(R.string.value_none) : getString(res);
    }

    private static int actionLabelRes(String action) {
        if (Prefs.ACTION_MI_PAY.equals(action)) return R.string.action_mi_pay;
        if (Prefs.ACTION_CAMERA.equals(action)) return R.string.action_camera;
        if (Prefs.ACTION_TORCH.equals(action)) return R.string.action_torch;
        if (Prefs.ACTION_ALIPAY_PAY.equals(action)) return R.string.action_alipay_pay;
        if (Prefs.ACTION_ALIPAY_BUS.equals(action)) return R.string.action_alipay_bus;
        if (Prefs.ACTION_WECHAT_PAY.equals(action)) return R.string.action_wechat_pay;
        if (Prefs.ACTION_CUSTOM.equals(action)) return R.string.action_custom;
        return R.string.action_none;
    }

    private String triggerTitle(String trigger) {
        switch (trigger) {
            case Prefs.TRIGGER_TRIPLE:
                return getString(R.string.trigger_triple);
            case Prefs.TRIGGER_BACK2:
                return getString(R.string.trigger_back2);
            case Prefs.TRIGGER_BACK3:
                return getString(R.string.trigger_back3);
            default:
                return getString(R.string.trigger_double);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void styleDialog(Dialog dlg) {
        Window w = dlg.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(0));
        DisplayMetrics dm = getResources().getDisplayMetrics();
        w.setLayout((int) (dm.widthPixels * 0.86f), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void showActionChooser(final String trigger) {
        final String[] items = new String[]{
                getString(R.string.action_mi_pay),
                getString(R.string.action_camera),
                getString(R.string.action_torch),
                getString(R.string.action_alipay_pay),
                getString(R.string.action_alipay_bus),
                getString(R.string.action_wechat_pay),
                getString(R.string.action_custom),
                getString(R.string.action_none)
        };
        String cur = Prefs.getAction(this, trigger);
        final int[] selected = {ACTION_KEYS.length - 1};
        for (int i = 0; i < ACTION_KEYS.length; i++) {
            if (ACTION_KEYS[i].equals(cur)) {
                selected[0] = i;
                break;
            }
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(R.layout.dialog_action);
        ((TextView) dlg.findViewById(R.id.dlg_title)).setText(triggerTitle(trigger));

        final LinearLayout list = dlg.findViewById(R.id.dlg_options);
        final TextView[] marks = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(12), dp(8), dp(12));
            row.setClickable(true);
            android.util.TypedValue tval = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tval, true);
            row.setBackground(getResources().getDrawable(tval.resourceId, getTheme()));

            TextView mark = new TextView(this);
            mark.setLayoutParams(new LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT));
            mark.setTextSize(16f);
            mark.setTextColor(getColor(R.color.accent));
            row.addView(mark);
            marks[i] = mark;

            TextView label = new TextView(this);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            label.setText(items[i]);
            label.setTextSize(16f);
            label.setTextColor(getColor(R.color.text_primary));
            row.addView(label);

            row.setOnClickListener(v -> {
                selected[0] = idx;
                refreshChecks(marks, selected[0]);
            });
            list.addView(row);
        }
        refreshChecks(marks, selected[0]);

        dlg.findViewById(R.id.dlg_cancel).setOnClickListener(v -> dlg.dismiss());
        dlg.findViewById(R.id.dlg_save).setOnClickListener(v -> {
            int idx = selected[0];
            if (idx < 0 || idx >= ACTION_KEYS.length) idx = ACTION_KEYS.length - 1;
            String key = ACTION_KEYS[idx];
            dlg.dismiss();
            if (Prefs.ACTION_CUSTOM.equals(key)) {
                showCustomDialog(trigger);
            } else {
                Prefs.setAction(this, trigger, key);
                afterPrefsChanged();
            }
        });
        dlg.show();
        styleDialog(dlg);
    }

    private void refreshChecks(TextView[] marks, int selected) {
        for (int i = 0; i < marks.length; i++) {
            marks[i].setText(i == selected ? "\u2713" : "");
        }
    }

    private void showCustomDialog(final String trigger) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(R.layout.dialog_custom);
        ((TextView) dlg.findViewById(R.id.dlg_custom_title))
                .setText(getString(R.string.custom_title, triggerTitle(trigger)));
        final EditText et = dlg.findViewById(R.id.dlg_custom_edit);
        String cur = Prefs.getCustomUri(this, trigger);
        et.setText(cur);
        if (!cur.isEmpty()) et.setSelection(cur.length());
        dlg.findViewById(R.id.dlg_custom_cancel).setOnClickListener(v -> dlg.dismiss());
        dlg.findViewById(R.id.dlg_custom_save).setOnClickListener(v -> {
            String uri = et.getText().toString().trim();
            if (uri.isEmpty()) {
                toast(getString(R.string.custom_empty));
                return;
            }
            Prefs.setAction(this, trigger, Prefs.ACTION_CUSTOM);
            Prefs.setCustomUri(this, trigger, uri);
            dlg.dismiss();
            afterPrefsChanged();
        });
        dlg.show();
        styleDialog(dlg);
    }

    private void afterPrefsChanged() {
        refreshRows();
        ensureCameraPermissionIfNeeded();
        if (Prefs.getEnabled(this)) PowerTapService.start(this);
    }

    private void ensureCameraPermissionIfNeeded() {
        boolean need = false;
        for (String t : TRIGGERS) {
            if (Prefs.ACTION_TORCH.equals(Prefs.getAction(this, t))) {
                need = true;
                break;
            }
        }
        if (need && Build.VERSION.SDK_INT >= 23
                && checkSelfPermission("android.permission.CAMERA") != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.CAMERA"}, 2);
            } catch (Throwable ignored) {
            }
        }
    }

    private void setStatusLine(TextView tv, int labelRes, int valRes, boolean ok) {
        tv.setText(getString(labelRes) + "：" + getString(valRes));
        tv.setTextColor(getColor(ok ? R.color.ok : R.color.text_secondary));
    }

    private void refreshStatus() {
        Boolean g = RootShell.grantedCached();
        if (Boolean.TRUE.equals(g)) setStatusLine(statusRoot, R.string.label_root, R.string.status_root_granted, true);
        else if (Boolean.FALSE.equals(g)) setStatusLine(statusRoot, R.string.label_root, R.string.status_root_denied, false);
        else statusRoot.setText(getString(R.string.label_root) + "：" + getString(R.string.status_root_unknown));

        boolean a11y = PowerKeyAccessibilityService.isConnected();
        setStatusLine(statusA11y, R.string.label_a11y,
                a11y ? R.string.status_a11y_on : R.string.status_a11y_off, a11y);

        boolean szPing = ShizukuShell.ping();
        boolean szOk = ShizukuShell.isPermissionGranted();
        if (!szPing) {
            setStatusLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_none, false);
        } else if (!szOk) {
            setStatusLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_denied, false);
        } else {
            setStatusLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_granted, true);
        }
        btnShizuku.setText(szOk ? R.string.btn_shizuku_granted : R.string.btn_shizuku);
        btnShizuku.setEnabled(!szOk);

        boolean enabled = Prefs.getEnabled(this);
        boolean running = PowerTapService.isHelperRunning();
        if (!enabled) setStatusLine(statusService, R.string.label_service, R.string.status_service_off, false);
        else if (running) setStatusLine(statusService, R.string.label_service, R.string.status_service_running, true);
        else if (a11y) setStatusLine(statusService, R.string.label_service, R.string.status_service_accessibility, true);
        else if (szOk) setStatusLine(statusService, R.string.label_service, R.string.status_service_shizuku, true);
        else if (Boolean.FALSE.equals(g)) setStatusLine(statusService, R.string.label_service, R.string.status_service_need_root, false);
        else setStatusLine(statusService, R.string.label_service, R.string.status_service_waiting, false);

        btnAccessibility.setText(a11y ? R.string.btn_accessibility_on : R.string.btn_accessibility);
        btnAccessibility.setEnabled(!a11y);

        if (enabled) {
            statusKeepAlive.setText(R.string.status_keepalive_on);
            statusKeepAlive.setTextColor(getColor(R.color.ok));
        } else {
            statusKeepAlive.setText(R.string.status_keepalive_off);
            statusKeepAlive.setTextColor(getColor(R.color.text_secondary));
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
