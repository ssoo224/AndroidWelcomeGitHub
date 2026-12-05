package com.babylon.chat.iq;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** شاشة «أنت محظور»: لا يمكن تجاوزها، وفيها زر مراسلة بالبريد لتقديم اعتراض أو بلاغ. */
public class BannedActivity extends Activity {

    static volatile BannedActivity current;

    static boolean isShowing() { return current != null; }

    static void dismissIfShowing() {
        BannedActivity a = current;
        if (a != null) a.finish();
    }

    static void show(Activity from, String kind, long until, String ip, String contact) {
        if (current != null) return;
        from.startActivity(new Intent(from, BannedActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("kind", kind == null ? "ip" : kind)
                .putExtra("until", until)
                .putExtra("ip", ip == null ? "" : ip)
                .putExtra("contact", contact == null ? "" : contact));
    }

    private boolean dark;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (current != null && current != this) { finish(); return; }
        current = this;
        dark = AuthTheme.isDark(this);
        UiKit.immersive(this, dark);
        final UiKit.Pal p = new UiKit.Pal(dark);

        Intent in = getIntent();
        final String kind = in.getStringExtra("kind");
        final long until = in.getLongExtra("until", 0L);
        final String ip = in.getStringExtra("ip");
        final String contact = in.getStringExtra("contact");
        final boolean byIp = !"email".equals(kind);

        final FrameLayout root = new FrameLayout(this);
        root.setBackground(AuthTheme.authBg(this, dark));
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UiKit.dp(this, 28), UiKit.dp(this, 28), UiKit.dp(this, 28), UiKit.dp(this, 28));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_ban_big);
        col.addView(icon, new LinearLayout.LayoutParams(UiKit.dp(this, 96), UiKit.dp(this, 96)));

        TextView title = UiKit.text(this, "أنت محظور", 28, p.ink, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = UiKit.dp(this, 18);
        col.addView(title, tp);

        String why = byIp
                ? "تم حظر اتصالك (عنوان IP) من استخدام Babylon Chat، ولا يمكنك فتح التطبيق."
                : "تم حظر هذا الحساب (البريد الإلكتروني) من استخدام Babylon Chat.";
        TextView msg = UiKit.text(this, why, 15.5f, p.muted, false);
        msg.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = UiKit.dp(this, 10);
        col.addView(msg, mp);

        String dur = until == 0L ? "مدة الحظر: دائم" : "ينتهي الحظر: " + dateOf(until);
        TextView durTv = UiKit.text(this, dur, 15, p.goldText, true);
        LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(-1, -2);
        dp1.topMargin = UiKit.dp(this, 14);
        col.addView(durTv, dp1);

        if (byIp && ip != null && !ip.isEmpty()) {
            TextView ipTv = UiKit.text(this, "عنوان الاتصال: " + ip, 12.5f, p.muted, false);
            LinearLayout.LayoutParams ip1 = new LinearLayout.LayoutParams(-1, -2);
            ip1.topMargin = UiKit.dp(this, 6);
            col.addView(ipTv, ip1);
        }

        TextView note = UiKit.text(this, "إذا كنت ترى أن الحظر بالخطأ، أو تريد تقديم بلاغ أو اعتراض، راسلنا بالبريد.", 13.5f, p.muted, false);
        note.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = UiKit.dp(this, 22);
        col.addView(note, np);

        TextView mail = UiKit.goldBtn(this, "تواصل معنا بالبريد");
        mail.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openMail(contact, byIp, until, ip); }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 50));
        bp.topMargin = UiKit.dp(this, 14);
        col.addView(mail, bp);

        final TextView retry = UiKit.outBtn(this, "إعادة المحاولة", p);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                retry.setEnabled(false);
                retry.setText("جارٍ التحقق...");
                BanGate.force(BannedActivity.this, new BanGate.Done() {
                    @Override public void onResult(boolean banned) {
                        if (isFinishing()) return;
                        if (banned) {
                            retry.setEnabled(true);
                            retry.setText("إعادة المحاولة");
                            Toast.makeText(BannedActivity.this, "ما زلت محظوراً", Toast.LENGTH_SHORT).show();
                        } else {   // رُفع الحظر أو انتهى: نبدأ التطبيق من جديد
                            startActivity(new Intent(BannedActivity.this, MainActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                            finish();
                        }
                    }
                });
            }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 50));
        rp.topMargin = UiKit.dp(this, 10);
        col.addView(retry, rp);

        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                col.setPadding(UiKit.dp(BannedActivity.this, 28), UiKit.dp(BannedActivity.this, 28) + ins.getSystemWindowInsetTop(),
                        UiKit.dp(BannedActivity.this, 28), UiKit.dp(BannedActivity.this, 28) + ins.getSystemWindowInsetBottom());
                return ins;
            }
        });
    }

    private static String dateOf(long ms) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date(ms));
    }

    private void openMail(String contact, boolean byIp, long until, String ip) {
        String body = "السلام عليكم،\nأرغب بمراجعة الحظر على حسابي.\n\n"
                + "نوع الحظر: " + (byIp ? "عنوان IP" : "البريد الإلكتروني") + "\n"
                + "المدة: " + (until == 0L ? "دائم" : "حتى " + dateOf(until)) + "\n"
                + (ip != null && !ip.isEmpty() ? "عنوان IP: " + ip + "\n" : "")
                + "الجهاز: " + Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")\n\n"
                + "سبب الطلب / تفاصيل البلاغ:\n";
        Intent m = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
        if (contact != null && !contact.isEmpty()) m.putExtra(Intent.EXTRA_EMAIL, new String[]{contact});
        m.putExtra(Intent.EXTRA_SUBJECT, "طلب مراجعة الحظر - Babylon Chat");
        m.putExtra(Intent.EXTRA_TEXT, body);
        try {
            startActivity(Intent.createChooser(m, "إرسال بريد"));
        } catch (Throwable t) {
            Toast.makeText(this, "لا يوجد تطبيق بريد على الجهاز", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onBackPressed() { moveTaskToBack(true); }   // لا رجوع للتطبيق: يخرج فقط

    @Override protected void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
    }
}
