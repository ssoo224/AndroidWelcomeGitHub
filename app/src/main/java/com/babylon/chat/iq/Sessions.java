package com.babylon.chat.iq;

import android.content.Context;
import android.os.Build;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * جلسات الحساب: كل جهاز يسجّل نفسه في users/{uid}/sessions/{deviceId}.
 * - عدد الأجهزة غير محدود (لا يوجد حد أقصى يحذف الجلسات تلقائياً).
 * - فترة الأهلية للتحكم بالجلسات الأخرى: 24 ساعة من وقت تسجيل الدخول (createdAt / serverCreatedAt).
 */
final class Sessions {
    private Sessions() { }

    static final long ELIGIBILITY_MS = 24L * 60L * 60L * 1000L;
    private static final String PREFS = "babylon_boot", KEY_ID = "device_id";
    private static final long TOUCH_EVERY = 5 * 60 * 1000L;
    private static long lastTouch = 0;

    static final class Row {
        String id, name, platform;
        long createdAt, lastActive;
        boolean current, admin, eligible;
        long remainingEligibilityMs;
    }

    interface ListCb { void done(List<Row> rows); }
    interface DoneCb { void done(boolean ok); }
    interface ActionCb { void done(boolean ok, String message); }

    static String deviceId(Context c) {
        try {
            android.content.SharedPreferences sp = AppSettings.prefs(c.getApplicationContext(), PREFS);
            String id = sp.getString(KEY_ID, null);
            if (id == null || id.isEmpty()) {
                id = UUID.randomUUID().toString();
                sp.edit().putString(KEY_ID, id).apply();
            }
            return id;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    static String deviceName() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String d = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (!m.isEmpty() && d.toLowerCase().startsWith(m.toLowerCase())) return d;
        String s = (m.isEmpty() ? "" : Character.toUpperCase(m.charAt(0)) + m.substring(1) + " ") + d;
        return s.trim().isEmpty() ? "جهاز أندرويد" : s.trim();
    }

    private static CollectionReference col(String uid) {
        return FirebaseFirestore.getInstance().collection("users").document(uid).collection("sessions");
    }

    /** يسجّل هذا الجهاز دون أي حد أقصى لعدد الأجهزة النشطة. */
    static void register(final Context c, final String uid, final DoneCb cb) {
        if (uid == null || uid.isEmpty()) {
            if (cb != null) cb.done(false);
            return;
        }
        final String me = deviceId(c);
        final long now = System.currentTimeMillis();
        col(uid).document(me).get().addOnSuccessListener((DocumentSnapshot snap) -> {
            try {
                Map<String, Object> data = new HashMap<>();
                data.put("name", deviceName());
                data.put("platform", "Android " + Build.VERSION.RELEASE);
                data.put("lastActive", now);
                data.put("lastActiveServer", FieldValue.serverTimestamp());
                if (snap == null || !snap.exists()) {
                    data.put("createdAt", now);
                    data.put("createdAtServer", FieldValue.serverTimestamp());
                } else {
                    long existingCreated = num(snap, "createdAt");
                    if (existingCreated <= 0L) {
                        data.put("createdAt", now);
                    }
                    if (snap.getTimestamp("createdAtServer") == null) {
                        data.put("createdAtServer", FieldValue.serverTimestamp());
                    }
                }
                col(uid).document(me).set(data, SetOptions.merge()).addOnCompleteListener(t -> {
                    lastTouch = System.currentTimeMillis();
                    if (cb != null) cb.done(t.isSuccessful());
                });
            } catch (Throwable t) {
                if (cb != null) cb.done(false);
            }
        }).addOnFailureListener(e -> {
            if (cb != null) cb.done(false);
        });
    }

    /** تحديث آخر نشاط (لا أكثر من مرة كل 5 دقائق). */
    static void touch(Context c, String uid) {
        long n = System.currentTimeMillis();
        if (uid == null || uid.isEmpty() || n - lastTouch < TOUCH_EVERY) return;
        lastTouch = n;
        try {
            Map<String, Object> upd = new HashMap<>();
            upd.put("lastActive", n);
            upd.put("lastActiveServer", FieldValue.serverTimestamp());
            col(uid).document(deviceId(c)).update(upd);
        } catch (Throwable ignored) { }
    }

    /** يراقب مستند جلسة هذا الجهاز: إن حُذف من جهاز آخر يُستدعى onEnded مرة واحدة. */
    static ListenerRegistration watchSelf(Context c, String uid, final Runnable onEnded) {
        final boolean[] seen = {false};
        return col(uid).document(deviceId(c)).addSnapshotListener((snap, e) -> {
            if (snap == null || snap.getMetadata().isFromCache()) return;
            if (snap.exists()) {
                seen[0] = true;
                return;
            }
            if (seen[0]) {
                seen[0] = false;
                if (onEnded != null) onEnded.run();
            }
        });
    }

    static long remainingEligibilityMs(Row currentRow, long referenceNowMs) {
        if (currentRow == null || currentRow.createdAt <= 0L) return 0L;
        long elapsed = Math.max(0L, referenceNowMs - currentRow.createdAt);
        return Math.max(0L, ELIGIBILITY_MS - elapsed);
    }

    static String formatRemaining(long remMs) {
        if (remMs <= 0L) return "متاح الآن";
        long totalMins = (remMs + 59999L) / 60000L;
        long hours = totalMins / 60L;
        long mins = totalMins % 60L;
        if (hours <= 0L) return mins + " دقيقة";
        if (mins == 0L) return hours + (hours == 1L ? " ساعة" : " ساعات");
        return hours + " س و " + mins + " د";
    }

    static void list(final Context c, String uid, final ListCb cb) {
        final String me = deviceId(c);
        col(uid).get().addOnSuccessListener((QuerySnapshot qs) -> {
            List<Row> out = new ArrayList<>();
            long maxServerTs = 0L;
            for (DocumentSnapshot d : qs.getDocuments()) {
                Row r = new Row();
                r.id = d.getId();
                r.name = d.getString("name") == null ? "جهاز" : d.getString("name");
                r.platform = d.getString("platform") == null ? "" : d.getString("platform");
                long createdSrv = tsMs(d, "createdAtServer");
                long createdLoc = num(d, "createdAt");
                r.createdAt = createdSrv > 0L ? createdSrv : createdLoc;
                long lastSrv = tsMs(d, "lastActiveServer");
                long lastLoc = num(d, "lastActive");
                r.lastActive = lastSrv > 0L ? lastSrv : lastLoc;
                if (lastSrv > maxServerTs) maxServerTs = lastSrv;
                if (createdSrv > maxServerTs) maxServerTs = createdSrv;
                r.current = me.equals(r.id);
                out.add(r);
            }
            long nowRef = maxServerTs > 0L ? Math.max(maxServerTs, System.currentTimeMillis()) : System.currentTimeMillis();
            Row adm = null;
            for (Row r : out) {
                if (adm == null || r.createdAt < adm.createdAt || (r.createdAt == adm.createdAt && r.id.compareTo(adm.id) < 0)) {
                    adm = r;
                }
                long rem = remainingEligibilityMs(r, nowRef);
                r.remainingEligibilityMs = rem;
                r.eligible = rem <= 0L;
            }
            if (adm != null) adm.admin = true;
            Collections.sort(out, new Comparator<Row>() {
                @Override
                public int compare(Row a, Row b) {
                    if (a.current != b.current) return a.current ? -1 : 1;
                    return Long.compare(b.lastActive, a.lastActive);
                }
            });
            if (cb != null) cb.done(out);
        }).addOnFailureListener(e -> {
            if (cb != null) cb.done(null);
        });
    }

    /** إنهاء جلسة جهاز محدد بعد التحقق من أهلية 24 ساعة للجهاز الحالي. */
    static void endEligible(final Context c, final String uid, final String targetDeviceId, final ActionCb cb) {
        if (uid == null || uid.isEmpty() || targetDeviceId == null || targetDeviceId.isEmpty()) {
            if (cb != null) cb.done(false, "بيانات الجلسة غير مكتملة");
            return;
        }
        final String me = deviceId(c);
        if (me.equals(targetDeviceId)) {
            col(uid).document(targetDeviceId).delete().addOnCompleteListener(t -> {
                if (cb != null) cb.done(t.isSuccessful(), t.isSuccessful() ? "تم إنهاء الجلسة" : "تعذر إنهاء الجلسة");
            });
            return;
        }
        list(c, uid, rows -> {
            if (rows == null) {
                if (cb != null) cb.done(false, "تعذر التحقق من الجلسات");
                return;
            }
            Row meRow = null;
            for (Row r : rows) if (r.current) { meRow = r; break; }
            if (meRow != null && !meRow.eligible) {
                if (cb != null) cb.done(false, "يلزم مرور 24 ساعة على هذا الجهاز (متبقي " + formatRemaining(meRow.remainingEligibilityMs) + ")");
                return;
            }
            end(uid, targetDeviceId, ok -> {
                if (cb != null) cb.done(ok, ok ? "تم إنهاء الجلسة" : "تعذر إنهاء الجلسة");
            });
        });
    }

    static void end(String uid, String deviceId, final DoneCb cb) {
        col(uid).document(deviceId).delete().addOnCompleteListener(t -> {
            if (cb != null) cb.done(t.isSuccessful());
        });
    }

    /** تسجيل الخروج من كل الأجهزة الأخرى (مشروط بأهلية 24 ساعة للجهاز الحالي). */
    static void endOthersEligible(final Context c, final String uid, final ActionCb cb) {
        if (uid == null || uid.isEmpty()) {
            if (cb != null) cb.done(false, "الحساب غير معروف");
            return;
        }
        list(c, uid, rows -> {
            if (rows == null) {
                if (cb != null) cb.done(false, "تعذر التحقق من الجلسات");
                return;
            }
            Row meRow = null;
            for (Row r : rows) if (r.current) { meRow = r; break; }
            if (meRow != null && !meRow.eligible) {
                if (cb != null) cb.done(false, "لا يمكنك إخراج باقي الأجهزة قبل مرور 24 ساعة (متبقي " + formatRemaining(meRow.remainingEligibilityMs) + ")");
                return;
            }
            endOthers(c, uid, ok -> {
                if (cb != null) cb.done(ok, ok ? "تم إنهاء جميع الجلسات الأخرى" : "تعذر إنهاء الجلسات الأخرى");
            });
        });
    }

    static void endOthers(final Context c, final String uid, final DoneCb cb) {
        final String me = deviceId(c);
        col(uid).get().addOnSuccessListener(qs -> {
            WriteBatch wb = FirebaseFirestore.getInstance().batch();
            for (DocumentSnapshot d : qs.getDocuments()) {
                if (!me.equals(d.getId())) wb.delete(d.getReference());
            }
            wb.commit().addOnCompleteListener(t -> {
                if (cb != null) cb.done(t.isSuccessful());
            });
        }).addOnFailureListener(e -> {
            if (cb != null) cb.done(false);
        });
    }

    /** حذف كل جلسات الحساب (يُستخدم للخروج الكامل من كل الأجهزة). */
    static void removeAll(final String uid, final DoneCb cb) {
        if (uid == null || uid.isEmpty()) {
            if (cb != null) cb.done(false);
            return;
        }
        col(uid).get().addOnSuccessListener(qs -> {
            WriteBatch wb = FirebaseFirestore.getInstance().batch();
            for (DocumentSnapshot d : qs.getDocuments()) wb.delete(d.getReference());
            wb.commit().addOnCompleteListener(t -> {
                if (cb != null) cb.done(t.isSuccessful());
            });
        }).addOnFailureListener(e -> {
            if (cb != null) cb.done(false);
        });
    }

    /** يحذف جلسة هذا الجهاز عند تسجيل الخروج. */
    static void removeSelf(Context c, String uid) {
        try {
            if (uid != null && !uid.isEmpty()) col(uid).document(deviceId(c)).delete();
        } catch (Throwable ignored) { }
    }

    private static long num(DocumentSnapshot d, String f) {
        try {
            Long v = d.getLong(f);
            return v == null ? 0L : v;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static long tsMs(DocumentSnapshot d, String f) {
        try {
            Timestamp ts = d.getTimestamp(f);
            return ts == null ? 0L : ts.toDate().getTime();
        } catch (Throwable t) {
            return 0L;
        }
    }

    static String ago(long ts) {
        if (ts <= 0) return "—";
        long m = Math.max(0, (System.currentTimeMillis() - ts) / 60000L);
        if (m < 5) return "نشط الآن";
        if (m < 60) return "قبل " + m + " دقيقة";
        long h = m / 60;
        if (h < 24) return "قبل " + h + (h == 1 ? " ساعة" : " ساعات");
        long d = h / 24;
        return "قبل " + d + (d == 1 ? " يوم" : " أيام");
    }
}
