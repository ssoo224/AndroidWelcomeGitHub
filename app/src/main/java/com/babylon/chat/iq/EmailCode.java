package com.babylon.chat.iq;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** كود الإيميل عبر سيرفر Vercel: إنشاء حساب، تسجيل دخول، استعادة كلمة المرور، حذف الحساب. */
final class EmailCode {
    private EmailCode() { }

    static final String API_BASE = "https://babyllon.vercel.app";

    interface Cb { void done(int http, JSONObject j); }

    /** تحكم بالنافذة بعد إرسال الكود للسيرفر: ok() تغلقها، err() تُظهر الخطأ وتعيد تفعيل الزر. */
    interface Ctl { void ok(); void err(String msg); }

    interface Handler {
        void onCode(String code, String newPass, Ctl ctl);
        void onCancel();
    }

    static JSONObject jo(String... kv) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i + 1 < kv.length; i += 2) o.put(kv[i], kv[i + 1]); } catch (Exception ignored) { }
        return o;
    }

    static String errMsg(int http, JSONObject j) {
        if (http == -1) return "تعذّر الاتصال، تحقق من الإنترنت";
        return j.optString("error", "حدث خطأ، حاول مرة أخرى");
    }

    /** طلب POST إلى السيرفر في خيط خلفي، والنتيجة ترجع على خيط الواجهة. http = -1 عند فشل الاتصال. */
    static void post(final Activity act, final String path, final JSONObject body, final Cb cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                int code = -1;
                JSONObject out = new JSONObject();
                java.net.HttpURLConnection c = null;
                try {
                    c = (java.net.HttpURLConnection) new java.net.URL(API_BASE + path).openConnection();
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    c.getOutputStream().write(body.toString().getBytes("UTF-8"));
                    code = c.getResponseCode();
                    java.io.InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    if (is != null) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[2048];
                        int n;
                        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                        try { out = new JSONObject(bo.toString("UTF-8")); } catch (Exception ignored) { }
                    }
                } catch (Exception e) {
                    code = -1;
                } finally {
                    if (c != null) c.disconnect();
                }
                final int fc = code;
                final JSONObject fo = out;
                act.runOnUiThread(new Runnable() {
                    @Override public void run() { if (!act.isFinishing()) cb.done(fc, fo); }
                });
            }
        }).start();
    }

    private static int dp(Activity a, float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static GradientDrawable shape(Activity a, int fill, float rDp, int stroke, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(a, rDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(a, strokeDp)), stroke);
        return g;
    }

    private static TextView text(Activity a, String t, float sp, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    /**
     * نافذة إدخال الكود بطابع التطبيق (بطاقة ذهبية). askNewPass = حقل كلمة مرور جديدة،
     * resendBody = جسم طلب send-code لزر «إعادة الإرسال».
     */
    static void showDialog(final Activity act, boolean dark, String title, String message,
                           boolean askNewPass, final JSONObject resendBody, final Handler h) {
        if (act.isFinishing()) return;
        final int cSurface = dark ? 0xFF17212B : 0xFFFFFFFF;
        final int cBorder = dark ? 0x24FFFFFF : 0xFFE3E8EF;
        final int cText = dark ? 0xFFF1F5F9 : 0xFF17212B;
        final int cMuted = dark ? 0xFFA5B2C2 : 0xFF6B7A8C;
        final int cField = dark ? 0xFF0F1923 : 0xFFF4F7FB;
        final int gold = 0xFFC8991B;
        final int goldText = dark ? 0xFFE4C45B : 0xFFB8860B;
        final int red = 0xFFD93040;

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);
        dlg.setCanceledOnTouchOutside(false);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setPadding(dp(act, 22), dp(act, 22), dp(act, 22), dp(act, 16));
        card.setBackground(shape(act, cSurface, 24, cBorder, 1.2f));

        // أيقونة القفل داخل دائرة ذهبية خفيفة
        TextView icon = text(act, "🔐", 24, cText, false);
        icon.setBackground(shape(act, dark ? 0x33C8991B : 0x22C8991B, 30, 0, 0));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(act, 60), dp(act, 60));
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(icon, ip);

        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(act, 14);
        card.addView(text(act, title, 18, cText, true), tp);

        TextView sub = text(act, message, 13.5f, cMuted, false);
        sub.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(act, 6);
        card.addView(sub, sp);

        // حقل الكود
        final EditText et = new EditText(act);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        et.setGravity(Gravity.CENTER);
        et.setTextSize(26);
        et.setTypeface(null, Typeface.BOLD);
        et.setLetterSpacing(0.35f);
        et.setTextColor(cText);
        et.setHint("••••••");
        et.setHintTextColor(cMuted);
        et.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        et.setTextDirection(View.TEXT_DIRECTION_LTR);
        et.setSingleLine(true);
        et.setBackground(shape(act, cField, 16, gold, 1.5f));
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, dp(act, 58));
        ep.topMargin = dp(act, 16);
        card.addView(et, ep);

        // حقل كلمة المرور الجديدة (عند الاستعادة فقط)
        final EditText pe;
        if (askNewPass) {
            pe = new EditText(act);
            pe.setHint("كلمة المرور الجديدة");
            pe.setHintTextColor(cMuted);
            pe.setTextColor(cText);
            pe.setTextSize(15);
            pe.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            pe.setGravity(Gravity.CENTER);
            pe.setSingleLine(true);
            pe.setBackground(shape(act, cField, 16, cBorder, 1.2f));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(act, 50));
            pp.topMargin = dp(act, 10);
            card.addView(pe, pp);
        } else {
            pe = null;
        }

        // رسالة الحالة (خطأ/تنبيه)
        final TextView status = text(act, "", 12.5f, red, false);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(-1, -2);
        stp.topMargin = dp(act, 8);
        card.addView(status, stp);

        // إعادة الإرسال مع عدّاد
        final TextView resend = text(act, "", 13.5f, goldText, true);
        resend.setPadding(0, dp(act, 6), 0, dp(act, 6));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(act, 4);
        card.addView(resend, rp);

        // الأزرار
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        final TextView okBtn = text(act, "تأكيد", 15, 0xFFFFFFFF, true);
        GradientDrawable gg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF5D76E, 0xFFC8991B});
        gg.setCornerRadius(dp(act, 14));
        okBtn.setBackground(gg);
        TextView noBtn = text(act, "إلغاء", 15, cText, true);
        noBtn.setBackground(shape(act, cSurface, 14, cBorder, 1.2f));
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(act, 48), 1f);
        b1.setMarginEnd(dp(act, 5));
        row.addView(okBtn, b1);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(act, 48), 1f);
        b2.setMarginStart(dp(act, 5));
        row.addView(noBtn, b2);
        LinearLayout.LayoutParams rowp = new LinearLayout.LayoutParams(-1, -2);
        rowp.topMargin = dp(act, 10);
        card.addView(row, rowp);

        // عدّاد إعادة الإرسال (60 ثانية مثل حدّ السيرفر)
        final android.os.Handler hd = new android.os.Handler(android.os.Looper.getMainLooper());
        final int[] left = {60};
        final Runnable[] tick = new Runnable[1];
        tick[0] = new Runnable() {
            @Override public void run() {
                if (left[0] > 0) {
                    resend.setText("إعادة الإرسال بعد " + left[0] + " ثانية");
                    resend.setEnabled(false);
                    resend.setAlpha(0.55f);
                    left[0]--;
                    hd.postDelayed(tick[0], 1000);
                } else {
                    resend.setText("إعادة إرسال الكود");
                    resend.setEnabled(true);
                    resend.setAlpha(1f);
                }
            }
        };
        tick[0].run();
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface di) { hd.removeCallbacksAndMessages(null); }
        });

        resend.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                resend.setEnabled(false);
                resend.setAlpha(0.55f);
                post(act, "/api/send-code", resendBody, new Cb() {
                    @Override public void done(int http, JSONObject j) {
                        status.setVisibility(View.VISIBLE);
                        if (http == 200) {
                            status.setTextColor(goldText);
                            status.setText("تم إرسال كود جديد، تفقد بريدك");
                        } else {
                            status.setTextColor(red);
                            status.setText(errMsg(http, j));
                        }
                        left[0] = 60;
                        tick[0].run();
                    }
                });
            }
        });

        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String code = et.getText().toString().trim();
                String np = pe != null ? pe.getText().toString() : "";
                String bad = null;
                if (code.length() != 6) bad = "اكتب الكود كاملاً (6 أرقام)";
                else if (pe != null && np.length() < 6) bad = "كلمة المرور 6 أحرف على الأقل";
                if (bad != null) {
                    status.setTextColor(red);
                    status.setText(bad);
                    status.setVisibility(View.VISIBLE);
                    return;
                }
                status.setVisibility(View.GONE);
                okBtn.setEnabled(false);
                okBtn.setAlpha(0.6f);
                h.onCode(code, np, new Ctl() {
                    @Override public void ok() { dlg.dismiss(); }
                    @Override public void err(String msg) {
                        okBtn.setEnabled(true);
                        okBtn.setAlpha(1f);
                        status.setTextColor(red);
                        status.setText(msg);
                        status.setVisibility(View.VISIBLE);
                    }
                });
            }
        });

        noBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); h.onCancel(); }
        });

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            int sw = act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(sw - dp(act, 48), dp(act, 340)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.55f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlg.show();
        et.requestFocus();
    }
}
