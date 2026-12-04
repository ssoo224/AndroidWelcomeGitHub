package com.babylon.chat.iq;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import io.agora.rtc2.ChannelMediaOptions;
import io.agora.rtc2.Constants;
import io.agora.rtc2.IRtcEngineEventHandler;
import io.agora.rtc2.RtcEngine;
import io.agora.rtc2.RtcEngineConfig;

/**
 * شاشة المكالمة الصوتية (واردة/صادرة) بطابع التطبيق الذهبي.
 * الإشارة (رنّة/رفض/إنهاء) عبر سيرفر Vercel + FCM، والصوت عبر Agora.
 */
public class CallActivity extends Activity {

    static volatile CallActivity current;

    static boolean isBusy() {
        CallActivity a = current;
        return a != null && !a.ended;
    }

    /** إنهاء المكالمة الجارية (من زر إشعارها). */
    static void endActive() {
        CallActivity a = current;
        if (a != null) a.endCall("انتهت المكالمة", true);
    }

    static void startOutgoing(Activity from, String peerUid, String peerName) {
        CallActivity a = current;
        if (a != null && !a.ended) {   // مكالمة قائمة: نرجع إليها
            from.startActivity(new Intent(from, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            return;
        }
        if (a != null) { a.finish(); current = null; }
        from.startActivity(new Intent(from, CallActivity.class)
                .putExtra(CallKit.EXTRA_MODE, "out")
                .putExtra(CallKit.EXTRA_PEER_UID, peerUid)
                .putExtra(CallKit.EXTRA_PEER_NAME, peerName == null ? "" : peerName));
    }

    // ------------------------------------------------------------------ الحالة
    private boolean incoming, ended, active, accepted, timedOut;
    private String callId = "", peerUid = "", peerName = "";
    private boolean dark, muted, speaker;
    private long activeSince;
    private RtcEngine engine;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Ringtone ringtone;
    private Vibrator vib;
    private android.media.ToneGenerator ringback;   // نغمة «يرن...» عند المتصل
    private Runnable afterPerm;
    private BroadcastReceiver remoteEndRx;

    // ------------------------------------------------------------------ الواجهة
    private TextView nameTv, statusTv;
    private ImageView avatarIv;
    private View ring;
    private ValueAnimator pulse;
    private LinearLayout controls;
    private Btn bMute, bSpeaker, bEnd, bAccept, bDecline;
    private int cInk, cMuted, cGold, cGlass;

    private final Runnable ringTimeout = new Runnable() {
        @Override public void run() {
            if (ended || active) return;
            if (incoming) endCall("مكالمة فائتة", false);
            else { timedOut = true; endCall("لم يُجب", true); }
        }
    };
    private final Runnable joinGuard = new Runnable() {
        @Override public void run() {
            if (!ended && !active) endCall("تعذّر الاتصال بالطرف الآخر", true);
        }
    };
    private final Runnable dropEnd = new Runnable() {
        @Override public void run() {
            if (!ended) endCall("انقطع الاتصال", true);
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (ended || !active) return;
            long s = (SystemClock.elapsedRealtime() - activeSince) / 1000;
            setStatus(String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60), true);
            h.postDelayed(this, 1000);
        }
    };

    private final IRtcEngineEventHandler rtcHandler = new IRtcEngineEventHandler() {
        @Override public void onJoinChannelSuccess(String channel, int uid, int elapsed) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try { if (engine != null) engine.setEnableSpeakerphone(speaker); } catch (Throwable ignored) { }
                }
            });
        }
        @Override public void onUserJoined(int uid, int elapsed) {
            runOnUiThread(new Runnable() { @Override public void run() { onRemoteJoined(); } });
        }
        @Override public void onUserOffline(final int uid, final int reason) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (ended) return;
                    if (reason == 0) endCall("انتهت المكالمة", false);   // غادر بنفسه
                    else { setStatus("الاتصال ضعيف...", false); h.postDelayed(dropEnd, 12000); }   // انقطاع: ننتظر رجوعه
                }
            });
        }
        public void onConnectionLost() {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (!ended) setStatus("الاتصال ضعيف...", false); }
            });
        }
    };

    // ------------------------------------------------------------------ دورة الحياة
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        incoming = "in".equals(in.getStringExtra(CallKit.EXTRA_MODE));
        callId = nz(in.getStringExtra(CallKit.EXTRA_CALL_ID));
        peerUid = nz(in.getStringExtra(CallKit.EXTRA_PEER_UID));
        peerName = nz(in.getStringExtra(CallKit.EXTRA_PEER_NAME));
        if (peerUid.isEmpty() || (incoming && callId.isEmpty()) || (current != null && current != this && !current.ended)) {
            ended = true;   // لا نبني شيئاً: onDestroy لن يحاول إنهاء مكالمة غير موجودة
            finish();
            return;
        }
        current = this;
        dark = AuthTheme.isDark(this);

        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);

        buildUi();
        registerRemoteEnd();
        loadPeerAsync();

        if (incoming) {
            CallKit.cancelIncoming(this);   // نوقف رنّة الإشعار، والرنّة هنا
            startRinging();
            setStatus("مكالمة صوتية واردة", false);
            setControls(bDecline, bAccept);
            startPulse();
            h.postDelayed(ringTimeout, CallKit.RING_MS);
            if (in.getBooleanExtra(CallKit.EXTRA_AUTO_ACCEPT, false)) h.post(new Runnable() { @Override public void run() { acceptCall(); } });
        } else {
            setStatus("جارٍ الاتصال...", false);
            setControls(bEnd);
            startPulse();
            ensureMicThen(new Runnable() { @Override public void run() { beginOutgoing(); } });
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override public void onBackPressed() {
        if (active) moveTaskToBack(true);   // أثناء الحديث: تصغير فقط، المكالمة تستمر
    }

    @Override protected void onDestroy() {
        try { if (remoteEndRx != null) unregisterReceiver(remoteEndRx); } catch (Throwable ignored) { }
        if (!ended) endCall("انتهت المكالمة", true);
        stopPulse();
        stopRinging();
        h.removeCallbacksAndMessages(null);
        if (current == this) current = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ المايك
    private void ensureMicThen(Runnable r) {
        if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            r.run();
            return;
        }
        afterPerm = r;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 77);
    }

    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        super.onRequestPermissionsResult(rc, perms, res);
        if (rc != 77) return;
        Runnable r = afterPerm;
        afterPerm = null;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && r != null) {
            r.run();
        } else {
            Toast.makeText(this, "لازم تسمح باستخدام المايك حتى تتم المكالمة", Toast.LENGTH_LONG).show();
            if (incoming) declineCall(); else endCall("لم يُسمح باستخدام المايك", false);
        }
    }

    // ------------------------------------------------------------------ منطق المكالمة
    private void beginOutgoing() {
        if (ended) return;
        CallKit.api(this, EmailCode.jo("action", "start", "to", peerUid), new EmailCode.Cb() {
            @Override public void done(int http, JSONObject j) {
                if (ended) return;
                if (http != 200) { endCall(apiError(http, j), false); return; }
                if (j.optBoolean("busy")) { endCall("المستخدم مشغول بمكالمة", false); return; }
                if (j.optBoolean("unavailable")) { endCall("المستخدم غير متاح حالياً", false); return; }
                callId = j.optString("callId", "");
                setStatus("يرن...", false);
                joinAgora(j);
                startRingback();
                h.postDelayed(ringTimeout, CallKit.RING_MS);
            }
        });
    }

    private void acceptCall() {
        if (ended || accepted) return;
        ensureMicThen(new Runnable() {
            @Override public void run() {
                if (ended || accepted) return;
                accepted = true;
                stopRinging();
                h.removeCallbacks(ringTimeout);
                setStatus("جارٍ الاتصال...", false);
                setControls(bEnd);
                CallKit.api(CallActivity.this, EmailCode.jo("action", "accept", "callId", callId), new EmailCode.Cb() {
                    @Override public void done(int http, JSONObject j) {
                        if (ended) return;
                        if (http != 200) { endCall(apiError(http, j), false); return; }
                        joinAgora(j);
                        h.postDelayed(joinGuard, 20000);
                    }
                });
            }
        });
    }

    private void declineCall() { endCall("تم الرفض", true); }

    private void joinAgora(JSONObject j) {
        try {
            RtcEngineConfig cfg = new RtcEngineConfig();
            cfg.mContext = getApplicationContext();
            cfg.mAppId = j.getString("appId");
            cfg.mEventHandler = rtcHandler;
            engine = RtcEngine.create(cfg);
            ChannelMediaOptions o = new ChannelMediaOptions();
            o.clientRoleType = Constants.CLIENT_ROLE_BROADCASTER;
            o.channelProfile = Constants.CHANNEL_PROFILE_COMMUNICATION;
            o.publishMicrophoneTrack = true;
            int rc = engine.joinChannel(j.getString("token"), j.getString("channel"), j.getInt("uid"), o);
            if (rc != 0) endCall("تعذّر تشغيل الصوت (" + rc + ")", true);
        } catch (Throwable t) {
            endCall("تعذّر تشغيل المكالمة", true);
        }
    }

    private void onRemoteJoined() {
        if (ended) return;
        h.removeCallbacks(dropEnd);
        if (active) { setStatus(statusTv.getText().toString(), true); return; }
        h.removeCallbacks(ringTimeout);
        h.removeCallbacks(joinGuard);
        active = true;
        activeSince = SystemClock.elapsedRealtime();
        stopPulse();
        stopRinging();
        setControls(bSpeaker, bEnd, bMute);
        h.post(tick);
        try {
            Intent s = new Intent(this, CallService.class)
                    .putExtra(CallService.EXTRA_NAME, peerName)
                    .putExtra(CallService.EXTRA_START, System.currentTimeMillis());
            ContextCompat.startForegroundService(this, s);
        } catch (Throwable ignored) { }
    }

    private void endCall(String msg, boolean notifyServer) {
        if (ended) return;
        ended = true;
        h.removeCallbacksAndMessages(null);
        stopPulse();
        stopRinging();
        setStatus(msg, false);
        controls.setVisibility(View.INVISIBLE);

        final String id = callId;
        if (notifyServer && !id.isEmpty()) {
            final String action = incoming ? (accepted ? "end" : "decline") : (active ? "end" : "cancel");
            final String reason = timedOut ? "timeout" : "";
            new Thread(new Runnable() {
                @Override public void run() { CallKit.apiBlocking(action, id, reason); }
            }).start();
        }
        try { stopService(new Intent(this, CallService.class)); } catch (Throwable ignored) { }
        releaseEngine();
        CallKit.cancelIncoming(this);
        h.postDelayed(new Runnable() { @Override public void run() { finish(); } }, 1300);
    }

    private void releaseEngine() {
        final RtcEngine e = engine;
        engine = null;
        if (e == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try { e.leaveChannel(); } catch (Throwable ignored) { }
                try { RtcEngine.destroy(); } catch (Throwable ignored) { }
            }
        }).start();
    }

    private String apiError(int http, JSONObject j) {
        if (http == -1) return "تعذّر الاتصال، تحقق من الإنترنت";
        if (http == 410) return "انتهت المكالمة";
        if (http == 401) return "انتهت الجلسة، سجّل الدخول من جديد";
        if (http == 429) return j.optString("error", "انتظر قليلاً");
        String detail = j.optString("detail", "");
        if (http == 500 && detail.contains("AGORA")) return "خدمة المكالمات غير مفعّلة بعد على السيرفر";
        return j.optString("error", "حدث خطأ، حاول مرة أخرى") + " (" + http + ")";
    }

    private void registerRemoteEnd() {
        remoteEndRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String id = i.getStringExtra("callId");
                String reason = i.getStringExtra("reason");
                if (ended || id == null || !id.equals(callId)) return;
                String msg = "declined".equals(reason) ? "رفض المكالمة"
                        : "ended".equals(reason) ? "انتهت المكالمة" : "أنهى المتصل المحاولة";
                endCall(msg, false);
            }
        };
        ContextCompat.registerReceiver(this, remoteEndRx, new IntentFilter(CallKit.ACT_REMOTE_END), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void loadPeerAsync() {
        new Thread(new Runnable() {
            @Override public void run() {
                final String[] p = CallKit.fetchPeer(peerUid);
                final String nm = !p[0].isEmpty() ? p[0] : peerName;
                Bitmap bmp = null;
                try { bmp = Notifier.avatar(p[1], nm.isEmpty() ? "?" : nm, dp(240)); } catch (Throwable ignored) { }
                final Bitmap av = bmp;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!nm.isEmpty()) { peerName = nm; nameTv.setText(nm); }
                        if (av != null) avatarIv.setImageBitmap(av);
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------ رنّة واهتزاز
    private void startRinging() {
        try {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if (ringtone != null) {
                ringtone.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                if (Build.VERSION.SDK_INT >= 28) ringtone.setLooping(true);
                ringtone.play();
            }
        } catch (Throwable ignored) { }
        try {
            vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            long[] pat = {0, 800, 700};
            if (vib != null) {
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(pat, 0));
                else vib.vibrate(pat, 0);
            }
        } catch (Throwable ignored) { }
    }

    private void startRingback() {
        try {
            if (ringback == null) ringback = new android.media.ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70);
            ringback.startTone(android.media.ToneGenerator.TONE_SUP_RINGTONE);
        } catch (Throwable ignored) { }
    }

    private void stopRingback() {
        try { if (ringback != null) { ringback.stopTone(); ringback.release(); } } catch (Throwable ignored) { }
        ringback = null;
    }

    private void stopRinging() {
        stopRingback();
        try { if (ringtone != null) ringtone.stop(); } catch (Throwable ignored) { }
        ringtone = null;
        try { if (vib != null) vib.cancel(); } catch (Throwable ignored) { }
        vib = null;
    }

    // ------------------------------------------------------------------ بناء الواجهة
    /** شاشة كاملة حقيقية: شريط الحالة والتنقل شفافان فتظهر الخلفية الذهبية تحتهما (بلا شريط برتقالي ولا مستطيل أبيض). */
    private void immersive() {
        android.view.Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);   // يمنع «المستطيل الأبيض» خلف أزرار/إيماءات التنقل
        }
        if (Build.VERSION.SDK_INT >= 28) {   // التمدد حتى منطقة النوتش
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        AuthTheme.systemBars(w, dark);   // التمدد تحت الأشرطة + لون أيقوناتها (فاتحة في الليلي)
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private static String nz(String s) { return s == null ? "" : s; }

    private GradientDrawable oval(int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        return g;
    }

    private void setStatus(String t, boolean gold) {
        if (statusTv == null) return;
        statusTv.setText(t);
        statusTv.setTextColor(gold ? cGold : cMuted);
    }

    /** زر دائري بأيقونة SVG مخصّصة (vector drawable) وعنوان تحته. */
    private final class Btn {
        final LinearLayout box;
        final ImageView circle;
        final TextView label;

        Btn(int icon, String text, int fill, View.OnClickListener l) {
            box = new LinearLayout(CallActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            circle = new ImageView(CallActivity.this);
            circle.setImageResource(icon);
            circle.setScaleType(ImageView.ScaleType.FIT_CENTER);
            circle.setPadding(dp(19), dp(19), dp(19), dp(19));
            circle.setBackground(oval(fill));
            circle.setOnClickListener(l);
            box.addView(circle, new LinearLayout.LayoutParams(dp(70), dp(70)));
            label = new TextView(CallActivity.this);
            label.setText(text);
            label.setTextSize(12.5f);
            label.setTextColor(cMuted);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(8);
            box.addView(label, lp);
        }
    }

    private void setControls(Btn... bs) {
        controls.removeAllViews();
        for (Btn b : bs) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            controls.addView(b.box, lp);
        }
    }

    private void buildUi() {
        cInk = dark ? AuthTheme.TEXT : 0xFF17212B;
        cMuted = dark ? AuthTheme.MUTED : 0xFF6B7A8C;
        cGold = dark ? AuthTheme.GOLD_LABEL : 0xFFB8860B;
        cGlass = dark ? 0x30FFFFFF : 0x18000000;
        immersive();

        final FrameLayout root = new FrameLayout(this);
        root.setBackground(AuthTheme.authBg(this, dark));

        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        col.setPadding(dp(24), dp(28), dp(24), dp(40));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        TextView top = new TextView(this);
        top.setText("مكالمة صوتية  •  Babylon Chat");
        top.setTextSize(13);
        top.setTextColor(cMuted);
        top.setGravity(Gravity.CENTER);
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        col.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1f));

        FrameLayout avBox = new FrameLayout(this);
        ring = new View(this);
        ring.setBackground(oval(dark ? 0x40C8991B : 0x33C8991B));
        avBox.addView(ring, new FrameLayout.LayoutParams(dp(150), dp(150), Gravity.CENTER));
        avatarIv = new ImageView(this);
        avatarIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable frame = oval(0x00000000);
        frame.setStroke(dp(3), AuthTheme.GOLD_STROKE);
        avatarIv.setBackground(frame);
        avatarIv.setPadding(dp(4), dp(4), dp(4), dp(4));
        try { avatarIv.setImageBitmap(Notifier.avatar("", peerName.isEmpty() ? "?" : peerName, dp(240))); } catch (Throwable ignored) { }
        avBox.addView(avatarIv, new FrameLayout.LayoutParams(dp(128), dp(128), Gravity.CENTER));
        col.addView(avBox, new LinearLayout.LayoutParams(dp(200), dp(200)));

        nameTv = new TextView(this);
        nameTv.setText(peerName.isEmpty() ? "…" : peerName);
        nameTv.setTextSize(26);
        nameTv.setTypeface(null, Typeface.BOLD);
        nameTv.setTextColor(cInk);
        nameTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = dp(18);
        col.addView(nameTv, np);

        statusTv = new TextView(this);
        statusTv.setTextSize(16);
        statusTv.setTextColor(cMuted);
        statusTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(8);
        col.addView(statusTv, sp);

        col.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1.2f));

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        controls.setGravity(Gravity.CENTER);
        col.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        bEnd = new Btn(R.drawable.ic_call_end_btn, "إنهاء", 0xFFE5484D, new View.OnClickListener() {
            @Override public void onClick(View v) { endCall("انتهت المكالمة", true); }
        });
        bDecline = new Btn(R.drawable.ic_call_end_btn, "رفض", 0xFFE5484D, new View.OnClickListener() {
            @Override public void onClick(View v) { declineCall(); }
        });
        bAccept = new Btn(R.drawable.ic_call_accept_btn, "رد", 0xFF2FBF71, new View.OnClickListener() {
            @Override public void onClick(View v) { acceptCall(); }
        });
        bMute = new Btn(R.drawable.ic_call_mic, "كتم", cGlass, new View.OnClickListener() {
            @Override public void onClick(View v) {
                muted = !muted;
                try { if (engine != null) engine.muteLocalAudioStream(muted); } catch (Throwable ignored) { }
                bMute.circle.setImageResource(muted ? R.drawable.ic_call_mic_off : R.drawable.ic_call_mic);
                bMute.circle.setBackground(oval(muted ? 0xFFC8991B : cGlass));
                bMute.label.setText(muted ? "مكتوم" : "كتم");
            }
        });
        bSpeaker = new Btn(R.drawable.ic_call_speaker, "السماعة", cGlass, new View.OnClickListener() {
            @Override public void onClick(View v) {
                speaker = !speaker;
                try { if (engine != null) engine.setEnableSpeakerphone(speaker); } catch (Throwable ignored) { }
                bSpeaker.circle.setImageResource(speaker ? R.drawable.ic_call_speaker_on : R.drawable.ic_call_speaker);
                bSpeaker.circle.setBackground(oval(speaker ? 0xFFC8991B : cGlass));
            }
        });

        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                col.setPadding(dp(24), dp(28) + ins.getSystemWindowInsetTop(), dp(24), dp(40) + ins.getSystemWindowInsetBottom());
                return ins;
            }
        });
    }

    private void startPulse() {
        if (pulse != null) return;
        pulse = ValueAnimator.ofFloat(0f, 1f);
        pulse.setDuration(1500);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float f = (Float) a.getAnimatedValue();
                ring.setScaleX(1f + 0.45f * f);
                ring.setScaleY(1f + 0.45f * f);
                ring.setAlpha(1f - f);
            }
        });
        pulse.start();
    }

    private void stopPulse() {
        try { if (pulse != null) pulse.cancel(); } catch (Throwable ignored) { }
        pulse = null;
        if (ring != null) { ring.setScaleX(1f); ring.setScaleY(1f); ring.setAlpha(0f); }
    }
}
