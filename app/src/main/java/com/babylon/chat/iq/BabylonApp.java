package com.babylon.chat.iq;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

/** يطبّق خط التطبيق المختار على كل شاشة تُفتح. */
public class BabylonApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // التخزين المحلي الجديد: إعدادات JSON + مجلدات الوسائط الداخلية (وترحيل/حذف القديم لمرة واحدة)
        try { AppSettings.init(this); } catch (Throwable ignored) { }
        try { MediaFiles.init(this); } catch (Throwable ignored) { }
        try { LegacyStorage.cleanup(this); } catch (Throwable ignored) { }
        try { Notifier.ensureChannel(this); } catch (Throwable ignored) { }   // قناة إشعارات الرسائل
        // كاش Firestore على الجهاز بلا حد أقصى (الافتراضي 100MB ويُحذف القديم): الرسائل تبقى محلياً وتُقرأ منه بدل إعادة تنزيلها
        try {
            com.google.firebase.firestore.FirebaseFirestore.getInstance().setFirestoreSettings(
                    new com.google.firebase.firestore.FirebaseFirestoreSettings.Builder()
                            .setPersistenceEnabled(true)
                            .setCacheSizeBytes(com.google.firebase.firestore.FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                            .build());
        } catch (Throwable ignored) { }
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { FontManager.install(a); Notifier.activityStarted(); Presence.activityStarted(); }
            @Override public void onActivityResumed(Activity a) {
                FontManager.install(a);
                // فحص التحديث عند فتح التطبيق (شاشة الدخول أو الرئيسية)، مرة كل 10 دقائق كحد أقصى
                if (a instanceof MassActivity || a instanceof Main2Activity) {
                    try { BanGate.check(a); } catch (Throwable ignored) { }       // حظر IP/إيميل + تسجيل معلومات الجهاز
                    try { UpdateChecker.check(a); } catch (Throwable ignored) { }
                }
            }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { Notifier.activityStopped(); Presence.activityStopped(); }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }
}
