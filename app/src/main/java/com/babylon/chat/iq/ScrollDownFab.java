package com.babylon.chat.iq;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

/** زر عائم للنزول لآخر رسالة: ثابت طالما المستخدم بعيد عن الأسفل، ويختفي بالوصول إليه. */
final class ScrollDownFab extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final View anchor, above;
    private final FrameLayout root;
    private final float d;
    private boolean want, showing;
    private View.OnLayoutChangeListener lcl;
    private ViewTreeObserver.OnGlobalLayoutListener gl;

    private ScrollDownFab(Activity a, View anchor, View above, FrameLayout root, Runnable go) {
        super(a);
        this.anchor = anchor; this.above = above; this.root = root;
        d = a.getResources().getDisplayMetrics().density;
        fill.setColor(0xFF1C2631);
        line.setStyle(Paint.Style.STROKE); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
        setElevation(6 * d);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        setOnClickListener(v -> go.run());
        setContentDescription("النزول لآخر رسالة");
        setVisibility(GONE); setAlpha(0f);
    }

    static ScrollDownFab install(Activity a, View anchor, Runnable go) { return install(a, anchor, null, go); }

    static ScrollDownFab install(Activity a, View anchor, View above, Runnable go) {
        FrameLayout root = a.findViewById(android.R.id.content);
        ScrollDownFab f = new ScrollDownFab(a, anchor, above, root, go);
        int s = Math.round(44 * f.d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(s, s, Gravity.BOTTOM | Gravity.END);
        lp.setMarginEnd(Math.round(14 * f.d));
        root.addView(f, lp);
        f.lcl = (v, x1, x2, x3, x4, x5, x6, x7, x8) -> f.place();
        anchor.addOnLayoutChangeListener(f.lcl);
        root.addOnLayoutChangeListener(f.lcl);
        if (above != null) above.addOnLayoutChangeListener(f.lcl);
        f.gl = f::place;
        root.getViewTreeObserver().addOnGlobalLayoutListener(f.gl);
        f.post(f::place);
        return f;
    }

    void remove() {
        if (lcl != null) { anchor.removeOnLayoutChangeListener(lcl); root.removeOnLayoutChangeListener(lcl); if (above != null) above.removeOnLayoutChangeListener(lcl); }
        if (gl != null && root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnGlobalLayoutListener(gl);
        ViewGroup p = (ViewGroup) getParent(); if (p != null) p.removeView(this);
    }

    /** far = المستخدم بعيد عن آخر رسالة. */
    void setFar(boolean far) { want = far; sync(); }

    private void sync() {
        boolean s = want && anchor != null && anchor.isShown();
        if (s == showing && ((s && getVisibility() == VISIBLE) || (!s && getVisibility() == GONE))) return;
        showing = s;
        animate().cancel();
        if (s) {
            bringToFront();
            setVisibility(VISIBLE);
            animate().alpha(1f).setDuration(160).start();
        } else {
            animate().alpha(0f).setDuration(140).withEndAction(() -> { if (!showing) setVisibility(GONE); }).start();
        }
    }

    private void place() {
        sync();
        if (root.getHeight() == 0 || anchor.getHeight() == 0) return;
        int[] p = new int[2], q = new int[2];
        boolean ab = above != null && above.isShown() && above.getHeight() > 0;
        View ref = ab ? above : anchor;
        ref.getLocationInWindow(p); root.getLocationInWindow(q);
        int edge = p[1] - q[1] + (ab ? 0 : ref.getHeight());
        int bm = Math.max(0, root.getHeight() - edge) + Math.round(12 * d);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
        if (lp.bottomMargin != bm) { lp.bottomMargin = bm; setLayoutParams(lp); }
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f, k = w * 0.17f;
        c.drawCircle(cx, cy, w / 2f, fill);
        line.setStrokeWidth(d); line.setColor(0x80F2B705);
        c.drawCircle(cx, cy, w / 2f - d / 2f, line);
        line.setStrokeWidth(2.4f * d); line.setColor(0xFFF2B705);
        arrow.reset();
        arrow.moveTo(cx - k, cy - k * 0.45f); arrow.lineTo(cx, cy + k * 0.55f); arrow.lineTo(cx + k, cy - k * 0.45f);
        c.drawPath(arrow, line);
    }
}
