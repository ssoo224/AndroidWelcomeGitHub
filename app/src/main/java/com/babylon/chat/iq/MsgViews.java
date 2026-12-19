package com.babylon.chat.iq;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * مكوّنات الرسائل داخل غرفة المحادثة كما في الـ HTML:
 * فقاعة نص (مع اقتباس الرد)، علامات الإرسال/القراءة/الانتظار (SVG الأصلي يُرسم هنا)،
 * بطاقة الرسالة الصوتية (زر تشغيل 35dp، شريط تقدم، موجة 40 عموداً)، وكبسولة فاصل اليوم.
 * ألوان الوضع الليلي/النهاري تُضبط بالوسوم في Tk.handle (mtM, mtO, mmM, mmO, rqM, ...).
 */
public final class MsgViews {
    private MsgViews() { }

    public static final int SENT = 0, READ = 1, WAIT = 2;

    /** النقر على اقتباس الرد داخل الفقاعة: الرجوع للرسالة الأصلية (goToReplied في الـ HTML). */
    public interface ReplyJump { void go(View bubble, String replyId); }
    public static ReplyJump replyJump;
    /** النقر على اقتباس «رد على القصة»: يفتح القصة نفسها (يُضبط من MassActivity). */
    public interface StoryOpen { void go(View bubble, String storyId, boolean byMe); }
    public static StoryOpen storyOpen;

    private static float d(Context c) { return c.getResources().getDisplayMetrics().density; }
    private static int dp(Context c, float v) { return (int) (v * d(c) + 0.5f); }

    // ------------------------------------------------------------------ العلامات
    /** style 0 = علامة الفقاعة (TICK_SVG)، style 1 = علامة قائمة المحادثات (clTick). */
    public static final class TickDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int state, style;
        private final float dens;

