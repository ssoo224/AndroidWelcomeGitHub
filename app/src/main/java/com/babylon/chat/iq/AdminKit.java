package com.babylon.chat.iq;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** أدوات المطوّر: معلومات المستخدم (IP والجهاز) وحظر/رفع حظر الـIP والإيميل عبر /api/admin. */
final class AdminKit {
    private AdminKit() { }

    // ------------------------------------------------------------------ السيرفر
    static void call(final Activity act, final JSONObject body, final EmailCode.Cb cb) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) { cb.done(401, new JSONObject()); return; }
        u.getIdToken(false)
                .addOnSuccessListener(r -> {
                    try { body.put("idToken", r.getToken()); } catch (Exception ignored) { }
                    EmailCode.post(act, "/api/admin", body, cb);
                })
                .addOnFailureListener(e -> cb.done(-1, new JSONObject()));
    }

    static String err(int http, JSONObject j) {
        if (http == -1) return "تعذّر الاتصال، تحقق من الإنترنت";
        String d = j.optString("detail", "");
        String e = j.optString("error", "حدث خطأ، حاول مرة أخرى");
        return d.isEmpty() ? e : e + " — " + d;
    }

    private static void toast(Activity act, String m) {
        try { AppToast.show(act, m, AuthTheme.isDark(act)); } catch (Throwable t) { android.widget.Toast.makeText(act, m, android.widget.Toast.LENGTH_LONG).show(); }
    }

    private static String fmt(long ms) {
        if (ms <= 0) return "—";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    private static void copy(Activity act, String v) {
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("v", v));
            toast(act, "تم النسخ");
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ بناء النوافذ
    private static Dialog newDialog(Activity act, UiKit.Pal p, LinearLayout card) {
        Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);
        card.setBackground(UiKit.shape(act, p.surface, 24, p.border, 1.2f));
        card.setPadding(UiKit.dp(act, 20), UiKit.dp(act, 20), UiKit.dp(act, 20), UiKit.dp(act, 16));
        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            int sw = act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(sw - UiKit.dp(act, 40), UiKit.dp(act, 360)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return dlg;
    }

    /** حقل معلومة: عنوان صغير ثم القيمة (اضغط للنسخ). */
    private static void addField(final Activity act, LinearLayout box, UiKit.Pal p, String label, final String value, int color) {
        TextView l = UiKit.text(act, label, 11.5f, p.goldText, true);
        l.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UiKit.dp(act, 10);
        box.addView(l, lp);
        final String v = (value == null || value.isEmpty()) ? "—" : value;
        TextView t = UiKit.text(act, v, 14.5f, color, false);
        t.setGravity(Gravity.RIGHT);
        t.setLineSpacing(0, 1.2f);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) { if (!"—".equals(v)) copy(act, v); }
        });
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------------ معلومات المستخدم
    static void showUserInfo(final Activity act, final String uid, final String nameHint) {
        final boolean dark = AuthTheme.isDark(act);
        final UiKit.Pal p = new UiKit.Pal(dark);
        final LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        final Dialog dlg = newDialog(act, p, card);

        card.addView(UiKit.text(act, "معلومات المستخدم", 18, p.ink, true), new LinearLayout.LayoutParams(-1, -2));
        TextView sub = UiKit.text(act, nameHint == null || nameHint.isEmpty() ? "" : nameHint, 13.5f, p.muted, false);
        card.addView(sub, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        final UiKit.MaxScroll sc = new UiKit.MaxScroll(act, (int) (act.getResources().getDisplayMetrics().heightPixels * 0.5f));
        sc.addView(body);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = UiKit.dp(act, 8);
        card.addView(sc, sp);

        final TextView ipBtn = UiKit.colorBtn(act, "حظر IP", UiKit.RED);
        final TextView emBtn = UiKit.colorBtn(act, "حظر الإيميل", UiKit.RED);
        final TextView closeBtn = UiKit.outBtn(act, "إغلاق", p);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, UiKit.dp(act, 46), 1f);
        b1.setMarginEnd(UiKit.dp(act, 5));
        row.addView(ipBtn, b1);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, UiKit.dp(act, 46), 1f);
        b2.setMarginStart(UiKit.dp(act, 5));
        row.addView(emBtn, b2);
        LinearLayout.LayoutParams rowp = new LinearLayout.LayoutParams(-1, -2);
        rowp.topMargin = UiKit.dp(act, 14);
        card.addView(row, rowp);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, UiKit.dp(act, 46));
        cp.topMargin = UiKit.dp(act, 8);
        card.addView(closeBtn, cp);
        closeBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dlg.dismiss(); } });
        ipBtn.setEnabled(false);
        emBtn.setEnabled(false);
        ipBtn.setAlpha(0.5f);
        emBtn.setAlpha(0.5f);

        final Runnable[] load = new Runnable[1];
        load[0] = new Runnable() {
            @Override public void run() {
                body.removeAllViews();
                body.addView(UiKit.text(act, "جارٍ التحميل...", 14, p.muted, false), new LinearLayout.LayoutParams(-1, UiKit.dp(act, 60)));
                AdminKit.call(act, EmailCode.jo("action", "userInfo", "uid", uid), new EmailCode.Cb() {
                    @Override public void done(int http, JSONObject j) {
                        body.removeAllViews();
                        if (http != 200 || j.optJSONObject("info") == null) {
                            body.addView(UiKit.text(act, err(http, j), 14, UiKit.RED, false), new LinearLayout.LayoutParams(-1, -2));
                            return;
                        }
                        final JSONObject i = j.optJSONObject("info");
                        final String ip = i.optString("lastIp", "");
                        final String email = i.optString("email", "");
                        addField(act, body, p, "الاسم", i.optString("name"), p.ink);
                        addField(act, body, p, "اسم المستخدم", i.optString("username").isEmpty() ? "" : "@" + i.optString("username"), p.ink);
                        addField(act, body, p, "البريد الإلكتروني", email + (i.optBoolean("emailVerified") ? "  ✓" : ""), p.ink);
                        addField(act, body, p, "عنوان IP (آخر اتصال)", ip.isEmpty() ? "لم يُسجَّل بعد (لم يفتح النسخة الجديدة)" : ip, ip.isEmpty() ? p.muted : p.ink);
                        addField(act, body, p, "آخر ظهور", fmt(i.optLong("lastSeen", 0L)), p.ink);

                        JSONObject dv = i.optJSONObject("device");
                        if (dv == null) dv = new JSONObject();
                        addField(act, body, p, "الجهاز", (dv.optString("brand") + " " + dv.optString("model")).trim(), p.ink);
                        addField(act, body, p, "نظام أندرويد", dv.optString("android").isEmpty() ? "" : dv.optString("android") + "  (SDK " + dv.optString("sdk") + ")", p.ink);
                        addField(act, body, p, "إصدار التطبيق", dv.optString("app"), p.ink);
                        addField(act, body, p, "الشبكة واللغة", (dv.optString("net") + "  " + dv.optString("lang")).trim(), p.ink);

                        JSONArray ips = i.optJSONArray("ips");
                        StringBuilder sb = new StringBuilder();
                        if (ips != null) for (int k = 0; k < ips.length(); k++) {
                            JSONObject o = ips.optJSONObject(k);
                            if (o == null) continue;
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(o.optString("ip")).append("   ").append(fmt(o.optLong("at", 0L)));
                        }
                        addField(act, body, p, "عناوين IP السابقة", sb.toString(), p.ink);
                        addField(act, body, p, "تاريخ التسجيل", i.optString("created"), p.ink);
                        addField(act, body, p, "آخر تسجيل دخول", i.optString("lastSignIn"), p.ink);
                        addField(act, body, p, "UID", i.optString("uid"), p.muted);
                        addField(act, body, p, "حالة الحظر", (i.optBoolean("ipBanned") ? "IP محظور" : "IP غير محظور") + "  •  " + (i.optBoolean("emailBanned") ? "الإيميل محظور" : "الإيميل غير محظور"),
                                (i.optBoolean("ipBanned") || i.optBoolean("emailBanned")) ? UiKit.RED : p.ink);

                        final boolean ipBanned = i.optBoolean("ipBanned");
                        final boolean emBanned = i.optBoolean("emailBanned");
                        ipBtn.setText(ipBanned ? "رفع حظر الـIP" : "حظر IP");
                        emBtn.setText(emBanned ? "رفع حظر الإيميل" : "حظر الإيميل");
                        boolean canIp = !ip.isEmpty();
                        ipBtn.setEnabled(canIp);
                        ipBtn.setAlpha(canIp ? 1f : 0.5f);
                        boolean canEm = !email.isEmpty();
                        emBtn.setEnabled(canEm);
                        emBtn.setAlpha(canEm ? 1f : 0.5f);
                        ipBtn.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (ipBanned) unban(act, true, ip, load[0]);
                                else showBanDialog(act, true, ip, load[0]);
                            }
                        });
                        emBtn.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (emBanned) unban(act, false, email, load[0]);
                                else showBanDialog(act, false, email, load[0]);
                            }
                        });
                    }
                });
            }
        };
        dlg.show();
        load[0].run();
    }

    private static void unban(final Activity act, boolean forIp, String target, final Runnable done) {
        JSONObject b = forIp ? EmailCode.jo("action", "unbanIp", "ip", target) : EmailCode.jo("action", "unbanEmail", "email", target);
        call(act, b, new EmailCode.Cb() {
            @Override public void done(int http, JSONObject j) {
                toast(act, http == 200 ? "تم رفع الحظر" : err(http, j));
                if (http == 200 && done != null) done.run();
            }
        });
    }

    // ------------------------------------------------------------------ نافذة الحظر (المدة + السبب)
    static void showBanDialog(final Activity act, final boolean forIp, final String target, final Runnable done) {
        final boolean dark = AuthTheme.isDark(act);
        final UiKit.Pal p = new UiKit.Pal(dark);
        final LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        final Dialog dlg = newDialog(act, p, card);

        card.addView(UiKit.text(act, forIp ? "حظر عنوان IP" : "حظر بريد إلكتروني", 18, p.ink, true), new LinearLayout.LayoutParams(-1, -2));
        TextView tv = UiKit.text(act, target, 14.5f, p.goldText, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = UiKit.dp(act, 6);
        card.addView(tv, tp);

        final String[] labels = forIp ? new String[]{"يوم", "7 أيام", "30 يوم", "دائم"} : new String[]{"7 أيام", "10 أيام", "30 يوم", "دائم"};
        final int[] days = forIp ? new int[]{1, 7, 30, 0} : new int[]{7, 10, 30, 0};
        final int[] sel = {forIp ? 0 : 0};
        final TextView[] chips = new TextView[labels.length];
        LinearLayout chipRow = new LinearLayout(act);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        final Runnable paint = new Runnable() {
            @Override public void run() {
                for (int k = 0; k < chips.length; k++) {
                    boolean on = k == sel[0];
                    chips[k].setBackground(on ? UiKit.shape(act, UiKit.GOLD, 12, 0, 0) : UiKit.shape(act, p.field, 12, p.border, 1.2f));
                    chips[k].setTextColor(on ? 0xFFFFFFFF : p.ink);
                }
            }
        };
        for (int k = 0; k < labels.length; k++) {
            final int idx = k;
            TextView c = UiKit.text(act, labels[k], 13.5f, p.ink, true);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { sel[0] = idx; paint.run(); }
            });
            chips[k] = c;
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, UiKit.dp(act, 42), 1f);
            cl.setMargins(UiKit.dp(act, 3), 0, UiKit.dp(act, 3), 0);
            chipRow.addView(c, cl);
        }
        paint.run();
        TextView dl = UiKit.text(act, "مدة الحظر", 11.5f, p.goldText, true);
        dl.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = UiKit.dp(act, 14);
        card.addView(dl, dlp);
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(-1, -2);
        crp.topMargin = UiKit.dp(act, 6);
        card.addView(chipRow, crp);

        final EditText reason = UiKit.field(act, "السبب (اختياري)", p, UiKit.textInput());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, UiKit.dp(act, 48));
        rp.topMargin = UiKit.dp(act, 12);
        card.addView(reason, rp);

        String warn = forIp
                ? "تنبيه: عناوين شبكات الموبايل تُشارَك بين مستخدمين كثيرين، فقد يتأثر أشخاص غير مقصودين. يُفضَّل مدة قصيرة، والحظر بالإيميل أدق."
                : "سيُحذف حسابه (إن وُجد) فوراً، ولن يستطيع التسجيل بهذا البريد حتى تنتهي المدة.";
        TextView wt = UiKit.text(act, warn, 12.5f, p.muted, false);
        wt.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2);
        wp.topMargin = UiKit.dp(act, 12);
        card.addView(wt, wp);

        final TextView ok = UiKit.colorBtn(act, "حظر", UiKit.RED);
        TextView no = UiKit.outBtn(act, "إلغاء", p);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams o1 = new LinearLayout.LayoutParams(0, UiKit.dp(act, 48), 1f);
        o1.setMarginEnd(UiKit.dp(act, 5));
        row.addView(ok, o1);
        LinearLayout.LayoutParams o2 = new LinearLayout.LayoutParams(0, UiKit.dp(act, 48), 1f);
        o2.setMarginStart(UiKit.dp(act, 5));
        row.addView(no, o2);
        LinearLayout.LayoutParams rowp = new LinearLayout.LayoutParams(-1, -2);
        rowp.topMargin = UiKit.dp(act, 14);
        card.addView(row, rowp);
        no.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dlg.dismiss(); } });

        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ok.setEnabled(false);
                ok.setAlpha(0.6f);
                JSONObject b = EmailCode.jo("action", forIp ? "banIp" : "banEmail", forIp ? "ip" : "email", target,
                        "days", String.valueOf(days[sel[0]]), "reason", reason.getText().toString().trim());
                call(act, b, new EmailCode.Cb() {
                    @Override public void done(int http, JSONObject j) {
                        if (http == 200) {
                            String m = (forIp ? "تم حظر الـIP " : "تم حظر الإيميل ") + j.optString("untilText", "");
                            if (!forIp && j.optBoolean("deleted")) m += " وحُذف حسابه";
                            toast(act, m);
                            dlg.dismiss();
                            if (done != null) done.run();
                        } else {
                            ok.setEnabled(true);
                            ok.setAlpha(1f);
                            toast(act, err(http, j));
                        }
                    }
                });
            }
        });
        dlg.show();
    }
}
