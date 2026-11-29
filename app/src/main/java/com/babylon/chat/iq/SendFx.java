package com.babylon.chat.iq;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * حركة إرسال الرسالة: الكلام «يخرج» من حقل الكتابة على شكل فقاعة تنزلق إلى مكانها في المحادثة.
 * الاستخدام: arm(...) لحظة الإرسال قبل تفريغ الحقل، ثم watch(...) عند بناء فقاعة الرسالة المرسَلة.
 * تتحرك نسخة (لقطة) من الفقاعة فوق كل شيء، والفقاعة الحقيقية مخفية حتى تصل، فلا يتأثر تخطيط القائمة.
 */
final class SendFx {
    private SendFx() { }

    private static String pText;
    private static long pAt;
    private static final int[] pRect = new int[4];   // x, y, w, h للحقل في النافذة

    /** يُستدعى عند الإرسال، قبل مسح الحقل. */
    static void arm(View input, String text) {
        try {
            if (input == null || text == null || text.trim().isEmpty()) { pText = null; return; }
            int[] l = new int[2];
            input.getLocationInWindow(l);
            pRect[0] = l[0]; pRect[1] = l[1]; pRect[2] = input.getWidth(); pRect[3] = input.getHeight();
            pText = text.trim();
            pAt = System.currentTimeMillis();
        } catch (Throwable e) { pText = null; }
    }

    private static boolean pending(String text) {
        return pText != null && text != null && System.currentTimeMillis() - pAt < 2500 && pText.equals(text.trim());
    }

    /** يُستدعى عند بناء فقاعة نصية؛ إن كانت هي الرسالة التي أُرسلت للتو تُشغَّل الحركة عند أول رسم لها. */
    static void watch(final Activity act, final View bub, final String text, final boolean mine) {
        try {
            if (!mine || act == null || bub == null || !pending(text)) return;
            final ViewTreeObserver.OnPreDrawListener[] self = new ViewTreeObserver.OnPreDrawListener[1];
            self[0] = () -> {
                ViewTreeObserver vto = bub.getViewTreeObserver();
                if (!pending(text)) { if (vto.isAlive()) vto.removeOnPreDrawListener(self[0]); return true; }
                if (bub.getWidth() <= 0 || bub.getHeight() <= 0 || !bub.isAttachedToWindow()) return true;   // لم تُقَس بعد: ننتظر الرسم التالي
                if (vto.isAlive()) vto.removeOnPreDrawListener(self[0]);
                pText = null;   // تُستهلك مرة واحدة
                try { fly(act, bub); } catch (Throwable e) { bub.setAlpha(1f); }
                return true;
            };
            bub.getViewTreeObserver().addOnPreDrawListener(self[0]);
        } catch (Throwable ignored) { }
    }

    private static void fly(Activity act, final View bub) {
        final ViewGroup host = act.findViewById(android.R.id.content);
        if (host == null) return;
        final int w = bub.getWidth(), h = bub.getHeight();
        final float dens = act.getResources().getDisplayMetrics().density;

        final Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bub.draw(new Canvas(bm));                       // لقطة الفقاعة قبل إخفائها
        final ImageView ghost = new ImageView(act);
        ghost.setImageBitmap(bm);
        ghost.setClickable(false);
        ghost.setAlpha(0f);
        ghost.setTranslationZ(60f * dens);              // فوق شريط الكتابة والقائمة
        ghost.setPivotX(w / 2f); ghost.setPivotY(h / 2f);
        host.addView(ghost, new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.LEFT));
        bub.setAlpha(0f);

        final int[] hl = new int[2]; host.getLocationInWindow(hl);
        final int[] bl = new int[2]; bub.getLocationInWindow(bl);
        final float rectCx = pRect[0] + pRect[2] / 2f, rectCy = pRect[1] + pRect[3] / 2f;
        final float endCx0 = bl[0] + w / 2f;
        final float startCx = rectCx * 0.55f + endCx0 * 0.45f;   // تنطلق من الحقل وتميل نحو مكانها
        final float startCy = rectCy;

        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(230);
        va.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1.06f));
        final boolean[] done = {false};
        final Runnable finish = () -> {
            if (done[0]) return;
            done[0] = true;
            bub.setAlpha(1f);
            try { host.removeView(ghost); } catch (Throwable ignored) { }
        };
        va.addUpdateListener(a -> {
            if (done[0]) return;
            if (!bub.isAttachedToWindow()) { va.cancel(); return; }   // أُعيد بناء القائمة أثناء الحركة
            float f = (Float) a.getAnimatedValue();
            int[] cl = new int[2]; bub.getLocationInWindow(cl);       // الهدف الحيّ: يتبع تمرير القائمة
            float ex = cl[0] + bub.getWidth() / 2f, ey = cl[1] + bub.getHeight() / 2f;
            float cx = startCx + (ex - startCx) * f, cy = startCy + (ey - startCy) * f;
            ghost.setTranslationX(cx - w / 2f - hl[0]);
            ghost.setTranslationY(cy - h / 2f - hl[1]);
            float sc = 0.62f + 0.38f * f;
            ghost.setScaleX(sc); ghost.setScaleY(sc);
            ghost.setAlpha(Math.max(0f, Math.min(1f, f / 0.3f)));
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) { finish.run(); }
            @Override public void onAnimationCancel(Animator an) { finish.run(); }
        });
        va.start();
    }
}
