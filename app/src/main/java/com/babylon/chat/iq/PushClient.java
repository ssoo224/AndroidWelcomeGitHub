package com.babylon.chat.iq;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.messaging.FirebaseMessaging;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

/**
 * جانب التطبيق من إشعارات FCM (بدل الخدمة الأمامية):
 *  - register/unregister: ربط توكن الجهاز بالحساب على السيرفر
 *  - onChats/pingBlocking: بعد تأكيد إرسال رسالتي، نخبر السيرفر ليدفع إشعاراً للطرف الآخر
 *  - pingBroadcast: نفس الشيء لإذاعة المطوّر
 */
final class PushClient {
    private PushClient() { }

    private static final String PREFS = "babylon_push";

    private static SharedPreferences sp(Context c) { return AppSettings.prefs(c.getApplicationContext(), PREFS); }

    private static volatile Context appCtx;

    /** POST متزامن (من خيط خلفي فقط). يعيد {رمز الحالة، JSON الرد}، والرمز -1 عند فشل الاتصال. */
    private static Object[] postResp(String path, JSONObject body) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(EmailCode.API_BASE + path).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.getOutputStream().write(body.toString().getBytes("UTF-8"));
            int code = c.getResponseCode();
            java.io.InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            JSONObject j = new JSONObject();
            if (is != null) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                try { j = new JSONObject(bo.toString("UTF-8")); } catch (Exception ignored) { }
            }
            return new Object[]{code, j};
        } catch (Exception e) {
            return new Object[]{-1, new JSONObject()};
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static int post(String path, JSONObject body) { return (Integer) postResp(path, body)[0]; }

    // ------------------------------------------------------------------ التوكن
    /** يربط توكن هذا الجهاز بالحساب الحالي (يُستدعى بعد الدخول وعند تجديد التوكن). */
    static void register(final Context c) {
        appCtx = c.getApplicationContext();
        final FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return;
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
            if (token == null || token.isEmpty()) return;
            final String key = u.getUid() + "|" + token;
            SharedPreferences s = sp(c);
            if (key.equals(s.getString("reg", "")) && System.currentTimeMillis() - s.getLong("regAt", 0L) < 24L * 3600 * 1000) return;
            u.getIdToken(false).addOnSuccessListener(r -> new Thread(() -> {
                int code = post("/api/push-token", EmailCode.jo("action", "add", "idToken", r.getToken(), "token", token));
                if (code == 200) sp(c).edit().putString("reg", key).putLong("regAt", System.currentTimeMillis()).apply();
            }).start());
        });
    }

    /** عند تسجيل الخروج: يفصل الجهاز عن الحساب (يُنسى التوكن على السيرفر ويُلغى محلياً). */
    static void unregister(final Context c) {
        sp(c).edit().remove("reg").remove("regAt").apply();
        final FirebaseMessaging fm = FirebaseMessaging.getInstance();
        fm.getToken().addOnSuccessListener(token -> {
            if (token == null || token.isEmpty()) return;
            new Thread(() -> post("/api/push-token", EmailCode.jo("action", "remove", "token", token))).start();
            try { fm.deleteToken(); } catch (Throwable ignored) { }
        });
    }

    /** توكن جديد من FCM: نعيد الربط. */
    static void onNewToken(Context c) {
        sp(c).edit().remove("reg").remove("regAt").apply();
        register(c);
    }

    // ------------------------------------------------------------------ إخبار السيرفر بالإرسال
    /** من مستمع المحادثات: كل رسالة لي تأكّد السيرفر منها ولم نُخبر عنها بعد → ping. */
    static void onChats(Context c, QuerySnapshot qs, String myUid) {
        appCtx = c.getApplicationContext();
        SharedPreferences s = sp(c);
        long base = s.getLong("baseline", 0L);
        if (base == 0L) { base = System.currentTimeMillis(); s.edit().putLong("baseline", base).apply(); }   // لا نُخبر عن رسائل قديمة
        for (DocumentChange ch : qs.getDocumentChanges()) {
            if (ch.getType() == DocumentChange.Type.REMOVED) continue;
            DocumentSnapshot d = ch.getDocument();
            Long la = d.getLong("lastMessageAt");
            if (la == null || !myUid.equals(d.getString("lastSender"))) continue;
            if ("group".equals(d.getString("type"))) continue;
            if (la <= Math.max(base, s.getLong("p_" + d.getId(), 0L))) continue;
            s.edit().putLong("p_" + d.getId(), la).apply();
            ping(c, d.getId(), la);
        }
    }

    /** ts = وقت رسالتي: السيرفر ينتظر (حتى ~6 ثوانٍ) حتى تصل الرسالة لـFirestore قبل أن يدفع الإشعار. */
    private static void ping(final Context c, final String chatId, final long ts) {
        final FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return;
        u.getIdToken(false).addOnSuccessListener(r -> new Thread(() -> {
            Object[] res = postResp("/api/notify", EmailCode.jo("idToken", r.getToken(), "chatId", chatId, "ts", String.valueOf(ts)));
            int code = (Integer) res[0];
            JSONObject j = (JSONObject) res[1];
            if (code != 200) sp(c).edit().remove("p_" + chatId).apply();   // فشل (إنترنت/سيرفر): نسمح بمحاولة لاحقة
            try { devHint(u, code, j); } catch (Throwable ignored) { }
        }).start());
    }

    /** للمطوّر فقط: إذا لم يُرسَل إشعار الرسالة لأي سبب، تظهر رسالة صغيرة تشرح السبب (لا تظهر عند النجاح). */
    private static void devHint(FirebaseUser u, int code, JSONObject j) {
        if (u == null || !DevAccess.isDevEmail(u.getEmail())) return;
        String sk = j.optString("skipped", "");
        String msg = null;
        if (code == -1) msg = "إشعار الرسالة: تعذّر الاتصال بالسيرفر";
        else if (code != 200) msg = "إشعار الرسالة: السيرفر رفض (" + code + ") " + j.optString("error", "") + " " + j.optString("detail", "");
        else if (!sk.isEmpty()) { if (!"dup".equals(sk)) msg = "إشعار الرسالة لم يُرسل: " + sk; }
        else if (j.optInt("devices", 0) == 0) msg = j.optInt("blocked", 0) > 0 ? "المستلم حاظرك: ما يوصله إشعار" : "المستلم ما عنده جهاز مسجّل للإشعارات (لازم يفتح النسخة الجديدة ويسجّل دخول)";
        else if (j.optInt("failed", 0) > 0) msg = "إشعار الرسالة: فشل لـ" + j.optInt("failed", 0) + " جهاز — " + j.optString("err", "");
        if (msg != null) toast(msg);
    }

    /** من مستقبل زر «رد» (يعمل أصلاً على خيط خلفي). */
    static void pingBlocking(String chatId) {
        try {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u == null) return;
            String tok = Tasks.await(u.getIdToken(false), 8, TimeUnit.SECONDS).getToken();
            post("/api/notify", EmailCode.jo("idToken", tok, "chatId", chatId));
        } catch (Throwable ignored) { }
    }

    /** بعد حفظ إذاعة المطوّر: يطلب من السيرفر دفعها، ويُظهر للمطوّر نتيجة الإرسال (كم جهاز وصل). */
    static void pingBroadcast(final String id) {
        final FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || id == null) return;
        u.getIdToken(false).addOnSuccessListener(r -> new Thread(() -> {
            Object[] res = postResp("/api/notify", EmailCode.jo("idToken", r.getToken(), "type", "bc", "id", id));
            toast(summary((Integer) res[0], (JSONObject) res[1]));
        }).start());
    }

    private static String summary(int code, JSONObject j) {
        if (code == -1) return "الإذاعة انحفظت لكن تعذّر الاتصال بسيرفر الإشعارات";
        if (code != 200) return "سيرفر الإشعارات رفض الطلب (" + code + "): " + j.optString("error", "") + " " + j.optString("detail", "");
        String sk = j.optString("skipped", "");
        if (!sk.isEmpty()) return "لم تُرسل الإشعارات: " + sk;
        int dev = j.optInt("devices", 0), ok = j.optInt("sent", 0), fail = j.optInt("failed", 0);
        if (dev == 0) return "لا توجد أجهزة مسجّلة للإشعارات بعد (لازم تفتح النسخة الجديدة وتسجّل دخول)";
        String m = "الإشعار وصل إلى " + ok + " من " + dev + " جهاز";
        if (fail > 0) m += " — الخطأ: " + j.optString("err", "");
        return m;
    }

    private static void toast(final String msg) {
        final Context c = appCtx;
        if (c == null) return;
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, msg, Toast.LENGTH_LONG).show());
    }
}
