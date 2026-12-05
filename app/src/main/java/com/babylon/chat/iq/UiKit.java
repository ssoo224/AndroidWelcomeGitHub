package com.babylon.chat.iq;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

/** أدوات واجهة مشتركة لشاشات الحظر والإدارة (نفس طابع التطبيق الذهبي). */
final class UiKit {
    private UiKit() { }

    static final int GOLD = 0xFFC8991B;
    static final int RED = 0xFFE5484D;

    /** ألوان الوضعين الليلي والنهاري. */
    static final class Pal {
        final int surface, border, ink, muted, field, goldText, bg;
        Pal(boolean dark) {
            surface = dark ? 0xFF17212B : 0xFFFFFFFF;
            border = dark ? 0x24FFFFFF : 0xFFE3E8EF;
            ink = dark ? 0xFFF1F5F9 : 0xFF17212B;
            muted = dark ? 0xFFA5B2C2 : 0xFF6B7A8C;
            field = dark ? 0xFF0F1923 : 0xFFF4F7FB;
            goldText = dark ? 0xFFE4C45B : 0xFFB8860B;
            bg = dark ? 0xFF0F1923 : 0xFFF4F7FB;
        }
    }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable shape(Context c, int fill, float rDp, int stroke, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, rDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    static TextView text(Context c, String t, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    /** زر ذهبي متدرج (الإجراء الأساسي). */
    static TextView goldBtn(Context c, String t) {
        TextView b = text(c, t, 15, 0xFFFFFFFF, true);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF5D76E, GOLD});
        g.setCornerRadius(dp(c, 14));
        b.setBackground(g);
        return b;
    }

    static TextView colorBtn(Context c, String t, int fill) {
        TextView b = text(c, t, 15, 0xFFFFFFFF, true);
        b.setBackground(shape(c, fill, 14, 0, 0));
        return b;
    }

    static TextView outBtn(Context c, String t, Pal p) {
        TextView b = text(c, t, 15, p.ink, true);
        b.setBackground(shape(c, p.surface, 14, p.border, 1.2f));
        return b;
    }

    static EditText field(Context c, String hint, Pal p, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(p.muted);
        e.setTextColor(p.ink);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setGravity(Gravity.CENTER);
        e.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        e.setBackground(shape(c, p.field, 14, p.border, 1.2f));
        return e;
    }

    /** شاشة كاملة حقيقية: أشرطة النظام شفافة والمحتوى يمتد تحتها. */
    static void immersive(Activity a, boolean dark) {
        android.view.Window w = a.getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        AuthTheme.systemBars(w, dark);
    }

    /** ScrollView بارتفاع أقصى (يلتفّ على المحتوى القصير ويتمرّر للطويل). */
    static final class MaxScroll extends ScrollView {
        private final int max;
        MaxScroll(Context c, int maxPx) { super(c); max = maxPx; }
        @Override protected void onMeasure(int w, int h) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST));
        }
    }

    static int textInput() { return InputType.TYPE_CLASS_TEXT; }
}