        public TickDrawable(Context c, int state, int style, int color) {
            this.state = state; this.style = style;   // ساعة انتظار حتى يصل للسيرفر، ثم ✓، ثم ✓✓ عند الرؤية
            this.dens = d(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
        }

        public int state() { return state; }

        @Override public int getIntrinsicWidth() {
            if (style == 1) return (int) (16 * dens);
            return (int) ((state == READ ? 18.5f : state == WAIT ? 12f : 15f) * dens);
        }
        @Override public int getIntrinsicHeight() {
            if (style == 1) return (int) (16 * dens);
            return (int) ((state == WAIT ? 12f : 11f) * dens);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float vw, vh, sw;
            Path a = new Path(), a2 = null;
            if (style == 1) {
                vw = 24; vh = 24; sw = 2.2f;
                if (state == READ) {
                    a.moveTo(2, 13); a.lineTo(6, 17); a.lineTo(14, 8);
                    a2 = new Path(); a2.moveTo(10, 15); a2.lineTo(12, 17); a2.lineTo(21, 7);
                } else if (state == WAIT) {
                    a.addCircle(12, 12, 8.5f, Path.Direction.CW);
                    a2 = new Path(); a2.moveTo(12, 7.5f); a2.lineTo(12, 12); a2.lineTo(15, 14);
                } else {
                    a.moveTo(5, 13); a.lineTo(9, 17); a.lineTo(19, 7);
                }
            } else if (state == READ) {
                vw = 20; vh = 12; sw = 2;
                a.moveTo(1.5f, 6.5f); a.lineTo(5.3f, 10.2f); a.lineTo(13, 1.8f);
                a2 = new Path(); a2.moveTo(9, 9.2f); a2.lineTo(10.2f, 10.2f); a2.lineTo(18.4f, 1.8f);
            } else if (state == WAIT) {
                vw = 16; vh = 16; sw = 1.7f;
                a.addCircle(8, 8, 6.3f, Path.Direction.CW);
                a2 = new Path(); a2.moveTo(8, 4.4f); a2.lineTo(8, 8); a2.lineTo(10.4f, 9.6f);
            } else {
                vw = 16; vh = 12; sw = 2;
                a.moveTo(2, 6.5f); a.lineTo(5.8f, 10.2f); a.lineTo(14, 1.8f);
            }
            c.save();
            c.translate(b.left, b.top);
            c.scale(b.width() / vw, b.height() / vh);
            p.setStrokeWidth(sw);
            c.drawPath(a, p);
            if (a2 != null) c.drawPath(a2, p);
            c.restore();
        }
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ------------------------------------------------------------------ حاوية الفقاعة
    /** فقاعة بحدّ أقصى 80% من عرض المحادثة (max-width:80% في الـ HTML) حتى يبقى جانبها ظاهراً يميناً/يساراً. */
    public static class Bub extends LinearLayout {
        public Bub(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int mode = MeasureSpec.getMode(w), size = MeasureSpec.getSize(w);
            if (mode != MeasureSpec.EXACTLY) {
                int screen = getResources().getDisplayMetrics().widthPixels;
                int base = size > 0 ? Math.max(size, (int) (screen * 0.6f)) : screen;   // لا يضيق إن قاسه الأب بعرض صغير
                int cap = Math.max((int) (Math.min(base, screen) * 0.8f), getMinimumWidth());
                w = MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST);
            }
            super.onMeasure(w, h);
            if (mode != MeasureSpec.EXACTLY && !(this instanceof VoiceBubble)) {
                // LinearLayout العمودي يتجاهل عرض الأبناء MATCH_PARENT عند حساب عرضه (يبقى بعرض صف الوقت/الحد الأدنى)،
                // فيضيق النص وتُقصّ الإيموجي ولا تتمدد الفقاعة. نحسب العرض المطلوب فعلياً ونعيد القياس به.
                int cap2 = MeasureSpec.getSize(w);
                int avail = cap2 - getPaddingLeft() - getPaddingRight();
                int need = 0;
                for (int k = 0; k < getChildCount(); k++) {
                    View c = getChildAt(k);
                    if (c.getVisibility() == View.GONE) continue;
                    LayoutParams clp = (LayoutParams) c.getLayoutParams();
                    int m = clp.leftMargin + clp.rightMargin;
                    c.measure(MeasureSpec.makeMeasureSpec(Math.max(0, avail - m), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                    need = Math.max(need, c.getMeasuredWidth() + m);
                }
                int want = Math.min(cap2, Math.max(getMinimumWidth(), need + getPaddingLeft() + getPaddingRight()));
                if (want > getMeasuredWidth()) super.onMeasure(MeasureSpec.makeMeasureSpec(want, MeasureSpec.EXACTLY), h);
            }
        }
    }

    // ------------------------------------------------------------------ فقاعة نص
    /** يعيد فقاعة عمودية: [اقتباس الرد] + نص + صف الوقت/العلامة. الوسم bubMine/bubOther يلوّن الخلفية. */
    public static LinearLayout textBubble(Activity a, String text, boolean mine, String time, int state, float fontSp) {
        LinearLayout b = new Bub(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setTag(mine ? "bubMine" : "bubOther");
        b.setPadding(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 5));
        b.setMinimumWidth(dp(a, 64));
        bind(a, b, text, mine, time, state, fontSp);
        return b;
    }

    /** يعيد بناء محتوى الفقاعة (للتعديل أيضاً). */
    public static void bind(Activity a, LinearLayout b, String raw, boolean mine, String time, int state, float fontSp) {
        b.removeAllViews();
        b.setContentDescription(raw);
        String quote = null, body = raw;
        if (raw.startsWith("↩ ")) {
            int nl = raw.indexOf('\n');
            if (nl > 0) { quote = raw.substring(2, nl); body = raw.substring(nl + 1); }
        }
        java.util.ArrayList<String> ems = emojiClusters(body);
        if (ems != null && ems.size() == 1) { bindEmoji(a, b, body.trim(), quote, mine, time, state); return; }
        if (ems != null) { bindEmojiRow(a, b, ems, quote, mine, time, state); return; }   // عدة إيموجي: بلا فقاعة
        // رسالة عادية: يُستعاد شكل الفقاعة (قد تكون كانت إيموجي قبل التعديل)
        b.setTag(mine ? "bubMine" : "bubOther");
        b.setPadding(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 5));
        b.setMinimumWidth(dp(a, 64));
        b.setGravity(Gravity.START | Gravity.TOP);
        if (quote != null) b.addView(replyQuote(a, quote, mine, null));
        TextView t = new TextView(a);
        t.setTextSize(fontSp);
        t.setTypeface(null, android.graphics.Typeface.NORMAL);   // العريض عبر StyleSpan للحروف فقط
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        t.setText(richText(body), TextView.BufferType.SPANNABLE);   // نص + إيموجي معاً بلا فقدان
        if (body.length() > 1500) {   // نص طويل جداً: تقسيم أسطر بسيط بلا تهجئة (أسرع بكثير) وبدون regex للروابط إلا إن وُجد ما يدل عليها
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                t.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
                t.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            }
            if (body.contains("http") || body.contains("www.") || body.contains("@") || body.contains("babylon://")) linkify(t);
        } else linkify(t);   // الروابط: أزرق سمائي + خط سفلي، والنقر يفتحها
        t.setTag(mine ? "mtM" : "mtO");
        t.setPadding(dp(a, 2), 0, dp(a, 2), dp(a, 4));
        t.setLineSpacing(0, 1.12f);
        b.addView(t);
        LinearLayout tm = metaRow(a, mine, time, state);
        tm.setTag("textMeta");   // كبسولة التفاعل تُوضع بجانب الوقت و✓ في نفس السطر
        b.addView(tm);
    }


