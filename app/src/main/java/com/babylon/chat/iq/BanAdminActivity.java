package com.babylon.chat.iq;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** شاشة إدارة الحظر (للمطوّر): حظر IP أو إيميل بمدة، وقائمة المحظورين مع رفع الحظر. */
public class BanAdminActivity extends Activity {

    private boolean dark;
    private UiKit.Pal p;
    private LinearLayout ipList, emList;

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

        // ---- الترويسة: «رجوع» يساراً والعنوان يميناً
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = UiKit.outBtn(this, "رجوع", p);
        back.setTextSize(13.5f);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(back, new LinearLayout.LayoutParams(UiKit.dp(this, 84), UiKit.dp(this, 40)));
        TextView title = UiKit.text(this, "إدارة الحظر", 22, p.ink, true);
        title.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // ---- حظر IP
        col.addView(sectionTitle("حظر عنوان IP"));
        final EditText ipIn = UiKit.field(this, "مثال: 37.236.10.5", p, InputType.TYPE_CLASS_TEXT);
        col.addView(ipIn, lp(48, 8));
        TextView ipBtn = UiKit.goldBtn(this, "اختيار المدة والحظر");
        ipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String ip = ipIn.getText().toString().trim();
                if (ip.isEmpty()) { ipIn.setError("اكتب عنوان IP"); return; }
                AdminKit.showBanDialog(BanAdminActivity.this, true, ip, new Runnable() {
                    @Override public void run() { ipIn.setText(""); reload(); }
                });
            }
        });
        col.addView(ipBtn, lp(48, 10));

        // ---- حظر إيميل
        col.addView(sectionTitle("حظر بريد إلكتروني (يحذف حسابه)"));
        final EditText emIn = UiKit.field(this, "example@gmail.com", p, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        col.addView(emIn, lp(48, 8));
        TextView emBtn = UiKit.goldBtn(this, "اختيار المدة والحظر");
        emBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String em = emIn.getText().toString().trim();
                if (em.indexOf('@') <= 0) { emIn.setError("اكتب بريداً صحيحاً"); return; }
                AdminKit.showBanDialog(BanAdminActivity.this, false, em, new Runnable() {
                    @Override public void run() { emIn.setText(""); reload(); }
                });
            }
        });
        col.addView(emBtn, lp(48, 10));

        // ---- القوائم
        col.addView(sectionTitle("عناوين IP المحظورة"));
        ipList = new LinearLayout(this);
        ipList.setOrientation(LinearLayout.VERTICAL);
        col.addView(ipList, lp(-2, 8));
        col.addView(sectionTitle("الإيميلات المحظورة"));
        emList = new LinearLayout(this);
        emList.setOrientation(LinearLayout.VERTICAL);
        col.addView(emList, lp(-2, 8));

        TextView note = UiKit.text(this, "عناوين IP على شبكات الموبايل مشتركة بين مستخدمين كثيرين وقد يغيّرها المستخدم أو يتجاوزها بـVPN، فالحظر بالإيميل أدق. لا يمكنك حظر الـIP الذي تتصل منه الآن.", 12.5f, p.muted, false);
        note.setLineSpacing(0, 1.25f);
        col.addView(note, lp(-2, 16));

        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                col.setPadding(pad, pad + ins.getSystemWindowInsetTop(), pad, pad + ins.getSystemWindowInsetBottom());
                return ins;
            }
        });
        reload();
    }

    private TextView sectionTitle(String t) {
        TextView v = UiKit.text(this, t, 13, p.goldText, true);
        v.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = UiKit.dp(this, 22);
        v.setLayoutParams(l);
        return v;
    }

    private LinearLayout.LayoutParams lp(int hDp, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, hDp < 0 ? -2 : UiKit.dp(this, hDp));
        l.topMargin = UiKit.dp(this, topDp);
        return l;
    }

    // ------------------------------------------------------------------ القوائم
    private void reload() {
        AdminKit.call(this, EmailCode.jo("action", "listBans"), new EmailCode.Cb() {
            @Override public void done(int http, JSONObject j) {
                ipList.removeAllViews();
                emList.removeAllViews();
                if (http != 200) {
                    ipList.addView(UiKit.text(BanAdminActivity.this, AdminKit.err(http, j), 13.5f, UiKit.RED, false));
                    return;
                }
                fill(ipList, j.optJSONArray("ips"), "ip", true);
                fill(emList, j.optJSONArray("emails"), "email", false);
            }
        });
    }

    private void fill(LinearLayout box, JSONArray arr, String key, final boolean isIp) {
        if (arr == null || arr.length() == 0) {
            box.addView(UiKit.text(this, "لا يوجد", 13.5f, p.muted, false), new LinearLayout.LayoutParams(-1, UiKit.dp(this, 40)));
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String value = o.optString(key);
            String sub = o.optString("untilText", "");
            String why = o.optString("reason", "");
            if (!why.isEmpty()) sub += "  •  " + why;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10), UiKit.dp(this, 10), UiKit.dp(this, 10));
            row.setBackground(UiKit.shape(this, p.surface, 14, p.border, 1.2f));

            TextView un = UiKit.text(this, "رفع الحظر", 12.5f, UiKit.RED, true);
            un.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            un.setBackground(UiKit.shape(this, 0x1AE5484D, 10, 0, 0));
            un.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    JSONObject b = isIp ? EmailCode.jo("action", "unbanIp", "ip", value) : EmailCode.jo("action", "unbanEmail", "email", value);
                    AdminKit.call(BanAdminActivity.this, b, new EmailCode.Cb() {
                        @Override public void done(int http, JSONObject j) { reload(); }
                    });
                }
            });
            row.addView(un, new LinearLayout.LayoutParams(-2, -2));

            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView v1 = UiKit.text(this, value, 14.5f, p.ink, true);
            v1.setGravity(Gravity.RIGHT);
            TextView v2 = UiKit.text(this, sub, 12, p.muted, false);
            v2.setGravity(Gravity.RIGHT);
            txt.addView(v1, new LinearLayout.LayoutParams(-1, -2));
            txt.addView(v2, new LinearLayout.LayoutParams(-1, -2));
            row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));

            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.topMargin = UiKit.dp(this, 8);
            box.addView(row, rl);
        }
    }
}
