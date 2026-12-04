package com.babylon.chat.iq;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.widget.RemoteViews;

import androidx.core.app.NotificationCompat;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

/** أدوات المكالمات الصوتية: الثوابت، قنوات الإشعارات، نداءات السيرفر، وإشعارات (وارد / جارٍ / فائت). */
final class CallKit {
    private CallKit() { }

    static final String CH_CALLS = "babylon_calls_v1";
    static final String CH_ONGOING = "babylon_call_ongoing_v1";
    static final int ID_INCOMING = 7001, ID_ONGOING = 7002;
    static final long RING_MS = 45000L;

    static final String EXTRA_MODE = "call_mode";            // out | in
    static final String EXTRA_PEER_UID = "call_peer_uid";
    static final String EXTRA_PEER_NAME = "call_peer_name";
    static final String EXTRA_CALL_ID = "call_id";
    static final String EXTRA_AUTO_ACCEPT = "call_auto_accept";
    static final String ACT_DECLINE = "com.babylon.chat.iq.CALL_DECLINE";
    static final String ACT_END = "com.babylon.chat.iq.CALL_END_NOW";
    static final String ACT_REMOTE_END = "com.babylon.chat.iq.CALL_REMOTE_END";

    static int piFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

    static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm.getNotificationChannel(CH_CALLS) == null) {
                NotificationChannel ch = new NotificationChannel(CH_CALLS, "المكالمات الواردة", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("رنّة المكالمات الصوتية الواردة");
                ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 800, 600, 800, 600, 800});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
            if (nm.getNotificationChannel(CH_ONGOING) == null) {
                NotificationChannel ch = new NotificationChannel(CH_ONGOING, "المكالمة الجارية", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("إشعار المكالمة أثناء التحدث");
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ السيرفر
    /** نداء متزامن لـ /api/call (من خيط خلفي فقط). يعيد JSON فيه "_code" (-1 عند فشل الاتصال). */
    static JSONObject apiBlocking(String action, String callId, String reason) {
        JSONObject out = new JSONObject();
        try {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u == null) return out;
            String tok = Tasks.await(u.getIdToken(false), 8, TimeUnit.SECONDS).getToken();
            JSONObject body = EmailCode.jo("idToken", tok, "action", action, "callId", callId, "reason", reason == null ? "" : reason);
            return postJson("/api/call", body);
        } catch (Throwable t) {
            try { out.put("_code", -1); } catch (Exception ignored) { }
            return out;
        }
    }

    private static JSONObject postJson(String path, JSONObject body) {
        JSONObject j = new JSONObject();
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
            if (is != null) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                try { j = new JSONObject(bo.toString("UTF-8")); } catch (Exception ignored) { }
            }
            j.put("_code", code);
        } catch (Exception e) {
            try { j.put("_code", -1); } catch (Exception ignored) { }
        } finally {
            if (c != null) c.disconnect();
        }
        return j;
    }

    /** نداء غير متزامن مع نتيجة على خيط الواجهة (لـ start و accept). */
    static void api(final Activity act, final JSONObject extra, final EmailCode.Cb cb) {
        final FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) { cb.done(401, new JSONObject()); return; }
        u.getIdToken(false).addOnSuccessListener(r -> {
            try { extra.put("idToken", r.getToken()); } catch (Exception ignored) { }
            EmailCode.post(act, "/api/call", extra, cb);
        }).addOnFailureListener(e -> cb.done(-1, new JSONObject()));
    }

    // ------------------------------------------------------------------ بيانات الطرف الآخر
    /** {الاسم، الصورة} من Firestore (من خيط خلفي فقط). */
    static String[] fetchPeer(String uid) {
        String name = "", photo = "";
        try {
            FirebaseFirestore db = FirebaseFirestore.getInstance();
            DocumentSnapshot us = Tasks.await(db.collection("users").document(uid).get(), 7, TimeUnit.SECONDS);
            if (us != null && us.exists()) {
                String n = us.getString("name");
                if (n == null || n.trim().isEmpty()) n = us.getString("username");
                if (n != null) name = n.trim();
                if (!Boolean.TRUE.equals(us.getBoolean("hideAvatar"))) {
                    String ph = us.getString("photo");
                    if (ph == null || ph.isEmpty()) ph = us.getString("avatarUrl");
                    if (ph != null && !ph.isEmpty()) {
                        photo = ph;
                        if (!ph.startsWith("http") && ph.length() <= 64) {
                            try {
                                DocumentSnapshot pd = Tasks.await(db.collection("users").document(uid).collection("photos").document(ph).get(), 5, TimeUnit.SECONDS);
                                String bb = pd == null ? null : pd.getString("b");
                                photo = bb == null ? "" : bb;
                            } catch (Throwable t) { photo = ""; }
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        return new String[]{name, photo};
    }

    // ------------------------------------------------------------------ الإشعارات
    static Intent incomingIntent(Context c, String callId, String fromUid, String name, boolean autoAccept) {
        return new Intent(c, CallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_MODE, "in")
                .putExtra(EXTRA_CALL_ID, callId)
                .putExtra(EXTRA_PEER_UID, fromUid)
                .putExtra(EXTRA_PEER_NAME, name == null ? "" : name)
                .putExtra(EXTRA_AUTO_ACCEPT, autoAccept);
    }

    /** إشعار مكالمة واردة (شاشة كاملة إن سُمح، وإلا إشعار منبثق) مع «رد» و«رفض». */
    static void showIncoming(Context c, String callId, String fromUid, String name) {
        try {
            ensureChannels(c);
            String nm = name == null ? "" : name;
            String photo = "";
            try {
                String[] p = fetchPeer(fromUid);
                if (!p[0].isEmpty()) nm = p[0];
                photo = p[1];
            } catch (Throwable ignored) { }
            Bitmap av = null;
            try { av = Notifier.avatar(photo, nm.isEmpty() ? "?" : nm, 160); } catch (Throwable ignored) { }

            // تخطيط مخصّص: الصورة يميناً (التطبيق LTR إجباري فقوالب النظام تضعها يساراً)
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.notif_chat);
            rv.setTextViewText(R.id.notif_title, nm.isEmpty() ? "Babylon Chat" : nm);
            rv.setTextViewText(R.id.notif_text, "مكالمة صوتية واردة...");
            if (av != null) rv.setImageViewBitmap(R.id.notif_avatar, av);

            PendingIntent full = PendingIntent.getActivity(c, 11, incomingIntent(c, callId, fromUid, nm, false), piFlags());
            PendingIntent answer = PendingIntent.getActivity(c, 12, incomingIntent(c, callId, fromUid, nm, true), piFlags());
            PendingIntent decline = PendingIntent.getBroadcast(c, 13,
                    new Intent(c, CallActionReceiver.class).setAction(ACT_DECLINE).putExtra(EXTRA_CALL_ID, callId), piFlags());

            // العرض الموسّع/المنبثق: فيه زرّا «رفض» الأحمر و«رد» الأخضر (بدل أزرار النظام الرمادية)
            RemoteViews big = new RemoteViews(c.getPackageName(), R.layout.notif_call);
            big.setTextViewText(R.id.notif_title, nm.isEmpty() ? "Babylon Chat" : nm);
            big.setTextViewText(R.id.notif_text, "مكالمة صوتية واردة...");
            if (av != null) big.setImageViewBitmap(R.id.notif_avatar, av);
            big.setOnClickPendingIntent(R.id.btn_answer, answer);
            big.setOnClickPendingIntent(R.id.btn_decline, decline);

            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH_CALLS)
                    .setSmallIcon(R.drawable.ic_stat_message)
                    .setContentTitle(nm.isEmpty() ? "Babylon Chat" : nm)
                    .setContentText("مكالمة صوتية واردة...")
                    .setStyle(new NotificationCompat.DecoratedCustomViewStyle())
                    .setCustomContentView(rv)
                    .setCustomBigContentView(big)
                    .setCustomHeadsUpContentView(big)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setColor(Notifier.GOLD)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setTimeoutAfter(RING_MS)
                    .setFullScreenIntent(full, true)
                    .setContentIntent(full);
            if (Build.VERSION.SDK_INT < 26) {
                b.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
                b.setVibrate(new long[]{0, 800, 600, 800, 600, 800});
            }
            Notification n = b.build();
            n.flags |= Notification.FLAG_INSISTENT;   // يكرّر الرنّة حتى الرد أو انتهاء المهلة
            ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(ID_INCOMING, n);
        } catch (Throwable ignored) { }
    }

    static void cancelIncoming(Context c) {
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(ID_INCOMING); } catch (Throwable ignored) { }
    }

    /** إشعار «مكالمة فائتة»: يفتح محادثة المتصل. */
    static void showMissed(Context c, String fromUid, String name) {
        try {
            Notifier.ensureChannel(c);
            String nm = name == null ? "" : name;
            if (nm.isEmpty()) { String[] p = fetchPeer(fromUid); nm = p[0]; }
            Intent open = new Intent(c, MassActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MsgNotifier.EXTRA_UID, fromUid)
                    .putExtra(MsgNotifier.EXTRA_NAME, nm);
            PendingIntent pi = PendingIntent.getActivity(c, 7100 + (fromUid.hashCode() & 0xff), open, piFlags());
            Notification n = new NotificationCompat.Builder(c, Notifier.channelFor(c))
                    .setSmallIcon(R.drawable.ic_stat_message)
                    .setContentTitle("مكالمة فائتة")
                    .setContentText(nm.isEmpty() ? "مكالمة صوتية فائتة" : "من " + nm)
                    .setCategory("missed_call")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setColor(Notifier.GOLD)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify("missed_call", 7100 + (fromUid.hashCode() & 0xff), n);
        } catch (Throwable ignored) { }
    }

    /** إشعار المكالمة الجارية (للخدمة الأمامية): عدّاد + زر «إنهاء». */
    static Notification ongoing(Context c, String name, long startWall) {
        ensureChannels(c);
        PendingIntent open = PendingIntent.getActivity(c, 21,
                new Intent(c, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), piFlags());
        PendingIntent end = PendingIntent.getBroadcast(c, 22, new Intent(c, CallActionReceiver.class).setAction(ACT_END), piFlags());
        return new NotificationCompat.Builder(c, CH_ONGOING)
                .setSmallIcon(R.drawable.ic_stat_message)
                .setContentTitle("مكالمة جارية")
                .setContentText(name == null || name.isEmpty() ? "Babylon Chat" : name)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setColor(Notifier.GOLD)
                .setOngoing(true)
                .setUsesChronometer(true)
                .setWhen(startWall)
                .setShowWhen(true)
                .setContentIntent(open)
                .addAction(0, "إنهاء", end)
                .build();
    }
}