    // ------------------------------------------------------------------ نص مختلط (حروف + إيموجي)
    /** يرسم الإيموجي بقياس صريح: لا يتأثر بالخط العريض/الظل/اتجاه النص، ويضمن حجز عرضه داخل الفقاعة. */
    private static final class EmojiRun extends android.text.style.ReplacementSpan {
        private final android.graphics.Paint ep = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        @Override public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            sync(paint);
            if (fm != null) {
                android.graphics.Paint.FontMetricsInt m = ep.getFontMetricsInt();
                fm.ascent = Math.min(fm.ascent, m.ascent); fm.descent = Math.max(fm.descent, m.descent);
                fm.top = Math.min(fm.top, m.top);          fm.bottom = Math.max(fm.bottom, m.bottom);
            }
            float w = ep.measureText(text, start, end);
            if (!(w > 0f)) w = ep.getTextSize() * 1.15f * Math.max(1, Character.codePointCount(text, start, end));   // احتياط: لا يكون العرض صفراً أبداً
            return (int) Math.ceil(w) + 1;
        }
        @Override public void draw(android.graphics.Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint paint) {
            sync(paint);
            c.drawText(text, start, end, x, y, ep);
        }
        private void sync(android.graphics.Paint src) {
            ep.set(src);
            ep.setTypeface(android.graphics.Typeface.DEFAULT);   // بلا BOLD: خط الإيموجي الملوّن الاحتياطي يعمل دائماً
            ep.setFakeBoldText(false);
            ep.clearShadowLayer();
            ep.setTextSkewX(0f);
        }
    }

    // ------------------------------------------------------------------ الروابط
    /** رابط داخل الرسالة: أزرق فاتح مع خط سفلي. */
    private static final class LinkSpan extends android.text.style.ClickableSpan {
        final String url;
        LinkSpan(String url) { this.url = url; }
        @Override public void updateDrawState(android.text.TextPaint ds) {
            ds.setColor(0xFF0EA5E9);
            ds.setUnderlineText(true);
            // الروابط بوزن عادي دائماً مهما كان نوع الخط (حتى لو كان خط الرسالة «عريض»)
            ds.setFakeBoldText(false);
            android.graphics.Typeface tf = ds.getTypeface();
            if (tf != null && tf.isBold()) {
                try { SearchPage.Seal.live(qn); } catch (Throwable _ignored) { }
            }
            col.addView(qn, nl);
        }
        TextView q = new TextView(a);
        q.setText(richText(qText), TextView.BufferType.SPANNABLE);
        q.setTextSize(12f);
        q.setMaxLines(1);
        q.setSingleLine(true);
        q.setEllipsize(android.text.TextUtils.TruncateAt.END);
        q.setGravity(Gravity.RIGHT);
        q.setTypeface(null, android.graphics.Typeface.NORMAL);
        q.setTag(mine ? "rqtM" : "rqtO");
        int icoRes = ("image".equals(qKind) && "صورة".equals(qText)) ? R.drawable.ic_rq_image
                : ("audio".equals(qKind) && "بصمة صوتية".equals(qText)) ? R.drawable.ic_rq_mic : 0;
        if (icoRes == 0 && "video".equals(qKind) && "فيديو".equals(qText)) icoRes = R.drawable.ic_rq_video;
        if (icoRes == 0) { int gr = glyphRes(qText, true); if (gr != 0) { icoRes = gr; qText = stripGlyph(qText); q.setText(richText(qText), TextView.BufferType.SPANNABLE); } }
        if (icoRes != 0) {
            android.graphics.drawable.Drawable ico = a.getResources().getDrawable(icoRes, null).mutate();
            ico.setColorFilter(Tk.chatPal == null ? (!Tk.chatDark ? 0xFF9B7410 : mine ? 0xFFFFFFFF : 0xFFC29D30) : Tk.rqAccent(mine && Tk.chatDark), android.graphics.PorterDuff.Mode.SRC_IN);
            q.setCompoundDrawablePadding(dp(a, 4));
            q.setCompoundDrawablesWithIntrinsicBounds(null, null, ico, null);
        }
        col.addView(q, new LinearLayout.LayoutParams(-1, -2));
        box.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        View bar = new View(a);
        bar.setBackgroundColor(!Tk.chatDark && Tk.chatPal == null ? 0xFF9B7410 : Tk.rqAccent(mine && Tk.chatDark));      // هامش الرد يتبع الثيم (بابل: ذهبي)
        bar.setTag(mine ? "rqbM" : "rqbO");
        box.addView(bar, new LinearLayout.LayoutParams(dp(a, 3), -1));
        if (qId.startsWith("story:")) {   // اقتباس رد على قصة: النقر يفتح القصة
            final String sid = qId.substring(6);
            final boolean byMe = mine;
            box.setClickable(true);
            box.setOnClickListener(v -> {
                View tg = owner != null ? owner : (v.getParent() instanceof View ? (View) v.getParent() : null);
                if (storyOpen != null) storyOpen.go(tg, sid, byMe);
            });
            box.setOnLongClickListener(v -> { View tg = owner != null ? owner : (v.getParent() instanceof View ? (View) v.getParent() : null); return tg != null && tg.performLongClick(); });
        } else if (qId.length() > 0) {
            final String rid = qId;
            box.setClickable(true);
            box.setOnClickListener(v -> {
                View tg = owner != null ? owner : (v.getParent() instanceof View ? (View) v.getParent() : null);
                if (replyJump != null && tg != null) replyJump.go(tg, rid);
            });
            box.setOnLongClickListener(v -> { View tg = owner != null ? owner : (v.getParent() instanceof View ? (View) v.getParent() : null); return tg != null && tg.performLongClick(); });
        }
        return box;
    }

    /** اقتباس الرد كعنصر مستقل (للصور) / يُضاف أعلى فقاعة (للصوتيات): الاسم + النص + خط ذهبي، والنقر للانتقال للرسالة الأصلية. */
    public static View quoteView(Activity a, String quote, boolean mine) { return replyQuote(a, quote, mine, null); }
    public static void addQuote(Activity a, LinearLayout bubble, String quote, boolean mine) { bubble.addView(replyQuote(a, quote, mine, null), 0); }

    // ------------------------------------------------------------------ فاصل اليوم
    public static TextView sysPill(Activity a, String label) {
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextSize(12.5f);                       // .sys-msg: font-size 12.5px
        t.setLineSpacing(0f, 1.2f);                 // line-height 1.5 تقريباً
        t.setGravity(Gravity.CENTER);               // text-align:center
        t.setIncludeFontPadding(false);
        t.setMaxWidth((int) (a.getResources().getDisplayMetrics().widthPixels * 0.88f));   // max-width:88%
        t.setTag("sysp");
        t.setPadding(dp(a, 13), dp(a, 5), dp(a, 13), dp(a, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, dp(a, 7), 0, dp(a, 7));
        t.setLayoutParams(lp);
        return t;
    }

    // ------------------------------------------------------------------ الرسالة الصوتية
    public interface Handle {
        void setPlaying(boolean playing);
        void setProgress(float f, String time);
    }

    public interface SeekListener { void onSeek(float fraction); }

    /** شريط التقدم: مسار 3dp + مقبض دائري. */
    public static final class TrackView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float progress; boolean mine; boolean dark;
        boolean flip;      // المستلمة: معكوسة (التقدم من اليسار)
        SeekListener listener;
        public TrackView(Context c, boolean mine) { super(c); this.mine = mine; }
        int accent;        // ثيم غير بابل: accent-color:var(--accent-chat) (0 = الألوان الأصلية)
        public void setDark(boolean dk) { dark = dk; invalidate(); }
        public void setAccent(int c) { accent = c; invalidate(); }
        int thumbAccent;   // لون قلب المقبض: يتبع ثيم المحادثة (0 = الذهبي الأصلي)
        public void setThumbAccent(int c) { thumbAccent = c; invalidate(); }
        public void setProgress(float f) { progress = Math.max(0, Math.min(1, f)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float dens = d(getContext());
            float w = getWidth(), h = getHeight(), cy = h / 2f, th = 3 * dens, r = 6 * dens;
            float left = r, right = w - r;
            p.setStyle(Paint.Style.FILL);
            p.setColor(mine ? 0x66FFFFFF : (dark ? 0x30FFFFFF : 0xFFDCE4EE));
            c.drawRoundRect(left, cy - th / 2, right, cy + th / 2, th, th, p);
            // المرسلة: يبدأ التقدم من اليمين، المستلمة: من اليسار (معكوسة تماماً)
            float x = flip ? left + (right - left) * progress : right - (right - left) * progress;
            p.setColor(accent != 0 ? accent : (mine ? 0xFFFFFFFF : 0xFFC29D30));
            c.drawRoundRect(flip ? left : x, cy - th / 2, flip ? x : right, cy + th / 2, th, th, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(x, cy, r, p);
            p.setColor(thumbAccent != 0 ? thumbAccent : (accent != 0 ? accent : (mine ? 0xFFA9791A : 0xFFB8861B)));
            c.drawCircle(x, cy, r - 2 * dens, p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (listener == null) return false;
            float dens = d(getContext()), r = 6 * dens, w = getWidth();
            float f0 = Math.max(0, Math.min(1, (e.getX() - r) / Math.max(1, w - 2 * r)));
            float f = flip ? f0 : 1f - f0;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            setProgress(f);
            if (e.getActionMasked() == MotionEvent.ACTION_UP) listener.onSeek(f);
            return true;
        }
    }

    /** موجة الصوت: أعمدة بعرض 2dp، ارتفاعاتها من قواعد nth-child في الـ CSS. */
    public static final class WaveView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean flip;      // المستلمة: العمود الأول عند اليسار
        float progress; boolean playing, anim; int base = 0xFF17212B, gold = 0xFFC29D30, playColor = 0xFFFFFFFF;
        private long t0;
        public WaveView(Context c) { super(c); }
        public void setColors(int baseColor, int goldColor) { base = baseColor; gold = goldColor; invalidate(); }
        public void setColors(int baseColor, int goldColor, int playingColor) { playColor = playingColor; setColors(baseColor, goldColor); }
        public void setProgress(float f, boolean pl) { progress = f; playing = pl; invalidate(); }
        /** أثناء التشغيل: الموجة متحركة مثل موجة التسجيل وكلها بلون واحد (أبيض). */
        public void setAnimating(boolean on) {
            if (on == anim) return;
            anim = on; t0 = System.nanoTime(); lastNs = t0;
            invalidate();
        }
        private float mix;          // 0 = الموجة الثابتة نفسها، 1 = الموجة المتحركة بالكامل (انتقال سلس بلا قفزة)
        private long lastNs;
        private static int lerpArgb(int a, int b, float f) {
            int aa = Math.round(((a >>> 24) & 255) + (((b >>> 24) & 255) - ((a >>> 24) & 255)) * f);
            int rr = Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * f);
            int gg = Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * f);
            int bb = Math.round((a & 255) + ((b & 255) - (a & 255)) * f);
            return (aa << 24) | (rr << 16) | (gg << 8) | bb;
        }
        @Override protected void onDraw(Canvas c) {
            float dens = d(getContext());
            float w = getWidth(), h = getHeight(), bw = 2 * dens;
            float step = bw + 2 * dens;                       // عرض العمود 2dp + مسافة ثابتة 2dp (في التشغيل وقبله)
            int n = Math.max(1, (int) Math.floor((w - bw) / step + 1e-3f) + 1);
            long now = System.nanoTime();
            float dt = Math.max(0f, Math.min(0.1f, (now - lastNs) / 1e9f));
            lastNs = now;
            if (anim) mix = Math.min(1f, mix + dt / 0.35f); else mix = Math.max(0f, mix - dt / 0.25f);
            double t = (now - t0) / 1e9;
            int idleCol = (base & 0x00FFFFFF) | (115 << 24);   // الموجة الثابتة: opacity .45
            for (int i = 1; i <= n; i++) {
                float hh = 4;
                if (i % 3 == 0) hh = 7; else if (i % 4 == 0) hh = 6; else if (i % 5 == 0) hh = 8;
                hh += (i * 7 % 6) + (i % 9 == 0 ? 3 : 0);
                hh *= dens;
                float x = flip ? (i - 1) * step : w - bw - (i - 1) * step;   // المرسلة: الأول عند اليمين، المستلمة: عند اليسار
                float cur = hh; int col = idleCol;
                if (mix > 0f) {
                    // نفس الأعمدة بالضبط: تتحرك حول ارتفاعها الأصلي وتنتقل تدريجياً من لونها الثابت إلى لون التشغيل
                    int k = i % 4;                    // نفس تأخيرات موجة التسجيل
                    double dly = k == 1 ? 0.2 : k == 2 ? 0.5 : k == 3 ? 0.35 : 0;
                    double xx = (t + dly) / 0.72, fr = xx - Math.floor(xx);
                    double vv = (((long) Math.floor(xx)) % 2 == 0) ? fr : 1 - fr;
                    double e = vv * vv * (3 - 2 * vv);
                    float hm = Math.min(h, hh * 1.6f);
                    float animH = (float) (hm * (0.45 + 0.55 * e));
                    cur = hh + (animH - hh) * mix;
                    int playCol = (playColor & 0x00FFFFFF) | (((int) (255 * (0.6 + 0.4 * e))) << 24);
                    col = lerpArgb(idleCol, playCol, mix);
                }
                p.setColor(col);
                c.drawRoundRect(x, (h - cur) / 2, x + bw, (h + cur) / 2, bw * 2, bw * 2, p);
            }
            if (anim || mix > 0f) postInvalidateOnAnimation();
        }
    }

    public static final class VoiceBubble extends Bub implements Handle {
        public final FrameLayout playBtn;
        public final ImageView playIcon;
        public final TextView timeTv;
        public final TrackView track;
        public final WaveView wave;
        private final boolean mine;
        public VoiceBubble(Activity a, boolean mine, String totalTime) {
            super(a);
            this.mine = mine;
            setOrientation(VERTICAL);
            setTag(mine ? "bubMine" : "bubOther");
            setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 5));
            setMinimumWidth(dp(a, 230));

            // نفس ترتيب الـ HTML (RTL) لكل المرسلين: زر التشغيل في أقصى اليمين، وعلى يساره المحتوى:
            // العنوان (محاذاة لليمين) ثم صف [المدة | شريط التقدم] ثم الموجة. الترتيب مضبوط يدوياً لأن RTL غير مفعّل في التطبيق.
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

            LinearLayout content = new LinearLayout(a);
            content.setOrientation(VERTICAL);
            LayoutParams cl = new LayoutParams(0, -2, 1f);
            if (mine) cl.setMarginEnd(dp(a, 8)); else cl.setMarginStart(dp(a, 8));

            playBtn = new FrameLayout(a);
            playBtn.setFocusable(false); playBtn.setFocusableInTouchMode(false);
            playBtn.setTag(mine ? "vpM" : "vpO");
            playIcon = new ImageView(a);
            playIcon.setImageResource(R.drawable.ic_voice_play);
            playBtn.addView(playIcon, new FrameLayout.LayoutParams(dp(a, 23), dp(a, 23), Gravity.CENTER));
            // المرسلة: المحتوى ثم الزر (يمين). المستلمة: الزر (يسار) ثم المحتوى — معكوس تماماً
            if (mine) { card.addView(content, cl); card.addView(playBtn, new LayoutParams(dp(a, 35), dp(a, 35))); }
            else { card.addView(playBtn, new LayoutParams(dp(a, 35), dp(a, 35))); card.addView(content, cl); }

            TextView title = new TextView(a);
            title.setText("رسالة صوتية");
            title.setTextSize(11.5f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setGravity(mine ? Gravity.RIGHT : Gravity.LEFT);
            title.setTag(mine ? "vtTM" : "vtTO");
            content.addView(title);

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            timeTv = new TextView(a);
            timeTv.setText(totalTime);
            timeTv.setTextSize(9.5f);
            timeTv.setAlpha(0.8f);
            timeTv.setTypeface(null, android.graphics.Typeface.BOLD);
            timeTv.setTag(mine ? "vtM" : "vtO");
            timeTv.setMinWidth(dp(a, 30));      // عرض ثابت: تغيّر الأرقام أثناء التشغيل لا يعيد قياس المحادثة كل 80ms
            timeTv.setGravity(mine ? Gravity.LEFT : Gravity.RIGHT);
            track = new TrackView(a, mine);
            track.flip = !mine;
            track.setTag(mine ? "vkM" : "vkO");
            LayoutParams tl = new LayoutParams(0, dp(a, 14), 1f);
            if (mine) { row.addView(timeTv); tl.setMarginStart(dp(a, 8)); row.addView(track, tl); }
            else { tl.setMarginEnd(dp(a, 8)); row.addView(track, tl); row.addView(timeTv); }
            LayoutParams rl = new LayoutParams(-1, -2);
            rl.topMargin = dp(a, 3);
            content.addView(row, rl);

            wave = new WaveView(a);
            wave.flip = !mine;
            wave.setTag(mine ? "wvM" : "wvO");
            LayoutParams wl = new LayoutParams(-1, dp(a, 16));
            wl.topMargin = dp(a, 3);
            content.addView(wave, wl);
            // الموجة تمتد بنفس امتداد خط التشغيل فقط (من بداية الخط إلى نهايته) وليس إلى آخر الرسالة
            final LinearLayout fContent = content;
            final WaveView fWave = wave;
            final float trackInset = 6 * d(a);
            track.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
                int lm = Math.round(l + trackInset);
                int rm = Math.round(fContent.getWidth() - r + trackInset);
                LayoutParams cur = (LayoutParams) fWave.getLayoutParams();
                if (cur.leftMargin != lm || cur.rightMargin != rm) {
                    cur.leftMargin = lm; cur.rightMargin = rm;
                    fWave.setLayoutParams(cur);
                }
            });

            addView(card, new LayoutParams(-1, -2));
        }
        @Override public void setPlaying(boolean playing) {
            playIcon.setImageResource(playing ? R.drawable.ic_voice_pause : R.drawable.ic_voice_play);
            wave.setAnimating(playing);
        }
        @Override public void setProgress(float f, String time) {
            track.setProgress(f);
            wave.setProgress(f, f > 0);
            if (time != null && !time.contentEquals(timeTv.getText())) timeTv.setText(time);
        }
    }

    // ------------------------------------------------------------------ معاينة آخر رسالة في قائمة المحادثات
    /** 0 = نص عادي، 1 = صورة، 2 = رسالة صوتية، 3 = مقطع مرئي (يتعرّف أيضاً على الصيغ القديمة المخزّنة بإيموجي). */
    // ------------------------------------------------------------------ رموز الوسائط كأيقونات SVG بدل الرموز النصية
    private static final String[][] GLYPHS = {
        {"📷", "i"}, {"🖼", "i"}, {"▧", "i"}, {"▨", "i"}, {"🎞", "i"},
        {"🎤", "m"}, {"🎙", "m"}, {"♬", "m"},
        {"🎬", "v"}, {"📹", "v"}, {"🎥", "v"}, {"▶", "v"},
        {"📎", "f"}
    };
    /** رقم أيقونة الرمز النصي في بداية النص (0 = لا رمز). small = نسخة 14dp للاقتباس. */
    public static int glyphRes(String s, boolean small) {
        if (s == null) return 0;
        String t = s.trim();
        for (String[] g : GLYPHS) {
            if (t.startsWith(g[0])) {
                switch (g[1]) {
                    case "i": return small ? R.drawable.ic_rq_image : R.drawable.ic_cl_image;
                    case "m": return small ? R.drawable.ic_rq_mic : R.drawable.ic_cl_mic;
                    case "v": return small ? R.drawable.ic_rq_video : R.drawable.ic_cl_video;
                    default: return small ? R.drawable.ic_rq_file : R.drawable.ic_cl_file;
                }
            }
        }
        return 0;
    }
    /** النص بعد إزالة الرمز النصي الأول (والفراغ بعده). */
    public static String stripGlyph(String s) {
        if (s == null) return "";
        String t = s.trim();
        for (String[] g : GLYPHS) if (t.startsWith(g[0])) return t.substring(g[0].length()).trim();
        return s;
    }
    private static final class CenterSpan extends android.text.style.ImageSpan {
        CenterSpan(Drawable dr) { super(dr, ALIGN_BOTTOM); }
        @Override public void draw(Canvas c, CharSequence t, int st, int en, float x, int top, int y, int bottom, Paint p) {
            Drawable dr = getDrawable();
            c.save();
            c.translate(x, top + ((bottom - top) - dr.getBounds().height()) / 2f);
            dr.draw(c);
            c.restore();
        }
    }
    /** يستبدل الرمز النصي في بداية النص بأيقونة SVG ملوّنة (وإلا يعيد النص كما هو). */
    public static CharSequence iconize(Context c, CharSequence s, int color, float sizeDp) {
        if (s == null) return "";
        String str = s.toString();
        int res = glyphRes(str, false);
        if (res == 0) return s;
        Drawable dr = c.getResources().getDrawable(res, null).mutate();
        dr.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        int px = dp(c, sizeDp);
        dr.setBounds(0, 0, px, px);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("\uFFFC " + stripGlyph(str));
        sb.setSpan(new CenterSpan(dr), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    public static int mediaKindOf(String s) {
        if (s == null) return 0;
        String t = s.trim();
        if (t.equals("📷 صورة") || t.equals("صورة") || t.equals("▧ صورة")) return 1;
        if (t.equals("🎤 رسالة صوتية") || t.equals("رسالة صوتية") || t.equals("♬ بصمة صوتية") || t.equals("بصمة صوتية")) return 2;
        if (t.equals("🎬 مقطع مرئي") || t.equals("📹 مقطع مرئي") || t.equals("🎥 مقطع مرئي")
                || t.equals("مقطع مرئي") || t.equals("▶ فيديو") || t.equals("🎬 فيديو") || t.equals("📹 فيديو") || t.equals("فيديو")) return 3;
        return 0;
    }
    public static String mediaLabelOf(int kind) {
        return kind == 1 ? "صورة" : kind == 2 ? "رسالة صوتية" : kind == 3 ? "مقطع مرئي" : "";
    }
    public static int mediaIconOf(int kind) {
        return kind == 1 ? R.drawable.ic_cl_image : kind == 2 ? R.drawable.ic_cl_mic : kind == 3 ? R.drawable.ic_cl_video : 0;
    }
}
