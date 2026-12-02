package com.babylon.chat.iq;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** أزرار إشعارات المكالمة: «رفض» (من إشعار الرنّة) و«إنهاء» (من إشعار المكالمة الجارية). */
public class CallActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(final Context c, Intent i) {
        String a = i.getAction();
        if (CallKit.ACT_DECLINE.equals(a)) {
            final String callId = i.getStringExtra(CallKit.EXTRA_CALL_ID);
            CallKit.cancelIncoming(c);
            final PendingResult pr = goAsync();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { if (callId != null && !callId.isEmpty()) CallKit.apiBlocking("decline", callId, ""); }
                    catch (Throwable ignored) { }
                    finally { pr.finish(); }
                }
            }).start();
        } else if (CallKit.ACT_END.equals(a)) {
            CallActivity.endActive();
        }
    }
}
