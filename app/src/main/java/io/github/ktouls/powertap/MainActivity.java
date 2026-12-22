package io.github.ktouls.powertap;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;

/**
 * Settings screen. The UI is built programmatically with the same helper styles as the
 * Doubao module's "关于 / 自定义词库" card (Ui.java, ported from DictUi.java):
 * 16dp round cards (20/14 padding), 16sp title / 13sp sub / 11sp hint, #EEF0FF pills with
 * #4D6DF6 text, JdhSwitch hand-drawn switch, 20dp round dialogs with blue bold OK button.
 */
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

    private Ui.JdhSwitch swEnable;
    private TextView statusRoot;
    private TextView statusA11y;
    private TextView statusShizuku;
    private TextView statusService;
    private TextView statusKeepAlive;
    private TextView tvWindowLabel;
    private SeekBar seekWindow;
    private TextView btnAccessibility;
    private TextView btnShizuku;
    private final View[] rows = new View[4];
    private final TextView[] rowValues = new TextView[4];

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            ui.postDelayed(this, 800L);
        }
    };

    private float d;
    private boolean dark;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        d = Ui.dp(this);
        dark = Ui.isDark(this);
        requestNotificationPermission();
        buildUi();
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

    private void ensureService() {
        if (!Prefs.getEnabled(this)) return;
        PowerTapService.start(this);
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lpMt(int w, int h, float topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topDp);
        return p;
    }

    // ================= programmatic page (DictUi style) =================

    private void buildUi() {
        int bg = dark ? 0xFF121212 : 0xFFF5F5F5;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(bg);
        sv.setFillViewport(true);
        sv.setFitsSystemWindows(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(28));
        sv.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- top bar: ‹ 快捷手势
        FrameLayout top = new FrameLayout(this);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        back.setTextColor(Ui.textPrimary(dark));
        back.setPadding(dp(6), 0, dp(6), 0);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL);
        top.addView(back, blp);
        TextView pageTitle = new TextView(this);
        pageTitle.setText(R.string.page_title);
        pageTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        pageTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pageTitle.setTextColor(Ui.textPrimary(dark));
        top.addView(pageTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        // ---- hero: icon + version
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(64), dp(64));
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        ilp.topMargin = dp(6);
        root.addView(icon, ilp);
        TextView ver = Ui.sub(this, "");
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        ver.setGravity(Gravity.CENTER_HORIZONTAL);
        try {
            ver.setText(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Throwable ignored) {
        }
        root.addView(ver, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 6));

        // ---- card: 启用电源键接管 + JdhSwitch
        LinearLayout enableCard = Ui.card(this);
        LinearLayout enableRow = new LinearLayout(this);
        enableRow.setOrientation(LinearLayout.HORIZONTAL);
        enableRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout enableText = new LinearLayout(this);
        enableText.setOrientation(LinearLayout.VERTICAL);
        enableText.addView(Ui.title(this, getString(R.string.switch_enable)));
        enableText.addView(Ui.sub(this, getString(R.string.switch_enable_desc)), lpMt(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
        enableRow.addView(enableText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        swEnable = Ui.makeToggleSwitch(this, Prefs.getEnabled(this), checked -> {
            Prefs.setEnabled(this, checked);
            if (checked) PowerTapService.start(this);
            else PowerTapService.stop(this);
            refreshStatus();
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swlp.leftMargin = dp(12);
        enableRow.addView(swEnable, swlp);
        enableCard.addView(enableRow);
        root.addView(enableCard, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        // ---- card: 当前状态
        LinearLayout statusCard = Ui.card(this);
        LinearLayout statHead = new LinearLayout(this);
        statHead.setOrientation(LinearLayout.HORIZONTAL);
        statHead.addView(Ui.title(this, getString(R.string.caption_status)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusKeepAlive = Ui.sub(this, getString(R.string.status_keepalive_off));
        statusKeepAlive.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statHead.addView(statusKeepAlive, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        statusCard.addView(statHead);

        statusRoot = Ui.sub(this, "");
        statusA11y = Ui.sub(this, "");
        statusShizuku = Ui.sub(this, "");
        statusService = Ui.sub(this, "");
        statusCard.addView(statusRoot, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 6));
        statusCard.addView(statusA11y, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        statusCard.addView(statusShizuku, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        statusCard.addView(statusService, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        TextView keepLink = Ui.makeAction(this, getString(R.string.keepalive_link));
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.topMargin = dp(8);
        statusCard.addView(keepLink, klp);
        keepLink.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
                } catch (Throwable ignored) {
                }
            }
        });
        root.addView(statusCard, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ---- card: 手势动作
        LinearLayout actionCard = Ui.card(this);
        actionCard.addView(Ui.title(this, getString(R.string.caption_action)));
        actionCard.addView(Ui.hint(this, getString(R.string.section_action_desc)),
                lpMt(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        for (int i = 0; i < TRIGGERS.length; i++) {
            final String trigger = TRIGGERS[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), 0, dp(11));
            row.setBackground(gSelector());
            row.setClickable(true);

            TextView name = new TextView(this);
            name.setText(triggerTitle(trigger));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTextColor(Ui.textPrimary(dark));
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView value = Ui.sub(this, "");
            value.setSingleLine(true);
            value.setEllipsize(android.text.TextUtils.TruncateAt.END);
            value.setMaxWidth(dp(180));
            rowValues[i] = value;
            row.addView(value, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView chev = new TextView(this);
            chev.setText("›");
            chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            chev.setTextColor(Ui.textHint(dark));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(6);
            row.addView(chev, clp);

            row.setOnClickListener(v -> showActionChooser(trigger));
            rows[i] = row;
            actionCard.addView(row, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        }
        actionCard.addView(Ui.hint(this, getString(R.string.hint_backtap)), lpMt(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        root.addView(actionCard, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ---- card: 连按判定间隔
        LinearLayout intCard = Ui.card(this);
        LinearLayout intHead = new LinearLayout(this);
        intHead.setOrientation(LinearLayout.HORIZONTAL);
        intHead.setGravity(Gravity.CENTER_VERTICAL);
        intHead.addView(Ui.title(this, getString(R.string.caption_interval)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvWindowLabel = Ui.sub(this, "");
        intHead.addView(tvWindowLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        intCard.addView(intHead);

        SeekBar seek = new SeekBar(this);
        seek.setMax(Prefs.MAX_WINDOW_MS - Prefs.MIN_WINDOW_MS);
        seek.setProgressTintList(ColorStateList.valueOf(Ui.accent(dark)));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.accent(dark)));
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekLp.topMargin = dp(4);
        intCard.addView(seek, seekLp);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int ms = Prefs.MIN_WINDOW_MS + progress;
                tvWindowLabel.setText(getString(R.string.interval_value, ms));
                if (fromUser) Prefs.setWindowMs(MainActivity.this, ms);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        seekWindow = seek;
        intCard.addView(Ui.hint(this, getString(R.string.interval_desc)), lpMt(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        root.addView(intCard, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ---- card: 无障碍 / Shizuku pills (makeAction style)
        LinearLayout pillCard = Ui.card(this);
        pillCard.addView(Ui.title(this, getString(R.string.section_perms)));
        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        btnAccessibility = Ui.makeAction(this, getString(R.string.btn_accessibility));
        btnShizuku = Ui.makeAction(this, getString(R.string.btn_shizuku));
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p1.rightMargin = dp(6);
        pillRow.addView(btnAccessibility, p1);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p2.leftMargin = dp(6);
        pillRow.addView(btnShizuku, p2);
        pillCard.addView(pillRow, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        pillCard.addView(Ui.hint(this, getString(R.string.how_desc)), lpMt(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        btnAccessibility.setOnClickListener(v -> {
            if (ShizukuShell.isUsable()) {
                toast("正在通过 Shizuku 开启无障碍服务…");
                new Thread(() -> AccessibilityEnabler.ensureEnabled(MainActivity.this),
                        "powertap-a11y-enable").start();
                return;
            }
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Throwable t) {
                toast("无法打开无障碍设置：" + t.getClass().getSimpleName());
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
        root.addView(pillCard, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        // ---- footer (like Doubao module footer lines)
        TextView footer = Ui.hint(this, getString(R.string.footer_credits));
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(footer, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 18));
        TextView year = Ui.hint(this, getString(R.string.footer_year));
        year.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(year, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        TextView project = Ui.hint(this, getString(R.string.project_link));
        project.setGravity(Gravity.CENTER_HORIZONTAL);
        project.setTextColor(Ui.accent(dark));
        project.setPadding(dp(6), dp(6), dp(6), dp(6));
        project.setClickable(true);
        project.setBackground(gSelector());
        project.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.project_url))));
            } catch (Throwable t) {
                toast(getString(R.string.project_url));
            }
        });
        root.addView(project, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 4));

        setContentView(sv);
    }

    private android.graphics.drawable.Drawable gSelector() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return getResources().getDrawable(tv.resourceId, getTheme());
    }

    // ================= prefs / state =================

    private void loadPrefs() {
        swEnable.setChecked(Prefs.getEnabled(this));
        int ms = Prefs.getWindowMs(this);
        seekWindow.setProgress(ms - Prefs.MIN_WINDOW_MS);
        tvWindowLabel.setText(getString(R.string.interval_value, ms));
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

    // ================= dialogs (DictUi dialog style) =================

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

        FrameLayout[] ro = new FrameLayout[1];
        LinearLayout card = Ui.dialogCard(this, ro);
        card.addView(Ui.dialogTitle(this, triggerTitle(trigger)));

        final TextView[] marks = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            row.setBackground(gSelector());
            row.setClickable(true);

            TextView mark = new TextView(this);
            mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            mark.setTextColor(Ui.accent(dark));
            row.addView(mark, new LinearLayout.LayoutParams(dp(24),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            marks[i] = mark;

            TextView label = new TextView(this);
            label.setText(items[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            label.setTextColor(Ui.textPrimary(dark));
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(v -> {
                selected[0] = idx;
                refreshChecks(marks, selected[0]);
            });
            card.addView(row, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, i == 0 ? 6 : 0));
        }
        refreshChecks(marks, selected[0]);

        final android.app.Dialog[] holder = new android.app.Dialog[1];
        TextView cancel = Ui.dialogButton(this, getString(R.string.dialog_cancel),
                Ui.textSecondary(dark), false);
        TextView ok = Ui.dialogButton(this, getString(R.string.dialog_save),
                Ui.accent(dark), true);
        cancel.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        ok.setOnClickListener(v -> {
            int idx = selected[0];
            if (idx < 0 || idx >= ACTION_KEYS.length) idx = ACTION_KEYS.length - 1;
            String key = ACTION_KEYS[idx];
            if (holder[0] != null) holder[0].dismiss();
            if (Prefs.ACTION_CUSTOM.equals(key)) {
                showCustomDialog(trigger);
            } else {
                Prefs.setAction(this, trigger, key);
                afterPrefsChanged();
            }
        });
        Ui.addButtonsRow(this, card, cancel, ok);
        android.app.Dialog dialog = Ui.makeDialog(this, ro[0]);
        holder[0] = dialog;
        Ui.showDialogSized(dialog);
    }

    private void refreshChecks(TextView[] marks, int selected) {
        for (int i = 0; i < marks.length; i++) {
            marks[i].setText(i == selected ? "✓" : "");
        }
    }

    private void showCustomDialog(final String trigger) {
        FrameLayout[] ro = new FrameLayout[1];
        LinearLayout card = Ui.dialogCard(this, ro);
        card.addView(Ui.dialogTitle(this, getString(R.string.custom_title, triggerTitle(trigger))));
        card.addView(Ui.dialogBody(this, getString(R.string.custom_hint)));

        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        et.setSingleLine(true);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        et.setTextColor(Ui.textPrimary(dark));
        et.setHintTextColor(Ui.textHint(dark));
        et.setHint(R.string.custom_hint);
        et.setBackground(Ui.roundBg(dark ? 0xFF2C2C2E : 0xFFF5F5F5, 14f, d));
        int ep = dp(12);
        et.setPadding(ep, ep, ep, ep);
        String cur = Prefs.getCustomUri(this, trigger);
        et.setText(cur);
        if (!cur.isEmpty()) et.setSelection(cur.length());
        card.addView(et, lpMt(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        final android.app.Dialog[] holder = new android.app.Dialog[1];
        TextView cancel = Ui.dialogButton(this, getString(R.string.dialog_cancel),
                Ui.textSecondary(dark), false);
        TextView save = Ui.dialogButton(this, getString(R.string.dialog_save),
                Ui.accent(dark), true);
        cancel.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        save.setOnClickListener(v -> {
            String uri = et.getText().toString().trim();
            if (uri.isEmpty()) {
                toast(getString(R.string.custom_empty));
                return;
            }
            Prefs.setAction(this, trigger, Prefs.ACTION_CUSTOM);
            Prefs.setCustomUri(this, trigger, uri);
            if (holder[0] != null) holder[0].dismiss();
            afterPrefsChanged();
        });
        Ui.addButtonsRow(this, card, cancel, save);
        android.app.Dialog dialog = Ui.makeDialog(this, ro[0]);
        holder[0] = dialog;
        Ui.showDialogSized(dialog);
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

    // ================= status =================

    private void setLine(TextView tv, int labelRes, int valRes, boolean ok) {
        tv.setText(getString(labelRes) + "：" + getString(valRes));
        tv.setTextColor(ok ? (dark ? 0xFF3DD68C : 0xFF23A55A) : Ui.textSecondary(dark));
    }

    private void refreshStatus() {
        Boolean g = RootShell.grantedCached();
        if (Boolean.TRUE.equals(g)) setLine(statusRoot, R.string.label_root, R.string.status_root_granted, true);
        else if (Boolean.FALSE.equals(g)) setLine(statusRoot, R.string.label_root, R.string.status_root_denied, false);
        else statusRoot.setText(getString(R.string.label_root) + "：" + getString(R.string.status_root_unknown));

        boolean a11y = PowerKeyAccessibilityService.isConnected();
        setLine(statusA11y, R.string.label_a11y,
                a11y ? R.string.status_a11y_on : R.string.status_a11y_off, a11y);

        boolean szPing = ShizukuShell.ping();
        boolean szOk = ShizukuShell.isPermissionGranted();
        if (!szPing) setLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_none, false);
        else if (!szOk) setLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_denied, false);
        else setLine(statusShizuku, R.string.label_shizuku, R.string.status_shizuku_granted, true);

        boolean enabled = Prefs.getEnabled(this);
        boolean running = PowerTapService.isHelperRunning();
        if (!enabled) setLine(statusService, R.string.label_service, R.string.status_service_off, false);
        else if (running) setLine(statusService, R.string.label_service, R.string.status_service_running, true);
        else if (a11y) setLine(statusService, R.string.label_service, R.string.status_service_accessibility, true);
        else if (szOk) setLine(statusService, R.string.label_service, R.string.status_service_shizuku, true);
        else if (Boolean.FALSE.equals(g)) setLine(statusService, R.string.label_service, R.string.status_service_need_root, false);
        else setLine(statusService, R.string.label_service, R.string.status_service_waiting, false);

        if (enabled) {
            statusKeepAlive.setText(R.string.status_keepalive_on);
            statusKeepAlive.setTextColor(dark ? 0xFF3DD68C : 0xFF23A55A);
        } else {
            statusKeepAlive.setText(R.string.status_keepalive_off);
            statusKeepAlive.setTextColor(Ui.textSecondary(dark));
        }

        // makeAction pills: dim when already active
        if (a11y) {
            btnAccessibility.setText(R.string.btn_accessibility_on);
            btnAccessibility.setTextColor(Ui.textHint(dark));
            btnAccessibility.setClickable(false);
        } else {
            btnAccessibility.setText(R.string.btn_accessibility);
            btnAccessibility.setTextColor(Ui.accent(dark));
            btnAccessibility.setClickable(true);
        }
        if (szOk) {
            btnShizuku.setText(R.string.btn_shizuku_granted);
            btnShizuku.setTextColor(Ui.textHint(dark));
            btnShizuku.setClickable(false);
        } else {
            btnShizuku.setText(R.string.btn_shizuku);
            btnShizuku.setTextColor(Ui.accent(dark));
            btnShizuku.setClickable(true);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
