package com.babylon.chat.iq;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.widget.FrameLayout;

/**
 * إطار وسائط (صورة/فيديو) بزوايا منحنية. في العرض العادي يعمل قصّ clipToOutline كالمعتاد،
 * أما عند أخذ لقطة للرسالة (قائمة الضغط المطوّل) فالرسم البرمجي يتجاهل clipToOutline،
 * فيقصّ هذا الإطار زواياه بنفسه (مع تنعيم الحواف) أثناء اللقطة فقط، فلا يكلّف شيئاً أثناء التمرير.
 */
final class ClipFrame extends FrameLayout {
    /** true أثناء أخذ لقطة الرسالة فقط. */
    static volatile boolean snap = false;

    private float[] radii;
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);

    ClipFrame(Context c) {
        super(c);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
    }

    void setRadii(float[] r) { radii = r; }

    /** نفس نصف القطر للزوايا الأربع. */
    void setRadius(float r) { radii = new float[]{r, r, r, r, r, r, r, r}; }

    @Override public void draw(Canvas c) {
        if (!snap || radii == null || getWidth() <= 0 || getHeight() <= 0) { super.draw(c); return; }
        int sc = c.saveLayer(0, 0, getWidth(), getHeight(), null);   // طبقة معزولة كي لا نمسح خلفية الفقاعة تحتها
        super.draw(c);
        path.reset();
        rf.set(0, 0, getWidth(), getHeight());
        path.addRoundRect(rf, radii, Path.Direction.CW);
        path.setFillType(Path.FillType.INVERSE_WINDING);              // كل ما خارج المستطيل المنحني
        c.drawPath(path, clear);
        c.restoreToCount(sc);
    }
}
