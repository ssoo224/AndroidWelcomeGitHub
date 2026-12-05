package com.babylon.chat.iq;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONObject;

import java.util.Locale;

/**
 * بوابة الحظر: عند فتح التطبيق يسأل السيرفر هل هذا الاتصال (IP) أو الحساب محظور،
 * ويرسل معلومات الجهاز ليراها المطوّر. المحظور يرى شاشة «أنت محظور» ولا يستطيع الدخول.
 * عند فشل الاتصال بالسيرفر لا يُحظر أحد (لا نعاقب بسبب خطأ شبكة).
 */
final class BanGate {
    private BanGate() { }

    private static final String PREFS = "babylon_ban";
    private static final long RECHECK_MS = 5 * 60 * 1000L;
    private static long last = 0L;

    interface Done { void onResult(boolean banned); }

    /** يُستدعى من BabylonApp عند ظهور الشاشة الرئيسية أو شاشة الدخول. */
    static void check(final Activity act) {
        if (act == null || act.isFinishing()) return;
        // حظر محفوظ ما زال ساريًا: نعرض الشاشة فوراً (حتى بلا إنترنت) ثم نتحقق من السيرفر
        SharedPreferences sp = AppSettings.prefs(act.getApplicationContext(), PREFS);
        long until = sp.getLong("until", -1L);
        if (until != -1L && (until == 0L || until > System.currentTimeMillis())) {
            BannedActivity.show(act, sp.getString("kind", "ip"), until, sp.getString("ip", ""), sp.getString("contact", ""));
            force(act, null);   // نتحقق من السيرفر أيضاً: إن رُفع الحظر تُغلق الشاشة تلقائياً
            return;
        }
        long now = System.currentTimeMillis();
        if (now - last < RECHECK_MS) return;
        last = now;
        force(act, null);
    }

    /** يسأل السيرفر الآن (يُستخدم أيضاً من زر «إعادة المحاولة»). */
    static void force(final Activity act, final Done done) {
        final FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) { send(act, null, done); return; }
        u.getIdToken(false)
                .addOnSuccessListener(r -> send(act, r.getToken(), done))
                .addOnFailureListener(e -> send(act, null, done));
    }

    private static void send(final Activity act, String token, final Done done) {
        JSONObject body = new JSONObject();
        try {
            if (token != null) body.put("idToken", token);
            body.put("device", device(act));
        } catch (Exception ignored) { }
        EmailCode.post(act, "/api/gate", body, (http, j) -> {
            if (http != 200) { if (done != null) done.onResult(false); return; }   // فشل الاتصال: لا حظر
            SharedPreferences sp = AppSettings.prefs(act.getApplicationContext(), PREFS);
            boolean banned = j.optBoolean("banned");
            boolean signedOut = j.optBoolean("signedOut");
            if (banned) {
                long until = j.optLong("until", 0L);
                String kind = j.optString("kind", "ip");
                sp.edit().putLong("until", until).putString("kind", kind)
                        .putString("ip", j.optString("ip", "")).putString("contact", j.optString("contact", "")).apply();
                if (signedOut) signOut(act);
                BannedActivity.show(act, kind, until, j.optString("ip", ""), j.optString("contact", ""));
            } else {
                sp.edit().remove("until").remove("kind").remove("ip").remove("contact").apply();
                if (signedOut) {   // الحساب لم يعد موجوداً (حُذف): نعود لشاشة الدخول
                    signOut(act);
                    Intent i = new Intent(act, Main2Activity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    act.startActivity(i);
                } else {
                    BannedActivity.dismissIfShowing();
                }
            }
            if (done != null) done.onResult(banned);
        });
    }

    private static void signOut(Activity act) {
        try {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u != null) Notifier.unregister(act.getApplicationContext(), u.getUid());
        } catch (Throwable ignored) { }
        try { FirebaseAuth.getInstance().signOut(); } catch (Throwable ignored) { }
    }

    /** معلومات الجهاز (يراها المطوّر فقط). */
    @SuppressWarnings("deprecation")
    private static JSONObject device(Context c) throws Exception {
        JSONObject d = new JSONObject();
        d.put("model", Build.MODEL);
        d.put("brand", Build.MANUFACTURER);
        d.put("android", Build.VERSION.RELEASE);
        d.put("sdk", Build.VERSION.SDK_INT);
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            d.put("app", pi.versionName + " (" + (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode) + ")");
        } catch (Throwable ignored) { }
        d.put("lang", Locale.getDefault().toString());
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni != null) d.put("net", ni.getTypeName());
        } catch (Throwable ignored) { }
        return d;
    }
}
