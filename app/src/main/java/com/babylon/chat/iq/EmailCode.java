package com.babylon.chat.iq;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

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

    /**
     * نافذة إدخال الكود (وحقل كلمة مرور جديدة إن طُلب). resendBody = جسم طلب send-code لزر «إعادة الإرسال».
     */
    static void showDialog(final Activity act, boolean dark, String title, String message,
                           boolean askNewPass, final JSONObject resendBody, final Handler h) {
        if (act.isFinishing()) return;
        final float d = act.getResources().getDisplayMetrics().density;

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);

        final EditText et = new EditText(act);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        et.setGravity(Gravity.CENTER);
        et.setTextSize(24);
        et.setLetterSpacing(0.3f);
        et.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        box.addView(et);

        final EditText pe;
        if (askNewPass) {
            pe = new EditText(act);
            pe.setHint("كلمة المرور الجديدة");
            pe.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            pe.setGravity(Gravity.CENTER);
            box.addView(pe);
        } else {
            pe = null;
        }

        final AlertDialog dlg = new AlertDialog.Builder(act,
                dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(title)
                .setMessage(message)
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("تأكيد", null)
                .setNeutralButton("إعادة الإرسال", null)
                .setNegativeButton("إلغاء", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface di, int w) { h.onCancel(); }
                })
                .create();
        dlg.setCanceledOnTouchOutside(false);
        dlg.show();

        final Button okBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
        final Button resendBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);

        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String code = et.getText().toString().trim();
                if (code.length() != 6) { et.setError("اكتب الكود كاملاً (6 أرقام)"); return; }
                String np = pe != null ? pe.getText().toString() : "";
                if (pe != null && np.length() < 6) { pe.setError("كلمة المرور 6 أحرف على الأقل"); return; }
                okBtn.setEnabled(false);
                h.onCode(code, np, new Ctl() {
                    @Override public void ok() { dlg.dismiss(); }
                    @Override public void err(String msg) { okBtn.setEnabled(true); et.setError(msg); }
                });
            }
        });

        resendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                resendBtn.setEnabled(false);
                post(act, "/api/send-code", resendBody, new Cb() {
                    @Override public void done(int http, JSONObject j) {
                        dlg.setMessage(http == 200 ? "تم إرسال كود جديد، تفقد بريدك" : errMsg(http, j));
                        resendBtn.postDelayed(new Runnable() {
                            @Override public void run() { resendBtn.setEnabled(true); }
                        }, 60000);
                    }
                });
            }
        });
    }
}
