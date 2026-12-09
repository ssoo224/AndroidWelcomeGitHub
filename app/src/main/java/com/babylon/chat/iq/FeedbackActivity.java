package com.babylon.chat.iq;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

/**
 * اقتراح إضافات أو إرسال مشكلة: يكتب المستخدم ملاحظته، وزر واحد يفتح تطبيق البريد برسالة جاهزة
 * (الموضوع والنص ومعلومات الجهاز ولقطة اختيارية) موجّهة مباشرة إلى بريد الدعم.
 */
public class FeedbackActivity extends Activity {

    /** بريد استقبال الملاحظات والاقتراحات: غيّره هنا فقط عند الحاجة. */
    private static final String EMAIL = "anldheb429@gmail.com";
    private static final int REQ_ATTACH = 4401;

    static void open(Activity from) { from.startActivity(new Intent(from, FeedbackActivity.class)); }

    private boolean dark;
    private UiKit.Pal p;
    private int sel = 0;
    private boolean infoOn = true;
    private Uri attach;
    private EditText input;
    private TextView attachBtn, infoToggle;
    private final TextView[] chips = new TextView[3];

    private static final String[] TYPES = {"اقتراح", "مشكلة", "ملاحظة عامة"};
    private static final String[] HINTS = {
            "اكتب الميزة أو التعديل اللي تتمنى نضيفه للتطبيق...",
            "اشرح المشكلة: شنو صار؟ وين صارت؟ وكيف نكررها؟",
            "اكتب ملاحظاتك العامة عن التطبيق..."};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dark = AuthTheme.isDark(this);
        p = new UiKit.Pal(dark);
        UiKit.immersive(this, dark);

        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(p.bg);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        final int pad = UiKit.dp(this, 18);
        col.setPadding(pad, pad, pad, pad);

        // ---- الترويسة
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = UiKit.outBtn(this, "رجوع", p);
        back.setTextSize(13.5f);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(back, new LinearLayout.LayoutParams(UiKit.dp(this, 84), UiKit.dp(this, 40)));
        TextView title = UiKit.text(this, "اقتراح أو مشكلة", 22, p.ink, true);
        title.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // ---- بطاقة تعريفية
        LinearLayout intro = new LinearLayout(this);
        intro.setOrientation(LinearLayout.VERTICAL);
        intro.setBackground(UiKit.shape(this, p.surface, 18, p.border, 1.2f));
        intro.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        TextView i1 = UiKit.text(this, "رأيك يهمنا", 15.5f, p.goldText, true);
        i1.setGravity(Gravity.RIGHT);
        intro.addView(i1, new LinearLayout.LayoutParams(-1, -2));
        TextView i2 = UiKit.text(this, "اكتب اقتراحك أو المشكلة اللي واجهتك بالتطبيق، وراح تنفتح رسالة جاهزة بتطبيق البريد ترسلها لنا مباشرة.\n\n"
                + "• للمشكلة: اذكر الصفحة اللي صارت فيها، وأرفق لقطة شاشة إن أمكن.\n"
                + "• للاقتراح: اشرح الفكرة وشنو الفايدة منها.", 13.5f, p.muted, false);
        i2.setGravity(Gravity.RIGHT);
        i2.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams i2p = new LinearLayout.LayoutParams(-1, -2);
        i2p.topMargin = UiKit.dp(this, 6);
        intro.addView(i2, i2p);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
        ip.topMargin = UiKit.dp(this, 16);
        col.addView(intro, ip);

