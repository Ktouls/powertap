package io.github.ktouls.powertap;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Main settings screen of PowerTap. */
public class MainActivity extends Activity {
    private static final int[] RADIO_IDS = {
            R.id.rb_mi_pay, R.id.rb_camera, R.id.rb_torch, R.id.rb_alipay_pay,
            R.id.rb_alipay_bus, R.id.rb_wechat_pay, R.id.rb_custom, R.id.rb_none
    };
    private static final String[] ACTION_KEYS = {
            Prefs.ACTION_MI_PAY, Prefs.ACTION_CAMERA, Prefs.ACTION_TORCH, Prefs.ACTION_ALIPAY_PAY,
            Prefs.ACTION_ALIPAY_BUS, Prefs.ACTION_WECHAT_PAY, Prefs.ACTION_CUSTOM, Prefs.ACTION_NONE
    };

    private Switch swEnable;
    private RadioGroup rgAction;
    private EditText etCustom;
    private TextView tvFillLike;
    private TextView tvWindowLabel;
    private TextView statusRoot;
    private TextView statusService;
    private SeekBar seekWindow;
    private Button btnTest;
    private Button btnRoot;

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
        Torch.init(this);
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
        if (etCustom != null) Prefs.setCustomUri(this, etCustom.getText().toString().trim());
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
        rgAction = findViewById(R.id.rg_action);
        etCustom = findViewById(R.id.et_custom);
        tvFillLike = findViewById(R.id.tv_fill_like);
        tvWindowLabel = findViewById(R.id.tv_window_label);
        seekWindow = findViewById(R.id.seek_window);
        btnTest = findViewById(R.id.btn_test);
        btnRoot = findViewById(R.id.btn_root);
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

        rgAction.setOnCheckedChangeListener((group, checkedId) -> {
            if (binding) return;
            String action = actionForRadio(checkedId);
            if (action == null) return;
            Prefs.setAction(this, action);
            updateCustomVisibility(action);
        });

        etCustom.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (binding) return;
                Prefs.setCustomUri(MainActivity.this, s.toString().trim());
            }
        });

        tvFillLike.setOnClickListener(v -> {
            binding = true;
            etCustom.setText(Prefs.DEFAULT_CUSTOM_URI);
            rgAction.check(R.id.rb_custom);
            binding = false;
            Prefs.setAction(this, Prefs.ACTION_CUSTOM);
            Prefs.setCustomUri(this, Prefs.DEFAULT_CUSTOM_URI);
            updateCustomVisibility(Prefs.ACTION_CUSTOM);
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

        btnTest.setOnClickListener(v -> {
            String action = Prefs.getAction(this);
            String custom = etCustom.getText().toString().trim();
            if (!Prefs.ACTION_TORCH.equals(action) && Boolean.FALSE.equals(RootShell.grantedCached())) {
                toast("需要 Root 权限才能执行动作");
                return;
            }
            ActionExecutor.executeAsync(this, action, custom);
            toast("已触发测试");
        });

        btnRoot.setOnClickListener(v -> requestRoot());
    }

    private void loadPrefs() {
        binding = true;
        swEnable.setChecked(Prefs.getEnabled(this));
        String action = Prefs.getAction(this);
        rgAction.check(radioForAction(action));
        etCustom.setText(Prefs.getCustomUri(this));
        int ms = Prefs.getWindowMs(this);
        seekWindow.setProgress(ms - Prefs.MIN_WINDOW_MS);
        tvWindowLabel.setText(getString(R.string.interval_value, ms));
        updateCustomVisibility(action);
        binding = false;
    }

    private static int radioForAction(String action) {
        for (int i = 0; i < ACTION_KEYS.length; i++) {
            if (ACTION_KEYS[i].equals(action)) return RADIO_IDS[i];
        }
        return R.id.rb_custom;
    }

    private static String actionForRadio(int radioId) {
        for (int i = 0; i < RADIO_IDS.length; i++) {
            if (RADIO_IDS[i] == radioId) return ACTION_KEYS[i];
        }
        return null;
    }

    private void updateCustomVisibility(String action) {
        boolean custom = Prefs.ACTION_CUSTOM.equals(action);
        int vis = custom ? View.VISIBLE : View.GONE;
        etCustom.setVisibility(vis);
        tvFillLike.setVisibility(vis);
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
