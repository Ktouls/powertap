package io.github.ktouls.powertap;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * UI helpers ported verbatim from the Doubao module's "关于/自定义词库" card UI (DictUi.java):
 * 16dp round cards with 20/14 padding, 16sp title, 13sp sub (#8A8A8A), 11sp hint (#9A9A9F),
 * #EEF0FF pill buttons with #4D6DF6 text, 20dp round dialogs (19sp bold title, 15sp buttons),
 * and the hand-drawn blue JdhSwitch (46x26dp). Dark mode supported.
 */
public final class Ui {
    private Ui() {}

    public static float dp(Context c) {
        return c.getResources().getDisplayMetrics().density;
    }

    public static boolean isDark(Context ctx) {
        try {
            return (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int cardBg(boolean dark) {
        return dark ? 0xFF1F1F1F : 0xFFFFFFFF;
    }

    public static int textPrimary(boolean dark) {
        return dark ? 0xFFEDEDED : 0xFF1A1A1A;
    }

    public static int textSecondary(boolean dark) {
        return dark ? 0xFF8E8E93 : 0xFF8A8A8A;
    }

    public static int textHint(boolean dark) {
        return dark ? 0xFF7C7C82 : 0xFF9A9A9F;
    }

    public static int accent(boolean dark) {
        return dark ? 0xFF6F89F8 : 0xFF4D6DF6;
    }

    public static GradientDrawable roundBg(int color, float radiusDp, float d) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radiusDp * d);
        return bg;
    }

    /** Same as DictUi.attachCard()'s card container: 16dp radius, padding 20/14. */
    public static LinearLayout card(Context ctx) {
        float d = dp(ctx);
        boolean dark = isDark(ctx);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(cardBg(dark), 16f, d));
        int padH = Math.round(20f * d), padV = Math.round(14f * d);
        card.setPadding(padH, padV, padH, padV);
        return card;
    }

    /** 16sp title, like the "自定义词库" card title. */
    public static TextView title(Context ctx, String text) {
        float d = dp(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTextColor(textPrimary(isDark(ctx)));
        return tv;
    }

    /** 13sp secondary line (#8A8A8A), like DictManager.statusText line. */
    public static TextView sub(Context ctx, String text) {
        float d = dp(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTextColor(textSecondary(isDark(ctx)));
        tv.setLineSpacing(Math.round(2f * d), 1f);
        return tv;
    }

    /** 11sp hint line (#9A9A9F), like "导入支持：…" line. */
    public static TextView hint(Context ctx, String text) {
        float d = dp(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextColor(textHint(isDark(ctx)));
        tv.setLineSpacing(Math.round(2f * d), 1f);
        return tv;
    }

    /** Same as DictUi.makeAction(): 13sp #4D6DF6 text on #EEF0FF 8dp round pill. */
    public static TextView makeAction(Context ctx, String text) {
        float d = dp(ctx);
        boolean dark = isDark(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTextColor(accent(dark));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, Math.round(8f * d), 0, Math.round(8f * d));
        tv.setBackground(roundBg(dark ? 0xFF262A3D : 0xFFEEF0FF, 8f, d));
        tv.setClickable(true);
        return tv;
    }

    /** Button toggled on/off look (selected pill): filled blue when on, light when off. */
    public static void applyPillState(TextView pill, boolean selected, boolean dark) {
        float d = dp(pill.getContext());
        if (selected) {
            pill.setTextColor(0xFFFFFFFF);
            pill.setBackground(roundBg(accent(dark), 8f, d));
        } else {
            pill.setTextColor(textSecondary(dark));
            pill.setBackground(roundBg(dark ? 0xFF2C2C2E : 0xFFF0F0F2, 8f, d));
        }
    }

    // ================= dialogs (ported from DictUi) =================

    public static Dialog makeDialog(Context c, View content) {
        Dialog d = new Dialog(c);
        try {
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        } catch (Throwable ignored) {
        }
        d.setContentView(content);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setGravity(Gravity.CENTER);
        }
        return d;
    }

    public static void showDialogSized(Dialog d) {
        d.show();
        try {
            Window w = d.getWindow();
            if (w != null) {
                w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
            }
        } catch (Throwable ignored) {
        }
    }

    public static LinearLayout dialogCard(Context c, FrameLayout[] rootOut) {
        float d = dp(c);
        boolean dark = isDark(c);
        FrameLayout root = new FrameLayout(c);
        root.setPadding(Math.round(22f * d), Math.round(6f * d), Math.round(22f * d), Math.round(6f * d));
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(cardBg(dark), 20f, d));
        card.setPadding(Math.round(24f * d), Math.round(20f * d), Math.round(24f * d), Math.round(12f * d));
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        rootOut[0] = root;
        return card;
    }

    public static TextView dialogTitle(Context c, String text) {
        boolean dark = isDark(c);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textPrimary(dark));
        return tv;
    }

    public static TextView dialogBody(Context c, String text) {
        float d = dp(c);
        boolean dark = isDark(c);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(textSecondary(dark));
        tv.setLineSpacing(Math.round(3f * d), 1f);
        tv.setPadding(0, Math.round(10f * d), 0, 0);
        return tv;
    }

    public static TextView dialogButton(Context c, String text, int color, boolean bold) {
        float d = dp(c);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        int ph = Math.round(16f * d), pv = Math.round(10f * d);
        tv.setPadding(ph, pv, ph, pv);
        tv.setClickable(true);
        return tv;
    }

    public static void addButtonsRow(Context c, LinearLayout card, TextView cancel, TextView ok) {
        float d = dp(c);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4f * d);
        row.addView(cancel);
        View gap = new View(c);
        row.addView(gap, new LinearLayout.LayoutParams(Math.round(6f * d), 1));
        row.addView(ok);
        card.addView(row, lp);
    }

    // ================= JdhSwitch (ported verbatim from DictUi) =================

    public interface OnToggle {
        void onToggle(boolean checked);
    }

    public static JdhSwitch makeToggleSwitch(Context ctx, boolean checked, final OnToggle listener) {
        final JdhSwitch sw = new JdhSwitch(ctx, checked, isDark(ctx));
        sw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean nc = !sw.checked;
                sw.setCheckedAnimated(nc);
                if (listener != null) listener.onToggle(nc);
            }
        });
        return sw;
    }

    public static final class JdhSwitch extends View {
        final float d;
        final boolean dark;
        boolean checked;
        float anim; // 0=关 1=开
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        JdhSwitch(Context c, boolean checked, boolean dark) {
            super(c);
            this.checked = checked;
            this.dark = dark;
            this.anim = checked ? 1f : 0f;
            this.d = c.getResources().getDisplayMetrics().density;
            setClickable(true);
            setFocusable(true);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(Math.round(46f * d), Math.round(26f * d));
        }

        public void setChecked(boolean c) {
            checked = c;
            anim = c ? 1f : 0f;
            invalidate();
        }

        void setCheckedAnimated(boolean c) {
            checked = c;
            float target = c ? 1f : 0f;
            if (anim == target) return;
            try {
                ValueAnimator va = ValueAnimator.ofFloat(anim, target);
                va.setDuration(160);
                va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(ValueAnimator animation) {
                        anim = (Float) animation.getAnimatedValue();
                        invalidate();
                    }
                });
                va.start();
            } catch (Throwable t) {
                anim = target;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = h / 2f;
            int trackColor = checked
                    ? (dark ? 0xFF5B79F8 : 0xFF4D6DF6)
                    : (dark ? 0xFF3A3A3C : 0xFFD9D9DE);
            paint.setColor(trackColor);
            canvas.drawRoundRect(0f, 0f, w, h, r, r, paint);
            float thumbR = r - 2.5f * d;
            float minX = r;
            float maxX = w - r;
            float cx = minX + (maxX - minX) * anim;
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, r, thumbR, paint);
        }
    }
}
