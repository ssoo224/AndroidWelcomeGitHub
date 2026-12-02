package com.babylon.chat.iq;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * استقبال إشعارات الرسائل عبر FCM (بدل الخدمة الأمامية). السيرفر يرسل رسالة بيانات فقط،
 * والتطبيق يبني الإشعار بنفسه بشكل تيليجرام (MsgNotifier): صورة المرسل + اسمه + نص الرسالة + «رد» و«اعتبارها مقروءة».
 */
public class PushService extends FirebaseMessagingService {

    @Override
    public void onNewToken(@NonNull String token) {
        try { PushClient.onNewToken(getApplicationContext()); } catch (Throwable ignored) { }
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage msg) {
        try {
            Map<String, String> d = msg.getData();
            FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
            if (me == null || d == null) return;
            String to = d.get("to");
            if (to != null && !to.isEmpty() && !to.equals(me.getUid())) return;   // توكن حساب آخر كان على هذا الجهاز
            Notifier.ensureChannel(this);
            if ("bc".equals(d.get("type"))) showBroadcast(d);
            else if ("msg".equals(d.get("type"))) showMessage(me.getUid(), d);
            else if ("call".equals(d.get("type"))) handleCall(d);
            else if ("call_end".equals(d.get("type"))) handleCallEnd(d);
        } catch (Throwable ignored) { }
    }

    private void showMessage(String myUid, Map<String, String> d) throws Exception {
        final String chatId = d.get("chatId"), from = d.get("fromUid");
        if (chatId == null || from == null || from.isEmpty()) return;
        long ts = 0;
        try { ts = Long.parseLong(d.get("ts")); } catch (Throwable ignored) { }
        if (ts <= 0) ts = System.currentTimeMillis();

        if (Notifier.isForeground() && Notifier.isChatOpen(chatId)) return;   // المحادثة مفتوحة أمامي
        if (AppSettings.prefs(this, "babylon_ui").getStringSet("muted_users", new java.util.HashSet<String>()).contains(from)) return;   // مكتوم

        android.content.SharedPreferences sp = AppSettings.prefs(this, "babylon_push");
        if (ts <= sp.getLong("shown_" + chatId, 0L)) return;   // وصل سابقاً
        sp.edit().putLong("shown_" + chatId, ts).apply();

        FirebaseFirestore db = FirebaseFirestore.getInstance();
        try {   // أنا حاظره
            DocumentSnapshot b = Tasks.await(db.collection("users").document(myUid).collection("blocks").document(from).get(), 5, TimeUnit.SECONDS);
            if (b != null && b.exists()) return;
        } catch (Throwable ignored) { }

        String text = d.get("text");
        if (text == null || text.trim().isEmpty()) text = "رسالة جديدة";

        String name = "", photo = "";
        try {   // اسم المرسل وصورته (الصورة base64 كبيرة فتُقرأ من ملفه)
            DocumentSnapshot us = Tasks.await(db.collection("users").document(from).get(), 7, TimeUnit.SECONDS);
            if (us != null && us.exists()) {
                String n = us.getString("name");
                if (n == null || n.trim().isEmpty()) n = us.getString("username");
                if (n != null) name = n.trim();
                if (!Boolean.TRUE.equals(us.getBoolean("hideAvatar"))) {
                    String ph = us.getString("photo");
                    if (ph == null || ph.isEmpty()) ph = us.getString("avatarUrl");
                    if (ph != null && !ph.isEmpty()) {
                        photo = ph;
                        if (!ph.startsWith("http") && ph.length() <= 64) {   // معرّف صورة داخل users/{uid}/photos
                            try {
                                DocumentSnapshot pd = Tasks.await(db.collection("users").document(from).collection("photos").document(ph).get(), 5, TimeUnit.SECONDS);
                                String bb = pd == null ? null : pd.getString("b");
                                photo = bb == null ? "" : bb;
                            } catch (Throwable t) { photo = ""; }
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        if (name.isEmpty()) name = "Babylon Chat";

        MsgNotifier.show(this, chatId, from, name, photo, text, ts);
    }

    /** مكالمة واردة: الواجهة مباشرة إن كان التطبيق أمامياً، وإلا إشعار بشاشة كاملة مع «رد/رفض». */
    private void handleCall(Map<String, String> d) {
        final String callId = d.get("callId"), from = d.get("fromUid");
        if (callId == null || from == null || from.isEmpty()) return;
        long ts = 0;
        try { ts = Long.parseLong(d.get("ts")); } catch (Throwable ignored) { }
        if (ts > 0 && System.currentTimeMillis() - ts > 50000L) return;   // رنّة وصلت متأخرة
        if (CallActivity.isBusy()) {   // أنا بمكالمة: نرفض تلقائياً
            new Thread(new Runnable() {
                @Override public void run() { CallKit.apiBlocking("decline", callId, ""); }
            }).start();
            return;
        }
        String name = d.get("name") == null ? "" : d.get("name");
        if (Notifier.isForeground()) {
            try { startActivity(CallKit.incomingIntent(this, callId, from, name, false)); return; } catch (Throwable ignored) { }
        }
        CallKit.showIncoming(this, callId, from, name);
    }

    /** انتهاء مكالمة من الطرف الآخر: نغلق الواجهة، ونُظهر «مكالمة فائتة» إن لم يُرَد عليها. */
    private void handleCallEnd(Map<String, String> d) {
        String callId = d.get("callId"), reason = d.get("reason"), from = d.get("fromUid");
        if (callId == null) return;
        try {
            sendBroadcast(new Intent(CallKit.ACT_REMOTE_END).setPackage(getPackageName())
                    .putExtra("callId", callId).putExtra("reason", reason == null ? "" : reason));
        } catch (Throwable ignored) { }
        if ("cancelled".equals(reason) || "missed".equals(reason)) {
            CallKit.cancelIncoming(this);
            if (from != null && !from.isEmpty()) CallKit.showMissed(this, from, d.get("name"));
        }
    }

    private void showBroadcast(Map<String, String> d) {
        String text = d.get("text");
        if (text == null || text.trim().isEmpty()) return;
        long ts = 0;
        try { ts = Long.parseLong(d.get("ts")); } catch (Throwable ignored) { }
        if (ts <= 0) ts = System.currentTimeMillis();
        try {
            PendingIntent pi = PendingIntent.getActivity(this, 7,
                    new Intent(this, MassActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            Notification n = new NotificationCompat.Builder(this, Notifier.channelFor(this))
                    .setSmallIcon(R.drawable.ic_stat_message)
                    .setContentTitle("إذاعة من Babylon Chat")
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setColor(Notifier.GOLD)
                    .setWhen(ts).setShowWhen(true)
                    .setAutoCancel(true).setContentIntent(pi).build();
            ((android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify("broadcast", 3, n);
        } catch (Throwable ignored) { }
    }
}
