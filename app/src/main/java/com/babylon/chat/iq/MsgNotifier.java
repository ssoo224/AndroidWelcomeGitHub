package com.babylon.chat.iq;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.widget.RemoteViews;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.RemoteInput;

import java.util.ArrayList;
import java.util.List;

/**
 * يبني إشعار الرسالة بشكل تيليجرام: صورة المرسل الدائرية على اليمين + اسمه + نص الرسالة،
 * وتحته زرّا «رد» (إدخال مباشر من الإشعار) و«اعتبارها مقروءة». النقر يفتح المحادثة نفسها.
 *
 * ملاحظة: التطبيق يعمل بواجهة LTR إجبارية (بلا supportsRtl)، فقوالب النظام تضع الصورة يساراً.
 * لذلك نستخدم تخطيطاً مخصّصاً (notif_chat) يضع الصورة يميناً، داخل DecoratedCustomViewStyle
 * حتى يرسم النظام الترويسة وأزرار الإجراءات كالمعتاد.
 */
final class MsgNotifier {
    private MsgNotifier() { }

    static final String EXTRA_UID = "bb_open_uid";
    static final String EXTRA_NAME = "bb_open_name";
    static final String ACT_REPLY = "com.babylon.chat.iq.NOTIF_REPLY";
    static final String ACT_READ = "com.babylon.chat.iq.NOTIF_READ";
    static final String KEY_REPLY = "bb_reply_text";
    static final String X_CHAT = "chatId", X_SENDER = "senderId", X_NAME = "senderName";
    private static final String X_LINES = "bb_lines", X_AVATAR = "bb_avatar";
    private static final int MAX_LINES = 8;

    // ================================================================== بناء الإشعار
    static void show(Context c, String chatId, String senderId, String name, String photo, String text, long ts) {
        Notifier.ensureChannel(c);
        NotificationManagerCompat nm = NotificationManagerCompat.from(c);
        if (!nm.areNotificationsEnabled()) return;

        final int px = Math.round(c.getResources().getDisplayMetrics().density * 56);
        Bitmap av = Notifier.avatar(photo, name, px);

        ArrayList<String> lines = existingLines(c, chatId);
        lines.add(text);
        trim(lines);

        Notification n = build(c, chatId, senderId, name, av, lines, ts, false).build();
        try {
            nm.notify(Notifier.tagFor(chatId), Notifier.idFor(chatId), n);
            nm.notify(Notifier.SUMMARY_ID, summary(c));
        } catch (SecurityException ignored) { }   // إذن POST_NOTIFICATIONS غير ممنوح
    }

