package com.babylon.chat.iq;

import android.os.Handler;
import android.os.Looper;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Map;

/**
 * حالة الاتصال: عند فتح التطبيق (أي شاشة ظاهرة) يكتب users/{uid}: online=true + lastSeen كل 20 ثانية،
 * وعند مغادرته يكتب online=false + lastSeen. الطرف الآخر يعتبر الشخص متصلاً إن كان online=true وlastSeen أحدث من 45 ثانية.
 */
final class Presence {
    private static final long BEAT_MS = 20_000L;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static int started = 0;
    private static boolean beating = false;

    private static final Runnable BEAT = new Runnable() {
        @Override public void run() {
            if (started <= 0) { beating = false; return; }
            write(true);
            H.postDelayed(this, BEAT_MS);
        }
    };

    static void activityStarted() {
        started++;
        if (started == 1) {
            H.removeCallbacks(BEAT); beating = true;
            BEAT.run();   // يكتب متصل فوراً ثم يكرر كل 20 ثانية
        }
    }

    static void activityStopped() {
        started = Math.max(0, started - 1);
        if (started == 0) { H.removeCallbacks(BEAT); beating = false; write(false); }
    }

    private static void write(boolean online) {
        try {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u == null) return;
            Map<String, Object> m = new HashMap<>();
            m.put("online", online);
            m.put("lastSeen", System.currentTimeMillis());
            FirebaseFirestore.getInstance().collection("users").document(u.getUid()).set(m, SetOptions.merge());
        } catch (Throwable ignored) { }
    }
}
