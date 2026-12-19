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
                try {
                    ds.setTypeface(android.os.Build.VERSION.SDK_INT >= 28
                            ? android.graphics.Typeface.create(tf, 400, false)
                            : android.graphics.Typeface.create(tf, android.graphics.Typeface.NORMAL));
                } catch (Throwable ignored) { }
            }
        }
        @Override public void onClick(View v) {
            try {
                String u = url;
                if (!u.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) u = "https://" + u;
                // رابط داخلي babylon://u/username: يُفتح داخل التطبيق مباشرة
                if (v.getContext() instanceof MassActivity && ((MassActivity) v.getContext()).handleDeepLink(android.net.Uri.parse(u))) return;
                u = url;
                if (!u.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) u = "http://" + u;
                v.getContext().startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)));
            } catch (Throwable ignored) { }
        }
    }

    /** يحوّل الروابط/البريد في نص الرسالة إلى LinkSpan، بدون MovementMethod كي يبقى الضغط المطوّل وقائمة الرسالة يعملان. */
    static void linkify(final TextView t) {
        CharSequence cs = t.getText();
        if (!(cs instanceof android.text.Spannable)) return;
        final android.text.Spannable sp = (android.text.Spannable) cs;
        android.text.util.Linkify.addLinks(sp, android.text.util.Linkify.WEB_URLS | android.text.util.Linkify.EMAIL_ADDRESSES);
        android.text.util.Linkify.addLinks(sp, java.util.regex.Pattern.compile("babylon://u/[\\w.]+", java.util.regex.Pattern.CASE_INSENSITIVE), "babylon://");   // رابط داخلي إلى ملف مستخدم
        android.text.style.URLSpan[] us = sp.getSpans(0, sp.length(), android.text.style.URLSpan.class);
        if (us.length == 0) return;
        final java.util.ArrayList<int[]> linkRanges = new java.util.ArrayList<>();
        for (android.text.style.URLSpan u : us) {
            int st = sp.getSpanStart(u), en = sp.getSpanEnd(u);
            String url = u.getURL();
            sp.removeSpan(u);
            sp.setSpan(new LinkSpan(url), st, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            linkRanges.add(new int[]{st, en});
        }
        // نزع التعريض (StyleSpan BOLD) عن نطاقات الروابط فقط: يُقسَّم الـSpan العريض حولها ويبقى باقي النص كما هو
        for (android.text.style.StyleSpan bs : sp.getSpans(0, sp.length(), android.text.style.StyleSpan.class)) {
            if ((bs.getStyle() & android.graphics.Typeface.BOLD) == 0) continue;
            int a = sp.getSpanStart(bs), b = sp.getSpanEnd(bs);
            java.util.ArrayList<int[]> segs = new java.util.ArrayList<>();
            segs.add(new int[]{a, b});
            boolean changed = false;
            for (int[] lr : linkRanges) {
                java.util.ArrayList<int[]> next = new java.util.ArrayList<>();
                for (int[] sg : segs) {
                    if (lr[1] <= sg[0] || lr[0] >= sg[1]) { next.add(sg); continue; }
                    changed = true;
                    if (sg[0] < lr[0]) next.add(new int[]{sg[0], lr[0]});
                    if (lr[1] < sg[1]) next.add(new int[]{lr[1], sg[1]});
                }
                segs = next;
            }
            if (!changed) continue;
            int style = bs.getStyle();
            sp.removeSpan(bs);
            for (int[] sg : segs) sp.setSpan(new android.text.style.StyleSpan(style), sg[0], sg[1], android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        t.setOnTouchListener(new View.OnTouchListener() {
            private LinkSpan hit;
            private long downT;
            private float dx, dy;

            private LinkSpan spanAt(MotionEvent ev) {
                android.text.Layout lay = t.getLayout();
                if (lay == null) return null;
                float x = ev.getX() - t.getTotalPaddingLeft() + t.getScrollX();
                float y = ev.getY() - t.getTotalPaddingTop() + t.getScrollY();
                if (y < 0 || y > lay.getHeight()) return null;
                int line = lay.getLineForVertical((int) y);
                if (x < lay.getLineLeft(line) || x > lay.getLineRight(line)) return null;
                int off = lay.getOffsetForHorizontal(line, x);
                LinkSpan[] ls = sp.getSpans(off, off, LinkSpan.class);
                return ls.length > 0 ? ls[0] : null;
            }

            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        hit = spanAt(ev);
                        downT = ev.getEventTime(); dx = ev.getX(); dy = ev.getY();
                        return hit != null;
                    case MotionEvent.ACTION_MOVE:
                        if (hit != null && (Math.abs(ev.getX() - dx) > 24 || Math.abs(ev.getY() - dy) > 24)) hit = null;
                        return hit != null;
                    case MotionEvent.ACTION_UP: {
                        LinkSpan h = hit; hit = null;
                        if (h == null) return false;
                        if (ev.getEventTime() - downT >= android.view.ViewConfiguration.getLongPressTimeout()) {
                            // ضغط مطوّل على الرابط: يمرَّر لقائمة الرسالة كأي موضع آخر في الفقاعة
                            for (android.view.ViewParent pp = t.getParent(); pp instanceof View; pp = pp.getParent()) {
                                if (((View) pp).isLongClickable()) { ((View) pp).performLongClick(); break; }
                            }
                        } else h.onClick(t);
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL:
                        hit = null;
                        return false;
                    default:
                        return hit != null;
                }
            }
        });
    }

    /** يحوّل النص إلى Spannable تُغلَّف فيه كل مجموعة إيموجي (علم/keycap/ZWJ/لون بشرة) بـ EmojiRun، وبقية الحروف كما هي. */
    public static CharSequence richText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        int[] cp = cps(raw);
        int n = cp.length;
        boolean anyEmoji = false;
        for (int q = 0; q < n; q++) { int c0 = cp[q]; if (c0 == 0x20E3 || isPict(c0) || (c0 >= 0x1F1E6 && c0 <= 0x1F1FF)) { anyEmoji = true; break; } }
        if (!anyEmoji) {   // نص بلا إيموجي: بلا تفكيك حرف بحرف
            android.text.SpannableStringBuilder fs = new android.text.SpannableStringBuilder(raw);
            if (FontManager.isBoldMode() && fs.length() > 0) fs.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, fs.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return fs;
        }
        final boolean boldMsgs = FontManager.isBoldMode();   // الرسائل عريضة فقط عند اختيار نوع الخط «عريض»؛ عادي/نسخ/غيرهما بوزن عادي
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        int i = 0;
        int runStart = -1;   // بداية مجموعة إيموجي متتالية: تُغلَّف كلها بـ EmojiRun واحد (بدل Span لكل إيموجي) لتُقاس وتُرسم معاً بثبات
        while (i < n) {
            int c = cp[i], s = i;
            boolean emoji = false;
            if (c >= 0x1F1E6 && c <= 0x1F1FF && i + 1 < n && cp[i + 1] >= 0x1F1E6 && cp[i + 1] <= 0x1F1FF) {
                i += 2; emoji = true;
            } else if ((c == '#' || c == '*' || (c >= '0' && c <= '9'))
                    && ((i + 1 < n && cp[i + 1] == 0x20E3) || (i + 2 < n && cp[i + 1] == 0xFE0F && cp[i + 2] == 0x20E3))) {
                i += (cp[i + 1] == 0x20E3) ? 2 : 3; emoji = true;
            } else if (isPict(c)) {
                i++;
                while (true) {
                    while (i < n && isMod(cp[i])) i++;
                    if (i + 1 < n && cp[i] == 0x200D && isPict(cp[i + 1])) { i += 2; continue; }
                    break;
                }
                emoji = !(c < 0x231A && !hasVs(cp, s, i));   // © ® ™ بلا FE0F تبقى نصاً
            } else {
                i++;
            }
            int from = sb.length();
            sb.append(new String(cp, s, i - s));
            // الخط العريض يُطبَّق على الحروف فقط؛ الإيموجي تبقى نصاً عادياً فيرسمها النظام بخطه الملوّن ويلفّها مع السطر طبيعياً (حتى في الرسائل الطويلة)
            if (!boldMsgs) { /* نوع الخط ≠ عريض: لا تعريض إجباري، الرسالة تتبع خط التطبيق */ }
            else if (!emoji) { if (runStart < 0) runStart = from; }
            else if (runStart >= 0) { sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), runStart, from, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); runStart = -1; }
        }
        if (runStart >= 0) sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), runStart, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private static boolean hasVs(int[] cp, int s, int e) { for (int k = s; k < e; k++) if (cp[k] == 0xFE0F) return true; return false; }

    // ------------------------------------------------------------------ رسالة إيموجي واحد (babylonSingleEmoji / babylonApplyBigEmoji في الـ HTML)
    private static boolean isPict(int c) {
        return c == 0xA9 || c == 0xAE || c == 0x203C || c == 0x2049 || c == 0x2122 || c == 0x2139
                || (c >= 0x2194 && c <= 0x21AA) || (c >= 0x231A && c <= 0x23FF) || c == 0x24C2
                || (c >= 0x25AA && c <= 0x25FE) || (c >= 0x2600 && c <= 0x27BF) || c == 0x2934 || c == 0x2935
                || (c >= 0x2B05 && c <= 0x2B55) || c == 0x3030 || c == 0x303D || c == 0x3297 || c == 0x3299
                || (c >= 0x1F000 && c <= 0x1FAFF && !(c >= 0x1F3FB && c <= 0x1F3FF) && !(c >= 0x1F1E6 && c <= 0x1F1FF));
    }
    private static boolean isMod(int c) { return c == 0xFE0F || (c >= 0x1F3FB && c <= 0x1F3FF) || (c >= 0xE0020 && c <= 0xE007F); }

    /** يقسّم النص إلى إيموجيات (علم، keycap، رمز مع معدِّلات/ZWJ). يعيد null إن احتوى على أي شيء غير إيموجي (المسافات مسموحة) (بلا حد للعدد). */
    public static java.util.ArrayList<String> emojiClusters(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        int[] cp = cps(t);
        int n = cp.length, i = 0;
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        while (i < n) {
            int c = cp[i];
            if (c == ' ' || c == 0xA0) { i++; continue; }
            int s = i;
            if (c >= 0x1F1E6 && c <= 0x1F1FF) {                                   // علم
                if (i + 1 < n && cp[i + 1] >= 0x1F1E6 && cp[i + 1] <= 0x1F1FF) i += 2; else return null;
            } else if (c == '#' || c == '*' || (c >= '0' && c <= '9')) {          // keycap
                if (i + 1 < n && cp[i + 1] == 0x20E3) i += 2;
                else if (i + 2 < n && cp[i + 1] == 0xFE0F && cp[i + 2] == 0x20E3) i += 3;
                else return null;
            } else {
                if (!isPict(c)) return null;
                boolean vs = false;
                i++;
                while (true) {
                    while (i < n && isMod(cp[i])) { if (cp[i] == 0xFE0F) vs = true; i++; }
                    if (i + 1 < n && cp[i] == 0x200D && isPict(cp[i + 1])) { i += 2; continue; }
                    break;
                }
                if (c < 0x231A && !vs) return null;                               // © ® ™ بدون FE0F ليست إيموجي
            }
            out.add(new String(cp, s, i - s));
        }
        return out.isEmpty() ? null : out;
    }

    /** هل النص إيموجي واحد فقط؟ */
    public static boolean isSingleEmoji(String raw) {
        java.util.ArrayList<String> l = emojiClusters(raw);
        return l != null && l.size() == 1;
    }

    /** هل النص كله إيموجيات فقط (واحد أو أكثر، بلا حد)؟ */
    public static boolean isEmojiOnly(String raw) { return emojiClusters(raw) != null; }

    private static int[] cps(String t) {   // بدون String.codePoints() (API 24+)
        int[] out = new int[t.codePointCount(0, t.length())];
        for (int i = 0, k = 0; i < t.length(); k++) { int c = t.codePointAt(i); out[k] = c; i += Character.charCount(c); }
        return out;
    }

    private static int clampDp(float v, float lo, float hi) { return (int) Math.max(lo, Math.min(hi, v)); }

    /** مفتاح وسم ImageView: الإطار الثابت للإيموجي المتحرك (يستعمله MsgMenu عند اللقطة). */
    public static final int STILL_KEY = 0x7F0B1E70;

    /** ذاكرة سريعة للإيموجيات المحمّلة (LRU: تُطرد الأقدم استعمالاً فقط) — تُشارَك بين كل الرسائل. */
    private static final java.util.HashMap<String, byte[]> EMOJI_BYTES = new java.util.LinkedHashMap<String, byte[]>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, byte[]> eldest) { return size() > 120; }
    };
    /** مفتاح وسم TextView: حركة الطفو للإيموجي الأصلي (تبدأ إن فشل تحميل الصورة وظهر الأصلي). */
    public static final int IDLE_KEY = 0x7F0B1E71;

    /** هدف عرض ينتظر إيموجياً معيناً (رسالة واحدة أو أكثر تطلب نفس الإيموجي). */
    private static final class Target {
        final ImageView iv; final TextView fb; final int sizePx; final boolean animate;
        Target(ImageView iv, TextView fb, int sizePx, boolean animate) { this.iv = iv; this.fb = fb; this.sizePx = sizePx; this.animate = animate; }
    }
    /** طلبات التحميل الجارية: مفتاح الإيموجي -> كل الأهداف المنتظرة (تحميل واحد يخدم كل الرسائل). */
    private static final java.util.HashMap<String, java.util.ArrayList<Target>> PENDING = new java.util.HashMap<>();
    private static final java.util.HashSet<String> EMOJI_FAILED = new java.util.HashSet<>();

    /** الإيموجي المتحرك (Noto) من gstatic كما في الـ HTML؛ إن لم يوجد يبقى الإيموجي الأصلي بحركة خفيفة. */
    private static void loadAnimatedEmoji(final Activity a, final String emoji, final ImageView iv, final TextView fb, final int sizePx) {
        loadAnimatedEmoji(a, emoji, iv, fb, sizePx, true);
    }

    /** animate=false: يُعرض الإطار الأول ثابتاً (صورة بدقة عالية) بلا أي حركة — يُستعمل مع الإيموجيات المتعددة. */
    private static void loadAnimatedEmoji(final Activity a, final String emoji, final ImageView iv, final TextView fb, final int sizePx, final boolean animate) {
        java.util.ArrayList<ImageView> ivs = new java.util.ArrayList<>(); ivs.add(iv);
        java.util.ArrayList<TextView> fbs = new java.util.ArrayList<>(); fbs.add(fb);
        loadAnimatedEmojiGroup(a, emoji, ivs, fbs, sizePx, animate);
    }

    /** مفتاح وسم ImageView: أنيميشن نبض شكل «غير محمّل». */
    public static final int PULSE_KEY = 0x7F0B1E72;

    /** شكل «إيموجي غير محمّل»: دائرة رمادية شفافة بحجم الوجه تنبض ببطء إلى أن تصل الصورة. */
    private static void showPlaceholder(final ImageView iv) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(0x4D8794A8);
        iv.setImageDrawable(new android.graphics.drawable.InsetDrawable(g, 0.14f));
        iv.setTag(STILL_KEY, null);
        iv.setVisibility(View.VISIBLE);
        stopPlaceholder(iv);
        final android.animation.ObjectAnimator an = android.animation.ObjectAnimator.ofFloat(iv, View.ALPHA, 0.35f, 1f);
        an.setDuration(900);
        an.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        an.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        an.start();
        iv.setTag(PULSE_KEY, an);
        iv.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {   // لا يبقى النبض شغالاً بعد زوال الرسالة
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { stopPlaceholder(iv); iv.removeOnAttachStateChangeListener(this); }
        });
    }

    private static void stopPlaceholder(ImageView iv) {
        Object o = iv.getTag(PULSE_KEY);
        if (o instanceof android.animation.ObjectAnimator) ((android.animation.ObjectAnimator) o).cancel();
        iv.setTag(PULSE_KEY, null);
        iv.setAlpha(1f);
    }

    /** فشل التحميل: يظهر الإيموجي الأصلي (كان مخفياً) وتعمل حركته الخفيفة. */
    private static void showFallback(Activity a, final java.util.List<Target> ts) {
        a.runOnUiThread(() -> {
            for (Target t : ts) {
                stopPlaceholder(t.iv);
                t.iv.setImageDrawable(null);
                t.iv.setVisibility(View.GONE);
                t.fb.setVisibility(View.VISIBLE);
                Object o = t.fb.getTag(IDLE_KEY);
                if (o instanceof android.animation.ObjectAnimator && t.fb.isAttachedToWindow() && !((android.animation.ObjectAnimator) o).isStarted()) ((android.animation.ObjectAnimator) o).start();
            }
        });
    }

    /**
     * يحمّل الإيموجي مرة واحدة فقط ثم يعرضه في كل مكان يطلبه (كل الخلايا المتماثلة وكل الرسائل) دفعة واحدة.
     * حتى وصول الصورة يكون الإيموجي مخفياً تماماً (بلا ظهور للإيموجي الأصلي)؛ وإن فشل التحميل يظهر الأصلي.
     */
    private static void loadAnimatedEmojiGroup(final Activity a, final String emoji, final java.util.List<ImageView> ivs, final java.util.List<TextView> fbs, final int sizePx, final boolean animate) {
        if (android.os.Build.VERSION.SDK_INT < 28) return;   // أجهزة قديمة: يبقى الإيموجي الأصلي ظاهراً
        final StringBuilder sb = new StringBuilder();
        final java.util.ArrayList<String> tries = new java.util.ArrayList<>();
        StringBuilder noVs = new StringBuilder();
        for (int c : cps(emoji)) {
            if (sb.length() > 0) sb.append('_');
            sb.append(Integer.toHexString(c));
            if (c != 0xFE0F) { if (noVs.length() > 0) noVs.append('_'); noVs.append(Integer.toHexString(c)); }
        }
        tries.add(sb.toString());
        if (noVs.length() > 0 && !noVs.toString().equals(sb.toString())) tries.add(noVs.toString());
        final String key = tries.get(0);

        final java.util.ArrayList<Target> mine = new java.util.ArrayList<>();
        for (int k = 0; k < ivs.size(); k++) mine.add(new Target(ivs.get(k), fbs.get(k), sizePx, animate));
        for (Target t : mine) { t.fb.setVisibility(View.INVISIBLE); showPlaceholder(t.iv); }   // الإيموجي مخفي، ومكانه يعرض شكل «غير محمّل» إلى أن يصل

        boolean startThread = false, failed = false;
        synchronized (EMOJI_BYTES) {
            if (EMOJI_FAILED.contains(key)) failed = true;
            else {
                java.util.ArrayList<Target> list = PENDING.get(key);
                if (list == null) { list = new java.util.ArrayList<>(); PENDING.put(key, list); startThread = true; }
                list.addAll(mine);   // إن كان التحميل جارياً من رسالة أخرى ننضم إليه بدل طلب جديد
            }
        }
        if (failed) { showFallback(a, mine); return; }
        if (!startThread) return;

        new Thread(() -> {
            byte[] data;
            synchronized (EMOJI_BYTES) { data = EMOJI_BYTES.get(key); }
            // تخزين دائم في ذاكرة التطبيق (filesDir): لا يُمسح بمسح الكاش ولا بإغلاق التطبيق
            final java.io.File cacheFile = new java.io.File(MediaFiles.emoji(), key + ".webp");
            if (data == null && cacheFile.isFile() && cacheFile.length() > 0) {
                try {
                    java.io.FileInputStream fi = new java.io.FileInputStream(cacheFile);
                    java.io.ByteArrayOutputStream bo0 = new java.io.ByteArrayOutputStream();
                    byte[] b0 = new byte[8192]; int r0;
                    while ((r0 = fi.read(b0)) > 0) bo0.write(b0, 0, r0);
                    fi.close();
                    data = bo0.toByteArray();
                } catch (Throwable ignored) { data = null; }
            }
            if (data == null) {
                for (String code : tries) {
                    try {
                        java.net.HttpURLConnection cn = (java.net.HttpURLConnection) new java.net.URL("https://fonts.gstatic.com/s/e/notoemoji/latest/" + code + "/512.webp").openConnection();
                        cn.setConnectTimeout(6000); cn.setReadTimeout(8000);
                        if (cn.getResponseCode() != 200) continue;
                        java.io.InputStream is = cn.getInputStream();
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192]; int r;
                        while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
                        is.close();
                        data = bo.toByteArray();
                        break;
                    } catch (Throwable ignored) { }
                }
                if (data != null) {   // حفظ على القرص (كتابة مؤقتة ثم إعادة تسمية لتفادي ملف ناقص)
                    try {
                        cacheFile.getParentFile().mkdirs();
                        java.io.File tmp = new java.io.File(cacheFile.getPath() + ".tmp");
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                        fo.write(data); fo.close();
                        if (!tmp.renameTo(cacheFile)) tmp.delete();
                    } catch (Throwable ignored) { }
                }
            }
            final java.util.ArrayList<Target> all;
            synchronized (EMOJI_BYTES) {
                if (data == null) EMOJI_FAILED.add(key); else EMOJI_BYTES.put(key, data);
                all = PENDING.remove(key);
            }
            if (all == null) return;
            if (data == null) { showFallback(a, all); return; }
            try {
                final byte[] bytes = data;
                final int cnt = all.size();
                final Drawable[] ds = new Drawable[cnt];
                final Drawable[] stills = new Drawable[cnt];
                final java.util.HashMap<Integer, android.graphics.Bitmap> bmps = new java.util.HashMap<>();   // إطار ثابت: يُفك مرة لكل حجم ويُشارَك
                for (int k = 0; k < cnt; k++) {
                    final int sz = all.get(k).sizePx;
                    if (all.get(k).animate) {
                        // بلا setTargetSize للمتحرك: تصغير إطارات WebP الجزئية (delta) إلى مقاس غير صحيح يترك خطاً أفقياً/شرخاً داخل الإيموجي؛
                        // يُفك بحجمه الأصلي (512) ويتولى ImageView تصغير الإطار المركّب كاملاً فلا تظهر الدرزة.
                        ds[k] = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)));
                        // إطار ثابت للقطة الرسالة (AnimatedImageDrawable لا يُرسم على Canvas برمجي فتظهر فارغة)
                        try {
                            stills[k] = new android.graphics.drawable.BitmapDrawable(a.getResources(),
                                    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
                                            (dec, info, src) -> { dec.setTargetSize(sz, sz); dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE); }));
                        } catch (Throwable ignored) { }
                    } else {
                        android.graphics.Bitmap bm = bmps.get(sz);
                        if (bm == null) {
                            bm = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
                                    (dec, info, src) -> { dec.setTargetSize(sz, sz); dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE); });   // برمجي: حتى تُرسم في لقطة القائمة
                            bmps.put(sz, bm);
                        }
                        ds[k] = new android.graphics.drawable.BitmapDrawable(a.getResources(), bm);
                    }
                }
                a.runOnUiThread(() -> {   // كل الأهداف (كل الرسائل) تظهر معاً في نفس اللحظة
                    for (int k = 0; k < cnt; k++) {
                        Target t = all.get(k);
                        stopPlaceholder(t.iv);
                        t.iv.setImageDrawable(ds[k]);
                        t.iv.setTag(STILL_KEY, stills[k]);
                        t.iv.setVisibility(View.VISIBLE);
                        t.fb.setVisibility(View.GONE);
                        if (ds[k] instanceof android.graphics.drawable.AnimatedImageDrawable) {
                            android.graphics.drawable.AnimatedImageDrawable ad = (android.graphics.drawable.AnimatedImageDrawable) ds[k];
                            ad.setRepeatCount(android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE);
                            ad.start();
                        }
                    }
                });
            } catch (Throwable ignored) { showFallback(a, all); }
        }).start();
    }

    /** أقصى عرض (dp) متاح لمحتوى فقاعة الإيموجي: 80% من عمود المحادثة (بعد هوامش الشاشة) ناقص حشوة الفقاعة — تحفّظي حتى لا يُقصّ الإيموجي. */
    private static float emojiBubbleRoomDp(Activity a) {
        float wdp = a.getResources().getDisplayMetrics().widthPixels / d(a);
        return (wdp - 44f) * 0.8f - 8f;
    }

    /** يبني فقاعة إيموجي: بلا خلفية، إيموجي كبير (96–150dp)، كبسولة الوقت تحته، والرد بجانبه في الجهة المقابلة. */
    private static void bindEmoji(Activity a, LinearLayout b, String emoji, String quote, boolean mine, String time, int state) {
        b.setTag("bubEmoji");
        b.setBackground(null);
        b.setPadding(dp(a, 4), dp(a, 2), dp(a, 4), dp(a, 2));
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        float wdp = a.getResources().getDisplayMetrics().widthPixels / d(a);
        final int S = clampDp(wdp * 0.34f, 96, 150);
        final int natDp = clampDp(wdp * 0.26f, 72, 112);

        FrameLayout box = new FrameLayout(a);
        box.setTag("emojiBox");
        final TextView fb = new TextView(a);
        fb.setText(emoji);
        fb.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, natDp);
        fb.setIncludeFontPadding(false);
        fb.setGravity(Gravity.CENTER);
        box.addView(fb, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        final ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setVisibility(View.GONE);
        box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        // حركة خفيفة للإيموجي الأصلي (babylonEmojiIdle): تطفو للأعلى قليلاً وتميل
        final float up = d(a) * 6f;
        final android.animation.ObjectAnimator idle = android.animation.ObjectAnimator.ofPropertyValuesHolder(fb,
                android.animation.PropertyValuesHolder.ofKeyframe(View.TRANSLATION_Y,
                        android.animation.Keyframe.ofFloat(0f, 0f), android.animation.Keyframe.ofFloat(.25f, -up),
                        android.animation.Keyframe.ofFloat(.5f, 0f), android.animation.Keyframe.ofFloat(.75f, -up / 2f), android.animation.Keyframe.ofFloat(1f, 0f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.ROTATION,
                        android.animation.Keyframe.ofFloat(0f, 0f), android.animation.Keyframe.ofFloat(.25f, -4f),
                        android.animation.Keyframe.ofFloat(.5f, 0f), android.animation.Keyframe.ofFloat(.75f, 4f), android.animation.Keyframe.ofFloat(1f, 0f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_X,
                        android.animation.Keyframe.ofFloat(0f, 1f), android.animation.Keyframe.ofFloat(.25f, 1.05f),
                        android.animation.Keyframe.ofFloat(.5f, 1f), android.animation.Keyframe.ofFloat(.75f, 1.03f), android.animation.Keyframe.ofFloat(1f, 1f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_Y,
                        android.animation.Keyframe.ofFloat(0f, 1f), android.animation.Keyframe.ofFloat(.25f, 1.05f),
                        android.animation.Keyframe.ofFloat(.5f, 1f), android.animation.Keyframe.ofFloat(.75f, 1.03f), android.animation.Keyframe.ofFloat(1f, 1f)));
        idle.setDuration(2400);
        fb.setTag(IDLE_KEY, idle);   // تبدأ فقط إن فشل التحميل وظهر الإيموجي الأصلي
        idle.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        fb.post(() -> { fb.setPivotX(fb.getWidth() / 2f); fb.setPivotY(fb.getHeight() * 0.8f); });
        fb.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { if (fb.getVisibility() == View.VISIBLE && !idle.isStarted()) idle.start(); }
            @Override public void onViewDetachedFromWindow(View v) { idle.cancel(); }
        });
        loadAnimatedEmoji(a, emoji, iv, fb, (int) (S * d(a)));
        iv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, orr, ob) -> { if (iv.getVisibility() == View.VISIBLE) idle.cancel(); });

        View content = box;
        LinearLayout colRef = null;   // عمود الإيموجي (+ الوقت تحته) عند وجود اقتباس
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(dp(a, S), dp(a, S));
        if (quote != null) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            row.setGravity(Gravity.TOP);
            View q = replyQuote(a, quote, mine, b);
            q.setTag(null);
            styleEmojiQuote(a, q, mine);   // شفاف بلون الثيم نهاراً، وبلون الرمادي المزرق ليلاً
            LinearLayout.LayoutParams ql = null;
            // الوقت و✓ يكونان أسفل يسار الإيموجي نفسه (لا أسفل الاقتباس): عمود [إيموجي + وقت]، والاقتباس في حامل بارتفاع الإيموجي ومتوسّط عمودياً بالنسبة له
            colRef = new LinearLayout(a);
            colRef.setOrientation(LinearLayout.VERTICAL);
            colRef.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            colRef.addView(box, boxLp);
            FrameLayout qHold = new FrameLayout(a);
            FrameLayout.LayoutParams qfl = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL);
            qfl.setMargins(dp(a, 8), 0, dp(a, 8), 0);
            qHold.addView(q, qfl);
            int qW1 = (int) Math.max(84f, Math.min(140f, emojiBubbleRoomDp(a) - S - 16f));   // يتقلّص بدل أن يقصّ الإيموجي
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(a, qW1) + dp(a, 16), dp(a, S));
            if (mine) { row.addView(qHold, hl); row.addView(colRef, new LinearLayout.LayoutParams(-2, -2)); }   // رسائلي: الإيموجي نحو الخارج (يمين) والاقتباس للداخل
            else { row.addView(colRef, new LinearLayout.LayoutParams(-2, -2)); row.addView(qHold, hl); }
            content = row;
            b.addView(content, new LinearLayout.LayoutParams(-2, -2));
        } else b.addView(content, boxLp);

        LinearLayout meta = metaRow(a, mine, time, state);
        meta.setBackground(rounded(0x33000000, dp(a, 10)));
        meta.setPadding(dp(a, 8), dp(a, 1), dp(a, 8), dp(a, 1));
        for (int i = 0; i < meta.getChildCount(); i++) {
            View c = meta.getChildAt(i);
            if (c instanceof TextView) { c.setTag("mmEmoji"); ((TextView) c).setTextColor(0xFFFFFFFF); ((TextView) c).setTextSize(10.5f); }
        }
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.gravity = Gravity.RIGHT; ml.topMargin = -dp(a, 2); ml.rightMargin = dp(a, 2);   // الوقت والعلامة أقصى يمين رسالة الإيموجي (والتفاعل أقصى اليسار)
        meta.setLayoutParams(ml);
        meta.setTag("emojiMeta");   // التفاعلات تُوضع بجانبه في نفس السطر
        if (colRef != null) colRef.addView(meta); else b.addView(meta);
    }

    /** إيموجيات متعددة (مثل 😂😂🤣): بلا فقاعة ولا خلفية؛ الحجم يصغر مع زيادة العدد، وكبسولة الوقت تحتها. */
    private static void bindEmojiRow(Activity a, LinearLayout b, java.util.ArrayList<String> ems, String quote, boolean mine, String time, int state) {
        b.setTag("bubEmoji");
        b.setBackground(null);
        b.setPadding(dp(a, 8), dp(a, 4), dp(a, 8), dp(a, 4));   // التضليل والإطار يحيطان بكل الإيموجيات كرسالة واحدة
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        int n = ems.size();
        float wdp = a.getResources().getDisplayMetrics().widthPixels / d(a) - 44f;   // عرض عمود المحادثة الفعلي (بعد هوامش الشاشة)
        int sz = n == 2 ? 62 : n == 3 ? 52 : n <= 5 ? 42 : 34;
        final int perRowMax = 10;                                      // حتى 10 في السطر الواحد (يصغر ليتسع)، وما زاد ينزل لسطر جديد
        int perRow = Math.min(n, perRowMax);
        final int QMIN = 84, QMAX = 140, QMARG = 16;   // عرض الاقتباس: أدنى/أقصى + هوامشه (8+8)
        float emojiRoom = wdp * 0.8f - 16f - 4f;   // العرض المتاح للإيموجيات (الاقتباس صار فوقها فلا يحجز عرضاً)
        sz = clampDp(Math.min(sz, emojiRoom / perRow * 0.95f), 24, sz);
        // الإيموجيات الكثيرة (6 فأكثر) أكبر بـ 3dp: الحد الأدنى 23dp (كان 20) وتُضاف 3dp لحجمها
        final int more = n > 5 ? 3 : 0;
        sz = Math.max(20 + more, sz - 8 + more);
        // مع اقتباس بجانبها كان الحدّ الأدنى للحجم (24 ثم 20dp) يتجاوز المتاح فيُقصّ آخر إيموجي في السطر:
        // بدل تصغيرها أكثر، يقلّ عدد الإيموجيات في السطر الواحد وينزل الباقي لسطر جديد حتى يتّسع السطر كله.
        while (perRow > 1 && perRow * sz > emojiRoom) perRow--;
        // كل الإيموجيات (10 أو 10000) = عنصر واجهة واحد يرسمها بنفسه على Canvas؛ الصورة تُحمَّل مرة لكل نوع إيموجي وتُشارَك
        final EmojiGrid box = new EmojiGrid(a, ems, dp(a, sz), perRow);
        box.setTag("emojiRowBox");   // بلا حركة ظهور/طفو
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(-2, -2);
        noTouch(box);   // كل الإيموجيات وحدة واحدة: لا يلتقط أي إيموجي النقر لوحده

        LinearLayout meta = metaRow(a, mine, time, state);
        meta.setBackground(rounded(0x33000000, dp(a, 10)));
        meta.setPadding(dp(a, 8), dp(a, 1), dp(a, 8), dp(a, 1));
        for (int i = 0; i < meta.getChildCount(); i++) {
            View c = meta.getChildAt(i);
            if (c instanceof TextView) { c.setTag("mmEmoji"); ((TextView) c).setTextColor(0xFFFFFFFF); ((TextView) c).setTextSize(10.5f); }
        }
        // مثل تيليجرام: الوقت و✓ أسفل الإيموجيات عند حافتها اليمنى، والاقتباس فوقها عند اليسار، بمسافات نسبية لحجم الإيموجي
        // خلية الإيموجي فيها هامش فارغ حول الرسم (~12% من الحجم)؛ المسافات هنا قريبة جداً كي لا تبتعد الكبسولة والاقتباس (كرسالة الإيموجي الواحد: -2dp)
        final int gapQ = dp(a, 2);                                // اقتباس ← إيموجيات
        final int gapT = -dp(a, 2);                               // إيموجيات ← الوقت
        final int indent = dp(a, clampDp(sz * 0.40f, 6, 16));     // إزاحة الإيموجيات عن بداية الاقتباس
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.gravity = Gravity.RIGHT; ml.topMargin = gapT; ml.rightMargin = dp(a, 2);
        meta.setLayoutParams(ml);
        meta.setTag("emojiMeta");   // التفاعلات تُوضع على يساره في نفس السطر

        if (quote != null) {
            // عمود واحد: [اقتباس] ثم [إيموجيات] ثم [وقت ✓]؛ الاقتباس عند اليسار، والوقت عند اليمين أسفل الإيموجيات
            View q = replyQuote(a, quote, mine, b);
            q.setTag(null);
            styleEmojiQuote(a, q, mine);
            LinearLayout colRef = new LinearLayout(a);
            colRef.setOrientation(LinearLayout.VERTICAL);
            colRef.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            final int emojiPx = Math.min(n, perRow) * dp(a, sz) + indent;
            QuoteCap qCap = new QuoteCap(a, emojiPx);   // عرض الاقتباس لا يتجاوز عرض كتلة الإيموجي
            qCap.addView(q, new FrameLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-2, -2);
            qlp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;   // رسائلي: الاقتباس فوق الإيموجيات من جهة اليمين
            colRef.addView(qCap, qlp);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
            bl.gravity = Gravity.LEFT; bl.leftMargin = indent; bl.topMargin = gapQ;
            colRef.addView(box, bl);
            colRef.addView(meta);
            b.addView(colRef, new LinearLayout.LayoutParams(-2, -2));
        } else {
            b.addView(box, boxLp);
            b.addView(meta);
        }
    }

    /**
     * سطر (كبسولة الوقت | كبسولة التفاعل) لرسائل الإيموجي. لا تتراكب الكبسولتان أبداً:
     * يتسع السطر ليضمّ الاثنين مع فاصل، فإن لم يتسع العرض المتاح نزلت كبسولة التفاعل تحت الوقت.
     * الوقت عند الحافة metaRight (يمين/يسار) والتفاعل عند الحافة المقابلة.
     */
    public static final class MetaReactRow extends android.view.ViewGroup {
        public final boolean metaRight;
        private final int gap;
        private boolean stacked;

        public MetaReactRow(Context c, boolean metaRight) {
            super(c);
            this.metaRight = metaRight;
            this.gap = Math.round(8f * c.getResources().getDisplayMetrics().density);
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            setClipChildren(false);
            setClipToPadding(false);
        }

        @Override protected LayoutParams generateDefaultLayoutParams() { return new MarginLayoutParams(-2, -2); }
        @Override public LayoutParams generateLayoutParams(android.util.AttributeSet as) { return new MarginLayoutParams(getContext(), as); }
        @Override protected LayoutParams generateLayoutParams(LayoutParams p) { return p instanceof MarginLayoutParams ? p : new MarginLayoutParams(p); }
        @Override protected boolean checkLayoutParams(LayoutParams p) { return p instanceof MarginLayoutParams; }

        private View metaView() { return findViewWithTag("emojiMeta"); }
        private View reactView() { return findViewWithTag("reactRow"); }

        /** عرض (مع هوامش) كتلة الإيموجي الشقيقة في نفس الأب؛ تُقاس قبل هذا السطر لأنها أُضيفت قبله. */
        private int emojiBlockWidth() {
            if (!(getParent() instanceof ViewGroup)) return 0;
            ViewGroup p = (ViewGroup) getParent();
            for (int i = 0; i < p.getChildCount(); i++) {
                View c = p.getChildAt(i);
                if (c == this) continue;
                Object tg = c.getTag();
                if ("emojiRowBox".equals(tg) || "emojiBox".equals(tg)) {
                    int w = c.getMeasuredWidth();
                    if (c.getLayoutParams() instanceof MarginLayoutParams) { MarginLayoutParams lp = (MarginLayoutParams) c.getLayoutParams(); w += lp.leftMargin + lp.rightMargin; }
                    return w;
                }
            }
            return 0;
        }

        private int outerW(View v) { MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams(); return v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin; }
        private int outerH(View v) { MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams(); return v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin; }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            View m = metaView(), r = reactView();
            int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            int mw = 0, mh = 0, rw = 0, rh = 0;
            if (m != null && m.getVisibility() != GONE) { m.measure(spec, spec); mw = outerW(m); mh = outerH(m); }
            if (r != null && r.getVisibility() != GONE) { r.measure(spec, spec); rw = outerW(r); rh = outerH(r); }
            int single = mw + (rw > 0 ? (mw > 0 ? gap : 0) + rw : 0);
            int target = Math.max(single, emojiBlockWidth());   // يتمدّد بعرض كتلة الإيموجي: الوقت أقصى اليمين والتفاعل أقصى اليسار
            int mode = View.MeasureSpec.getMode(wSpec), size = View.MeasureSpec.getSize(wSpec);
            int width = mode == View.MeasureSpec.EXACTLY ? size : mode == View.MeasureSpec.AT_MOST ? Math.min(target, size) : target;
            stacked = mw > 0 && rw > 0 && width < single;
            int height = stacked ? mh + rh : Math.max(mh, rh);
            setMeasuredDimension(resolveSize(width, wSpec), resolveSize(height, hSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int rr, int b) {
            View m = metaView(), r = reactView();
            int w = rr - l, h = b - t;
            View first = (m != null && m.getVisibility() != GONE) ? m : null;
            View second = (r != null && r.getVisibility() != GONE) ? r : null;
            if (first != null) {
                MarginLayoutParams lp = (MarginLayoutParams) first.getLayoutParams();
                int x = metaRight ? w - lp.rightMargin - first.getMeasuredWidth() : lp.leftMargin;
                int y = stacked ? lp.topMargin : lp.topMargin + Math.max(0, (h - outerH(first)) / 2);
                first.layout(x, y, x + first.getMeasuredWidth(), y + first.getMeasuredHeight());
            }
            if (second != null) {
                MarginLayoutParams lp = (MarginLayoutParams) second.getLayoutParams();
                int x = metaRight ? lp.leftMargin : w - lp.rightMargin - second.getMeasuredWidth();
                int y = stacked && first != null ? outerH(first) + lp.topMargin : lp.topMargin + Math.max(0, (h - outerH(second)) / 2);
                second.layout(x, y, x + second.getMeasuredWidth(), y + second.getMeasuredHeight());
            }
        }
    }

    /** كل إيموجيات الرسالة في View واحد: يرسم الصفوف مباشرة (بدون View لكل إيموجي) ويشارك صورة واحدة لكل نوع. */
    private static final class EmojiGrid extends View {
        private final java.util.ArrayList<String> ems;
        private final int sz, perRow, rows;
        private final java.util.HashMap<String, android.graphics.Bitmap> bmps = new java.util.HashMap<>();
        private final java.util.HashSet<String> failed = new java.util.HashSet<>();
        private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect dst = new Rect();

        EmojiGrid(Activity a, java.util.ArrayList<String> ems, int sizePx, int perRow) {
            super(a);
            this.ems = ems; this.sz = sizePx; this.perRow = Math.max(1, perRow);
            this.rows = (ems.size() + this.perRow - 1) / this.perRow;
            tp.setTextSize(sizePx * 0.75f); tp.setTextAlign(Paint.Align.CENTER);
            ph.setColor(0x4D8794A8);
            // كان يُرسم أول إطار من صورة Noto المتحركة، وهو إطار البداية وليس الشكل النهائي (😭 يظهر كأنه 🥹 بلا دموع).
            // الآن يُرسم الإيموجي نفسه بخط النظام (Noto) فيطابق ما أُرسل تماماً.
            failed.addAll(ems);
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(Math.min(ems.size(), perRow) * sz, rows * sz);
        }

        @Override protected void onDraw(Canvas c) {
            Rect clip = c.getClipBounds();
            int first = Math.max(0, clip.top / sz), last = Math.min(rows - 1, clip.bottom / sz);
            for (int r = first; r <= last; r++) {
                for (int col = 0; col < perRow; col++) {
                    int k = r * perRow + col;
                    if (k >= ems.size()) break;
                    String e = ems.get(k);
                    int x = col * sz, y = r * sz;
                    android.graphics.Bitmap bm = bmps.get(e);
                    if (bm != null) { dst.set(x, y, x + sz, y + sz); c.drawBitmap(bm, null, dst, bp); }
                    else if (failed.contains(e)) {
                        Paint.FontMetrics fm = tp.getFontMetrics();
                        c.drawText(e, x + sz / 2f, y + sz / 2f - (fm.ascent + fm.descent) / 2f, tp);
                    } else {
                        float in = sz * 0.14f;
                        c.drawOval(x + in, y + in, x + sz - in, y + sz - in, ph);
                    }
                }
            }
        }
    }

    interface BmpCb { void done(android.graphics.Bitmap bm); }
    private static final java.util.LinkedHashMap<String, android.graphics.Bitmap> GRID_BMPS = new java.util.LinkedHashMap<String, android.graphics.Bitmap>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, android.graphics.Bitmap> eldest) { return size() > 64; }
    };
    private static final java.util.HashMap<String, java.util.ArrayList<BmpCb>> GRID_PENDING = new java.util.HashMap<>();

    /** يعيد صورة الإيموجي بحجم sizePx عبر callback على الخيط الرئيسي (null عند الفشل). مرة واحدة لكل نوع وحجم. */
    private static void loadEmojiBitmap(final Activity a, final String emoji, final int sizePx, final BmpCb cb) {
        if (android.os.Build.VERSION.SDK_INT < 28) { cb.done(null); return; }
        final String ck = emoji + "@" + sizePx;
        android.graphics.Bitmap hit;
        boolean start = false;
        synchronized (GRID_BMPS) {
            hit = GRID_BMPS.get(ck);
            if (hit == null) {
                java.util.ArrayList<BmpCb> l = GRID_PENDING.get(ck);
                if (l == null) { l = new java.util.ArrayList<>(); GRID_PENDING.put(ck, l); start = true; }
                l.add(cb);
            }
        }
        if (hit != null) { cb.done(hit); return; }
        if (!start) return;
        new Thread(() -> {
            android.graphics.Bitmap bm = null;
            try {
                byte[] data = emojiBytes(emoji);
                if (data != null) bm = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data)),
                        (dec, info, src) -> { dec.setTargetSize(sizePx, sizePx); dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE); });
            } catch (Throwable ignored) { }
            final android.graphics.Bitmap fbm = bm;
            final java.util.ArrayList<BmpCb> cbs;
            synchronized (GRID_BMPS) { if (fbm != null) GRID_BMPS.put(ck, fbm); cbs = GRID_PENDING.remove(ck); }
            if (cbs == null) return;
            a.runOnUiThread(() -> { for (BmpCb c : cbs) c.done(fbm); });
        }).start();
    }

    /** بايتات صورة الإيموجي: ذاكرة ← قرص ← شبكة (نفس مصدر وكاش الإيموجي المفرد). */
    private static byte[] emojiBytes(String emoji) {
        StringBuilder sb = new StringBuilder(), noVs = new StringBuilder();
        for (int c : cps(emoji)) {
            if (sb.length() > 0) sb.append('_');
            sb.append(Integer.toHexString(c));
            if (c != 0xFE0F) { if (noVs.length() > 0) noVs.append('_'); noVs.append(Integer.toHexString(c)); }
        }
        java.util.ArrayList<String> tries = new java.util.ArrayList<>();
        tries.add(sb.toString());
        if (noVs.length() > 0 && !noVs.toString().equals(sb.toString())) tries.add(noVs.toString());
        final String key = tries.get(0);
        byte[] data;
        synchronized (EMOJI_BYTES) { if (EMOJI_FAILED.contains(key)) return null; data = EMOJI_BYTES.get(key); }
        if (data != null) return data;
        java.io.File cacheFile = new java.io.File(MediaFiles.emoji(), key + ".webp");
        if (cacheFile.isFile() && cacheFile.length() > 0) {
            try {
                java.io.FileInputStream fi = new java.io.FileInputStream(cacheFile);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int r;
                while ((r = fi.read(buf)) > 0) bo.write(buf, 0, r);
                fi.close();
                data = bo.toByteArray();
            } catch (Throwable ignored) { data = null; }
        }
        if (data == null) {
            for (String code : tries) {
                try {
                    java.net.HttpURLConnection cn = (java.net.HttpURLConnection) new java.net.URL("https://fonts.gstatic.com/s/e/notoemoji/latest/" + code + "/512.webp").openConnection();
                    cn.setConnectTimeout(6000); cn.setReadTimeout(8000);
                    if (cn.getResponseCode() != 200) continue;
                    java.io.InputStream is = cn.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int r;
                    while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
                    is.close();
                    data = bo.toByteArray();
                    break;
                } catch (Throwable ignored) { }
            }
            if (data != null) {
                try {
                    cacheFile.getParentFile().mkdirs();
                    java.io.File tmp = new java.io.File(cacheFile.getPath() + ".tmp");
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                    fo.write(data); fo.close();
                    if (!tmp.renameTo(cacheFile)) tmp.delete();
                } catch (Throwable ignored) { }
            }
        }
        synchronized (EMOJI_BYTES) { if (data == null) EMOJI_FAILED.add(key); else EMOJI_BYTES.put(key, data); }
        return data;
    }

    /** حاوية تحدّ عرض الاقتباس بعرض كتلة الإيموجي (يلتفّ النص بدل أن يوسّع الرسالة). */
    private static final class QuoteCap extends FrameLayout {
        private final int maxPx;
        QuoteCap(Activity a, int maxPx) { super(a); this.maxPx = maxPx; }
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int cap = w > 0 ? Math.min(w, maxPx) : maxPx;
            super.onMeasure(MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST), hSpec);
        }
    }

    private static int blendC(int c1, int c2, float t) {
        int r = (int) (((c1 >> 16) & 255) * (1 - t) + ((c2 >> 16) & 255) * t);
        int g = (int) (((c1 >> 8) & 255) * (1 - t) + ((c2 >> 8) & 255) * t);
        int b = (int) ((c1 & 255) * (1 - t) + (c2 & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** اقتباس رسالة الإيموجي (بلا فقاعة): نهاراً خلفية شفافة بلون الثيم (accent) مع حد خفيف ونص داكن مقروء، وليلاً الرمادي المزرق السابق. */
    private static void styleEmojiQuote(Activity a, View q, boolean mine) {
        final int r = dp(a, 14);
        if (Tk.chatDark) {
            q.setBackground(rounded(0x598794A8, r));
            q.setAlpha(0.8f);
        } else {
            int accent = Tk.chatPal != null ? Tk.chatPal.accent : 0xFF9B7410;
            int base = Tk.chatPal != null ? (Tk.chatPal.chatBg | 0xFF000000) : (Tk.BAB_BG | 0xFF000000);   // خلفية المحادثة النهارية
            int fill = Tk.chatPal != null ? Tk.chatPal.other : Tk.BAB_FIELD;                                 // حقل فاتح من الثيم نفسه
            int tint = blendC(fill | 0xFF000000, accent | 0xFF000000, 0.16f);                              // مزيج معتم: لا رمادي ولا شفافية تتداخل مع الخلفية
            android.graphics.drawable.GradientDrawable g = rounded(tint, r);
            g.setStroke(dp(a, 1), blendC(base, accent | 0xFF000000, 0.38f));
            q.setBackground(g);
            q.setAlpha(1f);
        }
        clipRound(q, r);   // الخط الجانبي يتبع استدارة الحقل
        recolorQuote(q);
        if (!Tk.chatDark) blackenQuoteName(q);   // رسالة إيموجي فقط: «أنت» / الاسم أسود (في هذه الحالة فقط)
    }

    /** اسم الاقتباس (أنت / الاسم) أسود ثابت؛ يُستعمل فقط لاقتباس رسائل الإيموجي (بلا فقاعة). */
    private static void blackenQuoteName(View v) {
        if (v instanceof QuoteName) {
            QuoteName n = (QuoteName) v;
            n.keepWhite = false;
            n.setTag("rqnO");   // الوسم يعطي الأسود نهاراً حتى عند إعادة تطبيق الثيم
            n.setTextColor(0xFF000000);
            n.setShadowLayer(0f, 0f, 0f, 0);
        } else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) blackenQuoteName(g.getChildAt(i));
        }
    }

    private static void whitenQuoteBody(View v) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (!(t instanceof QuoteName)) {
                t.setTextColor(0xF2FFFFFF);
                for (android.graphics.drawable.Drawable d : t.getCompoundDrawables()) if (d != null) d.setColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        } else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) whitenQuoteBody(g.getChildAt(i));
        } else if (v.getTag() == null && v.getLayoutParams() != null && v.getLayoutParams().width == dp(v.getContext(), 3)) {
            v.setBackgroundColor(0xFFFFFFFF);   // الخط الجانبي أبيض
        }
    }

    /** يجعل كل أبناء العرض غير قابلين للنقر/التركيز فيذهب النقر والتحديد للرسالة كلها. */
    private static void noTouch(View v) {
        v.setClickable(false); v.setLongClickable(false); v.setFocusable(false);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) noTouch(g.getChildAt(i));
        }
    }

    /** يقصّ العنصر وأبناءه بحواف مستديرة (ليتبع هامش الرد استدارة حقل الرد). */
    private static void clipRound(View v, final int r) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View x, android.graphics.Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), r); }
        });
    }

    private static android.graphics.drawable.GradientDrawable rounded(int color, int r) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color); g.setCornerRadius(r);
        return g;
    }

    /** ألوان اقتباس الرد فوق خلفية الشات: بابل = نص أبيض بظل واسم/خط ذهبي؛ بقية الثيمات = لون الثيم (accent للاسم والخط والأيقونة، وlون نص الطرف الآخر للنص). */
    private static void recolorQuote(View q) {
        final boolean th = Tk.chatPal != null;
        if (q instanceof TextView) {
            TextView t = (TextView) q;
            t.setTag(null);
            if (th) {
                t.setTextColor(Tk.chatPal.textOther);
                t.setShadowLayer(0f, 0f, 0f, 0);
                for (android.graphics.drawable.Drawable d : t.getCompoundDrawables())
                    if (d != null) d.setColorFilter(Tk.rqAccent(false), android.graphics.PorterDuff.Mode.SRC_IN);
            } else if (!Tk.chatDark) { t.setTextColor(0xFF4A3B12); t.setShadowLayer(0f, 0f, 0f, 0); }   // بابل نهاري: نص بني داكن
            else { t.setTextColor(0xFFFFFFFF); t.setShadowLayer(3f, 0f, 1f, 0x8C000000); }
        } else if (q instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) q;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                Object tg = c.getTag();
                if (tg != null && String.valueOf(tg).startsWith("rqn") && c instanceof TextView) {
                    final boolean mineName = "rqnM".equals(String.valueOf(tg));
                    c.setTag(null);
                    if (mineName) { ((TextView) c).setTextColor(0xFFFFFFFF); ((TextView) c).setShadowLayer(0f, 0f, 0f, 0); }   // أنا من ردّ: الاسم أبيض
                    else if (!Tk.chatDark) { ((TextView) c).setTextColor(0xFF000000); ((TextView) c).setShadowLayer(0f, 0f, 0f, 0); }   // نهاري (كل الثيمات): اسم الاقتباس («أنت») أسود
                    else if (th) { ((TextView) c).setTextColor(Tk.rqAccent(false)); ((TextView) c).setShadowLayer(0f, 0f, 0f, 0); }
                    else { ((TextView) c).setTextColor(0xFFF0D37A); ((TextView) c).setShadowLayer(3f, 0f, 1f, 0x8C000000); }
                }
                else if (tg != null && String.valueOf(tg).startsWith("rqb")) { c.setTag(null); c.setBackgroundColor(th ? Tk.rqAccent(false) : (Tk.chatDark ? 0xFFF0D37A : 0xFF9B7410)); }
                else recolorQuote(c);
            }
        }
    }

    /** ظهور رسالة إيموجي جديدة: تكبر مع دوران وارتداد (babylonEmojiPop). */
    public static void popEmoji(View bubble) {
        if (bubble == null) return;
        View box = bubble.findViewWithTag("emojiBox");
        if (box == null) return;
        box.setPivotX(box.getWidth() / 2f); box.setPivotY(box.getHeight() / 2f);
        android.animation.ObjectAnimator an = android.animation.ObjectAnimator.ofPropertyValuesHolder(box,
                android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_X, android.animation.Keyframe.ofFloat(0f, .15f), android.animation.Keyframe.ofFloat(.6f, 1.18f), android.animation.Keyframe.ofFloat(1f, 1f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_Y, android.animation.Keyframe.ofFloat(0f, .15f), android.animation.Keyframe.ofFloat(.6f, 1.18f), android.animation.Keyframe.ofFloat(1f, 1f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.ROTATION, android.animation.Keyframe.ofFloat(0f, -18f), android.animation.Keyframe.ofFloat(.6f, 6f), android.animation.Keyframe.ofFloat(1f, 0f)),
                android.animation.PropertyValuesHolder.ofKeyframe(View.ALPHA, android.animation.Keyframe.ofFloat(0f, 0f), android.animation.Keyframe.ofFloat(.6f, 1f), android.animation.Keyframe.ofFloat(1f, 1f)));
        an.setDuration(600);
        an.start();
    }


    // ------------------------------------------------------------------ رسالة ملف (بطاقة .file-card في الـ HTML)
    /** امتداد الملف بحروف كبيرة (حتى 5 رموز) أو FILE (extOf في الـ HTML). */
    public static String fileExt(String name) {
        if (name != null) {
            int i = name.lastIndexOf('.');
            if (i >= 0 && i < name.length() - 1) {
                String e = name.substring(i + 1);
                if (e.length() <= 5 && e.matches("[A-Za-z0-9]+")) return e.toUpperCase(java.util.Locale.US);
            }
        }
        return "FILE";
    }

    /** حجم الملف مقروءاً: B / KB / MB (fmtSize في الـ HTML). */
    public static String fileSizeLabel(long n) {
        if (n < 0) n = 0;
        if (n < 1024) return n + " B";
        if (n < 1048576) return String.format(java.util.Locale.US, n < 10240 ? "%.1f KB" : "%.0f KB", n / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
    }

    /**
     * فقاعة ملف مطابقة لـ .file-card: مربع امتداد 44dp بانحناء 12 (خلفية رمادية شفافة) + الاسم بالخط العريض سطراً واحداً
     * + الحجم تحته، ثم صف الوقت. تحمل الوسم "fileCard" على صف البطاقة (للنقر) ويمكن تحديث الحجم عبر {@link #fileSizeView}.
     */
    public static LinearLayout fileBubble(Activity a, String name, String sizeText, boolean mine, String time, int state, String quote) {
        LinearLayout b = new Bub(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setTag(mine ? "bubMine" : "bubOther");
        b.setPadding(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 5));
        b.setMinimumWidth(dp(a, 230));
        b.setGravity(Gravity.START | Gravity.TOP);
        b.setContentDescription("\uD83D\uDCCE " + name);
        if (quote != null) b.addView(replyQuote(a, quote, mine, null));

        LinearLayout card = new LinearLayout(a);
        card.setTag("fileCard");
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);   // المربع في اليمين ثم الاسم والحجم (صفحة RTL)
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(a, 2), dp(a, 2), dp(a, 2), dp(a, 4));

        android.widget.FrameLayout ico = new android.widget.FrameLayout(a);
        android.graphics.drawable.GradientDrawable ig = new android.graphics.drawable.GradientDrawable();
        ig.setColor(0x337F8CA0); ig.setCornerRadius(dp(a, 12));   // rgba(127,140,160,.2)
        ico.setBackground(ig);
        TextView ext = new TextView(a);
        ext.setText(fileExt(name));
        ext.setTextSize(9.5f);
        ext.setTypeface(null, android.graphics.Typeface.BOLD);
        ext.setLetterSpacing(0.03f);
        ext.setTextDirection(View.TEXT_DIRECTION_LTR);
        ext.setIncludeFontPadding(false);
        ext.setGravity(Gravity.CENTER);
        ext.setTag(mine ? "mtM" : "mtO");
        ico.addView(ext, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        card.addView(ico, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView nm = new TextView(a);
        nm.setText(name);
        nm.setTextSize(14);
        nm.setTypeface(null, android.graphics.Typeface.BOLD);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        nm.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        nm.setTag(mine ? "mtM" : "mtO");
        body.addView(nm, new LinearLayout.LayoutParams(-1, -2));
        TextView sz = new TextView(a);
        sz.setText(sizeText);
        sz.setTextSize(11.5f);
        sz.setTextDirection(View.TEXT_DIRECTION_LTR);
        sz.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        if (mine) sz.setTypeface(null, android.graphics.Typeface.BOLD);   // .msg-bubble.mine .fc-size: أبيض عريض
        sz.setTag(mine ? "mmM" : "mmO");
        sz.setIncludeFontPadding(false);
        LinearLayout.LayoutParams szl = new LinearLayout.LayoutParams(-1, -2);
        szl.topMargin = dp(a, 2);
        body.addView(sz, szl);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -2, 1f);
        bl.setMarginStart(dp(a, 10));
        card.addView(body, bl);
        b.addView(card, new LinearLayout.LayoutParams(-1, -2));
        b.addView(metaRow(a, mine, time, state));
        return b;
    }

    /** سطر الحجم داخل فقاعة الملف (لعرض تقدّم الرفع «٠ B / ٣ MB»). */
    public static TextView fileSizeView(View bubble) {
        View c = bubble.findViewWithTag("fileCard");
        if (c instanceof LinearLayout && ((LinearLayout) c).getChildCount() > 1) {
            View body = ((LinearLayout) c).getChildAt(1);
            if (body instanceof LinearLayout && ((LinearLayout) body).getChildCount() > 1) {
                View t = ((LinearLayout) body).getChildAt(1);
                if (t instanceof TextView) return (TextView) t;
            }
        }
        return null;
    }

    public static View fileCardView(View bubble) { return bubble.findViewWithTag("fileCard"); }

    public static LinearLayout metaRow(Activity a, boolean mine, String time, int state) {
        LinearLayout m = new LinearLayout(a);
        m.setOrientation(LinearLayout.HORIZONTAL);
        m.setGravity(Gravity.CENTER_VERTICAL);
        m.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.START;
        m.setLayoutParams(lp);
        TextView tm = new TextView(a);
        tm.setText(time);
        tm.setTextSize(11);
        tm.setTag(mine ? "mmM" : "mmO");
        tm.setIncludeFontPadding(false);
        m.addView(tm);
        if (mine) {
            ImageView tick = new ImageView(a);
            tick.setTag("tick");
            tick.setImageDrawable(new TickDrawable(a, state, 0, Tk.tickColor(state)));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
            tl.setMarginStart(dp(a, 3));
            m.addView(tick, tl);
        }
        return m;
    }

    public static void setState(View bubble, int state) {
        View t = bubble.findViewWithTag("tick");
        if (t instanceof ImageView) ((ImageView) t).setImageDrawable(new TickDrawable(t.getContext(), state, 0, Tk.tickColor(state)));
    }

    /** اقتباس الرد داخل الرسالة مطابق لـ .reply-quote: خلفية خفيفة، حواف 10، حشوة 5×9، خط ذهبي 3dp على اليمين، سطر واحد، محاذاة يمين. */
    /** اسم/عنوان اقتباس الرد («أنت» / «رد على قصتك»): في النهاري لا يُرسم أبيض أبداً مهما أُعيد تلوينه (يتحول للأسود). */
    private static final class QuoteName extends TextView {
        boolean keepWhite;   // ردّي أنا: يبقى أبيض
        QuoteName(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            if (!Tk.chatDark && !keepWhite) {
                int col = getCurrentTextColor();
                if ((col & 0xFF) > 0xD0 && ((col >> 8) & 0xFF) > 0xD0 && ((col >> 16) & 0xFF) > 0xD0) { setTextColor(0xFF000000); setShadowLayer(0f, 0f, 0f, 0); }
            }
            super.onDraw(c);
        }
    }

    private static View replyQuote(Activity a, String quote, boolean mine, final View owner) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        box.setTag(mine ? "rqM" : "rqO");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 0, 0, dp(a, 4));
        box.setLayoutParams(lp);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(a, 9), dp(a, 5), dp(a, 9), dp(a, 5));
        String qName = null, qText = quote, qId = "", qKind = "";
        int sep = quote.indexOf('\u0001');
        if (sep >= 0) { qName = quote.substring(0, sep); qText = quote.substring(sep + 1); }
        int s2 = qText.indexOf('\u0002');
        if (s2 >= 0) {
            String[] pr = qText.split("\u0002", -1);
            qText = pr[0];
            if (pr.length > 1) qId = pr[1];
            if (pr.length > 2) qKind = pr[2];
        }
        if (qName != null && qName.length() > 0) {      // .reply-quote-name: سطر الاسم فوق نص الاقتباس
            QuoteName qn = new QuoteName(a);
            qn.keepWhite = mine;
            qn.setText(qName);
            qn.setTextSize(11f);
            qn.setSingleLine(true);
            qn.setEllipsize(android.text.TextUtils.TruncateAt.END);
            qn.setGravity(Gravity.RIGHT);
            qn.setTypeface(null, android.graphics.Typeface.BOLD);
            qn.setTag(mine ? "rqnM" : "rqnO");
            if (mine) { qn.setTextColor(0xFFFFFFFF); qn.setShadowLayer(0f, 0f, 0f, 0); }   // أنا من ردّ: «أنت» / اسم الطرف الآخر أبيض
            else if (!Tk.chatDark) qn.setTextColor(0xFF000000);   // نهاري: أسود من البداية (لا يظهر أبيض قبل تطبيق الوسم)
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
            nl.bottomMargin = dp(a, 2);
            qn.setIncludeFontPadding(false);
            if (!"أنت".equals(qName.trim())) {
                try {
                    android.graphics.drawable.Drawable _qd = SearchPage.Seal.drawable(a, dp(a, 13));
                    if (_qd != null) {
                        qn.setCompoundDrawablePadding(dp(a, 4));
                        qn.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, _qd, null);
                    }
                } catch (Throwable _ignored) {
                    try { SearchPage.Seal.live(qn); } catch (Throwable _ignored2) { }
                }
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