    private static NotificationCompat.Builder build(Context c, String chatId, String senderId, String name, Bitmap av,
                                                    List<String> lines, long ts, boolean quiet) {
        final int rc = Math.abs(chatId.hashCode() % 100000) * 4;
        final int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        final int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;

        // النقر: يفتح المحادثة
        Intent open = new Intent(c, MassActivity.class)
                .setAction("bb.open." + chatId)
                .putExtra(EXTRA_UID, senderId).putExtra(EXTRA_NAME, name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, rc, open, PendingIntent.FLAG_UPDATE_CURRENT | immutable);

        // زر «رد»: إدخال نص من الإشعار نفسه
        RemoteInput ri = new RemoteInput.Builder(KEY_REPLY).setLabel("اكتب رداً...").build();
        Intent reply = actionIntent(c, ACT_REPLY, chatId, senderId, name);
        PendingIntent replyPi = PendingIntent.getBroadcast(c, rc + 1, reply, PendingIntent.FLAG_UPDATE_CURRENT | mutable);
        NotificationCompat.Action replyAct = new NotificationCompat.Action.Builder(R.drawable.ic_reply_16, "رد", replyPi)
                .addRemoteInput(ri)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .setAllowGeneratedReplies(true)
                .build();

        // زر «اعتبارها مقروءة»
        Intent read = actionIntent(c, ACT_READ, chatId, senderId, name);
        PendingIntent readPi = PendingIntent.getBroadcast(c, rc + 2, read, PendingIntent.FLAG_UPDATE_CURRENT | immutable);
        NotificationCompat.Action readAct = new NotificationCompat.Action.Builder(R.drawable.ic_check_16, "اعتبارها مقروءة", readPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false)
                .build();

        Notification pub = new NotificationCompat.Builder(c, Notifier.channelFor(c))
                .setSmallIcon(R.drawable.ic_stat_message).setColor(Notifier.GOLD)
                .setContentTitle("Babylon Chat").setContentText("رسالة جديدة").build();

        String last = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
        StringBuilder all = new StringBuilder();
        for (int i2 = 0; i2 < lines.size(); i2++) { if (i2 > 0) all.append('\n'); all.append(lines.get(i2)); }

        RemoteViews small = new RemoteViews(c.getPackageName(), R.layout.notif_chat);
        small.setTextViewText(R.id.notif_title, name);
        small.setTextViewText(R.id.notif_text, last);
        small.setImageViewBitmap(R.id.notif_avatar, av);
        RemoteViews big = new RemoteViews(c.getPackageName(), R.layout.notif_chat_big);
        big.setTextViewText(R.id.notif_title, name);
        big.setTextViewText(R.id.notif_text, all.toString());
        big.setImageViewBitmap(R.id.notif_avatar, av);

        Bundle ex = new Bundle();   // نحفظ الأسطر والصورة في الإشعار نفسه لتجميع الرسائل المتتالية لاحقاً
        ex.putStringArray(X_LINES, lines.toArray(new String[0]));
        ex.putParcelable(X_AVATAR, av);

        return new NotificationCompat.Builder(c, Notifier.channelFor(c))
                .setSmallIcon(R.drawable.ic_stat_message)
                .setColor(Notifier.GOLD)
                .setStyle(new NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(small)
                .setCustomBigContentView(big)
                .addExtras(ex)
                .setContentTitle(name)
                .setContentText(last)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setSound(Notifier.channelFor(c).equals(Notifier.CHANNEL_ID) ? Notifier.soundUri(c) : null)   // صوت التطبيق الخاص على أندرويد 7 وأقل (الأحدث يتبع القناة)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE | NotificationCompat.DEFAULT_LIGHTS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(pub)
                .setWhen(ts).setShowWhen(true)
                .setAutoCancel(true)
                .setOnlyAlertOnce(quiet)
                .setGroup(Notifier.GROUP_KEY)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setContentIntent(openPi)
                .addAction(replyAct)
                .addAction(readAct);
    }

    private static Intent actionIntent(Context c, String action, String chatId, String senderId, String name) {
        return new Intent(c, NotifActionReceiver.class).setAction(action)
                .putExtra(X_CHAT, chatId).putExtra(X_SENDER, senderId).putExtra(X_NAME, name);
    }

    /** ملخّص المجموعة: يجمع إشعارات عدة محادثات تحت إشعار واحد (مثل تيليجرام). */
    private static Notification summary(Context c) {
        return new NotificationCompat.Builder(c, Notifier.channelFor(c))
                .setSmallIcon(R.drawable.ic_stat_message)
                .setColor(Notifier.GOLD)
                .setContentTitle("Babylon Chat")
                .setContentText("رسائل جديدة")
                .setStyle(new NotificationCompat.InboxStyle().setSummaryText("رسائل جديدة"))
                .setGroup(Notifier.GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .build();
    }

    // ================================================================== أسطر المحادثة
    private static Bundle activeExtras(Context c, String chatId) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                for (android.service.notification.StatusBarNotification s : m.getActiveNotifications()) {
                    if (s.getId() == Notifier.idFor(chatId) && Notifier.tagFor(chatId).equals(s.getTag())) return s.getNotification().extras;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** أسطر الرسائل السابقة من الإشعار الظاهر لهذه المحادثة (فتتجمّع الرسائل المتتالية في إشعار واحد). */
    private static ArrayList<String> existingLines(Context c, String chatId) {
        ArrayList<String> out = new ArrayList<>();
        Bundle ex = activeExtras(c, chatId);
        if (ex != null) {
            String[] a = ex.getStringArray(X_LINES);
            if (a != null) for (String x : a) out.add(x);
        }
        return out;
    }

    /** يُبقي آخر MAX_LINES سطراً فقط. */
    private static void trim(List<String> l) { while (l.size() > MAX_LINES) l.remove(0); }

    /** بعد «رد» من الإشعار: يضيف ردّك في الإشعار نفسه (يوقف دوّارة الانتظار) دون إعادة تنبيه. */
    static void appendOwnReply(Context c, String chatId, String senderId, String name, String text) {
        try {
            if (Build.VERSION.SDK_INT < 23) { Notifier.cancelChat(c, chatId); return; }
            Bundle ex = activeExtras(c, chatId);
            if (ex == null) { Notifier.cancelChat(c, chatId); return; }
            ArrayList<String> lines = existingLines(c, chatId);
            lines.add("أنت: " + text);
            trim(lines);
            Bitmap av = null;
            android.os.Parcelable p = ex.getParcelable(X_AVATAR);
            if (p instanceof Bitmap) av = (Bitmap) p;
            if (av == null) av = Notifier.avatar(null, name, Math.round(c.getResources().getDisplayMetrics().density * 56));
            Notification n = build(c, chatId, senderId, name, av, lines, System.currentTimeMillis(), true).build();
            NotificationManagerCompat.from(c).notify(Notifier.tagFor(chatId), Notifier.idFor(chatId), n);
            return;
        } catch (Throwable ignored) { }
        Notifier.cancelChat(c, chatId);
    }
}
