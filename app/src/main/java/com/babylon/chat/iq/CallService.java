package com.babylon.chat.iq;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** خدمة أمامية (مايكروفون) تبقي المكالمة شغالة والمايك مفتوحاً حتى لو خرجت من التطبيق. */
public class CallService extends Service {
    static final String EXTRA_NAME = "call_service_name";
    static final String EXTRA_START = "call_service_start";

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String name = intent != null ? intent.getStringExtra(EXTRA_NAME) : "";
        long start = intent != null ? intent.getLongExtra(EXTRA_START, System.currentTimeMillis()) : System.currentTimeMillis();
        try {
            Notification n = CallKit.ongoing(this, name, start);
            if (Build.VERSION.SDK_INT >= 30) startForeground(CallKit.ID_ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(CallKit.ID_ONGOING, n);
        } catch (Throwable t) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        try { stopForeground(true); } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
