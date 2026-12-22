package io.github.ktouls.powertap;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Main settings screen of PowerTap. */
public class MainActivity extends Activity {
    private static final String[] ACTION_KEYS = {
            Prefs.ACTION_ALIPAY_PAY, Prefs.ACTION_ALIPAY_BUS, Prefs.ACTION_WECHAT_PAY,
            Prefs.ACTION_CUSTOM, Prefs.ACTION_NONE
    };
    private static final String[] TRIGGERS = {
            Prefs.TRIGGER_DOUBLE, Prefs.TRIGGER_TRIPLE,
            Prefs.TRIGGER_BACK2, Prefs.TRIGGER_BACK3
    };

    private Switch swEnable;
    private TextView statusRoot;
    private TextView statusService;
    private TextView tvWindowLabel;
    private SeekBar seekWindow;
    private Button btnRoot;
    private View[] rows;
    private TextView[] rowValues;

    private boolean binding;
    private boolean rootBusy;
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
        findViews();
        initListeners();
        loadPrefs();
        ensureService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadPrefs();
        ensureService();
        ui.removeCallbacks(statusTick);
        ui.post(statusTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(statusTick);
    }

    /** Starts the takeover service unless the user already denied root in this process. */
    private void ensureService() {
        if (!Prefs.getEnabled(this)) return;
        if (Boolean.FALSE.equals(RootShell.grantedCached())) return;
        PowerTapService.start(this);
    }

    private void findViews() {
        statusRoot = findViewById(R.id.status_root);
        statusService = findViewById(R.id.status_service);
        swEnable = findViewById(R.id.sw_enable);
        tvWindowLabel = findViewById(R.id.tv_window_label);
        seekWindow = findViewById(R.id.seek_window);
        btnRoot = findViewById(R.id.btn_root);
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
        swEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (binding) return;
            Prefs.setEnabled(this, isChecked);
            if (isChecked) {
                if (Boolean.FALSE.equals(RootShell.grantedCached())) {
                    toast("请先授予 Root 权限");
                } else {
                    PowerTapService.start(this);
                }
            } else {
                PowerTapService.stop(this);
            }
            refreshStatus();
        });

        for (int i = 0; i < rows.length; i++) {
            final String trigger = TRIGGERS[i];
            rows[i].setOnClickListener(v -> showActionChooser(trigger));
        }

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

        btnRoot.setOnClickListener(v -> requestRoot());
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

    private void showActionChooser(final String trigger) {
        final String[] items = new String[]{
                getString(R.string.action_alipay_pay),
                getString(R.string.action_alipay_bus),
                getString(R.string.action_wechat_pay),
                getString(R.string.action_custom),
                getString(R.string.action_none)
        };
        String cur = Prefs.getAction(this, trigger);
        int checked = ACTION_KEYS.length - 1;
        for (int i = 0; i < ACTION_KEYS.length; i++) {
            if (ACTION_KEYS[i].equals(cur)) {
                checked = i;
                break;
            }
        }
        final int[] selected = {checked};
        new AlertDialog.Builder(this)
                .setTitle(triggerTitle(trigger))
                .setSingleChoiceItems(items, checked, (dialog, which) -> selected[0] = which)
                .setPositiveButton(R.string.dialog_save, (dialog, which) -> {
                    String key = ACTION_KEYS[selected[0]];
                    if (Prefs.ACTION_CUSTOM.equals(key)) {
                        showCustomDialog(trigger);
                    } else {
                        Prefs.setAction(this, trigger, key);
                        afterPrefsChanged();
                    }
                })
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
    }

    private void showCustomDialog(final String trigger) {
        final EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        et.setHint(R.string.custom_hint);
        String cur = Prefs.getCustomUri(this, trigger);
        et.setText(cur);
        if (!cur.isEmpty()) et.setSelection(cur.length());
        int pad = Math.round(16f * getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(et);

        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_title, triggerTitle(trigger)))
                .setView(box)
                .setPositiveButton(R.string.dialog_save, (dialog, which) -> {
                    String v = et.getText().toString().trim();
                    if (v.isEmpty()) {
                        toast(getString(R.string.custom_empty));
                        return;
                    }
                    Prefs.setAction(this, trigger, Prefs.ACTION_CUSTOM);
                    Prefs.setCustomUri(this, trigger, v);
                    afterPrefsChanged();
                })
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
    }

    private void afterPrefsChanged() {
        refreshRows();
        if (Prefs.getEnabled(this)) PowerTapService.start(this);
    }

    private void refreshStatus() {
        Boolean g = RootShell.grantedCached();
        if (Boolean.TRUE.equals(g)) statusRoot.setText(R.string.status_root_granted);
        else if (Boolean.FALSE.equals(g)) statusRoot.setText(R.string.status_root_denied);
        else statusRoot.setText(R.string.status_root_unknown);

        boolean enabled = Prefs.getEnabled(this);
        boolean running = PowerTapService.isHelperRunning();
        if (!enabled) statusService.setText(R.string.status_service_off);
        else if (running) statusService.setText(R.string.status_service_running);
        else if (Boolean.FALSE.equals(g)) statusService.setText(R.string.status_service_need_root);
        else statusService.setText(R.string.status_service_waiting);

        btnRoot.setEnabled(!rootBusy && !Boolean.TRUE.equals(g));
    }

    private void requestRoot() {
        if (rootBusy || Boolean.TRUE.equals(RootShell.grantedCached())) return;
        rootBusy = true;
        btnRoot.setEnabled(false);
        btnRoot.setText(R.string.btn_root_busy);
        new Thread(() -> {
            boolean ok = RootShell.requestRoot(30000L);
            if (ok) RootShell.setupPermissions(MainActivity.this);
            runOnUiThread(() -> {
                rootBusy = false;
                btnRoot.setText(R.string.btn_request_root);
                refreshStatus();
                if (ok) {
                    toast("Root 已授权");
                    if (Prefs.getEnabled(MainActivity.this)) PowerTapService.start(MainActivity.this);
                } else {
                    toast("未获得 Root 权限");
                }
            });
        }, "powertap-root-request").start();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