        // ---- النوع
        col.addView(label("نوع الرسالة"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < TYPES.length; k++) {
            final int idx = k;
            TextView c = UiKit.text(this, TYPES[k], 13.5f, p.ink, true);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { sel = idx; paint(); }
            });
            chips[k] = c;
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f);
            cl.setMargins(UiKit.dp(this, 3), 0, UiKit.dp(this, 3), 0);
            row.addView(c, cl);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = UiKit.dp(this, 6);
        col.addView(row, rp);

        // ---- النص
        col.addView(label("التفاصيل"));
        input = new EditText(this);
        input.setHintTextColor(p.muted);
        input.setTextColor(p.ink);
        input.setTextSize(15);
        input.setGravity(Gravity.TOP | Gravity.RIGHT);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMinLines(6);
        input.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        input.setBackground(UiKit.shape(this, p.field, 16, p.border, 1.2f));
        LinearLayout.LayoutParams inp = new LinearLayout.LayoutParams(-1, -2);
        inp.topMargin = UiKit.dp(this, 6);
        col.addView(input, inp);

        // ---- إرفاق لقطة
        attachBtn = UiKit.outBtn(this, "إرفاق صورة / لقطة شاشة (اختياري)", p);
        attachBtn.setTextSize(14);
        attachBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (attach != null) { attach = null; refreshAttach(); }
                else GalleryActivity.pick(FeedbackActivity.this, REQ_ATTACH, false);
            }
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        ap.topMargin = UiKit.dp(this, 12);
        col.addView(attachBtn, ap);

        // ---- معلومات الجهاز
        infoToggle = UiKit.text(this, "", 13.5f, p.ink, true);
        infoToggle.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        infoToggle.setPadding(UiKit.dp(this, 14), 0, UiKit.dp(this, 14), 0);
        infoToggle.setBackground(UiKit.shape(this, p.surface, 14, p.border, 1.2f));
        infoToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { infoOn = !infoOn; paint(); }
        });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        tp.topMargin = UiKit.dp(this, 10);
        col.addView(infoToggle, tp);

        TextView note = UiKit.text(this, "تظهر معلومات الجهاز (الموديل وإصدار أندرويد وإصدار التطبيق) داخل الرسالة قبل الإرسال، وتقدر تحذفها. لا نرسل أي شي بدون ضغطك على «إرسال» بتطبيق البريد.", 12, p.muted, false);
        note.setLineSpacing(0, 1.25f);
        note.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = UiKit.dp(this, 8);
        col.addView(note, np);

        // ---- إرسال
        TextView send = UiKit.goldBtn(this, "إرسال بالبريد");
        send.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { send(); } });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 52));
        sp.topMargin = UiKit.dp(this, 18);
        col.addView(send, sp);

        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                col.setPadding(pad, pad + ins.getSystemWindowInsetTop(), pad, pad + ins.getSystemWindowInsetBottom());
                return ins;
            }
        });
        paint();
        refreshAttach();
    }

    private TextView label(String t) {
        TextView v = UiKit.text(this, t, 13, p.goldText, true);
        v.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = UiKit.dp(this, 20);
        v.setLayoutParams(l);
        return v;
    }

    private void paint() {
        for (int k = 0; k < chips.length; k++) {
            boolean on = k == sel;
            chips[k].setBackground(on ? UiKit.shape(this, UiKit.GOLD, 12, 0, 0) : UiKit.shape(this, p.surface, 12, p.border, 1.2f));
            chips[k].setTextColor(on ? 0xFFFFFFFF : p.ink);
        }
        input.setHint(HINTS[sel]);
        infoToggle.setText((infoOn ? "✓  " : "○  ") + "إرفاق معلومات الجهاز مع الرسالة");
        infoToggle.setTextColor(infoOn ? p.goldText : p.ink);
    }

    private void refreshAttach() {
        attachBtn.setText(attach == null ? "إرفاق صورة / لقطة شاشة (اختياري)" : "✓  تم إرفاق صورة — اضغط لإزالتها");
    }

    @Override protected void onActivityResult(int rc, int res, Intent data) {
        super.onActivityResult(rc, res, data);
        if (rc == REQ_ATTACH && res == RESULT_OK && data != null && data.getData() != null) {
            attach = data.getData();
            refreshAttach();
        }
    }

    @SuppressWarnings("deprecation")
    private String deviceInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("الجهاز: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("أندرويد: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            sb.append("إصدار التطبيق: ").append(pi.versionName).append(" (").append(Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode).append(")\n");
        } catch (Throwable ignored) { }
        sb.append("اللغة: ").append(java.util.Locale.getDefault()).append('\n');
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u != null) sb.append("الحساب (UID): ").append(u.getUid()).append('\n');
        return sb.toString();
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (text.length() < 5) { input.setError("اكتب التفاصيل أولاً"); return; }
        String subject = "[" + TYPES[sel] + "] Babylon Chat";
        StringBuilder body = new StringBuilder(text);
        if (infoOn) body.append("\n\n— — —\n").append(deviceInfo());

        Intent i;
        if (attach != null) {
            i = new Intent(Intent.ACTION_SEND);
            i.setType("message/rfc822");
            i.putExtra(Intent.EXTRA_STREAM, attach);
            i.setClipData(ClipData.newRawUri("", attach));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
        }
        i.putExtra(Intent.EXTRA_EMAIL, new String[]{EMAIL});
        i.putExtra(Intent.EXTRA_SUBJECT, subject);
        i.putExtra(Intent.EXTRA_TEXT, body.toString());
        try {
            startActivity(Intent.createChooser(i, "إرسال بالبريد"));
        } catch (Throwable t) {   // لا يوجد تطبيق بريد: ننسخ النص
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("feedback", subject + "\n\n" + body));
            } catch (Throwable ignored) { }
            Toast.makeText(this, "لا يوجد تطبيق بريد على الجهاز، نُسخ النص ويمكنك إرساله إلى " + EMAIL, Toast.LENGTH_LONG).show();
        }
    }
}
