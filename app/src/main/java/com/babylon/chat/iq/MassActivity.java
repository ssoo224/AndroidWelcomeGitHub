package com.babylon.chat.iq;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.babylon.chat.iq.databinding.MassBinding;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.SetOptions;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MassActivity extends Activity {
    private ScrollDownFab sdFab;

    // خيوط مشتركة لفتح المحادثة (على مستوى الصنف الخارجي لأن UI صنف محلي لا يقبل حقولاً static)
    static final java.util.concurrent.ExecutorService CACHE_EXEC = java.util.concurrent.Executors.newSingleThreadExecutor();   // حفظ خزن الرسائل بالترتيب وخارج الخيط الرئيسي
    /** رسالة تنتظر الرسم فوق الظاهرة (من لقطة السيرفر أو من الخزن المحلي). */
    static final class OlderItem {
        final String id; final Map<String, Object> data; final boolean pending; final com.google.firebase.firestore.DocumentReference ref;
        OlderItem(String id, Map<String, Object> data, boolean pending, com.google.firebase.firestore.DocumentReference ref) { this.id = id; this.data = data; this.pending = pending; this.ref = ref; }
        static OlderItem of(com.google.firebase.firestore.DocumentSnapshot d) { return new OlderItem(d.getId(), d.getData(), d.getMetadata().hasPendingWrites(), d.getReference()); }
    }
    /** كاش Bitmap في الذاكرة للصور المفكوكة: إعادة دخول المحادثة لا تفك الصور من جديد. المفتاح: طول النص + hash. */
    static final android.util.LruCache<Long, Bitmap> BMP_CACHE = new android.util.LruCache<Long, Bitmap>(Math.max(4 * 1024 * 1024, (int) (Runtime.getRuntime().maxMemory() / 10))) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount(); }
    };
    static final java.util.concurrent.ThreadPoolExecutor IMG_EXEC = newImgExec();   // فكّ الصور: 3 خيوط فقط (كان خيط لكل صورة)، والأحدث (أسفل المحادثة) أولاً
    static java.util.concurrent.ThreadPoolExecutor newImgExec() {
        java.util.concurrent.ThreadPoolExecutor ex = new java.util.concurrent.ThreadPoolExecutor(3, 3, 30, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingDeque<Runnable>() { @Override public boolean offer(Runnable r) { return offerFirst(r); } });
        ex.allowCoreThreadTimeOut(true);
        return ex;
    }

    private MassBinding binding;
    private FirebaseAuth mAuth;
    private FirebaseUser currentUser;
    private FirebaseFirestore db;
    private String myUid = "";

    private ListenerRegistration messagesListener;
    private volatile boolean loggedOut = false;   // بعد تسجيل الخروج لا تُعلَّم أي رسالة مقروءة
    private String currentChatId = "";
    private String otherUid = "";
    private final java.util.Set<String> renderedMsgIds = new java.util.HashSet<>();
    private ListenerRegistration pinsListener;                       // الرسائل المثبتة: chats/{id}.pins
    private Runnable dropSessionsHook;                                // يفرّغ جلسات الرسائل المحفوظة عند نقص الذاكرة (UI صنف محلي)
    private Runnable vpStopHook;                                      // يوقف مشغّل الصوت عند الإغلاق (UI صنف محلي)
    /** فتح ملف مستخدم من رابط ba.iq/username (تُسنَد من initializeLogic بعد بناء الواجهة). */
    private interface ListCb { void done(java.util.List<String> list); }
    /** صور المستخدم (base64، الأحدث أولاً) مخزّنة مؤقتاً لكل uid؛ المصدر users/{uid}/photos. */
    private final java.util.HashMap<String, java.util.List<String>> photoListCache = new java.util.HashMap<>();
    private final java.util.HashMap<String, String> photoDocByB64 = new java.util.HashMap<>();   // نص الصورة ← معرّف مستندها في users/{uid}/photos (للحذف)
    private java.util.ArrayList<String> viewerIds = new java.util.ArrayList<>();                  // معرّفات صور العارض المفتوح (بنفس ترتيبها)
    private boolean viewerOwn = false;
    private interface DeepCb { void open(String username); }
    private DeepCb deepOpener;
    private String pendingDeepUser;
    /** فتح محادثة من إشعار (MsgNotifier): تُسنَد من initializeLogic بعد بناء الواجهة. */
    private interface ChatCb { void open(String name, String uid); }
    private ChatCb chatOpener;
    private String pendingChatUid, pendingChatName;

    /** إن حمل الـIntent محادثة من إشعار فتحها (أو أجّلها حتى تجهز الواجهة) ثم أزال الإضافات كي لا تُفتح مرتين. */
    private void handleNotifIntent(Intent in) {
        try {
            if (in == null) return;
            String u = in.getStringExtra(MsgNotifier.EXTRA_UID);
            if (u == null || u.isEmpty()) return;
            String n = in.getStringExtra(MsgNotifier.EXTRA_NAME);
            in.removeExtra(MsgNotifier.EXTRA_UID); in.removeExtra(MsgNotifier.EXTRA_NAME);
            if (n == null) n = "";
            if (chatOpener != null) { final String fu = u, fn = n; getWindow().getDecorView().postDelayed(() -> { try { chatOpener.open(fn, fu); } catch (Throwable ignored) { } }, 350); }
            else { pendingChatUid = u; pendingChatName = n; }
        } catch (Throwable ignored) { }
    }

    /** يفتح ملف المستخدم من رابط داخلي babylon://u/username؛ يُرجع true إن كان الرابط من هذا النوع. */
    public boolean handleDeepLink(android.net.Uri u) {
        try {
            if (u == null || u.getHost() == null) return false;
            String h = u.getHost().toLowerCase();
            boolean scheme = "babylon".equalsIgnoreCase(u.getScheme()) && h.equals("u");   // رابط داخلي فقط: babylon://u/username
            if (!scheme) return false;
            java.util.List<String> seg = u.getPathSegments();
            String name = seg == null || seg.isEmpty() ? "" : seg.get(0);
            if (name.startsWith("@")) name = name.substring(1);
            name = name.trim().toLowerCase();
            if (name.isEmpty()) return true;
            if (deepOpener != null) deepOpener.open(name); else pendingDeepUser = name;
            return true;
        } catch (Throwable t) { return false; }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getData() != null) handleDeepLink(intent.getData());
        handleNotifIntent(intent);   // نقر على إشعار رسالة والتطبيق يعمل
    }

    private java.util.function.BooleanSupplier backHook;             // زر الرجوع يلغي تحديد الرسائل أولاً
    private java.util.function.Consumer<android.view.MotionEvent> touchHook;   // نقرة واحدة في أي مكان تُلغي تحديد الرسائل

    private StoryComposer storyComposer;                              // نشر قصة (StoryComposer.java)
    private java.util.function.Consumer<Uri> pendingImageCallback = null;
    private java.util.function.Consumer<Uri> pendingFileCallback = null;
    private Runnable pendingMicCallback = null;
    private static final int REQ_PICK_IMAGE = 1001;
    private static final int REQ_MIC_PERM = 1002;
    private static final int REQ_PICK_FILE = 1003;
    private static final int REQ_PICK_MEDIA = 1010;   // معرض الصور والفيديو ← نافذة التجهيز
    private java.util.function.Consumer<Uri> pendingMediaCallback = null;

    /** مستمع تقدّم رفع الملف (بدل LongConsumer لأن minSdk 21). */
    interface LongCb { void on(long v); }

    @Override
    protected void onCreate(Bundle _savedInstanceState) {
        super.onCreate(_savedInstanceState);
        heldBySplash = getIntent() != null && getIntent().getBooleanExtra(Handoff.EXTRA, false);
        if (heldBySplash) {   // تُبنى مخفية فوق السبلاش (نافذة شفافة وغير قابلة للمس) إلى أن تكشفها السبلاش
            try {
                android.content.res.TypedArray ta = obtainStyledAttributes(new int[]{android.R.attr.windowBackground});
                origWinBg = ta.getDrawable(0); ta.recycle();
            } catch (Throwable ignored) { }
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        }

        // 1) إعداد معالج الأخطاء العام قبل أي شيء آخر
        setupCrashHandler();

        // 2) عرض الخطأ السابق (إن وجد) قبل البدء
        showLastCrash();

        try {
            binding = (heldBySplash && Handoff.hasPre()) ? Handoff.takePre() : MassBinding.inflate(getLayoutInflater());   // المنفوخ مسبقاً في الخلفية إن جهز
            setContentView(binding.getRoot());
            if (heldBySplash) binding.getRoot().setAlpha(0f);
            if (heldBySplash) {   // أشرطة النظام تبقى كما ضبطها السبلاش (شفافة + نفس لون الأيقونات) وإلا ظهر لون الثيم الافتراضي (برتقالي/أبيض)
                android.view.Window hw = getWindow();
                hw.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
                hw.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                hw.setStatusBarColor(0); hw.setNavigationBarColor(0);
                if (android.os.Build.VERSION.SDK_INT >= 29) { hw.setNavigationBarContrastEnforced(false); hw.setStatusBarContrastEnforced(false); }
                AuthTheme.systemBars(hw, AuthTheme.isDark(this));
            }
        } catch (Throwable e) {
            if (heldBySplash) Handoff.failed();
            saveAndDie(e, "inflate_layout");
            return;
        }

        try {
            mAuth = FirebaseAuth.getInstance();
            currentUser = mAuth.getCurrentUser();
            db = FirebaseFirestore.getInstance();

            if (currentUser == null) {
                try {   // الرابط يُحفظ ليُفتح بعد تسجيل الدخول
                    if (getIntent() != null && getIntent().getData() != null)
                        AppSettings.prefs(this, "babylon_boot").edit().putString("pending_link", getIntent().getData().toString()).apply();
                } catch (Throwable ignored) { }
                startActivity(new Intent(this, Main2Activity.class));
                finish();
                if (heldBySplash) Handoff.failed();
                return;
            }
            String nextUid = currentUser.getUid();
            if (nextUid != null && !nextUid.equals(myUid)) {
                Tk.chatPal = null;
            }
            myUid = nextUid;
            AppSettings.setActiveUid(myUid);
            try { LocalDb.init(this, myUid); } catch (Throwable ignored) { }
            try { Notifier.register(getApplicationContext(), myUid); } catch (Throwable ignored) { }   // توكن FCM لإشعارات الرسائل
            try {   // أندرويد 13+: إن لم يُمنح إذن الإشعارات (مستخدم قديم لم يُسأل) نطلبه مرة واحدة
                if (android.os.Build.VERSION.SDK_INT >= 33 && !heldBySplash
                        && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        && !AppSettings.prefs(this, "babylon_boot").getBoolean("notif_perm_asked", false)) {
                    AppSettings.prefs(this, "babylon_boot").edit().putBoolean("notif_perm_asked", true).apply();
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1004);
                }
            } catch (Throwable ignored) { }
        } catch (Throwable e) {
            if (heldBySplash) Handoff.failed();
            saveAndDie(e, "firebase_init");
            return;
        }

        try {
            initializeLogic();
        } catch (Throwable e) {
            if (heldBySplash) Handoff.failed();
            saveAndDie(e, "initializeLogic");
            return;
        }

        // رابط ba.iq/username: من الـIntent الحالي أو المحفوظ قبل تسجيل الدخول
        try {
            android.net.Uri link = getIntent() != null ? getIntent().getData() : null;
            android.content.SharedPreferences bp = AppSettings.prefs(this, "babylon_boot");
            String saved = bp.getString("pending_link", null);
            if (link == null && saved != null) link = android.net.Uri.parse(saved);
            if (saved != null) bp.edit().remove("pending_link").apply();
            final android.net.Uri fl = link;
            if (fl != null) getWindow().getDecorView().postDelayed(() -> handleDeepLink(fl), 500);
        } catch (Throwable ignored) { }

        handleNotifIntent(getIntent());   // الإقلاع بنقرة على إشعار رسالة: يفتح محادثتها

        // إشعار قادم من شاشة الدخول (تم تسجيل الدخول / تم إنشاء الحساب)
        final String carried = getIntent() != null ? getIntent().getStringExtra("bb_toast") : null;
        if (carried != null) getWindow().getDecorView().postDelayed(() -> AppToast.show(this, carried), 450);

        try {
            makeAllTextBold(getWindow().getDecorView().getRootView());
            try {   // التلميح فقط بخط عادي (النص المكتوب يبقى غامقاً)
                android.widget.EditText mi0 = (android.widget.EditText) findViewById(R.id.messageInput);
                if (mi0 != null && mi0.getHint() != null) {
                    android.text.SpannableString hs = new android.text.SpannableString(mi0.getHint().toString());
                    hs.setSpan(new android.text.style.TypefaceSpan("sans-serif"), 0, hs.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    hs.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), 0, hs.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);   // يلغي الغامق الموروث من makeAllTextBold
                    mi0.setHint(hs);
                }
            } catch (Throwable ignored) { }
        } catch (Throwable ignored) { }
        if (heldBySplash) binding.getRoot().post(() -> Handoff.ready(this));   // جاهزة: السبلاش تكشفها فور اكتمال اللوگو
        if (heldBySplash) binding.getRoot().postDelayed(() -> { if (heldBySplash) { heldBySplash = false; flushAfterEntry(); } }, 15000);   // أمان: لو لم تُكشف لأي سبب لا تبقى بلا تحديثات
    }

    private boolean heldBySplash = false;
    private android.graphics.drawable.Drawable origWinBg;
    private Runnable revealBarsHook;   // تُسنَد من initializeLogic: تفكّ تجميد الأشرطة وتزامنها
    private final java.util.ArrayList<Runnable> afterEntryTasks = new java.util.ArrayList<>();

    /** أعمال الشبكة (مستمعو Firebase وجلب الملف الشخصي): تُؤجَّل إلى ما بعد دخول الصفحة المبنية من الخزن المحلي، فتعمل في الخلفية وتحدّث الصفحة عند وصول جديد فقط. */
    void afterEntry(Runnable r) {
        if (heldBySplash) afterEntryTasks.add(r); else { try { r.run(); } catch (Throwable ignored) { } }
    }

    private void flushAfterEntry() {
        java.util.ArrayList<Runnable> tasks = new java.util.ArrayList<>(afterEntryTasks);
        afterEntryTasks.clear();
        for (Runnable r : tasks) { try { r.run(); } catch (Throwable ignored) { } }
    }

    /** تكشف السبلاش الصفحة المبنية مسبقاً بتلاشٍ سريع ثم تُنهي نفسها (done). */
    void revealFromSplash(final Runnable done) {
        final View r = binding.getRoot();
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        r.animate().cancel();
        r.animate().alpha(1f).setDuration(300).setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).withLayer()
                .withEndAction(() -> {
                    heldBySplash = false;
                    try { if (revealBarsHook != null) revealBarsHook.run(); } catch (Throwable ignored) { }   // الآن فقط تُلوَّن الأشرطة بألوان الصفحة
                    binding.getRoot().postDelayed(this::flushAfterEntry, 60);   // الصفحة ظاهرة الآن: تبدأ مستمعات Firebase في الخلفية
                    try { if (origWinBg != null) getWindow().setBackgroundDrawable(origWinBg); } catch (Throwable ignored) { }
                    if (done != null) done.run();
                }).start();
    }

    // ==================== نظام التقاط الأخطاء ====================

    private void setupCrashHandler() {
        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            saveCrashToPrefs(e, "uncaught_" + thread.getName());
            android.util.Log.e("BABYLON_CRASH", "UNCAUGHT in " + thread.getName(), e);
            if (defaultHandler != null) defaultHandler.uncaughtException(thread, e);
        });
    }

    private void saveCrashToPrefs(Throwable e, String where) {
        StringBuilder sb = new StringBuilder();
        sb.append("المكان: ").append(where).append("\n\n");
        int depth = 0;
        for (Throwable t = e; t != null && depth < 3; t = t.getCause(), depth++) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append("\n");
            String prev = "";
            int count = 0;
            for (StackTraceElement el : t.getStackTrace()) {
                boolean mine = el.getClassName().startsWith("com.babylon");
                // إطارات التطبيق دائماً؛ إطارات النظام أول 3 فقط (تتكرر كثيراً في أخطاء الواجهة)
                if (!mine && count >= 3 && !prev.isEmpty()) continue;
                String line = el.getFileName() + ":" + el.getLineNumber() + "  →  " + el.getClassName().substring(el.getClassName().lastIndexOf('.') + 1) + "." + el.getMethodName() + "()";
                if (line.equals(prev)) continue;
                sb.append(line).append("\n");
                prev = line;
                if (mine) count = 0; else count++;
                if (sb.length() > 2500) break;
            }
            sb.append("\n");
        }
        AppSettings.prefs(this, "crash_log")
                .edit().putString("last", sb.toString()).commit();
    }

    private void saveAndDie(Throwable e, String where) {
        saveCrashToPrefs(e, where);
        android.util.Log.e("BABYLON_CRASH", where, e);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(10);
        }, 2000);
    }

    private void showLastCrash() {
        String last = AppSettings.prefs(this, "crash_log").getString("last", "");
        if (last == null || last.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("خطأ في التشغيل السابق")
                .setMessage(last)
                .setPositiveButton("مسح ومتابعة", (d, w) ->
                        AppSettings.prefs(this, "crash_log").edit().clear().apply())
                .setCancelable(false)
                .show();
    }

    // ==================== دورة الحياة ====================

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // الجهاز يحتاج ذاكرة: تُفرَّغ الفقاعات المحفوظة (تُبنى من القاعدة المحلية عند الدخول التالي)
        // لا تُفرَّغ الجلسات (الرسائل المبنية وقياساتها) عند الذهاب لتطبيق آخر (UI_HIDDEN=20 ومستويات الخلفية 40/60/80)،
        // فتبقى ثابتة عند الرجوع. تُفرَّغ فقط عند ضغط ذاكرة حرج أثناء استخدام التطبيق نفسه (RUNNING_CRITICAL=15).
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) { try { if (dropSessionsHook != null) dropSessionsHook.run(); } catch (Throwable ignored) { } }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try { if (!loggedOut && myUid != null && !myUid.isEmpty()) Sessions.touch(this, myUid); } catch (Throwable ignored) { }   // آخر نشاط للجلسة
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (messagesListener != null) messagesListener.remove();
        if (pinsListener != null) pinsListener.remove();
        try { if (vpStopHook != null) vpStopHook.run(); } catch (Throwable ignored) { }   // لا مشغّل يبقى بعد إغلاق التطبيق
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        boolean r = super.dispatchTouchEvent(ev);
        try { if (touchHook != null) touchHook.accept(ev); } catch (Throwable ignored) { }
        return r;
    }

    private Runnable wideHook;
    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        try { if (wideHook != null) wideHook.run(); } catch (Throwable ignored) { }
    }

    @Override
    public void onBackPressed() {
        if (heldBySplash) return;   // أثناء بنائها خلف السبلاش
        try { if (PhotoViewer.closeIfOpen()) return; } catch (Throwable ignored) { }
        try { if (backHook != null && backHook.getAsBoolean()) return; } catch (Throwable ignored) { }
        // لا نستدعي super: زر الرجوع لا يُغلق التطبيق أبداً
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        try { if (StoryViewer.onActivityResult(requestCode, resultCode, data)) return; } catch (Throwable ignored) { }
        try { if (storyComposer != null && storyComposer.onActivityResult(requestCode, resultCode, data)) return; } catch (Throwable ignored) { }
        if (requestCode == REQ_PICK_FILE) {
            java.util.function.Consumer<Uri> fcb = pendingFileCallback;
            pendingFileCallback = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && fcb != null) fcb.accept(data.getData());
            return;
        }
        if (requestCode == REQ_PICK_MEDIA) {
            java.util.function.Consumer<Uri> mcb = pendingMediaCallback;
            pendingMediaCallback = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && mcb != null) mcb.accept(data.getData());
            return;
        }
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            java.util.function.Consumer<Uri> cb = pendingImageCallback;
            pendingImageCallback = null;
            if (cb != null) cb.accept(data.getData());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Runnable cb = pendingMicCallback;
                pendingMicCallback = null;
                if (cb != null) cb.run();
            } else {
                pendingMicCallback = null;
            }
        }
    }

    private void makeAllTextBold(View v) {
        if (v instanceof TextView) {
            ((TextView) v).setTypeface(null, android.graphics.Typeface.BOLD);
        } else if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                makeAllTextBold(vg.getChildAt(i));
            }
        }
    }

    private void initializeLogic() {
        final Activity act = this;
        act.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        class UI {
            SharedPreferences sp = AppSettings.prefs(act, "babylon_ui");
            boolean dark = sp.getBoolean("dark", false);
            int fontSp = Math.max(ChatThemes.FONT_MIN, Math.min(ChatThemes.FONT_MAX, sp.getInt("font", ChatThemes.FONT_DEF)));
            int radius = Math.max(ChatThemes.RADIUS_MIN, Math.min(ChatThemes.RADIUS_MAX, sp.getInt("radius", ChatThemes.RADIUS_DEF)));
            String chatTheme = ChatThemes.byId(sp.getString("chatTheme", ChatThemes.DEFAULT_ID)).id;   // prefs.theme (babylon افتراضي)
            ChatPreview chatPreview;
            boolean prefsFromCloudDone = false;
            Runnable prefsSyncRun;
            String coverId = CoverThemes.byId(sp.getString("coverId", CoverThemes.DEFAULT_ID)).id;   // غلافي (users/{uid}.cover)
            String otherCoverId = CoverThemes.DEFAULT_ID;                                            // غلاف الشخص المعروض
            boolean unreadOnly = false, muted = false, blocked = false;
            // --- الحظر وجهات الدردشة (مطابق للـ HTML) ---
            java.util.HashSet<String> myBlocks = new java.util.HashSet<>();
            boolean blockedByThem = false, profileFromChat = false, otherVerified = false, otherDeleted = false;
            final java.util.HashMap<String, Boolean> blockedMeCache = new java.util.HashMap<>();   // uid → هل حظرني (للنقطة الخضراء في القائمة والملف)
            com.google.firebase.firestore.ListenerRegistration blocksReg, contactsReg;
            java.util.HashMap<String, String> contacts = new java.util.HashMap<>();
            String otherOrigName = "", dlgValue = "";
            LinearLayout blkBanner;
            String curPage = "homeView", prevPage = "homeView", curChat = "";
            String replyText = null, otherName = "", otherUser = "";
            Boolean myVerifiedCache = null;   // هل ملفي موثّق بحقل isVerified (يُقرأ مرة واحدة)
            boolean devEmailSynced = false;     // مزامنة إيميل المطوّر لملفه ليراه الآخرون موثّقاً
            String replyId = null, replyKind = "text"; boolean replyMine = false;   // حقول الرد بصيغة الـ HTML
            View editing = null;
            // ---- تحديد عدة رسائل + التثبيت (multiSelectBar / pinnedBar في الـ HTML)
            boolean selecting = false;
            final java.util.LinkedHashSet<String> selIds = new java.util.LinkedHashSet<>();
            final java.util.Map<String, Object[]> msgMeta = new java.util.HashMap<>();   // id -> {type, text, data, duration, mine, ts}
            FrameLayout selBar;   // شريط التحديد العلوي
            int selBarH = 0;
            TextView selCountTv;
            ImageView selPinIv;
            View selPinBtn;
            android.view.ViewTreeObserver.OnScrollChangedListener selScrollL;
            List<Map<String, Object>> pins = new ArrayList<>();
            int pinIdx = -1;
            String lastDayKey = "";
            final java.util.HashMap<View, String> daySeps = new java.util.HashMap<>();   // فواصل الأيام (اليوم/أمس/تاريخ) -> مفتاح اليوم
            final java.util.Map<String, View> msgViewsById = new java.util.HashMap<>();
            MsgViews.Handle playingHandle = null;

            // ============ جلسات المحادثات: الرسائل ثابتة ============
            // الفقاعات المبنية تبقى حيّة في الذاكرة عند الخروج وتعود كما هي عند الدخول: لا قراءة من SQLite، لا إعادة بناء، ولا تنزيل من Firebase.
            // Firebase يُستعمل فقط لـ: (1) الرسائل الجديدة/تحديث القراءة والتفاعلات، (2) إعادة التنزيل واحتياطها في القاعدة إن مُسحت البيانات.
            final java.util.Set<String> sfxPendingSend = new java.util.HashSet<>();   // رسائلي بانتظار ✓ (الصوت عند وصولها للسيرفر)
            final class ChatSession {
                final ArrayList<View> views = new ArrayList<>();
                final java.util.HashSet<String> rendered = new java.util.HashSet<>();
                final java.util.HashMap<View, String> seps = new java.util.HashMap<>();
                final java.util.HashMap<String, View> byId = new java.util.HashMap<>();
                final java.util.HashMap<String, Object[]> meta = new java.util.HashMap<>();
                String lastDayKey = "";
                String playingId = null;
            }
            static final int SESSION_MAX_CHATS = 12, SESSION_MAX_VIEWS = 1000;
            final java.util.LinkedHashMap<String, ChatSession> sessions = new java.util.LinkedHashMap<String, ChatSession>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, ChatSession> e) { return size() > SESSION_MAX_CHATS; }
            };
            String loadedChatId = "";       // المحادثة التي اكتمل رسم رسائلها (لا تُحفظ جلسة ناقصة)
            boolean sessionDirty = false;   // أُعيد بناء المحادثة بالكامل أثناء فتحها: لا تُحفظ جلستها
            boolean sessionRestored = false;

            /** لونا هيكل الرسائل من ثيم المحادثة الحالي: فقاعاتي بلون فقاعتي (مخفّف نحو الخلفية) وفقاعات الطرف الآخر بلون كبسولته. */
            /** هيكل بنفس جهات وأحجام آخر رسائل المحادثة (من القاعدة، وإلا من آخر رسالة في قائمة المحادثات)؛ null = الشكل الافتراضي. */
            int[][] skelSpec() {
                try {
                    java.util.ArrayList<Object[]> rows = LocalDb.skeletonRows(currentChatId, 8);
                    if (rows.isEmpty()) {
                        for (String[] r : chatData) {
                            if (r.length > 4 && r[4] != null && r[4].equals(otherUid) && r[1] != null && !r[1].isEmpty()) {
                                rows.add(new Object[]{Boolean.TRUE.equals(lastMineByUid.get(otherUid)) ? myUid : otherUid, "text", Integer.valueOf(r[1].length()), Integer.valueOf(0), ""});
                                break;
                            }
                        }
                    }
                    return specFromRows(rows);
                } catch (Throwable t) { return null; }
            }

            /** هيكل «الرسائل الأقدم» بأنواع الرسائل الحقيقية التي قبل أقدم رسالة ظاهرة (من القاعدة)؛ null = الشكل الافتراضي. */
            int[][] olderSpec() {
                try {
                    long minTs = Long.MAX_VALUE;
                    for (Object[] mm : msgMeta.values()) {
                        long ts = mm != null && mm.length > 5 && mm[5] instanceof Number ? ((Number) mm[5]).longValue() : 0L;
                        if (ts > 0 && ts < minTs) minTs = ts;
                    }
                    if (minTs == Long.MAX_VALUE) return null;
                    return specFromRows(LocalDb.skeletonRowsBefore(currentChatId, minTs, 3));
                } catch (Throwable t) { return null; }
            }

            /** صفوف {sender, type, طول النص, عدد الإيموجي, mime} → صفوف الهيكل {الجهة, العرض, الارتفاع, النوع, عدد الإيموجي} حسب نوع كل رسالة. */
            int[][] specFromRows(java.util.List<Object[]> rows) {
                if (rows == null || rows.isEmpty()) return null;
                android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
                float scrW = dm.widthPixels / dm.density;
                float maxW = scrW * 0.72f;
                int[][] out = new int[rows.size()][];
                for (int i = 0; i < rows.size(); i++) {
                    Object[] r = rows.get(i);
                    String ty = String.valueOf(r[1]).toLowerCase(Locale.US);
                    String mime = r.length > 4 ? String.valueOf(r[4]).toLowerCase(Locale.US) : "";
                    int emo = r.length > 3 && r[3] instanceof Number ? ((Number) r[3]).intValue() : 0;
                    int w, h, kind, extra = 0;
                    if (ty.contains("image") || ty.contains("photo") || ty.contains("video") || ty.contains("gif") || mime.startsWith("image/") || mime.startsWith("video/")) {
                        kind = Skeleton.K_IMAGE; w = (int) Math.min(220f, scrW * 0.68f); h = Math.round(w * 0.8f);
                    } else if (ty.contains("voice") || ty.contains("audio")) {
                        kind = Skeleton.K_AUDIO; w = (int) Math.min(220f, maxW); h = 74;   // أبعاد فقاعة الصوتية الحقيقية
                    } else if (ty.contains("file")) {
                        kind = Skeleton.K_FILE; w = (int) Math.min(230f, maxW); h = 72;
                    } else if (emo > 0) {
                        kind = Skeleton.K_EMOJI; w = 0; h = 0; extra = emo;   // إيموجي فقط: بلا فقاعة (وبحد أقصى للصفوف مهما كثرت)
                    } else {
                        kind = Skeleton.K_TEXT;
                        int len = r[2] instanceof Number ? ((Number) r[2]).intValue() : 0;
                        float textW = len * 7.2f;
                        w = (int) Math.max(64f, Math.min(maxW, textW + 28f));
                        int lines = Math.max(1, Math.min(8, (int) Math.ceil(textW / Math.max(40f, maxW - 28f))));   // لا هيكل بطول الشاشة لنص طويل جداً
                        h = 26 + lines * 20;
                    }
                    boolean mine = myUid != null && myUid.equals(String.valueOf(r[0]));
                    out[i] = new int[]{mine ? 0 : 1, w, h, kind, extra};
                }
                return out;
            }
            int skelMine() {
                try {
                    ChatThemes.Pal pl = Tk.chatPal;
                    int bg = Tk.chatSurface(dark) | 0xFF000000;
                    int mine = pl != null ? Skeleton.mix(pl.mineFrom | 0xFF000000, pl.mineTo | 0xFF000000, 0.5f) : Skeleton.mix(0xFFE2B83F, 0xFFB8861B, 0.5f);
                    return Skeleton.mix(mine, bg, dark ? 0.35f : 0.30f);
                } catch (Throwable t) { return 0; }
            }
            int skelOther() {
                try {
                    ChatThemes.Pal pl = Tk.chatPal;
                    int other = Tk.composerOuter(dark) | 0xFF000000;
                    int txt = pl != null ? (pl.textOther | 0xFF000000) : (dark ? 0xFFFFFFFF : 0xFF000000);
                    return Skeleton.mix(other, txt, dark ? 0.10f : 0.08f);   // أغمق/أفتح قليلاً من الكبسولة كي يظهر فوق الخلفية
                } catch (Throwable t) { return 0; }
            }

            // ---- Skeleton loading للرسائل: طبقة فوق المحادثة (لا داخل messagesArea كي لا تتأثر الجلسات) تزول عند ظهور الرسائل
            View msgSkel = null;
            void showMsgSkeleton() {
                if (true) return;   // لا هيكل لامع داخل المحادثة إطلاقاً
                hideMsgSkeletonNow();
                try {
                    View ms = v("messagesScroll");
                    if (ms == null || !(ms.getParent() instanceof FrameLayout)) return;
                    FrameLayout par = (FrameLayout) ms.getParent();
                    final View sk = Skeleton.messages(act, dark, skelMine(), skelOther(), skelSpec());
                    sk.setPadding(ms.getPaddingLeft(), ms.getPaddingTop(), ms.getPaddingRight(), ms.getPaddingBottom());
                    par.addView(sk, par.indexOfChild(ms) + 1, new FrameLayout.LayoutParams(-1, -1));
                    msgSkel = sk;
                } catch (Throwable ignored) { }
            }
            /** تلاشٍ ثم إزالة مضمونة (withEndAction لا يعمل إن أُلغي الأنيميشن فكان الهيكل يبقى فوق الرسائل). */
            void fadeRemove(final View sk) {
                final Runnable rm = () -> { try { if (sk.getParent() instanceof ViewGroup) ((ViewGroup) sk.getParent()).removeView(sk); } catch (Throwable ignored) { } };
                try { sk.animate().alpha(0f).setDuration(140).withEndAction(rm).start(); } catch (Throwable t) { rm.run(); return; }
                uiH.postDelayed(rm, 450);
            }
            void hideMsgSkeleton() {
                final View sk = msgSkel;
                if (sk == null) return;
                msgSkel = null;
                fadeRemove(sk);
            }
            void hideMsgSkeletonNow() {
                View sk = msgSkel; msgSkel = null;
                if (sk != null) { sk.animate().cancel(); if (sk.getParent() instanceof ViewGroup) ((ViewGroup) sk.getParent()).removeView(sk); }
            }

            // ---- حالة «لا توجد رسائل»: أيقونة رسالة + «أرسل أول رسالة» في منتصف المحادثة الفارغة
            LinearLayout emptyChatView = null;
            ImageView emptyChatIc = null;
            TextView emptyChatTx = null;
            boolean emptyChatHooked = false;

            /** المحادثة محمَّلة فعلاً (وصلت أول لقطة) وليس فيها أي رسالة ولا فاصل. */
            boolean chatIsEmpty() {
                try {
                    if (currentChatId.isEmpty() || !currentChatId.equals(loadedChatId)) return false;
                    if (!msgViewsById.isEmpty()) return false;
                    View ma = v("messagesArea");
                    return !(ma instanceof ViewGroup) || ((ViewGroup) ma).getChildCount() == 0;
                } catch (Throwable t) { return false; }
            }

            void hideEmptyChat() {
                View ev = emptyChatView;
                if (ev == null || ev.getVisibility() == View.GONE) return;
                ev.animate().cancel();
                ev.setVisibility(View.GONE);
            }

            void syncEmptyChat() {
                try {
                    if (!chatOpen() || !chatIsEmpty()) { hideEmptyChat(); return; }
                    View ms = v("messagesScroll");
                    if (ms == null || !(ms.getParent() instanceof FrameLayout)) return;
                    FrameLayout par = (FrameLayout) ms.getParent();
                    if (emptyChatView == null || emptyChatView.getParent() != par) {
                        LinearLayout box = new LinearLayout(act);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setGravity(Gravity.CENTER);
                        box.setClickable(false); box.setFocusable(false);   // اللمس يمرّ إلى الصفحة خلفه
                        emptyChatIc = new ImageView(act);
                        emptyChatIc.setImageResource(R.drawable.ic_empty_chat);
                        emptyChatIc.setScaleType(ImageView.ScaleType.CENTER);
                        box.addView(emptyChatIc, new LinearLayout.LayoutParams(dp(84), dp(84)));
                        emptyChatTx = new TextView(act);
                        emptyChatTx.setText("أرسل أول رسالة");
                        emptyChatTx.setTextSize(15);
                        emptyChatTx.setTypeface(null, android.graphics.Typeface.BOLD);
                        emptyChatTx.setGravity(Gravity.CENTER);
                        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
                        tl.topMargin = dp(12);
                        box.addView(emptyChatTx, tl);
                        if (emptyChatView != null && emptyChatView.getParent() instanceof ViewGroup) ((ViewGroup) emptyChatView.getParent()).removeView(emptyChatView);
                        par.addView(box, par.indexOfChild(ms) + 1, new FrameLayout.LayoutParams(-1, -1));   // فوق الرسائل وتحت شريطَي الرأس والكتابة
                        emptyChatView = box;
                        if (!emptyChatHooked) {
                            emptyChatHooked = true;
                            // أول رسالة أو فاصل يُضاف: يختفي فوراً بلا انتظار
                            View ma0 = v("messagesArea");
                            if (ma0 instanceof ViewGroup) ((ViewGroup) ma0).setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                                @Override public void onChildViewAdded(View p0, View c) { hideEmptyChat(); }
                                @Override public void onChildViewRemoved(View p0, View c) { uiH.post(() -> syncEmptyChat()); }
                            });
                        }
                    }
                    int mid = dark ? 0xFF8EA0B5 : 0xFF8A97A8;
                    int muted = cMuted();
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.OVAL);
                    bg.setColor(dark ? 0x1FFFFFFF : 0xB3FFFFFF);
                    bg.setStroke(dp(1), dark ? 0x26FFFFFF : 0x14000000);
                    emptyChatIc.setBackground(bg);
                    emptyChatIc.setColorFilter(mid, android.graphics.PorterDuff.Mode.SRC_IN);
                    emptyChatTx.setTextColor(muted);
                    // الحشوة تطابق منطقة الرسائل (بين الرأس وشريط الكتابة) فيكون المنتصف حقيقياً
                    emptyChatView.setPadding(ms.getPaddingLeft(), ms.getPaddingTop(), ms.getPaddingRight(), ms.getPaddingBottom());
                    if (emptyChatView.getVisibility() != View.VISIBLE) {
                        emptyChatView.setAlpha(0f);
                        emptyChatView.setVisibility(View.VISIBLE);
                        emptyChatView.animate().alpha(1f).setDuration(180).start();
                    }
                } catch (Throwable ignored) { }
            }

            // ---- هيكل الرسائل الأقدم: يظهر فوق أقدم رسالة ظاهرة (مكان وصول الرسائل الأقدم) ويتحرك مع التمرير، فلا يغطّي رسائل حقيقية أبداً
            View olderSkel = null;
            boolean backfillActive = false;
            int olderPendingTicks = 0;
            boolean olderGaveUp = false;       // تجاوز المهلة (إنترنت ضعيف): لا يُعاد عرضه حتى تنتهي الدورة الحالية
            long olderShownAt = 0L;
            long chatOpenedAt = 0L;
            static final long OLDER_SKEL_MAX_MS = 25000L;
            android.view.ViewTreeObserver.OnPreDrawListener olderPlaceL = null;
            final Runnable olderSkelTick = new Runnable() {
                @Override public void run() {
                    if (currentChatId.isEmpty()) { hideOlderSkelNow(); olderPendingTicks = 0; return; }
                    final long now = android.os.SystemClock.uptimeMillis();
                    boolean pending = !olderQ.isEmpty() || localPaging || backfillActive;
                    if (pending && msgSkel == null && !olderGaveUp) {
                        if (olderSkel == null) { if (++olderPendingTicks >= 2) { showOlderSkel(); olderShownAt = now; } }   // لا وميض للتحميل السريع
                        else if (now - olderShownAt > OLDER_SKEL_MAX_MS) { hideOlderSkel(); olderGaveUp = true; }          // لا يبقى هيكل للأبد
                    } else {
                        olderPendingTicks = 0;
                        if (!pending) olderGaveUp = false;
                        if (olderSkel != null) hideOlderSkel();
                    }
                    // حارس: هيكل الرسائل لا يبقى فوق رسائل ظاهرة فعلاً، ولا تبقى المحادثة فارغة بلا هيكل أثناء انتظار تحميلها
                    try {
                        View area = v("messagesArea");
                        boolean hasMsgs = !msgViewsById.isEmpty();
                        if (msgSkel != null && hasMsgs && area != null && area.getAlpha() >= 0.99f) hideMsgSkeleton();
                        else if (msgSkel == null && !hasMsgs && !currentChatId.equals(loadedChatId) && now - chatOpenedAt > 450 && now - chatOpenedAt < 8000) showMsgSkeleton();
                    } catch (Throwable ignored) { }
                    syncEmptyChat();
                    uiH.postDelayed(this, 350);
                }
            };
            void startOlderSkelWatch() { uiH.removeCallbacks(olderSkelTick); olderPendingTicks = 0; backfillActive = false; olderGaveUp = false; uiH.postDelayed(olderSkelTick, 350); }

            /** يضع الهيكل فوق أول رسالة ظاهرة مباشرة (يتبع التمرير)؛ يُخفى إن لم يبقَ مكان ظاهر فوقها (المستخدم عند أعلى المحادثة تحت الشريط). */
            void placeOlderSkel() {
                final View sk = olderSkel;
                if (sk == null) return;
                try {
                    View ms = v("messagesScroll"), ar = v("messagesArea");
                    if (!(ms instanceof ScrollView) || !(ar instanceof ViewGroup) || ((ViewGroup) ar).getChildCount() == 0) { sk.setVisibility(View.INVISIBLE); return; }
                    ScrollView sv = (ScrollView) ms;
                    View c0 = sv.getChildAt(0), first = ((ViewGroup) ar).getChildAt(0);
                    if (c0 == null || sk.getHeight() == 0) { sk.setVisibility(View.INVISIBLE); return; }
                    float firstTop = ms.getTop() + c0.getTop() + first.getTop() - sv.getScrollY();   // أعلى أول رسالة في إحداثيات الشاشة
                    float y = firstTop - sk.getHeight() - dp(4);
                    sk.setTranslationY(y);
                    boolean roomAbove = firstTop - ms.getPaddingTop() > dp(28);   // يوجد فراغ ظاهر فوق الرسالة (تحت شريط الرأس)
                    sk.setVisibility(roomAbove ? View.VISIBLE : View.INVISIBLE);
                } catch (Throwable ignored) { }
            }
            void showOlderSkel() {
                if (true) return;   // لا هيكل لامع داخل المحادثة إطلاقاً
                try {
                    View ms = v("messagesScroll");
                    if (ms == null || !(ms.getParent() instanceof FrameLayout)) return;
                    FrameLayout par = (FrameLayout) ms.getParent();
                    View sk = Skeleton.olderStrip(act, dark, skelMine(), skelOther(), olderSpec());
                    sk.setVisibility(View.INVISIBLE);   // يظهر بعد أول قياس وتموضع
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
                    par.addView(sk, par.indexOfChild(ms) + 1, lp);   // قبل شريط الرأس في الترتيب: يبقى الشريط فوقه
                    olderSkel = sk;
                    detachOlderPlacer();
                    olderPlaceL = () -> { placeOlderSkel(); return true; };
                    ms.getViewTreeObserver().addOnPreDrawListener(olderPlaceL);
                } catch (Throwable ignored) { }
            }
            void detachOlderPlacer() {
                try {
                    View ms = v("messagesScroll");
                    if (olderPlaceL != null && ms != null && ms.getViewTreeObserver().isAlive()) ms.getViewTreeObserver().removeOnPreDrawListener(olderPlaceL);
                } catch (Throwable ignored) { }
                olderPlaceL = null;
            }
            void hideOlderSkel() {
                final View sk = olderSkel;
                detachOlderPlacer();
                if (sk == null) return;
                olderSkel = null;
                fadeRemove(sk);
            }
            void hideOlderSkelNow() {
                View sk = olderSkel; olderSkel = null;
                detachOlderPlacer();
                if (sk != null) { sk.animate().cancel(); if (sk.getParent() instanceof ViewGroup) ((ViewGroup) sk.getParent()).removeView(sk); }
            }

            /** عند الخروج (أو الانتقال لمحادثة أخرى): احفظ الفقاعات المبنية كما هي. */
            void stashSession() {
                final String cid = currentChatId;
                if (cid == null || cid.isEmpty()) return;
                try {
                    LinearLayout ma = (LinearLayout) v("messagesArea");
                    if (ma == null) return;
                    boolean complete = cid.equals(loadedChatId) && !sessionDirty && olderQ.isEmpty() && !localPaging && !prependBusy
                            && !msgViewsById.isEmpty() && ma.getChildCount() <= SESSION_MAX_VIEWS;
                    // الرسائل الأقدم من نافذة الاستماع تأتي من القاعدة: لا تُحفظ الجلسة قبل اكتمال القاعدة وعرضها
                    if (complete && chatWinStart > 0 && !LocalDb.isComplete(cid)) complete = false;
                    if (!complete) { sessions.remove(cid); return; }
                    ChatSession ss = new ChatSession();
                    for (int i = 0; i < ma.getChildCount(); i++) ss.views.add(ma.getChildAt(i));
                    ss.rendered.addAll(renderedMsgIds);
                    ss.seps.putAll(daySeps);
                    ss.byId.putAll(msgViewsById);
                    ss.meta.putAll(msgMeta);
                    ss.lastDayKey = lastDayKey;
                    if (playingHandle != null && vpId != null && msgViewsById.containsKey(vpId)) { ss.playingId = vpId; stashedPlay.add(vpId); }
                    sessions.put(cid, ss);
                } catch (Throwable t) { sessions.remove(cid); }
            }

            /** عند الدخول: أعد الفقاعات المحفوظة كما هي. true = استُعيدت (لا قراءة ولا بناء). */
            boolean restoreSession(String cid) {
                sessionDirty = false; loadedChatId = "";
                ChatSession ss = sessions.remove(cid);
                if (ss == null) return false;
                try {
                    LinearLayout ma = (LinearLayout) v("messagesArea");
                    if (ma == null) return false;
                    ma.removeAllViews();
                    for (View c : ss.views) {
                        if (c.getParent() instanceof ViewGroup) ((ViewGroup) c.getParent()).removeView(c);
                        ma.addView(c);
                    }
                    renderedMsgIds.addAll(ss.rendered);
                    daySeps.putAll(ss.seps);
                    msgViewsById.putAll(ss.byId);
                    msgMeta.putAll(ss.meta);
                    lastDayKey = ss.lastDayKey;
                    loadedChatId = cid;
                    return true;
                } catch (Throwable t) {
                    try { LinearLayout ma = (LinearLayout) v("messagesArea"); if (ma != null) ma.removeAllViews(); } catch (Throwable ignored) { }
                    renderedMsgIds.clear(); lastDayKey = ""; daySeps.clear(); msgViewsById.clear(); msgMeta.clear();
                    loadedChatId = "";
                    return false;
                }
            }

            /** يجهّز مزامنة رسائل الجلسة المستعادة مع السيرفر (آخر RESYNC_WINDOW رسالة فقط) ويرجع بداية نافذة الاستماع (0 = محادثة قصيرة). */
            long primeCacheFromSession() {
                cacheRenderedIds.clear(); cacheMaxTs = 0L; cacheMinTs = Long.MAX_VALUE;
                java.util.ArrayList<Object[]> rows = new java.util.ArrayList<>();
                for (Map.Entry<String, Object[]> e : msgMeta.entrySet()) {
                    Object[] mm = e.getValue();
                    long ts = mm != null && mm.length > 5 && mm[5] instanceof Number ? ((Number) mm[5]).longValue() : 0L;
                    rows.add(new Object[]{Long.valueOf(ts), e.getKey()});
                }
                Collections.sort(rows, (a, b) -> Long.compare(((Long) b[0]).longValue(), ((Long) a[0]).longValue()));
                int n = Math.min(rows.size(), LocalDb.RESYNC_WINDOW);
                for (int i = 0; i < n; i++) {
                    long ts = ((Long) rows.get(i)[0]).longValue();
                    cacheRenderedIds.add((String) rows.get(i)[1]);
                    if (ts > cacheMaxTs) cacheMaxTs = ts;
                    if (ts > 0 && ts < cacheMinTs) cacheMinTs = ts;
                }
                return rows.size() >= LocalDb.RESYNC_WINDOW && cacheMinTs != Long.MAX_VALUE ? cacheMinTs : 0L;
            }

            /** تغيّر الثيم/الخط/الانحناء: الجلسات المحفوظة بألوان قديمة تُنسى (تُبنى من جديد مرة واحدة). */
            void dropSessions() { sessions.clear(); }
            android.os.Handler uiH = new android.os.Handler(android.os.Looper.getMainLooper());
            boolean tabStories = true;
            BabylonBars bars = new BabylonBars(act);
            { if (heldBySplash) bars.setFrozen(true); }   // أثناء الاختباء خلف السبلاش: لا تلوين لأشرطة النظام
            boolean tabAnimating = false;
            // حواف النافذة: ارتفاع شريط الحالة/الإيماءات، وطبقات سحب صورة الملف الشخصي
            int sbTop = 0, navBottom = 0, padBottom = 0;   // navBottom = ارتفاع شريط النظام السفلي الفعلي فقط (0 إن لم يوجد)؛ padBottom يشمل لوحة المفاتيح
            ProfileHero heroMe, heroOther;
            SearchPage searchPage;   // صفحة «بحث المستخدمين» (SearchPage.java)

            MediaRecorder recorder = null;
            File audioFile = null;
            boolean isRecording = false;
            long recordStart = 0;
            Handler recHandler = new Handler(Looper.getMainLooper());
            Runnable recTick = null;
            MediaPlayer mediaPlayer = null;

            String[] pages = {"homeView", "searchView", "profileView", "otherUserProfileView",
                    "settingsView", "privacySettingsView", "notificationSettingsView",
                    "chatSettingsView", "editProfileView", "sessionsView", "devView"};
            String[] govs = {"بغداد", "البصرة", "نينوى", "أربيل", "النجف", "كربلاء", "السليمانية", "دهوك",
                    "كركوك", "الأنبار", "ديالى", "صلاح الدين", "بابل", "واسط", "ذي قار", "ميسان", "المثنى", "القادسية"};

            StoriesController stories;
            final java.util.HashMap<String, Long> storyUntil = new java.util.HashMap<>();
            final java.util.HashMap<String, Boolean> onlineMap = new java.util.HashMap<>();

            // ---- متصل الآن (قائمة المحادثات): مراقبة حيّة لحالة كل شخص + إعادة تقييم كل 15 ثانية (انتهاء مهلة 45 ثانية) ----
            final java.util.HashMap<String, long[]> presenceState = new java.util.HashMap<>();   // uid -> {online(1/0), lastSeen, hideLastSeen(1/0)}
            final java.util.HashSet<String> presenceWatched = new java.util.HashSet<>();
            boolean presenceTicking = false;
            boolean presenceLive(String uid) {
                long[] st = presenceState.get(uid); if (st == null) return false;
                return st[0] == 1 && st[2] == 0 && st[1] > 0 && System.currentTimeMillis() - st[1] < 45000 && !Boolean.TRUE.equals(blockedMeCache.get(uid));
            }
            void presenceRefresh(String uid) {
                boolean now = presenceLive(uid); Boolean old = onlineMap.get(uid);
                if (old == null || old != now) { onlineMap.put(uid, now); try { buildChats(); } catch (Throwable ignored) { } }
            }
            void watchPresence(final String uid) {
                if (uid == null || uid.equals(myUid) || !presenceWatched.add(uid)) return;
                db.collection("users").document(uid).addSnapshotListener((d, err) -> {
                    if (err != null || d == null || !d.exists()) return;
                    Long ls = d.getLong("lastSeen");
                    presenceState.put(uid, new long[]{Boolean.TRUE.equals(d.getBoolean("online")) ? 1 : 0, ls != null ? ls : 0, Boolean.TRUE.equals(d.getBoolean("hideLastSeen")) ? 1 : 0});
                    presenceRefresh(uid);
                });
                if (!presenceTicking) {
                    presenceTicking = true;
                    final android.os.Handler hh = new android.os.Handler(android.os.Looper.getMainLooper());
                    hh.postDelayed(new Runnable() { @Override public void run() {
                        if (act.isFinishing()) return;
                        for (String k : new java.util.ArrayList<>(presenceState.keySet())) presenceRefresh(k);
                        hh.postDelayed(this, 15000);
                    } }, 15000);
                }
            }            long myStoryUntil = 0;
            ArrayList<String[]> chatData = new ArrayList<>();
            // ---- تحديد المحادثات وحذفها (مطابق لـ initChatSelection / deleteChats في الـ HTML) ----
            boolean chatSelMode = false;
            final java.util.LinkedHashSet<String> chatSel = new java.util.LinkedHashSet<>();          // uid الطرف الآخر
            final java.util.HashMap<String, String> chatIdByUid = new java.util.HashMap<>();
            final java.util.HashMap<String, Long> chatClearedAll = new java.util.HashMap<>();         // chats/{id}.clearedAll
            final String PIN_KEY = "babylon_pinned_chats", CLR_KEY = "babylon_cleared_chats";
            final int MAX_CHAT_PINS = 5;
            java.util.HashMap<String, Long> clrMem = null;
            boolean chatStateLoaded = false;
            Runnable chatStateRun;
            FrameLayout chatSelBar;
            TextView chatSelCountTv;
            ImageView chatSelPinIv, chatSelXIv, chatSelDelIv;
            String userName = "", userUsername = "", userBio = "", userGov = "", userEmail = "", userJoin = "";
            String userPhoto = "", shownPhoto = "";
            Bitmap photoBmp = null;
            String otherPhotoRaw = "";                  // نص صورة الشخص المعروض (base64/رابط) لقائمة الصور
            Bitmap otherPhotoBmp = null;                // صورة الشخص المعروض (بروفايل الشخص الآخر)

            int dp(float d) { return (int) (d * act.getResources().getDisplayMetrics().density + 0.5f); }
            View v(String n) { return act.findViewById(act.getResources().getIdentifier(n, "id", act.getPackageName())); }
            TextView tv(String n) { View x = v(n); return x instanceof TextView ? (TextView) x : null; }
            EditText et(String n) { View x = v(n); return x instanceof EditText ? (EditText) x : null; }
            String txt(String n) { EditText e = et(n); return e != null ? e.getText().toString().trim() : ""; }
            /** إشعارات التطبيق: نفس تصميم showToast في الـ HTML (انظر AppToast). */
            void toast(String s) { AppToast.show(act, s, dark); }
            /** صفحة المحادثات تبقى مبنية ومرتّبة (INVISIBLE لا GONE) عند الانتقال لغيرها: تبقى تعمل وتتحدّث في الخلفية، فلا إعادة قياس أو بناء عند الرجوع. */
            void vis(String n, boolean on) { View x = v(n); if (x != null) x.setVisibility(on ? View.VISIBLE : (("homeView".equals(n) || ("newGroupFab".equals(n) && x.getParent() instanceof FrameLayout)) ? View.INVISIBLE : View.GONE)); }
            String now() { return new SimpleDateFormat("h:mm", Locale.getDefault()).format(new Date()); }
            void hideKb() {
                try {
                    InputMethodManager m = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                    View root = v("root");
                    if (root != null) m.hideSoftInputFromWindow(root.getWindowToken(), 0);
                } catch (Exception e) { }
            }
            /** زر ذهبي موحّد: نفس تدرج وألوان زر «حفظ التعديلات» */
            GradientDrawable goldShape(float rDp) {
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF5D875, 0xFFB98B23});
                g.setCornerRadius(dp(rDp));
                return g;
            }
            GradientDrawable shape(int fill, float rDp, int stroke) {
                GradientDrawable g = new GradientDrawable();
                g.setColor(fill);
                g.setCornerRadius(dp(rDp));
                if (stroke != 0) g.setStroke(dp(1.2f), stroke);
                return g;
            }

            int cBg() { return Tk.pageBg(dark); }
            int cSf() { return dark ? 0xFF17212B : 0xFFFFFFFF; }
            int cBorder() { return Tk.border(dark); }
            int cText() { return dark ? 0xFFF1F5F9 : 0xFF17212B; }
            int cMuted() { return Tk.muted(dark); }
            int cGold() { return Tk.gold(dark); }
            /** دمج لون أمامي فوق لون أساس معتم وإرجاع لون معتم بالكامل. */
            int androidx_blend(int base, int fg, float a) {
                int r = Math.round(((base >> 16) & 0xFF) * (1 - a) + ((fg >> 16) & 0xFF) * a);
                int g = Math.round(((base >> 8) & 0xFF) * (1 - a) + ((fg >> 8) & 0xFF) * a);
                int b = Math.round((base & 0xFF) * (1 - a) + (fg & 0xFF) * a);
                return 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            int cRed() { return dark ? 0xFFFB7185 : 0xFFDC2626; }
            int cMine() { return dark ? 0xFF2B5278 : 0xFFD9FDD3; }
            int cOther() { return dark ? 0xFF182533 : 0xFFFFFFFF; }
            int cChatBg() { return Tk.chatSurface(dark); }

            /** حقل الكتابة: #f1f5fa / rgba(127,140,160,.10) ، عند التركيز أبيض / .16 وحدّ #c9cfd8 / #8b94a1 ، انحناء 15 */
            GradientDrawable msgInpBg(boolean focus) { return msgInpBg(focus, false); }

            /** composer=true: حقل الكتابة داخل شريط الكتابة الرئيسي (ثيم بابل) بنفس لون خلفية المحادثة؛ false: حقل البحث كما كان. */
            GradientDrawable msgInpBg(boolean focus, boolean composer) {
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(composer ? 18 : 15));   // حقل الكتابة الداخلي في الشريط: +3dp
                // أثناء الكتابة (نهاري، كل الثيمات): الحقل الداخلي أبيض بصبغة خفيفة جداً من لون الثيم
                final int acc = (Tk.chatPal != null ? Tk.chatPal.accent : 0xFFC29D30) | 0xFF000000;
                if (composer && focus) {   // الليلي فقط: عند الكتابة يصير الحقل بلون الكبسولة الخارجية وحدّها تماماً   // أثناء الكتابة (ليلي ونهاري): الحقل الداخلي بنفس لون كبسولة الكتابة الخارجية
                    g.setColor(Tk.composerOuter(dark));
                    g.setStroke(dp(1), Tk.chatPal != null ? Tk.chatPal.line : (dark ? 0x14FFFFFF : Tk.BAB_INPUT_LINE));
                    return g;
                }
                if (Tk.chatPal != null) {   // الطورين الليلي والنهاري: ألوان الثيم (داخل شريط الكتابة --cr-card)
                    g.setColor(focus && !dark ? androidx_blend(0xFFFFFFFF, acc, 0.045f) : Tk.composerInner(dark));   // نهاري: نفس لون الكبسولة قبل التفتيح
                    g.setStroke(dp(1), focus ? ((Tk.chatPal.accent & 0x00FFFFFF) | 0x99000000) : 0x00000000);
                    return g;
                }
                if (composer) {   // بابل: نفس لون خلفية المحادثة (مثل بقية الثيمات: chatBg داخل الشريط)
                    g.setColor(Tk.composerInner(dark));   // نهاري: نفس لون الكبسولة قبل التفتيح
                    g.setStroke(dp(1), focus ? (dark ? 0xFF8B94A1 : 0xFFD9CDBB) : (dark ? 0x00000000 : Tk.BAB_INPUT_LINE));
                    return g;
                }
                g.setColor(focus ? (dark ? 0x297F8CA0 : androidx_blend(0xFFFFFFFF, acc, 0.045f)) : (dark ? 0x1A7F8CA0 : (Tk.chatSurface(false) | 0xFF000000)));   // حقل البحث داخل لوحة الكبسولة: لون خلفية المحادثة كبقية الثيمات
                g.setStroke(dp(1), focus ? (dark ? 0xFF8B94A1 : 0xFFD9CDBB) : (dark ? 0x00000000 : Tk.BAB_INPUT_LINE));
                return g;
            }

            /** الإرسال يظهر فقط عند وجود نص ، وعندها يختفي المايك والمرفقات (مثل .has-message في الـ HTML). */
            void syncSend() {
                EditText mi = et("messageInput");
                boolean has = mi != null && mi.getText().toString().trim().length() > 0;
                vis("btnSend", has);
                vis("btnMic", !has);
                vis("btnAttach", !has);
            }

            /** عبارة «اكتب رسالتك...» (hint) في اليسار فقط؛ وعند الكتابة يعود النص لاتجاهه الطبيعي. */
            void hintLeft(EditText mi) {
                boolean empty = mi.getText().length() == 0;
                int g = empty ? (Gravity.CENTER_VERTICAL | Gravity.LEFT) : (Gravity.CENTER_VERTICAL | Gravity.START);
                if (mi.getGravity() != g) mi.setGravity(g);
                int ta = empty ? View.TEXT_ALIGNMENT_GRAVITY : View.TEXT_ALIGNMENT_VIEW_START;
                if (mi.getTextAlignment() != ta) mi.setTextAlignment(ta);
                int td = empty ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_FIRST_STRONG;
                if (mi.getTextDirection() != td) mi.setTextDirection(td);
            }

            void setupComposer() {
                final EditText mi = et("messageInput");
                if (mi == null) return;
                mi.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                    @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
                    @Override public void afterTextChanged(android.text.Editable e) { syncSend(); hintLeft(mi); }
                });
                hintLeft(mi);
                // ملصقات/GIF/صور من لوحة المفاتيح
                if (mi instanceof RichEditText) ((RichEditText) mi).setOnRichContent((uri, mime, release) -> sendKeyboardContent(uri, mime, release));
                mi.setOnFocusChangeListener((vw, f) -> { mi.setBackground(msgInpBg(f, true)); if (f) Tk.selectionTint(mi, selAcc()); });
                syncSend();
            }

            void style(View x) {
                if (x == null) return;
                Object t = x.getTag();
                if (t instanceof String) {
                    String[] ks = ((String) t).split(" ");
                    for (String k : ks) {
                        TextView T = (x instanceof TextView) ? (TextView) x : null;
                        if (Tk.handle(k, x, T, dark)) continue;
                        if (k.equals("bg")) x.setBackgroundColor(cBg());
                        else if (k.equals("storybg")) x.setBackgroundColor(cBg());   // (يُعالَج في Tk.handle: الرسمة نفسها)
                        else if (k.equals("sf")) x.setBackgroundColor(cSf());
                        else if (k.equals("line")) x.setBackgroundColor(cBorder());
                        else if (k.equals("chatbg")) x.setBackgroundColor(cChatBg());
                        else if (k.equals("card")) {
                            ViewGroup.LayoutParams clp = x.getLayoutParams();
                            boolean small = clp != null && clp.height > 0 && clp.height <= dp(48);
                            x.setBackground(shape(cSf(), small ? 14 : 20, cBorder()));   // عدسة البحث بلا إطار رمادي حول مربعها
                            if (isQuickBtn(x)) x.setStateListAnimator(null);
                        }
                        else if (k.equals("row")) { x.setBackground(shape(cSf(), 18, 0));   // بلا حدّ: ظل فقط مثل ظل شريط التنقل
                            if (Build.VERSION.SDK_INT >= 21) {
                                x.setElevation(dp(5));
                                if (Build.VERSION.SDK_INT >= 28) {
                                    x.setOutlineSpotShadowColor(dark ? 0xFF000000 : 0xFF5A6A8A);
                                    x.setOutlineAmbientShadowColor(dark ? 0xFF000000 : 0xFF5A6A8A);
                                }
                                if (x.getParent() instanceof ViewGroup) {   // لا يُقصّ الظل عند حواف الصف
                                    ViewGroup pg = (ViewGroup) x.getParent();
                                    pg.setClipChildren(false); pg.setClipToPadding(false);
                                }
                            } }   // الليلي: نفس لون شريط التنقل #181818 وحدّه الرمادي الخافت؛ النهاري: أبيض #FFFFFF بلا حدّ   // صفوف المحادثات: ألوان متناسقة مع الرسمة
                        else if (k.equals("badge")) {
                            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFE2B83F, 0xFFB8861B});
                            g.setCornerRadius(dp(11));
                            x.setBackground(g);
                            if (T != null) T.setTextColor(0xFFFFFFFF);
                        } else if (k.equals("avatar")) {
                            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{dark ? 0xFFF0D77A : 0xFFE8C25A, dark ? 0xFFC9A227 : 0xFFB88A1C});
                            g.setShape(GradientDrawable.OVAL);
                            x.setBackground(g);
                        }
                        else if (k.equals("white_card")) {
                            x.setBackground(shape(0xFFFFFFFF, 16, 0));
                        }
                        else if (k.equals("icon_box_bg")) {
                            x.setBackground(shape(0xFFFFF7E6, 12, 0));
                        }
                        else if (k.equals("cover_gradient")) {
                            GradientDrawable g = new GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                new int[]{0xFFD49A52, 0xFF5F738C, 0xFFE4E9F2}
                            );
                            g.setCornerRadius(0);
                            x.setBackground(g);
                        }
                        else if (k.equals("inp")) {
                            x.setBackground(shape(dark ? 0x1A7F8CA0 : 0xFFF1F5FA, 15, 0));
                            if (T != null) { T.setTextColor(cText()); T.setHintTextColor(cMuted()); }
                        }
                        else if (k.equals("msginp")) {
                            x.setBackground(msgInpBg(x.hasFocus(), true));
                            if (x instanceof EditText) Tk.selectionTint((EditText) x, selAcc());   // تحديد/مقبضا/مؤشر حقل المحادثة بلون ثيم المحادثة (ذهبي في بابل)
                            if (T != null) {
                                boolean th = Tk.chatPal != null;   // الليلي والنهاري يتبعان الثيم
                                T.setTextColor(dark ? (th ? Tk.crInk(cText()) : cText()) : 0xFF3A404A);   // النهاري (كل الثيمات): نص الكتابة أسود رمادي بدل الأسود؛ الليلي كما كان
                                T.setHintTextColor(th ? Tk.crMuted(cMuted()) : cMuted());
                            }
                        }
                        else if (k.equals("gold")) {
                            boolean chip = x.getId() == R.id.fltAll || x.getId() == R.id.fltUnread;
                            if (chip) {
                                x.setBackground(chipGold(true));
                                x.setAlpha(1f);
                            } else x.setBackground(goldShape(rad(x)));
                            if (T != null) {
                                T.setTextColor(0xFFFFFFFF);
                                for (android.graphics.drawable.Drawable dd : T.getCompoundDrawablesRelative())
                                    if (dd != null) dd.mutate().setColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
                            }
                        }
                        else if (k.equals("goldo")) {
                            boolean chipO = x.getId() == R.id.fltAll || x.getId() == R.id.fltUnread;
                            if (chipO) {                       // .cl-chip غير النشط: سطح #2a3a4d / #e3e9f1
                                GradientDrawable ig = new GradientDrawable();
                                ig.setCornerRadius(dp(20)); ig.setColor(dark ? 0xFF2A3A4D : 0xFFE3E9F1);
                                x.setBackground(ig);
                                x.setAlpha(1f);
                                if (T != null) T.setTextColor(dark ? 0xFFC5D0DC : 0xFF3A4757);
                            } else { x.setBackground(shape(0, rad(x), cGold())); if (T != null) T.setTextColor(cGold()); }
                        }
                        else if (k.equals("redo")) { x.setBackground(shape(0, 12, cRed())); if (T != null) T.setTextColor(cRed()); }
                        // ---- صفحة الإشعارات: جرس بموجات + بطاقات مدوّرة + شارات الأقسام + أيقونات ذهبية (بألوان التطبيق)
                        else if (k.equals("nfbell")) {
                            if (x instanceof android.widget.ImageView) ((android.widget.ImageView) x).clearColorFilter();   // الجرس بتدرّج ذهبي من الرسمة نفسها
                        }
                        else if (k.equals("nfbar")) {
                            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                                    new int[]{cGold(), Tk.goldDeep(dark)});
                            g.setCornerRadius(dp(3));
                            x.setBackground(g);
                        }
                        else if (k.equals("nfpill")) {
                            x.setBackground(shape(androidx_blend(cSf(), cGold(), dark ? 0.14f : 0.12f), 20, 0));
                            if (T != null) {
                                T.setTextColor(cText());
                                GradientDrawable bar = new GradientDrawable();
                                bar.setColor(cGold()); bar.setCornerRadius(dp(2)); bar.setSize(dp(3), dp(14));
                                T.setCompoundDrawablePadding(dp(8));
                                T.setCompoundDrawablesWithIntrinsicBounds(null, null, bar, null);   // الشريط الذهبي عند طرف الشارة الأيمن
                            }
                        }
                        else if (k.equals("nfcard")) {
                            x.setBackground(shape(cSf(), 24, cBorder()));
                            if (Build.VERSION.SDK_INT >= 21) {
                                x.setElevation(dp(4));
                                if (Build.VERSION.SDK_INT >= 28) {
                                    x.setOutlineSpotShadowColor(dark ? 0xFF000000 : 0xFF5A6A8A);
                                    x.setOutlineAmbientShadowColor(dark ? 0xFF000000 : 0xFF5A6A8A);
                                }
                                if (x.getParent() instanceof ViewGroup) {
                                    ViewGroup pg = (ViewGroup) x.getParent();
                                    pg.setClipChildren(false); pg.setClipToPadding(false);
                                }
                            }
                        }
                        else if (k.equals("icg")) {
                            GradientDrawable ig = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                                    new int[]{dark ? 0xFFF0D77A : 0xFFE8C25A, dark ? 0xFFC9A227 : 0xFFB88A1C});
                            ig.setCornerRadius(dp(15));
                            x.setBackground(ig);
                            if (Build.VERSION.SDK_INT >= 21) x.setElevation(0f);   // بلا ظل أسفل الأيقونة
                            if (T != null) T.setTextColor(0xFFFFFFFF);
                        }
                        else if (k.equals("icw")) {
                            x.setBackground(shape(cSf(), 15, cBorder()));
                            if (Build.VERSION.SDK_INT >= 21) x.setElevation(0f);   // بلا ظل أسفل الأيقونة
                            if (T != null) T.setTextColor(cGold());
                        }
                        else if (k.equals("nfchev")) { if (T != null) T.setTextColor(cGold()); }
                        else if (k.equals("circ")) {
                            GradientDrawable g = new GradientDrawable();
                            g.setShape(GradientDrawable.OVAL); g.setColor(cGold()); x.setBackground(g);
                            if (x.getId() == R.id.sxAvatar) x.setBackground(Tk.ringAvatar(x, dark));
                            if (x.getId() == R.id.chatAvatar) { x.setBackground(Tk.chatAvatar(x, dark)); if (T != null) T.setTextColor(dark ? 0xFF17212B : 0xFFFFFFFF); try { applyChatPhoto(); } catch (Throwable ignored) { } }   // النهاري: الحرف أبيض
                            if (photoBmp != null && x instanceof TextView && (x == v("pAvatarText") || x == v("sxAvatar"))) applyPhotoTo((TextView) x);
                            if (otherPhotoBmp != null && x instanceof TextView && x == v("otherAvatarText")) applyOtherPhotoTo((TextView) x);
                        } else if (k.equals("circRed")) {
                            GradientDrawable g = new GradientDrawable();
                            g.setShape(GradientDrawable.OVAL); g.setColor(cRed()); x.setBackground(g);
                        } else if (k.equals("ring")) {
                            GradientDrawable g = new GradientDrawable();
                            g.setShape(GradientDrawable.OVAL); g.setColor(cSf()); g.setStroke(dp(2.5f), cGold());
                            x.setBackground(g);
                            if (T != null) T.setTextColor(cGold());
                        } else if (k.equals("bubMine")) {
                            float rr = dp(radius), tl = dp(6);
                            if (Tk.chatPal != null) {            // ثيم غير بابل: --bubble-mine / --text-mine
                                x.setBackground(ChatThemes.bubble(Tk.chatPal, true, new float[]{rr, rr, rr, rr, tl, tl, rr, rr}, 0f));
                                if (T != null) T.setTextColor(Tk.chatPal.textMine);
                            } else {
                            GradientDrawable mg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFE8C85D, 0xFFCBA843});
                            mg.setCornerRadii(new float[]{rr, rr, rr, rr, tl, tl, rr, rr});   // الذيل أسفل اليمين كما في الـ HTML
                            x.setBackground(mg);
                            if (T != null) T.setTextColor(0xFFFFFFFF);
                            }
                        } else if (k.equals("bubOther")) {
                            float rr = dp(radius), tl = dp(6);
                            if (Tk.chatPal != null) {            // ثيم غير بابل: --bubble-other + حدّ --bubble-line + --text-other
                                x.setBackground(ChatThemes.bubble(Tk.chatPal, false, new float[]{rr, rr, rr, rr, rr, rr, tl, tl}, dp(1)));
                                if (T != null) T.setTextColor(Tk.chatPal.textOther);
                            } else {
                            GradientDrawable og = new GradientDrawable();
                            og.setColor(dark ? 0xFF263746 : 0xFFFFFFFF);
                            og.setCornerRadii(new float[]{rr, rr, rr, rr, rr, rr, tl, tl});   // الذيل أسفل اليسار كما في الـ HTML
                            x.setBackground(og);
                            if (T != null) T.setTextColor(cText());
                            }
                        } else if (k.startsWith("ic:")) {
                            int base = Color.parseColor(k.substring(3));
                            int top = Color.rgb(Color.red(base) + (255 - Color.red(base)) / 4, Color.green(base) + (255 - Color.green(base)) / 4, Color.blue(base) + (255 - Color.blue(base)) / 4);
                            GradientDrawable ig = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{top, base});
                            ig.setCornerRadius(dp(13));
                            x.setBackground(ig);
                        }
                        else if (k.startsWith("cover:")) {
                            if (x.getId() == R.id.frame_layout642) x.setBackground(CoverThemes.gradient(CoverThemes.byId(coverId)));
                            else if (x.getId() == R.id.frame_layout657) x.setBackground(CoverThemes.gradient(CoverThemes.byId(otherCoverId)));
                            else x.setBackgroundColor(Color.parseColor(k.substring(6)));
                        }
                        else if (T != null) {
                            if (k.equals("t")) T.setTextColor((x.getTag() instanceof String && ((String) x.getTag()).contains("rbtn")) || x.getId() == R.id.chatTitle ? Tk.crInk(cText()) : cText());
                            else if (k.equals("m")) T.setTextColor(x.getId() == R.id.chatSub || (Tk.chatPal != null && (x.getId() == R.id.btnMic || x.getId() == R.id.btnAttach)) ? Tk.crMuted(cMuted()) : cMuted());
                            else if (k.equals("g")) T.setTextColor(x.getId() == R.id.otherBlockBtn ? blockTextColor() : cGold());
                            else if (k.equals("red")) T.setTextColor(cRed());
                            else if (k.equals("green")) T.setTextColor(0xFF4ADE80);
                            else if (k.equals("wh")) T.setTextColor(0xFFFFFFFF);
                        }
                    }
                }
                if (x instanceof TextView) tintIcons((TextView) x);
                if (x instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) x;
                    for (int i = 0; i < g.getChildCount(); i++) style(g.getChildAt(i));
                }
            }
            /** تدرّج ذهبي مثل زر تسجيل الدخول: #e6c566 -> #d3a93b -> #bc8e24 (135°)، حواف كبسولة. */
            GradientDrawable chipGold(boolean on) {
                GradientDrawable cg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFFF5D875, 0xFFB98B23});
                cg.setCornerRadius(dp(20));
                return cg;
            }
            int goldA(int a) { return (cGold() & 0x00FFFFFF) | (a << 24); }

            // نصف قطر الزاوية: كبسولة للأزرار القصيرة (فلاتر المحادثات) وإلا 12
            float rad(View x) {
                ViewGroup.LayoutParams lp = x.getLayoutParams();
                if (lp != null && lp.height > 0) {
                    float h = lp.height / act.getResources().getDisplayMetrics().density;
                    return h <= 40 ? h / 2f : 14f;
                }
                return 12f;
            }

            // ============ تصميم الملف الشخصي (مطابق للـ HTML) ============
            android.graphics.drawable.Drawable dr(int res, int sizeDp, int color) {
                if (res == 0) return null;
                android.graphics.drawable.Drawable d = act.getResources().getDrawable(res).mutate();
                d.setBounds(0, 0, dp(sizeDp), dp(sizeDp));
                if (color != 0) d.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
                return d;
            }

            void setTab(View b, boolean on) {
                if (!(b instanceof TextView)) return;
                TextView t = (TextView) b;
                t.setTextColor(on ? cGold() : cMuted());
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                if (t.getLayoutParams() != null) t.getLayoutParams().height = dp(46);
                t.setBackground(null);   // بلا خط ذهبي تحت «قصصي»
                tintIcons(t);
                centerIconWithText(t);
                t.requestLayout();
            }

            /** أيقونة drawableStart تلتصق بحافة الزر عند centered؛ نجمع الأيقونة والنص في مجموعة واحدة في منتصف الزر. */
            void centerIconWithText(final TextView t) {
                if (t.getTag(R.id.pTabStoriesBtn) != null) return;
                t.setTag(R.id.pTabStoriesBtn, Boolean.TRUE);
                t.addOnLayoutChangeListener((vw, l, tp, r, bt, ol, ot, or, ob) -> {
                    android.graphics.drawable.Drawable[] ds = t.getCompoundDrawablesRelative();
                    int w = r - l;
                    if (ds[0] == null || w <= 0) return;
                    int iw = ds[0].getBounds().width() > 0 ? ds[0].getBounds().width() : ds[0].getIntrinsicWidth();
                    int pad = t.getCompoundDrawablePadding();
                    int tw = (int) Math.ceil(t.getPaint().measureText(t.getText().toString()));
                    int side = Math.max(0, (w - (iw + pad + tw)) / 2);
                    if (t.getPaddingStart() != side || t.getPaddingEnd() != side) t.setPaddingRelative(side, 0, side, 0);
                });
            }

            void fixCover(View frame) {
                if (!(frame instanceof FrameLayout)) return;
                FrameLayout f = (FrameLayout) frame;
                // calc(176px + var(--sat)) : الغلاف يمتد خلف شريط الحالة الشفاف، ومحتواه (أزرار الرجوع/المزيد) ينزل تحته
                f.getLayoutParams().height = dp(176) + sbTop;
                f.setPadding(0, sbTop, 0, 0);
                View fade = f.findViewWithTag("fade");
                if (fade == null) {
                    fade = new View(act);
                    fade.setTag("fade");
                    f.addView(fade, 0, new FrameLayout.LayoutParams(-1, dp(110), Gravity.BOTTOM));
                }
                fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{cBg() & 0x00FFFFFF, cBg()}));
                // نقوش الغلاف (.pattern-layer) خلف التدرّج — داخل الإطار المحشو فتبدأ تحت شريط الحالة (top:var(--sat))
                if (f.findViewWithTag("pattern") == null) {
                    CoverPattern pat = new CoverPattern(act);
                    pat.setTheme(CoverThemes.byId(f.getId() == R.id.frame_layout657 ? otherCoverId : coverId));
                    pat.setTag("pattern");
                    f.addView(pat, 0, new FrameLayout.LayoutParams(-1, -1));
                }
                // (حُذف زر ⋮ من غلاف ملفي في وضع الصورة المصغّرة؛ يبقى ⋮ داخل الصورة المكبّرة مع العدّاد)
                f.requestLayout();
            }

            // ------------------------------------------------------------------ أغلفة الملف الشخصي
            /** applyCover(prefix, id) في الـ HTML: mine=true غلاف صفحتي، false غلاف صفحة الشخص الآخر. */
            void applyCover(boolean mine, String id) {
                CoverThemes.Theme t = CoverThemes.byId(id);
                if (mine) coverId = t.id; else otherCoverId = t.id;
                View frame = v(mine ? "frame_layout642" : "frame_layout657");
                if (frame != null) {
                    View pat = frame.findViewWithTag("pattern");
                    if (pat instanceof CoverPattern) ((CoverPattern) pat).setTheme(t);
                }
                ProfileHero hero = mine ? heroMe : heroOther;
                if (hero != null) hero.setCoverTheme(t);
                else if (frame != null) frame.setBackground(CoverThemes.gradient(t));
            }

            /** openCoverPicker() + buildCoverGrid(): شبكة 3 أعمدة، فراغ 10dp، خلية ارتفاعها 78dp وحدودها 3dp (المحدّد بالذهبي). */
            void openCoverPicker() {
                final LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(18), dp(18), dp(18), dp(18));
                card.setBackground(shape(dark ? cSf() : 0xFFEEF1F6, 20, 0));   // نهاراً: أبيض رمادي (نفس خلفية الصفحة)؛ ليلاً كما كان

                TextView title = new TextView(act);
                title.setText("غلاف ملفك الشخصي");
                title.setTextColor(cGold());
                title.setTextSize(17);
                title.setTypeface(null, android.graphics.Typeface.BOLD);
                title.setGravity(Gravity.RIGHT);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
                tlp.bottomMargin = dp(12);
                card.addView(title, tlp);

                final AlertDialog[] dlg = new AlertDialog[1];
                final int cols = 3, gap = dp(10);
                final CoverThemes.Theme[] all = CoverThemes.ALL;
                for (int r = 0; r * cols < all.length; r++) {
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);   // الترتيب الظاهري مضبوط يدوياً أدناه
                    // الصفحة عربية (RTL): أول غلاف (بابل) في أقصى اليمين مثل الـ HTML
                    for (int c = cols - 1; c >= 0; c--) {
                        int idx = r * cols + c;
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(78), 1f);
                        if (c != 0) clp.setMarginEnd(gap);
                        if (idx < all.length) row.addView(coverCell(all[idx], dlg), clp);
                        else row.addView(new View(act), clp);
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    if (r > 0) rlp.topMargin = gap;
                    card.addView(row, rlp);
                }

                dlg[0] = new AlertDialog.Builder(act).setView(card).create();
                dlg[0].show();
                if (dlg[0].getWindow() != null) {
                    dlg[0].getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                    int sw = act.getResources().getDisplayMetrics().widthPixels;
                    dlg[0].getWindow().setLayout(Math.min(dp(340), sw - dp(24)), ViewGroup.LayoutParams.WRAP_CONTENT);
                }
            }

            /** .cover-opt : تدرّج الغلاف + نقوش مصغّرة (4 أعمدة × 26dp، رمز 13dp، شفافية .24) + اسم الغلاف أسفلها. */
            View coverCell(final CoverThemes.Theme t, final AlertDialog[] dlg) {
                final int bw = dp(3), rad = dp(12);
                FrameLayout cell = new FrameLayout(act);
                cell.setBackground(CoverThemes.gradient(t));
                cell.setClipToOutline(true);
                cell.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View view, android.graphics.Outline o) {
                        o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
                    }
                });

                CoverPattern pat = new CoverPattern(act, 4, 26f, 13f, 12, 0.24f);
                pat.setTheme(t);
                FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-1, -1);
                plp.setMargins(bw, bw, bw, bw);
                cell.addView(pat, plp);

                TextView name = new TextView(act);
                name.setText(t.name);
                name.setTextColor(0xFFFFFFFF);
                name.setTextSize(11);
                name.setTypeface(null, android.graphics.Typeface.BOLD);
                name.setGravity(Gravity.CENTER);
                name.setShadowLayer(0, 0, 0, 0);
                FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
                nlp.bottomMargin = bw + dp(4);
                cell.addView(name, nlp);

                // .cover-opt{border:3px solid transparent} / .sel{border-color:var(--babylon-gold)}
                View border = new View(act);
                GradientDrawable bd = new GradientDrawable();
                bd.setCornerRadius(rad);
                bd.setColor(Color.TRANSPARENT);
                bd.setStroke(bw, t.id.equals(coverId) ? cGold() : Color.TRANSPARENT);
                border.setBackground(bd);
                cell.addView(border, new FrameLayout.LayoutParams(-1, -1));

                cell.setOnClickListener(x -> setCover(t.id, dlg[0]));
                return cell;
            }

            /** setCover(id): تطبيق فوري ثم حفظ في users/{uid}.cover (merge) كما في الويب. */
            void setCover(String id, AlertDialog dlg) {
                if (!CoverThemes.has(id)) return;
                sp.edit().putString("coverId", id).apply();
                applyCover(true, id);
                if (dlg != null) dlg.dismiss();
                Map<String, Object> upd = new HashMap<>();
                upd.put("cover", id);
                db.collection("users").document(myUid).set(upd, SetOptions.merge())
                    .addOnSuccessListener(a -> toast("تم تغيير الغلاف ✧"))
                    .addOnFailureListener(e -> toast("تعذر حفظ الغلاف"));
            }

            /** حلقة صورة الملف الشخصي كما في الـ HTML: 2dp بلون --pf-bg ثم 4dp حلقة القصة، والصورة 110dp بعدها. */
            int ringTotalPx() { return dp(6); }

            boolean hasStoryFor(boolean mine) {
                long now = System.currentTimeMillis();
                if (mine) return myStoryUntil > now;
                Long u = otherUid == null ? null : storyUntil.get(otherUid);
                return u != null && u > now;
            }

            android.graphics.drawable.Drawable withRing(android.graphics.drawable.Drawable inner, final boolean mine) {
                return new ProfileRing(inner, dp(2), dp(4), dark ? 0xFF0E1621 : 0xFFEEF1F6,
                        () -> hasStoryFor(mine), () -> {
                            String su = mine ? myUid : otherUid; Long ue = mine ? Long.valueOf(myStoryUntil) : storyUntil.get(otherUid);
                            return ue != null && StoryViewer.isSeen(act, myUid, su, ue);
                        });
            }

            /** الضغط على صورة الملف الشخصي: قائمة (القصة / الصورة) إن وُجدت قصة، وإلا تُعرض الصورة مباشرة. */
            void wireProfileAvatarClicks() {
                final TextView mineAv = tv("pAvatarText"), otherAv = tv("otherAvatarText");
                final Runnable storyMine = () -> {
                    android.graphics.drawable.Drawable bg = mineAv.getBackground();
                    CharSequence lt = mineAv.getText();
                    storySrc = mineAv;   // القصة تنطلق من دائرة صورتي وتكبر
                    openStory(myUid, "قصتي", lt != null && lt.length() > 0 ? lt.toString().substring(0, 1) : "?", photoBmp, false,
                            bg instanceof ProfileRing ? (StoryViewer.Spin) bg : null);
                };
                final Runnable storyOther = () -> {
                    if (otherUid == null || otherUid.isEmpty() || !hasStoryFor(false)) return;
                    android.graphics.drawable.Drawable bg = otherAv.getBackground();
                    String nm = dispName(otherUid, "");
                    storySrc = otherAv;   // القصة تنطلق من دائرة صورته وتكبر
                    openStory(otherUid, nm, nm.length() > 0 ? nm.substring(0, 1).toUpperCase() : "?", otherPhotoBmp, StoryAvatarView.toneBlue(otherUid),
                            bg instanceof ProfileRing ? (StoryViewer.Spin) bg : null);
                };
                // ضغط مطوّل على النبذة (ملفي / ملف الآخر): ينسخ نصها
                for (String[] bp : new String[][]{{"pBioRow", "pBioDisplay", "mine"}, {"otherBioRow", "otherBioDisplay", "other"}}) {
                    final android.view.View row = v(bp[0]); final TextView txt = tv(bp[1]); final boolean mineBio = "mine".equals(bp[2]);
                    if (row == null || txt == null) continue;
                    row.setOnLongClickListener(vw -> {
                        String t = mineBio ? userBio : String.valueOf(txt.getText());
                        if (t == null || t.trim().isEmpty()) return false;
                        vw.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        try {
                            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(ClipData.newPlainText("bio", t));
                        } catch (Throwable ignored) { }
                        return true;
                    });
                }
                final Runnable photoMine = () -> {
                    if (photoBmp == null) { toast("لا توجد صورة لعرضها"); return; }
                    openGallery(myUid, userPhoto, photoBmp, tv("pHeaderName") != null ? tv("pHeaderName").getText() : "", tv("pHeaderStatus") != null ? tv("pHeaderStatus").getText() : "");
                };
                final Runnable photoOther = () -> {
                    if (otherPhotoBmp == null) { toast("لا توجد صورة لعرضها"); return; }
                    openGallery(otherUid, otherPhotoRaw, otherPhotoBmp, tv("otherHeaderName") != null ? tv("otherHeaderName").getText() : "", tv("otherHeaderStatus") != null ? tv("otherHeaderStatus").getText() : "");
                };
                // الضغط (والضغط المطوّل): وُجدت قصة ← قائمة (مشاهدة القصة / عرض الصورة)، وإلا ← تُفتح الصورة مباشرة (دون الدخول للاستوديو)
                if (mineAv != null) {
                    View.OnClickListener l = vw -> {
                        if (heroMe != null && heroMe.isFull()) {   // الصورة مكبّرة: النقر في الوسط يفتحها مباشرة بلا قائمة
                            openGallery(myUid, userPhoto, photoBmp, tv("pHeaderName") != null ? tv("pHeaderName").getText() : "", tv("pHeaderStatus") != null ? tv("pHeaderStatus").getText() : "", heroMe.getCurrentId());
                            return;
                        }
                        if (hasStoryFor(true)) avatarMenu(vw, storyMine, photoMine); else photoMine.run();
                    };
                    mineAv.setOnClickListener(l);
                    mineAv.setOnLongClickListener(vw -> { vw.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); l.onClick(vw); return true; });
                }
                if (otherAv != null) {
                    View.OnClickListener l = vw -> {
                        if (heroOther != null && heroOther.isFull()) {
                            openGallery(otherUid, otherPhotoRaw, otherPhotoBmp, tv("otherHeaderName") != null ? tv("otherHeaderName").getText() : "", tv("otherHeaderStatus") != null ? tv("otherHeaderStatus").getText() : "", heroOther.getCurrentId());
                            return;
                        }
                        if (hasStoryFor(false)) avatarMenu(vw, storyOther, photoOther); else photoOther.run();
                    };
                    otherAv.setOnClickListener(l);
                    otherAv.setOnLongClickListener(vw -> { vw.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); l.onClick(vw); return true; });
                }
            }

            /** قائمة الضغط المطوّل على الصورة عند وجود قصة: «مشاهدة القصة» و«عرض الصورة». */
            void avatarMenu(final View anchor, final Runnable onStory, final Runnable onPhoto) {
                final View host = v("root");
                if (anchor == null || host == null) return;
                final int txt = dark ? 0xFFF1F5F9 : 0xFF17212B;
                final android.widget.PopupWindow[] pwRef = new android.widget.PopupWindow[1];
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                card.setMinimumWidth(dp(190));
                card.setPadding(dp(6), dp(6), dp(6), dp(6));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(dark ? 0xFF1B2230 : 0xFFFFFFFF);
                bg.setCornerRadius(dp(16));
                bg.setStroke(dp(1), dark ? 0xFF2E3848 : 0xFFE1E6EE);
                card.setBackground(bg);
                View st = menuItem(R.drawable.ic_tile_eye, "مشاهدة القصة", txt);
                st.setOnClickListener(x -> { pwRef[0].dismiss(); onStory.run(); });
                View ph = menuItem(R.drawable.ic_sv_image, "عرض الصورة", txt);
                ph.setOnClickListener(x -> { pwRef[0].dismiss(); onPhoto.run(); });
                card.addView(st);
                card.addView(ph);
                FrameLayout holder = new FrameLayout(act);
                holder.setClipChildren(false);
                holder.setPadding(dp(10), 0, dp(10), dp(16));
                holder.addView(card, new FrameLayout.LayoutParams(-2, -2));
                final android.widget.PopupWindow pw = new android.widget.PopupWindow(holder, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
                pwRef[0] = pw;
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setOutsideTouchable(true);
                pw.setClippingEnabled(false);
                card.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int cardW = Math.max(card.getMeasuredWidth(), dp(190));
                int[] loc = new int[2];
                anchor.getLocationOnScreen(loc);
                int sw = act.getResources().getDisplayMetrics().widthPixels;
                int cx = loc[0] + anchor.getWidth() / 2;
                int cardX = Math.max(dp(10), Math.min(sw - dp(10) - cardW, cx - cardW / 2));
                pw.showAtLocation(host, Gravity.TOP | Gravity.LEFT, cardX - dp(10), loc[1] + anchor.getHeight() - dp(4));
                holder.setPivotX(cx - cardX + dp(10)); holder.setPivotY(0f);
                holder.setAlpha(0f); holder.setScaleX(0.5f); holder.setScaleY(0.5f);
                holder.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
            }

            void refreshProfileRings() {
                for (String id : new String[]{"pAvatarText", "otherAvatarText"}) { View a = v(id); if (a != null) a.invalidate(); }
            }

            void fixAvatar(String id) {
                TextView a = tv(id);
                if (a == null) return;
                ViewGroup.LayoutParams lp = a.getLayoutParams();
                if (lp != null) { lp.width = dp(110) + 2 * ringTotalPx(); lp.height = lp.width; }   // 110 + حلقة القصة 4 + حلقة الخلفية 2
                a.setTextSize(40);
                a.setTextColor(0xFFFFFFFF);
                if (photoBmp != null && id.equals("pAvatarText")) {
                    applyPhotoTo(a);
                } else if (otherPhotoBmp != null && id.equals("otherAvatarText")) {
                    applyOtherPhotoTo(a);   // كانت تُستبدل بالحرف الذهبي عند كل إعادة تنسيق (مثلاً بعد تصغير الصورة المسحوبة)
                } else {
                    GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{dark ? 0xFFF0D77A : 0xFFE8C25A, dark ? 0xFFC9A227 : 0xFFB88A1C});
                    g.setShape(GradientDrawable.OVAL);
                    a.setBackground(withRing(g, id.equals("pAvatarText")));
                }
                View par = (View) a.getParent();
                if (par != null && par.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)
                    ((ViewGroup.MarginLayoutParams) par.getLayoutParams()).topMargin = -(dp(58) + ringTotalPx());
                a.requestLayout();
            }

            /** أزرار الصف السريع في الملف الشخصي (تعديل/الصورة/الغلاف وأزرار ملف الشخص الآخر): بلا ظل. */
            boolean isQuickBtn(View x) {
                int i = x.getId();
                return i == R.id.pEdit || i == R.id.pPhoto || i == R.id.pCover
                        || i == R.id.otherMsgBtn || i == R.id.otherBlockBtn;
            }

            void quick(String id, String iconName) { quick(id, iconName, cGold()); }

            void quick(String id, String iconName, int iconColor) {
                TextView t = tv(id);
                if (t == null) return;
                t.setElevation(0);
                t.setStateListAnimator(null);
                // .pf-quick .pf-q : height 56px، padding 8px 6px، gap 5px، أيقونة 19px
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(54), 1f);   // أنحف بـ 2dp (56 ← 54)
                lp.setMargins(dp(4.5f), 0, dp(4.5f), 0);
                t.setLayoutParams(lp);
                t.setPadding(dp(6), dp(7), dp(6), dp(7));
                t.setGravity(Gravity.CENTER);
                t.setCompoundDrawablePadding(dp(5));
                t.setTextSize(12);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setBackground(shape(cSf(), 16, 0));   // بلا إطار/حدّ حول الأزرار
                t.setTextColor(cText());
                t.setCompoundDrawablesRelative(null, dr(icon(iconName, 16), 19, iconColor), null, null);
            }

            // kind: 0 ذهبي رئيسي، 1 بطاقة بأيقونة ذهبية، 2 خطر
            void actBtn(String id, int kind) {
                TextView t = tv(id);
                if (t == null) return;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
                lp.setMargins(dp(4.5f), 0, dp(4.5f), 0);
                t.setLayoutParams(lp);
                t.setPadding(dp(10), 0, dp(10), 0);
                t.setGravity(Gravity.CENTER);
                t.setCompoundDrawablePadding(dp(8));
                t.setTextSize(13);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                int ic;
                if (kind == 0) { t.setBackground(goldShape(16)); t.setTextColor(0xFFFFFFFF); ic = 0xFFFFFFFF; }
                else if (kind == 1) { t.setBackground(shape(cSf(), 16, cBorder())); t.setTextColor(cText()); ic = cGold(); }
                else { t.setBackground(shape(cSf(), 16, cBorder())); t.setTextColor(cRed()); ic = cRed(); }
                android.graphics.drawable.Drawable[] ds = t.getCompoundDrawablesRelative();
                if (ds[0] != null) ds[0].mutate().setColorFilter(ic, android.graphics.PorterDuff.Mode.SRC_IN);
            }

            /**
             * أيقونات المربعات (صفوف الملف الشخصي/الإعدادات/المحادثات): TextView فارغ النص بأيقونة drawableStart
             * مع gravity=center كانت تنزاح لجهة بسبب حساب النص+الأيقونة معاً. نثبّتها بحشو متساوٍ فتصير في المنتصف تماماً.
             */
            void centerIconBoxes(View root) {
                if (root == null) return;
                if (root instanceof TextView) {
                    TextView t = (TextView) root;
                    ViewGroup.LayoutParams lp = t.getLayoutParams();
                    android.graphics.drawable.Drawable[] ds = t.getCompoundDrawablesRelative();
                    if (lp != null && t.getText().length() == 0 && ds[0] != null && ds[1] == null && ds[2] == null && ds[3] == null
                            && lp.width > 0 && lp.height > 0 && lp.width <= dp(64)) {   // يشمل أيقونات شريط التنقل (54x26) وليس المربعات فقط
                        int iw = ds[0].getBounds().width() > 0 ? ds[0].getBounds().width() : ds[0].getIntrinsicWidth();
                        if (iw > 0 && iw < lp.width) {
                            int hp = (lp.width - iw) / 2;
                            t.setCompoundDrawablePadding(0);
                            t.setPadding(hp, 0, hp, 0);
                            t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        }
                    }
                }
                if (root instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) root;
                    for (int i = 0; i < g.getChildCount(); i++) centerIconBoxes(g.getChildAt(i));
                }
            }

            void polishProfile() {
                try {
                    View spark = v("pCoverTxt");               // النجمة فوق صورة الملف الشخصي
                    if (spark != null) spark.setVisibility(View.GONE);
                } catch (Throwable ignored) { }
                try { centerIconBoxes(act.findViewById(android.R.id.content)); } catch (Throwable ignored) { }
                try {
                    View c1 = v("pCoverTxt"), c2 = v("otherBack");
                    if (c1 != null) fixCover((View) c1.getParent());
                    if (c2 != null) fixCover((View) c2.getParent());
                    fixAvatar("pAvatarText");
                    fixAvatar("otherAvatarText");
                    wireProfileAvatarClicks();
                    for (String id : new String[]{"pHeaderName", "otherHeaderName"}) {
                        TextView t = tv(id);
                        if (t != null) { t.setTextSize(23); t.setTypeface(null, android.graphics.Typeface.BOLD); }
                    }
                    for (String id : new String[]{"otherBack", "otherMoreBtn"}) {
                        View b = v(id);
                        if (b == null) continue;
                        GradientDrawable g = new GradientDrawable();
                        g.setShape(GradientDrawable.OVAL);
                        g.setColor(0x59000000);
                        b.setBackground(null);   // الـ HTML: بلا دائرة خلف السهم والنقاط، أيقونة بيضاء فقط
                        b.setOnTouchListener((tv0, ev0) -> {
                            int a0 = ev0.getActionMasked();
                            if (a0 == android.view.MotionEvent.ACTION_DOWN) tv0.setAlpha(0.6f);
                            else if (a0 == android.view.MotionEvent.ACTION_UP || a0 == android.view.MotionEvent.ACTION_CANCEL) tv0.setAlpha(1f);
                            return false;
                        });
                        if (b.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) b.getLayoutParams();
                            lp.width = dp(40); lp.height = dp(40);
                            int pt = b.getParent() instanceof View ? ((View) b.getParent()).getPaddingTop() : 0;
                int tm = Math.max(dp(4), sbTop + dp(6) - pt);
                if (lp.topMargin != tm) { lp.setMargins(dp(12), tm, dp(12), 0); b.setLayoutParams(lp); }
                        }
                    }
                    quick("pEdit", "ic_edit");
                    quick("pPhoto", "ic_camera");
                    quick("pCover", "ic_palette");
                    // أزرار موحّدة في سطر واحد (.pf-quick-other): نفس لون البطاقة وأيقونة ذهبية
                    refreshOtherButtons();
                    int[] icn = {648, 650, 652, 654, 656, 658, 660, 662, 664};
                    for (int n : icn) {
                        TextView t = tv("textview" + n);
                        if (t == null) continue;
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
                        lp.setMarginEnd(dp(15));
                        t.setLayoutParams(lp);
                        t.setGravity(Gravity.CENTER);
                        t.setBackground(null);   // أيقونات SVG بلا مربع ذهبي حولها
                        t.setTextSize(17);
                        t.setTextColor(cGold());
                        android.graphics.drawable.Drawable[] icd = t.getCompoundDrawablesRelative();
                        if (icd[0] != null) {   // الأيقونة أكبر بـ 3dp (20 ← 23)
                            android.graphics.drawable.Drawable d0 = icd[0].mutate();
                            d0.setBounds(0, 0, dp(23), dp(23));
                            t.setCompoundDrawablesRelative(d0, null, null, null);
                        }
                    }
                    setTab(v("pTabStoriesBtn"), tabStories);
                } catch (Throwable ignored) { }
                try { centerIconBoxes(act.findViewById(android.R.id.content)); } catch (Throwable ignored) { }
            }

            /** كلمة «حظر» سوداء في النهاري (وبلون النص الفاتح في الليلي كي تبقى مقروءة)؛ الأيقونة تبقى ذهبية. */
            int blockTextColor() { return dark ? cText() : 0xFF000000; }

            void tintIcons(TextView T) {
                android.graphics.drawable.Drawable[] ds = T.getCompoundDrawablesRelative();
                for (android.graphics.drawable.Drawable d : ds) {
                    if (d != null) d.mutate().setColorFilter(T.getId() == R.id.otherBlockBtn ? cGold() : T.getCurrentTextColor(), android.graphics.PorterDuff.Mode.SRC_IN);
                }
            }
            int icon(String name, int size) { return act.getResources().getIdentifier(name + "_" + size, "drawable", act.getPackageName()); }
            void setLabel(String id, String label, int iconRes) {
                TextView T = tv(id);
                if (T == null) return;
                T.setText(label);
                T.setCompoundDrawablePadding(dp(6));
                if (iconRes != 0) {
                    T.setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0);
                }
                tintIcons(T);
            }
            void setOn(View b, boolean on, String offTag) {
                if (b == null) return;
                b.setBackgroundColor(Color.TRANSPARENT);
                b.setTag(on ? "gold" : offTag);
                style(b);
            }

            /** ثيم المحادثة الحالي → Tk (يقرؤه رسم الفقاعات والخلفية والشريط الزجاجي). */
            void syncChatTheme() { Tk.setChatTheme(chatTheme, dark); }

            /** مؤشرات الشرائح: ذهبية بحسب الوضع (accent-color: var(--babylon-gold)) */
            void tintSeek(String id) {
                View sv = v(id);
                if (!(sv instanceof SeekBar)) return;
                SeekBar sb = (SeekBar) sv;
                if (Build.VERSION.SDK_INT >= 21) {
                    sb.setProgressTintList(android.content.res.ColorStateList.valueOf(cGold()));
                    sb.setThumbTintList(android.content.res.ColorStateList.valueOf(cGold()));
                    sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(dark ? 0x55FFFFFF : 0x33000000));
                }
            }

            /** بطاقة «نوع الخط» أسفل المظهر والمحادثات: عادي / عريض / نسخ عربي / أميري / آلة كاتبة؛ الاختيار يغيّر خط التطبيق كله. */
            void buildFontStrip() {
                View sv = v("fontStrip");
                if (!(sv instanceof LinearLayout)) return;
                LinearLayout s = (LinearLayout) sv;
                s.removeAllViews();
                String cur = FontManager.current(act);
                for (int i = 0; i < FontManager.IDS.length; i++) {
                    final String id = FontManager.IDS[i];
                    boolean on = id.equals(cur);
                    LinearLayout chip = new LinearLayout(act);
                    chip.setTag("keepfont");
                    chip.setOrientation(LinearLayout.VERTICAL);
                    chip.setGravity(Gravity.CENTER);
                    chip.setPadding(dp(6), dp(10), dp(6), dp(10));
                    int base = cSf() | 0xFF000000;
                    chip.setBackground(shape(on ? androidx_blend(base, cGold(), 0.15f) : base, 14, on ? cGold() : cBorder()));
                    chip.setClickable(true);
                    chip.setOnClickListener(x -> {
                        FontManager.set(act, id);
                        dropSessions();
                        buildFontStrip();
                    });
                    TextView sample = new TextView(act);
                    sample.setText("أبجد Aa");
                    sample.setTextSize(id.startsWith("ar_") ? 15.5f : 17f);   // الخطوط العربية المرفقة أطول ارتفاعاً فتُصغَّر قليلاً
                    sample.setTypeface(FontManager.preview(id));
                    sample.setSingleLine(true);
                    sample.setTextColor(on ? cGold() : cText());
                    sample.setGravity(Gravity.CENTER);
                    sample.setIncludeFontPadding(false);
                    chip.addView(sample, new LinearLayout.LayoutParams(-2, dp(30)));   // ارتفاع ثابت: كل المربعات بنفس الحجم مهما كان ارتفاع الخط
                    TextView lab = new TextView(act);
                    lab.setText(FontManager.LABELS[i]);
                    lab.setTextSize(11.5f);
                    lab.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    lab.setTextColor(on ? cGold() : cMuted());
                    lab.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
                    ll.topMargin = dp(6);
                    chip.addView(lab, ll);
                    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(88), -2);
                    cl.setMarginEnd(dp(8));
                    s.addView(chip, cl);
                }
                FontManager.applyNow(act);
            }

            void applyTheme() {
                dropSessions();
                syncChatTheme();
                style(v("root"));
                if (searchPage != null) searchPage.applyTheme();
                try { csTheme(); } catch (Throwable ignored) { }   // لوحة البحث داخل المحادثة تتبع الثيم
                View pvBox = v("pvBox");
                if (pvBox instanceof FrameLayout) {
                    if (chatPreview == null) chatPreview = new ChatPreview(act, (FrameLayout) pvBox);
                    chatPreview.apply(chatTheme, dark, fontSp, radius);
                }
                try { applyCover(true, coverId); applyCover(false, otherCoverId); } catch (Throwable ignored) { }   // الغلاف يتبع ألوان الثيم في الطورين
                tintSeek("fontRange"); tintSeek("radiusRange");
                TextView themeDesc = tv("themeDescription");
                if (themeDesc != null) {
                    themeDesc.setText(dark ? "الوضع الليلي مفعّل" : "الوضع النهاري مفعّل");
                }
                setLabel("settingsThemeToggle", dark ? "نهاري" : "ليلي", icon(dark ? "ic_sun" : "ic_moon", 16));
                try { buildThemeStrip(); } catch (Throwable ignored) { }
                try { buildFontStrip(); } catch (Throwable ignored) { }
                try { setNav(curPage); } catch (Throwable ignored) { }
                try { buildStories(); buildChats(); } catch (Throwable ignored) { }
                polishProfile();
                try { syncBars(); } catch (Throwable ignored) { }
                try { renderPinnedBar(); } catch (Throwable ignored) { }   // وعند تبديل نهاري/ليلي
                try { if (vpBar != null && vpShown && vpMode.length() > 0) vpStyle(vpMode); } catch (Throwable ignored) { }   // شريط الصوتية الجاري يتبع الثيم فوراً
            }

            int tabIndex(String p) {
                return p.equals("settingsView") ? 0 : p.equals("homeView") ? 1 : p.equals("profileView") ? 2 : -1;   // الترتيب البصري الجديد يساراً→يميناً: الملف الشخصي | المحادثات | الإعدادات (يزداد الفهرس نحو اليسار)
            }

            boolean isProfilePage(String p) {
                return "profileView".equals(p) || "otherUserProfileView".equals(p);
            }

            /** صفحات لا يظهر فيها شريط الصوتية العائم: أقسام الإعدادات الداخلية وتعديل المعلومات الشخصية (صفحة الإعدادات الرئيسية تعرضه؛ التشغيل يستمر في الخلفية). */
            boolean vpHiddenPage(String p) {
                return "privacySettingsView".equals(p) || "notificationSettingsView".equals(p)
                        || "chatSettingsView".equals(p) || "editProfileView".equals(p) || "sessionsView".equals(p) || "devView".equals(p);
            }

            boolean chatOpen() {
                View chat = v("chatView");
                boolean vis = chat != null && chat.getVisibility() == View.VISIBLE;
                return wide ? (vis && !currentChatId.isEmpty()) : vis;   // الشاشة العريضة: لوحة المحادثة ظاهرة دائماً، «مفتوحة» فقط إن اختيرت محادثة
            }

            // ---- الشاشة العريضة (عرض ≥ 711dp: آيباد/قابل للطي): قسمان — المحادثات في جهة والمحادثة المفتوحة في الجهة الأخرى ----
            boolean wide = false;
            View widePh = null, wideDiv = null;
            boolean isWideNow() { try { return getResources().getConfiguration().screenWidthDp >= 711; } catch (Throwable t) { return false; } }
            void wideShowPh(boolean on) { if (widePh != null) widePh.setVisibility(on ? View.VISIBLE : View.GONE); }
            void applyWide() {
                try {
                    View rootV = v("root"), mp = v("mainPage"), cv = v("chatView");
                    if (!(rootV instanceof FrameLayout) || mp == null || !(cv instanceof FrameLayout)) return;
                    FrameLayout rf = (FrameLayout) rootV, cf = (FrameLayout) cv;
                    final float d = getResources().getDisplayMetrics().density;
                    if (isWideNow()) {
                        int total = getResources().getDisplayMetrics().widthPixels;
                        int listW = Math.round(Math.max(340 * d, Math.min(420 * d, total * 0.38f)));
                        int line = Math.max(1, Math.round(d));
                        wide = true;
                        mp.setLayoutParams(new FrameLayout.LayoutParams(listW, -1, Gravity.LEFT | Gravity.TOP));
                        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -1, Gravity.LEFT | Gravity.TOP); clp.leftMargin = listW + line;
                        cv.setLayoutParams(clp);
                        if (wideDiv == null) { wideDiv = new View(act); rf.addView(wideDiv); }
                        wideDiv.setBackgroundColor(dark ? 0x33FFFFFF : 0x1F0F172A);
                        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(line, -1, Gravity.LEFT | Gravity.TOP); dlp.leftMargin = listW;
                        wideDiv.setLayoutParams(dlp); wideDiv.setVisibility(View.VISIBLE);
                        if (widePh == null) {
                            FrameLayout ph = new FrameLayout(act); ph.setClickable(true);
                            TextView ht = new TextView(act); ht.setText("اختر محادثة للبدء"); ht.setTextSize(16); ht.setGravity(Gravity.CENTER);
                            ph.addView(ht, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)); ph.setTag(ht);
                            widePh = ph; cf.addView(ph, new FrameLayout.LayoutParams(-1, -1));
                        }
                        widePh.setBackgroundColor(cBg()); ((TextView) widePh.getTag()).setTextColor(Tk.crMuted(cMuted()));
                        cv.setVisibility(View.VISIBLE);
                        wideShowPh(currentChatId.isEmpty());
                    } else {
                        boolean was = wide; wide = false;
                        mp.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
                        cv.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
                        if (wideDiv != null) wideDiv.setVisibility(View.GONE);
                        wideShowPh(false);
                        if (was && currentChatId.isEmpty()) cv.setVisibility(View.GONE);
                    }
                    rf.requestLayout(); syncBars();
                } catch (Throwable ignored) { }
            }

            /**
             * صفحتا الملف الشخصي تبدآن من أعلى الشاشة فعلاً (بلا padding علوي): الغلاف/الصورة تظهر خلف
             * شريط الحالة الشفاف مثل الـ HTML. باقي الصفحات تبقى تحت شريط الحالة كما كانت.
             */
            void applyInsets() {
                View r = v("root");
                if (r == null) return;
                boolean chat = chatOpen();
                // المحادثة مثل الـ HTML: تبدأ من أعلى الشاشة فعلاً (الطبقة الزجاجية للرأس خلف شريط الإشعارات والرسائل تمرّ من خلفها)
                boolean edge = chat || isProfilePage(curPage);
                // داخل المحادثة (بلا لوحة مفاتيح) لا نحجز مساحة الإيماءات في الجذر: الطبقة الزجاجية للمدخل تمتد خلف شريط الإيماءات الشفاف
                boolean kbUp = padBottom - navBottom > dp(100);
                View bnav = v("bottomNav");
                boolean navOn = !chat && !kbUp && bnav != null && bnav.getVisibility() == View.VISIBLE;
                r.setPadding(0, edge ? 0 : sbTop, 0, ((chat && !kbUp) || navOn) ? 0 : padBottom);
                bars.setGlassBottom(navOn);
                navGlassSync();
                // الصفحة الرئيسية تبقى ظاهرة خلف حركة دخول/خروج المحادثة: نُبقي لها إزاحة شريط النظام بنفسها
                // حتى لا تصعد تحت شريط الحالة ولا تنزل تحت أزرار التنقل أثناء الحركة.
                View mp = v("mainPage");
                if (mp != null) {
                    if (chat) mp.setPadding(0, isProfilePage(curPage) ? 0 : sbTop, 0, (bnav != null && bnav.getVisibility() == View.VISIBLE) ? 0 : padBottom);   // نفس حشوة الصفحة الرئيسية: لا إزاحة خلف المحادثة
                    else mp.setPadding(0, 0, 0, 0);
                }
                if (chat) applyChatInsets();
            }

            /** صفحة تعديل الملف: يبقى الحقل المحرَّر (النبذة خصوصاً) فوق لوحة المفاتيح وشريط الإيموجي/الاقتراحات ولا يُغطّى بهما. */
            boolean editKbWired;
            void keepEditVisible() {
                View ep = v("editProfileView");
                if (ep == null || ep.getVisibility() != View.VISIBLE) return;
                View fo = act.getCurrentFocus();
                if (!(fo instanceof EditText)) return;
                final EditText e = (EditText) fo;
                e.postDelayed(() -> {
                    try { e.requestRectangleOnScreen(new android.graphics.Rect(0, 0, e.getWidth(), e.getHeight() + dp(56)), false); }
                    catch (Throwable ignored) { }
                }, 120);
            }

            void wireEditKeyboard() {
                if (editKbWired) return;
                editKbWired = true;
                for (String id : new String[]{"modalNameInput", "modalUsernameInput", "modalBioInput"}) {
                    EditText e = et(id);
                    if (e == null) continue;
                    e.setOnFocusChangeListener((vw, hasF) -> { if (hasF) { keepEditVisible(); vw.postDelayed(this::keepEditVisible, 350); } });
                    e.addTextChangedListener(new android.text.TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
                        @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
                        @Override public void afterTextChanged(android.text.Editable ed) { keepEditVisible(); }
                    });
                }
            }

            /**
             * شريط التنقل الزجاجي: الصفحة تمتد خلفه حتى أسفل الشاشة (تحت شريط الإيماءات)، والطبقة الزجاجية (NavBarBg)
             * تبدأ من منتصف الكبسولة. نُبقي مساحة كافية في آخر المحتوى وأزرار الصفحة حتى لا يُغطّى بالشريط.
             */
            void navGlassSync() {
                try {
                    View bn = v("bottomNav");
                    if (!(bn instanceof LinearLayout)) return;
                    boolean on = bn.getVisibility() == View.VISIBLE;   // يبقى ثابتاً أثناء فتح المحادثة: تغيّر الهندسة كان يُظهر شريطاً زجاجياً منزاحاً خلف الكبسولة
                    int extra = on ? navBottom : 0;
                    int h = dp(66) + extra;   // 7 أعلى + 54 الصف + 5 أسفل + شريط الإيماءات
                    boolean changed = NavBarBg.EXTRA_BOTTOM != extra;
                    NavBarBg.EXTRA_BOTTOM = extra;
                    // الطبقة الزجاجية خلف الكبسولة تتبع خلفية الصفحة الظاهرة: لون الرسمة في المحادثات، ولون الصفحة في غيرها
                    if (bn.getBackground() instanceof NavBarBg)
                        ((NavBarBg) bn.getBackground()).setHome(false, Tk.pageBg(dark));
                    if (bn.getPaddingBottom() != dp(5) + extra) bn.setPadding(bn.getPaddingLeft(), bn.getPaddingTop(), bn.getPaddingRight(), dp(5) + extra);
                    if (changed && bn.getBackground() instanceof NavBarBg) ((NavBarBg) bn.getBackground()).refresh();
                    int ov = on ? h : 0;   // مقدار تداخل الشريط فوق الصفحة (الصفحة تمتد خلفه)
                    if (bn.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bn.getLayoutParams();
                        if (lp.topMargin != -ov) { lp.topMargin = -ov; bn.setLayoutParams(lp); }
                    }
                    if (vpBar != null && vpBar.getParent() == v("mainPage") && vpBar.getLayoutParams() instanceof LinearLayout.LayoutParams && "bottom".equals(vpMode)) {
                        LinearLayout.LayoutParams vl = (LinearLayout.LayoutParams) vpBar.getLayoutParams();
                        int want = ov + dp(7);   // 7dp فوق أعلى شريط التنقل (أقرب بـ3dp)
                        if (vl.bottomMargin != want) { vl.bottomMargin = want; vpBar.setLayoutParams(vl); }
                    }
                    View cl = v("chatList");
                    if (cl != null && cl.getPaddingBottom() != dp(88) + ov) cl.setPadding(cl.getPaddingLeft(), cl.getPaddingTop(), cl.getPaddingRight(), dp(88) + ov);
                    View fab = v("newGroupFab");
                    if (fab != null && fab.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                        FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) fab.getLayoutParams();
                        boolean vpBottom = vpBar != null && vpBar.getParent() == v("mainPage") && "bottom".equals(vpMode);   // الصفحة تنتهي أصلاً فوق الشريط الصوتي: لا نضيف تداخل شريط التنقل مرة ثانية
                        int fabBottom = dp(16) + (vpBottom ? 0 : ov);
                        if (fl.bottomMargin != fabBottom) { fl.bottomMargin = fabBottom; fab.setLayoutParams(fl); }
                    }
                    View sv = v("settingsView"), pv = v("profileView");
                    if (sv instanceof ViewGroup && ((ViewGroup) sv).getChildCount() > 0) {
                        View in = ((ViewGroup) sv).getChildAt(0);
                        if (in.getPaddingBottom() != dp(32) + ov) in.setPadding(in.getPaddingLeft(), in.getPaddingTop(), in.getPaddingRight(), dp(32) + ov);
                    }
                    if (pv instanceof ViewGroup && ((ViewGroup) pv).getChildCount() > 0) {
                        View in = ((ViewGroup) pv).getChildAt(0);
                        if (in.getPaddingBottom() != dp(24) + ov) in.setPadding(in.getPaddingLeft(), in.getPaddingTop(), in.getPaddingRight(), dp(24) + ov);
                    }
                } catch (Throwable ignored) { }
            }

            /** حواف المحادثة: الرأس ينزل بقدر شريط الإشعارات (+4dp) ، والمدخل يترك مسافة سفلية كما في .chat-input-container. */
            void applyChatInsets() {
                View tb = v("chatTopBar"), bb = v("chatBottomBar");
                View csPanel = v("chatSearchPanel");
                boolean csOpen = csPanel != null && csPanel.getVisibility() == View.VISIBLE;   // أثناء البحث: لا فراغ بين شريط الإشعارات واللوحة
                if (tb != null) tb.setPadding(0, sbTop + (csOpen ? 0 : dp(4)), 0, 0);
                if (bb != null) {
                    // HTML: padding-bottom = max(6px, مساحة الإيماءات) ، و4px أثناء ظهور لوحة المفاتيح.
                    // مساحة الإيماءات هنا مأخوذة أصلاً من padding الجذر، فنكمّل الفرق فقط.
                    boolean kb = padBottom - navBottom > dp(100);
                    if (blkBanner != null) {
                        // لافتة الحظر: تمتد هي نفسها إلى شريط الإيماءات (نفس اللون) بدل أن يظهر الزجاج تحتها
                        bb.setPadding(0, 0, 0, 0);
                        blkBanner.setPadding(dp(16), dp(18), dp(16), dp(16) + (kb ? 0 : navBottom));
                    } else
                    bb.setPadding(0, 0, 0, kb ? dp(4) : Math.max(dp(6), navBottom));   // الزجاج يمتد خلف شريط الإيماءات والمدخل فوقه
                }
                syncChatPadding();
            }

            boolean nearBottom(ScrollView sv) {
                View c = sv.getChildAt(0);
                if (c == null) return true;
                return (c.getBottom() + sv.getPaddingBottom()) - (sv.getScrollY() + sv.getHeight()) < dp(160);
            }

            /**
             * الرسائل تمتد خلف الرأس والمدخل الزجاجيين، وتترك مسافة بقدر ارتفاعهما
             * (HTML: padding-top = ارتفاع الرأس + 8 ، padding-bottom = ارتفاع المدخل + 10؛ و messagesArea فيه 10dp أصلاً).
             */
            void syncChatPadding() {
                View ms = v("messagesScroll"), tb = v("chatTopBar"), bb = v("chatBottomBar");
                if (!(ms instanceof ScrollView) || tb == null || bb == null) return;
                if (tb.getHeight() <= 0 && bb.getHeight() <= 0) return;
                int top = Math.max(0, tb.getHeight() - dp(2));
                int bot = Math.max(0, bb.getHeight());
                if (ms.getPaddingTop() == top && ms.getPaddingBottom() == bot) return;
                ScrollView sv = (ScrollView) ms;
                boolean near = nearBottom(sv);
                int dTop = top - ms.getPaddingTop(), dBot = bot - ms.getPaddingBottom();
                ms.setPadding(0, top, 0, bot);
                if ((dTop != 0 || dBot != 0) && ms.getWidth() > 0 && ms.getHeight() > 0) {   // حدّث مدى التمرير فوراً كي لا يُقصّ التعويض فيقفز المحتوى
                    ms.measure(View.MeasureSpec.makeMeasureSpec(ms.getWidth(), View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(ms.getHeight(), View.MeasureSpec.EXACTLY));
                    ms.layout(ms.getLeft(), ms.getTop(), ms.getRight(), ms.getBottom());
                }
                // تغيّر ارتفاع الرأس (ظهور/اختفاء شريط الصوتية): ثبّت الرسائل في مكانها بتعويض التمرير فوراً بلا قفزة
                if (dTop != 0) sv.scrollBy(0, dTop);
                if (near && dBot != 0) {
                    // التثبيت أسفل الرسائل فوراً في نفس الإطار؛ fullScroll يحرّك التمرير بأنيميشن (~250ms) فيظهر اهتزاز خفيف عند إغلاق الكيبورد
                    View c = sv.getChildAt(0);
                    if (c != null) sv.scrollTo(0, Math.max(0, c.getHeight() + sv.getPaddingTop() + sv.getPaddingBottom() - sv.getHeight()));
                }
            }

            void setupChatGlass() {
                View.OnLayoutChangeListener l = (vw, a, b, c, d, oa, ob, oc, od) -> {
                    if ((d - b) != (od - ob)) {
                        // قبل الرسم مباشرة (في نفس الإطار) بدل post: لا يظهر إطار وسيط تهتز فيه الرسائل
                        final android.view.ViewTreeObserver vto = vw.getViewTreeObserver();
                        if (!vto.isAlive()) { vw.post(() -> syncChatPadding()); return; }
                        vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                            @Override public boolean onPreDraw() {
                                android.view.ViewTreeObserver o = vw.getViewTreeObserver();
                                if (o.isAlive()) o.removeOnPreDrawListener(this);
                                syncChatPadding();
                                return true;
                            }
                        });
                    }
                };
                View tb = v("chatTopBar"), bb = v("chatBottomBar");
                if (tb != null) tb.addOnLayoutChangeListener(l);
                if (bb != null) bb.addOnLayoutChangeListener(l);
                // ظهور لوحة المفاتيح يصغّر منطقة الرسائل: إن كنتَ قرب آخر الرسائل تبقى ظاهرة فوق اللوحة، وإن كنتَ بعيداً لا يتغير موضعك
                final View msK = v("messagesScroll");
                if (msK instanceof ScrollView) {
                    msK.addOnLayoutChangeListener((vw, l2, t2, r2, b2, ol2, ot2, or2, ob2) -> {
                        int newH = b2 - t2, oldH = ob2 - ot2;
                        if (oldH <= 0 || newH >= oldH) return;       // نهتم بالتصغير فقط (فتح الكيبورد)
                        ScrollView sv = (ScrollView) msK;
                        View c = sv.getChildAt(0);
                        if (c == null) return;
                        boolean wasNear = (c.getBottom() + sv.getPaddingBottom()) - (sv.getScrollY() + oldH) < dp(160);
                        if (wasNear) scrollDown();
                    });
                }
            }

            void syncBars() {
                try {
                    boolean inChat = chatOpen();
                    applyInsets();
                    int top, bottom;
                    if (inChat) {
                        View csp = v("chatSearchPanel");
                        if (csp != null && csp.getVisibility() == View.VISIBLE) { bars.syncChatSearch(csPanelBg()); return; }   // شريط الإشعارات يمتد بلون شريط البحث
                        bars.syncChat(blkBanner != null ? cSf() : (ChatWallpaper.has(act) ? ChatWallpaper.barColor(act, dark) : Tk.chatSurface(dark))); return;
                    }   // HTML: شريط الحالة شفاف (الزجاج خلفه) + شريط الإيماءات بلون خلفية المحادثة الصلب
                    else {
                        top = cBg();
                        boolean nav = v("bottomNav") != null && v("bottomNav").getVisibility() == View.VISIBLE;
                        bottom = cBg();   // الشريط عائم: منطقة الإيماءات بلون خلفية الصفحة
                        // صفحة البحث: خلفية --sr-bg وشريط الحالة بلون بداية تدرّج الهيدر (مثل الـ HTML)
                        boolean srch = "searchView".equals(curPage);
                        View rt = v("root");
                        boolean homePg = false;   // المحادثات بنفس خلفية الإعدادات (لون الصفحة المعتاد)
                        if (rt != null) {
                            if (homePg) {   // المحادثات: الرسمة البابلية تمتد خلف شريط الحالة أيضاً (متصلة بالهيدر والصفحة)
                                Drawable cb = rt.getBackground();
                                if (!(cb instanceof HomeBg) || ((HomeBg) cb).isDark() != dark)
                                    rt.setBackground(new HomeBg(act, dark, act.getResources().getDisplayMetrics().density));
                            } else rt.setBackgroundColor(srch ? SearchPage.bg(dark) : cBg());
                        }
                        View mpg = v("mainPage");   // في المحادثات تُترك الصفحة شفافة ليظهر الجذر (الرسمة الثابتة)، وفي غيرها لونها المعتاد
                        if (mpg != null) { if (homePg) mpg.setBackground(null); else mpg.setBackgroundColor(cBg()); }
                        if (srch) { top = SearchPage.topColor(dark); bottom = SearchPage.bg(dark); }
                        // تعديل البيانات الشخصية (نهاري): شريط الإشعارات بنفس بياض ترويسة الصفحة (.edit-profile-header)
                        if (("editProfileView".equals(curPage) || "chatSettingsView".equals(curPage) || "notificationSettingsView".equals(curPage) || "privacySettingsView".equals(curPage) || "sessionsView".equals(curPage) || "devView".equals(curPage)) && !dark) top = 0xFFFFFFFF;
                    }
                    if (false) bars.syncHome(dark, Tk.homeGlass(dark));   // شريط حالة شفاف فوق الرسمة، أيقوناته حسب الثيم
                    else if (!inChat && isProfilePage(curPage)) bars.syncProfile(bottom);   // شريط حالة شفاف + أيقونات بيضاء
                    else bars.sync(top, bottom);
                } catch (Throwable ignored) { }
            }

            boolean homeAnimOn = false;   // أنيميشن ظهور صفحة المحادثات جارٍ

            /** يُنهي أنيميشن ظهور المحادثات فوراً (الهيدر + الصفحة + الزر معاً) ويثبّت حالتها النهائية. */
            void endHomeEntry() {
                if (!homeAnimOn) return;
                homeAnimOn = false;
                java.util.ArrayList<String> ids = new java.util.ArrayList<>(java.util.Arrays.asList(pages));
                ids.add("mainHeader"); ids.add("newGroupFab");
                for (String id : ids) {
                    View x = v(id);
                    if (x == null) continue;
                    x.animate().cancel();
                    x.setAlpha(1f); x.setTranslationY(0f); x.setScaleX(1f); x.setScaleY(1f);
                }
            }

            // ---- الانتقال إلى المحادثات: الصفحة تظهر فوراً بأول صفوف فقط (قياس/تخطيط خفيف)، والباقي يُعاد في لحظات بعد بدء الحركة
            final java.util.ArrayList<View> trimmedRows = new java.util.ArrayList<>();
            static final int CHAT_ROWS_FIRST = 10;

            void trimChatList() {
                restoreChatList();
                View cl0 = v("chatList");
                if (!(cl0 instanceof ViewGroup)) return;
                ViewGroup cl = (ViewGroup) cl0;
                for (int i = CHAT_ROWS_FIRST; i < cl.getChildCount(); i++) {   // ما تحت الشاشة: لا يراه أحد أثناء الانتقال
                    View c = cl.getChildAt(i);
                    if (c.getVisibility() == View.VISIBLE) { c.setVisibility(View.GONE); trimmedRows.add(c); }
                }
            }

            void restoreChatList() {
                if (trimmedRows.isEmpty()) return;
                for (View c : trimmedRows) if (c.getParent() != null && c.getVisibility() == View.GONE) c.setVisibility(View.VISIBLE);
                trimmedRows.clear();
            }

            // ---- إبقاء صفحة المحادثات حيّة في الخلفية: حجمها يُثبَّت عند مغادرتها فلا يُعاد قياسها/تخطيطها
            // عندما يتغيّر حجم منطقة الصفحات (إخفاء الهيدر وشريط التنقل، حشوة شريط الحالة في الملف الشخصي...)،
            // ويُحرَّر التثبيت عند العودة بعد أن يرجع الهيدر فيتطابق الحجم تماماً.
            boolean homeFrozen = false;

            void freezeHome() {
                try {
                    if (homeFrozen) return;
                    View hv = v("homeView");
                    if (hv == null || hv.getVisibility() != View.VISIBLE) return;
                    int h = hv.getHeight();
                    ViewGroup.LayoutParams lp = hv.getLayoutParams();
                    if (h <= 0 || lp == null || lp.height == h) return;
                    lp.height = h;
                    hv.setLayoutParams(lp);
                    homeFrozen = true;
                } catch (Throwable ignored) { }
            }

            void unfreezeHome() {
                if (!homeFrozen) return;
                homeFrozen = false;
                try {
                    View hv = v("homeView");
                    ViewGroup.LayoutParams lp = hv != null ? hv.getLayoutParams() : null;
                    if (lp != null && lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                        lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                        hv.setLayoutParams(lp);
                    }
                } catch (Throwable ignored) { }
            }

            void show(String p) {
                final String from = curPage;
                restoreChatList();
                endHomeEntry();
                if ("homeView".equals(from) && !"homeView".equals(p)) freezeHome();   // المحادثات تبقى بحجمها وحالتها كما هي
                BabylonFx.cancelTabSlide();   // تبديل سريع بين التبويبات: لا يبقى انتقال سابق يُظهر صفحته فوق الحالية
                for (String pg0 : pages) { View pv0 = v(pg0); if (pv0 != null && (pv0.getTranslationX() != 0f)) { pv0.animate().cancel(); pv0.setTranslationX(0f); pv0.setAlpha(1f); } }
                for (String pg1 : pages) { View pv1 = v(pg1); if (pv1 != null && pv1.getTranslationY() != 0f) pv1.setTranslationY(0f); }
                for (String pg2 : pages) { View pv2 = v(pg2); if (pv2 != null && pv2.getAlpha() != 1f) { pv2.animate().cancel(); pv2.setAlpha(1f); } }
                for (String pg3 : pages) { View pv3 = v(pg3); if (pv3 != null && (pv3.getScaleX() != 1f || pv3.getScaleY() != 1f)) { pv3.animate().cancel(); pv3.setScaleX(1f); pv3.setScaleY(1f); pv3.setAlpha(1f); } }
                final int tabGen0 = BabylonFx.tabGenNow();
                // أعلى منطقة الصفحات قبل التبديل: (شريط الحالة إن لم تكن صفحة ملف شخصي) + (الهيدر إن كان ظاهراً)
                final boolean hdrOld = v("mainHeader") != null && v("mainHeader").getVisibility() == View.VISIBLE;
                final int topOld = (isProfilePage(curPage) ? 0 : sbTop) + (hdrOld ? dp(62) : 0);
                prevPage = curPage; curPage = p;
                if ("sessionsView".equals(p)) loadSessions();
                if ("settingsView".equals(p)) syncDevVisibility();
                if ("devView".equals(p)) buildDevPanel(); else stopBroadcastLog();
                if ("notificationSettingsView".equals(p)) refreshNotifStatus();   // حالة إذن إشعارات الهاتف في صفحة الإشعارات
                if (stories != null && !p.equals("homeView")) stories.collapseNow();   // الانتقال لصفحة/قسم آخر يطوي القصص
                if (heroMe != null && !p.equals("profileView")) heroMe.reset();
                if (heroOther != null && !p.equals("otherUserProfileView")) heroOther.reset();
                int fi = tabIndex(from), ti = tabIndex(p);
                final boolean slide = fi >= 0 && ti >= 0 && fi != ti && v(from) != null && v(p) != null
                        && v(from).getVisibility() == View.VISIBLE;
                if (!slide) applyInsets();   // في انتقال التبويبات تُؤجَّل تغييرات الهيدر/شريط الحالة إلى ما بعد تلاشي الصفحة الخارجة (لئلا ينكشف الحقل الأبيض مبكراً)
                for (String page : pages) {
                    if (slide && (page.equals(from) || page.equals(p))) continue;
                    vis(page, page.equals(p));
                }
                boolean home = p.equals("homeView");
                boolean hdrWas = v("mainHeader") != null && v("mainHeader").getVisibility() == View.VISIBLE;
                if (chatSelMode && !home) exitChatSel(false);
                if (!slide) { vis("mainHeader", home && !chatSelMode); vis("newGroupFab", home); if (home) unfreezeHome(); }
                vis("bottomNav", home || p.equals("settingsView") || p.equals("profileView"));
                setNav(p);
                hideKb();
                final View to = v(p);
                if (slide) {
                    // انتقال موحّد بين المحادثات / الإعدادات / الملف الشخصي (نفس أسلوب دخول قسم المظهر):
                    // 1) الصفحة الخارجة تتلاشى أولاً (20ms) وتُخفى  2) ثم تدخل الصفحة الجديدة (صعود + تكبير خفيف + تتابع عناصرها).
                    // الخروج والدخول متتاليان لا متزامنان، فلا تظهر صفحتان معاً ولا تتداخل الحركتان؛ وكل إنهاء مؤجَّل محمي برقم الجيل.
                    final View fv = v(from);
                    final int topNew = (isProfilePage(p) ? 0 : sbTop) + ((home && !chatSelMode) ? dp(62) : 0);
                    final boolean toChats = home && !chatSelMode;
                    final int gen = tabGen0;
                    final long outMs = 50L;   // الذهاب إلى المحادثات: خروج الصفحة الخارجة أسرع بالضعف   // 1) انزلاق جانبي سريع للصفحة الخارجة ثم اختفاؤها
                    final float slideDx = act.getResources().getDisplayMetrics().widthPixels * 0.2f;
                    final float exitDx = (ti > fi ? 1f : -1f) * slideDx;   // الخروج في اتجاه، والدخول من الاتجاه المعاكس
                    final View hdr = toChats ? v("mainHeader") : null;
                    final View fab = toChats ? v("newGroupFab") : null;
                    // الخروج من المحادثات: الهيدر وزر المجموعة يخرجان مع الصفحة معاً (نفس الزمن والحركة) لا منفردَين
                    final View hdrOut = "homeView".equals(from) ? v("mainHeader") : null;
                    final View fabOut = "homeView".equals(from) ? v("newGroupFab") : null;
                    for (View ov : new View[]{hdrOut, fabOut}) {
                        if (ov == null || ov.getVisibility() != View.VISIBLE) continue;
                        ov.animate().cancel();
                        ov.animate().alpha(0f).translationX(exitDx).setDuration(outMs).setInterpolator(new android.view.animation.AccelerateInterpolator()).start();
                    }
                    fv.animate().cancel();
                    fv.setAlpha(1f);
                    fv.setTranslationY(0f);   // التخطيط لا يتغيّر أثناء التلاشي، فتبقى الصفحة الخارجة في مكانها بلا حاجة لتعويض
                    // الصفحة الجديدة والهيدر والزر يبقون مخفيّين (شفافية 0) طوال تلاشي الصفحة الخارجة، ولا يبدأ أي منهم إلا بعد انتهائه
                    to.animate().cancel();
                    to.setVisibility(View.VISIBLE);
                    to.setAlpha(0f);
                    homeAnimOn = true;
                    fv.animate().alpha(0f).translationX(exitDx).setDuration(outMs).setInterpolator(new android.view.animation.AccelerateInterpolator())
                            .withEndAction(() -> {
                                if (gen != BabylonFx.tabGenNow()) return;   // حلّ مكانه تبديل أحدث
                                if (fv.getVisibility() == View.VISIBLE) {
                                    fv.setVisibility("homeView".equals(from) ? View.INVISIBLE : View.GONE); fv.setAlpha(1f); fv.setTranslationY(0f); fv.setTranslationX(0f);
                                }
                                // 2) الآن فقط (بعد اختفاء الصفحة الخارجة تماماً) يُطبَّق تغيّر الهيدر/شريط الحالة (ظهور الحقل الأبيض) ثم تدخل الصفحة الجديدة
                                vis("mainHeader", toChats); vis("newGroupFab", home);
                                if (home) unfreezeHome();   // الهيدر عاد فتطابق الحجم المثبَّت: لا إعادة قياس
                                for (View ov2 : new View[]{hdrOut, fabOut}) { if (ov2 != null) { ov2.animate().cancel(); ov2.setAlpha(1f); ov2.setTranslationX(0f); } }   // بعد إخفائهما: إعادة الضبط
                                syncBars(); vpPlace();
                                // صفحة المحادثات: كل تفاصيلها (الهيدر + القصص + الصفوف + الزر) تدخل دفعة واحدة كوحدة واحدة بنفس الحركة والمدة،
                                // بلا تتابع عناصر (staggerDown) فلا تظهر على أجزاء، ويُتجنَّب جمع/ترتيب العناصر على الخيط الرئيسي في لحظة التبديل.
                                final long pageMs = 170L;   // نفس زمن دخول/خروج صفحة الإعدادات (خروج 50ms، دخول 170ms)   // ودخول صفحة المحادثات أسرع بالضعف (كان 150ms)
                                // كل الصفحات (محادثات/إعدادات/ملف) بنفس المسار: الصفحة وحدها تدخل بـ tabIn (طبقة واحدة) ثم staggerDown لعناصرها.
                                // الهيدر وزر المجموعة (للمحادثات فقط) يظهران بتلاشٍ بسيط بلا طبقة hardware ولا إزاحة، فلا يزيدان حِمل الحركة.
                                for (View h2 : new View[]{hdr, fab}) {
                                    if (h2 == null) continue;
                                    h2.animate().cancel();
                                    h2.setTranslationX(0f); h2.setTranslationY(0f); h2.setScaleX(1f); h2.setScaleY(1f);
                                    if (toChats && h2.getVisibility() == View.VISIBLE) {
                                        h2.setAlpha(0f);
                                        h2.animate().alpha(1f).setStartDelay(0).setDuration(pageMs)
                                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                                    } else h2.setAlpha(1f);
                                }
                                BabylonFx.tabIn(to, -exitDx, pageMs);
                                // المحادثات تدخل كوحدة واحدة (طبقة واحدة): لا جمع ولا فرز ولا تحريك لكل صف وعنصر
                                if (!toChats) BabylonFx.staggerDown(to, 0L);
                                act.getWindow().getDecorView().postDelayed(() -> { if (homeAnimOn && gen == BabylonFx.tabGenNow()) endHomeEntry(); }, 600);
                            }).start();
                } else if (to != null) {
                    boolean secondary = ti < 0;
                    if (secondary) BabylonFx.viewIn(to);
                    if (!home) BabylonFx.stagger(to);   // المحادثات حيّة ومبنية: لا حركة تتابع على عناصرها
                    if (home && !chatSelMode) {   // الدخول للمحادثات من صفحة ثانوية: الهيدر والزر يظهران مع الصفحة لا قبلها
                        for (View hv : new View[]{v("mainHeader"), v("newGroupFab")}) {
                            if (hv != null && hv.getVisibility() == View.VISIBLE) BabylonFx.tabIn(hv, 0f, 170L);
                        }
                    }
                }
                // الهيدر يظهر بلا أنيميشن
                if (!slide) { syncBars(); vpPlace(); }   // في انتقال التبويبات يتم هذا بعد التلاشي (في withEndAction)
                // الشريط العائم يتبع الصفحة (أسفل فوق أزرار التنقل، أو أعلى الصفحة حيث لا أزرار)
                // شبكة أمان: مهما حصل للأنيميشن (إلغاء/سباق/إطار ضائع) تُثبَّت الصفحة الهدف وحدها بعد انتهاء المدة
                final String settleTarget = p;
                act.getWindow().getDecorView().postDelayed(() -> settleTabs(settleTarget), 650);
            }

            /** يفرض الحالة النهائية الصحيحة بعد التنقل: الصفحة الحالية وحدها ظاهرة بلا إزاحة/شفافية عالقة، والباقي مخفي. */
            void settleTabs(String target) {
                try {
                    if (target == null || !target.equals(curPage)) return;   // تبديل أحدث حلّ مكانه
                    restoreChatList();
                    for (String pg : pages) {
                        View pv = v(pg);
                        if (pv == null) continue;
                        boolean on = pg.equals(target);
                        if (pv.getVisibility() != (on ? View.VISIBLE : View.GONE)) vis(pg, on);
                        if (on) {
                            if (pv.getTranslationX() != 0f) pv.setTranslationX(0f);
                            if (pv.getTranslationY() != 0f) pv.setTranslationY(0f);
                            if (pv.getScaleX() != 1f || pv.getScaleY() != 1f) { pv.setScaleX(1f); pv.setScaleY(1f); }
                            if (pv.getAlpha() != 1f) pv.setAlpha(1f);
                        } else {
                            pv.setTranslationX(0f); pv.setTranslationY(0f);
                        }
                    }
                    boolean home = "homeView".equals(target);
                    if (home) unfreezeHome();
                    View hd = v("mainHeader");
                    if (hd != null && home && !chatSelMode && hd.getVisibility() == View.VISIBLE) {
                        if (hd.getAlpha() < 1f) hd.setAlpha(1f);
                        if (hd.getTranslationY() != 0f) hd.setTranslationY(0f);
                    }
                    setNav(target);
                    boolean wantHdr = home && !chatSelMode;
                    if (hd != null && (hd.getVisibility() == View.VISIBLE) != wantHdr) vis("mainHeader", wantHdr);   // شبكة أمان للتغيير المؤجَّل
                    vis("newGroupFab", home);
                    syncBars();
                } catch (Throwable ignored) { }
            }

            void setNav(String p) {
                String[] ids = {"navChats", "navSettings", "navProfile"};
                String a2 = p.equals("homeView") ? "navChats" : p.equals("settingsView") ? "navSettings" : p.equals("profileView") ? "navProfile" : "";
                for (String id : ids) {
                    boolean on = id.equals(a2);
                    TextView ic = tv(id + "Ic");
                    TextView tx = tv(id + "Tx");
                    int inactive = dark ? 0xFFE4C45B : 0xFFBF9334;   // نهاري: #BF9334 / ليلي #e4c45b (مطابق للمرجع)
                    int active = dark ? 0xFFFFFFFF : 0xFF9C6901;     // الليلي: أبيض عند التحديد (النص والرمز)؛ النهاري: #9C6901
                    if (ic != null) {
                        ic.setTag(null);
                        ic.setTextColor(on ? active : inactive);
                        ic.setBackground(null);   // التحديد صار كبسولة ذهبية خلف التبويب كله (انظر أدناه)
                        tintIcons(ic);
                    }
                    if (tx != null) {
                        tx.setTag(null);
                        tx.setTextSize(11);
                        tx.setTextColor(on ? active : inactive);
                    }
                    View vv = v(id);
                    if (vv != null) {
                        vv.setBackground(on ? new NavBarBg.Sel(dark, act.getResources().getDisplayMetrics().density, "navChats".equals(id), false) : null);
                        vv.setAlpha(1f);
                    }
                }
            }

            /** يطبّق بيانات المستخدم المحفوظة محلياً فوراً (بدون انتظار السيرفر). يرجع true إن وُجد خزن. */
            boolean applyMyProfileCache() {
                try {
                    org.json.JSONObject j = LocalDb.getMyProfile();
                    if (j == null || j.optString("name").isEmpty()) return false;
                    userName = j.optString("name");
                    userUsername = j.optString("username");
                    syncDevVisibility();
                    userBio = j.optString("bio");
                    userGov = j.optString("gov");
                    userEmail = j.optString("email");
                    userPhoto = j.optString("photo");
                    String cv = j.optString("cover");
                    String cvId = CoverThemes.has(cv) ? cv : CoverThemes.DEFAULT_ID;
                    sp.edit().putString("coverId", cvId).apply();
                    applyCover(true, cvId);
                    if (userName.isEmpty()) userName = "Mohammed";
                    if (userBio.isEmpty()) userBio = "الشارع مالتي منو كال ملك عام";
                    if (userGov.isEmpty()) userGov = "المثنى";
                    long created = j.optLong("createdAt", System.currentTimeMillis());
                    userJoin = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(new Date(created));
                    myStoryUntil = j.optLong("storyUntil", 0L);
                    try { refreshProfileRings(); } catch (Throwable ignored) { }
                    try { applyProfilePhoto(); } catch (Throwable ignored) { }
                    try { buildStories(); } catch (Throwable ignored) { }
                    try { fillProfile(); } catch (Throwable ignored) { }
                    return true;
                } catch (Throwable t) { return false; }
            }

            /** عند فتح التطبيق: الخزن المحلي أولاً؛ السيرفر فقط إن مضى أكثر من 10 دقائق (أو لا يوجد خزن). */
            void loadMyProfileSmart() {
                final boolean had = applyMyProfileCache();   // من الخزن المحلي فقط: فوري
                long age0 = Long.MAX_VALUE;
                try { org.json.JSONObject j = LocalDb.getMyProfile(); if (j != null) age0 = System.currentTimeMillis() - j.optLong("_t", 0L); } catch (Throwable ignore) { }
                final long age = age0;
                afterEntry(() -> {   // الجلب من Firebase بعد الدخول
                    if (had && age < 10 * 60 * 1000L) fetchMyProfile(com.google.firebase.firestore.Source.CACHE, true);
                    else fetchMyProfile(com.google.firebase.firestore.Source.DEFAULT, false);
                });
            }

            void loadMyProfile() { fetchMyProfile(com.google.firebase.firestore.Source.DEFAULT, false); }

            void fetchMyProfile(final com.google.firebase.firestore.Source src, final boolean fallbackServer) {
                db.collection("users").document(myUid).get(src)
                    .addOnSuccessListener(doc -> {
                        if (src == com.google.firebase.firestore.Source.CACHE && fallbackServer && !doc.exists()) {
                            fetchMyProfile(com.google.firebase.firestore.Source.DEFAULT, false);
                            return;
                        }
                        if (doc.exists()) {
                            userName = safe(doc.getString("name"));
                            userUsername = safe(doc.getString("username"));
                            syncDevVisibility();
                            userBio = safe(doc.getString("bio"));
                            userGov = safe(doc.getString("gov"));
                            userEmail = safe(doc.getString("email"));
                            userPhoto = safe(doc.getString("photo"));
                            String cv = doc.getString("cover");
                            String cvId = CoverThemes.has(cv) ? cv : CoverThemes.DEFAULT_ID;
                            sp.edit().putString("coverId", cvId).apply();
                            applyCover(true, cvId);
                            try { syncPrefsFromUser(doc); } catch (Throwable ignored) { }
                            try { syncChatStateFromUser(doc); } catch (Throwable ignored) { }
                            Long createdAt = doc.getLong("createdAt");

                            if (userName.isEmpty()) userName = "Mohammed";
                            try { buildStories(); } catch (Throwable ignored) { }   // حرف «قصتي» بعد وصول الاسم
                                    if (userBio.isEmpty()) userBio = "الشارع مالتي منو كال ملك عام";
                            if (userGov.isEmpty()) userGov = "المثنى";
                            if (createdAt == null) createdAt = System.currentTimeMillis();

                            userJoin = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(new Date(createdAt));
                            try { Long msu = doc.getLong("storyUntil"); myStoryUntil = msu != null ? msu : 0L; refreshProfileRings(); } catch (Throwable ignored) { }
                            try {
                                org.json.JSONObject cj = new org.json.JSONObject();
                                cj.put("name", userName); cj.put("username", userUsername); cj.put("bio", userBio);
                                cj.put("gov", userGov); cj.put("email", userEmail); cj.put("photo", userPhoto);
                                cj.put("cover", cvId); cj.put("createdAt", createdAt); cj.put("storyUntil", myStoryUntil);
                                LocalDb.putMyProfile(cj, src != com.google.firebase.firestore.Source.CACHE);
                            } catch (Throwable ignored) { }
                            try { applyProfilePhoto(); } catch (Throwable ignored) { }
                            try { buildStories(); } catch (Throwable ignored) { }
                            try { fillProfile(); } catch (Throwable ignored) { }
                        }
                    })
                    .addOnFailureListener(e -> {
                        if (src == com.google.firebase.firestore.Source.CACHE && fallbackServer)
                            fetchMyProfile(com.google.firebase.firestore.Source.DEFAULT, false);
                    });
            }
            String safe(String s) { return s != null ? s : ""; }

            /**
             * .pf-status : نقطة 8dp + هالة 3dp (rgba(74,222,128,.18)) + فراغ 7dp، النص 13sp.
             * متصل: #4ade80 للنقطة والنص؛ غير متصل: نقطة #5b6b7e والنص بلون الثانوي.
             */
            void setPfStatus(TextView t, boolean online, String text) {
                int dot = online ? 0xFF4ADE80 : 0xFF5B6B7E;
                GradientDrawable halo = new GradientDrawable();
                halo.setShape(GradientDrawable.OVAL);
                halo.setColor(online ? 0x2E4ADE80 : 0x00000000);
                GradientDrawable core = new GradientDrawable();
                core.setShape(GradientDrawable.OVAL);
                core.setColor(dot);
                android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{halo, core});
                ld.setLayerInset(1, dp(3), dp(3), dp(3), dp(3));
                ld.setBounds(0, 0, dp(14), dp(14));
                t.setText(text);
                t.setTextSize(13);
                t.setTextColor(online ? 0xFF4ADE80 : cMuted());
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setCompoundDrawablePadding(dp(4));    // 4dp + 3dp هالة = 7dp كما في الـ HTML
                t.setCompoundDrawables(null, null, ld, null);   // النقطة يمين النص والكلمة يسارها (RTL كما في الـ HTML)
            }

            void fillProfile() {
                String letter = userName.length() > 0 ? userName.substring(0, 1).toUpperCase() : "؟";
                TextView pAv = tv("pAvatarText");
                if (pAv != null) pAv.setText(letter);
                TextView pSt = tv("pHeaderStatus");
                if (pSt != null) setPfStatus(pSt, true, "متصل الآن");
                TextView sxAv = tv("sxAvatar");
                if (sxAv != null) sxAv.setText(letter);
                // شارة التوثيق الذهبية على ملفي أنا أيضاً (كانت تظهر عند الآخرين فقط): للمطوّر أو من عليه isVerified
                boolean selfVerified = isDeveloper() || Boolean.TRUE.equals(myVerifiedCache);
                TextView pName = tv("pHeaderName");
                if (pName != null) { pName.setText(selfVerified ? withVerified(userName) : userName); if (selfVerified) SearchPage.Seal.live(pName); }
                TextView sxName = tv("sxName");
                if (sxName != null) { sxName.setText(selfVerified ? withVerified(userName) : userName); if (selfVerified) SearchPage.Seal.live(sxName); }
                if (myVerifiedCache == null && myUid != null) {
                    myVerifiedCache = Boolean.FALSE;
                    try {
                        db.collection("users").document(myUid).get().addOnSuccessListener(vd -> {
                            if (vd != null && Boolean.TRUE.equals(vd.getBoolean("isVerified"))) { myVerifiedCache = Boolean.TRUE; fillProfile(); }
                        });
                    } catch (Throwable ignored) { }
                }
                if (isDeveloper() && !devEmailSynced && myUid != null && mAuth != null && mAuth.getCurrentUser() != null) {
                    devEmailSynced = true;   // ملف المطوّر القديم قد يخلو من حقل email، فلا يظهر للآخرين موثّقاً
                    try {
                        java.util.Map<String, Object> em = new java.util.HashMap<>();
                        em.put("email", mAuth.getCurrentUser().getEmail());
                        db.collection("users").document(myUid).set(em, com.google.firebase.firestore.SetOptions.merge());
                    } catch (Throwable ignored) { }
                }
                TextView pUser = tv("pHeaderUser");
                if (pUser != null) pUser.setText(userUsername.length() > 0 ? "@" + userUsername : "لا يوجد مُعرف");
                TextView sxUser = tv("sxUser");
                if (sxUser != null) sxUser.setText(userUsername.length() > 0 ? "@" + userUsername : "لا يوجد مُعرف");
                TextView pBio = tv("pBioDisplay");
                if (pBio != null) pBio.setText(userBio.length() > 0 ? userBio : "أضف نبذة عن نفسك");
                TextView sxBio = tv("sxBio");
                if (sxBio != null) sxBio.setText(userBio.length() > 0 ? userBio : "أضف نبذة عن نفسك");
                TextView pGov = tv("pGovDisplay");
                if (pGov != null) pGov.setText(userGov);
                TextView pEmail = tv("pEmailDisplay");
                if (pEmail != null) pEmail.setText(userEmail);
                TextView pJoin = tv("pJoinDisplay");
                if (pJoin != null) {
                    try {
                        Date date = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).parse(userJoin);
                        String formattedDate = new SimpleDateFormat("MMMM yyyy", new Locale("ar")).format(date);
                        pJoin.setText(formattedDate);
                    } catch (Exception ignored) {
                        pJoin.setText(userJoin);
                    }
                }
                applyProfilePhoto();
            }

            void openEdit() {
                EditText nameE = et("modalNameInput");
                if (nameE != null) nameE.setText(userName);
                EditText userE = et("modalUsernameInput");
                if (userE != null) userE.setText(userUsername);
                EditText bioE = et("modalBioInput");
                if (bioE != null) bioE.setText(userBio);
                View govV = v("modalGovInput");
                if (govV instanceof Spinner) {
                    for (int i = 0; i < govs.length; i++)
                        if (govs[i].equals(userGov)) ((Spinner) govV).setSelection(i);
                }
                vis("modalUserError", false);
                wireEditKeyboard();
                show("editProfileView");
            }

            void saveProfile() {
                String n = txt("modalNameInput");
                String u = txt("modalUsernameInput").replace("@", "");
                String bio = txt("modalBioInput");
                View govV = v("modalGovInput");
                String gov = (govV instanceof Spinner) ? govs[((Spinner) govV).getSelectedItemPosition()] : userGov;
                if (n.length() == 0) { toast("اكتب اسم العرض"); return; }
                boolean isDevUser = "iL9tzlqX0uVmj891v3insFLUJvb2".equals(myUid) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(myUid);
                if (u.length() > 0 && ((!isDevUser && u.length() < 5) || !u.matches("[A-Za-z0-9_]+"))) {   // اسم المستخدم اختياري؛ إن كُتب يجب أن يكون صالحاً
                    TextView err = tv("modalUserError");
                    if (err != null) { err.setText("اسم المستخدم 5 أحرف إنجليزية فأكثر"); err.setVisibility(View.VISIBLE); }
                    return;
                }
                if (u.isEmpty()) {   // بلا اسم مستخدم: لا حاجة لفحص التوفر
                    Map<String, Object> updates = new HashMap<>();
                    updates.put("name", n); updates.put("username", com.google.firebase.firestore.FieldValue.delete());
                    updates.put("bio", bio); updates.put("gov", gov);
                    db.collection("users").document(myUid).update(updates)
                        .addOnSuccessListener(a -> {
                            userName = n; userUsername = ""; userBio = bio; userGov = gov;
                            try { fillProfile(); } catch (Throwable ignored) { }
                            toast("تم حفظ التعديلات");
                            show("profileView");
                        })
                        .addOnFailureListener(e -> toast("فشل الحفظ: " + e.getMessage()));
                    return;
                }
                db.collection("users").whereEqualTo("username", u).limit(1).get()
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful() && task.getResult() != null && !task.getResult().isEmpty()) {
                            String takenBy = task.getResult().getDocuments().get(0).getId();
                            if (!takenBy.equals(myUid) && !u.equals(userUsername)) {
                                TextView err = tv("modalUserError");
                                if (err != null) { err.setText("اسم المستخدم محجوز"); err.setVisibility(View.VISIBLE); }
                                return;
                            }
                        }
                        Map<String, Object> updates = new HashMap<>();
                        updates.put("name", n); updates.put("username", u);
                        updates.put("bio", bio); updates.put("gov", gov);
                        db.collection("users").document(myUid).update(updates)
                            .addOnSuccessListener(a -> {
                                userName = n; userUsername = u; userBio = bio; userGov = gov;
                                try { fillProfile(); } catch (Throwable ignored) { }
                                toast("تم حفظ التعديلات");
                                show("profileView");
                            })
                            .addOnFailureListener(e -> toast("فشل الحفظ: " + e.getMessage()));
                    });
            }


            // ===================== الحظر وجهات الدردشة (مطابق للـ HTML) =====================
            String dispName(String uid, String orig) {
                String c = uid != null ? contacts.get(uid) : null;
                return c != null && c.length() > 0 ? c : orig;
            }

            boolean blocksDeferred = false;
            void startBlocksListener() {
                if (myUid == null || myUid.isEmpty()) return;
                if (heldBySplash) {   // أثناء الاختباء خلف السبلاش: جهات الاتصال من SQLite فقط، ومستمعا الحظر والجهات يبدآن بعد الدخول
                    if (contacts.isEmpty()) contacts.putAll(LocalDb.getContacts());
                    if (!blocksDeferred) { blocksDeferred = true; afterEntry(this::startBlocksListener); }
                    return;
                }
                if (blocksReg == null) {
                    blocksReg = db.collection("users").document(myUid).collection("blocks")
                        .addSnapshotListener((q, e) -> {
                            if (e != null || q == null) return;
                            myBlocks.clear();
                            for (DocumentSnapshot bd : q.getDocuments()) myBlocks.add(bd.getId());
                            refreshBlockUi();
                        });
                }
                if (contactsReg == null) {
                    if (contacts.isEmpty()) contacts.putAll(LocalDb.getContacts());   // جهات الدردشة المحفوظة في SQLite تظهر فوراً حتى بلا إنترنت
                    contactsReg = db.collection("users").document(myUid)
                        .addSnapshotListener((d, e) -> {
                            if (e != null || d == null || !d.exists()) return;
                            Object o = d.get("chatContacts");
                            contacts.clear();
                            if (o instanceof Map) {
                                for (Object en : ((Map<?, ?>) o).entrySet()) {
                                    Map.Entry<?, ?> me = (Map.Entry<?, ?>) en;
                                    if (me.getKey() == null || me.getValue() == null) continue;
                                    String sv = String.valueOf(me.getValue()).trim();
                                    if (sv.length() > 0) contacts.put(String.valueOf(me.getKey()), sv);
                                }
                            }
                            LocalDb.putContacts(contacts);
                            applyContactNames();
                        });
                }
            }

            void checkBlockedByThem(final String uid) {
                blockedByThem = false;
                if (uid == null || uid.isEmpty() || uid.equals(myUid)) return;
                db.collection("users").document(uid).collection("blocks").document(myUid).get()
                    .addOnSuccessListener(d -> {
                        if (!uid.equals(otherUid)) return;
                        blockedByThem = d != null && d.exists();
                        blockedMeCache.put(uid, blockedByThem);
                        applyChatBlockUi();
                    });
            }

            void refreshBlockUi() {
                try {
                    blocked = otherUid != null && !otherUid.isEmpty() && myBlocks.contains(otherUid);
                    refreshOtherButtons();
                    applyChatBlockUi();
                } catch (Throwable ignored) { }
            }

            /** زرا رسالة/حظر: أيقونة وكلمة بلون ذهبي (أصفر) في النهاري والليلي. */
            void refreshOtherButtons() {
                quick("otherMsgBtn", "ic_chat", cGold());
                quick("otherBlockBtn", "ic_block", cGold());
                View mb = v("otherMsgBtn"), bb0 = v("otherBlockBtn");
                if (mb != null) mb.setTag("card g");
                if (bb0 != null) bb0.setTag("card g");
                TextView ob = tv("otherBlockBtn");
                if (ob != null) {
                    ob.setText(blocked ? "إلغاء الحظر" : "حظر");
                    ob.setTextColor(blockTextColor());
                    tintIcons(ob);
                }
            }

            void toggleBlock() {
                final String uid = otherUid;
                if (uid == null || uid.isEmpty() || uid.equals(myUid)) return;
                startBlocksListener();
                if (myBlocks.contains(uid)) { unblockUser(uid); return; }
                cardDialog("حظر المستخدم", "تحظر هذا المستخدم؟ ما راح يكدر يراسلك، وراح تظهر له رسالة إنك حظرته.",
                        null, "حظر", true, () -> blockUser(uid));
            }

            void blockFailed(String msg) {
                try {
                    new AlertDialog.Builder(act).setMessage(msg).setPositiveButton("حسناً", null).show();
                } catch (Throwable ignored) { }
            }

            void blockUser(final String uid) {
                if (uid == null || uid.isEmpty() || myUid == null || myUid.isEmpty() || uid.equals(myUid)) return;
                myBlocks.add(uid); refreshBlockUi();
                Map<String, Object> m = new HashMap<>();
                m.put("at", System.currentTimeMillis());
                db.collection("users").document(myUid).collection("blocks").document(uid).set(m)
                    .addOnFailureListener(e -> { myBlocks.remove(uid); refreshBlockUi(); blockFailed("تعذر الحظر، تحقق من الاتصال وحاول مرة أخرى"); });
            }

            void unblockUser(final String uid) {
                if (uid == null || uid.isEmpty() || myUid == null || myUid.isEmpty()) return;
                myBlocks.remove(uid); refreshBlockUi();
                db.collection("users").document(myUid).collection("blocks").document(uid).delete()
                    .addOnFailureListener(e -> { myBlocks.add(uid); refreshBlockUi(); blockFailed("تعذر إلغاء الحظر، تحقق من الاتصال وحاول مرة أخرى"); });
            }

            /** داخل المحادثة: لافتة "هذا المستخدم محظور" مع زر إلغاء الحظر بدل شريط الكتابة (#blockBanner). */
            void applyChatBlockUi() {
                try {
                    ViewGroup bar = (ViewGroup) v("chatBottomBar");
                    if (bar == null) return;
                    if (blkBanner != null) { bar.removeView(blkBanner); blkBanner = null; }
                    boolean on = blocked && otherUid != null && !otherUid.isEmpty();
                    if (on) {
                        hideKb();
                        if (isRecording || recPreview) { try { cancelRecord(); } catch (Throwable ignored) { } }
                        vis("replyPreviewBar", false);
                        vis("recordingBar", false);
                        vis("textInputBar", false);
                        blkBanner = buildBlockBanner();
                        bar.addView(blkBanner);
                    } else if (!isRecording && !recPreview) {
                        vis("textInputBar", true);
                    }
                    applyChatInsets();
                    TextView cs = tv("chatSub");
                    if (cs != null && blockedByThem && !on) { cs.setText("لم يتم تحديد آخر ظهور"); cs.setTextColor(Tk.crMuted(cMuted())); }
                    syncBars();
                } catch (Throwable ignored) { }
            }

            LinearLayout buildBlockBanner() {
                LinearLayout box = new LinearLayout(act);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                box.setGravity(Gravity.CENTER_HORIZONTAL);
                box.setPadding(dp(16), dp(18), dp(16), dp(16));
                float r = dp(24);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(cSf());
                bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
                box.setBackground(bg);
                box.setClickable(true);

                LinearLayout top = new LinearLayout(act);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                top.setGravity(Gravity.CENTER);

                ImageView ic = new ImageView(act);
                ic.setImageResource(R.drawable.ic_block_16);
                ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
                ic.setPadding(dp(10.5f), dp(10.5f), dp(10.5f), dp(10.5f));
                GradientDrawable ib = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{androidx_blend(selAcc(), 0xFFFFFFFF, 0.28f), selAcc()});   // تدرّج بلون الثيم
                ib.setShape(GradientDrawable.OVAL);
                ic.setBackground(ib);
                top.addView(ic, new LinearLayout.LayoutParams(dp(46), dp(46)));

                LinearLayout info = new LinearLayout(act);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setGravity(Gravity.CENTER_HORIZONTAL);
                TextView t1 = new TextView(act);
                t1.setText("هذا المستخدم محظور");
                t1.setTextSize(16.5f);
                t1.setTypeface(null, android.graphics.Typeface.BOLD);
                t1.setTextColor(selAcc());
                t1.setGravity(Gravity.CENTER);
                info.addView(t1, new LinearLayout.LayoutParams(-2, -2));
                TextView t2 = new TextView(act);
                t2.setText("لا يمكنكما تبادل الرسائل حالياً");
                t2.setTextSize(12.5f);
                t2.setTextColor(dark ? 0xFF94A3B8 : 0xFF64748B);
                t2.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
                l2.topMargin = dp(3);
                info.addView(t2, l2);
                LinearLayout.LayoutParams li = new LinearLayout.LayoutParams(-2, -2);
                li.setMarginStart(dp(14));
                top.addView(info, li);
                box.addView(top, new LinearLayout.LayoutParams(-2, -2));

                LinearLayout btn = new LinearLayout(act);
                btn.setOrientation(LinearLayout.HORIZONTAL);
                btn.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                btn.setGravity(Gravity.CENTER);
                int fg = selAcc();
                ImageView ulIv = new ImageView(act);
                ulIv.setImageDrawable(dr(R.drawable.ic_unlock_19, 19, fg));
                ulIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                btn.addView(ulIv, new LinearLayout.LayoutParams(dp(19), dp(19)));
                TextView btnTxt = new TextView(act);
                btnTxt.setText("إلغاء الحظر");
                btnTxt.setTextSize(14.5f);
                btnTxt.setTypeface(null, android.graphics.Typeface.BOLD);
                btnTxt.setTextColor(fg);
                btnTxt.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams ltx = new LinearLayout.LayoutParams(-2, -2);
                ltx.setMarginStart(dp(8));
                btn.addView(btnTxt, ltx);
                GradientDrawable bb = new GradientDrawable();
                bb.setColor(dark ? selAccA(0x24) : 0xFFFFFFFF);
                bb.setCornerRadius(dp(14));
                bb.setStroke(dp(1), selAcc());   // 1dp أنحف من قبل (كان 2dp)
                btn.setBackground(bb);
                btn.setOnClickListener(x -> unblockUser(otherUid));
                LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-1, dp(46));
                lb.topMargin = dp(14);
                box.addView(btn, lb);
                return box;
            }

            /** رجوع من بروفايل الآخر: إن فُتح من المحادثة نرجع إليها (مثل goBackFromOtherProfile في الـ HTML). */
            void leaveOtherProfile() {
                String back = prevPage == null || prevPage.equals("otherUserProfileView") ? "homeView" : prevPage;
                if (profileFromChat && otherUid != null && !otherUid.isEmpty() && !currentChatId.isEmpty()) {
                    profileFromChat = false;
                    show(back);
                    vis("chatView", true);
                    syncBars();
                    TextView ct = tv("chatTitle");
                    { String _n = dispName(otherUid, otherOrigName.isEmpty() ? otherName : otherOrigName); boolean _v = otherVerified || Boolean.TRUE.equals(verifiedByUid.get(otherUid)) || Boolean.TRUE.equals(devByUid.get(otherUid)) || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(otherUid) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(otherUid); if (ct != null) { applyHeaderSeal(ct, _n, _v); } }
                    applyChatBlockUi();
                    return;
                }
                show(back);
            }

            // ---------- جهات الدردشة (الاسم المخصص) ----------
            void applyContactNames() {
                try {
                    if (otherUid != null && !otherUid.isEmpty()) {
                        String base = otherOrigName.isEmpty() ? otherName : otherOrigName;
                        TextView n = tv("otherHeaderName");
                        if (n != null && "otherUserProfileView".equals(curPage)) {
                            String sn = dispName(otherUid, base);
                            n.setText(otherVerified ? withVerified(sn) : sn); if (otherVerified) SearchPage.Seal.live(n);
                        }
                        TextView ct = tv("chatTitle");
                        View cvv = v("chatView");
                        if (ct != null && cvv != null && cvv.getVisibility() == View.VISIBLE) {
                            String _cn = dispName(otherUid, base);
                            boolean _cv = otherVerified || Boolean.TRUE.equals(verifiedByUid.get(otherUid))
                                || Boolean.TRUE.equals(devByUid.get(otherUid))
                                || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(otherUid)
                                || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(otherUid);
                            ct.setSingleLine(true); ct.setMaxLines(1); ct.setEllipsize(android.text.TextUtils.TruncateAt.END); applyHeaderSeal(ct, _cn, _cv);
                        }
                    }
                    buildChats();
                } catch (Throwable ignored) { }
            }

            void saveContact(String uid, String name) {
                contacts.put(uid, name);
                LocalDb.putContacts(contacts);
                applyContactNames();
                Map<String, Object> inner = new HashMap<>();
                inner.put(uid, name);
                Map<String, Object> m = new HashMap<>();
                m.put("chatContacts", inner);
                db.collection("users").document(myUid).set(m, com.google.firebase.firestore.SetOptions.merge());
            }

            void deleteContact(String uid) {
                contacts.remove(uid);
                LocalDb.putContacts(contacts);
                applyContactNames();
                db.collection("users").document(myUid).update("chatContacts." + uid, com.google.firebase.firestore.FieldValue.delete());
            }

            /** منتقي المحافظات: بطاقة منحنية الحواف تنفتح تحت الحقل مع تمييز الخيار الحالي. */
            void showGovPicker(final Spinner sp) {
                if (sp == null) return;
                try {
                    android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(sp.getWindowToken(), 0);
                } catch (Throwable ignored) { }
                final int selected = sp.getSelectedItemPosition();
                final int gold = cGold();
                final android.widget.PopupWindow[] pwRef = new android.widget.PopupWindow[1];

                LinearLayout list = new LinearLayout(act);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                list.setPadding(dp(6), dp(6), dp(6), dp(6));
                View selRow = null;
                for (int i = 0; i < govs.length; i++) {
                    final int idx = i;
                    final boolean on = i == selected;
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), 0, dp(14), 0);
                    GradientDrawable base = new GradientDrawable();
                    base.setCornerRadius(dp(11));
                    base.setColor(on ? (dark ? 0x26FFFFFF : 0x1AC9A227) : 0x00000000);
                    GradientDrawable pr = new GradientDrawable();
                    pr.setCornerRadius(dp(11));
                    pr.setColor(dark ? 0x1AFFFFFF : 0x120F172A);
                    android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
                    sl.addState(new int[]{android.R.attr.state_pressed}, pr);
                    sl.addState(new int[]{}, base);
                    row.setBackground(sl);
                    row.setClickable(true);
                    TextView t = new TextView(act);
                    t.setText(govs[i]);
                    t.setTextSize(14.5f);
                    t.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                    t.setTextColor(on ? gold : cText());
                    t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    t.setTextDirection(View.TEXT_DIRECTION_RTL);
                    row.addView(t, new LinearLayout.LayoutParams(0, -1, 1f));
                    if (on) {
                        ImageView ck = new ImageView(act);
                        ck.setImageResource(R.drawable.ic_check_16);
                        ck.setColorFilter(gold);
                        row.addView(ck, new LinearLayout.LayoutParams(dp(18), dp(18)));
                        selRow = row;
                    }
                    row.setOnClickListener(x -> { sp.setSelection(idx); pwRef[0].dismiss(); });
                    list.addView(row, new LinearLayout.LayoutParams(-1, dp(44)));
                }
                final android.widget.ScrollView sv = new android.widget.ScrollView(act);
                sv.setVerticalScrollBarEnabled(false);
                sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                sv.addView(list);
                FrameLayout card = new FrameLayout(act);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(dark ? 0xFF1B2230 : 0xFFFFFFFF);
                bg.setCornerRadius(dp(18));
                bg.setStroke(dp(1), dark ? 0xFF2E3848 : 0xFFE1E6EE);
                card.setBackground(bg);
                card.setClipToOutline(true);
                card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View vw, android.graphics.Outline o) { o.setRoundRect(0, 0, vw.getWidth(), vw.getHeight(), dp(18)); }
                });
                card.addView(sv, new FrameLayout.LayoutParams(-1, -1));

                int[] loc = new int[2];
                sp.getLocationOnScreen(loc);
                int screenH = act.getResources().getDisplayMetrics().heightPixels;
                int contentH = govs.length * dp(44) + dp(12);
                int spaceBelow = screenH - (loc[1] + sp.getHeight()) - dp(24);
                int spaceAbove = loc[1] - dp(40);
                boolean below = spaceBelow >= Math.min(contentH, dp(220)) || spaceBelow >= spaceAbove;
                int h = Math.min(Math.min(contentH, dp(300)), Math.max(dp(120), below ? spaceBelow : spaceAbove));
                android.widget.PopupWindow pw = new android.widget.PopupWindow(card, sp.getWidth(), h, true);
                pwRef[0] = pw;
                pw.setOutsideTouchable(true);
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setElevation(dp(14));
                pw.setClippingEnabled(true);
                card.setAlpha(0f);
                card.setScaleY(0.92f);
                card.setPivotY(below ? 0f : h);
                card.setPivotX(sp.getWidth() / 2f);
                if (below) pw.showAsDropDown(sp, 0, dp(6));
                else pw.showAtLocation(sp, Gravity.TOP | Gravity.LEFT, loc[0], loc[1] - h - dp(6));
                card.animate().alpha(1f).scaleY(1f).setDuration(160).start();
                final View fsel = selRow;
                if (fsel != null) sv.post(() -> sv.scrollTo(0, Math.max(0, fsel.getTop() - (h - dp(44)) / 2)));
            }

            View menuItem(int iconRes, String label, int color) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                GradientDrawable pr = new GradientDrawable();
                pr.setColor(dark ? 0x1AFFFFFF : 0x120F172A);
                pr.setCornerRadius(dp(11));
                android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
                sl.addState(new int[]{android.R.attr.state_pressed}, pr);
                row.setBackground(sl);
                row.setClickable(true);
                ImageView ic = new ImageView(act);
                ic.setImageResource(iconRes);
                ic.setColorFilter(color);
                row.addView(ic, new LinearLayout.LayoutParams(dp(20), dp(20)));
                TextView t = new TextView(act);
                t.setText(label);
                t.setTextSize(14.5f);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setTextColor(color);
                t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
                tl.setMarginStart(dp(11));
                row.addView(t, tl);
                return row;
            }

            /** قائمة النقاط الثلاث لبروفايل الآخر (#otherTopMenu): إضافة/تعديل/حذف جهة الدردشة. */
            /** يفتح ملف المستخدم صاحب @username (من رابط ba.iq/username). */
            void openProfileByUsername(final String uname) {
                if (uname == null || uname.isEmpty()) return;
                db.collection("users").whereEqualTo("username", uname).limit(1).get().addOnSuccessListener(qs -> {
                    try {
                        if (qs == null || qs.isEmpty()) { AppToast.show(act, "المستخدم غير موجود"); return; }
                        com.google.firebase.firestore.DocumentSnapshot d = qs.getDocuments().get(0);
                        String uid = d.getId();
                        if (uid.equals(myUid)) { show("profileView"); return; }
                        String un = firstNonEmpty(d.getString("username"), uname);
                        String nm = firstNonEmpty(d.getString("name"), un);
                        profileFromChat = false;
                        openOther(nm, un, uid);
                    } catch (Throwable ignored) { }
                }).addOnFailureListener(e -> AppToast.show(act, "تعذّر فتح الرابط"));
            }

            /** قائمة ⋮ فوق الصورة (نفسها في الملف الشخصي وداخل العارض): «حفظ الصورة» + لصوري «اعتماد الصورة» و«حذف الصورة». */
            void photoMenu(final View anchor, final Bitmap bmp) {
                photoMenu(anchor, bmp, 0, null, false);     // الصورة مصغّرة: حفظ فقط (الاعتماد/الحذف داخل الصورة المكبّرة)
            }

            void photoMenu(final View anchor, final Bitmap bmp, final int idx, final String id, final boolean own) {
                final View host = v("root");
                if (bmp == null) { AppToast.show(act, "لا توجد صورة لحفظها"); return; }
                if (anchor == null || host == null) return;
                final int txt = dark ? 0xFFF1F5F9 : 0xFF17212B;
                final android.widget.PopupWindow[] pwRef = new android.widget.PopupWindow[1];
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                card.setMinimumWidth(dp(176));
                card.setPadding(dp(6), dp(6), dp(6), dp(6));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(dark ? 0xFF1B2230 : 0xFFFFFFFF);
                bg.setCornerRadius(dp(16));
                bg.setStroke(dp(1), dark ? 0xFF2E3848 : 0xFFE1E6EE);
                card.setBackground(bg);
                View save = menuItem(R.drawable.ic_mm_download, "حفظ الصورة", txt);
                save.setOnClickListener(x -> { pwRef[0].dismiss(); PhotoViewer.saveBitmap(act, bmp); });
                card.addView(save);
                if (own && id != null && !id.isEmpty()) {
                    View ok = menuItem(R.drawable.ic_check_16, "اعتماد الصورة", txt);
                    ok.setOnClickListener(x -> { pwRef[0].dismiss(); approveMyPhoto(id, idx); });
                    card.addView(ok);
                    View del = menuItem(R.drawable.ic_trash_menu_20, "حذف الصورة", 0xFFEF4444);
                    del.setOnClickListener(x -> { pwRef[0].dismiss(); confirmDeleteMyPhoto(id, idx); });
                    card.addView(del);
                }
                FrameLayout holder = new FrameLayout(act);
                holder.setClipChildren(false);
                holder.setPadding(dp(10), 0, dp(10), dp(16));
                holder.addView(card, new FrameLayout.LayoutParams(-2, -2));
                final android.widget.PopupWindow pw = new android.widget.PopupWindow(holder, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
                pwRef[0] = pw;
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setOutsideTouchable(true);
                pw.setClippingEnabled(false);
                card.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int cardW = Math.max(card.getMeasuredWidth(), dp(176));
                int[] loc = new int[2];
                anchor.getLocationOnScreen(loc);
                int sw = act.getResources().getDisplayMetrics().widthPixels;
                int cx = loc[0] + anchor.getWidth() / 2;
                int cardX = Math.min(sw - dp(10) - cardW, cx + dp(26) - cardW);
                pw.showAtLocation(host, Gravity.TOP | Gravity.LEFT, cardX - dp(10), loc[1] + anchor.getHeight() - dp(6));
                holder.setPivotX(cardW - dp(16)); holder.setPivotY(0f);
                holder.setAlpha(0f); holder.setScaleX(0.4f); holder.setScaleY(0.4f);
                holder.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
            }

            void otherMenu() {
                final View more = v("otherMoreBtn");
                final View host = v("root");
                final String uid = otherUid;
                if (more == null || host == null || uid == null || uid.isEmpty() || uid.equals(myUid)) return;
                final boolean has = contacts.containsKey(uid);
                final String orig = otherOrigName.isEmpty() ? otherName : otherOrigName;
                final int txt = dark ? 0xFFF1F5F9 : 0xFF17212B;
                final android.widget.PopupWindow[] pwRef = new android.widget.PopupWindow[1];

                final int cardBg = dark ? 0xFF1B2230 : 0xFFFFFFFF;
                final int cardStroke = dark ? 0xFF2E3848 : 0xFFE1E6EE;
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                card.setMinimumWidth(dp(176));
                card.setPadding(dp(6), dp(6), dp(6), dp(6));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(cardBg);
                bg.setCornerRadius(dp(16));
                bg.setStroke(dp(1), cardStroke);
                card.setBackground(bg);
                card.setElevation(0f);

                if (!has) {
                    View add = menuItem(R.drawable.ic_user_add_20, "إضافة لجهات الدردشة", txt);
                    add.setOnClickListener(x -> {
                        pwRef[0].dismiss();
                        cardDialog("إضافة لجهات الدردشة", "الاسم الأصلي: <b>" + android.text.TextUtils.htmlEncode(orig) + "</b>",
                                orig, "إضافة", false, () -> saveContact(uid, dlgValue));
                    });
                    card.addView(add);
                } else {
                    final String cur = contacts.get(uid);
                    View ed = menuItem(R.drawable.ic_pen_20, "تعديل جهة الدردشة", txt);
                    ed.setOnClickListener(x -> {
                        pwRef[0].dismiss();
                        cardDialog("تعديل جهة الدردشة", "الاسم الأصلي: <b>" + android.text.TextUtils.htmlEncode(orig) + "</b>",
                                cur, "حفظ", false, () -> saveContact(uid, dlgValue));
                    });
                    card.addView(ed);
                    View del = menuItem(R.drawable.ic_trash_menu_20, "حذف جهة الدردشة", 0xFFEF4444);
                    del.setOnClickListener(x -> {
                        pwRef[0].dismiss();
                        cardDialog("حذف جهة الدردشة", "سيعود اسم <b>" + android.text.TextUtils.htmlEncode(cur)
                                + "</b> إلى اسمه الأصلي <b>" + android.text.TextUtils.htmlEncode(orig) + "</b>.",
                                null, "حذف", true, () -> deleteContact(uid));
                    });
                    card.addView(del);
                }

                final Bitmap curOther = (heroOther != null && heroOther.isExpanded() && heroOther.getCurrentBitmap() != null) ? heroOther.getCurrentBitmap() : otherPhotoBmp;
                if (curOther != null) {
                    final Bitmap ob = curOther;
                    View sv0 = menuItem(R.drawable.ic_mm_download, "حفظ الصورة", txt);
                    sv0.setOnClickListener(x -> { pwRef[0].dismiss(); PhotoViewer.saveBitmap(act, ob); });
                    card.addView(sv0);
                }

                if (isDeveloper()) {   // للمطوّر فقط: معلومات المستخدم (IP والجهاز) مع أزرار الحظر
                    View inf = menuItem(R.drawable.ic_info_20, "المعلومات", cGold());
                    inf.setOnClickListener(x -> { pwRef[0].dismiss(); AdminKit.showUserInfo(act, uid, otherName); });
                    card.addView(inf);
                }

                // ---- القائمة متصلة بالنقاط الثلاث: سهم صغير يشير إلى النقاط، وتنبثق القائمة من مركزها ----
                final int pad = dp(10), caretW = dp(16), caretH = dp(8), edge = dp(10);
                card.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                final int cardW = Math.max(card.getMeasuredWidth(), dp(176));
                int[] loc = new int[2];
                more.getLocationOnScreen(loc);
                final int sw = act.getResources().getDisplayMetrics().widthPixels;
                final int cx = loc[0] + more.getWidth() / 2;       // مركز النقاط على الشاشة
                int cardX = cx < sw / 2 ? Math.max(edge, cx - dp(26)) : Math.min(sw - edge - cardW, cx + dp(26) - cardW);
                int caretX = cx - cardX - caretW / 2;
                caretX = Math.max(dp(14), Math.min(cardW - dp(14) - caretW, caretX));

                FrameLayout holder = new FrameLayout(act);
                holder.setClipChildren(false);
                holder.setClipToPadding(false);
                holder.setPadding(pad, 0, pad, dp(16));
                FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
                cardLp.topMargin = dp(4);
                holder.addView(card, cardLp);
                final android.graphics.Paint fillP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                fillP.setColor(cardBg);
                final android.graphics.Paint strokeP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                strokeP.setColor(cardStroke);
                strokeP.setStyle(android.graphics.Paint.Style.STROKE);
                strokeP.setStrokeWidth(dp(1));
                strokeP.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                strokeP.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                View caret = new View(act) {
                    @Override protected void onDraw(android.graphics.Canvas c) {
                        float w = getWidth(), h = getHeight(), s = dp(1);
                        android.graphics.Path fill = new android.graphics.Path();
                        fill.moveTo(0, h + s); fill.lineTo(0, h); fill.lineTo(w / 2f, s); fill.lineTo(w, h); fill.lineTo(w, h + s); fill.close();
                        c.drawPath(fill, fillP);
                        android.graphics.Path line = new android.graphics.Path();
                        line.moveTo(0, h); line.lineTo(w / 2f, s); line.lineTo(w, h);
                        c.drawPath(line, strokeP);
                    }
                };
                FrameLayout.LayoutParams caretLp = new FrameLayout.LayoutParams(caretW, caretH + dp(1), Gravity.TOP | Gravity.LEFT);
                caretLp.leftMargin = pad + caretX;
                // السهم (المثلث) محذوف بطلب المستخدم

                final android.widget.PopupWindow pw = new android.widget.PopupWindow(holder,
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
                pwRef[0] = pw;
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setOutsideTouchable(true);
                pw.setClippingEnabled(false);
                pw.setOnDismissListener(() -> more.animate().rotation(0f).setDuration(180).start());

                pw.showAtLocation(host, Gravity.TOP | Gravity.LEFT, cardX - pad, loc[1] + more.getHeight() - dp(6));
                // تنبثق من مركز النقاط (قمة السهم)
                holder.setPivotX(pad + caretX + caretW / 2f); holder.setPivotY(0f);
                holder.setAlpha(0f); holder.setScaleX(0.4f); holder.setScaleY(0.4f);
                holder.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
                more.animate().rotation(90f).setDuration(180).start();
            }

            TextView dlgBtn(String label, int bg, int fg, int stroke) {
                TextView b = new TextView(act);
                b.setText(label);
                b.setTextSize(14.5f);
                b.setTypeface(null, android.graphics.Typeface.BOLD);
                b.setTextColor(fg);
                b.setGravity(Gravity.CENTER);
                b.setBackground(shape(bg, 14, stroke));
                return b;
            }

            /** نافذة تأكيد/إدخال بنفس شكل بطاقات الـ HTML (bbConfirm / bbc). */
            /** «حول Babylon Chat»: بطاقة بنفس تصميم باقي النوافذ مع وصف للتطبيق ومزاياه. */
            void aboutDialog() {
                final android.app.Dialog dlg = new android.app.Dialog(act);
                dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                card.setPadding(dp(20), dp(20), dp(20), dp(16));
                card.setBackground(shape(cSf(), 22, cBorder()));

                TextView t = new TextView(act);
                t.setText("Babylon Chat");
                t.setTextSize(20);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setTextColor(cText());
                t.setGravity(Gravity.CENTER);
                card.addView(t, new LinearLayout.LayoutParams(-1, -2));

                String ver = "";
                try { ver = act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName; } catch (Throwable ignored) { }
                TextView vt = new TextView(act);
                vt.setText(ver == null || ver.isEmpty() ? "تطبيق المحادثات العربي" : "تطبيق المحادثات العربي  •  الإصدار " + ver);
                vt.setTextSize(12.5f);
                vt.setTextColor(cGold());
                vt.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-1, -2);
                vl.topMargin = dp(4);
                card.addView(vt, vl);

                View line = new View(act);
                line.setBackgroundColor(cBorder());
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, dp(1));
                ll.topMargin = dp(14); ll.bottomMargin = dp(12);
                card.addView(line, ll);

                ScrollView sv = new ScrollView(act);
                sv.setVerticalScrollBarEnabled(false);
                LinearLayout body = new LinearLayout(act);
                body.setOrientation(LinearLayout.VERTICAL);
                TextView d = new TextView(act);
                d.setText("تطبيق محادثات عربي حديث، صُمّم ليمنحك تواصلاً سريعاً وآمناً وتجربة أنيقة بلمسة بابلية. "
                        + "تراسل أصدقاءك في لحظتها، وتشارك لحظاتك، وتتحكم بخصوصيتك بالكامل.");
                d.setTextSize(13.5f);
                d.setTextColor(cMuted());
                d.setLineSpacing(0, 1.3f);
                d.setGravity(Gravity.START);
                body.addView(d, new LinearLayout.LayoutParams(-1, -2));
                String[] feats = {
                    "محادثات فورية مع تأكيد الإرسال والقراءة",
                    "رسائل صوتية وصور وفيديو وملفات",
                    "قصص تزول بعد 24 ساعة مع الردود عليها",
                    "ردود وتفاعلات وتثبيت الرسائل والبحث داخل المحادثة",
                    "ثيمات وخلفيات للمحادثات وتخصيص المظهر",
                    "خصوصية وأمان: إخفاء آخر ظهور والصورة، الحظر، وإدارة الجلسات",
                    "إشعارات ذكية وعمل سلس حتى مع الاتصال الضعيف"
                };
                for (String f : feats) {
                    LinearLayout r = new LinearLayout(act);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    r.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                    r.setGravity(Gravity.TOP);
                    TextView dot = new TextView(act);
                    dot.setText("\u25C6"); dot.setTextSize(8); dot.setTextColor(cGold());
                    dot.setPadding(0, dp(6), 0, 0);
                    r.addView(dot, new LinearLayout.LayoutParams(-2, -2));
                    TextView ft = new TextView(act);
                    ft.setText(f); ft.setTextSize(13.5f); ft.setTextColor(cText());
                    ft.setLineSpacing(0, 1.2f); ft.setGravity(Gravity.START);
                    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(0, -2, 1f);
                    fl.setMarginStart(dp(8));
                    r.addView(ft, fl);
                    LinearLayout.LayoutParams rl0 = new LinearLayout.LayoutParams(-1, -2);
                    rl0.topMargin = dp(8);
                    body.addView(r, rl0);
                }
                sv.addView(body);
                int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.5f);
                card.addView(sv, new LinearLayout.LayoutParams(-1, -2));
                sv.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                sv.setMinimumHeight(0);

                TextView ok = dlgBtn("حسناً", cGold(), 0xFFFFFFFF, 0);
                ok.setBackground(goldShape(14));
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(46));
                bl.topMargin = dp(18);
                card.addView(ok, bl);
                ok.setOnClickListener(x -> dlg.dismiss());

                dlg.setContentView(card);
                Window w = dlg.getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                    int sw = act.getResources().getDisplayMetrics().widthPixels;
                    w.setLayout(Math.min(sw - dp(48), dp(340)), ViewGroup.LayoutParams.WRAP_CONTENT);
                    w.setDimAmount(0.55f);
                }
                dlg.show();
            }

            String dlgHintNext = null; boolean dlgEmailNext = false;   // تلميح/نوع حقل الإدخال للاستدعاء التالي فقط
            void cardDialog(String title, String subHtml, String inputVal, String okText, boolean danger, final Runnable onOk) {
                final String hintNow = dlgHintNext; final boolean emailNow = dlgEmailNext;
                dlgHintNext = null; dlgEmailNext = false;
                final android.app.Dialog dlg = new android.app.Dialog(act);
                dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                card.setPadding(dp(20), dp(20), dp(20), dp(16));
                card.setBackground(shape(cSf(), 22, cBorder()));
                TextView t = new TextView(act);
                t.setText(title);
                t.setTextSize(17);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setTextColor(cText());
                t.setGravity(Gravity.START);
                card.addView(t, new LinearLayout.LayoutParams(-1, -2));
                if (subHtml != null) {
                    TextView sb = new TextView(act);
                    sb.setText(android.text.Html.fromHtml(subHtml));
                    sb.setTextSize(13.5f);
                    sb.setTextColor(cMuted());
                    sb.setGravity(Gravity.START);
                    sb.setLineSpacing(0, 1.25f);
                    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
                    sl.topMargin = dp(8);
                    card.addView(sb, sl);
                }
                final EditText inp;
                if (inputVal != null) {
                    inp = new EditText(act);
                    inp.setText(inputVal);
                    inp.setSingleLine(true);
                    inp.setTextSize(15);
                    inp.setTextColor(cText());
                    inp.setBackground(shape(dark ? 0xFF0F1923 : 0xFFF4F7FB, 14, cBorder()));
                    inp.setPadding(dp(14), dp(10), dp(14), dp(10));
                    inp.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    inp.setSelectAllOnFocus(true);
                    if (hintNow != null) { inp.setHint(hintNow); inp.setHintTextColor(cMuted()); }
                    if (emailNow) { inp.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS); inp.setTextDirection(View.TEXT_DIRECTION_LTR); }
                    LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, dp(46));
                    il.topMargin = dp(14);
                    card.addView(inp, il);
                } else inp = null;
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                TextView ok = danger ? dlgBtn(okText, cRed(), 0xFFFFFFFF, 0) : dlgBtn(okText, cGold(), 0xFFFFFFFF, 0);
                if (danger) {   // زر التأكيد الأحمر: نفس تدرّج زر «حذف القصة» في StoryViewer
                    GradientDrawable rg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFFF6A70, 0xFFC52D3A});
                    rg.setCornerRadius(dp(12));
                    ok.setBackground(rg);
                }
                if (!danger) ok.setBackground(goldShape(14));   // زر «إضافة» وأشباهه: نفس التدرّج الذهبي المعتاد + نص أبيض
                TextView no = dlgBtn("إلغاء", cSf(), cText(), cBorder());
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, dp(46), 1f);
                bl.setMarginEnd(dp(5));
                row.addView(ok, bl);
                LinearLayout.LayoutParams bl2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
                bl2.setMarginStart(dp(5));
                row.addView(no, bl2);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.topMargin = dp(18);
                card.addView(row, rl);
                ok.setOnClickListener(x -> {
                    if (inp != null) {
                        String sv = inp.getText().toString().trim();
                        if (sv.isEmpty()) return;
                        dlgValue = sv;
                    }
                    dlg.dismiss();
                    onOk.run();
                });
                no.setOnClickListener(x -> dlg.dismiss());
                dlg.setContentView(card);
                Window w = dlg.getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                    int sw = act.getResources().getDisplayMetrics().widthPixels;
                    w.setLayout(Math.min(sw - dp(48), dp(340)), ViewGroup.LayoutParams.WRAP_CONTENT);
                    w.setDimAmount(0.55f);
                    if (inp != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                }
                dlg.show();
            }

            void openOther(String name, String username, String uid) {
                otherName = name; otherUser = username; otherUid = uid;
                startBlocksListener();
                blocked = uid != null && myBlocks.contains(uid);
                blockedByThem = false; otherOrigName = name == null ? "" : name; otherVerified = false;
                otherPhotoBmp = null; otherPhotoRaw = "";
                if (heroOther != null) heroOther.setPhotoIds(new java.util.ArrayList<String>(), null, 0);
                TextView oAv = tv("otherAvatarText");
                if (oAv != null) { oAv.setText(name.length() > 0 ? name.substring(0, 1) : "?"); style(oAv); }
                TextView oName = tv("otherHeaderName");
                { String _n = dispName(uid, name); boolean _v = Boolean.TRUE.equals(verifiedByUid.get(uid)) || Boolean.TRUE.equals(devByUid.get(uid)) || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(uid) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(uid); if (oName != null) { oName.setText(_v ? withVerified(_n) : _n); if (_v) SearchPage.Seal.live(oName); } }
                TextView oUser = tv("otherHeaderUser");
                if (oUser != null) oUser.setText(username == null || username.isEmpty() ? "لا يوجد مُعرف" : "@" + username);
                otherRow("otherBioRow", "view662", "otherBioDisplay", "");
                otherRow("otherGovRow", "view664", "otherGovDisplay", "");
                otherRow("otherJoinRow", "view666", "otherJoinDisplay", "");
                TextView oSt = tv("otherHeaderStatus");
                if (oSt != null) setPfStatus(oSt, false, "غير متصل");
                refreshOtherButtons(); checkBlockedByThem(uid);
                String back = curPage;
                show("otherUserProfileView");
                prevPage = back;
                applyCover(false, CoverThemes.DEFAULT_ID);   // لا يظهر غلاف الشخص السابق أثناء التحميل
                final String reqUid = uid;
                if (uid != null && !uid.isEmpty()) {
                    db.collection("users").document(uid).get().addOnSuccessListener(d -> {
                        if (d.exists() && reqUid.equals(otherUid)) {
                            applyCover(false, d.getString("cover"));
                            try { fillOther(d); } catch (Throwable ignored) { }
                        }
                    });
                }
            }

            // صف في بطاقة البروفايل: يختفي (مع الخط الفاصل) إذا كانت القيمة فارغة، مثل setProfileRow في الـ HTML
            void otherRow(String rowId, String lineId, String valId, String text) {
                boolean on = text != null && !text.isEmpty();
                vis(rowId, on);
                if (lineId != null) vis(lineId, on);
                TextView t = tv(valId);
                if (t != null) t.setText(on ? text : "");
            }

            String firstNonEmpty(String... a) {
                for (String x : a) if (x != null && !x.trim().isEmpty()) return x;
                return "";
            }

            // arCount من الـ HTML
            String arCount(long n, String one, String two, String few, String many) {
                if (n == 1) return one;
                if (n == 2) return two;
                if (n >= 3 && n <= 10) return n + " " + few;
                return n + " " + many;
            }

            // formatLastSeen من الـ HTML
            String formatLastSeen(long ts) {
                if (ts <= 0) return "غير متصل";
                long sec = (System.currentTimeMillis() - ts) / 1000;
                if (sec < 60) return "آخر ظهور قبل لحظات";
                long m = sec / 60;
                if (m < 60) return "آخر ظهور قبل " + arCount(m, "دقيقة", "دقيقتين", "دقائق", "دقيقة");
                long h = m / 60;
                if (h < 24) return "آخر ظهور قبل " + arCount(h, "ساعة", "ساعتين", "ساعات", "ساعة");
                long dd = h / 24;
                if (dd < 7) return "آخر ظهور قبل " + arCount(dd, "يوم", "يومين", "أيام", "يوم");
                return "آخر ظهور " + new SimpleDateFormat("d MMMM", new Locale("ar", "IQ")).format(new Date(ts));
            }

            // شارة توثيق ذهبية بشكل ختم مسنن وعلامة صح، مع نبضة لمعان خفيفة
    private void pinSingleLineTitle(android.widget.TextView tv) {
        if (tv == null) return;
        tv.setSingleLine(true);
        tv.setMaxLines(1);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setIncludeFontPadding(false);
    }

            android.text.SpannableStringBuilder withVerified(String name) {
                android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(name + " ");
                sb.setSpan(new SearchPage.SealSpan(dp(18), dp(7)), name.length(), name.length() + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                for (String id : new String[]{"otherHeaderName", "pHeaderName", "sxName"}) SearchPage.Seal.live(tv(id));
                return sb;
            }

            // ملء بيانات الشخص الآخر كما في openUserProfileDirect بالـ HTML
            void fillOther(com.google.firebase.firestore.DocumentSnapshot d) {
                otherDeleted = Boolean.TRUE.equals(d.getBoolean("deleted"));
                if (otherDeleted) {
                    otherName = "حساب محذوف"; otherOrigName = otherName; otherUser = "";
                    otherVerified = false;
                    TextView oName = tv("otherHeaderName");
                    if (oName != null) oName.setText("حساب محذوف");
                    TextView oUser = tv("otherHeaderUser");
                    if (oUser != null) oUser.setText("");
                    TextView oAv = tv("otherAvatarText");
                    if (oAv != null) {
                        oAv.setBackground(Tk.chatAvatar(oAv, dark));
                        oAv.setTextColor(dark ? 0xFF17212B : 0xFFFFFFFF);
                        oAv.setText("×");
                    }
                    otherPhotoRaw = ""; otherPhotoBmp = null;
                    peerPhotos.remove(otherUid); peerPhotoSig.remove(otherUid);
                    otherRow("otherBioRow", "view662", "otherBioDisplay", "");
                    otherRow("otherGovRow", "view664", "otherGovDisplay", "");
                    otherRow("otherJoinRow", "view666", "otherJoinDisplay", "");
                    TextView oSt = tv("otherHeaderStatus");
                    if (oSt != null) setPfStatus(oSt, false, "هذا الحساب محذوف");
                    View composer = v("messageInput");
                    if (composer != null) composer.setEnabled(false);
                    return;
                }
                String nm = firstNonEmpty(d.getString("name"), d.getString("displayName"), otherName);
                String un = firstNonEmpty(d.getString("username"), otherUser);
                otherName = nm; otherUser = un; otherOrigName = nm;
                boolean verified = Boolean.TRUE.equals(d.getBoolean("isVerified")) || DevAccess.isDevEmail(d.getString("email"));
                otherVerified = verified;
                TextView oName = tv("otherHeaderName");
                if (oName != null) { oName.setText(verified ? withVerified(dispName(otherUid, nm)) : dispName(otherUid, nm)); if (verified) SearchPage.Seal.live(oName); }
                TextView oUser = tv("otherHeaderUser");
                if (oUser != null) oUser.setText(un == null || un.isEmpty() ? "لا يوجد مُعرف" : "@" + un);
                TextView oAv = tv("otherAvatarText");
                if (oAv != null && otherPhotoBmp == null) oAv.setText(nm.length() > 0 ? nm.substring(0, 1).toUpperCase() : "?");

                otherRow("otherBioRow", "view662", "otherBioDisplay", d.getString("bio"));
                otherRow("otherGovRow", "view664", "otherGovDisplay", firstNonEmpty(d.getString("gov"), d.getString("governorate")));
                Long created = d.getLong("createdAt");
                otherRow("otherJoinRow", "view666", "otherJoinDisplay",
                        created != null && created > 0 ? new SimpleDateFormat("MMMM yyyy", new Locale("ar", "IQ")).format(new Date(created)) : "");

                // الحالة: متصل الآن / آخر ظهور (مع احترام إخفاء آخر ظهور)
                try { Long osu = d.getLong("storyUntil"); if (osu != null && otherUid != null) storyUntil.put(otherUid, osu); refreshProfileRings(); } catch (Throwable ignored) { }
                try { loadProfileStories(false); } catch (Throwable ignored) { }
                boolean hideSeen = Boolean.TRUE.equals(d.getBoolean("hideLastSeen"));
                Long ls = d.getLong("lastSeen");
                long lastSeen = ls != null ? ls : 0;
                boolean bm = otherUid != null && (Boolean.TRUE.equals(blockedMeCache.get(otherUid)) || blockedByThem) && !myBlocks.contains(otherUid);   // حظرني: لا متصل ولا آخر ظهور
                boolean live = !bm && !hideSeen && Boolean.TRUE.equals(d.getBoolean("online")) && (System.currentTimeMillis() - lastSeen < 45000);
                TextView oSt = tv("otherHeaderStatus");
                if (oSt != null) setPfStatus(oSt, live, bm ? "لم يتم تحديد آخر ظهور" : hideSeen ? "آخر ظهور منذ فترة" : (live ? "متصل الآن" : formatLastSeen(lastSeen)));

                // الصورة (تُخفى إذا أخفاها صاحبها)
                if (!Boolean.TRUE.equals(d.getBoolean("hideAvatar"))) {
                    final String ph = firstNonEmpty(d.getString("photo"), d.getString("avatarUrl"));
                    final String reqUid = otherUid;
                    otherPhotoRaw = ph;
                    if (!ph.isEmpty() && reqUid != null && !ph.startsWith("http"))
                        loadPhotoList(reqUid, ph, l -> { if (reqUid.equals(otherUid) && heroOther != null) heroOther.setPhotoIds(heroIds(l), photoLoader()); });
                    Bitmap cachedAv = (ph.isEmpty() || reqUid == null) ? null : peerPhotos.get(reqUid);
                    if (cachedAv != null && !cachedAv.isRecycled() && sigOf(ph).equals(peerPhotoSig.get(reqUid))) {   // الصورة محفوظة ولم تتغير: بلا فك ولا تحميل
                        otherPhotoBmp = cachedAv;
                        applyOtherPhotoTo(tv("otherAvatarText"));
                    } else if (!ph.isEmpty()) {
                        new Thread(() -> {
                            Bitmap bmp = null;
                            try {
                                if (ph.startsWith("http")) {
                                    java.io.InputStream is = new java.net.URL(ph).openStream();
                                    bmp = BitmapFactory.decodeStream(is); is.close();
                                } else {
                                    String b64 = ph.contains(",") ? ph.substring(ph.indexOf(',') + 1) : ph;
                                    byte[] b = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                                    bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
                                }
                            } catch (Throwable ignored) { }
                            final Bitmap fb = bmp;
                            act.runOnUiThread(() -> {
                                if (fb == null || !reqUid.equals(otherUid)) return;
                                otherPhotoBmp = fb;
                                applyOtherPhotoTo(tv("otherAvatarText"));
                            });
                        }).start();
                    }
                }
            }

            /** صورة الطرف الآخر في رأس المحادثة (دائرية)، وإلا الحرف الأول على دائرة الثيم. */
            void applyChatPhoto() {
                TextView t = tv("chatAvatar");
                if (t == null || !chatOpen()) return;
                Bitmap b = (otherUid == null || otherUid.isEmpty()) ? null : peerPhotos.get(otherUid);
                if (b != null && !b.isRecycled()) {
                    androidx.core.graphics.drawable.RoundedBitmapDrawable rd =
                            androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(act.getResources(), b);
                    rd.setCircular(true);
                    rd.setAntiAlias(true);
                    rd.setMipMap(true);
                    b.setHasMipMap(true);
                    t.setBackground(rd);
                    t.setText("");
                } else {
                    t.setBackground(Tk.chatAvatar(t, dark));
                    t.setTextColor(dark ? 0xFF17212B : 0xFFFFFFFF);
                    String n = curChat == null ? "" : curChat;
                    t.setText(n.length() > 0 ? n.substring(0, 1) : "?");
                }
            }

            void applyOtherPhotoTo(TextView t) {
                if (t == null || otherPhotoBmp == null) return;
                androidx.core.graphics.drawable.RoundedBitmapDrawable rd =
                        androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(act.getResources(), otherPhotoBmp);
                rd.setCircular(true);
                rd.setAntiAlias(true);
                rd.setMipMap(true);
                otherPhotoBmp.setHasMipMap(true);
                t.setBackground(withRing(rd, false));
                t.setText("");
            }

            final java.util.HashMap<String, Long> chatTsMap = new java.util.HashMap<>();
            /** وقت آخر نشاط: يقبل Long/Double/Timestamp ويرجع لـ updatedAt (الـ HTML يكتب updatedAt). */
            long chatTs(Map<String, Object> m) {
                long best = 0;
                for (String k : new String[]{"lastMessageAt", "updatedAt"}) {
                    Object o = m.get(k);
                    long t = 0;
                    if (o instanceof Number) t = ((Number) o).longValue();
                    else if (o instanceof com.google.firebase.Timestamp) t = ((com.google.firebase.Timestamp) o).toDate().getTime();
                    if (t > best) best = t;
                }
                return best;
            }
            // ---------- خزن محلي لقائمة المحادثات ----------
            final java.util.HashMap<String, String> nameCache = new java.util.HashMap<>();
            final java.util.HashMap<String, Boolean> verifiedByUid = new java.util.HashMap<>();
            final java.util.HashMap<String, Boolean> devByUid = new java.util.HashMap<>();     // uid -> اسم الطرف الآخر
            final java.util.HashMap<String, String> unreadByUid = new java.util.HashMap<>();  // uid -> عدد غير المقروءة
            final java.util.HashMap<String, Long> userFetchAt = new java.util.HashMap<>();     // آخر جلب لوثيقة المستخدم من السيرفر
            final Runnable persistChatsRun = () -> {
                try {
                    org.json.JSONArray arr = new org.json.JSONArray();
                    for (String[] r : chatData) {
                        if (r == null || r.length < 5 || r[4] == null) continue;
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("name", r[0]); o.put("last", r[1]); o.put("unread", r[3]); o.put("uid", r[4]);
                        Long t = chatTsMap.get(r[4]);
                        o.put("ts", t == null ? 0L : t);
                        String cid = chatIdByUid.get(r[4]);
                        o.put("cid", cid == null ? "" : cid);
                        arr.put(o);
                    }
                    LocalDb.putChats(arr);
                    try {   // حلقات القصص تُحفظ أيضاً: تظهر الصفوف عند فتح التطبيق بشكلها النهائي فلا يُعاد بناؤها
                        org.json.JSONObject suj = new org.json.JSONObject();
                        for (String[] r : chatData) {
                            if (r == null || r.length < 5 || r[4] == null) continue;
                            Long u = storyUntil.get(r[4]);
                            if (u != null && u.longValue() > System.currentTimeMillis()) suj.put(r[4], u.longValue());
                        }
                        sp.edit().putString("cache_chat_su", suj.toString()).apply();
                    } catch (Throwable ignored) { }
                } catch (Throwable ignored) { }
            };
            /** يحفظ قائمة المحادثات بعد هدوء 800ms (تجميع الكتابات المتتالية). */
            void persistChats() { uiH.removeCallbacks(persistChatsRun); uiH.postDelayed(persistChatsRun, 800); }

            /** يعرض آخر قائمة محادثات محفوظة فوراً قبل وصول السيرفر. */
            void restoreChatsFromCache() {
                try {
                    org.json.JSONArray arr = LocalDb.getChats();
                    if (arr == null || arr.length() == 0) return;
                    chatData.clear();
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject o = arr.getJSONObject(i);
                        String uid = o.optString("uid");
                        if (uid.isEmpty()) continue;
                        String nm = o.optString("name", "?");
                        long ts = o.optLong("ts", 0L);
                        String un = o.optString("unread", "0");
                        String cid = o.optString("cid");
                        try { if (chatIsCleared(cid.isEmpty() ? getChatId(myUid, uid) : cid, ts)) continue; } catch (Throwable ignored) { }   // لا تُعاد محادثة محذوفة من الكاش
                        if (!"?".equals(nm)) nameCache.put(uid, nm);
                        unreadByUid.put(uid, un);
                        chatTsMap.put(uid, ts);
                        if (!cid.isEmpty()) chatIdByUid.put(uid, cid);
                        chatData.add(new String[]{nm, o.optString("last"), ts > 0 ? listTime(ts) : "", un, uid});
                    }
                    try {   // حلقات القصص المحفوظة
                        String sus = sp.getString("cache_chat_su", null);
                        if (sus != null) {
                            org.json.JSONObject suj = new org.json.JSONObject(sus);
                            for (String[] r : chatData) {
                                if (r.length > 4 && suj.has(r[4]) && !storyUntil.containsKey(r[4])) storyUntil.put(r[4], suj.optLong(r[4], 0L));
                            }
                        }
                    } catch (Throwable ignored) { }
                    // صور الأشخاص من القرص قبل أول بناء (ملفات صغيرة ≤256px): تُبنى الصفوف مرة واحدة بصورها كاملة بلا بناء ثانٍ عند وصول الصور
                    for (String[] r : chatData) {
                        try {
                            if (r.length < 5 || r[4] == null || peerPhotos.containsKey(r[4])) continue;
                            java.io.File af = avatarFile(r[4]), asg = avatarSigFile(r[4]);
                            if (!af.isFile() || !asg.isFile()) continue;
                            Bitmap ab = BitmapFactory.decodeFile(af.getPath());
                            String asig = readSmall(asg);
                            if (ab != null) { peerPhotos.put(r[4], ab); if (asig != null) peerPhotoSig.put(r[4], asig); }
                        } catch (Throwable ignored) { }
                    }
                    sortChats();
                    buildChats();
                } catch (Throwable ignored) { }
            }

            /** وثيقة مستخدم آخر: إن جُلبت من السيرفر قبل أقل من دقيقتين نقرأ من نسخة Firestore المحلية بدل الشبكة. */
            void fetchUserDoc(final String uid, final com.google.android.gms.tasks.OnSuccessListener<DocumentSnapshot> ok) {
                Long at = userFetchAt.get(uid);
                if (at != null && System.currentTimeMillis() - at < 120000L) {
                    db.collection("users").document(uid).get(com.google.firebase.firestore.Source.CACHE)
                        .addOnSuccessListener(ok)
                        .addOnFailureListener(e -> serverUserDoc(uid, ok));
                } else serverUserDoc(uid, ok);
            }
            void serverUserDoc(final String uid, final com.google.android.gms.tasks.OnSuccessListener<DocumentSnapshot> ok) {
                db.collection("users").document(uid).get().addOnSuccessListener(d -> {
                    userFetchAt.put(uid, System.currentTimeMillis());
                    ok.onSuccess(d);
                });
            }

            void sortChats() {
                Collections.sort(chatData, (a, b) -> {
                    Long ta = chatTsMap.get(a[4]), tb = chatTsMap.get(b[4]);
                    return Long.compare(tb == null ? 0 : tb, ta == null ? 0 : ta);
                });
            }

            /** مراقبة لحظية للرسائل غير المقروءة في محادثة واحدة (تُنشأ مرة واحدة لكل محادثة). */
            final java.util.HashMap<String, ListenerRegistration> unreadRegs = new java.util.HashMap<>();
            final java.util.HashMap<String, Boolean> sentUnreadByUid = new java.util.HashMap<>();   // otherUid -> لي رسالة غير مقروءة لديه
            final java.util.HashMap<String, Boolean> lastMineByUid = new java.util.HashMap<>();     // otherUid -> آخر رسالة في القائمة مني (تُعرض علامة ✓/✓✓)
            final java.util.HashMap<String, Boolean> lastSeenByUid = new java.util.HashMap<>();     // otherUid -> آخر رسالة في المحادثة مني وقد قُرئت فعلاً
            void watchUnread(final String chatId, final String otherId) {
                if (chatId == null || chatId.isEmpty() || unreadRegs.containsKey(chatId)) return;
                try {
                    ListenerRegistration reg = db.collection("chats").document(chatId).        collection("messages")
            .whereEqualTo("read", false)
            .limit(100)
            .addSnapshotListener((qs, err) -> {

                            if (err != null || qs == null) return;
                            int cnt = 0;
                            final long clrU = chatClearedAt(chatId);
                            boolean sentUnread = false;   // لي رسالة لم تُقرأ بعد (✓ بدل ✓✓)
                            for (DocumentSnapshot md : qs.getDocuments()) {
                                boolean mineMsg = myUid.equals(md.getString("sender")) || myUid.equals(md.getString("senderId"));
                                if (mineMsg) { if (!msgCleared(md, clrU)) sentUnread = true; }
                                else if (!msgCleared(md, clrU)) cnt++;
                            }
                            cacheIncomingText(chatId, qs);   // الرسائل النصية الواردة تُحفظ على الجهاز حتى لو لم تُفتح المحادثة
                            final String nv = String.valueOf(cnt);
                            unreadByUid.put(otherId, nv);
                            boolean changed = false;
                            Boolean oldSu = sentUnreadByUid.put(otherId, sentUnread);
                            if (oldSu == null || oldSu != sentUnread) changed = true;
                            for (int i = 0; i < chatData.size(); i++) {
                                String[] row = chatData.get(i);
                                if (row.length > 4 && row[4].equals(otherId)) {
                                    if (!row[3].equals(nv)) { row[3] = nv; changed = true; }
                                    break;
                                }
                            }
                            if (changed) { try { buildChats(); } catch (Throwable ignored) { } }
                        });
                    unreadRegs.put(chatId, reg);
                    // آخر رسالة في المحادثة: هي مصدر علامة ✓/✓✓ في القائمة (يعمل حتى مع الرسائل القديمة التي بلا حقل read)
                    ListenerRegistration regLast = db.collection("chats").document(chatId).collection("messages")
                        .orderBy("timestamp", Query.Direction.DESCENDING).limit(1)
                        .addSnapshotListener((qs, err) -> {
                            if (err != null || qs == null || qs.isEmpty()) return;
                            DocumentSnapshot ld = qs.getDocuments().get(0);
                            boolean mineLast = myUid.equals(ld.getString("sender")) || myUid.equals(ld.getString("senderId"));
                            boolean seenNow = mineLast && Boolean.TRUE.equals(ld.getBoolean("read"));
                            Boolean old = lastSeenByUid.put(otherId, seenNow);
                            if (old == null || old != seenNow) { try { buildChats(); } catch (Throwable ignored) { } }
                        });
                    unreadRegs.put(chatId + "#last", regLast);
                } catch (Throwable ignored) { }
            }

            void loadChats() {
                GroupRows.start(act, () -> { try { buildChats(); } catch (Throwable ignored) { } });
                db.collection("chats")
                    .whereArrayContains("participants", myUid)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null || snapshots == null) {
                            if (e != null) android.util.Log.e("Babylon", "loadChats failed", e);
                            return;
                        }
                        try { PushClient.onChats(act.getApplicationContext(), snapshots, myUid); } catch (Throwable ignored) { }   // يُخبر السيرفر بإرسالي ليدفع الإشعار
                        List<Map<String, Object>> temp = new ArrayList<>();
                        for (QueryDocumentSnapshot doc : snapshots) {
                            Map<String, Object> m = doc.getData();
                            m.put("__id", doc.getId());
                            temp.add(m);
                        }
                        Collections.sort(temp, (a, b) -> {
                            return Long.compare(chatTs(b), chatTs(a));
                        });
                        // تبنى القائمة الجديدة كاملةً ثم تُستبدل مرة واحدة: لا تفريغ للقائمة ولا إعادة رسم جزئية (كانت تُخفي محادثات ثم تُظهرها)
                        if (snapshots.getMetadata().isFromCache() && snapshots.isEmpty() && !chatData.isEmpty()) return;   // نتيجة محلية فارغة مؤقتة لا تمسح القائمة
                        // لقطة الخزن المحلي الناقصة (بعض المحادثات فقط) كانت تستبدل القائمة فتختفي محادثات ثم تعود حين تصل لقطة السيرفر: تُتجاهل وننتظر السيرفر
                        if (snapshots.getMetadata().isFromCache() && !chatData.isEmpty() && snapshots.size() < chatData.size()) return;
                        final boolean wasLoaded = chatsLoadedOnce;
                        if (!chatsLoadedOnce && (!snapshots.getMetadata().isFromCache() || !snapshots.isEmpty())) { chatsLoadedOnce = true; if (chatData.isEmpty()) lastChatsSig = null; }   // يوجد نسخة قديمة من الخزن المحلي: لا إعادة بناء قسرية، التحديث يُطبَّق عليها فقط إن تغيّر التوقيع (buildChatsIfChanged)   // لقطة محلية فارغة (بلا إنترنت) لا تُزيل الهيكل؛ يبقى حتى تصل بيانات حقيقية
                        final List<String[]> fresh = new ArrayList<>();
                        final List<Runnable> fetches = new ArrayList<>();
                        for (Map<String, Object> m : temp) {
                            if ("group".equals(m.get("type"))) continue;   // المجموعات لها شاشاتها (GroupListActivity)
                            Object po = m.get("participants");
                            if (!(po instanceof List)) continue;
                            List<Object> parts = (List<Object>) po;
                            String otherId = null;
                            for (Object po2 : parts) { String p = String.valueOf(po2); if (!p.equals(myUid)) { otherId = p; break; } }
                            if (otherId == null) continue;
                            final String fOtherId = otherId;
                            String lastMsg0 = m.get("lastMessage") != null ? m.get("lastMessage").toString() : "";
                            if (Boolean.TRUE.equals(m.get("lastStoryReply")) && !lastMsg0.trim().isEmpty()) {   // آخر نشاط رد على قصة (نص أو إيموجي)
                                boolean byMe = myUid.equals(String.valueOf(m.get("lastSender")));
                                lastMsg0 = (byMe ? "رداً على القصة" : "رداً على قصتك") + " \u200F\"" + lastMsg0.trim().replace('\n', ' ') + "\"\u200F";   // الجملة كلها تبدأ من نفس جهة باقي الرسائل تحت الاسم: العبارة أولاً ثم النص المقتبس بعدها (علامتا التنصيص حول النص)
                            }
                            long lastAt0 = chatTs(m);
                            boolean lastMine0 = myUid.equals(String.valueOf(m.get("lastSender")));
                            try {   // حذف «لدي فقط»: آخر رسالة متبقية تظهر مكان المحذوفة (ما دام لم تصل رسالة أحدث)
                                String ov = sp.getString("lastov_" + m.get("__id"), null);
                                if (ov != null) {
                                    String[] op = ov.split("\\|", 3);
                                    if (op.length == 3 && Long.parseLong(op[0]) == lastAt0) { lastMsg0 = op[2]; lastAt0 = Long.parseLong(op[1]); lastMine0 = false; }
                                }
                            } catch (Throwable ignored) { }
                            try {   // رسائل وهمية (حظرني): تظهر عندي كآخر رسالة إن كانت أحدث
                                String[] gl = LocalDb.lastGhost(String.valueOf(m.get("__id")));
                                if (gl != null && Long.parseLong(gl[1]) > lastAt0 && !gl[0].isEmpty()) { lastMsg0 = gl[0].replace('\n', ' '); lastAt0 = Long.parseLong(gl[1]); lastMine0 = false; }
                            } catch (Throwable ignored) { }
                            final long lastAt = lastAt0;
                            final String lastMsg = lastMsg0;
                            final String lastTime = lastAt > 0 ? listTime(lastAt) : "";
                            final String fChatId = String.valueOf(m.get("__id"));
                            chatTsMap.put(fOtherId, lastAt);
                            lastMineByUid.put(fOtherId, lastMine0);
                            chatIdByUid.put(fOtherId, fChatId);
                            { Object ca = m.get("clearedAll"); chatClearedAll.put(fChatId, ca instanceof Number ? ((Number) ca).longValue() : 0L); }
                            if (chatIsCleared(fChatId, lastAt)) continue;   // محذوفة عندي ولم يصلها جديد بعد الحذف
                            // يظهر الصف فوراً (حتى قبل جلب بيانات الطرف الآخر أو إن فشل الجلب) ثم يُحدَّث الاسم
                            boolean exists = false;
                            for (String[] r0 : fresh) if (r0[4].equals(fOtherId)) { exists = true; break; }
                            if (!exists) { String cn = nameCache.get(fOtherId); String cu = unreadByUid.get(fOtherId); fresh.add(new String[]{cn != null ? cn : "?", lastMsg, lastTime, cu != null ? cu : "0", fOtherId}); }
                            fetches.add(() -> fetchUserDoc(fOtherId, udoc -> {
                                    gateDone.add(fOtherId);   // وصلت بيانات الشخص (للبوابة)
                                    if (chatIsCleared(fChatId, lastAt)) return;
                                    String oName = udoc.exists() && udoc.getString("name") != null ? udoc.getString("name") : (nameCache.get(fOtherId) != null ? nameCache.get(fOtherId) : "?");
                                    if (!"?".equals(oName)) nameCache.put(fOtherId, oName);
                                    boolean _v = udoc.exists() && Boolean.TRUE.equals(udoc.getBoolean("isVerified"));
                                    String _em = udoc.exists() ? udoc.getString("email") : null;
                                    boolean _d = DevAccess.isDevEmail(_em) || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(fOtherId) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(fOtherId);
                                    verifiedByUid.put(fOtherId, _v); devByUid.put(fOtherId, _d);
                                    try {
                                        Long su = udoc.getLong("storyUntil");
                                        storyUntil.put(fOtherId, su != null ? su : 0L);
                                        Long lsn = udoc.getLong("lastSeen");
                                        boolean liveNow = !Boolean.TRUE.equals(udoc.getBoolean("hideLastSeen")) && Boolean.TRUE.equals(udoc.getBoolean("online"))
                                                && lsn != null && System.currentTimeMillis() - lsn < 45000;
                                        onlineMap.put(fOtherId, liveNow && !Boolean.TRUE.equals(blockedMeCache.get(fOtherId)));
                                        watchPresence(fOtherId);   // تحديث حيّ لنقطة «متصل» الخضراء
                                        if (!blockedMeCache.containsKey(fOtherId)) {   // أول مرة: نتحقق هل حظرني (يُخفي النقطة الخضراء)
                                            blockedMeCache.put(fOtherId, false);
                                            db.collection("users").document(fOtherId).collection("blocks").document(myUid).get().addOnSuccessListener(bd -> {
                                                if (bd != null && bd.exists()) { blockedMeCache.put(fOtherId, true); onlineMap.put(fOtherId, false); try { buildChats(); } catch (Throwable ignored) { } }
                                            });
                                        }
                                    } catch (Throwable ignored) { }
                                    boolean found = false;
                                    for (int i = 0; i < chatData.size(); i++) {
                                        if (chatData.get(i)[4].equals(fOtherId)) {
                                            String keepUn = chatData.get(i)[3];
                                            chatData.set(i, new String[]{oName, lastMsg, lastTime, keepUn != null ? keepUn : "0", fOtherId});
                                            found = true; break;
                                        }
                                    }
                                    if (!found) { String cu2 = unreadByUid.get(fOtherId); chatData.add(new String[]{oName, lastMsg, lastTime, cu2 != null ? cu2 : "0", fOtherId}); }
                                    sortChats();
                                    buildChatsIfChanged();
                                    try { buildStories(); } catch (Throwable ignored) { }
                                    // عدد الرسائل غير المقروءة (من الطرف الآخر): مراقبة لحظية فتظهر أزرار (الكل/غير المقروءة) فور وصول رسالة وتختفي عند قراءتها
                                    watchUnread(fChatId, fOtherId);
                                }));
                        }
                        if (!wasLoaded && chatData.isEmpty() && !fresh.isEmpty()) startChatsGate(fresh);   // لا خزن محلي: الهيكل يبقى حتى تجهز الأسماء والصور
                        chatData.clear();
                        chatData.addAll(fresh);
                        sortChats();
                        buildChatsIfChanged();   // المحفوظة محلياً ظاهرة أصلاً: لا إعادة بناء إن لم يتغيّر شيء
                        for (Runnable fr : fetches) fr.run();
                    });
            }

            String listTime(long ts) {
                java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
                b.setTimeInMillis(ts);
                if (a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR))
                    return timeLabel(ts);
                a.add(java.util.Calendar.DAY_OF_YEAR, -1);
                if (a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR))
                    return "أمس";
                return olderLabel(ts);
            }

            /**
             * تسمية الرسالة الأقدم من أمس: خلال آخر أسبوع → اسم اليوم (الأحد…السبت)، بعد ذلك → «11 نوفمبر»،
             * وبعد مرور سنة كاملة → التاريخ كاملاً «11 نوفمبر 2025».
             */
            String olderLabel(long ts) {
                java.util.Calendar now = java.util.Calendar.getInstance(), c = java.util.Calendar.getInstance();
                c.setTimeInMillis(ts);
                java.util.Calendar a = (java.util.Calendar) now.clone(), b = (java.util.Calendar) c.clone();
                for (java.util.Calendar x : new java.util.Calendar[]{a, b}) {
                    x.set(java.util.Calendar.HOUR_OF_DAY, 0); x.set(java.util.Calendar.MINUTE, 0);
                    x.set(java.util.Calendar.SECOND, 0); x.set(java.util.Calendar.MILLISECOND, 0);
                }
                long days = Math.round((a.getTimeInMillis() - b.getTimeInMillis()) / 86400000.0);
                Locale ar = new Locale("ar");
                if (days >= 0 && days < 7) return new SimpleDateFormat("EEEE", ar).format(new Date(ts));
                java.util.Calendar yearAgo = (java.util.Calendar) now.clone();
                yearAgo.add(java.util.Calendar.YEAR, -1);
                return new SimpleDateFormat(c.before(yearAgo) ? "d MMMM yyyy" : "d MMMM", ar).format(new Date(ts));
            }

            /** فتح عارض القصص: قوس ذهبي دوّار على الحلقة ثم نافذة منبثقة (launchStoryWithGlow + startViewer في الـ HTML). */
            View storySrc;   // العنصر الذي ضُغط لفتح القصة (مربع الملف): منه تنطلق القصة وتكبر
            void openStory(final String uid, final String name, final String letter, final Bitmap photo, final boolean blue, final StoryViewer.Spin av) {
                openStory(uid, name, letter, photo, blue, av, null, null);
            }

            void openStory(final String uid, final String name, final String letter, final Bitmap photo, final boolean blue, final StoryViewer.Spin av,
                           final String startId, final java.util.Set<String> playIds) {
                if (myUid == null || myUid.isEmpty() || db == null) return;
                {   // نقطة انطلاق التكبير: مركز الصورة إن كان النقر عليها، وإلا موضع النقر (عنصر الملف / اقتباس الرد)
                    float ox = tapX, oy = tapY, orad = dp(10), ow = 0f, oh = 0f;
                    View srcV = null;
                    if (av instanceof View && ((View) av).isShown() && ((View) av).getWidth() > 0) srcV = (View) av;       // دائرة (قصص المحادثات / حلقة الملف)
                    else if (storySrc != null && storySrc.isShown() && storySrc.getWidth() > 0) srcV = storySrc;            // مربع قصة في شبكة الملف الشخصي
                    storySrc = null;
                    if (srcV != null) {
                        int[] al = new int[2]; srcV.getLocationOnScreen(al);
                        ox = al[0] + srcV.getWidth() / 2f; oy = al[1] + srcV.getHeight() / 2f;
                        ow = srcV.getWidth(); oh = srcV.getHeight(); orad = Math.min(ow, oh) / 2f;
                    }
                    if (ox == 0f && oy == 0f) ox = oy = -1f;
                    StoryViewer.originX = ox; StoryViewer.originY = oy; StoryViewer.originR = orad;
                    StoryViewer.originW = ow; StoryViewer.originH = oh;
                }
                StoryViewer.launch(act, db, myUid, av, uid, name, letter, photo, blue, startId, playIds, new StoryViewer.Listener() {
                    @Override public void onClosed() { try { buildStories(); } catch (Throwable ignored) { } try { refreshProfileRings(); } catch (Throwable ignored) { } }   // لا إعادة تحميل لشبكة قصص الملف عند الخروج من قصة (كانت تسبب وميضاً)
                    @Override public void openChat(String u) { try { UI.this.openChat(name, u); } catch (Throwable ignored) { } }
                    @Override public void onStoriesChanged(long until) {
                        if (uid.equals(myUid)) myStoryUntil = until; else storyUntil.put(uid, until);
                        try { refreshProfileRings(); } catch (Throwable ignored) { }
                        try { buildStories(); } catch (Throwable ignored) { }
                        try { refreshProfileStories(); } catch (Throwable ignored) { }
                    }
                });
            }

            // ============================================================ قصص الملف الشخصي (قصصي / القصص المثبتة كما في الـ HTML)
            void refreshProfileStories() {
                loadProfileStories(true);
                if (otherUid != null && !otherUid.isEmpty()) loadProfileStories(false);
            }

            /** مطابق لـ checkUserStories / loadOtherStories في الـ HTML: قصصي = كل قصصي (النشطة + الأرشيف)، ملف الآخر = قصصه المثبتة فقط. */
            void loadProfileStories(final boolean mine) {
                final String uid = mine ? myUid : otherUid;
                if (uid == null || uid.isEmpty() || db == null) return;
                if (!mine) {   // مسح فوري لما كان معروضاً لشخص آخر
                    LinearLayout g0 = (LinearLayout) v("otherStoriesGrid");
                    if (g0 != null) g0.removeAllViews();
                    vis("textview666", true); vis("otherStoriesEmpty", false);
                }
                db.collection("stories").whereEqualTo("userId", uid).get().addOnSuccessListener(snap -> {
                    if (!mine && !uid.equals(otherUid)) return;
                    long now = System.currentTimeMillis();
                    final ArrayList<Object[]> items = new ArrayList<>();   // id, imageUrl, video, pinned, createdAt, active, expiresAt
                    for (com.google.firebase.firestore.DocumentSnapshot d : snap.getDocuments()) {
                        Long ex = d.getLong("expiresAt"), cr = d.getLong("createdAt");
                        Boolean pn = d.getBoolean("pinned"), pm = d.getBoolean("permanent");
                        boolean pinned = pn != null && pn, perm = pm != null && pm;
                        if (!mine && !pinned && !perm) continue;   // غير صاحب الملف يرى المثبّتة والدائمة فقط
                        long exv = perm ? Long.MAX_VALUE : (ex == null ? 0L : ex);   // الدائمة تُعدّ نشطة دائماً (بلا تعتيم الأرشيف)
                        String vu = d.getString("videoUrl");
                        Double du = d.getDouble("duration");
                        Long pat = d.getLong("pinnedAt");
                        items.add(new Object[]{d.getId(), d.getString("imageUrl") == null ? "" : d.getString("imageUrl"),
                                vu != null && !vu.isEmpty(), pinned, cr == null ? 0L : cr, exv > now, exv, du == null ? 0d : du.doubleValue(),
                                pat != null ? pat : (cr == null ? 0L : cr)});
                    }
                    java.util.Collections.sort(items, (a, b) -> {   // المثبّتة أولاً بترتيب التثبيت (الأقدم تثبيتاً أولاً)، ثم الباقي الأحدث أولاً
                        boolean pa = (Boolean) a[3], pb = (Boolean) b[3];
                        if (pa != pb) return pa ? -1 : 1;
                        if (pa) return Long.compare((Long) a[8], (Long) b[8]);
                        return Long.compare((Long) b[4], (Long) a[4]);
                    });
                    renderStoryGrid(mine, uid, items);
                });
            }

            /** شارة صغيرة على المربّع: أيقونة ثم نص (ارتفاع 15dp، خلفية سوداء شفافة، نص 12sp أبيض). */
            LinearLayout tileBadge(int iconRes, int iw, int ih, String text) {
                LinearLayout b = new LinearLayout(act);
                b.setOrientation(LinearLayout.HORIZONTAL);
                b.setGravity(Gravity.CENTER_VERTICAL);
                b.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                b.setBackground(shape(0x73000000, 4, 0));
                b.setPadding(dp(4), 0, dp(5), 0);
                ImageView ic = new ImageView(act);
                ic.setImageResource(iconRes);
                LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(iw, ih);
                il.setMarginEnd(dp(3));
                b.addView(ic, il);
                TextView t = new TextView(act);
                t.setText(text); t.setTextSize(12); t.setTextColor(0xFFFFFFFF); t.setIncludeFontPadding(false);
                t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                b.addView(t);
                return b;
            }

            /** مطابق لـ renderTiles: شبكة 3 أعمدة، مربعات، فجوة 2، شارة الوقت/الأرشيف يسار، دبوس يمين أعلى، شارة فيديو يمين أسفل. */
            void renderStoryGrid(final boolean mine, final String uid, final ArrayList<Object[]> items) {
                final LinearLayout grid = (LinearLayout) v(mine ? "myStoriesGrid" : "otherStoriesGrid");
                if (grid == null) return;
                grid.removeAllViews();
                if (mine) { vis("linear655", true); vis("pTabStories", true); vis("myStoriesEmpty", items.isEmpty()); }
                else { vis("textview666", true); vis("otherStoriesEmpty", items.isEmpty()); }
                if (items.isEmpty()) return;
                final java.util.HashSet<String> ids = new java.util.HashSet<>();
                for (Object[] it : items) ids.add((String) it[0]);
                final int cols = 3, gap = dp(2);
                int cw = (act.getResources().getDisplayMetrics().widthPixels - dp(4) - gap * (cols - 1)) / cols;   // 2dp حشوة على الجانبين
                final int ch = Math.round(cw * 1.25f);   // المربع الطولي 4:5 (≈118×148dp على شاشة 360dp)
                final long now = System.currentTimeMillis();
                for (int i = 0; i < items.size(); i += cols) {
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);   // أول قصة مثبّتة تبدأ من اليسار ثم التي بعدها
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, ch);
                    if (i > 0) rlp.topMargin = gap;
                    grid.addView(row, rlp);
                    BabylonFx.rise(row, 2 + i / cols);   // حركة الظهور نفسها لبقية عناصر القسم، صفاً صفاً
                    for (int c = 0; c < cols; c++) {
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ch, 1f);
                        if (c > 0) clp.setMarginStart(gap);
                        if (i + c >= items.size()) { row.addView(new View(act), clp); continue; }
                        final Object[] it = items.get(i + c);
                        final boolean video = (Boolean) it[2], pinned = (Boolean) it[3], active = (Boolean) it[5];
                        final long expires = (Long) it[6];
                        FrameLayout card = new FrameLayout(act);
                        card.setBackgroundColor(0xFF17212B);
                        final float cardR = dp(8);   // حواف منحنية 8dp (كانت 3dp) (تقصّ الصورة والشارات معاً)
                        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                            @Override public void getOutline(View vw0, android.graphics.Outline o) { o.setRoundRect(0, 0, vw0.getWidth(), vw0.getHeight(), cardR); }
                        });
                        card.setClipToOutline(true);
                        final ImageView iv = new ImageView(act);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        if (!active && !pinned) iv.setAlpha(0.5f);   // .st-old img{opacity:.5}
                        card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                        final String src = (String) it[1];
                        if (!src.isEmpty()) {
                            final int md = cw;
                            new Thread(() -> {
                                final Bitmap b = StoryViewer.fetchBitmap(src, md * 2);
                                if (b != null) act.runOnUiThread(() -> iv.setImageBitmap(b));
                            }).start();
                        }
                        final String tileSid = (String) it[0];
                        if (pinned) {   // دبوس أبيض مائل 45° أعلى اليمين بلا دائرة (ظل خفيف)
                            ImageView pi = new ImageView(act);
                            pi.setImageResource(R.drawable.ic_tile_pin);
                            pi.setRotation(45f);
                            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.TOP | Gravity.RIGHT);
                            plp.setMargins(0, dp(6), dp(6), 0);
                            card.addView(pi, plp);
                        }
                        if (!active && !pinned) {   // مؤرشفة: كتابة خفيفة في مكان دبوس التثبيت
                            TextView arch = new TextView(act);
                            arch.setText("مؤرشفة");
                            arch.setTextSize(10.5f);
                            arch.setTextColor(0xFFFFFFFF);
                            arch.setAlpha(0.78f);
                            arch.setIncludeFontPadding(false);
                            arch.setShadowLayer(dp(2), 0, dp(1), 0x99000000);
                            FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
                            alp.setMargins(0, dp(7), dp(7), 0);
                            card.addView(arch, alp);
                        }
                        final double durSec = it.length > 7 ? (Double) it[7] : 0d;
                        if (video && durSec > 0) {   // شارة المدة أسفل اليسار: ▶ 0:39
                            long ds = Math.round(durSec);
                            LinearLayout db0 = tileBadge(R.drawable.ic_tile_play, dp(7), dp(9), java.lang.String.format(java.util.Locale.US, "%d:%02d", ds / 60, ds % 60));
                            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, dp(15), Gravity.BOTTOM | Gravity.LEFT);
                            dlp.setMargins(dp(5), 0, 0, dp(4));
                            card.addView(db0, dlp);
                        }
                        if (mine) {   // شارة المشاهدات أسفل اليمين: 👁 59 (تظهر بعد جلب العدد) — لصاحب القصة فقط
                            final LinearLayout eb = tileBadge(R.drawable.ic_tile_eye, dp(12), dp(9), "0");
                            eb.setVisibility(View.GONE);
                            FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(-2, dp(15), Gravity.BOTTOM | Gravity.RIGHT);
                            elp.setMargins(0, 0, dp(5), dp(4));
                            card.addView(eb, elp);
                            final TextView et = (TextView) eb.getChildAt(1);
                            final com.google.firebase.firestore.CollectionReference vr = db.collection("stories").document(tileSid).collection("views");
                            vr.count().get(com.google.firebase.firestore.AggregateSource.SERVER).addOnSuccessListener(r -> {
                                et.setText(String.valueOf(r.getCount())); eb.setVisibility(View.VISIBLE);
                            }).addOnFailureListener(er -> vr.get().addOnSuccessListener(q -> {
                                et.setText(String.valueOf(q.size())); eb.setVisibility(View.VISIBLE);
                            }));
                        }
                        final String sid = (String) it[0];
                        card.setOnClickListener(vw -> {   // startViewer(uid, list.reverse(), index): يشغّل من الأقدم للأحدث ويبدأ من المضغوطة
                            storySrc = vw;
                            if (mine) {
                                openStory(myUid, "قصتي", userName != null && userName.length() > 0 ? userName.substring(0, 1).toUpperCase() : "?", photoBmp, false, null, sid, ids);
                            } else {
                                String nm = dispName(uid, "");
                                openStory(uid, nm, nm.length() > 0 ? nm.substring(0, 1).toUpperCase() : "?", otherPhotoBmp, StoryAvatarView.toneBlue(uid), null, sid, ids);
                            }
                        });
                        row.addView(card, clp);
                    }
                }
            }

            /** نشر قصة جديدة (مثل startStoryPublish في الـ HTML). */
            void startStoryPublish() {
                if (myUid == null || myUid.isEmpty()) return;
                storyComposer = new StoryComposer(act, db, myUid, dark, until -> {
                    if (until > 0) myStoryUntil = until;
                    toast("تم نشر القصة");
                    try { refreshProfileRings(); } catch (Throwable ignored) { }
                    try { buildStories(); } catch (Throwable ignored) { }
                    try { refreshProfileStories(); } catch (Throwable ignored) { }
                });
                storyComposer.start();
            }

            // ---- بوابة التحميل الأول: يبقى الهيكل اللامع (قائمة المحادثات + دائرة قصتي) إلى أن تُجلب الأسماء والصور في الخلفية،
            // فتظهر القائمة دفعة واحدة كاملة بأسمائها وصورها بدل «?» والحرف ثم تغيّرها بعد زوال الهيكل.
            boolean chatsGate = false;
            long chatsGateAt = 0L;
            final long uiStartMs = System.currentTimeMillis();
            final java.util.HashSet<String> gateDone = new java.util.HashSet<>();   // من وصلت وثيقة اسمه/قصته

            /** دائرة قصتي في الأعلى: هيكل لامع حتى يصل اسمي وصورتي (بحد أقصى 6 ثوانٍ كي لا يبقى بلا إنترنت). */
            boolean headerSkel() {
                if (chatsGate) return true;
                if (System.currentTimeMillis() - uiStartMs > 6000L) return false;
                return userName == null || userName.isEmpty() || (userPhoto != null && !userPhoto.isEmpty() && photoBmp == null);
            }

            final Runnable chatsGateCheck = new Runnable() {
                @Override public void run() {
                    if (!chatsGate) return;
                    boolean ready = true;
                    for (String[] r : chatData) {
                        if (r.length < 5 || r[4] == null) continue;
                        String u = r[4];
                        if (!gateDone.contains(u)) { ready = false; break; }                         // الاسم/القصة
                        if (!myBlocks.contains(u) && peerPhotoAt.get(u) == null) { ready = false; break; }   // الصورة (من القرص أو السيرفر)
                    }
                    if (ready && userName != null && !userName.isEmpty() && userPhoto != null && !userPhoto.isEmpty() && photoBmp == null
                            && System.currentTimeMillis() - chatsGateAt < 2500L) ready = false;   // صورتي أيضاً
                    if (ready || System.currentTimeMillis() - chatsGateAt > 3500L) releaseChatsGate();
                    else uiH.postDelayed(this, 80);
                }
            };

            void startChatsGate(java.util.List<String[]> fresh) {
                chatsGate = true; chatsGateAt = System.currentTimeMillis();
                gateDone.clear();
                for (String[] r : fresh) if (r.length > 4) ensurePeerPhoto(r[4]);   // الصور تُحمَّل الآن والهيكل ظاهر
                uiH.removeCallbacks(chatsGateCheck);
                uiH.postDelayed(chatsGateCheck, 80);
                try { buildStories(); } catch (Throwable ignored) { }   // دائرة قصتي تبقى هيكلاً
            }

            void releaseChatsGate() {
                if (!chatsGate) return;
                chatsGate = false;
                uiH.removeCallbacks(chatsGateCheck);
                lastChatsSig = null; lastStoriesSig = null;
                try { sortChats(); } catch (Throwable ignored) { }
                try { buildChats(); } catch (Throwable ignored) { }
                try { buildStories(); } catch (Throwable ignored) { }
            }

            void buildStories() {
                if (stories == null) return;
                lastStoriesSig = storiesSig();
                long nowMs = System.currentTimeMillis();
                ArrayList<StoriesController.Item> list = new ArrayList<>();
                StoriesController.Item me = new StoriesController.Item();
                me.uid = myUid; me.name = "قصتي"; me.me = true;
                me.letter = userName != null && userName.length() > 0 ? userName.substring(0, 1).toUpperCase() : "?";
                me.photo = photoBmp; me.blue = StoryAvatarView.toneBlue(myUid);
                me.ring = myStoryUntil > nowMs;
                me.seen = me.ring && StoryViewer.isSeen(act, myUid, myUid, myStoryUntil);
                list.add(me);
                for (String[] c : chatData) {
                    if (c.length < 5) continue;
                    Long u = storyUntil.get(c[4]);
                    if (u == null || u <= nowMs || myBlocks.contains(c[4])) continue;
                    StoriesController.Item it = new StoriesController.Item();
                    it.uid = c[4];
                    it.name = dispName(c[4], c[0]);
                    it.letter = c[0].length() > 0 ? c[0].substring(0, 1).toUpperCase() : "?";
                    it.ring = true; it.blue = StoryAvatarView.toneBlue(c[4]);
                    it.photo = peerPhotos.get(c[4]); ensurePeerPhoto(c[4]);
                    it.seen = StoryViewer.isSeen(act, myUid, c[4], u);
                    list.add(it);
                }
                boolean sk = headerSkel();
                stories.setLoading(sk);
                stories.setItems(list, dark);
                if (sk && !chatsGate) { uiH.removeCallbacks(storiesSkelTimeout); uiH.postDelayed(storiesSkelTimeout, 6100L - Math.min(6000L, System.currentTimeMillis() - uiStartMs)); }   // انتهت المهلة: أعد الرسم بلا هيكل
            }
            final Runnable storiesSkelTimeout = () -> { try { buildStories(); } catch (Throwable ignored) { } };

            // ---- صور الأشخاص في قائمة المحادثات وشريط القصص (كانت تُمرَّر null فيظهر الحرف دائماً) ----
            final java.util.HashMap<String, Bitmap> peerPhotos = new java.util.HashMap<>();
            final java.util.HashMap<String, String> peerPhotoSig = new java.util.HashMap<>();
            final java.util.HashMap<String, Long> peerPhotoAt = new java.util.HashMap<>();
            final java.util.HashSet<String> peerPhotoReq = new java.util.HashSet<>();
            Runnable peerPhotoRefresh;

            Bitmap decodePeerPhoto(String ph) {
                try {
                    byte[] b;
                    if (ph.startsWith("http")) {
                        java.io.InputStream is = new java.net.URL(ph).openStream();
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192]; int n;
                        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                        is.close(); b = bo.toByteArray();
                    } else {
                        b = android.util.Base64.decode(ph.contains(",") ? ph.substring(ph.indexOf(',') + 1) : ph, android.util.Base64.DEFAULT);
                    }
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(b, 0, b.length, o);
                    int ss = 1;
                    while (Math.min(o.outWidth, o.outHeight) / (ss * 2) >= 256) ss *= 2;   // الأفاتار صغير: لا حاجة لـ 1080px لكل صف
                    o = new BitmapFactory.Options();
                    o.inSampleSize = ss;
                    return BitmapFactory.decodeByteArray(b, 0, b.length, o);
                } catch (Throwable t) { return null; }
            }

            // ===== حفظ دائم لصور المستخدمين في ذاكرة التطبيق (media/images/avatars) =====
            static final long AVATAR_TTL = 10 * 60 * 1000L;   // لا نسأل السيرفر عن تغيّر الصورة قبل مرور 10 دقائق على آخر تحقق

            java.io.File avatarFile(String uid) { return new java.io.File(MediaFiles.avatars(), uid.replaceAll("[^A-Za-z0-9_-]", "_") + ".jpg"); }
            java.io.File avatarSigFile(String uid) { return new java.io.File(MediaFiles.avatars(), uid.replaceAll("[^A-Za-z0-9_-]", "_") + ".sig"); }

            String sigOf(String ph) {
                try {
                    byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(ph.getBytes("UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    for (byte x : h) sb.append(String.format("%02x", x));
                    return sb.toString();
                } catch (Throwable t) { return ph.length() + ":" + ph.hashCode(); }
            }

            String readSmall(java.io.File f) {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[512]; int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    in.close();
                    return bo.toString("UTF-8");
                } catch (Throwable t) { return null; }
            }

            /** يحفظ الصورة (أو علامة «بلا صورة» "-") على القرص مع بصمتها. يُستدعى من خيط خلفي. */
            void avatarSave(String uid, String sig, Bitmap bmp) {
                try {
                    java.io.File f = avatarFile(uid), sg = avatarSigFile(uid);
                    f.getParentFile().mkdirs();
                    if (bmp != null) {
                        java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                        bmp.compress(Bitmap.CompressFormat.JPEG, 92, fo);
                        fo.close();
                        if (!tmp.renameTo(f)) tmp.delete();
                    } else if (f.exists()) f.delete();
                    java.io.FileOutputStream so = new java.io.FileOutputStream(sg);
                    so.write(sig.getBytes("UTF-8")); so.close();
                } catch (Throwable ignored) { }
            }

            void avatarsClear() {
                try {
                    java.io.File[] fs = MediaFiles.avatars().listFiles();
                    if (fs != null) for (java.io.File f : fs) f.delete();
                } catch (Throwable ignored) { }
            }

            void schedulePeerRefresh() {
                if (peerPhotoRefresh == null) peerPhotoRefresh = () -> {
                    try { buildChats(); } catch (Throwable ignored) { }
                    try { buildStories(); } catch (Throwable ignored) { }
                    try { applyChatPhoto(); } catch (Throwable ignored) { }
                    try { refreshAllReactions(); } catch (Throwable ignored) { }
                };
                uiH.removeCallbacks(peerPhotoRefresh);
                uiH.postDelayed(peerPhotoRefresh, 250);
            }

            void ensurePeerPhoto(final String uid) {
                if (uid == null || uid.isEmpty() || myBlocks.contains(uid)) return;
                Long at = peerPhotoAt.get(uid);
                if (at != null && System.currentTimeMillis() - at < 120000) return;
                if (!peerPhotoReq.add(uid)) return;
                // 1) من القرص أولاً: تظهر الصورة فوراً بعد فتح التطبيق بلا انتظار الشبكة
                new Thread(() -> {
                    Bitmap b0 = null; String sg0 = null; long age0 = Long.MAX_VALUE;
                    try {
                        java.io.File f = avatarFile(uid), sg = avatarSigFile(uid);
                        if (sg.isFile()) { sg0 = readSmall(sg); age0 = System.currentTimeMillis() - sg.lastModified(); }
                        if (f.isFile()) b0 = BitmapFactory.decodeFile(f.getPath());
                    } catch (Throwable ignored) { }
                    final Bitmap fb0 = b0; final String fsg0 = sg0; final long fage0 = age0;
                    act.runOnUiThread(() -> {
                        if (fb0 != null && !peerPhotos.containsKey(uid)) {
                            peerPhotos.put(uid, fb0);
                            if (fsg0 != null) peerPhotoSig.put(uid, fsg0);
                            schedulePeerRefresh();
                        }
                        boolean known = fsg0 != null && (fb0 != null || "-".equals(fsg0));   // لدينا صورة محفوظة (أو علمنا أنه بلا صورة)
                        if (known && fage0 < AVATAR_TTL) { peerPhotoReq.remove(uid); peerPhotoAt.put(uid, System.currentTimeMillis()); return; }
                        checkPeerPhotoOnServer(uid);   // 2) التحقق من تغيّر الصورة من السيرفر (تُحمَّل فقط إن تغيّرت)
                    });
                }).start();
            }

            void checkPeerPhotoOnServer(final String uid) {
                db.collection("users").document(uid).get().addOnSuccessListener(d -> {
                    final boolean hidden = d == null || !d.exists() || Boolean.TRUE.equals(d.getBoolean("hideAvatar"));
                    final String ph = hidden ? "" : firstNonEmpty(d.getString("photo"), d.getString("avatarUrl"));
                    final String sig = ph.isEmpty() ? "-" : sigOf(ph);
                    if (sig.equals(peerPhotoSig.get(uid)) && (ph.isEmpty() || peerPhotos.containsKey(uid))) {   // لم تتغير: لا فك ولا حفظ
                        peerPhotoAt.put(uid, System.currentTimeMillis()); peerPhotoReq.remove(uid);
                        new Thread(() -> { try { avatarSigFile(uid).setLastModified(System.currentTimeMillis()); } catch (Throwable ignored) { } }).start();
                        return;
                    }
                    new Thread(() -> {
                        final Bitmap bmp = ph.isEmpty() ? null : decodePeerPhoto(ph);
                        if (ph.isEmpty() || bmp != null) avatarSave(uid, sig, bmp);   // حفظ دائم
                        act.runOnUiThread(() -> {
                            peerPhotoReq.remove(uid);
                            peerPhotoAt.put(uid, System.currentTimeMillis());
                            if (!ph.isEmpty() && bmp == null) return;
                            peerPhotoSig.put(uid, sig);
                            if (bmp != null) peerPhotos.put(uid, bmp); else peerPhotos.remove(uid);
                            schedulePeerRefresh();
                        });
                    }).start();
                }).addOnFailureListener(e -> peerPhotoReq.remove(uid));
            }

            String lastChatsSig = null, lastStoriesSig = null;
            boolean chatsLoadedOnce = false;   // وصلت أول لقطة حقيقية للمحادثات (قبلها يظهر الهيكل اللامع)
            // صفوف المحادثات المبنية: يُعاد استعمال كل صف لم تتغيّر بصمته، ولا يُبنى إلا الصف الذي تغيّر فعلاً
            java.util.HashMap<String, View> rowCache = new java.util.HashMap<>();
            java.util.HashMap<String, String> rowSigs = new java.util.HashMap<>();

            /** بصمة رخيصة لكل ما يؤثر على رسم قائمة المحادثات: تتساوى = لا حاجة لإعادة البناء (كانت تُعاد عند كل خروج فتتوقف حركة التلاشي). */
            String chatsSig() {
                try {
                    StringBuilder sb = new StringBuilder();
                    for (String[] c : chatData) sb.append(java.util.Arrays.toString(c)).append(';');
                    sb.append('|').append(getPins()).append(unreadOnly).append(chatSelMode).append(dark).append(onlineMap).append(storyUntil).append(myBlocks).append(contacts);
                    for (java.util.Map.Entry<String, Bitmap> e : peerPhotos.entrySet()) sb.append(e.getKey()).append(System.identityHashCode(e.getValue())).append(',');
                    return sb.toString();
                } catch (Throwable t) { return null; }
            }

            String storiesSig() {
                try {
                    StringBuilder sb = new StringBuilder();
                    sb.append(myStoryUntil).append(System.identityHashCode(photoBmp)).append(userName).append(storyUntil).append(myBlocks);
                    long now = System.currentTimeMillis() / 60000L;
                    sb.append(now);
                    for (java.util.Map.Entry<String, Long> e : storyUntil.entrySet()) if (e.getValue() != null && e.getValue() > System.currentTimeMillis()) sb.append(StoryViewer.isSeen(act, myUid, e.getKey(), e.getValue()));
                    if (myStoryUntil > System.currentTimeMillis()) sb.append(StoryViewer.isSeen(act, myUid, myUid, myStoryUntil));
                    for (String[] c : chatData) if (c.length > 4) sb.append(c[0]).append(System.identityHashCode(peerPhotos.get(c[4])));
                    return sb.toString();
                } catch (Throwable t) { return null; }
            }

            /** القائمة ثابتة: لا إعادة بناء إلا إن تغيّر شيء فعلاً (بصمة الحالة). */
            void buildChatsIfChanged() {
                try {
                    String sg = chatsSig();
                    if (sg != null && sg.equals(lastChatsSig)) return;
                    buildChats();
                } catch (Throwable ignored) { }
            }

            void buildChats() {
                startBlocksListener();
                LinearLayout list = (LinearLayout) v("chatList");
                if (list == null) return;
                if (chatsGate) {   // التحميل الأول: الهيكل ظاهر بينما تُجلب الأسماء والصور؛ لا صفوف بأسماء ناقصة ولا حفظ لها
                    if (!(list.getChildCount() == 1 && "skel".equals(list.getChildAt(0).getTag()))) {
                        list.removeAllViews();
                        View skv = Skeleton.chatRows(act, dark);
                        skv.setTag("skel");
                        list.addView(skv);
                    }
                    return;
                }
                lastChatsSig = chatsSig();
                persistChats();
                syncChatSelWithData();
                list.removeAllViews();   // الصفوف تُفصل فقط (تبقى حيّة في rowCache) ثم يُعاد إلحاق غير المتغيّر منها
                final java.util.HashMap<String, View> nextCache = new java.util.HashMap<>();
                final java.util.HashMap<String, String> nextSigs = new java.util.HashMap<>();
                int unreadChats = 0;
                for (String[] c : chatData) if (!c[3].equals("0")) unreadChats++;
                unreadChats += GroupRows.unreadChats();
                TextView fltUnread = tv("fltUnread");
                if (fltUnread != null) {
                    fltUnread.setText("غير المقروءة");
                    TextView cnt = tv("fltUnreadCnt");
                    if (cnt != null) {
                        cnt.setVisibility(unreadChats > 0 ? View.VISIBLE : View.GONE);
                        cnt.setText(String.valueOf(unreadChats));
                        GradientDrawable cg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFE2B83F, 0xFFB8861B});
                        cg.setCornerRadius(dp(11.5f)); cg.setStroke(dp(1), cSf());   // الإطار الأبيض أنحف بـ 1dp (2 ← 1)
                        cnt.setBackground(cg);
                    }
                }
                // أزرار (الكل) و(غير المقروءة) تظهر فقط عند وجود رسالة غير مقروءة
                View flt = v("chatFilters");
                if (flt != null) {
                    boolean show = unreadChats > 0;
                    if (!show && unreadOnly) {          // لم يعد هناك غير مقروء: نرجع لعرض الكل
                        unreadOnly = false;
                        setOn(v("fltAll"), true, "goldo");
                        setOn(v("fltUnread"), false, "goldo");
                    }
                    boolean was = flt.getVisibility() == View.VISIBLE;
                    flt.setVisibility(show ? View.VISIBLE : View.GONE);
                    if (show && !was) BabylonFx.pop(flt, 0);
                }
                final java.util.List<String> pinsNow = getPins();
                for (String[] c : orderedChats()) {
                    if (unreadOnly && c[3].equals("0")) continue;
                    final boolean hasUnread = !c[3].equals("0");
                    final String rowUid = c.length > 4 ? c[4] : "";
                    final boolean rowSel = chatSelMode && chatSel.contains(rowUid);
                    final boolean rowPinned = c.length > 4 && pinsNow.contains(chatIdOf(rowUid));
                    final String dn = c.length > 4 ? dispName(c[4], c[0]) : c[0];
                    // بصمة الصف: كل ما يؤثر على شكله. تطابقها = نُعيد الصف الجاهز بدل بنائه من جديد
                    String rsig = null;
                    if (rowUid.length() > 0) {
                        try {
                            Long su0 = storyUntil.get(rowUid);
                            boolean ring0 = su0 != null && su0 > System.currentTimeMillis();
                            rsig = java.util.Arrays.toString(c) + '|' + dn + '|' + rowSel + rowPinned + hasUnread + ring0
                                    + (ring0 ? String.valueOf(StoryViewer.isSeen(act, myUid, rowUid, su0)) : "")
                                    + '|' + System.identityHashCode(peerPhotos.get(rowUid)) + Boolean.TRUE.equals(onlineMap.get(rowUid))
                                    + '|' + dark + cSf() + cText() + FontManager.current(act) + FontManager.isBoldMode() + chatSelMode;
                        } catch (Throwable t) { rsig = null; }
                        View cached = rsig == null ? null : rowCache.get(rowUid);
                        if (cached != null && rsig.equals(rowSigs.get(rowUid)) && cached.getParent() == null) {
                            BabylonFx.reset(cached);
                            list.addView(cached);
                            nextCache.put(rowUid, cached); nextSigs.put(rowUid, rsig);
                            continue;
                        }
                    }
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);   // الترتيب مضبوط يدوياً: المحتوى يساراً والصورة في أقصى اليمين
                    row.setPadding(dp(12), dp(6.9f), dp(12), dp(6.9f));   // أنحف بـ 5dp (70.8 → 65.8)
                    row.setTag("row");
                    if (rowPinned) row.setTag(R.id.messageInput, rowUid);   // وسم كل صف مثبّت (لإعادة الترتيب بالسحب)
                    row.setClipChildren(false);
                    row.setMinimumHeight(dp(65.8f));
                    row.setElevation(0f);
                    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                    rp.bottomMargin = dp(3);                              // المسافة بين المحادثات 3dp
                    // المسافة ثابتة 3dp للمحددة وغير المحددة: تغيّرها (2dp) كان يزيح القائمة 1dp مع كل تحديد فتبدو ترتجّ
                    row.setLayoutParams(rp);
                    StoryAvatarView av = new StoryAvatarView(act);
                    boolean ringOn = c.length > 4 && storyUntil.get(c[4]) != null && storyUntil.get(c[4]) > System.currentTimeMillis();
                    final Bitmap rowPhoto = c.length > 4 ? peerPhotos.get(c[4]) : null;
                    if (c.length > 4) ensurePeerPhoto(c[4]);
                    av.set(dn.length() > 0 ? dn.substring(0, 1).toUpperCase() : "?", rowPhoto, c.length > 4 && StoryAvatarView.toneBlue(c[4]))
                      .ring(ringOn, false).online(c.length > 4 && Boolean.TRUE.equals(onlineMap.get(c[4])))
                      .theme(dark, cSf()).textSp(17f).pad(ringOn ? 5f : 0f);   // الصورة تصغر فقط عند وجود قصة (الحلقة داخل حدود الـ View فلا تُقصّ)
                    if (ringOn) {   // chatAvatarStory: الضغط على أفاتار فيه حلقة يفتح القصة
                        final StoryAvatarView fav = av; final String fUid = rowUid, fName = dn;
                        final boolean fBlue = StoryAvatarView.toneBlue(rowUid);
                        av.ring(true, StoryViewer.isSeen(act, myUid, rowUid, storyUntil.get(rowUid)));
                        av.setOnClickListener(vv -> { if (chatSelMode) { toggleChatSel(fUid); return; } openStory(fUid, fName, fName.length() > 0 ? fName.substring(0, 1).toUpperCase() : "?", rowPhoto, fBlue, fav); });
                        av.setOnLongClickListener(vv -> row.performLongClick());
                    }
                    // الأفاتار بحجم منطقة محتوى الصف نفسها (65.8 - 2*6.9 ≈ 52dp) بلا هوامش سالبة؛
                    // قطر الصورة = 52 - 2*5 = 42dp والحلقة (نصف قطر +5dp) تنتهي داخل الـ View تماماً فلا تُقصّ أبداً.
                    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(52f), dp(52f));
                    LinearLayout mid = new LinearLayout(act);
                    mid.setOrientation(LinearLayout.VERTICAL);
                    mid.setClipChildren(false);
                    LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1f);
                    mp.setMarginEnd(dp(12));   // بين المحتوى والصورة (يمين)
                    mid.setLayoutParams(mp);
                    // صف الاسم + الوقت
                    LinearLayout r1 = new LinearLayout(act);
                    r1.setOrientation(LinearLayout.HORIZONTAL);
                    r1.setGravity(Gravity.CENTER_VERTICAL);
                    TextView nm = new TextView(act);
                    boolean rowVer = Boolean.TRUE.equals(verifiedByUid.get(rowUid));
                    boolean rowDev = Boolean.TRUE.equals(devByUid.get(rowUid)) || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(rowUid) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(rowUid);
                    boolean showSeal = rowVer || rowDev;
                    nm.setText(showSeal ? withVerified(dn) : dn); if (showSeal) SearchPage.Seal.live(nm);
nm.setTextSize(16.66f); nm.setTypeface(null, android.graphics.Typeface.BOLD);
                    nm.setSingleLine(true); nm.setEllipsize(TextUtils.TruncateAt.END); nm.setTextColor(cText());
                    nm.setIncludeFontPadding(false); nm.setMinHeight(dp(20));
                    if (hasUnread) {   // محادثة فيها رسائل غير مقروءة: الاسم بخط أسود ثقيل (يبقى ثقيلاً حتى مع نمط الخط «عادي»)
                        nm.setTag("keepbold");
                        nm.setTypeface(Build.VERSION.SDK_INT >= 28 ? android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 900, false)
                                : android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD));
                        nm.setTextColor(dark ? cText() : 0xFF000000);
                    }
                    nm.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY); nm.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);   // الاسم (عربي/إنكليزي) بجانب الصورة من اليمين
                    TextView tm = new TextView(act);
                    tm.setText(c[2]); tm.setTextSize(12.5f);
                    // كما في الـ HTML: غير المقروءة ← الوقت ذهبي وسميك، والمقروءة ← رمادي بوزن عادي
                    tm.setTypeface(null, hasUnread ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                    tm.setTextColor(hasUnread ? cGold() : (dark ? 0xFF8798AA : 0xFF6B7A8C)); tm.setIncludeFontPadding(false);
                    r1.addView(tm, new LinearLayout.LayoutParams(-2, -2));   // الوقت في أقصى اليسار
                    if (Boolean.TRUE.equals(lastMineByUid.get(rowUid))) {   // آخر رسالة مني: ✓ مرسلة، ✓✓ مقروءة (على يمين الوقت)
                        // ✓✓ فقط إن أكّد السيرفر أن آخر رسالة في المحادثة (وهي مني) read==true؛ قبل وصول البيانات تبقى ✓
                        boolean seen = Boolean.TRUE.equals(lastSeenByUid.get(rowUid));
                        ImageView tk = new ImageView(act);
                        tk.setImageResource(seen ? R.drawable.ic_check_double_16 : R.drawable.ic_check_16);
                        tk.setColorFilter(seen ? cGold() : (dark ? 0xFF8798AA : 0xFF6B7A8C));
                        LinearLayout.LayoutParams tkp = new LinearLayout.LayoutParams(dp(17), dp(17));
                        tkp.setMarginStart(dp(3));
                        r1.addView(tk, tkp);
                    }
                    r1.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
                    // صف آخر رسالة + شارة غير المقروء
                    LinearLayout r2 = new LinearLayout(act);
                    r2.setOrientation(LinearLayout.HORIZONTAL);
                    r2.setGravity(Gravity.CENTER_VERTICAL);
                    r2.setMinimumHeight(dp(22.9f));
                    LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(-1, -2);
                    r2p.topMargin = dp(5);
                    TextView ls = new TextView(act);
                    final int mediaKind = MsgViews.mediaKindOf(c[1]);
                    ls.setText(mediaKind > 0 ? MsgViews.mediaLabelOf(mediaKind) : c[1]); ls.setTextSize(14.05f);
                    // كما في الـ HTML: غير المقروءة ← نص داكن بوزن 600، والمقروءة ← رمادي بوزن عادي
                    ls.setTypeface(!hasUnread ? android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
                            : Build.VERSION.SDK_INT >= 28 ? android.graphics.Typeface.create(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL), 600, false)
                            : android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                    ls.setSingleLine(true); ls.setEllipsize(TextUtils.TruncateAt.END); ls.setIncludeFontPadding(false);
                    ls.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY); ls.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);   // آخر رسالة (ومنها «رداً على القصة») من اليمين بجانب الصورة
                    ls.setTextColor(hasUnread ? (dark ? cText() : 0xFF000000) : (dark ? 0xFF8798AA : 0xFF6B7A8C));
                    if (mediaKind == 0) ls.setText(MsgViews.iconize(act, c[1], ls.getCurrentTextColor(), 15));   // 📎 ملف / 🎞 GIF → أيقونة SVG
                    if (hasUnread) {   // آخر رسالة غير مقروءة بخط أسود ثقيل
                        ls.setTag("keepbold");
                        ls.setTypeface(Build.VERSION.SDK_INT >= 28 ? android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 900, false)
                                : android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD));
                    }
                    if (mediaKind > 0) {
                        // وسائط (صوتية/صورة/مقطع): النص ثم أيقونة SVG على يساره
                        LinearLayout mw = new LinearLayout(act);
                        mw.setOrientation(LinearLayout.HORIZONTAL);
                        mw.setGravity(Gravity.CENTER_VERTICAL);
                        mw.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);   // الأيقونة يساراً ثم النص بجانب الصورة (يمين)
                        mw.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                        ImageView mi = new ImageView(act);
                        mi.setImageResource(MsgViews.mediaIconOf(mediaKind));
                        mi.setColorFilter(hasUnread ? cText() : (dark ? 0xFF8798AA : 0xFF6B7A8C));
                        LinearLayout.LayoutParams mil = new LinearLayout.LayoutParams(dp(16), dp(16));
                        mil.setMarginEnd(dp(5));
                        mw.addView(mi, mil);
                        mw.addView(ls, new LinearLayout.LayoutParams(-2, -2));
                        r2.addView(mw, new LinearLayout.LayoutParams(0, -2, 1f));
                    } else r2.addView(ls, new LinearLayout.LayoutParams(0, -2, 1f));
                    if (hasUnread) {
                        TextView b = new TextView(act);
                        int unreadN = 0; try { unreadN = Integer.parseInt(c[3].trim()); } catch (Throwable ignored) { }
                        b.setText(unreadN > 99 ? "99+" : String.valueOf(unreadN)); b.setTextSize(12.5f); b.setTypeface(null, android.graphics.Typeface.BOLD);
                        b.setGravity(Gravity.CENTER); b.setTextColor(dark ? 0xFFE4C45B : 0xFFA9780F); b.setIncludeFontPadding(false);
                        b.setMinWidth(dp(22.9f)); b.setMinHeight(dp(22.9f));
                        b.setPadding(dp(7), 0, dp(7), 0);
                        GradientDrawable bg = new GradientDrawable();   // ذهبي شفاف فقط، بلا تدرّج ولا إطار
                        bg.setColor(dark ? 0x40E4C45B : 0x38D4A017);
                        bg.setCornerRadius(dp(11.5f));
                        b.setBackground(bg);
                        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
                        bl.rightMargin = dp(8);
                        r2.addView(b, bl);
                    }
                    if (rowPinned && rowSel) {
                        // محادثة مثبّتة ومحدَّدة: خطّان أفقيان بدل الدبوس؛ ضغطة مطوّلة 0.45ث عليهما تسمح بإعادة ترتيبها بين المثبّتات فقط
                        ImageView hd = new ImageView(act);
                        hd.setImageResource(R.drawable.ic_drag_handle);
                        hd.setColorFilter(cGold());
                        hd.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                        hd.setPadding(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f));
                        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(22.9f), dp(22.9f));
                        hl.setMarginEnd(dp(6));
                        r2.addView(hd, hl);
                        attachPinDrag(hd, row, chatIdOf(rowUid));
                        attachPinDrag(row, row, chatIdOf(rowUid), 300, true);   // معاودة الضغط المطوّل (0.3ث) على المحادثة المثبّتة المحدّدة = الضغط على الخطّين: تبدأ إعادة الترتيب
                    } else if (rowPinned && !hasUnread) {
                        ImageView pi = new ImageView(act);
                        pi.setImageResource(R.drawable.ic_mm_pin);
                        pi.setColorFilter(cGold());
                        pi.setAlpha(.95f);
                        LinearLayout.LayoutParams pil = new LinearLayout.LayoutParams(dp(17), dp(17));
                        pil.setMarginEnd(dp(6));
                        r2.addView(pi, pil);
                    }
                    if (r2.getChildCount() > 1) { View lsw = r2.getChildAt(0); r2.removeViewAt(0); r2.addView(lsw); }   // الدبوس/الشارة يساراً، وآخر رسالة يميناً
                    mid.addView(r1);
                    mid.addView(r2, r2p);
                    // الأفاتار آخر عنصر (أقصى اليمين)
                    if (false) {
                        FrameLayout avf = new FrameLayout(act);
                        avf.setClipChildren(false);
                        avf.addView(av, new FrameLayout.LayoutParams(-1, -1));
                        FrameLayout chk = new FrameLayout(act);
                        GradientDrawable cg = new GradientDrawable();
                        cg.setShape(GradientDrawable.OVAL); cg.setColor(cGold()); cg.setStroke(dp(2), cSf());
                        chk.setBackground(cg);
                        ImageView ci = new ImageView(act);
                        ci.setImageResource(R.drawable.ic_sel_check);
                        chk.addView(ci, new FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER));
                        FrameLayout.LayoutParams ckp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.RIGHT | Gravity.BOTTOM);
                        ckp.rightMargin = dp(2.3f); ckp.bottomMargin = dp(2.3f);
                        avf.addView(chk, ckp);
                        row.addView(avf, ap);
                    } else { }
                    row.addView(mid);
                    row.addView(av, ap);
                    final String fName = c[0], fUid = c[4];
                    row.setOnClickListener(x -> { if (chatSelMode) toggleChatSel(fUid); else openChat(fName, fUid); });
                    row.setOnLongClickListener(x -> {
                        // لا نستدعي performHapticFeedback هنا: View يهتز تلقائياً عند إرجاع true من الضغط المطوّل (استدعاؤه يدوياً كان يسبّب اهتزازاً مزدوجاً)
                        if (!chatSelMode) enterChatSel(fUid); else toggleChatSel(fUid);
                        return true;
                    });
                    list.addView(row);
                    try {
                        String cidR = getChatId(myUid, fUid);
                        applyChatEnhancementBadges(row, cidR);
                        String ticks = resolveReceiptTicks(cidR, fUid); if (ticks == null || ticks.isEmpty()) ticks = ChatEnhancementsStore.getReceiptCache(act, cidR); else ChatEnhancementsStore.saveReceiptCache(act, cidR, ticks);
                        android.view.View oldTk = row.findViewWithTag("ce_tick_badge");
                        if (oldTk != null && oldTk.getParent() instanceof android.view.ViewGroup) {
                            ((android.view.ViewGroup) oldTk.getParent()).removeView(oldTk);
                        }
                        if (!ticks.isEmpty()) {
                            android.widget.TextView tk = new android.widget.TextView(act);
                            tk.setTag("ce_tick_badge");
                            tk.setText(ticks);
                            tk.setTextSize(11.5f);
                            tk.setTypeface(tk.getTypeface(), android.graphics.Typeface.BOLD);
                            tk.setTextColor("✓✓".equals(ticks) ? 0xFFEAB308 : 0xFF94A3B8);
                            tk.setPadding(dp(4), 0, dp(4), 0);
                            if (row.getChildCount() > 0 && row.getChildAt(Math.min(1, row.getChildCount() - 1)) instanceof android.view.ViewGroup) {
                                android.view.ViewGroup ceMid = (android.view.ViewGroup) row.getChildAt(Math.min(1, row.getChildCount() - 1));
                                android.view.View badgeStrip = ceMid.findViewWithTag("ce_badge_strip");
                                if (badgeStrip instanceof android.view.ViewGroup) {
                                    ((android.view.ViewGroup) badgeStrip).addView(tk, 0);
                                } else {
                                    ceMid.addView(tk);
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                    if (rsig != null) { nextCache.put(rowUid, row); nextSigs.put(rowUid, rsig); }
                    style(row);
                    FontManager.applyTo(act, row);   // الخط يُطبَّق قبل أول قياس: كان يُطبَّق بعد إطار فيتغير عرض الوقت وتهتز ✓ مع كل تحديد
                    chatRowPress(row);   // حركة نقر: تصغير سريع عند اللمس ثم ارتداد
                    if (rowSel) {   // التحديد: ذهبي معتم يغطي الصف بالكامل (لا تظهر النقوش خلفه) + إطار ذهبي
                        GradientDrawable sg = new GradientDrawable();
                        int selBase = cSf() | 0xFF000000;   // طبقة أساس معتمة
                        sg.setColor(androidx_blend(selBase, cGold(), 0.15f));   // الذهبي أخفّ بنسبة 50%
                        sg.setCornerRadius(dp(18)); sg.setStroke(dp(1.5f), androidx_blend(selBase, cGold(), 0.5f));
                        row.setBackground(sg);
                    }
                }
                try {   // المجموعات: تُدمج بين المحادثات حسب وقت آخر نشاط (المثبّتة أولاً)
                    java.util.List<GroupRows.G> gl = GroupRows.all();
                    if (!gl.isEmpty()) {
                        java.util.ArrayList<Long> tsl = new java.util.ArrayList<>();
                        for (String[] c2 : orderedChats()) {
                            if (unreadOnly && c2[3].equals("0")) continue;
                            boolean pn = c2.length > 4 && pinsNow.contains(chatIdOf(c2[4]));
                            Long tv = c2.length > 4 ? chatTsMap.get(c2[4]) : null;
                            tsl.add(pn ? Long.MAX_VALUE : (tv == null ? 0L : tv));
                        }
                        for (GroupRows.G g : gl) {
                            if (unreadOnly && g.unread == 0) continue;
                            View gv = GroupRows.row(act, g, dark, cText(), cGold(), unreadOnly);
                            int at = Math.min(tsl.size(), list.getChildCount());
                            for (int i = 0; i < Math.min(tsl.size(), list.getChildCount()); i++) if (tsl.get(i) < g.ts) { at = i; break; }
                            list.addView(gv, at); tsl.add(Math.min(at, tsl.size()), g.ts);
                            FontManager.applyTo(act, gv); chatRowPress(gv);
                        }
                    }
                } catch (Throwable ignored) { }
                rowCache = nextCache; rowSigs = nextSigs;   // الصفوف التي زالت من القائمة تُترك للتنظيف
                if (list.getChildCount() == 0 && !chatsLoadedOnce) {
                    list.addView(Skeleton.chatRows(act, dark));   // لم تصل القائمة بعد (لا خزن ولا سيرفر): هيكل لامع بدل «لا توجد محادثات»
                } else if (list.getChildCount() == 0) {
                    TextView e = new TextView(act);
                    e.setText("لا توجد محادثات");
                    e.setGravity(Gravity.CENTER);
                    e.setTypeface(null, android.graphics.Typeface.BOLD);
                    e.setPadding(0, dp(60), 0, 0);
                    e.setTag("m");
                    list.addView(e);
                    style(e);
                }
            }


            // =====================================================================
            //  تحديد المحادثات + التثبيت + الحذف (نسخة الـ HTML: التحديد/الحذف مثل تليجرام)
            //  التخزين: pins = [chatId] (حد أقصى 5)، cleared = {chatId: وقت الحذف} في prefs ومزامنة users/{uid}.chatState
            // =====================================================================
            String chatIdOf(String uid) {
                String id = chatIdByUid.get(uid);
                return id != null ? id : getChatId(myUid, uid);
            }

            java.util.List<String> getPins() {
                java.util.ArrayList<String> out = new java.util.ArrayList<>();
                try {
                    org.json.JSONArray a = new org.json.JSONArray(sp.getString(PIN_KEY, "[]"));
                    for (int i = 0; i < a.length() && out.size() < MAX_CHAT_PINS; i++) out.add(a.getString(i));   // حدّ أقصى 5 حتى للبيانات القديمة المحفوظة
                } catch (Throwable ignored) { }
                return out;
            }

            void setPins(java.util.List<String> l) {
                try { sp.edit().putString(PIN_KEY, new org.json.JSONArray(l).toString()).apply(); } catch (Throwable ignored) { }
                syncChatStateToCloud();
            }

            java.util.HashMap<String, Long> getCleared() {
                if (clrMem == null) {
                    clrMem = new java.util.HashMap<>();
                    try {
                        org.json.JSONObject o = new org.json.JSONObject(sp.getString(CLR_KEY, "{}"));
                        java.util.Iterator<String> it = o.keys();
                        while (it.hasNext()) { String k = it.next(); clrMem.put(k, o.optLong(k, 0L)); }
                    } catch (Throwable ignored) { }
                }
                return clrMem;
            }

            void setClearedLocal(java.util.Map<String, Long> m) {
                clrMem = new java.util.HashMap<>(m);
                try {
                    org.json.JSONObject o = new org.json.JSONObject();
                    for (java.util.Map.Entry<String, Long> e : m.entrySet()) o.put(e.getKey(), e.getValue().longValue());
                    sp.edit().putString(CLR_KEY, o.toString()).apply();
                } catch (Throwable ignored) { }
            }

            /** chatClearedAt: الأكبر بين وقت حذفي المحلي وclearedAll الذي كتبه الطرف الآخر. */
            long chatClearedAt(String chatId) {
                Long l = getCleared().get(chatId), a = chatClearedAll.get(chatId);
                return Math.max(l == null ? 0L : l, a == null ? 0L : a);
            }

            boolean chatIsCleared(String chatId, long lastAt) {
                long c = chatClearedAt(chatId);
                return c > 0 && lastAt <= c;
            }

            long msgTs(DocumentSnapshot d) {
                try { Long t = d.getLong("timestamp"); if (t != null) return t; } catch (Throwable ignored) { }
                try { Long t = d.getLong("createdAt"); if (t != null) return t; } catch (Throwable ignored) { }
                return 0L;
            }

            boolean msgCleared(DocumentSnapshot d, long clr) {
                if (clr <= 0) return false;
                long t = msgTs(d);
                return t > 0 && t <= clr;
            }

            void syncChatStateToCloud() {
                if (chatStateRun != null) uiH.removeCallbacks(chatStateRun);
                chatStateRun = () -> {
                    try {
                        java.util.Map<String, Object> cs = new java.util.HashMap<>();
                        cs.put("pins", new ArrayList<>(getPins()));
                        cs.put("cleared", new java.util.HashMap<>(getCleared()));
                        java.util.Map<String, Object> up = new java.util.HashMap<>();
                        up.put("chatState", cs);
                        db.collection("users").document(myUid).set(up, com.google.firebase.firestore.SetOptions.merge());
                    } catch (Throwable ignored) { }
                };
                uiH.postDelayed(chatStateRun, 900);
            }

            /** syncChatStateFromUser: مرة واحدة عند تحميل ملفي — التثبيت إن كان المحلي فارغاً، والحذف بالأكبر. */
            void syncChatStateFromUser(DocumentSnapshot doc) {
                if (chatStateLoaded || doc == null) return;
                chatStateLoaded = true;
                try {
                    Object cso = doc.get("chatState");
                    if (!(cso instanceof Map)) return;
                    Map<?, ?> cs = (Map<?, ?>) cso;
                    Object po = cs.get("pins");
                    if (po instanceof List && getPins().isEmpty()) {
                        java.util.ArrayList<String> np = new java.util.ArrayList<>();
                        for (Object o : (List<?>) po) { if (np.size() >= MAX_CHAT_PINS) break; np.add(String.valueOf(o)); }
                        sp.edit().putString(PIN_KEY, new org.json.JSONArray(np).toString()).apply();
                    }
                    Object co = cs.get("cleared");
                    if (co instanceof Map) {
                        java.util.HashMap<String, Long> c = new java.util.HashMap<>(getCleared());
                        for (Map.Entry<?, ?> e : ((Map<?, ?>) co).entrySet()) {
                            String k = String.valueOf(e.getKey());
                            long v = e.getValue() instanceof Number ? ((Number) e.getValue()).longValue() : 0L;
                            Long cur = c.get(k);
                            c.put(k, Math.max(cur == null ? 0L : cur, v));
                        }
                        setClearedLocal(c);
                    }
                    pruneClearedChats();
                    buildChats();
                    buildStories();
                } catch (Throwable ignored) { }
            }

            /** يزيل من chatData كل محادثة لم يصلها شيء بعد وقت حذفها. */
            void pruneClearedChats() {
                for (java.util.Iterator<String[]> it = chatData.iterator(); it.hasNext(); ) {
                    String[] c = it.next();
                    if (c.length < 5) continue;
                    Long ts = chatTsMap.get(c[4]);
                    if (chatIsCleared(chatIdOf(c[4]), ts == null ? 0L : ts)) it.remove();
                }
            }

            /** reorderChatListItems: المثبّتة أولاً بترتيب التثبيت ثم الباقي بترتيب آخر نشاط. */
            // ---- إعادة ترتيب المحادثات المثبّتة بالسحب (ضغطة مطوّلة 0.45ث على مقبض الخطّين) ----
            void attachPinDrag(final View handle, final View row, final String chatId) { attachPinDrag(handle, row, chatId, 450, false); }

            /** pass=true (الضغط على الصف نفسه): اللمس يمرّ للصف (نقر/تمرير) إلى أن تبدأ حركة السحب بعد delayMs. */
            void attachPinDrag(final View handle, final View row, final String chatId, final int delayMs, final boolean pass) {
                final android.os.Handler hh = new android.os.Handler(android.os.Looper.getMainLooper());
                final int slop = android.view.ViewConfiguration.get(act).getScaledTouchSlop();
                final float[] st = new float[2];            // downRawY, lastTranslationApplied
                final boolean[] drag = {false};
                final int[] idx = {0, 0};                  // di (الأصلي), t (الهدف)
                final java.util.ArrayList<View> pr = new java.util.ArrayList<>();
                final Runnable start = () -> {
                    pr.clear();
                    LinearLayout lst = (LinearLayout) row.getParent();
                    for (int i = 0; i < lst.getChildCount(); i++) {
                        View c = lst.getChildAt(i);
                        if ("row".equals(c.getTag()) && c.getTag(R.id.messageInput) != null) pr.add(c);
                    }
                    idx[0] = pr.indexOf(row); idx[1] = idx[0];
                    if (idx[0] < 0 || pr.size() < 2) return;   // محادثة مثبّتة وحيدة: لا شيء لترتيبه
                    drag[0] = true;
                    if (pass) { row.cancelLongPress(); row.setPressed(false); }   // لا يُحسب الضغط المطوّل تحديداً/إلغاء تحديد بعد بدء السحب
                    try { handle.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) { }
                    for (android.view.ViewParent p = handle.getParent(); p != null; p = p.getParent()) p.requestDisallowInterceptTouchEvent(true);
                    row.setTranslationZ(dp(8)); row.setScaleX(1.02f); row.setScaleY(1.02f);
                };
                handle.setOnTouchListener((vw, e) -> {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            st[0] = e.getRawY(); drag[0] = false;
                            hh.postDelayed(start, delayMs);
                            return !pass;
                        case MotionEvent.ACTION_MOVE: {
                            float dy = e.getRawY() - st[0];
                            if (!drag[0]) { if (Math.abs(dy) > slop) hh.removeCallbacks(start); return !pass; }
                            float minDy = pr.get(0).getTop() - row.getTop();
                            float maxDy = pr.get(pr.size() - 1).getTop() - row.getTop();
                            dy = Math.max(minDy, Math.min(maxDy, dy));
                            row.setTranslationY(dy);
                            float c = row.getTop() + row.getHeight() / 2f + dy;
                            int di = idx[0], t = di;
                            for (int k = 0; k < pr.size(); k++) {
                                if (k == di) continue;
                                View o = pr.get(k);
                                float oc = o.getTop() + o.getHeight() / 2f;
                                // الحدّ الأقصى للسحب يجعل مركز الصف المسحوب يساوي مركز أول/آخر مثبّتة تماماً، فكان الشرط الصارم (<, >)
                                // لا يتحقق أبداً ولا يصل الصف للأعلى/الأسفل؛ لذا نقبل التساوي مع هامش 1px.
                                if (k < di && c <= oc + 1f) t = Math.min(t, k);
                                if (k > di && c >= oc - 1f) t = Math.max(t, k);
                            }
                            idx[1] = t;
                            ViewGroup.LayoutParams rlp0 = row.getLayoutParams();
                            float slot = row.getHeight() + (rlp0 instanceof ViewGroup.MarginLayoutParams ? ((ViewGroup.MarginLayoutParams) rlp0).bottomMargin : dp(3));   // الفاصل الفعلي بين الصفوف
                            for (int k = 0; k < pr.size(); k++) {
                                if (k == di) continue;
                                float ty = (k > di && k <= t) ? -slot : (k < di && k >= t) ? slot : 0f;
                                pr.get(k).animate().translationY(ty).setDuration(120).start();
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL: {
                            hh.removeCallbacks(start);
                            if (!drag[0]) return !pass;
                            drag[0] = false;
                            final int di = idx[0], t = idx[1];
                            final boolean commit = e.getActionMasked() == MotionEvent.ACTION_UP && t != di;
                            final Runnable finish = () -> {
                                for (View o : pr) { o.animate().cancel(); o.setTranslationY(0f); }
                                row.setTranslationZ(0f); row.setScaleX(1f); row.setScaleY(1f);
                                if (commit) {
                                    // ترتيب المثبّتات الظاهرة الجديد، ثم دمجه في قائمة التثبيت الكاملة (الظاهرة فقط تُعاد ترتيبها)
                                    java.util.ArrayList<String> vis = new java.util.ArrayList<>();
                                    for (View o : pr) vis.add(chatIdOfRowUid(o));
                                    String moved = vis.remove(di);
                                    vis.add(t, moved);
                                    java.util.List<String> full = getPins();
                                    java.util.ArrayList<String> np = new java.util.ArrayList<>(full);
                                    int vi = 0;
                                    for (int i2 = 0; i2 < np.size(); i2++) if (vis.contains(np.get(i2)) && vi < vis.size()) np.set(i2, vis.get(vi++));
                                    setPins(np);
                                }
                                buildChats();
                            };
                            if (commit) {
                                // المحادثة المسحوبة تستقرّ في مكانها الجديد والأخرى تبقى منزاحة مكانها، ثم يُعاد البناء بلا قفزة
                                View tv = pr.get(t);
                                float fy = t < di ? tv.getTop() - row.getTop() : tv.getTop() + tv.getHeight() - row.getTop() - row.getHeight();
                                row.animate().translationY(fy).scaleX(1f).scaleY(1f).setDuration(150)
                                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(() -> hh.post(finish)).start();
                            } else hh.post(finish);   // إعادة بناء القائمة خارج معالجة اللمس نفسها (حذف الصف وهو يستقبل اللمس يفسد قائمة الأبناء)
                            return true;
                        }
                    }
                    return !pass;
                });
            }

            String chatIdOfRowUid(View row) {
                Object u = row.getTag(R.id.messageInput);
                return u == null ? "" : chatIdOf(String.valueOf(u));
            }

            java.util.List<String[]> orderedChats() {
                final java.util.List<String> pins = getPins();
                java.util.ArrayList<String[]> l = new java.util.ArrayList<>(chatData);
                Collections.sort(l, (a, b) -> {
                    int pa = a.length > 4 ? pins.indexOf(chatIdOf(a[4])) : -1;
                    int pb = b.length > 4 ? pins.indexOf(chatIdOf(b[4])) : -1;
                    if ((pa >= 0) != (pb >= 0)) return pa >= 0 ? -1 : 1;
                    if (pa >= 0) return Integer.compare(pa, pb);
                    return 0;
                });
                return l;
            }

            // ---- التحديد ----
            void enterChatSel(String uid) {
                chatSelMode = true;
                chatSel.clear(); chatSel.add(uid);
                if (stories != null) stories.freeze(true);   // شريط التحديد يغطي القصص ولا يُدخَل إليها أثناء التحديد
                ensureChatSelBar();
                updateChatSelBar();
                View mh = v("mainHeader");
                if (chatSelBar != null && mh != null && mh.getHeight() > 0) {   // شريط التحديد بارتفاع الهيدر نفسه: لا قفزة في القائمة عند التبديل
                    ViewGroup.LayoutParams slp = chatSelBar.getLayoutParams();
                    if (slp != null && slp.height != mh.getHeight()) { slp.height = mh.getHeight(); chatSelBar.setLayoutParams(slp); }
                }
                if (mh != null) mh.setVisibility(View.GONE);
                if (chatSelBar != null) { BabylonFx.reset(chatSelBar); chatSelBar.setVisibility(View.VISIBLE); }   // بلا انزلاق/تلاشٍ
                buildChats();
            }

            void toggleChatSel(String uid) {
                if (!chatSel.remove(uid)) chatSel.add(uid);
                if (chatSel.isEmpty()) exitChatSel(true);
                else { updateChatSelBar(); buildChats(); }
            }

            void exitChatSel(boolean rebuild) {
                boolean was = chatSelMode;
                chatSelMode = false;
                chatSel.clear();
                if (stories != null) stories.freeze(false);
                if (chatSelBar != null) chatSelBar.setVisibility(View.GONE);
                View mh = v("mainHeader");
                if (was && mh != null && "homeView".equals(curPage) && !chatOpen()) {
                    mh.setVisibility(View.VISIBLE);
                    BabylonFx.reset(mh);   // رجوع الهيدر بلا حركة
                }
                if (rebuild && was) buildChats();
            }

            /** إن اختفت محادثة محددة من القائمة (حُذفت من الطرف الآخر مثلاً) تُزال من التحديد. */
            void syncChatSelWithData() {
                if (!chatSelMode) return;
                java.util.HashSet<String> have = new java.util.HashSet<>();
                for (String[] c : chatData) if (c.length > 4) have.add(c[4]);
                chatSel.retainAll(have);
                if (chatSel.isEmpty()) exitChatSel(false);
                else updateChatSelBar();
            }

            void updateChatSelBar() {
                if (chatSelCountTv != null) { chatSelCountTv.setText(chatSel.size() + " من المحادثات"); chatSelCountTv.setTextColor(cGold()); }
                // إطار ذهبي مربع بحواف 2dp حول ✕ والتثبيت والحذف (يُحدَّث لون الإطار مع الثيم)
                if (chatSelXIv != null) chatSelXIv.setBackground(goldFrame());
                if (chatSelDelIv != null) chatSelDelIv.setBackground(goldFrame());
                if (chatSelPinIv != null) {
                    chatSelPinIv.setBackground(goldFrame());
                    chatSelPinIv.setVisibility(chatSel.size() >= 2 ? View.GONE : View.VISIBLE);   // التثبيت لمحادثة واحدة فقط
                }
                // كل عناصر الشريط ذهبية في النهاري والليلي (تُحدَّث عند كل تحديث تحسباً لتبديل الثيم)
                if (chatSelXIv != null) chatSelXIv.setColorFilter(cGold());
                if (chatSelDelIv != null) chatSelDelIv.setColorFilter(cGold());
                if (chatSelPinIv != null) chatSelPinIv.setColorFilter(cGold());
                if (chatSelBar != null) chatSelBar.setBackground(null);   // شفاف: تظهر الرسمة الثابتة خلفه
                if (chatSelPinIv != null) {
                    java.util.List<String> pins = getPins();
                    boolean all = !chatSel.isEmpty();
                    for (String u : chatSel) if (!pins.contains(chatIdOf(u))) { all = false; break; }
                    chatSelPinIv.setImageResource(all ? R.drawable.ic_sel_unpin : R.drawable.ic_sel_pin);
                    chatSelPinIv.setContentDescription(all ? "إلغاء التثبيت" : "تثبيت");
                }
            }

            /** #selBar في الـ HTML: ✕ + العدد عند البداية، وعند النهاية تثبيت | حذف (أحمر). يحلّ محل mainHeader. */
            void ensureChatSelBar() {
                if (chatSelBar != null) return;
                View mh = v("mainHeader");
                if (mh == null || !(mh.getParent() instanceof LinearLayout)) return;
                LinearLayout par = (LinearLayout) mh.getParent();
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), 0, dp(12), 0);

                // الغلاف: يحمل لون الخلفية ويُظهر العدد في منتصف الشريط تماماً (بغض النظر عن أزرار الطرفين)
                FrameLayout wrap = new FrameLayout(act);
                wrap.setTag("homepat");   // شريط التحديد يحل محل الهيدر: شفاف فوق الرسمة الثابتة
                wrap.setBackground(null);
                wrap.setVisibility(View.GONE);

                chatSelXIv = noBg(selIcon(R.drawable.ic_mm_x, cGold(), cSf(), "إلغاء التحديد", () -> exitChatSel(true)));
                row.addView(chatSelXIv, new LinearLayout.LayoutParams(dp(34), dp(34)));   // مربعات الشريط أصغر بـ 3dp (37 ← 34)

                chatSelCountTv = new TextView(act);
                chatSelCountTv.setTextSize(17);   // «من المحادثات» أصغر بـ 2 (19 ← 17) chatSelCountTv.setTextColor(cGold());
                chatSelCountTv.setTypeface(null, android.graphics.Typeface.BOLD);
                chatSelCountTv.setIncludeFontPadding(false);
                chatSelCountTv.setGravity(Gravity.CENTER);
                row.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));   // فاصل يدفع أزرار النهاية

                chatSelPinIv = noBg(selIcon(R.drawable.ic_sel_pin, cGold(), goldA(0x1F), "تثبيت", this::selPinChats));
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(34), dp(34));
                pl.setMarginEnd(dp(8));
                row.addView(chatSelPinIv, pl);

                chatSelDelIv = noBg(selIcon(R.drawable.ic_sel_trash, cGold(), goldA(0x1F), "حذف", this::selDeleteChats));
                row.addView(chatSelDelIv, new LinearLayout.LayoutParams(dp(34), dp(34)));

                // أيقونات الشريط (إلغاء/تثبيت/حذف) أصغر بـ 3dp: الرمز 22dp ← 19dp داخل نفس الإطار 42dp
                for (ImageView si : new ImageView[]{chatSelXIv, chatSelPinIv, chatSelDelIv}) si.setPadding(dp(7f), dp(7f), dp(7f), dp(7f));   // الرمز أكبر بـ 1dp (19 ← 20) داخل المربع 34dp
                wrap.addView(row, new FrameLayout.LayoutParams(-1, -1));
                wrap.addView(chatSelCountTv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
                // العدد يتوسّط المساحة الفارغة بين ✕ والأزرار الظاهرة، ويزاح يميناً/يساراً بانزلاق ناعم عند إخفاء/إظهار التثبيت
                final boolean[] placed = {false};
                final ImageView xRef = chatSelXIv;
                row.addOnLayoutChangeListener((vw, l, t, r, bt, ol, ot, or2, ob) -> {
                    int minL = Integer.MAX_VALUE, maxR = Integer.MIN_VALUE;
                    for (int k = 0; k < row.getChildCount(); k++) {
                        View c = row.getChildAt(k);
                        if (c == xRef || c.getVisibility() == View.GONE || !(c instanceof ImageView)) continue;
                        minL = Math.min(minL, c.getLeft()); maxR = Math.max(maxR, c.getRight());
                    }
                    if (minL == Integer.MAX_VALUE || xRef.getWidth() == 0) return;
                    int spanL, spanR;
                    if (xRef.getRight() <= minL) { spanL = xRef.getRight(); spanR = minL; }   // ✕ على اليسار
                    else { spanL = maxR; spanR = xRef.getLeft(); }                            // ✕ على اليمين
                    float target = (spanL + spanR) / 2f - row.getWidth() / 2f;
                    chatSelCountTv.animate().cancel();
                    if (!placed[0]) { chatSelCountTv.setTranslationX(target); placed[0] = true; }
                    else chatSelCountTv.animate().translationX(target).setDuration(180)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
                });
                par.addView(wrap, par.indexOfChild(mh), new LinearLayout.LayoutParams(-1, dp(62)));
                chatSelBar = wrap;
            }

            // ---- التثبيت (selPin) ----
            void selPinChats() {
                java.util.ArrayList<String> ids = new java.util.ArrayList<>();
                for (String u : chatSel) ids.add(chatIdOf(u));
                if (ids.isEmpty()) return;
                java.util.List<String> pins = getPins();
                if (pins.containsAll(ids)) {
                    pins.removeAll(ids);
                    setPins(pins);
                } else {
                    java.util.ArrayList<String> np = new java.util.ArrayList<>(pins);
                    for (String id : ids) if (!np.contains(id)) np.add(0, id);
                    if (np.size() > MAX_CHAT_PINS) {
                        toast("يمكنك تثبيت " + MAX_CHAT_PINS + " محادثات كحد أقصى");
                        return;
                    }
                    setPins(np);
                }
                exitChatSel(true);
            }

            // ---- الحذف (selDelete / openDeleteChatsDialog / deleteChats) ----
            String chatNameOfUid(String uid) {
                for (String[] c : chatData) if (c.length > 4 && c[4].equals(uid)) return dispName(uid, c[0]);
                return "المستخدم";
            }

            void selDeleteChats() {
                if (chatSel.isEmpty()) return;
                final java.util.ArrayList<String> uids = new java.util.ArrayList<>(chatSel);
                final boolean one = uids.size() == 1;
                final String name = one ? chatNameOfUid(uids.get(0)) : "";
                MsgMenu.showChatDelete(act, dark,
                        one ? "حذف المحادثة" : "حذف " + uids.size() + " محادثات",
                        one ? "هل تريد حذف المحادثة مع " : "هل تريد حذف المحادثات المحددة؟",
                        name,
                        (one ? "؟" : "") + " لا يمكن التراجع عن هذا الإجراء.",
                        one ? "حذف أيضاً عند " + name : "حذف أيضاً عند الطرف الآخر",
                        both -> deleteChats(uids, both));
            }

            void deleteChats(java.util.List<String> uids, boolean both) {
                long now = System.currentTimeMillis();
                java.util.HashMap<String, Long> cl = new java.util.HashMap<>(getCleared());
                final java.util.HashMap<String, Long> stamps = new java.util.HashMap<>();
                java.util.List<String> pins = getPins();
                for (String u : uids) {
                    String cid = chatIdOf(u);
                    Long ts = chatTsMap.get(u);
                    long stamp = Math.max(now, ts == null ? 0L : ts);
                    cl.put(cid, stamp); stamps.put(cid, stamp);
                    pins.remove(cid);
                }
                setClearedLocal(cl);
                setPins(pins);                                   // يزامن chatState (التثبيت + الحذف) مع السحابة
                for (java.util.Iterator<String[]> it = chatData.iterator(); it.hasNext(); ) {
                    String[] c = it.next();
                    if (c.length > 4 && uids.contains(c[4])) it.remove();
                }
                // تنظيف النسخ المحلية للمحادثات المحذوفة (كاش الرسائل + الرسائل الوهمية + المخفية + تجاوز آخر رسالة)
                for (String cid : stamps.keySet()) {
                    try { LocalDb.removeChat(cid); } catch (Throwable ignored) { }
                    sessions.remove(cid);
                    try { sp.edit().remove("hidden_msgs_" + cid).remove("lastov_" + cid).apply(); } catch (Throwable ignored) { }
                }
                exitChatSel(false);
                buildChats();
                try { buildStories(); } catch (Throwable ignored) { }
                if (!both) return;
                delFailShown = false;
                for (final java.util.Map.Entry<String, Long> e : stamps.entrySet()) deleteChatForAll(e.getKey(), e.getValue());
            }

            boolean delFailShown = false;

            /** يبلّغ المستخدم بسبب فشل الحذف عند الطرف الآخر (مرة واحدة) بدل الفشل الصامت. */
            void delFail(Exception e) {
                if (delFailShown) return;
                delFailShown = true;
                boolean perm = e instanceof com.google.firebase.firestore.FirebaseFirestoreException
                        && ((com.google.firebase.firestore.FirebaseFirestoreException) e).getCode() == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED;
                toast(perm ? "حُذفت عندك فقط: قواعد Firestore لا تسمح بالحذف عند الطرف الآخر"
                           : "حُذفت عندك فقط: تعذر الحذف عند الطرف الآخر، تحقق من الاتصال");
                android.util.Log.e("Babylon", "delete chat for all failed", e);
            }

            /**
             * حذف محادثة عند الطرفين:
             *  1) clearedAll في مستند المحادثة: يخفيها فوراً عند الطرف الآخر حتى لو فشل باقي الحذف.
             *  2) حذف كل الرسائل على دفعات (إن رفضت القواعد حذف رسائل الغير تُحذف رسائلي فقط).
             *  3) إن حُذفت كل الرسائل فعلاً يُحذف مستند المحادثة نفسه فتختفي من قائمة الطرف الآخر نهائياً.
             */
            void deleteChatForAll(final String cid, final long stamp) {
                java.util.Map<String, Object> d = new java.util.HashMap<>();
                d.put("clearedAll", stamp);
                db.collection("chats").document(cid).set(d, com.google.firebase.firestore.SetOptions.merge()).addOnCompleteListener(t -> {
                    final boolean flagOk = t.isSuccessful();
                    if (!flagOk) delFail(t.getException());
                    purgeChatMessages(cid, 0, 0, all -> {
                        if (!all) { if (!flagOk) delFail(null); return; }
                        db.collection("chats").document(cid).delete().addOnFailureListener(er -> { if (!flagOk) delFail(er); });
                    });
                });
            }

            /** purgeChatMessages: يحذف رسائل المحادثة على دفعات 400؛ done(true) فقط إن حُذف الكل، وإلا done(false) (حذف رسائلي فقط أو فشل). */
            void purgeChatMessages(final String cid, final int mode, final int round, final com.google.android.gms.tasks.OnSuccessListener<Boolean> done) {
                if (round >= 250) { done.onSuccess(false); return; }
                Query q = db.collection("chats").document(cid).collection("messages").limit(400);
                if (mode == 1) q = q.whereEqualTo("sender", myUid);
                else if (mode == 2) q = q.whereEqualTo("senderId", myUid);
                q.get().addOnSuccessListener(qs -> {
                    if (qs.isEmpty()) {
                        if (mode == 1) purgeChatMessages(cid, 2, 0, done); else done.onSuccess(mode == 0);
                        return;
                    }
                    com.google.firebase.firestore.WriteBatch b = db.batch();
                    for (DocumentSnapshot d : qs.getDocuments()) b.delete(d.getReference());
                    b.commit().addOnSuccessListener(x -> purgeChatMessages(cid, mode, round + 1, done))
                        .addOnFailureListener(er -> { if (mode == 0) purgeChatMessages(cid, 1, 0, done); else { delFail(er); done.onSuccess(false); } });
                }).addOnFailureListener(er -> { if (mode == 0) purgeChatMessages(cid, 1, 0, done); else { delFail(er); done.onSuccess(false); } });
            }

            void deleteChatMessages(String chatId, Runnable onDone) {
                db.collection("chats").document(chatId).collection("messages")
                    .get().addOnSuccessListener(qs -> {
                        com.google.firebase.firestore.WriteBatch batch = db.batch();
                        for (QueryDocumentSnapshot d : qs) batch.delete(d.getReference());
                        batch.commit().addOnCompleteListener(t -> { if (onDone != null) onDone.run(); });
                    }).addOnFailureListener(e -> { if (onDone != null) onDone.run(); });
            }

            void setFilter(boolean un) {
                unreadOnly = un;
                setOn(v("fltAll"), !un, "goldo");
                setOn(v("fltUnread"), un, "goldo");
                buildChats();
            }

            String getChatId(String u1, String u2) {
                return u1.compareTo(u2) < 0 ? u1 + "_" + u2 : u2 + "_" + u1;
            }

            /** حركة نقر لصف المحادثة عبر StateListAnimator (لا تتعارض مع مستمعات اللمس/السحب/الضغط المطوّل). */
            void chatRowPress(final View row) {
                try {
                    android.animation.StateListAnimator sla = new android.animation.StateListAnimator();
                    android.animation.ObjectAnimator down = android.animation.ObjectAnimator.ofPropertyValuesHolder(row,
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f),
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f));
                    down.setDuration(70);
                    android.animation.ObjectAnimator up = android.animation.ObjectAnimator.ofPropertyValuesHolder(row,
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f));
                    up.setDuration(140);
                    up.setInterpolator(new android.view.animation.OvershootInterpolator(1.6f));
                    sla.addState(new int[]{android.R.attr.state_pressed}, down);
                    sla.addState(new int[]{}, up);
                    row.setStateListAnimator(sla);
                } catch (Throwable ignored) { }
            }


            /* CHAT_ENHANCEMENTS_V1 */

            String resolveReceiptTicks(final String chatId, final String otherUid) {
                try {
                    if (myUid == null || myUid.isEmpty() || chatId == null || chatId.isEmpty()) return "";
                    java.util.Map<?, ?> mapObj = null;
                    String foundField = null;
                    for (String fname : new String[]{"lastChatMetaById", "chatMetaById", "lastMsgByChat", "chatLastMeta", "lastMsgMeta"}) {
                        try {
                            java.lang.reflect.Field f = this.getClass().getDeclaredField(fname);
                            f.setAccessible(true);
                            Object val = f.get(this);
                            if (val instanceof java.util.Map) {
                                Object entry = ((java.util.Map<?, ?>) val).get(chatId);
                                if (entry instanceof java.util.Map) {
                                    mapObj = (java.util.Map<?, ?>) entry;
                                    foundField = fname;
                                    break;
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    if (mapObj == null) {
                        return ChatEnhancementsStore.getReceiptCache(act, chatId);
                    }
                    Object senderObj = mapObj.get("lastSender");
                    if (senderObj == null) senderObj = mapObj.get("senderId");
                    if (senderObj == null) return ChatEnhancementsStore.getReceiptCache(act, chatId);
                    if (!myUid.equals(String.valueOf(senderObj))) {
                        ChatEnhancementsStore.saveReceiptCache(act, chatId, "");
                        return "";
                    }

                    boolean seen = false;
                    for (String k : new String[]{"seen", "read", "isRead", "seenByPeer"}) {
                        Object v = mapObj.get(k);
                        if (Boolean.TRUE.equals(v) || "true".equalsIgnoreCase(String.valueOf(v))) {
                            seen = true;
                            break;
                        }
                    }
                    if (!seen && otherUid != null && !otherUid.isEmpty()) {
                        for (String k : new String[]{"seenBy", "readBy"}) {
                            Object v = mapObj.get(k);
                            if (v instanceof java.util.Collection && ((java.util.Collection<?>) v).contains(otherUid)) {
                                seen = true;
                                break;
                            }
                            if (v instanceof java.util.Map && ((java.util.Map<?, ?>) v).containsKey(otherUid)) {
                                seen = true;
                                break;
                            }
                        }
                    }
                    String ticks = seen ? "✓✓" : "✓";
                    ChatEnhancementsStore.saveReceiptCache(act, chatId, ticks);
                    return ticks;
                } catch (Throwable ignored) {
                    return ChatEnhancementsStore.getReceiptCache(act, chatId);
                }
            }


            void refreshChatsListNow() {
                try {
                    try { loadChats(); } catch (Throwable ignored) {}
                } catch (Throwable ignored) {}
            }

            android.graphics.drawable.Drawable pinVectorDrawable(int color, int sizeDp) {
                final float s = dp(sizeDp);
                return new android.graphics.drawable.Drawable() {
                    @Override public void draw(android.graphics.Canvas c) {
                        android.graphics.Rect b = getBounds();
                        float cx = b.exactCenterX(), cy = b.exactCenterY();
                        float r = Math.min(b.width(), b.height()) * 0.42f;
                        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                        paint.setColor(color);
                        paint.setStyle(android.graphics.Paint.Style.STROKE);
                        paint.setStrokeWidth(Math.max(2f, r * 0.22f));
                        paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                        paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);

                        c.save();
                        c.rotate(-35f, cx, cy);
                        // رأس الدبوس
                        android.graphics.RectF head = new android.graphics.RectF(cx - r * 0.42f, cy - r * 0.82f, cx + r * 0.42f, cy - r * 0.15f);
                        c.drawRoundRect(head, r * 0.2f, r * 0.2f, paint);
                        // قاعدة الدبوس
                        c.drawLine(cx - r * 0.65f, cy - r * 0.15f, cx + r * 0.65f, cy - r * 0.15f, paint);
                        // إبرة التثبيت
                        c.drawLine(cx, cy - r * 0.15f, cx, cy + r * 0.88f, paint);
                        c.restore();
                    }
                    @Override public void setAlpha(int a) {}
                    @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
                    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
                    @Override public int getIntrinsicWidth() { return (int) s; }
                    @Override public int getIntrinsicHeight() { return (int) s; }
                };
            }

            void applyChatEnhancementBadges(final android.view.ViewGroup row, final String chatId) {
                try {
                    if (row == null || chatId == null || chatId.isEmpty()) return;
                    android.view.View old = row.findViewWithTag("ce_badge_strip");
                    if (old != null) row.removeView(old);

                    boolean pinned = ChatEnhancementsStore.isPinned(act, chatId);
                    String draft = ChatEnhancementsStore.getDraft(act, chatId);
                    if (!pinned && draft.isEmpty()) return;

                    android.widget.LinearLayout strip = new android.widget.LinearLayout(act);
                    strip.setTag("ce_badge_strip");
                    strip.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                    strip.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    strip.setPadding(dp(4), dp(2), dp(4), dp(2));

                    if (pinned) {
                        android.widget.ImageView pinIc = new android.widget.ImageView(act);
                        pinIc.setImageDrawable(pinVectorDrawable(0xFFEAB308, 15));
                        android.widget.LinearLayout.LayoutParams icLp = new android.widget.LinearLayout.LayoutParams(dp(15), dp(15));
                        icLp.rightMargin = dp(4);
                        strip.addView(pinIc, icLp);

                        android.widget.TextView pinTv = new android.widget.TextView(act);
                        pinTv.setText("مثبت");
                        pinTv.setTextColor(0xFFEAB308);
                        pinTv.setTextSize(10.5f);
                        pinTv.setTypeface(pinTv.getTypeface(), android.graphics.Typeface.BOLD);
                        strip.addView(pinTv);
                    }

                    if (!draft.isEmpty()) {
                        android.widget.TextView drTv = new android.widget.TextView(act);
                        String shortDraft = draft.length() > 18 ? draft.substring(0, 18) + "…" : draft;
                        drTv.setText("مسودة: " + shortDraft);
                        drTv.setTextColor(0xFFF59E0B);
                        drTv.setTextSize(10.5f);
                        drTv.setPadding(dp(6), 0, dp(4), 0);
                        strip.addView(drTv);
                    }

                    if (row.getChildCount() > 0) {
                        android.view.View mid = row.getChildAt(Math.min(1, row.getChildCount() - 1));
                        if (mid instanceof android.view.ViewGroup) {
                            ((android.view.ViewGroup) mid).addView(strip);
                            return;
                        }
                    }
                    row.addView(strip);
                } catch (Throwable ignored) {}
            }

            void saveCurrentDraft() {
                try {
                    if (currentChatId == null || currentChatId.isEmpty()) return;
                    android.view.View iv = v("msgInput");
                    if (iv instanceof android.widget.EditText) {
                        String txt = ((android.widget.EditText) iv).getText().toString();
                        ChatEnhancementsStore.saveDraft(act, currentChatId, txt);
                    }
                } catch (Throwable ignored) {}
            }

            void restoreCurrentDraft(String cid) {
                try {
                    if (cid == null || cid.isEmpty()) return;
                    android.view.View iv = v("msgInput");
                    if (iv instanceof android.widget.EditText) {
                        String draft = ChatEnhancementsStore.getDraft(act, cid);
                        android.widget.EditText et = (android.widget.EditText) iv;
                        if (!draft.isEmpty() && et.getText().toString().trim().isEmpty()) {
                            et.setText(draft);
                            et.setSelection(draft.length());
                        }
                    }
                } catch (Throwable ignored) {}
            }

            void showChatQuickSheet(final String fName, final String fUid) {
                try {
                    final String cid = getChatId(myUid, fUid);

                    boolean dark = true;
                    try {
                        int bg = cBg();
                        double lum = (0.299 * android.graphics.Color.red(bg)
                                    + 0.587 * android.graphics.Color.green(bg)
                                    + 0.114 * android.graphics.Color.blue(bg)) / 255.0;
                        dark = lum < 0.5;
                    } catch (Throwable ignored) {}

                    int sheetBg = dark ? 0xFF141A24 : 0xFFFFFFFF;
                    int rowBg = dark ? 0xFF1C2432 : 0xFFF8FAFC;
                    int strokeCol = dark ? 0xFF2B374B : 0xFFE2E8F0;
                    int textCol = dark ? 0xFFF8FAFC : 0xFF0F172A;
                    int mutedCol = dark ? 0xFF94A3B8 : 0xFF64748B;
                    int goldCol = 0xFFEAB308;

                    final android.app.Dialog dlg = new android.app.Dialog(act, android.R.style.Theme_Translucent_NoTitleBar);
                    dlg.setCancelable(true);
                    dlg.setCanceledOnTouchOutside(true);

                    android.widget.FrameLayout root = new android.widget.FrameLayout(act);
                    root.setBackgroundColor(0x99000000);
                    root.setOnClickListener(v -> dlg.dismiss());

                    android.graphics.drawable.GradientDrawable panelBg = new android.graphics.drawable.GradientDrawable();
                    panelBg.setColor(sheetBg);
                    float r = dp(24);
                    panelBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
                    panelBg.setStroke(dp(1), dark ? 0x55EAB308 : strokeCol);

                    android.widget.LinearLayout panel = new android.widget.LinearLayout(act);
                    panel.setOrientation(android.widget.LinearLayout.VERTICAL);
                    panel.setBackground(panelBg);
                    panel.setPadding(dp(16), dp(12), dp(16), dp(24));
                    panel.setOnClickListener(v -> {});

                    android.view.View handle = new android.view.View(act);
                    android.graphics.drawable.GradientDrawable hBg = new android.graphics.drawable.GradientDrawable();
                    hBg.setColor(mutedCol);
                    hBg.setCornerRadius(dp(4));
                    handle.setBackground(hBg);
                    android.widget.LinearLayout.LayoutParams hLp = new android.widget.LinearLayout.LayoutParams(dp(42), dp(4));
                    hLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                    hLp.bottomMargin = dp(14);
                    panel.addView(handle, hLp);

                    android.widget.TextView title = new android.widget.TextView(act);
                    title.setText(fName == null || fName.isEmpty() ? "خيارات المحادثة" : fName);
                    title.setTextColor(textCol);
                    title.setTextSize(17f);
                    title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
                    title.setPadding(dp(4), 0, dp(4), dp(12));
                    panel.addView(title);

                    final android.widget.LinearLayout listBox = new android.widget.LinearLayout(act);
                    listBox.setOrientation(android.widget.LinearLayout.VERTICAL);
                    panel.addView(listBox);

                    final Runnable[] rebuildRef = new Runnable[1];
                    rebuildRef[0] = new Runnable() {
                        @Override public void run() {
                            listBox.removeAllViews();
                            boolean pinned = ChatEnhancementsStore.isPinned(act, cid);
                            String muteLbl = ChatEnhancementsStore.muteLabel(act, cid);

                            java.util.ArrayList<String[]> opts = new java.util.ArrayList<>();
                            opts.add(new String[]{
                                "pin",
                                pinned ? "إلغاء تثبيت المحادثة" : "تثبيت المحادثة",
                                pinned ? "مثبتة في الأعلى" : "الحد الأقصى 3 محادثات",
                                pinned ? "📌" : "☆"
                            });
                            if (!muteLbl.isEmpty()) {
                                opts.add(new String[]{"unmute", "إلغاء الكتم", muteLbl, "🔔"});
                            }
                            opts.add(new String[]{"sel", "تحديد متعدد", "اختيار أكثر من محادثة", "☑"});

                            for (final String[] o : opts) {
                                android.widget.LinearLayout item = new android.widget.LinearLayout(act);
                                item.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                                item.setGravity(android.view.Gravity.CENTER_VERTICAL);
                                item.setPadding(dp(14), dp(12), dp(14), dp(12));

                                android.graphics.drawable.GradientDrawable iBg = new android.graphics.drawable.GradientDrawable();
                                iBg.setColor(rowBg);
                                iBg.setCornerRadius(dp(16));
                                boolean isPinActive = "pin".equals(o[0]) && pinned;
                                boolean isMuteActive = "unmute".equals(o[0]);
                                iBg.setStroke(dp(1), isPinActive ? 0x88EAB308 : strokeCol);
                                item.setBackground(iBg);

                                android.widget.LinearLayout tx = new android.widget.LinearLayout(act);
                                tx.setOrientation(android.widget.LinearLayout.VERTICAL);

                                android.widget.TextView lbl = new android.widget.TextView(act);
                                lbl.setText(o[1]);
                                lbl.setTextColor(isPinActive ? goldCol : (isMuteActive ? 0xFFF59E0B : textCol));
                                lbl.setTextSize(15f);
                                lbl.setTypeface(lbl.getTypeface(), android.graphics.Typeface.BOLD);
                                tx.addView(lbl);

                                android.widget.TextView sub = new android.widget.TextView(act);
                                sub.setText(o[2]);
                                sub.setTextColor(mutedCol);
                                sub.setTextSize(12f);
                                tx.addView(sub);

                                item.addView(tx, new android.widget.LinearLayout.LayoutParams(0, -2, 1f));

                                android.widget.TextView badge = new android.widget.TextView(act);
                                badge.setText(o[3]);
                                badge.setTextColor("pin".equals(o[0]) ? goldCol : mutedCol);
                                badge.setTextSize(14f);
                                badge.setTypeface(badge.getTypeface(), android.graphics.Typeface.BOLD);
                                item.addView(badge);

                                android.widget.LinearLayout.LayoutParams iLp = new android.widget.LinearLayout.LayoutParams(-1, -2);
                                iLp.bottomMargin = dp(8);
                                listBox.addView(item, iLp);

                                item.setOnClickListener(v -> {
                                    String actKey = o[0];
                                    if ("pin".equals(actKey)) {
                                        boolean nowPinned = ChatEnhancementsStore.togglePin(act, cid);
                                        if (!nowPinned && !ChatEnhancementsStore.isPinned(act, cid)) {
                                            toast("الحد الأقصى 3 محادثات مثبتة");
                                        } else {
                                            toast(nowPinned ? "تم تثبيت المحادثة" : "تم إلغاء التثبيت");
                                        }
                                        refreshChatsListNow();
                                        rebuildRef[0].run();
                                    } else if ("m1".equals(actKey)) {
                                        ChatEnhancementsStore.setMuteForHours(act, cid, 1);
                                        toast("تم الكتم لمدة ساعة");
                                        refreshChatsListNow();
                                        rebuildRef[0].run();
                                    } else if ("m8".equals(actKey)) {
                                        ChatEnhancementsStore.setMuteForHours(act, cid, 8);
                                        toast("تم الكتم لمدة 8 ساعات");
                                        refreshChatsListNow();
                                        rebuildRef[0].run();
                                    } else if ("m24".equals(actKey)) {
                                        ChatEnhancementsStore.setMuteForHours(act, cid, 24);
                                        toast("تم الكتم لمدة 24 ساعة");
                                        refreshChatsListNow();
                                        rebuildRef[0].run();
                                    } else if ("unmute".equals(actKey)) {
                                        ChatEnhancementsStore.setMuteForHours(act, cid, 0);
                                        toast("تم إلغاء الكتم");
                                        refreshChatsListNow();
                                        rebuildRef[0].run();
                                    } else {
                                        dlg.dismiss();
                                        if (!chatSelMode) enterChatSel(fUid); else toggleChatSel(fUid);
                                    }
                                });
                            }
                        }
                    };
                    rebuildRef[0].run();

                    android.widget.FrameLayout.LayoutParams pLp = new android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM);
                    root.addView(panel, pLp);

                    dlg.setContentView(root);
                    dlg.show();
                } catch (Throwable ignored) {
                    if (!chatSelMode) enterChatSel(fUid); else toggleChatSel(fUid);
                }
            }

            void openChat(String name, String uid) {
                if (stories != null) stories.collapseNow();   // دخول محادثة يطوي القصص
                if (chatSelMode) exitChatSel(false);
                { View mpv = v("mainPage"); if (mpv != null) { mpv.animate().cancel(); mpv.setAlpha(1f); } }   // إن أُلغي تلاشي الخروج بدخول محادثة أخرى
                BabylonFx.chatFoldBegin();   // الرسائل تنتظر انتهاء حركة طيّ الصفحة ثم تظهر بتلاشٍ ناعم
                otherUid = uid; otherName = name; curChat = name;
                startBlocksListener(); blocked = uid != null && myBlocks.contains(uid); blockedByThem = false; otherOrigName = name == null ? "" : name; muted = isMutedUid(uid);
                TextView chatTitle = tv("chatTitle");
                { String _n = dispName(uid, name); boolean _v = Boolean.TRUE.equals(verifiedByUid.get(uid)) || Boolean.TRUE.equals(devByUid.get(uid)) || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(uid) || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(uid); if (chatTitle != null) { applyHeaderSeal(chatTitle, _n, _v); } }
                TextView chatAv = tv("chatAvatar");
                if (chatAv != null) chatAv.setText(name.length() > 0 ? name.substring(0, 1) : "?");
                ensurePeerPhoto(uid);   // صورة المستخدم في رأس المحادثة
                TextView chatSub = tv("chatSub");
                if (chatSub != null) chatSub.setText("\u200B");
                listenChatPresence(uid);
                clearSel();
                saveCurrentDraft(); if (!currentChatId.isEmpty()) stashSession();   // انتقال مباشر من محادثة مفتوحة: تبقى فقاعاتها كما هي
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) { msgArea.removeAllViews(); msgArea.animate().cancel(); msgArea.setAlpha(1f); }
                renderedMsgIds.clear(); lastDayKey = ""; daySeps.clear(); msgViewsById.clear(); msgMeta.clear();
                hideEmptyChat();   // حالة «لا توجد رسائل» تُقرَّر من جديد بعد تحميل هذه المحادثة
                olderTok++; olderQ.clear();   // دفعات رسائل قديمة معلّقة لمحادثة سابقة
                localTok++; localPaging = false; prependBusy = false; chatWinStart = -1L;
                msgRetry = 0;
                playingHandle = null;   // فقاعاتها القديمة أُزيلت؛ التشغيل يستمر ويُعاد ربطه عند رسم رسالتها
                pins = new ArrayList<>(); pinIdx = -1; renderPinnedBar();
                cancelReply();
                closeChatSearch();
                parkRecording();   // لا حذف: يُحفظ تسجيل المحادثة السابقة بدل إلغائه
                vis("recordingBar", false);

                if (messagesListener != null) messagesListener.remove();

                currentChatId = getChatId(myUid, uid);
                final String openCid = currentChatId;
                Notifier.setOpenChat(openCid); Notifier.cancelChat(act, openCid);   // محادثة مفتوحة: لا إشعارات لها، ويُزال إشعارها الظاهر
                sessionRestored = restoreSession(openCid);   // فقاعاتها المبنية سابقاً تعود كما هي: لا قراءة من القاعدة ولا إعادة بناء
                // تحميل الرسائل بعد أول إطار: النقر يفتح المحادثة وتبدأ الحركة فوراً دون انتظار قراءة الخزن ورسم الفقاعات
                // بعد رسم أول إطار فعلاً (Choreographer) لا مجرد post: كان قراءة الخزن ورسم 50 فقاعة يحجبان الخيط الرئيسي فتبقى القائمة معلّقة قبل الدخول
                final int gen = ++openGen;
                uiH.post(() -> { if (gen == openGen && openCid.equals(currentChatId)) loadMessages(openCid); });   // فوراً: القراءة المحلية في خيط خلفي أصلاً
                restoreRecording(currentChatId);
                restoreCurrentDraft(currentChatId);   // تعود الصوتية المسجّلة إن وُجدت
                listenPins(currentChatId);
                vis("chatView", true);
                wideShowPh(false);
                applyChatPhoto();
                final View cv = v("chatView");
                syncBars();
                vpPlace();   // الشريط العائم ينتقل إلى رأس المحادثة
                if (cv != null) BabylonFx.chatGrowNow(cv, v("chatTopBar"), v("chatBottomBar"));
                applyChatBlockUi();
                checkBlockedByThem(uid);
                boolean localReady = false;   // التاريخ كله محفوظ على الجهاز: الرسائل تظهر من القاعدة مباشرة، فلا هيكل تحميل ولا شعور بتحميل جديد
                if (!sessionRestored) { try { localReady = LocalDb.isComplete(openCid); } catch (Throwable ignored) { } }
                chatOpenedAt = android.os.SystemClock.uptimeMillis();
                if (sessionRestored || localReady) hideMsgSkeletonNow(); else showMsgSkeleton();   // الهيكل اللامع فقط لمحادثة لم تُنزَّل بعد
                hideOlderSkelNow(); startOlderSkelWatch();
            }

            String mediaQuote = null;   // اقتباس رد لرسالة صورة/صوتية قيد الرسم
            long chatStick = 0L;
            boolean chatUserTouched = false;   // لمس المستخدم المحادثة: توقّف عن التثبيت أسفلها
            boolean stickInstalled = false;

            /** يُظهر المحادثة عند آخر رسالة مباشرة (بدون وميض البداية): المحتوى مخفي حتى يكتمل أول رسم ثم يُنزَّل للأسفل. */
            void revealChatBottom() {
                final View ms = v("messagesScroll"), area = v("messagesArea");
                if (!(ms instanceof ScrollView) || area == null) return;
                hideMsgSkeleton();   // ظهر المحتوى (أو تأكد أنه فارغ)
                chatStick = 0L;   // أُزيلت مهلة التثبيت (8 ثوانٍ): النزول لآخر رسالة مرة واحدة عند الدخول فقط
                chatUserTouched = false;
                final android.view.ViewTreeObserver vto = ms.getViewTreeObserver();
                vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                    @Override public boolean onPreDraw() {
                        android.view.ViewTreeObserver o = ms.getViewTreeObserver();
                        if (o.isAlive()) o.removeOnPreDrawListener(this);
                        View c0 = ((ScrollView) ms).getChildAt(0);
                        if (c0 != null) ((ScrollView) ms).scrollTo(0, Math.max(0, c0.getHeight() + ms.getPaddingTop() + ms.getPaddingBottom() - ms.getHeight()));
                        // لا نُصفّر الشفافية إن كانت الرسائل ظاهرة أصلاً (كان هذا سبب الوميض عند وصول السيرفر)
                        if (area.getAlpha() < 1f) area.animate().alpha(1f).setDuration(20).start();
                        return true;
                    }
                });
                ms.invalidate();
            }

            /** الرسالة التي يقع الارتفاع y ضمن صفّها (مع هوامشها) في messagesArea؛ null إن كان فوق فاصل/ملصق نظام. */
            View msgAtY(ViewGroup area, float y) {
                View best = null; float bd = Float.MAX_VALUE;
                for (int i = 0; i < area.getChildCount(); i++) {
                    View c = area.getChildAt(i);
                    if (c.getVisibility() != View.VISIBLE || !msgViewsById.containsValue(c)) continue;
                    ViewGroup.LayoutParams lp = c.getLayoutParams();
                    int mt = lp instanceof ViewGroup.MarginLayoutParams ? ((ViewGroup.MarginLayoutParams) lp).topMargin : 0;
                    int mb = lp instanceof ViewGroup.MarginLayoutParams ? ((ViewGroup.MarginLayoutParams) lp).bottomMargin : 0;
                    float top = c.getTop() - mt, bot = c.getBottom() + mb;
                    if (y < top || y > bot) continue;
                    float d = Math.abs(y - (c.getTop() + c.getBottom()) / 2f);
                    if (d < bd) { bd = d; best = c; }
                }
                return best;
            }

            void loadMessages(String chatId) {
                final boolean[] firstSnap = {true};
                final boolean[] localFull = {false};   // خزن هذه المحادثة المحلي كامل (نُزّل التاريخ كله سابقاً)
                {   // أخفِ الرسائل حتى يكتمل التحميل الأول (لا وميض ولا قفزة من أول المحادثة)
                    final View ms0 = v("messagesScroll"), area0 = v("messagesArea");
                    if (area0 != null) area0.setAlpha(0f);
                    if (!stickInstalled && area0 != null && ms0 instanceof ScrollView) {
                        stickInstalled = true;
                        ((ScrollView) ms0).setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);   // لا قفز تلقائي إلى رسالة بعينها
                        ms0.setOnTouchListener((vw, ev) -> { if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) chatUserTouched = true; return false; });
                        // النقر/الضغط المطوّل على الجهة الفارغة المقابلة للرسالة = النقر/الضغط المطوّل على الرسالة نفسها
                        final float[] blankY = new float[1];
                        area0.setOnTouchListener((vw, ev) -> { if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) blankY[0] = ev.getY(); return false; });
                        area0.setOnClickListener(x -> { View m = msgAtY((ViewGroup) area0, blankY[0]); if (m != null) m.performClick(); });   // أثناء التحديد: النقر على مكان فارغ لا يُلغي التحديد
                        ms0.setOnClickListener(x -> { /* التحديد يبقى عند النقر في مكان فارغ */ });   // الفراغ خارج منطقة الرسائل (أسفلها/حولها)
                        area0.setOnLongClickListener(x -> { View m = msgAtY((ViewGroup) area0, blankY[0]); return m != null && m.performLongClick(); });
                        area0.setHapticFeedbackEnabled(false);
                        area0.addOnLayoutChangeListener((vv, l, t, r, b, ol, ot, orr, ob) -> {
                            // أي نموّ في ارتفاع الرسائل (إيموجي يكتمل قياسه، تفاعل جديد، رسالة جديدة) وأنا عند أسفل المحادثة: ابقَ عند الأسفل
                            // (كان الإيموجي والتفاعلات يكبّران المحتوى بعد النزول فيبقى آخر رسالة تحت شريط الكتابة)
                            boolean follow = false;
                            int growth = (b - t) - (ob - ot);
                            if (growth > 0 && (ob - ot) > 0) {
                                View cc = ((ScrollView) ms0).getChildAt(0);
                                if (cc != null) {
                                    int oldContent = cc.getHeight() - growth;
                                    follow = ms0.getScrollY() + ms0.getHeight() >= oldContent - dp(60);
                                }
                            }
                            if ((System.currentTimeMillis() < chatStick && !chatUserTouched) || follow) {
                                View c0 = ((ScrollView) ms0).getChildAt(0);
                                if (c0 != null) ((ScrollView) ms0).scrollTo(0, Math.max(0, c0.getHeight() + ms0.getPaddingTop() + ms0.getPaddingBottom() - ms0.getHeight()));
                            }
                        });
                    }
                    uiH.postDelayed(() -> { View a1 = v("messagesArea"); if (a1 != null && a1.getAlpha() < 1f) a1.animate().alpha(1f).setDuration(20).start(); }, 600);
                }
                MsgViews.storyOpen = (bv, sid, byMe) -> {   // اقتباس «رد على القصة»: يفتح القصة نفسها
                    if (selecting) { if (bv != null) toggleSel(bv); return; }
                    final String owner = byMe ? otherUid : myUid;   // رددتُ أنا => القصة للطرف الآخر؛ ردّ هو => القصة قصتي
                    if (owner == null || owner.isEmpty() || sid == null || sid.isEmpty()) return;
                    java.util.Set<String> ids = new java.util.HashSet<>();
                    ids.add(sid);
                    if (owner.equals(myUid)) {
                        openStory(myUid, "قصتي", userName != null && userName.length() > 0 ? userName.substring(0, 1).toUpperCase() : "?", photoBmp, false, null, sid, ids);
                    } else {
                        String nm = dispName(owner, "");
                        openStory(owner, nm, nm.length() > 0 ? nm.substring(0, 1).toUpperCase() : "?", otherPhotoBmp, StoryAvatarView.toneBlue(owner), null, sid, ids);
                    }
                };
                MsgViews.replyJump = (bv, rid) -> {
                    if (selecting) { toggleSel(bv); return; }
                    jumpToMsg(rid);
                };
                final com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> onSnap = (snapshots, e) -> {
                        if (e != null || snapshots == null) return;
                        // لقطة محلية فارغة مؤقتة: انتظر لقطة السيرفر لتُعدّ «الأولى»، وإلا تُرسم كل الرسائل كأنها جديدة (حركة ظهور لكل رسالة) بلا كشف سلس
                        if (firstSnap[0] && snapshots.isEmpty() && snapshots.getMetadata().isFromCache()) return;
                        final boolean wasFirst = firstSnap[0];
                        firstSnap[0] = false;
                        if (wasFirst && chatId.equals(currentChatId)) { loadedChatId = chatId; uiH.postDelayed(() -> syncEmptyChat(), 250); }   // اكتمل الرسم الأول: تصلح الجلسة للحفظ، ويُعرَض «أرسل أول رسالة» إن كانت فارغة
                        final boolean hadCache = !cacheRenderedIds.isEmpty();
                        final java.util.HashSet<String> cacheIdsSnap = new java.util.HashSet<>(cacheRenderedIds);   // reconcile يفرّغ المجموعة قبل الحلقة: نحتفظ بنسخة لمزامنة التفاعلات/القراءة
                        final boolean rebuilt = hadCache && reconcileCachedMsgs(snapshots);
                        final java.util.ArrayList<DocumentSnapshot> fresh = new java.util.ArrayList<>();   // رسائل اللقطة الأولى الجديدة (تُرسم أحدثها فوراً والباقي على دفعات)
                        final boolean liveBatch = !wasFirst && !rebuilt;
                        // getDocumentChanges() الافتراضي يتجاهل تغيّرات الميتا (انتقال hasPendingWrites من true إلى false عند تأكيد السيرفر)، فتبقى علامة الساعة؛ INCLUDE يُصدرها كـ MODIFIED
                        beginRenderBatch(chatId);
                    try {
for (DocumentChange dc : snapshots.getDocumentChanges(com.google.firebase.firestore.MetadataChanges.INCLUDE)) {
                            if (dc.getType() == DocumentChange.Type.REMOVED) {
                                olderQ.remove(dc.getDocument().getId());
                                removeMsgView(dc.getDocument().getId(), null);
                                continue;
                            }
                            if (dc.getType() == DocumentChange.Type.MODIFIED) {
                                DocumentSnapshot md = dc.getDocument();
                                View mv = msgViewsById.get(md.getId());
                                // MetadataChanges.INCLUDE يُصدر MODIFIED لكل الرسائل عند وصول تأكيد السيرفر: أعِد الرسم فقط إن تغيّر المحتوى فعلاً (وإلا ترمش التفاعلات والعلامات)
                                if (mv == null && olderQ.containsKey(md.getId())) olderQ.put(md.getId(), OlderItem.of(md));   // رسالة قديمة لم تُرسم بعد: احتفظ بأحدث بياناتها
                                if (mv != null && !reactSame(md.getId(), md.get("reactions"))) applyReactions(md.getId(), mv, md.get("reactions"));
                                if (mv != null) { Object[] mm0 = msgMeta.get(md.getId()); if (mm0 != null && ("image".equals(mm0[0]) || "video".equals(mm0[0]))) refreshMediaCaption(md.getId(), md.getString("caption")); }   // تعديل وصف الصورة/الفيديو
                                if (sfxPendingSend.contains(md.getId()) && !md.getMetadata().hasPendingWrites()) { sfxPendingSend.remove(md.getId()); ClickSfx.send(act, sp); }   // الصوت عند ظهور ✓ فقط
                                if (mv != null && myUid.equals(md.getString("sender"))) {
                                    boolean rd = Boolean.TRUE.equals(md.getBoolean("read"));
                                    setTickIfChanged(md.getId(), mv, rd ? MsgViews.READ : (md.getMetadata().hasPendingWrites() ? MsgViews.WAIT : MsgViews.SENT));
                                }
                                continue;
                            }
                            if (dc.getType() == DocumentChange.Type.ADDED) {
                                DocumentSnapshot doc = dc.getDocument();
                                if (!doc.exists()) continue;
                                String id = doc.getId();
                                if (renderedMsgIds.contains(id)) { if (cacheIdsSnap.contains(id) || cacheRenderedIds.contains(id)) syncRenderedMsg(id, doc); continue; }
                                if (!wasFirst) {   // رسالة حيّة جديدة: نقرة خفيفة عند الإرسال وأخرى عند الاستقبال
                                    try {
                                        Long sts = doc.getLong("timestamp");
                                        if (sts == null || Math.abs(System.currentTimeMillis() - sts) < 20000) {
                                            if (myUid.equals(doc.getString("sender"))) { if (doc.getMetadata().hasPendingWrites()) sfxPendingSend.add(doc.getId()); else ClickSfx.send(act, sp); }
                                            else if (!doc.getMetadata().isFromCache()) ClickSfx.receive(act, sp);
                                        }
                                    } catch (Throwable ignored) { }
                                }
                                if (wasFirst) fresh.add(doc);
                                else renderMsgData(chatId, id, doc.getData(), doc.getMetadata().hasPendingWrites(), liveBatch, doc.getReference());
                            }

                        }
                        if (wasFirst && !fresh.isEmpty()) {
                            java.util.ArrayList<DocumentSnapshot> older = new java.util.ArrayList<>(), now = new java.util.ArrayList<>();
                            if (hadCache && !rebuilt) {          // ظهرت رسائل الخزن: الأقدم منها فقط تُضاف فوقها
                                for (DocumentSnapshot fd : fresh) { Long ft0 = fd.getLong("timestamp"); if (ft0 != null && ft0 > 0 && ft0 < cacheMinTs) older.add(fd); else now.add(fd); }
                            } else if (fresh.size() > FIRST_RENDER) {   // محادثة كبيرة: آخر FIRST_RENDER فوراً
                                older.addAll(fresh.subList(0, fresh.size() - FIRST_RENDER));
                                now.addAll(fresh.subList(fresh.size() - FIRST_RENDER, fresh.size()));
                            } else now.addAll(fresh);
                            for (DocumentSnapshot nd : now) renderMsgData(chatId, nd.getId(), nd.getData(), nd.getMetadata().hasPendingWrites(), false, nd.getReference());
                            if (!older.isEmpty()) { final java.util.ArrayList<DocumentSnapshot> olderF = older; uiH.post(() -> queueOlder(chatId, olderF)); }
                        }
                    } finally { endRenderBatch(); }
                    if (wasFirst && chatId.equals(currentChatId)) renderGhosts(chatId, snapshots);
                        final com.google.firebase.firestore.QuerySnapshot snapForCache = snapshots;
                        uiH.post(() -> persistSnapshot(chatId, snapForCache, localFull));   // بعد رسم الإطار لا قبله؛ يحفظ كل جديد/معدّل محلياً (الأول: كل التاريخ مرة واحدة)
                        if (!liveBatch && !(wasFirst && !rebuilt && cacheShown)) revealChatBottom();   // ظهرت من الخزن: لا إعادة إخفاء/وميض
                    };
                // حارس: لم تصل أي لقطة خلال 8 ثوانٍ (انتظار لقطة سيرفر لن تأتي): أعد الاستماع من الصفر وأظهر النتيجة
                final int genW = openGen;
                uiH.postDelayed(() -> {
                    if (genW != openGen || !chatId.equals(currentChatId) || !firstSnap[0]) return;
                    android.util.Log.w("Babylon", "messages: no first snapshot after 8s, re-attaching");
                    attachMessagesListener(chatId, 0L, onSnap);
                    uiH.postDelayed(() -> { if (genW == openGen && chatId.equals(currentChatId) && firstSnap[0]) toast("تعذر تحميل المحادثة، تحقق من الاتصال"); }, 6000);
                }, 8000);
                // لا تُعالَج الرسائل أثناء حركة الدخول (تفادياً للتقطيع والتداخل)؛ تُؤجَّل بالترتيب إلى نهايتها
                cacheShown = false;
                final int gen0 = openGen;
                if (sessionRestored) {   // الفقاعات موجودة أصلاً: لا نقرأ رسائل من القاعدة ولا نبني شيئاً؛ نستمع فقط لما يصل جديداً
                    sessionRestored = false;
                    final long winStart = primeCacheFromSession();
                    new Thread(() -> {
                        boolean comp = false;
                        try { comp = LocalDb.isComplete(chatId); } catch (Throwable ignored) { }   // علم واحد: هل القاعدة كاملة؟
                        final boolean fc = comp;
                        uiH.post(() -> {
                            if (gen0 != openGen || !chatId.equals(currentChatId)) return;
                            localFull[0] = fc;
                            chatWinStart = winStart;
                            cacheShown = true;
                            vpRebindSession(chatId);
                            uiH.postDelayed(() -> { if (chatId.equals(currentChatId)) revealChatBottom(); }, BabylonFx.chatFoldRemaining());
                            if (messagesListener != null) messagesListener.remove();
                            // القاعدة مُسحت أو ناقصة: يُنزَّل التاريخ من Firebase ويُحفظ احتياطاً في القاعدة (المسار نفسه لأول دخول)
                            partialWinTs = (!fc && winStart > 0) ? winStart : -1L; partialWinChat = chatId; partialBackfilling = false;
                            attachMessagesListener(chatId, winStart, onSnap);
                        });
                    }).start();
                    return;
                }
                // قراءة الخزن المحلي في خيط خلفي: آخر FIRST_RENDER رسالة فقط الآن، والباقي على صفحات بعد الرسم الأول
                new Thread(() -> {
                    org.json.JSONArray cached = null;
                    long ws = -1L;
                    LocalDb.Page first = null;
                    try {
                        ws = LocalDb.resumeStart(chatId);   // -1: لم يُنزَّل التاريخ كله بعد
                        if (ws >= 0) { first = LocalDb.messagesBefore(chatId, 0L, null, FIRST_RENDER); cached = first.msgs; }
                    } catch (Throwable ignored) { }
                    final org.json.JSONArray carr = cached;
                    final long fws = ws;
                    final LocalDb.Page fpage = first;
                    uiH.post(() -> {
                        if (gen0 != openGen || !chatId.equals(currentChatId)) return;
                        localFull[0] = fws >= 0;
                        chatWinStart = fws;
                        renderCachedMessages(chatId, carr);   // آخر رسائل محفوظة تظهر قبل وصول السيرفر
                        if (!cacheRenderedIds.isEmpty()) {   // لا ننتظر السيرفر لإظهارها: تظهر بعد انتهاء حركة الدخول مباشرة
                            cacheShown = true;
                            uiH.postDelayed(() -> { if (chatId.equals(currentChatId)) revealChatBottom(); }, BabylonFx.chatFoldRemaining());
                        }
                        if (fpage != null && fpage.more && fpage.curId != null) startLocalPaging(chatId, fpage.curTs, fpage.curId);   // بقية التاريخ المحلي فوقها على دفعات
                        if (messagesListener != null) messagesListener.remove();
                        partialWinTs = -1L; partialWinChat = chatId; partialBackfilling = false;
                        if (fws >= 0) { attachMessagesListener(chatId, fws, onSnap); return; }   // لدينا نقطة استئناف: كل جديد منذ آخر مزامنة + آخر 50 رسالة
                        // لا خزن كامل (أول دخول): لا نجلب المحادثة كلها؛ نحدّد وقت الرسالة رقم RESYNC_WINDOW من الآخر ونستمع منه فقط
                        db.collection("chats").document(chatId).collection("messages")
                            .orderBy("timestamp", Query.Direction.DESCENDING).limit(LocalDb.RESYNC_WINDOW).get()
                            .addOnCompleteListener(pt -> {
                                if (gen0 != openGen || !chatId.equals(currentChatId)) return;
                                long start = 0L;
                                try {
                                    if (pt.isSuccessful() && pt.getResult() != null) {
                                        java.util.List<DocumentSnapshot> ds = pt.getResult().getDocuments();
                                        if (ds.size() >= LocalDb.RESYNC_WINDOW) {
                                            Long t0 = ds.get(ds.size() - 1).getLong("timestamp");
                                            if (t0 != null && t0 > 0) start = t0;
                                        }
                                    }
                                } catch (Throwable ignored) { }
                                if (start > 0) { partialWinTs = start; chatWinStart = start; }   // محادثة طويلة: الأقدم يُنزَّل في الخلفية
                                attachMessagesListener(chatId, start, onSnap);
                            });
                    });
                }).start();
            }

            void attachMessagesListener(final String chatId, final long startTs,
                                        final com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> onSnap) {
                if (messagesListener != null) messagesListener.remove();
                Query mq = db.collection("chats").document(chatId).collection("messages");
                if (startTs > 0) mq = mq.whereGreaterThanOrEqualTo("timestamp", startTs);
                messagesListener = mq
                    .orderBy("timestamp", Query.Direction.ASCENDING)
                    .addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE,
                        (sn, er) -> {
                            if (er != null) { msgListenFail(chatId, onSnap, er); return; }   // كان الخطأ يُتجاهل بصمت فتبقى المحادثة فارغة
                            deferSnap(onSnap, chatId, sn, er);
                        });
            }

            int msgRetry = 0;
            /** فشل مستمع الرسائل (صلاحيات/فهرس/شبكة): سجّل السبب وأظهره، وأعد المحاولة باستعلام بسيط بلا شرط وقت. */
            void msgListenFail(final String chatId, final com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> onSnap,
                               final com.google.firebase.firestore.FirebaseFirestoreException er) {
                android.util.Log.e("Babylon", "messages listener failed: " + er.getCode() + " / " + er.getMessage(), er);
                uiH.post(() -> {
                    if (!chatId.equals(currentChatId)) return;
                    String code = er.getCode() == null ? "UNKNOWN" : er.getCode().name();
                    if (msgRetry < 2) {
                        msgRetry++;
                        uiH.postDelayed(() -> { if (chatId.equals(currentChatId)) attachMessagesListener(chatId, 0L, onSnap); }, 1500);
                    } else {
                        toast("تعذر تحميل المحادثة (" + code + ")");
                        loadedChatId = chatId;
                        syncEmptyChat();
                    }
                });
            }

            // ---- قراءة التاريخ المحلي الأقدم على صفحات (خيط خلفي) ثم رسمه فوق الظاهر دفعة لكل إطار
            long chatWinStart = -1L;      // بداية نافذة الاستماع الحالية (رسائل أقدم منها لا تصل من السيرفر ولا تُحذف بسببه)
            boolean localPaging = false;  // ما زال هناك تاريخ محلي يُرسم
            int localTok = 0;             // يلغي صفحات التاريخ المحلي لمحادثة سابقة (منفصل عن olderTok كي لا تلغيها دفعات السيرفر)
            boolean prependBusy = false;  // دفعة قيد التعويض في التمرير: لا تبدأ دفعة ثانية قبل انتهائها (تعويض مضاعف)
            static final int LOCAL_PAGE = 16;

            void startLocalPaging(final String chatId, final long curTs, final String curId) {
                localPaging = true;
                final int tok = ++localTok;
                localPageStep(chatId, tok, curTs, curId);
            }

            void localPageStep(final String chatId, final int tok, final long curTs, final String curId) {
                new Thread(() -> {
                    final LocalDb.Page pg = LocalDb.messagesBefore(chatId, curTs, curId, LOCAL_PAGE);
                    final java.util.ArrayList<OlderItem> items = new java.util.ArrayList<>();
                    try {
                        for (int i = 0; i < pg.msgs.length(); i++) {   // تصاعدياً؛ prependChunk يلصق الدفعة كلها فوق ما قبلها
                            org.json.JSONObject o = pg.msgs.getJSONObject(i);
                            items.add(new OlderItem(o.optString("id"), cacheJsonToMap(o), false, null));
                        }
                    } catch (Throwable ignored) { }
                    uiH.post(() -> android.view.Choreographer.getInstance().postFrameCallback(ft -> uiH.post(() -> {
                        if (tok != localTok || !chatId.equals(currentChatId)) { if (tok == localTok) localPaging = false; return; }
                        if (prependBusy || !olderQ.isEmpty()) { localRetry(chatId, tok, pg, items); return; }   // دفعة السيرفر تعمل: انتظر دورك
                        try {
                            for (OlderItem it : items) if (it.data != null) cacheRenderedIds.add(it.id);
                            prependChunk(chatId, items);
                        } catch (Throwable t) { android.util.Log.e("BABYLON_OLDER", "local chunk", t); }
                        if (pg.more && pg.curId != null) localPageStep(chatId, tok, pg.curTs, pg.curId);
                        else localPaging = false;
                    })));
                }).start();
            }

            void localRetry(final String chatId, final int tok, final LocalDb.Page pg, final java.util.ArrayList<OlderItem> items) {
                uiH.postDelayed(() -> {
                    if (tok != localTok || !chatId.equals(currentChatId)) { if (tok == localTok) localPaging = false; return; }
                    if (prependBusy || !olderQ.isEmpty()) { localRetry(chatId, tok, pg, items); return; }
                    try {
                        for (OlderItem it : items) if (it.data != null) cacheRenderedIds.add(it.id);
                        prependChunk(chatId, items);
                    } catch (Throwable t) { android.util.Log.e("BABYLON_OLDER", "local chunk", t); }
                    if (pg.more && pg.curId != null) localPageStep(chatId, tok, pg.curTs, pg.curId);
                    else localPaging = false;
                }, 30);
            }

            // ================= رسم المحادثات الكبيرة على دفعات =================
            // رسم مئات الفقاعات دفعة واحدة كان يحجب الخيط الرئيسي (تأخّر الدخول). الآن: آخر FIRST_RENDER رسالة تظهر فوراً،
            // والأقدم تُضاف فوقها على دفعات صغيرة (دفعة لكل إطار) مع تعويض موضع التمرير فلا يتحرك شيء أمام عينيك.
            static final int FIRST_RENDER = 25, OLDER_CHUNK = 8;
            final java.util.LinkedHashMap<String, OlderItem> olderQ = new java.util.LinkedHashMap<>();   // الرسائل الأقدم المنتظرة (تصاعدياً بالوقت)
            int olderTok = 0;   // يلغي أي دفعات معلّقة لمحادثة سابقة

            void queueOlder(final String chatId, java.util.List<DocumentSnapshot> older) {
                if (!chatId.equals(currentChatId)) return;   // المستخدم غادر المحادثة قبل بدء الدفعات
                olderQ.clear();
                for (DocumentSnapshot d : older) olderQ.put(d.getId(), OlderItem.of(d));
                if (olderQ.isEmpty()) return;
                olderStep(chatId, ++olderTok);
            }

            void olderStep(final String chatId, final int tok) {
                android.view.Choreographer.getInstance().postFrameCallback(ft -> uiH.post(() -> {
                    if (tok != olderTok || !chatId.equals(currentChatId) || olderQ.isEmpty()) return;
                    if (prependBusy) { uiH.postDelayed(() -> olderStep(chatId, tok), 30); return; }
                    java.util.ArrayList<String> keys = new java.util.ArrayList<>(olderQ.keySet());
                    int from = Math.max(0, keys.size() - OLDER_CHUNK);   // الأحدث أولاً: كل دفعة تلتصق فوق التي قبلها
                    java.util.ArrayList<OlderItem> chunk = new java.util.ArrayList<>();
                    for (int i = from; i < keys.size(); i++) chunk.add(olderQ.remove(keys.get(i)));
                    try { prependChunk(chatId, chunk); } catch (Throwable t) { android.util.Log.e("BABYLON_OLDER", "chunk", t); }
                    if (!olderQ.isEmpty()) olderStep(chatId, tok);
                }));
            }

            /** يرسم دفعة رسائل أقدم ثم ينقلها لأعلى القائمة، ويعوّض ارتفاعها في التمرير كي تبقى الرسائل الظاهرة في مكانها. */
            void prependChunk(String chatId, java.util.List<OlderItem> chunk) {
                final View ms = v("messagesScroll");
                final View ar = v("messagesArea");
                if (!(ar instanceof LinearLayout) || !(ms instanceof ScrollView)) return;
                final LinearLayout area = (LinearLayout) ar;
                final int oldH = area.getHeight();
                final int n0 = area.getChildCount();
                final String savedKey = lastDayKey;
                lastDayKey = "";   // أول رسالة في الدفعة تأخذ فاصل يومها
                beginRenderBatch(chatId);
                try {
                    for (OlderItem it : chunk) {
                        if (it == null || it.data == null || renderedMsgIds.contains(it.id)) continue;
                        renderMsgData(chatId, it.id, it.data, it.pending, false, it.ref);
                    }
                } finally {
                    batchHid = null; batchClr = -1L; batchOn = false; batchScroll = false;   // بلا نزول للأسفل
                }
                final String chunkLastDay = lastDayKey;
                lastDayKey = savedKey;
                int cnt = area.getChildCount();
                if (cnt <= n0) return;
                java.util.ArrayList<View> moved = new java.util.ArrayList<>();
                for (int i = n0; i < cnt; i++) moved.add(area.getChildAt(i));
                area.removeViews(n0, cnt - n0);
                for (int j = 0; j < moved.size(); j++) area.addView(moved.get(j), j);
                if (area.getChildCount() > moved.size()) {   // نفس اليوم: فاصل اليوم القديم صار مكرراً
                    View first = area.getChildAt(moved.size());
                    String k = daySeps.get(first);
                    if (k != null && k.equals(chunkLastDay)) { area.removeViewAt(moved.size()); daySeps.remove(first); }
                }
                if (oldH > 0) {
                    prependBusy = true;
                    uiH.postDelayed(() -> prependBusy = false, 400);   // احتياط إن لم يُرسم الإطار
                    final android.view.ViewTreeObserver vto = ms.getViewTreeObserver();
                    vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override public boolean onPreDraw() {
                            android.view.ViewTreeObserver o = ms.getViewTreeObserver();
                            if (o.isAlive()) o.removeOnPreDrawListener(this);
                            prependBusy = false;
                            int d = area.getHeight() - oldH;
                            if (d > 0) ((ScrollView) ms).scrollTo(0, ms.getScrollY() + d);
                            return true;
                        }
                    });
                }
                ms.invalidate();
            }

            // ================= خزن محلي لرسائل المحادثة (كل التاريخ، يُنزَّل مرة واحدة) =================
            final java.util.HashSet<String> cacheRenderedIds = new java.util.HashSet<>();   // رسائل رُسمت من الخزن وتنتظر تأكيد السيرفر
            long cacheMaxTs = 0L, cacheMinTs = Long.MAX_VALUE;
            int openGen = 0;   // يلغي تحميلاً معلّقاً لمحادثة سبقتها محادثة أحدث
            boolean cacheShown = false;   // أُظهرت رسائل الخزن المحلي فلا تُعاد حركة الكشف عند وصول السيرفر
            static final int CACHE_MAX_PAYLOAD = 1_100_000;   // أكبر من حد مستند Firestore (1MB): عملياً كل صورة/صوتية تُحفظ محلياً

            String gStr(Map<String, Object> d, String k) { Object o = d == null ? null : d.get(k); return o instanceof String ? (String) o : null; }
            Long gLong(Map<String, Object> d, String k) { Object o = d == null ? null : d.get(k); return o instanceof Number ? Long.valueOf(((Number) o).longValue()) : null; }
            Boolean gBool(Map<String, Object> d, String k) { Object o = d == null ? null : d.get(k); return o instanceof Boolean ? (Boolean) o : null; }

            boolean msgClearedMap(Map<String, Object> d, long clr) {
                if (clr <= 0) return false;
                Long t = gLong(d, "timestamp");
                if (t == null) t = gLong(d, "createdAt");
                return t != null && t > 0 && t <= clr;
            }

            /** صف محفوظ (JSON) -> خريطة بنفس شكل مستند Firestore ليرسمها renderMsgData. */
            HashMap<String, Object> cacheJsonToMap(org.json.JSONObject o) {
                        HashMap<String, Object> d = new HashMap<>();
                        String cty = o.optString("type", "text");
                        d.put("type", cty);
                        if (o.has("text")) d.put("text", o.optString("text"));
                        if (o.has("data")) d.put("data", o.optString("data"));
                        if (o.has("url")) d.put("url", o.optString("url"));
                        for (String xk : new String[]{"caption", "videoUrl", "posterUrl", "thumb"}) if (o.has(xk)) d.put(xk, o.optString(xk));
                        if (o.has("duration")) d.put("duration", o.optLong("duration", 0L));
                        if (o.has("fileUrl")) {
                            d.put("fileUrl", o.optString("fileUrl"));
                            if (o.has("fileName")) d.put("fileName", o.optString("fileName"));
                            if (o.has("fileSize")) d.put("fileSize", o.optLong("fileSize", 0L));
                        }
                        d.put("sender", o.optString("sender"));
                        long ts = o.optLong("timestamp", 0L);
                        if (ts > 0) d.put("timestamp", ts);
                        if (o.has("read")) d.put("read", o.optBoolean("read"));
                        if (o.has("forwarded")) d.put("forwarded", o.optBoolean("forwarded"));
                        org.json.JSONObject rxj = o.optJSONObject("reactions");
                        if (rxj != null) {
                            HashMap<String, Object> rxm = new HashMap<>();
                            java.util.Iterator<String> rki = rxj.keys();
                            while (rki.hasNext()) { String rk = rki.next(); String rv = rxj.optString(rk, ""); if (rv.length() > 0) rxm.put(rk, rv); }
                            if (!rxm.isEmpty()) d.put("reactions", rxm);
                        }
                        for (String k : new String[]{"replyTo", "replyToSenderId", "replyToId", "replyToType"})
                            if (o.has(k)) d.put(k, o.optString(k));
                        if (o.optBoolean("storyReply", false)) {
                            d.put("storyReply", true);
                            Map<String, Object> sdc = new HashMap<>();
                            sdc.put("caption", o.optString("storyCap"));
                            sdc.put("videoUrl", o.optBoolean("storyVid", false) ? "1" : "");
                            sdc.put("storyId", o.optString("storyId"));
                            d.put("storyReplyData", sdc);
                        }
                return d;
            }

            /** يرسم رسائل المحادثة المحفوظة محلياً فوراً (آخر صفحة؛ الأقدم تأتي بعدها على دفعات). */
            void renderCachedMessages(String chatId, org.json.JSONArray arr) {   // arr: null إن كان الخزن ناقصاً (يُرسم كل شيء مرة واحدة من لقطة Firestore)
                cacheRenderedIds.clear(); cacheMaxTs = 0L; cacheMinTs = Long.MAX_VALUE;
                try {
                    if (arr == null || arr.length() == 0) return;
                    beginRenderBatch(chatId);   // دفعة: المحذوفات تُقرأ مرة واحدة والنزول للأسفل مرة واحدة
        java.util.Set<String> hid = hiddenSet();
                    long clr = chatClearedAt(chatId);
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject o = arr.getJSONObject(i);
                        String id = o.optString("id");
                        if (id.isEmpty() || renderedMsgIds.contains(id) || hid.contains(id)) continue;
                        HashMap<String, Object> d = cacheJsonToMap(o);
                        long ts = o.optLong("timestamp", 0L);
                        if (msgClearedMap(d, clr)) continue;
                        renderMsgData(chatId, id, d, false, false, null);
                        if (msgViewsById.containsKey(id)) { cacheRenderedIds.add(id); if (ts > cacheMaxTs) cacheMaxTs = ts; if (ts > 0 && ts < cacheMinTs) cacheMinTs = ts; }
                    }
                } catch (Throwable ignored) { } finally { endRenderBatch(); }
            }

            /** مستند Firestore -> صف للحفظ المحلي (كل الأنواع المعروضة، بلا حد حجم)؛ null لنوع لا يُرسم أصلاً. */
            org.json.JSONObject cacheJsonOf(DocumentSnapshot dd) throws Exception {
                Map<String, Object> m = dd.getData();
                if (m == null) return null;
                String ty = gStr(m, "type"); if (ty == null) ty = "text";
                String text = gStr(m, "text");
                String pay = gStr(m, "data"); if (pay == null) pay = gStr(m, "url");
                String fUrl = gStr(m, "fileUrl");
                boolean fileMsg = "file".equals(ty) || (fUrl != null && fUrl.length() > 0);
                if (fileMsg && fUrl == null) return null;
                boolean media = !fileMsg && ("image".equals(ty) || "audio".equals(ty) || "video".equals(ty)) && pay != null;
                if (!fileMsg && !media && !"text".equals(ty)) return null;
                if (!fileMsg && !media && text == null) return null;
                Long ts = gLong(m, "timestamp");
                if (ts == null) ts = gLong(m, "createdAt");
                if (ts == null || ts <= 0) return null;   // الطابع لم يصل بعد: تصل لقطة لاحقة به
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", dd.getId());
                o.put("type", ty);
                if (text != null) o.put("text", text);
                if (media) {
                    o.put("data", pay);
                    Long du = gLong(m, "duration");
                    if (du != null) o.put("duration", du.longValue());
                    if (!"audio".equals(ty)) for (String xk : new String[]{"caption", "videoUrl", "posterUrl", "thumb"}) { String xv = gStr(m, xk); if (xv != null && xv.length() > 0) o.put(xk, xv); }
                }
                if (fileMsg) {
                    o.put("fileUrl", fUrl);
                    String fnm = gStr(m, "fileName"); if (fnm != null) o.put("fileName", fnm);
                    Long fsz = gLong(m, "fileSize"); if (fsz != null) o.put("fileSize", fsz.longValue());
                }
                String sender = gStr(m, "sender"); if (sender == null) sender = gStr(m, "senderId");
                o.put("sender", sender == null ? "" : sender);
                o.put("timestamp", ts.longValue());
                Boolean rd = gBool(m, "read");
                if (rd != null) o.put("read", rd.booleanValue());
                Boolean fw = gBool(m, "forwarded");
                if (fw != null) o.put("forwarded", fw.booleanValue());
                Object rxo = m.get("reactions");
                if (rxo instanceof Map && !((Map<?, ?>) rxo).isEmpty()) o.put("reactions", new org.json.JSONObject((Map<?, ?>) rxo));
                for (String k : new String[]{"replyTo", "replyToSenderId", "replyToId", "replyToType"}) {
                    String v = gStr(m, k);
                    if (v != null) o.put(k, v);
                }
                if (Boolean.TRUE.equals(gBool(m, "storyReply"))) {
                    o.put("storyReply", true);
                    Object sdo2 = m.get("storyReplyData");
                    if (sdo2 instanceof Map) {
                        Object c2 = ((Map<?, ?>) sdo2).get("caption"), v2 = ((Map<?, ?>) sdo2).get("videoUrl");
                        o.put("storyCap", c2 instanceof String ? (String) c2 : "");
                        o.put("storyVid", v2 instanceof String && ((String) v2).length() > 0);
                        Object i2 = ((Map<?, ?>) sdo2).get("storyId");
                        o.put("storyId", i2 instanceof String ? (String) i2 : "");
                    }
                }
                return o;
            }

            /**
             * يحفظ ما وصل في اللقطة محلياً (بعد رسم الإطار):
             *  - الخزن غير كامل: أول لقطة من السيرفر تُحفظ كلها مرة واحدة (التاريخ كله) ثم يُعلَّم كاملاً؛ لقطات الكاش المحلي لا تُحفظ.
             *  - الخزن كامل: تُحفظ الرسائل المضافة/المعدّلة فقط (تفاعل، قراءة)، وتُحذف المحذوفة، ويتقدّم synced_ts إن كانت اللقطة من السيرفر.
             * رسائل مرسلة لم يؤكدها السيرفر بعد (hasPendingWrites) لا تُحفظ حتى تتأكد.
             */
            void persistSnapshot(final String chatId, final com.google.firebase.firestore.QuerySnapshot sn, final boolean[] localFull) {
                try {
                    if (sn == null) return;
                    final boolean fromCache = sn.getMetadata().isFromCache();
                    final boolean needFull = !localFull[0];
                    if (needFull && fromCache) return;
                    if (needFull && partialWinTs > 0 && chatId.equals(partialWinChat)) {   // الاستماع على نافذة آخر الرسائل فقط: احفظ النافذة ثم نزّل الأقدم في الخلفية
                        final java.util.ArrayList<DocumentSnapshot> pu = new java.util.ArrayList<>();
                        final java.util.ArrayList<String> pr = new java.util.ArrayList<>();
                        long pmx = 0L;
                        for (DocumentSnapshot dd : sn.getDocuments()) {
                            if (dd.getMetadata().hasPendingWrites()) continue;
                            Long t = dd.getLong("timestamp"); if (t == null) t = dd.getLong("createdAt");
                            if (t != null && t > pmx) pmx = t;
                        }
                        for (DocumentChange dc : sn.getDocumentChanges(com.google.firebase.firestore.MetadataChanges.INCLUDE)) {
                            if (dc.getType() == DocumentChange.Type.REMOVED) pr.add(dc.getDocument().getId());
                            else pu.add(dc.getDocument());
                        }
                        final long fmx = pmx;
                        final boolean startBackfill = !partialBackfilling;
                        partialBackfilling = true;
                        CACHE_EXEC.execute(() -> persistWork(chatId, pu, pr, false, fmx, true));
                        if (startBackfill) backfillHistory(chatId, partialWinTs, fmx, localFull);
                        return;
                    }
                    final java.util.ArrayList<DocumentSnapshot> ups = new java.util.ArrayList<>();
                    final java.util.ArrayList<String> rem = new java.util.ArrayList<>();
                    long mx = 0L;
                    for (DocumentSnapshot dd : sn.getDocuments()) {
                        if (dd.getMetadata().hasPendingWrites()) continue;
                        Long t = dd.getLong("timestamp"); if (t == null) t = dd.getLong("createdAt");
                        if (t != null && t > mx) mx = t;
                    }
                    final long maxTs = fromCache ? 0L : mx;
                    if (needFull) { ups.addAll(sn.getDocuments()); localFull[0] = true; }
                    else for (DocumentChange dc : sn.getDocumentChanges(com.google.firebase.firestore.MetadataChanges.INCLUDE)) {
                        if (dc.getType() == DocumentChange.Type.REMOVED) rem.add(dc.getDocument().getId());
                        else ups.add(dc.getDocument());
                    }
                    if (ups.isEmpty() && rem.isEmpty() && maxTs <= 0) return;
                    CACHE_EXEC.execute(() -> persistWork(chatId, ups, rem, needFull, maxTs));
                } catch (Throwable ignored) { }
            }

            void persistWork(String chatId, java.util.List<DocumentSnapshot> ups, java.util.List<String> rem, boolean full, long maxTs) {
                persistWork(chatId, ups, rem, full, maxTs, false);
            }

            // ---- أول فتح لمحادثة بلا خزن محلي: لا نجلب كل التاريخ لعرضها
            long partialWinTs = -1L;            // بداية نافذة الاستماع الجزئية (آخر RESYNC_WINDOW رسالة)؛ -1 = لا نافذة جزئية
            String partialWinChat = null;
            boolean partialBackfilling = false; // بدأ تنزيل التاريخ الأقدم في الخلفية
            static final int BACKFILL_PAGE = 100;

            /** ينزّل ما قبل النافذة صفحةً صفحة في الخلفية ويحفظه في SQLite، ثم يعلّم الخزن كاملاً ويعرض الأقدم من الخزن المحلي. */
            void backfillHistory(final String chatId, final long beforeTs, final long syncedTs, final boolean[] localFull) {
                backfillActive = true;   // الرسائل الأقدم قيد التنزيل: يظهر هيكلها في أعلى المحادثة
                backfillPage(chatId, beforeTs, null, syncedTs, localFull);
            }

            void backfillPage(final String chatId, final long beforeTs, final DocumentSnapshot after, final long syncedTs, final boolean[] localFull) {
                if (loggedOut) return;
                Query q = db.collection("chats").document(chatId).collection("messages")
                        .whereLessThan("timestamp", beforeTs)
                        .orderBy("timestamp", Query.Direction.DESCENDING);
                if (after != null) q = q.startAfter(after);
                q.limit(BACKFILL_PAGE).get().addOnCompleteListener(task -> {
                    if (!task.isSuccessful() || task.getResult() == null) {   // انقطاع: يبقى الخزن غير كامل فيُعاد التنزيل في الدخول القادم
                        if (chatId.equals(currentChatId) && !loggedOut) {   // إنترنت ضعيف/منقطع: يبقى الهيكل وتُعاد المحاولة حتى ينجح التنزيل
                            uiH.postDelayed(() -> { if (chatId.equals(currentChatId) && !loggedOut) backfillPage(chatId, beforeTs, after, syncedTs, localFull); }, 5000);
                            return;
                        }
                        if (chatId.equals(partialWinChat)) partialBackfilling = false;
                        backfillActive = false;
                        return;
                    }
                    final com.google.firebase.firestore.QuerySnapshot qs = task.getResult();
                    final java.util.List<DocumentSnapshot> docs = qs.getDocuments();
                    CACHE_EXEC.execute(() -> {
                        persistWork(chatId, docs, new java.util.ArrayList<String>(), false, 0L, true);
                        if (docs.size() >= BACKFILL_PAGE) {
                            backfillPage(chatId, beforeTs, docs.get(docs.size() - 1), syncedTs, localFull);
                            return;
                        }
                        LocalDb.markComplete(chatId, syncedTs);   // نفس خيط الكتابة: أي حفظ لاحق يأتي بعده بالترتيب
                        localFull[0] = true;
                        uiH.post(() -> {
                            backfillActive = false;
                            if (!chatId.equals(currentChatId)) return;
                            chatWinStart = beforeTs;
                            startLocalPaging(chatId, beforeTs, "");   // الأقدم من النافذة يُعرض الآن من SQLite فوق ما ظهر
                        });
                    });
                });
            }

            void persistWork(String chatId, java.util.List<DocumentSnapshot> ups, java.util.List<String> rem, boolean full, long maxTs, boolean force) {
                try {
                    java.util.ArrayList<org.json.JSONObject> arr = new java.util.ArrayList<>();
                    for (DocumentSnapshot dd : ups) {
                        if (dd.getMetadata().hasPendingWrites()) continue;
                        org.json.JSONObject o = cacheJsonOf(dd);
                        if (o != null) arr.add(o);
                    }
                    if (full) LocalDb.putAllMessages(chatId, arr, maxTs);
                    else LocalDb.upsertMessages(chatId, arr, rem, maxTs, force);
                } catch (Throwable ignored) { }
            }

            /**
             * رسائل نصية وصلت من الطرف الآخر والمحادثة مغلقة: تُضاف إلى الخزن المحلي للمحادثة (دون أن تُقرأ أو تُفتح)،
             * فتظهر فوراً عند فتحها. تعمل فقط لمحادثة خزنها كامل؛ وغير النصية لا تُحفظ (وتجعل الخزن ناقصاً حتى تُفتح المحادثة).
             */
            void cacheIncomingText(final String chatId, com.google.firebase.firestore.QuerySnapshot qs) {
                try {
                    if (chatId == null || qs == null || !LocalDb.isComplete(chatId)) return;
                    final long clr = chatClearedAt(chatId);
                    final java.util.Set<String> hid = hiddenSet();
                    final java.util.ArrayList<org.json.JSONObject> add = new java.util.ArrayList<>();
                    final java.util.ArrayList<String> others = new java.util.ArrayList<>();
                    for (DocumentSnapshot dd : qs.getDocuments()) {
                        Map<String, Object> m = dd.getData();
                        if (m == null) continue;
                        String sender = gStr(m, "sender"); if (sender == null) sender = gStr(m, "senderId");
                        if (myUid.equals(sender)) continue;                       // رسائلي أنا تُحفظ من داخل المحادثة
                        if (hid.contains(dd.getId()) || msgClearedMap(m, clr)) continue;
                        String ty = gStr(m, "type"); if (ty == null) ty = "text";
                        String text = gStr(m, "text");
                        String fUrl = gStr(m, "fileUrl");
                        String pay = gStr(m, "data"); if (pay == null) pay = gStr(m, "url");
                        boolean fileMsg = "file".equals(ty) || (fUrl != null && fUrl.length() > 0);
                        boolean media = !fileMsg && ("image".equals(ty) || "audio".equals(ty) || "video".equals(ty)) && pay != null && pay.length() <= CACHE_MAX_PAYLOAD;
                        boolean plain = !fileMsg && !media && "text".equals(ty) && text != null;
                        if ((fileMsg && fUrl == null) || (!fileMsg && !media && !plain)) { others.add(dd.getId()); continue; }   // غير مدعوم/كبير: يُحفظ عند فتح المحادثة
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("id", dd.getId());
                        o.put("type", ty);
                        if (text != null) o.put("text", text);
                        if (media) {
                            o.put("data", pay); Long du = gLong(m, "duration"); if (du != null) o.put("duration", du.longValue());
                            if (!"audio".equals(ty)) for (String xk : new String[]{"caption", "videoUrl", "posterUrl", "thumb"}) { String xv = gStr(m, xk); if (xv != null && xv.length() > 0) o.put(xk, xv); }
                        }
                        if (fileMsg) {
                            o.put("fileUrl", fUrl);
                            String fnm = gStr(m, "fileName"); if (fnm != null) o.put("fileName", fnm);
                            Long fsz = gLong(m, "fileSize"); if (fsz != null) o.put("fileSize", fsz.longValue());
                        }
                        o.put("sender", sender == null ? "" : sender);
                        Long ts = gLong(m, "timestamp");
                        if (ts == null) ts = gLong(m, "createdAt");
                        if (ts == null || ts <= 0) continue;                       // طابع الوقت لم يصل بعد (سيصل بلقطة لاحقة)
                        o.put("timestamp", ts.longValue());
                        Boolean rd = gBool(m, "read");
                        if (rd != null) o.put("read", rd.booleanValue());
                        Boolean fw = gBool(m, "forwarded");
                        if (fw != null) o.put("forwarded", fw.booleanValue());
                        for (String k : new String[]{"replyTo", "replyToSenderId", "replyToId", "replyToType"}) {
                            String v = gStr(m, k);
                            if (v != null) o.put(k, v);
                        }
                        if (Boolean.TRUE.equals(gBool(m, "storyReply"))) {
                            o.put("storyReply", true);
                            Object sdo2 = m.get("storyReplyData");
                            if (sdo2 instanceof Map) {
                                Object c2 = ((Map<?, ?>) sdo2).get("caption"), v2 = ((Map<?, ?>) sdo2).get("videoUrl");
                                o.put("storyCap", c2 instanceof String ? (String) c2 : "");
                                o.put("storyVid", v2 instanceof String && ((String) v2).length() > 0);
                                Object i2 = ((Map<?, ?>) sdo2).get("storyId");
                                o.put("storyId", i2 instanceof String ? (String) i2 : "");
                            }
                        }
                        add.add(o);
                    }
                    if (add.isEmpty() && others.isEmpty()) return;
                    LocalDb.mergeIncoming(chatId, add, others, null);   // يحدّث علم «الخزن كامل» داخل القاعدة نفسها
                } catch (Throwable ignored) { }
            }

            final java.util.HashMap<String, Integer> tickState = new java.util.HashMap<>();   // msgId -> آخر حالة علامة رُسمت

            void setTickIfChanged(String id, View mv, int ns) {
                Integer cur = tickState.get(id);
                if (cur != null && cur == ns) return;
                if (ns == MsgViews.WAIT && cur != null && cur != MsgViews.WAIT) return;   // تفاعل/تعديل على رسالة مُرسلة أصلاً: لا تعود علامة الساعة
                MsgViews.setState(mv, ns);
                tickState.put(id, ns);
            }

            /** هل تفاعلات الرسالة المرسومة هي نفسها الواردة؟ (null = لا تفاعلات = خريطة فارغة) */
            boolean reactSame(String id, Object raw) {
                if (!reactRaw.containsKey(id)) return false;
                Object o = reactRaw.get(id);
                boolean oe = o == null || (o instanceof Map && ((Map<?, ?>) o).isEmpty());
                boolean ne = raw == null || (raw instanceof Map && ((Map<?, ?>) raw).isEmpty());
                if (oe || ne) return oe && ne;
                return o.equals(raw);
            }

            /** يوفّق الرسائل المرسومة من الخزن مع لقطة السيرفر. يرجع true إذا أُعيد بناء المحادثة بالكامل. */
            boolean reconcileCachedMsgs(com.google.firebase.firestore.QuerySnapshot sn) {
                boolean needRebuild = false;
                java.util.HashSet<String> srv = new java.util.HashSet<>();
                final java.util.Set<String> hidR = hiddenSet();      // المحذوفة «لدي فقط» والمحذوفة بحذف المحادثة موجودة في السيرفر وغائبة عن الخزن عمداً:
                final long clrR = chatClearedAt(currentChatId);      // عدّها «ناقصة» كان يُعيد بناء المحادثة كلها (ترمش) في كل دخول
                for (DocumentSnapshot dd : sn.getDocuments()) {
                    srv.add(dd.getId());
                    if (!renderedMsgIds.contains(dd.getId()) && !hidR.contains(dd.getId())) {
                        Long t = dd.getLong("timestamp");
                        if (clrR > 0 && t != null && t > 0 && t <= clrR) continue;
                        // رسالة أقدم من آخر رسالة محفوظة (مثل صورة) ليست في الخزن: إضافتها بالنهاية تُفسد الترتيب
                        if (t != null && t < cacheMaxTs && t >= cacheMinTs) { needRebuild = true; break; }   // الأقدم من كل المحفوظ تُضاف فوقه على دفعات (بلا إعادة بناء)
                    }
                }
                if (needRebuild) {
                    sessionDirty = true;
                    LinearLayout ma = (LinearLayout) v("messagesArea");
                    if (ma != null) ma.removeAllViews();
                    renderedMsgIds.clear(); lastDayKey = ""; daySeps.clear(); msgViewsById.clear(); msgMeta.clear();
                    cacheRenderedIds.clear();
                    return true;
                }
                if (!sn.getMetadata().isFromCache()) {
                    // السيرفر أكّد: ما حُذف من الطرف الآخر يُزال من العرض
                    for (String id : new ArrayList<>(cacheRenderedIds)) {
                        if (srv.contains(id)) continue;
                        Object[] mm = msgMeta.get(id);   // الاستماع يبدأ من chatWinStart: الأقدم منها غائبة عن اللقطة عمداً وليست محذوفة
                        long mts = mm != null && mm.length > 5 && mm[5] instanceof Number ? ((Number) mm[5]).longValue() : 0L;
                        if (chatWinStart > 0 && mts < chatWinStart) continue;
                        removeMsgView(id, null);
                    }
                    cacheRenderedIds.clear();
                }
                return false;
            }

            /** رسالة رُسمت من الخزن ثم وصلت من السيرفر: حدّث علامات القراءة والتفاعلات وعلّمها مقروءة إن لزم. */
            void syncRenderedMsg(String id, DocumentSnapshot md) {
                View mv = msgViewsById.get(id);
                if (mv == null) return;
                try { if (!reactSame(id, md.get("reactions"))) applyReactions(id, mv, md.get("reactions")); } catch (Throwable ignored) { }
                boolean rd = Boolean.TRUE.equals(md.getBoolean("read"));
                if (myUid.equals(md.getString("sender"))) {
                    try { setTickIfChanged(id, mv, rd ? MsgViews.READ : (md.getMetadata().hasPendingWrites() ? MsgViews.WAIT : MsgViews.SENT)); } catch (Throwable ignored) { }
                } else if (!rd && !loggedOut && mAuth.getCurrentUser() != null) {
                    try { md.getReference().update("read", true); } catch (Throwable ignored) { }
                }
            }

            // ---- دفعة رسم: المحذوفات/وقت الحذف تُقرأ مرة واحدة للدفعة (كانت تُنسخ من SharedPreferences لكل رسالة)، والنزول للأسفل مرة واحدة في نهايتها
            java.util.Set<String> batchHid = null;
            long batchClr = -1L;
            boolean batchOn = false, batchScroll = false;
            void beginRenderBatch(String chatId) {
                try { batchHid = hiddenSet(); batchClr = chatClearedAt(chatId); } catch (Throwable t) { batchHid = null; batchClr = -1L; }
                batchOn = true; batchScroll = false;
            }
            void endRenderBatch() {
                boolean sc = batchScroll;
                batchHid = null; batchClr = -1L; batchOn = false; batchScroll = false;
                if (sc) scrollDown();
            }

            /** رسم رسالة واحدة (من السيرفر أو من الخزن المحلي). ref = null للرسائل المحفوظة. */
            void renderMsgData(final String chatId, final String id, final Map<String, Object> d, final boolean pending,
                               final boolean liveBatch, final com.google.firebase.firestore.DocumentReference ref) {
                if (d == null) return;
                renderedMsgIds.add(id);
                                if (msgClearedMap(d, batchClr >= 0 ? batchClr : chatClearedAt(chatId))) return;   // قبل حذف المحادثة
                                if ((batchHid != null ? batchHid : hiddenSet()).contains(id)) return;   // محذوفة "لدي فقط"

                                String type = gStr(d, "type");
                                if (type == null) type = "text";
                                String text = gStr(d, "text");
                                String rTo = gStr(d, "replyTo");
                                if (text != null && rTo != null && rTo.length() > 0 && !text.startsWith("\u21A9 ")) {
                                    String rSid = gStr(d, "replyToSenderId");
                                    String rNm = rSid == null || rSid.isEmpty() ? "" : replyOwner(rSid.equals(myUid));
                                    String rId = gStr(d, "replyToId"), rTy = gStr(d, "replyToType");
                                    text = "\u21A9 " + (rNm.isEmpty() ? "" : rNm + "\u0001") + rTo.replace('\n', ' ').replace('\u0002', ' ')
                                            + "\u0002" + (rId == null ? "" : rId) + "\u0002" + (rTy == null ? "" : rTy) + "\n" + text;
                                }
                                if (text != null && Boolean.TRUE.equals(gBool(d, "storyReply")) && !text.startsWith("\u21A9 ")) {
                                    // رد على قصة: يظهر فوق الرسالة اقتباس «رد على القصة» (نص التعليق أو صورة/فيديو)
                                    String sCap = "", sKind = "", sSid = "";
                                    boolean sVid = false;
                                    Object sdo = d.get("storyReplyData");
                                    if (sdo instanceof Map) {
                                        Map<?, ?> sd = (Map<?, ?>) sdo;
                                        Object c0 = sd.get("caption"), v0 = sd.get("videoUrl"), i0 = sd.get("storyId");
                                        if (i0 instanceof String) sSid = (String) i0;
                                        if (c0 instanceof String) sCap = ((String) c0).trim();
                                        sVid = v0 instanceof String && ((String) v0).length() > 0;
                                    }
                                    boolean sMine = myUid.equals(gStr(d, "sender"));
                                    String sQt = sCap.length() > 0 ? sCap.replace('\n', ' ').replace('\u0002', ' ').replace('\u0001', ' ') : (sVid ? "فيديو" : "صورة");
                                    if (sCap.length() == 0 && !sVid) sKind = "image";
                                    if (sVid && sCap.length() == 0) sKind = "video";
                                    text = "\u21A9 " + (sMine ? "رد على القصة" : "رد على قصتك") + "\u0001" + sQt + "\u0002" + (sSid.length() > 0 ? "story:" + sSid : "") + "\u0002" + sKind + "\n" + text;
                                }
                                mediaQuote = null;
                                final String fileUrl = gStr(d, "fileUrl");
                                if (fileUrl != null && fileUrl.length() > 0 && !"file".equals(type)) type = "file";   // رسالة ملف من نسخة الويب (بلا type)
                                final String videoUrlM = gStr(d, "videoUrl");
                                if (videoUrlM != null && videoUrlM.length() > 0 && !"video".equals(type)) type = "video";   // فيديو من نسخة الويب (بلا type)
                                final String posterM = gStr(d, "posterUrl");
                                final String capM = gStr(d, "caption");
                                if (rTo != null && rTo.length() > 0 && ("image".equals(type) || "audio".equals(type) || "file".equals(type) || "video".equals(type))) {
                                    String qSid = gStr(d, "replyToSenderId");
                                    String qNm = qSid == null || qSid.isEmpty() ? "" : replyOwner(qSid.equals(myUid));
                                    String qId = gStr(d, "replyToId"), qTy = gStr(d, "replyToType");
                                    mediaQuote = (qNm.isEmpty() ? "" : qNm + "\u0001") + rTo.replace('\n', ' ').replace('\u0002', ' ')
                                            + "\u0002" + (qId == null ? "" : qId) + "\u0002" + (qTy == null ? "" : qTy);
                                }
                                String url = gStr(d, "data");
                                if (url == null) url = gStr(d, "url");
                                if (url == null && "text".equals(type) && text == null) {   // صورة من نسخة الويب (imageUrl بلا type)
                                    String iu = gStr(d, "imageUrl");
                                    if (iu != null && iu.length() > 0) { url = iu; type = "image"; }
                                }
                                String sender = gStr(d, "sender");
                                if (sender == null) sender = gStr(d, "senderId");
                                Long time = gLong(d, "timestamp");
                                if (time == null) time = gLong(d, "createdAt");
                                Long dur = gLong(d, "duration");
                                final String fileName = gStr(d, "fileName");
                                final Long fileSizeL = gLong(d, "fileSize");
                                boolean mine = myUid.equals(sender);
                                final long ts = time != null ? time : System.currentTimeMillis();
                                String timeStr = timeLabel(ts);
                                Boolean readFlag = gBool(d, "read");
                                boolean isRead = Boolean.TRUE.equals(readFlag);
                                if (!mine && !isRead && !loggedOut && mAuth.getCurrentUser() != null) { try { if (ref != null) ref.update("read", true); } catch (Throwable ignored) { } }
                                int state = mine ? (isRead ? MsgViews.READ : (pending ? MsgViews.WAIT : MsgViews.SENT)) : MsgViews.SENT;

                                try {
                                    addDaySep(ts);
                                    if ("call".equals(type)) {   // سجل مكالمة (مرفوضة/فائتة/تم الرد عليها): سطر في وسط المحادثة
                                        addCallMsg(mine, gStr(d, "callStatus"), gLong(d, "duration"), timeStr);
                                        if (batchOn) batchScroll = true; else scrollDown();
                                        return;
                                    }
                                    if (type.equals("file") && fileUrl != null) addFileMsg(fileUrl, fileName == null ? "ملف" : fileName, fileSizeL == null ? 0L : fileSizeL, mine, timeStr, state, false);
                                    else if (type.equals("image") && url != null) addMediaMsg(false, url, "", capM == null ? "" : capM, mine, timeStr, state);
                                    else if (type.equals("video") && videoUrlM != null) addMediaMsg(true, videoUrlM, posterM != null ? posterM : (url == null ? "" : url), capM == null ? "" : capM, mine, timeStr, state);
                                    else if (type.equals("audio") && url != null) addAudioMsg(url, dur != null ? dur : 0, mine, timeStr);
                                    else if (text != null) addMsg(text, mine, timeStr, state);
                                    LinearLayout ma0 = (LinearLayout) v("messagesArea");
                                    if (ma0 != null && ma0.getChildCount() > 0) {
                                        View last = ma0.getChildAt(ma0.getChildCount() - 1);
                                        msgViewsById.put(id, last);
                                        vpRebind(id, last);
                                        msgMeta.put(id, new Object[]{type, ("image".equals(type) || "video".equals(type)) ? (capM == null ? "" : capM) : text, "file".equals(type) ? fileUrl : "video".equals(type) ? videoUrlM : url, dur != null ? dur : 0L, mine, ts,
                                                "file".equals(type) ? (fileName == null ? "ملف" : fileName) : null, "file".equals(type) ? (fileSizeL == null ? 0L : fileSizeL) : 0L,
                                                "video".equals(type) ? (posterM != null ? posterM : url) : null, mediaQuote});
                                        if (Boolean.TRUE.equals(gBool(d, "forwarded")) && last instanceof LinearLayout && !(last instanceof MsgViews.VoiceBubble)) {
                                            TextView fl = new TextView(act);
                                            fl.setText("↪ معاد توجيهها"); fl.setTextSize(11); fl.setTypeface(null, android.graphics.Typeface.BOLD_ITALIC);
                                            fl.setTag(mine ? "mmM" : "mmO");
                                            fl.setPadding(dp(2), 0, dp(2), dp(3));
                                            ((LinearLayout) last).addView(fl, 0);
                                            style(fl);
                                        }
                                        if (mine) { MsgViews.setState(last, state); tickState.put(id, state); }
                                        applyReactions(id, last, d.get("reactions"));
                                    }
                                    if (batchOn) batchScroll = true; else scrollDown();   // داخل دفعة: نزول واحد في نهايتها
                                    if (liveBatch) {
                                        LinearLayout ma = (LinearLayout) v("messagesArea");
                                        if (ma != null && ma.getChildCount() > 0) { View nv = ma.getChildAt(ma.getChildCount() - 1); BabylonFx.msgIn(nv); }
                                    }
                                } catch (Throwable ignored) { }

            }

            void deferSnap(final com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> l,
                           final String cid, final com.google.firebase.firestore.QuerySnapshot sn,
                           final com.google.firebase.firestore.FirebaseFirestoreException er) {
                long wait = BabylonFx.chatFoldRemaining();
                if (wait <= 0) { l.onEvent(sn, er); return; }
                uiH.postDelayed(() -> { if (cid.equals(currentChatId)) deferSnap(l, cid, sn, er); }, wait);
            }

            com.google.firebase.firestore.ListenerRegistration chatPresenceReg;

            /** حالة الطرف الآخر في رأس المحادثة (مطابق لـ userUnsubscribe في الـ HTML):
             *  مخفي → «آخر ظهور منذ فترة»، متصل خلال 45ث → «متصل الآن» (أخضر)، غير ذلك → «آخر ظهور كان قريباً»،
             *  ومن حظرني → «آخر ظهور كان منذ زمن طويل». */
            void listenChatPresence(final String uid) {
                if (chatPresenceReg != null) { chatPresenceReg.remove(); chatPresenceReg = null; }
                if (uid == null) return;
                chatPresenceReg = db.collection("users").document(uid).addSnapshotListener((d, e) -> {
                    if (e != null || d == null || !d.exists() || !uid.equals(otherUid)) return;
                    TextView cs = tv("chatSub");
                    if (cs == null) return;
                    boolean hid = Boolean.TRUE.equals(d.getBoolean("hideLastSeen"));
                    Long ls = d.getLong("lastSeen");
                    boolean live = !hid && Boolean.TRUE.equals(d.getBoolean("online"))
                            && ls != null && System.currentTimeMillis() - ls < 45000;
                    String txt; int col = Tk.crMuted(cMuted());
                    if (blockedByThem && !myBlocks.contains(uid)) { txt = "لم يتم تحديد آخر ظهور"; }   // من حظرني: لا «متصل» ولا آخر ظهور
                    else if (hid) txt = "آخر ظهور منذ فترة";
                    else if (live) { txt = "متصل الآن"; col = 0xFF4ADE80; }
                    else txt = "آخر ظهور كان قريباً";
                    cs.setText(txt);
                    cs.setTextColor(col);
                });
            }

            void closeChat() {
                parkRecording();   // الخروج لا يحذف الصوتية المسجّلة
                if (chatPresenceReg != null) { chatPresenceReg.remove(); chatPresenceReg = null; }
                hideKb();
                clearSel();
                hideMsgSkeletonNow();
                hideEmptyChat();
                uiH.removeCallbacks(olderSkelTick); hideOlderSkelNow(); backfillActive = false;
                stashSession();   // الرسائل المبنية تبقى ثابتة في الذاكرة حتى الدخول التالي
                // إعادة بناء قائمة المحادثات والقصص ثقيلة (تُنشئ كل الصفوف من جديد) وكانت تعمل قبل التلاشي فتتجمّد الحركة في منتصفها.
                // الآن: لا تُعاد أبداً إن لم يتغيّر شيء (بصمة الحالة)، وإن تغيّر شيء تُنفَّذ بعد انتهاء التلاشي وعند خمول الخيط، لا أثناءه.
                final boolean[] rebuilt = { false };
                final Runnable rebuild = () -> {
                    if (rebuilt[0]) return;
                    rebuilt[0] = true;
                    try { String sg = chatsSig(); if (sg == null || !sg.equals(lastChatsSig)) buildChats(); } catch (Throwable ignored) { }
                    try { String sg = storiesSig(); if (sg == null || !sg.equals(lastStoriesSig)) buildStories(); } catch (Throwable ignored) { }
                };
                final Runnable swapRun = () -> {
                    if (wide) wideShowPh(true); else vis("chatView", false);
                    if (currentChatId.isEmpty()) { try { renderPinnedBar(); } catch (Throwable ignored) { } }   // كبسولة التثبيت تُزال بعد انتهاء التلاشي لا قبله
                    syncBars(); vpPlace();
                    android.os.Looper.myQueue().addIdleHandler(() -> { rebuild.run(); return false; });   // بعد اكتمال الحركة وعند خمول الخيط
                };
                if (wide) uiH.post(swapRun); else BabylonFx.chatLeave(v("chatView"), v("mainPage"), swapRun);   // تلاشي المحادثة ثم إخفاؤها ثم تلاشي ظهور الصفحة الرئيسية (والشريط العائم ينتقل لأسفل الصفحة)
                uiH.postDelayed(rebuild, 600);   // احتياط: إن أُلغيت الحركة (دخول محادثة أخرى بسرعة) لا تبقى القائمة بلا تحديث
                if (messagesListener != null) { messagesListener.remove(); messagesListener = null; }
                if (pinsListener != null) { pinsListener.remove(); pinsListener = null; }
                pins = new ArrayList<>(); pinIdx = -1;   // الكبسولة تبقى ظاهرة وتتلاشى مع باقي أجزاء المحادثة (تُحذف عند نهاية الحركة)
                uiH.postDelayed(() -> { if (currentChatId.isEmpty()) { try { renderPinnedBar(); } catch (Throwable ignored) { } } }, 700);   // احتياط إن أُلغيت الحركة
                currentChatId = ""; otherUid = "";
                Notifier.setOpenChat("");
                olderTok++; olderQ.clear(); localTok++; localPaging = false;
                renderedMsgIds.clear(); lastDayKey = ""; daySeps.clear(); msgViewsById.clear(); msgMeta.clear();
                playingHandle = null;   // الصوتية الجارية تستمر خارج المحادثة (الفقاعة تُرسم من جديد عند العودة) ويظهر شريطها العائم
            }

            String timeLabel(long ts) {
                String t = new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(ts));
                return t.startsWith("0") ? t.substring(1) : t;
            }

            /** سطر مكالمة داخل المحادثة بدل الفقاعة: أيقونة ملوّنة + الحالة + المدة والوقت. */
            void addCallMsg(boolean mine, String status, Long durSec, String timeStr) {
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea == null) return;
                String st = status == null ? "" : status;
                String title;
                int icon;
                if ("answered".equals(st)) { title = "مكالمة صوتية"; icon = R.drawable.ic_log_answered; }
                else if ("declined".equals(st)) { title = mine ? "تم رفض المكالمة" : "رفضت المكالمة"; icon = R.drawable.ic_log_declined; }
                else if ("cancelled".equals(st)) { title = mine ? "ألغيت المكالمة" : "مكالمة فائتة"; icon = mine ? R.drawable.ic_log_declined : R.drawable.ic_log_missed; }
                else { title = mine ? "لم يُجب" : "مكالمة فائتة"; icon = R.drawable.ic_log_missed; }
                String sub = timeStr == null ? "" : timeStr;
                if ("answered".equals(st) && durSec != null && durSec > 0) {
                    long s = durSec;
                    sub = String.format(Locale.US, "%02d:%02d", s / 60, s % 60) + "  \u2022  " + sub;
                }
                String full = title + "\n" + sub;
                TextView pill = MsgViews.sysPill(act, full);
                android.text.SpannableString sp = new android.text.SpannableString(full);
                sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, title.length(), 0);
                sp.setSpan(new android.text.style.RelativeSizeSpan(0.88f), title.length() + 1, sp.length(), 0);
                pill.setText(sp);
                pill.setCompoundDrawablePadding(dp(8));
                pill.setCompoundDrawablesWithIntrinsicBounds(null, null, androidx.core.content.ContextCompat.getDrawable(act, icon), null);
                msgArea.addView(pill);
                style(pill);
            }

            String dayLabel(long ts) {
                java.util.Calendar n = java.util.Calendar.getInstance(), c = java.util.Calendar.getInstance();
                c.setTimeInMillis(ts);
                if (n.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) && n.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)) return "اليوم";
                n.add(java.util.Calendar.DAY_OF_YEAR, -1);
                if (n.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) && n.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)) return "أمس";
                return olderLabel(ts);
            }

            SimpleDateFormat dayKeyFmt = null;   // يُنشأ مرة واحدة (كان يُنشأ لكل رسالة)
            void addDaySep(long ts) {
                if (dayKeyFmt == null) dayKeyFmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
                String key = dayKeyFmt.format(new Date(ts));
                if (key.equals(lastDayKey)) return;
                lastDayKey = key;
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea == null) return;
                TextView sp = MsgViews.sysPill(act, dayLabel(ts));
                daySeps.put(sp, key);
                msgArea.addView(sp);
                style(sp);
            }

            String bodyOf(String raw) {
                if (raw.startsWith("\u21A9 ")) { int nl = raw.indexOf('\n'); if (nl > 0) return raw.substring(nl + 1); }
                return raw;
            }

            LinearLayout addMsg(String text, final boolean mine, String time) { return addMsg(text, mine, time, MsgViews.SENT); }

            LinearLayout addMsg(String text, final boolean mine, String time, int state) {
                final LinearLayout b = MsgViews.textBubble(act, text, mine, time, state, fontSp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;   // المرسَلة يميناً والمستلمة يساراً (مطلق، لا يتأثر بالاتجاه)
                lp.setMargins(0, dp(4), 0, dp(4));
                b.setLayoutParams(lp);
                b.setOnClickListener(x -> { if (selecting) toggleSel(b); else msgMenu(b, mine, 0, null); });
                b.setOnLongClickListener(x -> { msgSelect(b, mine, 0, null); return true; });
                attachSwipeReply(b, mine);
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(b);
                style(b);
                SendFx.watch(act, b, bodyOf(text), mine);   // رسالة أُرسلت للتو: تخرج من الحقل بحركة سريعة
                return b;
            }

            void setMsg(View b, String text, boolean mine, String time) {
                if (b instanceof LinearLayout) MsgViews.bind(act, (LinearLayout) b, text, mine, time, MsgViews.SENT, fontSp);
                style(b);
            }

            void addImageMsg(String url, boolean mine, String time) {
                ClipFrame frame = new ClipFrame(act); frame.setRadius(dp(12));
                int size = Math.min(dp(220), (int) (act.getResources().getDisplayMetrics().widthPixels * 0.68f));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
                lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;   // المرسَلة يميناً والمستلمة يساراً (مطلق، لا يتأثر بالاتجاه)
                lp.setMargins(0, dp(4), 0, dp(4));
                frame.setLayoutParams(lp);
                frame.setClipToOutline(true);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(dark ? 0xFF202C33 : 0xFFF0F0F0);
                bg.setCornerRadius(dp(12));
                frame.setBackground(bg);
                {   // إطار 1dp بلون الثيم
                    GradientDrawable bd = new GradientDrawable(); bd.setColor(0x00000000); bd.setCornerRadius(dp(12));
                    bd.setStroke(dp(1), Tk.chatPal != null ? (Tk.chatPal.accent | 0xFF000000) : (dark ? 0xFFE4C45B : 0xFFC29D30)); frame.setForeground(bd);
                }
                frame.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View v, Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
                    }
                });
                ImageView img = new ImageView(act);
                img.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                frame.addView(img);
                img.setImageDrawable(Skeleton.shimmer(dark, 0f));   // هيكل لامع حتى تصل الصورة
                loadImageAsync(img, url);
                LinearLayout t = new LinearLayout(act);
                t.setOrientation(LinearLayout.HORIZONTAL);
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                TextView tt = new TextView(act);
                tt.setText(time); tt.setTextSize(10); tt.setTextColor(0xFFFFFFFF);
                tt.setTypeface(null, android.graphics.Typeface.BOLD);
                tt.setIncludeFontPadding(false);
                t.addView(tt);
                if (mine) {   // علامة الإرسال/الرؤية SVG على الصورة أيضاً
                    ImageView tick = new ImageView(act);
                    tick.setTag("tick");
                    tick.setImageDrawable(new MsgViews.TickDrawable(act, MsgViews.SENT, 0, Tk.tickColor(MsgViews.SENT)));
                    LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
                    tl.setMarginStart(dp(3));
                    t.addView(tick, tl);
                }
                t.setPadding(dp(6), dp(2), dp(6), dp(2));
                GradientDrawable tg = new GradientDrawable();
                tg.setColor(0x99000000); tg.setCornerRadius(dp(8));
                t.setBackground(tg);
                FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2);
                tlp.gravity = Gravity.BOTTOM | Gravity.END;
                tlp.setMargins(0, 0, dp(6), dp(6));
                t.setLayoutParams(tlp);
                frame.addView(t);
                frame.setOnClickListener(v -> {
                    if (selecting) { toggleSel(frame); return; }
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    try { act.startActivity(i); } catch (Exception e) { toast("لا يمكن فتح الصورة"); }
                });
                frame.setOnLongClickListener(x -> { msgSelect(frame, mine, 1, url); return true; });
                attachSwipeReply(frame, mine);
                if (mediaQuote != null) {   // اقتباس الرد فوق الصورة (اسم صاحب الرسالة + النص)، والنقر ينتقل للأصلية
                    View qv = MsgViews.quoteView(act, mediaQuote, true);
                    FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
                    qlp.setMargins(dp(6), dp(6), dp(6), 0);
                    frame.addView(qv, qlp);
                    style(qv);
                    GradientDrawable qg = new GradientDrawable();
                    qg.setColor(0xB3000000); qg.setCornerRadius(dp(10));
                    qv.setBackground(qg);
                }
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(frame);
            }

            void addAudioMsg(final String url, final long durationMs, final boolean mine, String time) {
                final MsgViews.VoiceBubble box = new MsgViews.VoiceBubble(act, mine, formatDuration(durationMs));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;   // المرسَلة يميناً والمستلمة يساراً (مطلق، لا يتأثر بالاتجاه)
                lp.setMargins(0, dp(4), 0, dp(4));
                box.setLayoutParams(lp);
                box.addView(MsgViews.metaRow(act, mine, time, MsgViews.SENT));
                box.playBtn.setOnClickListener(v -> { if (selecting) toggleSel(box); else playAudio(url, box, durationMs); });
                box.setOnClickListener(x -> { if (selecting) toggleSel(box); else msgMenu(box, mine, 2, url); });
                box.setOnLongClickListener(x -> { msgSelect(box, mine, 2, url); return true; });
                attachSwipeReply(box, mine);
                box.track.listener = f -> { if (mediaPlayer != null && playingHandle == box) { try { mediaPlayer.seekTo((int) (mediaPlayer.getDuration() * f)); } catch (Throwable ignored) { } } };
                if (mediaQuote != null) MsgViews.addQuote(act, box, mediaQuote, mine);   // اقتباس الرد داخل فقاعة الصوتية
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(box);
                style(box);
            }

            String formatDuration(long ms) {
                long s = ms / 1000;
                return String.format(Locale.getDefault(), "%d:%02d", s / 60, s % 60);
            }

            void playAudio(String url, final MsgViews.Handle h, final long fallbackMs) {
                chatUserTouched = true;   // لمس الصوتية (ابن للـ ScrollView لا يمرّ على مستمع اللمس): أوقف تثبيت أسفل المحادثة
                try {
                    if (playingHandle == h && mediaPlayer != null) {
                        if (mediaPlayer.isPlaying()) { mediaPlayer.pause(); h.setPlaying(false); }
                        else { mediaPlayer.start(); h.setPlaying(true); tickVoice(h, fallbackMs); }
                        vpPlace();   // الشريط يظهر أثناء التشغيل فقط (كما في الـ HTML)
                        return;
                    }
                    if (mediaPlayer != null) { mediaPlayer.release(); mediaPlayer = null; }
                    if (playingHandle != null) { playingHandle.setPlaying(false); playingHandle.setProgress(0f, null); }
                    playingHandle = h;
                    // الصوتية الجارية تُعرَّف عالمياً (معرّف الرسالة والمحادثة) لتستمر خارج المحادثة ويقود الشريط العائم إليها
                    String nid = (h instanceof View) ? idOfView((View) h) : null;
                    vpId = nid != null ? nid : "u" + url.hashCode();
                    vpChatId = currentChatId; vpOther = otherUid; vpName = otherName == null ? "" : otherName; vpDur = fallbackMs;
                    mediaPlayer = new MediaPlayer();
                    vpReady = false;
                    mediaPlayer.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
                    if (url.startsWith("http")) {
                        mediaPlayer.setDataSource(url);
                    } else {
                        boolean isOgg = url.startsWith("T2dnUw");   // "OggS" بصيغة base64
                        File pf = new File(MediaFiles.played(), "play_" + url.length() + "_" + Math.abs(url.hashCode()) + (isOgg ? ".ogg" : ".m4a"));
                        if (!pf.exists()) {
                            byte[] b = android.util.Base64.decode(url, android.util.Base64.DEFAULT);
                            java.io.FileOutputStream fo = new java.io.FileOutputStream(pf);
                            fo.write(b); fo.close();
                        }
                        mediaPlayer.setDataSource(pf.getAbsolutePath());
                    }
                    final MediaPlayer mpNew = mediaPlayer;
                    mpNew.setOnPreparedListener(mp -> {
                        if (mp != mediaPlayer) return;
                        vpReady = true;
                        mp.start();
                        if (playingHandle != null) playingHandle.setPlaying(true);
                        tickVoice(h, fallbackMs);
                        vpPlace();
                    });
                    mpNew.setOnCompletionListener(mp -> { if (mp == mediaPlayer) vpComplete(); });
                    mpNew.setOnErrorListener((mp, w, e) -> { if (mp == mediaPlayer) vpStop(); return true; });
                    mpNew.prepareAsync();
                    vpPlace();   // يخفي الشريط القديم حتى يبدأ التشغيل الجديد
                } catch (Exception e) { vpId = null; toast("فشل تشغيل الصوت"); }
            }

            /** حلقة تحديث واحدة (80ms): تقدّم فقاعة الصوتية إن كانت ظاهرة + وقت الشريط العائم؛ تستمر خارج المحادثة. */
            void tickVoice(final MsgViews.Handle h, final long fallbackMs) { vpTick(); }

            // ================= شريط الصوتية العائم (#vpBar في الـ HTML بالضبط) =================
            // يظهر أثناء تشغيل الصوتية في كل مكان: داخل المحادثة تحت الرأس (وتحت الرسالة المثبتة)، وخارجها فوق أزرار التنقل
            // (أو أعلى الصفحة حيث لا أزرار تنقل)؛ النقر عليه يفتح المحادثة ويقفز للرسالة، وزر ■ يوقف التشغيل.
            String vpId = null, vpChatId = "", vpOther = "", vpName = "", vpMode = "";
            long vpDur = 0;
            FrameLayout vpBar; TextView vpTxt, vpTime; View vpProg, vpStopDot, vpStopBg;
            FrameLayout vpPauseBtn; ImageView vpPauseIc;
            boolean vpReady = false;   // الصوتية جاهزة (بعد onPrepared): الشريط يبقى ظاهراً أثناء الإيقاف المؤقت
            boolean vpActive() { return mediaPlayer != null && vpId != null && vpReady; }
            /** زر الشريط: إيقاف مؤقت / متابعة (الشريط يبقى ظاهراً بخلاف زر ■ الذي ينهي الصوتية). */
            void vpTogglePause() {
                try {
                    if (!vpActive()) return;
                    if (mediaPlayer.isPlaying()) { mediaPlayer.pause(); if (playingHandle != null) playingHandle.setPlaying(false); }
                    else { mediaPlayer.start(); if (playingHandle != null) playingHandle.setPlaying(true); vpTick(); }
                    vpPlace();
                } catch (Throwable ignored) { }
            }
            final View[] vpEq = new View[3];
            final android.animation.ObjectAnimator[] vpEqA = new android.animation.ObjectAnimator[3];
            boolean vpTicking = false, vpShown = false;

            boolean vpPlaying() {
                try { return mediaPlayer != null && vpId != null && mediaPlayer.isPlaying(); } catch (Throwable t) { return false; }
            }

            void vpTick() {
                if (vpTicking) return;
                vpTicking = true;
                uiH.post(new Runnable() {
                    @Override public void run() {
                        try {
                            if (!vpPlaying()) { vpTicking = false; return; }
                            int dur = Math.max(1, mediaPlayer.getDuration()), pos = mediaPlayer.getCurrentPosition();
                            if (playingHandle != null) playingHandle.setProgress(pos / (float) dur, formatDuration(pos));
                            vpUpdate();
                            uiH.postDelayed(this, 80);
                        } catch (Throwable t) { vpTicking = false; }
                    }
                });
            }

            void buildVp() {
                if (vpBar != null) return;
                vpBar = new FrameLayout(act);
                vpBar.setClickable(true);
                vpBar.setContentDescription("الانتقال إلى الرسالة الصوتية");
                vpBar.setClipToOutline(true);
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);   // المعادل (eq) يميناً ثم النص ثم الوقت ثم زر الإيقاف يساراً
                row.setPadding(dp(12), 0, dp(12), 0);
                LinearLayout eq = new LinearLayout(act);
                eq.setOrientation(LinearLayout.HORIZONTAL);
                eq.setGravity(Gravity.BOTTOM);
                for (int i = 0; i < 3; i++) {
                    View b = new View(act);
                    GradientDrawable g = new GradientDrawable(); g.setColor(0xFFE4C45B); g.setCornerRadius(dp(2));
                    b.setBackground(g);
                    b.setPivotY(dp(13));
                    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(3), dp(13));
                    if (i > 0) bl.setMarginStart(dp(2));
                    eq.addView(b, bl);
                    vpEq[i] = b;
                }
                row.addView(eq, new LinearLayout.LayoutParams(-2, dp(13)));
                vpTxt = new TextView(act);
                vpTxt.setText("رسالة صوتية"); vpTxt.setTextSize(12.5f); vpTxt.setTypeface(null, android.graphics.Typeface.BOLD);
                vpTxt.setSingleLine(true); vpTxt.setEllipsize(TextUtils.TruncateAt.END); vpTxt.setIncludeFontPadding(false);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
                tl.setMarginStart(dp(10));
                row.addView(vpTxt, tl);
                vpTime = new TextView(act);
                vpTime.setText("0:00"); vpTime.setTextSize(11.5f); vpTime.setAlpha(0.75f); vpTime.setIncludeFontPadding(false);
                vpTime.setTextDirection(View.TEXT_DIRECTION_LTR);
                LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
                ml.setMarginStart(dp(10));
                row.addView(vpTime, ml);
                vpPauseBtn = new FrameLayout(act);
                vpPauseBtn.setContentDescription("إيقاف مؤقت");
                vpPauseIc = new ImageView(act);
                vpPauseIc.setImageResource(R.drawable.ic_voice_pause);
                vpPauseBtn.addView(vpPauseIc, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
                vpPauseBtn.setOnClickListener(x -> vpTogglePause());
                BabylonFx.press(vpPauseBtn, 0.9f);
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(30), dp(30));
                pl.setMarginStart(dp(4));
                row.addView(vpPauseBtn, pl);
                FrameLayout stop = new FrameLayout(act);
                stop.setContentDescription("إيقاف الصوتية");
                vpStopBg = stop;
                vpStopDot = new View(act);
                stop.addView(vpStopDot, new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER));
                stop.setOnClickListener(x -> vpStop());
                BabylonFx.press(stop, 0.9f);
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(30), dp(30));
                sl.setMarginStart(dp(2));
                row.addView(stop, sl);
                vpBar.addView(row, new FrameLayout.LayoutParams(-1, -1));
                vpProg = new View(act);
                vpProg.setBackgroundColor(0xFFE4C45B);
                vpProg.setScaleX(0f);
                vpProg.addOnLayoutChangeListener((vw, l, t, r, b, ol, ot, or, ob) -> vw.setPivotX(r - l));   // يتقدّم من اليمين مثل right:0
                vpBar.addView(vpProg, new FrameLayout.LayoutParams(-1, dp(2), Gravity.BOTTOM));
                vpBar.setOnClickListener(x -> vpGo());
            }

            void vpStyle(String mode) {
                final boolean inChat = "chat".equals(mode);
                // داخل المحادثة: ألوان الثيم (مثل شريط الرسالة المثبتة)؛ خارجها: لون ثابت لا يتأثر بالثيمات
                int bg = inChat ? Tk.crCard(cSf()) : (dark ? 0xFF1E2A36 : 0xFFFFFFFF);   // خارج المحادثة: نفس لون حقل شريط التنقل (ليلي #1E2A36 / نهاري أبيض)
                int fg = inChat ? Tk.crInk(cText()) : (dark ? 0xFFF1F5F9 : 0xFF17212B);
                int bd = inChat ? Tk.crLine(cBorder()) : (dark ? 0x4DE4C45B : 0x66C29D30);
                final int accent = inChat ? selAcc() : (dark ? 0xFFE4C45B : 0xFFB98710);
                final int accentSoft = inChat ? selAccA(0x2E) : 0x2EE4C45B;
                float r14 = dp(14), r16 = dp(16);
                float r17 = dp(17);
                float[] rad = "chat".equals(mode) ? new float[]{r16, r16, r16, r16, r16, r16, r16, r16}
                        : "bottom".equals(mode) ? new float[]{r17, r17, r17, r17, r17, r17, r17, r17} : new float[]{0, 0, 0, 0, r14, r14, r14, r14};   // الأسفل: كبسولة قصيرة عائمة مستقلة عن انحناء شريط التنقل
                GradientDrawable g = new GradientDrawable();
                g.setColor(bg); g.setCornerRadii(rad);
                if ("chat".equals(mode)) g.setStroke(Math.max(1, dp(1)), bd);   // الإطار الذهبي محذوف (خارج المحادثة)؛ يبقى الحدّ الرمادي داخل المحادثة
                else if ("bottom".equals(mode)) g.setStroke(Math.max(1, dp(1)), dark ? 0x40E4C45B : 0x40C29D30);   // حدّ خفيف يفصلها عن الخلفية
                vpBar.setBackground(g);
                if (vpProg != null) vpProg.setVisibility("bottom".equals(mode) ? View.GONE : View.VISIBLE);   // لا شريط تقدّم يسير من اليمين لليسار في الكبسولة القصيرة
                vpTxt.setTextColor(fg); vpTime.setTextColor(fg);
                int gold = accent;
                vpStopBg.setBackground(null);   // أزرار بلا دائرة: الرمز فقط
                if (vpPauseIc != null) { vpPauseIc.setColorFilter(gold); vpPauseBtn.setBackground(null); }
                GradientDrawable dot = new GradientDrawable(); dot.setColor(gold); dot.setCornerRadius(dp(2.5f));
                vpStopDot.setBackground(dot);
                try {   // أعمدة الموجة وشريط التقدم يتبعان نفس لون التمييز
                    for (int i = 0; i < 3; i++) if (vpEq[i] != null) { GradientDrawable eg = new GradientDrawable(); eg.setColor(accent); eg.setCornerRadius(dp(2)); vpEq[i].setBackground(eg); }
                    if (vpProg != null) vpProg.setBackgroundColor(inChat ? accent : 0xFFE4C45B);
                } catch (Throwable ignored) { }
                if (Build.VERSION.SDK_INT >= 21) vpBar.setElevation("chat".equals(mode) ? dp(4) : "bottom".equals(mode) ? dp(3) : 0);
            }

            void vpEqStart() {
                for (int i = 0; i < 3; i++) {
                    if (vpEqA[i] != null && vpEqA[i].isRunning()) continue;
                    android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(vpEq[i], View.SCALE_Y, 0.25f, 1f);   // vpEq: 3px ↔ 13px
                    a.setDuration(700); a.setRepeatCount(android.animation.ValueAnimator.INFINITE); a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                    a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                    a.start();
                    a.setCurrentPlayTime(i * 250L);
                    vpEqA[i] = a;
                }
            }

            void vpEqStop() {
                for (int i = 0; i < 3; i++) if (vpEqA[i] != null) { vpEqA[i].cancel(); vpEqA[i] = null; }
            }

            void vpUpdate() {
                if (vpBar == null || vpTime == null) return;
                try {
                    int pos = mediaPlayer.getCurrentPosition(), dur = mediaPlayer.getDuration();
                    if (dur <= 0) dur = (int) vpDur;
                    boolean shortPill = "bottom".equals(vpMode);
                    vpTime.setText(shortPill ? formatDuration(pos) : formatDuration(pos) + (dur > 0 ? " / " + formatDuration(dur) : ""));
                    vpProg.setScaleX(dur > 0 ? Math.min(1f, pos / (float) dur) : 0f);
                } catch (Throwable ignored) { }
            }

            final Runnable vpHideRun = () -> { if (!vpActive()) vpHide(); };

            void vpHide() {
                uiH.removeCallbacks(vpHideRun);
                vpEqStop();
                if (vpBar != null && vpBar.getParent() instanceof ViewGroup) ((ViewGroup) vpBar.getParent()).removeView(vpBar);
                vpMode = ""; vpShown = false;
                navGlassSync();   // يعيد موضع زر المجموعة بعد زوال الشريط
            }

            /** يضع الشريط في مكانه حسب الشاشة الحالية (place() في الـ HTML) أو يخفيه إن لم يكن هناك تشغيل. */
            /** هامش الشريط الصوتي العلوي في المحادثة: 3dp تحت شريط التثبيت، أو 3dp تحت الهيدر (له 6dp أصلاً) إن لم يوجد تثبيت. */
            int vpChatTop(ViewGroup target) {
                return target.findViewWithTag("pinnedBar") != null ? dp(3) : -dp(3);
            }

            void vpPlace() {
                try {
                    if (!vpActive()) {
                        // لا تُزل الشريط فوراً: الانتقال بين صوتيتين يمرّ بلحظة «غير جاهز»، والإزالة ثم الإضافة تغيّر ارتفاع الرأس فتهتز المحادثة
                        if (vpBar != null && vpBar.getParent() != null) {
                            uiH.removeCallbacks(vpHideRun);
                            uiH.postDelayed(vpHideRun, 900);
                        } else vpHide();
                        return;
                    }
                    uiH.removeCallbacks(vpHideRun);
                    if (!chatOpen() && vpHiddenPage(curPage)) { vpHide(); return; }   // لا شريط صوتية في أقسام الإعدادات الداخلية وتعديل المعلومات الشخصية
                    buildVp();
                    boolean chat = chatOpen();
                    ViewGroup target; String mode; View nav = null;
                    if (chat) {
                        View tb = v("chatTopBar");
                        if (!(tb instanceof LinearLayout)) return;
                        target = (ViewGroup) tb; mode = "chat";
                    } else {
                        View mp = v("mainPage");
                        if (!(mp instanceof LinearLayout)) return;
                        target = (ViewGroup) mp; nav = v("bottomNav");
                        mode = (nav != null && nav.getVisibility() == View.VISIBLE && target.indexOfChild(nav) >= 0) ? "bottom" : "top";
                    }
                    boolean inPlace = vpBar.getParent() == target && mode.equals(vpMode)
                            && (chat ? target.getChildAt(target.getChildCount() - 1) == vpBar
                                : "bottom".equals(mode) ? target.indexOfChild(vpBar) == target.indexOfChild(nav) - 1 : target.indexOfChild(vpBar) == 0);
                    boolean first = !vpShown;
                    vpStyle(mode);
                    if (inPlace && chat && vpBar.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams cur = (LinearLayout.LayoutParams) vpBar.getLayoutParams();
                        int want = vpChatTop(target);
                        if (cur.topMargin != want) { cur.topMargin = want; vpBar.setLayoutParams(cur); }
                    }
                    if (!inPlace) {
                        if (vpBar.getParent() instanceof ViewGroup) ((ViewGroup) vpBar.getParent()).removeView(vpBar);
                        LinearLayout.LayoutParams lp;
                        if (chat) { lp = new LinearLayout.LayoutParams(-1, dp(34)); lp.setMargins(dp(10), vpChatTop(target), dp(10), dp(6)); }   // تحت الاسم/الصورة وتحت المثبتة: left/right 10، ارتفاع 34
                        else if ("bottom".equals(mode)) {   // كبسولة قصيرة في المنتصف فوق شريط التنقل (لا تلامس انحناءه)
                            int sw = act.getResources().getDisplayMetrics().widthPixels;
                            lp = new LinearLayout.LayoutParams(Math.max(dp(224), (int) (sw * 0.62f)), dp(34));
                            lp.gravity = Gravity.CENTER_HORIZONTAL;
                            lp.setMargins(0, 0, 0, dp(10));
                        }
                        else { lp = new LinearLayout.LayoutParams(-1, dp(32)); lp.topMargin = isProfilePage(curPage) ? sbTop : 0; }   // أعلى الصفحة حيث لا أزرار تنقل
                        int idx = chat ? -1 : "bottom".equals(mode) ? target.indexOfChild(nav) : 0;
                        target.addView(vpBar, idx, lp);
                        vpMode = mode;
                        navGlassSync();
                    }
                    vpBar.setVisibility(View.VISIBLE);
                    if (first) {   // vpIn / vpInUp / vpInChat
                        vpShown = true;
                        final boolean fChat = chat, fBottom = "bottom".equals(mode);
                        vpBar.setAlpha(fChat || fBottom ? 0f : 1f);
                        vpBar.setTranslationY(fChat ? -dp(6) : fBottom ? dp(24) : -dp(32));
                        vpBar.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                    }
                    if (vpPlaying()) vpEqStart(); else vpEqStop();
                    if (vpPauseIc != null) {
                        vpPauseIc.setImageResource(vpPlaying() ? R.drawable.ic_voice_pause : R.drawable.ic_voice_play);
                        vpPauseBtn.setContentDescription(vpPlaying() ? "إيقاف مؤقت" : "متابعة التشغيل");
                    }
                    vpUpdate();
                } catch (Throwable ignored) { }
            }

            /** إيقاف تام (زر ■ في الشريط، أو خطأ، أو تسجيل خروج). */
            void vpStop() {
                try { if (mediaPlayer != null) { mediaPlayer.release(); } } catch (Throwable ignored) { }
                mediaPlayer = null;
                if (playingHandle != null) { try { playingHandle.setPlaying(false); playingHandle.setProgress(0f, formatDuration(vpDur)); } catch (Throwable ignored) { } playingHandle = null; }
                vpId = null;
                vpPlace();
                vpHide();   // إيقاف يدوي: إخفاء فوري
            }

            /** انتهت الصوتية: تصفير الفقاعة وإخفاء الشريط، ثم تشغيل الصوتية التالية في المحادثة المفتوحة (كحدث ended في الـ HTML). */
            void vpComplete() {
                final String doneId = vpId; final String doneChat = vpChatId;
                if (playingHandle != null) { try { playingHandle.setPlaying(false); playingHandle.setProgress(0f, formatDuration(vpDur)); } catch (Throwable ignored) { } }
                playingHandle = null;
                try { if (mediaPlayer != null) mediaPlayer.release(); } catch (Throwable ignored) { }
                mediaPlayer = null; vpId = null;
                vpPlace();
                try {
                    View curV = doneId == null ? null : msgViewsById.get(doneId);
                    View area = v("messagesArea");
                    if (curV != null && area instanceof LinearLayout && chatOpen() && doneChat.equals(currentChatId)) {
                        LinearLayout ma = (LinearLayout) area;
                        int i0 = ma.indexOfChild(curV);
                        for (int j = i0 + 1; i0 >= 0 && j < ma.getChildCount(); j++) {
                            final View c = ma.getChildAt(j);
                            if (c instanceof MsgViews.VoiceBubble) {
                                final MsgViews.VoiceBubble nb = (MsgViews.VoiceBubble) c;
                                uiH.postDelayed(() -> { if (nb.isAttachedToWindow() && mediaPlayer == null) nb.playBtn.performClick(); }, 150);
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) { }
            }

            /** النقر على الشريط: يفتح المحادثة صاحبة الصوتية (إن لم تكن مفتوحة) ثم يقفز للرسالة ويميّزها (goTo في الـ HTML). */
            void vpGo() {
                final String id = vpId, cid = vpChatId, other = vpOther, name = vpName;
                if (id == null) return;
                if (!(chatOpen() && cid.equals(currentChatId))) { try { openChat(name, other); } catch (Throwable ignored) { } }
                final int[] tries = {0};
                uiH.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (!cid.equals(currentChatId)) return;
                        if (msgViewsById.get(id) != null) { jumpToMsg(id); return; }
                        if (++tries[0] > 40) { toast("تعذر العثور على الرسالة الصوتية"); return; }
                        uiH.postDelayed(this, 150);
                    }
                }, 150);
            }

            /** جلسة مستعادة: اربط الفقاعة بالصوتية الجارية إن وُجدت، وأوقف حالة التشغيل الظاهرة على فقاعة توقف تشغيلها أثناء الغياب. */
            void vpRebindSession(String chatId) {
                try {
                    for (Map.Entry<String, View> e : msgViewsById.entrySet()) {
                        View b = e.getValue();
                        if (!(b instanceof MsgViews.Handle)) continue;
                        boolean live = vpId != null && vpId.equals(e.getKey()) && mediaPlayer != null && chatId.equals(vpChatId);
                        if (live) vpRebind(e.getKey(), b);
                        else if (stashedPlay.remove(e.getKey())) { ((MsgViews.Handle) b).setPlaying(false); ((MsgViews.Handle) b).setProgress(0f, null); }
                    }
                } catch (Throwable ignored) { }
            }
            final java.util.HashSet<String> stashedPlay = new java.util.HashSet<>();

            /** عند رسم رسالة من المحادثة بعد العودة إليها: إن كانت هي الصوتية الجارية تُربط بها الفقاعة الجديدة فتظهر قيد التشغيل. */
            void vpRebind(String id, View bubble) {
                try {
                    if (vpId == null || mediaPlayer == null || !vpId.equals(id) || !currentChatId.equals(vpChatId) || !(bubble instanceof MsgViews.Handle)) return;
                    playingHandle = (MsgViews.Handle) bubble;
                    boolean pl = vpPlaying();
                    playingHandle.setPlaying(pl);
                    int pos = mediaPlayer.getCurrentPosition(), dur = Math.max(1, mediaPlayer.getDuration());
                    playingHandle.setProgress(pos / (float) dur, formatDuration(pos));
                    if (pl) vpTick();
                } catch (Throwable ignored) { }
            }

            void loadImageAsync(final ImageView img, final String url) { loadImageAsync(img, url, 0); }

            /** فشل التحميل (لا إنترنت/ضعيف): يبقى الهيكل اللامع ويُعاد المحاولة حتى تصل الصورة فيختفي فوراً. */
            void retryImage(final ImageView img, final String url, final int attempt) {
                if (!Skeleton.isShimmer(img.getDrawable())) return;   // استُبدل المحتوى بغيره: لا داعي للمحاولة
                final Runnable go = () -> { if (Skeleton.isShimmer(img.getDrawable())) loadImageAsync(img, url, attempt + 1); };
                if (img.isAttachedToWindow()) uiH.postDelayed(() -> { if (img.isAttachedToWindow()) go.run(); else retryOnAttach(img, go); }, Math.min(3000L * (attempt + 1), 15000L));
                else retryOnAttach(img, go);
            }
            void retryOnAttach(final ImageView img, final Runnable go) {
                img.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v0) { img.removeOnAttachStateChangeListener(this); uiH.postDelayed(go, 800); }
                    @Override public void onViewDetachedFromWindow(View v0) { }
                });
            }

            void loadImageAsync(final ImageView img, final String url, final int attempt) {
                IMG_EXEC.execute(() -> {
                    try {
                        Bitmap bmp;
                        final Long ckey = url.startsWith("http") ? null : Long.valueOf(((long) url.length() << 32) | (url.hashCode() & 0xFFFFFFFFL));
                        if (ckey != null) {
                            final Bitmap hit = BMP_CACHE.get(ckey);
                            if (hit != null) { act.runOnUiThread(() -> img.setImageBitmap(hit)); return; }
                        }
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inSampleSize = 2;
                        if (url.startsWith("http")) {
                            java.net.URL u = new java.net.URL(url);
                            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) u.openConnection();
                            conn.setConnectTimeout(12000); conn.setReadTimeout(15000);   // إنترنت ضعيف: يفشل ثم يُعاد بدل الانتظار للأبد
                            conn.setDoInput(true); conn.connect();
                            java.io.InputStream is = conn.getInputStream();
                            bmp = BitmapFactory.decodeStream(is, null, opts);
                            is.close();
                        } else {
                            byte[] b = android.util.Base64.decode(url, android.util.Base64.DEFAULT);
                            if (b.length > 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && Build.VERSION.SDK_INT >= 28) {   // GIF متحرك
                                try {
                                    final android.graphics.drawable.Drawable dr = android.graphics.ImageDecoder.decodeDrawable(
                                            android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b)));
                                    act.runOnUiThread(() -> {
                                        img.setImageDrawable(dr);
                                        if (dr instanceof android.graphics.drawable.AnimatedImageDrawable) {
                                            android.graphics.drawable.AnimatedImageDrawable ad = (android.graphics.drawable.AnimatedImageDrawable) dr;
                                            ad.setRepeatCount(android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE);
                                            ad.start();
                                        }
                                    });
                                    return;
                                } catch (Throwable ignored) { }
                            }
                            bmp = BitmapFactory.decodeByteArray(b, 0, b.length, opts);
                        }
                        final Bitmap fb = bmp;
                        if (fb != null && ckey != null) BMP_CACHE.put(ckey, fb);
                        act.runOnUiThread(() -> {
                            if (fb != null) img.setImageBitmap(fb);
                            else if (url.startsWith("http")) retryImage(img, url, attempt);   // يبقى الهيكل
                            else img.setImageDrawable(null);   // بيانات تالفة لن تُحلّ بالإعادة
                        });
                    } catch (Exception e) {
                        act.runOnUiThread(() -> { if (url.startsWith("http")) retryImage(img, url, attempt); else img.setImageDrawable(null); });
                    }
                });
            }

            // ===== قائمة الرسالة (نسخة طبق الأصل من #msgModal و #selEmojiBar في الـ HTML) =====
            final java.util.Map<String, String> myReact = new java.util.HashMap<>();   // msgId -> إيموجي تفاعلي أنا

            String idOfView(View b) {
                for (java.util.Map.Entry<String, View> en : msgViewsById.entrySet()) if (en.getValue() == b) return en.getKey();
                return null;
            }

            /** نقرة عادية على الرسالة: الشريط + بطاقة الأزرار. */
            void msgMenu(View b, boolean mine) { msgMenu(b, mine, 0, null); }

            void msgMenu(final View b, final boolean mine, final int kind, final String url) {
                final String id = idOfView(b);
                final String raw = kind == 0 ? bodyOf(String.valueOf(b.getContentDescription())) : "";
                MsgMenu.Spec sp0 = new MsgMenu.Spec();
                sp0.canCopy = kind == 0 && raw.trim().length() > 0;
                sp0.canEdit = (kind == 0 || kind == 1 || kind == 4) && mine;   // الصورة/الفيديو: تعديل الوصف (actionEdit في الـ HTML)
                sp0.canDownload = (kind == 1 || kind == 3 || kind == 4) && url != null;
                sp0.downloadLabel = kind == 3 ? "تحميل الملف" : kind == 4 ? "تحميل الفيديو" : "تحميل الصورة";
                sp0.myReaction = id != null && myReact.get(id) != null ? myReact.get(id) : "";
                sp0.canPin = id != null && !currentChatId.isEmpty();
                sp0.pinned = id != null && pinIndexOf(id) >= 0;
                MsgMenu.show(act, b, dark, sbTop, Math.max(navBottom, padBottom), sp0, msgCb(b, mine, kind, url, raw));
            }

            /** الرد بالسحب كما في الـ HTML: رسائلي يمين→يسار ورسائل غيري يسار→يمين، مقاومة متزايدة، وعتبة 72dp. */
            void attachSwipeReply(final View b, final boolean mine) {
                final int dir = mine ? -1 : 1;
                final float[] st = new float[2];
                final boolean[] f = new boolean[2];   // [0] dragging, [1] armed
                b.setOnTouchListener((x, e) -> {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            st[0] = e.getRawX(); st[1] = e.getRawY(); f[0] = false; f[1] = false;
                            return false;
                        case MotionEvent.ACTION_MOVE: {
                            if (selecting) return false;
                            float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1];
                            if (!f[0]) {
                                if (dx * dir > dp(14) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                                    f[0] = true;
                                    x.cancelLongPress(); x.setPressed(false);
                                    if (x.getParent() != null) x.getParent().requestDisallowInterceptTouchEvent(true);
                                } else return false;
                            }
                            float sdx = Math.max(0, dx * dir), maxp = dp(64);
                            float pull = maxp * (1f - (float) Math.exp(-sdx / (maxp * 1.7f)));
                            x.setTranslationX(pull * dir);
                            boolean arm = sdx >= dp(72);
                            if (arm && !f[1]) x.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                            f[1] = arm;
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL: {
                            if (!f[0]) return false;
                            boolean fire = f[1] && e.getActionMasked() == MotionEvent.ACTION_UP;
                            f[0] = false; f[1] = false;
                            x.animate().translationX(0f).setDuration(220).start();
                            if (fire) swipeReply(b, mine);
                            return true;
                        }
                    }
                    return false;
                });
            }

            void swipeReply(View b, boolean mine) {
                String id = idOfView(b);
                Object[] m = id != null ? msgMeta.get(id) : null;
                String type = m != null ? (String) m[0] : "text";
                int kind = "image".equals(type) ? 1 : "audio".equals(type) ? 2 : "file".equals(type) ? 3 : "video".equals(type) ? 4 : 0;
                String raw = kind == 0 && m != null && m[1] != null ? bodyOf(String.valueOf(m[1])) : "";
                msgCb(b, mine, kind, m != null ? (String) m[2] : null, raw).reply();
            }

            /** ضغط مطوّل = دخول وضع التحديد (أو تبديل تحديد الرسالة إن كان الوضع مفعلاً). */
            void msgSelect(final View b, final boolean mine, final int kind, final String url) {
                toggleSel(b);
                String sid = idOfView(b);
                if (fingerDown && sid != null && selIds.contains(sid)) beginDragSel(b);   // الإصبع ما زال على الشاشة: السحب يكمل التحديد
            }

            // ===== تحديد متعدد بضغطة مطوّلة واحدة + سحب (الشات يتمرّر تلقائياً عند الوصول لحافة الأعلى/الأسفل) =====
            boolean fingerDown = false, dragSel = false;
            int dragAnchor = -1;
            float dragY = 0f, dragSelY = 0f;   // dragSelY: موضع الإصبع عند آخر تحديث (التحديد يتبع حركة الإصبع فقط)
            final java.util.LinkedHashSet<String> dragBase = new java.util.LinkedHashSet<>();

            void beginDragSel(View b) {
                View ms = v("messagesScroll"), ar = v("messagesArea");
                if (!(ar instanceof ViewGroup) || ms == null) return;
                ViewGroup area = (ViewGroup) ar;
                View c = b;
                while (c != null && c.getParent() != area) c = c.getParent() instanceof View ? (View) c.getParent() : null;
                if (c == null) return;
                dragAnchor = area.indexOfChild(c);
                dragBase.clear(); dragBase.addAll(selIds);
                dragSel = true;
                dragSelY = dragY;
                android.view.ViewParent msParent = ms.getParent();
                if (msParent != null) msParent.requestDisallowInterceptTouchEvent(true);   // لا يسرق الـ ScrollView السحب فيتحوّل لتمرير عادي
                ms.postOnAnimation(dragScrollRun);
            }

            void dragSelTouch(android.view.MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: fingerDown = true; dragSel = false; dragY = ev.getRawY(); break;
                    case android.view.MotionEvent.ACTION_MOVE:
                        dragY = ev.getRawY();
                        // التحديد يتبع حركة إصبعي أنا فقط (أكثر من 3dp)؛ تمرير الصفحة بمفردها أو ارتجاف خفيف لا يحدد رسائل
                        if (dragSel && Math.abs(dragY - dragSelY) >= dp(3)) { dragSelY = dragY; dragSelUpdate(); }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL: fingerDown = false; dragSel = false; break;
                    default: break;
                }
            }

            /** يحدّد كل الرسائل بين رسالة البداية والرسالة تحت الإصبع (والرجوع للخلف يلغي ما بعدها). */
            void dragSelUpdate() {
                View ar = v("messagesArea");
                if (!dragSel || !(ar instanceof ViewGroup) || dragAnchor < 0) return;
                ViewGroup area = (ViewGroup) ar;
                java.util.HashMap<View, String> idOf = new java.util.HashMap<>();
                for (Map.Entry<String, View> en : msgViewsById.entrySet()) idOf.put(en.getValue(), en.getKey());
                int[] loc = new int[2];
                area.getLocationOnScreen(loc);
                float y = dragY - loc[1];
                int cur = -1; float best = Float.MAX_VALUE;
                for (int i = 0; i < area.getChildCount(); i++) {
                    View c = area.getChildAt(i);
                    if (c.getVisibility() != View.VISIBLE || !idOf.containsKey(c)) continue;
                    float d = y < c.getTop() ? c.getTop() - y : (y > c.getBottom() ? y - c.getBottom() : 0f);
                    if (d < best) { best = d; cur = i; }
                }
                if (cur < 0) return;
                int lo = Math.min(dragAnchor, cur), hi = Math.max(dragAnchor, cur);
                java.util.LinkedHashSet<String> ns = new java.util.LinkedHashSet<>(dragBase);
                for (int i = lo; i <= hi; i++) {
                    String id = idOf.get(area.getChildAt(i));
                    if (id != null && area.getChildAt(i).getVisibility() == View.VISIBLE) ns.add(id);
                }
                if (ns.equals(selIds)) return;
                selIds.clear(); selIds.addAll(ns);
                try { area.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) { }
                refreshSel();
            }

            /** تمرير تلقائي أثناء السحب قرب حافة الأعلى/الأسفل، والسرعة تزداد كلما اقترب الإصبع من الحافة. */
            final Runnable dragScrollRun = new Runnable() {
                @Override public void run() {
                    if (!dragSel) return;
                    View ms = v("messagesScroll");
                    if (ms == null) { dragSel = false; return; }
                    int[] l = new int[2];
                    ms.getLocationOnScreen(l);
                    float zone = dp(90), maxSp = dp(18);
                    float topEdge = l[1] + ms.getPaddingTop() + dp(30), botEdge = l[1] + ms.getHeight() - ms.getPaddingBottom() - dp(30);
                    float dy = 0f;
                    if (dragY < topEdge + zone) dy = -Math.min(1.6f, (topEdge + zone - dragY) / zone) * maxSp;
                    else if (dragY > botEdge - zone) dy = Math.min(1.6f, (dragY - (botEdge - zone)) / zone) * maxSp;
                    if (dy != 0f) { chatUserTouched = true; ms.scrollBy(0, Math.round(dy)); }
                    // لا تحديث هنا: تمرير الصفحة بمفردها (إصبع ثابت) لا يحدد رسائل جديدة، يحدد فقط عند تحريك الإصبع
                    ms.postOnAnimation(this);
                }
            };

            MsgMenu.Cb msgCb(final View b, final boolean mine, final int kind, final String url, final String raw) {
                return new MsgMenu.Cb() {
                    @Override public void reply() {
                        String fnm = "ملف";
                        if (kind == 3) { Object[] fm = msgMeta.get(idOfView(b)); if (fm != null && fm.length > 6 && fm[6] != null) fnm = String.valueOf(fm[6]); }
                        String r = kind == 0 ? raw : (kind == 1 ? "صورة" : kind == 4 ? "فيديو" : kind == 3 ? "\uD83D\uDCCE " + fnm : "بصمة صوتية");
                        replyText = r.length() > 40 ? r.substring(0, 40) + "…" : r;
                        replyId = idOfView(b); replyMine = mine; replyKind = kind == 1 ? "image" : kind == 2 ? "audio" : kind == 3 ? "file" : kind == 4 ? "video" : "text";
                        String ownerNm = replyOwner(mine);
                        {
    String _rUid = mine ? myUid : otherUid;
    boolean _rVer = mine ? Boolean.TRUE.equals(myVerifiedCache) : otherVerified;
    _rVer = _rVer || Boolean.TRUE.equals(verifiedByUid.get(_rUid))
        || Boolean.TRUE.equals(devByUid.get(_rUid))
        || "iL9tzlqX0uVmj891v3insFLUJvb2".equals(_rUid)
        || "Kk1A25rL0jR2KcEyS8a3BTsDb732".equals(_rUid);
    String _rLbl = ownerNm.isEmpty() ? "الرد على الرسالة" : "الرد على " + (_rVer ? withVerified(ownerNm) : ownerNm);
    setLabel("replyLabel", _rLbl, icon("ic_reply", 16));
    TextView _rlTv = tv("replyLabel");
    if (_rlTv != null && _rVer) { pinSingleLineTitle(_rlTv); SearchPage.Seal.live(_rlTv); }
}
                        { TextView rl_ = tv("replyLabel"); if (rl_ != null) { rl_.setCompoundDrawablePadding(dp(5)); rl_.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, icon("ic_reply", 16), 0); style(rl_); } }
                        TextView rp = tv("replyPreviewText");
                        if (rp != null) rp.setText(MsgViews.iconize(act, replyText, rp.getCurrentTextColor(), 14));
                        vis("replyPreviewBar", true);
                        final EditText mi = et("messageInput");
                        if (mi != null) {
                            mi.requestFocus();
                            mi.postDelayed(() -> { try { ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(mi, 0); } catch (Throwable ignored) { } }, 120);   // الكيبورد يفتح تلقائياً عند الرد
                        }
                    }
                    @Override public void copy() {
                        ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("msg", raw));
                        toast("تم نسخ النص!");
                    }
                    @Override public void download() {
                        if (kind == 3) {
                            Object[] fm = msgMeta.get(idOfView(b));
                            saveFileMsg(url, fm != null && fm.length > 6 && fm[6] != null ? String.valueOf(fm[6]) : "file");
                        } else if (kind == 4) saveVideoMsg(url);
                        else saveImageMsg(url);
                    }
                    @Override public void edit() {
                        if (kind == 1 || kind == 4) { editMediaFromMenu(b, kind, url); return; }
                        editing = b; replyText = null;
                        setLabel("replyLabel", "تعديل الرسالة", icon("ic_edit", 16));
                        { TextView rl_ = tv("replyLabel"); if (rl_ != null) { rl_.setCompoundDrawablePadding(dp(5)); rl_.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, icon("ic_edit", 16), 0); style(rl_); } }
                        TextView rp2 = tv("replyPreviewText");
                        if (rp2 != null) rp2.setText(raw);
                        vis("replyPreviewBar", true);
                        EditText mi2 = et("messageInput");
                        if (mi2 != null) {
                            mi2.setText(raw);
                            mi2.setSelection(raw.length());
                            mi2.requestFocus();
                        }
                        toast("أدخل التعديل ثم اضغط إرسال");
                    }
                    @Override public void delete() { msgDeleteDialog(b); }
                    @Override public void react(String emoji) { reactTo(b, emoji); if (selecting) clearSel(); }
                    @Override public void pin() { togglePin(idOfView(b)); }
                };
            }

            // =====================================================================
            //  تحديد عدة رسائل (multiSelectBar): إغلاق + عدد + تثبيت + إعادة توجيه + حذف
            // =====================================================================
            /**
             * زر/إيماءة الرجوع: لا يُخرج من التطبيق أبداً (يُرجع true دائماً).
             * الترتيب: قائمة الرسالة ← التحديد ← صورة الملف المكبّرة ← بحث المحادثة ← الرد/التعديل ← التسجيل
             * ← المحادثة ← الصفحات الفرعية ← الرئيسية (فلتر «غير المقروءة» ثم لا شيء).
             */
            long lastBackAt = 0L;
            boolean onBack() {
                try {
                    if (StoryViewer.handleBack()) return true;
                    if (MsgMenu.isShowing()) { MsgMenu.dismiss(); return true; }
                    if (chatSelMode) { exitChatSel(true); return true; }
                    if (selecting) { clearSel(); return true; }
                    if (stories != null && stories.isExpanded()) { stories.setCollapsed(true); return true; }   // الرجوع يطوي شريط القصص أولاً

                    if (chatOpen()) {
                        View sp2 = v("chatSearchPanel");
                        if (sp2 != null && sp2.getVisibility() == View.VISIBLE) { click("csX"); hideKb(); return true; }
                        View rb = v("replyPreviewBar");
                        if (rb != null && rb.getVisibility() == View.VISIBLE) {
                            cancelReply();
                            EditText mi = et("messageInput");
                            if (mi != null) mi.setText("");
                            return true;
                        }
                        closeChat();   // الرجوع لا يحذف التسجيل (يُحفظ ويعود عند دخول المحادثة)
                        return true;
                    }

                    // صورة الملف الشخصي المكبّرة تُغلق أولاً
                    if (heroMe != null && heroMe.isExpanded()) { heroMe.reset(); return true; }
                    if (heroOther != null && heroOther.isExpanded()) { heroOther.reset(); return true; }

                    switch (curPage) {
                        case "otherUserProfileView":
                            leaveOtherProfile();
                            return true;
                        case "editProfileView":
                            show("profileView"); return true;
                        case "sessionsView":
                            show("privacySettingsView"); return true;
                        case "devView":
                            show("settingsView"); return true;
                        case "privacySettingsView":
                        case "notificationSettingsView":
                        case "chatSettingsView":
                            show("settingsView"); return true;
                        case "searchView":
                        case "settingsView":
                        case "profileView":
                            show("homeView"); return true;
                        default:
                            if (unreadOnly) { setFilter(false); return true; }
                            // قسم المحادثات: الرجوع مرتين خلال ثانيتين يخرج من التطبيق (الأولى تُظهر تنبيهاً)
                            long nowBack = android.os.SystemClock.uptimeMillis();
                            if (nowBack - lastBackAt < 2000L) { act.finish(); return true; }
                            lastBackAt = nowBack;
                            try { AppToast.show(act, "اضغط مرة أخرى للخروج"); } catch (Throwable ignored) { }
                            return true;
                    }
                } catch (Throwable t) {
                    return true;             // حتى عند أي خطأ لا نُخرج المستخدم
                }
            }

            void toggleSel(View b) {
                String id = idOfView(b);
                if (id == null) return;
                hideKb();
                if (!selecting) {
                    selecting = true; selIds.clear();
                    b.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    buildSelBar();
                }
                if (!selIds.add(id)) selIds.remove(id);
                refreshSel();
            }

            /** الرسالة المحددة: شريط ظل خفيف بعرض الصف كاملاً (بدل الإطار القديم). */
            final java.util.HashMap<View, Object[]> selRings = new java.util.HashMap<>();

            /** انحناءات الفقاعة (TL,TR,BR,BL) + إزاحة: الزاوية المدبّبة 6dp (أسفل اليمين للمرسلة وأسفل اليسار للمستلمة). */
            float[] bubbleRadii(View mv, float add) {
                float big = (mv instanceof FrameLayout ? dp(12) : "bubEmoji".equals(mv.getTag()) ? dp(14) : dp(radius)) + add, tail = dp(6) + add;
                float[] r = {big, big, big, big, big, big, big, big};
                Object t = mv.getTag();
                String ts = t instanceof String ? (String) t : "";
                if (ts.contains("bubMine")) { r[4] = tail; r[5] = tail; }
                else if (ts.contains("bubOther")) { r[6] = tail; r[7] = tail; }
                return r;
            }

            /** لون الظل الخفيف حسب الثيم: داكن ← أبيض شفاف، فاتح ← لون الثيم (accent) شفاف. */
            int bandBase() { return dark ? 0xFFFFFFFF : selAcc(); }
            int bandAlpha() { return dark ? 0x26 : 0x2E; }

            /** شريط ظل خفيف بعرض الصف كاملاً (حتى الجهة المقابلة للرسالة)، يتبع الرسالة لحظياً ويلتحم مع الصفوف المحددة المتجاورة. */
            Drawable makeBand(final View mv, final int alpha) {
                final android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);   // الجزء الممتلئ
                pt.setStyle(android.graphics.Paint.Style.FILL);
                pt.setColor(bandBase());
                pt.setAlpha(alpha);
                final android.graphics.Paint pf = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);   // أطراف متلاشية (أعلى/أسفل)
                pf.setStyle(android.graphics.Paint.Style.FILL);
                pf.setAlpha(alpha);
                final float fade = dp(7);   // (التلاشي يُحسب الآن داخل draw بارتفاع 5dp داخل حدود الرسالة)
                return new Drawable() {
                    /** تدرّج ناعم من الشفاف إلى لون الشريط (يتحكم alpha الفرشاة بالشدة النهائية). */
                    void fadeRect(android.graphics.Canvas c, float x0, float y0, float x1, float y1, boolean toTop) {
                        int base = bandBase() & 0x00FFFFFF;
                        int[] cols = {base, base | 0x66000000, base | 0xFF000000};
                        float[] pos = {0f, 0.55f, 1f};
                        float a = toTop ? y0 : y1, b = toTop ? y1 : y0;   // أول لون عند الحافة الخارجية (شفاف)
                        pf.setShader(new android.graphics.LinearGradient(0, a, 0, b, cols, pos, android.graphics.Shader.TileMode.CLAMP));
                        c.drawRect(x0, y0, x1, y1, pf);
                    }
                    @Override public void draw(android.graphics.Canvas c) {
                        ViewGroup pr = (ViewGroup) mv.getParent();
                        if (pr == null) return;
                        int i = pr.indexOfChild(mv);
                        View prev = i > 0 ? pr.getChildAt(i - 1) : null, next = (i >= 0 && i < pr.getChildCount() - 1) ? pr.getChildAt(i + 1) : null;
                        boolean joinUp = prev != null && selRings.containsKey(prev), joinDown = next != null && selRings.containsKey(next);
                        float ty = mv.getTranslationY();
                        final float ext = dp(3);   // تمديد الشريط 3dp للأعلى و3dp للأسفل
                        float top = mv.getTop() + ty - ext, bottom = mv.getBottom() + ty + ext, w = pr.getWidth();
                        // مجاورة محددة: الشريط يمتد نصف الفراغ ليلتحم بها بلا خط فاصل؛ وإلا يبدأ بهامش 6dp ثم يتلاشى للخارج
                        float up = joinUp ? Math.max(0, mv.getTop() - prev.getBottom() - 2 * ext) / 2f : 0f;
                        float down = joinDown ? Math.max(0, next.getTop() - mv.getBottom() - 2 * ext) / 2f : 0f;
                        // الحافتان العلوية/السفلية تتلاشيان بلطف جداً «داخل» حدود الرسالة فقط (لا يتعدى التلاشي إلى الفراغ بين الرسالتين)؛
                        // وجهة الالتحام بمجاورة محددة تبقى ممتلئة بلا تلاشٍ كي لا يظهر خط فاصل
                        float f = Math.min(dp(5), (bottom - top) / 3f) * 0.45f;   // منطقة التلاشي أقل بـ 50% عمّا كانت (0.9 ← 0.45)
                        float yT = top - up + (joinUp ? 0f : f), yB = bottom + down - (joinDown ? 0f : f);
                        if (yB > yT) c.drawRect(0, yT, w, yB, pt);
                        if (!joinUp) fadeRect(c, 0, top, w, top + f, true);
                        if (!joinDown) fadeRect(c, 0, bottom - f, w, bottom, false);
                    }
                    @Override public void setAlpha(int a) { pt.setAlpha(a); pf.setAlpha(a); invalidateSelf(); }
                    @Override public void setColorFilter(android.graphics.ColorFilter cf) { pt.setColorFilter(cf); pf.setColorFilter(cf); }
                    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
                };
            }

            /** يضيف الشريط إلى overlay الأب ويعيد {الأب، الشريط} لإزالته لاحقاً. */
            Object[] addBand(View mv, int alpha) {
                if (mv == null || !(mv.getParent() instanceof ViewGroup)) return null;
                ViewGroup par = (ViewGroup) mv.getParent();
                Drawable d = makeBand(mv, alpha);
                d.setBounds(0, -dp(24), Math.max(par.getWidth(), 1), Math.max(par.getHeight(), mv.getBottom()) + dp(24));
                par.getOverlay().add(d);
                par.invalidate();
                return new Object[]{par, d};
            }

            void removeBand(Object[] b) {
                if (b == null) return;
                try { ((ViewGroup) b[0]).getOverlay().remove((Drawable) b[1]); ((ViewGroup) b[0]).invalidate(); } catch (Throwable ignored) { }
            }

            void markSel(final View mv, boolean on) {
                if (mv == null) return;
                removeBand(selRings.remove(mv));
                if (Build.VERSION.SDK_INT >= 23) mv.setForeground(null);
                else mv.setAlpha(1f);
                if (!on) return;
                Object[] b = addBand(mv, bandAlpha());
                if (b != null) selRings.put(mv, b);
            }

            String firstSel() { return selIds.isEmpty() ? null : selIds.iterator().next(); }

            void refreshSel() {
                if (selIds.isEmpty()) { clearSel(); return; }
                for (Map.Entry<String, View> en : msgViewsById.entrySet()) markSel(en.getValue(), selIds.contains(en.getKey()));
                if (selBar == null) buildSelBar();
                if (selBar == null) return;
                selBar.setVisibility(View.VISIBLE);
                // حقل الكتابة يبقى ظاهراً أثناء التحديد
                selCountTv.setText(selIds.size() + " من الرسائل"); selCountTv.setTextColor(selAcc());
                final boolean one = selIds.size() == 1;
                final String fid = firstSel();
                selPinBtn.setVisibility(one ? View.VISIBLE : View.GONE);
                if (one) selPinIv.setImageResource(pinIndexOf(fid) >= 0 ? R.drawable.ic_sel_unpin : R.drawable.ic_sel_pin);
                final View mv = msgViewsById.get(fid);
                if (one && mv != null) {
                    Object[] m = msgMeta.get(fid);
                    final String type = m != null ? (String) m[0] : "text";
                    final int kind = "image".equals(type) ? 1 : "audio".equals(type) ? 2 : "file".equals(type) ? 3 : "video".equals(type) ? 4 : 0;
                    final String url = m != null ? (String) m[2] : null;
                    final boolean mine = m != null && Boolean.TRUE.equals(m[4]);
                    final String raw = kind == 0 && m != null && m[1] != null ? bodyOf(String.valueOf(m[1])) : "";
                    MsgMenu.showPill(act, mv, dark, selAcc(), selTopInset(), Math.max(navBottom, padBottom),
                            myReact.get(fid) != null ? myReact.get(fid) : "",
                            () -> { clearSel(); msgMenu(mv, mine, kind, url); },
                            msgCb(mv, mine, kind, url, raw));
                } else MsgMenu.dismiss();
                View ms = v("messagesScroll");
                if (selScrollL == null && ms != null) {     // الحبة تتبع الرسالة أثناء التمرير
                    selScrollL = () -> {
                        if (selecting && selIds.size() == 1) MsgMenu.placePill(msgViewsById.get(firstSel()), selTopInset(), Math.max(navBottom, padBottom));
                    };
                    ms.getViewTreeObserver().addOnScrollChangedListener(selScrollL);
                if (ms instanceof ScrollView) {
                    final ScrollView msF = (ScrollView) ms;
                    if (sdFab != null) sdFab.remove();
                    sdFab = ScrollDownFab.install(MassActivity.this, msF, () -> {
                        View c0 = msF.getChildAt(0);
                        if (c0 != null) msF.smoothScrollTo(0, c0.getHeight());
                    });
                    final Runnable sdUpdate = () -> sdFab.setFar(!nearBottom(msF));
                    msF.getViewTreeObserver().addOnScrollChangedListener(sdUpdate::run);
                    if (msF.getChildAt(0) != null) msF.getChildAt(0).addOnLayoutChangeListener((v, a1, a2, a3, a4, a5, a6, a7, a8) -> sdUpdate.run());
                    sdUpdate.run();
                }
                }
            }

            // ---- نقرة واحدة في أي مكان (غير الرسائل وشريط التحديد والحبة) تُلغي التحديد
            float tapX, tapY; long tapT; boolean tapOk;

            boolean rawIn(View vw, float x, float y) {
                if (vw == null || !vw.isShown()) return false;
                int[] l = new int[2]; vw.getLocationOnScreen(l);
                return x >= l[0] && x <= l[0] + vw.getWidth() && y >= l[1] && y <= l[1] + vw.getHeight();
            }

            boolean tapProtected(float x, float y) {
                if (rawIn(selBar, x, y)) return true;                 // أزرار شريط التحديد (✕ / تثبيت / حذف)
                if (MsgMenu.hitPill(x, y)) return true;               // حبة التفاعلات العائمة
                View ms = v("messagesScroll"), area = v("messagesArea");
                if (ms != null && area instanceof ViewGroup && rawIn(ms, x, y)) {   // صف رسالة: النقر عليه يبدّل تحديده
                    int[] l = new int[2]; area.getLocationOnScreen(l);
                    if (msgAtY((ViewGroup) area, y - l[1]) != null) return true;
                }
                return false;
            }

            void globalTap(android.view.MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        tapOk = selecting; tapX = ev.getRawX(); tapY = ev.getRawY(); tapT = ev.getEventTime();
                        break;
                    case android.view.MotionEvent.ACTION_POINTER_DOWN:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        tapOk = false;
                        break;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (tapOk) {
                            float slop = android.view.ViewConfiguration.get(act).getScaledTouchSlop();
                            if (Math.abs(ev.getRawX() - tapX) > slop || Math.abs(ev.getRawY() - tapY) > slop) tapOk = false;
                        }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                        boolean ok = tapOk; tapOk = false;
                        if (!ok || !selecting) return;
                        if (ev.getEventTime() - tapT > android.view.ViewConfiguration.getLongPressTimeout()) return;   // ضغط مطوّل لا نقرة
                        // النقر في مكان عشوائي لم يعد يُلغي التحديد (الإلغاء عبر ✕ أو زر الرجوع)
                        break;
                    default: break;
                }
            }

            void clearSel() {
                selecting = false;
                selIds.clear();
                for (View mv : msgViewsById.values()) markSel(mv, false);
                final FrameLayout old = selBar;
                selBar = null;
                if (old != null) {     // خروج الشريط العلوي بانزلاق للأعلى ثم إزالته
                    old.animate().alpha(0f).translationY(-Math.max(1, selBarH) * 0.6f).setDuration(160)
                            .withEndAction(() -> { if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old); }).start();
                }
                View bb = v("chatBottomBar");
                if (bb != null) bb.setVisibility(View.VISIBLE);
                MsgMenu.dismiss();
            }

            View selPill(int iconRes, String label, int fg, Drawable bg, final Runnable r) {
                LinearLayout p = new LinearLayout(act);
                p.setOrientation(LinearLayout.HORIZONTAL);
                p.setGravity(Gravity.CENTER);
                p.setPadding(dp(14), 0, dp(14), 0);
                p.setBackground(bg);
                p.setClickable(true);
                p.setOnClickListener(x -> r.run());
                ImageView ic = new ImageView(act);
                ic.setImageResource(iconRes); ic.setColorFilter(fg);
                p.addView(ic, new LinearLayout.LayoutParams(dp(18), dp(18)));
                TextView t = new TextView(act);
                t.setText(label); t.setTextSize(13); t.setTextColor(fg);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
                tl.setMarginStart(dp(6));
                p.addView(t, tl);
                BabylonFx.press(p, 0.94f);
                return p;
            }

            GradientDrawable pillBg(int fill, float rDp) {
                GradientDrawable g = new GradientDrawable();
                g.setColor(fill); g.setCornerRadius(dp(rDp));
                return g;
            }

            /** أقصى حد علوي تتجنبه الحبة العائمة: ارتفاع رأس المحادثة (مع شريط التثبيت إن وُجد). */
            int selTopInset() {
                View tb = v("chatTopBar");
                int h = tb != null ? tb.getHeight() : 0;
                return Math.max(Math.max(h, selBarH), sbTop);
            }

            /** ارتفاع رأس المحادثة نفسه (دون شريط الرسالة المثبتة) كي يغطيه شريط التحديد تماماً. */
            int chatHeaderH() {
                View tb = v("chatTopBar");
                if (tb instanceof LinearLayout && ((LinearLayout) tb).getChildCount() > 0) {
                    int bt = ((LinearLayout) tb).getChildAt(0).getBottom();
                    if (bt > 0) return bt;
                }
                return sbTop + dp(4) + dp(54);
            }

            /** زر أيقونة مربّع بحواف 12dp (مثل #selBar .icon-btn في الـ HTML). */
            /** أيقونة بلا مربّع خلفها (شريط تحديد المحادثات). */
            ImageView noBg(ImageView iv) { iv.setBackground(null); return iv; }

            /** لون ثيم المحادثة الحالي (accent) — بابل يبقى ذهبياً. */
            int selAcc() { return Tk.chatPal != null ? (Tk.chatPal.accent | 0xFF000000) : cGold(); }
            int selAccA(int a) { return (selAcc() & 0x00FFFFFF) | (a << 24); }

            /** مربع شفاف بحدّ بلون الثيم (نفس مقاسات goldFrame في شريط تحديد المحادثات). */
            android.graphics.drawable.Drawable themeFrame() {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0x00000000);
                g.setCornerRadius(dp(12));
                g.setStroke(Math.max(1, dp(1.5f)), selAcc());   // الإطار أنحف بـ 1dp (2.5 ← 1.5)
                return g;
            }

            /** أيقونة شريط تحديد الرسائل: مطابقة لأيقونات تحديد المحادثات (40dp، حشوة 10.5، إطار شفاف) بلون الثيم. */
            ImageView selBarIcon(int iconRes, String desc, Runnable r) {
                ImageView iv = noBg(selIcon(iconRes, selAcc(), 0, desc, r));
                iv.setBackground(themeFrame());
                iv.setPadding(dp(7f), dp(7f), dp(7f), dp(7f));   // مثل أزرار تحديد المحادثات: مربع 34dp والرمز 20dp
                return iv;
            }

            /** مربع شفاف بحدّ ذهبي وبنفس انحناء مربع العدسة (14dp). */
            android.graphics.drawable.Drawable goldFrame() {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0x00000000);
                g.setCornerRadius(dp(12));   // انحناء الحواف 12dp
                g.setStroke(Math.max(1, dp(1.5f)), cGold());
                return g;
            }

            ImageView selIcon(int iconRes, int tint, int fill, String desc, final Runnable r) {
                ImageView iv = new ImageView(act);
                iv.setImageResource(iconRes);
                iv.setColorFilter(tint);
                iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                iv.setPadding(dp(10), dp(10), dp(10), dp(10));
                iv.setBackground(pillBg(fill, 12));
                iv.setContentDescription(desc);
                iv.setClickable(true);
                iv.setOnClickListener(x -> r.run());
                BabylonFx.press(iv, 0.9f);
                return iv;
            }

            /**
             * شريط التحديد العلوي — يطابق #selBar في الـ HTML ويحلّ محل رأس المحادثة أثناء التحديد:
             * ✕ + «N محدد» عند البداية، وعند النهاية: تثبيت | إعادة توجيه | حذف. خط ذهبي رفيع أسفله، بلا ظل.
             */
            void buildSelBar() {
                View host = v("chatView");
                if (!(host instanceof FrameLayout)) return;
                if (selBar != null && selBar.getParent() instanceof ViewGroup) ((ViewGroup) selBar.getParent()).removeView(selBar);

                final int h = Math.max(chatHeaderH(), sbTop + dp(54)) + dp(1);   // أطول بـ 1dp
                selBarH = h;
                FrameLayout wrap = new FrameLayout(act);
                wrap.setClickable(true);                       // لا يمرّر اللمس لما خلفه
                // الخلفية: لون صلب ثم تلاشٍ خفيف (10dp) في أسفل الشريط بدل الخط الذهبي، بنفس الارتفاع
                final int surf = Tk.chatSurface(dark);
                final int fadeH = Math.min(dp(10), h / 2);
                View solid = new View(act);
                solid.setBackgroundColor(surf);
                wrap.addView(solid, new FrameLayout.LayoutParams(-1, h - fadeH, Gravity.TOP));
                View fadeV = new View(act);
                fadeV.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{surf, surf & 0x00FFFFFF}));
                FrameLayout.LayoutParams fvp = new FrameLayout.LayoutParams(-1, fadeH, Gravity.TOP);
                fvp.topMargin = h - fadeH;
                wrap.addView(fadeV, fvp);

                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), sbTop, dp(12), 0);
                wrap.addView(row, new FrameLayout.LayoutParams(-1, -1));

                // ---- مطابق لشريط تحديد المحادثات: ✕ عند البداية، العدد في منتصف الشريط، وعند النهاية تثبيت | إعادة توجيه | حذف
                final ImageView selXIv = selBarIcon(R.drawable.ic_mm_x, "إلغاء التحديد", this::clearSel);
                row.addView(selXIv, new LinearLayout.LayoutParams(dp(34), dp(34)));
                row.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));   // فاصل يدفع أزرار النهاية

                selPinIv = selBarIcon(R.drawable.ic_sel_pin, "تثبيت الرسالة",
                        () -> { String id = firstSel(); clearSel(); togglePin(id); });
                selPinBtn = selPinIv;
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(34), dp(34));
                pl.setMarginEnd(dp(8));
                row.addView(selPinIv, pl);

                LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(dp(34), dp(34));
                fl.setMarginEnd(dp(8));
                row.addView(selBarIcon(R.drawable.ic_sel_forward, "إعادة توجيه", this::forwardSel), fl);

                row.addView(selBarIcon(R.drawable.ic_sel_trash, "حذف الرسائل المحددة", this::multiDelete),
                        new LinearLayout.LayoutParams(dp(34), dp(34)));

                // العدد «N من الرسائل» في منتصف الشريط تماماً (مثل «N من المحادثات»: حجم 17 عريض)
                selCountTv = new TextView(act);
                selCountTv.setTextSize(17); selCountTv.setTextColor(selAcc());
                selCountTv.setTypeface(null, android.graphics.Typeface.BOLD);
                selCountTv.setIncludeFontPadding(false);
                selCountTv.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams cntLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
                cntLp.topMargin = sbTop / 2;   // FrameLayout يضيف topMargin كاملاً لمركز الارتفاع؛ نصفه يطابق مركز الصف تحت شريط الحالة
                wrap.addView(selCountTv, cntLp);

                // العدد يتوسّط المساحة الفارغة بين ✕ والأزرار الظاهرة: يزاح عند إخفاء/إظهار التثبيت بانزلاق ناعم
                final boolean[] placed = {false};
                row.addOnLayoutChangeListener((vw, l, t, r, b, ol, ot, or2, ob) -> {
                    int spanL, spanR;
                    int minL = Integer.MAX_VALUE, maxR = Integer.MIN_VALUE;
                    for (int i = 0; i < row.getChildCount(); i++) {
                        View c = row.getChildAt(i);
                        if (c == selXIv || c.getVisibility() == View.GONE || !(c instanceof ImageView)) continue;
                        minL = Math.min(minL, c.getLeft()); maxR = Math.max(maxR, c.getRight());
                    }
                    if (minL == Integer.MAX_VALUE || selXIv.getWidth() == 0) return;
                    if (selXIv.getRight() <= minL) { spanL = selXIv.getRight(); spanR = minL; }   // ✕ على اليسار
                    else { spanL = maxR; spanR = selXIv.getLeft(); }                              // ✕ على اليمين
                    float target = (spanL + spanR) / 2f - row.getWidth() / 2f;
                    selCountTv.animate().cancel();
                    if (!placed[0]) { selCountTv.setTranslationX(target); placed[0] = true; }
                    else selCountTv.animate().translationX(target).setDuration(180)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
                });


                ((FrameLayout) host).addView(wrap, new FrameLayout.LayoutParams(-1, h, Gravity.TOP));
                selBar = wrap;

                // ---- دخول: انزلاق من الأعلى مع ظهور تدريجي
                wrap.setAlpha(0f);
                wrap.setTranslationY(-h * 0.6f);
                wrap.animate().alpha(1f).translationY(0f).setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
            }

            // ---- حذف متعدد: لدي فقط / لدى الكل (openMultiDeleteDialog)
            void multiDelete() {
                if (selIds.isEmpty()) return;
                final List<String> ids = new ArrayList<>(selIds);
                boolean allMine = true;
                for (String id : ids) { Object[] m = msgMeta.get(id); if (m == null || !Boolean.TRUE.equals(m[4])) allMine = false; }
                final int n = ids.size();
                final String cid = currentChatId;
                final String nm = peerName();
                MsgMenu.showMsgDelete(act, dark, n == 1 ? "حذف الرسالة" : "حذف " + n + " رسائل",
                        n == 1 ? "هل ترغب حقًا في حذف هذه الرسالة؟" : "هل ترغب حقًا في حذف هذه الرسائل؟",
                        allMine ? "حذف من عند " + nm + " أيضًا" : null,
                        both -> {
                            if (both && !cid.isEmpty()) { clearSel(); deleteMsgsForAll(ids, null); return; }
                            java.util.Set<String> h = hiddenSet(); h.addAll(ids);
                            sp.edit().putStringSet("hidden_msgs_" + cid, h).apply();
                            clearSel();
                            for (String id : ids) removeMsgView(id, null);
                            fixChatPreviewAfterDelete(cid, false);
                        });
            }

            // ---- إعادة توجيه الرسائل المحددة إلى محادثة أخرى (openForwardPicker / forwardSelected)
            void forwardSel() {
                if (selIds.isEmpty()) return;
                final List<String> names = new ArrayList<>(), uids = new ArrayList<>();
                for (String[] r : chatData) { if (r.length > 4) { names.add(r[0]); uids.add(r[4]); } }
                if (names.isEmpty()) { toast("لا توجد محادثات متاحة"); return; }
                new AlertDialog.Builder(act).setTitle("إعادة توجيه إلى")
                    .setItems(names.toArray(new String[0]), (d, i) -> doForward(uids.get(i)))
                    .setNegativeButton("إلغاء", null).show();
            }

            void doForward(final String targetUid) {
                final List<String> ids = new ArrayList<>(selIds);
                Collections.sort(ids, (a, b) -> {
                    Object[] x = msgMeta.get(a), y = msgMeta.get(b);
                    long tx = x != null ? (Long) x[5] : 0L, ty = y != null ? (Long) y[5] : 0L;
                    return Long.compare(tx, ty);
                });
                String tcid = getChatId(myUid, targetUid);
                long base = System.currentTimeMillis();
                int sent = 0; String last = "";
                for (String id : ids) {
                    Object[] m = msgMeta.get(id);
                    if (m == null) continue;
                    String type = (String) m[0];
                    Map<String, Object> msg = new HashMap<>();
                    msg.put("type", type);
                    if ("file".equals(type)) {
                        if (m[2] == null) continue;
                        String fnm = m.length > 6 && m[6] != null ? String.valueOf(m[6]) : "ملف";
                        msg.put("fileUrl", m[2]); msg.put("fileName", fnm);
                        msg.put("fileSize", m.length > 7 ? m[7] : 0L); msg.put("fileType", fileMimeOf(fnm));
                        msg.put("senderId", myUid); msg.put("createdAt", base + sent);
                        last = "\uD83D\uDCCE " + fnm;
                    } else if ("video".equals(type)) {
                        if (m[2] == null) continue;
                        String fp = m.length > 8 && m[8] != null ? String.valueOf(m[8]) : "";
                        msg.put("videoUrl", m[2]); msg.put("posterUrl", fp); msg.put("data", fp); msg.put("duration", m[3]);
                        if (m[1] != null && !String.valueOf(m[1]).isEmpty()) msg.put("caption", String.valueOf(m[1]));
                        last = "▶ فيديو";
                    } else if ("image".equals(type) || "audio".equals(type)) {
                        if (m[2] == null) continue;
                        msg.put("data", m[2]); msg.put("duration", m[3]);
                        if ("image".equals(type) && m[1] != null && !String.valueOf(m[1]).isEmpty()) msg.put("caption", String.valueOf(m[1]));
                        last = "image".equals(type) ? "📷 صورة" : "🎤 رسالة صوتية";
                    } else {
                        String body = m[1] == null ? "" : bodyOf(String.valueOf(m[1]));
                        if (body.trim().isEmpty()) continue;
                        msg.put("text", body); last = body;
                    }
                    msg.put("sender", myUid);
                    msg.put("timestamp", base + sent);
                    msg.put("read", false);
                    msg.put("forwarded", true);
                    db.collection("chats").document(tcid).collection("messages").add(msg);
                    sent++;
                }
                if (sent == 0) { toast("لا توجد رسائل قابلة لإعادة التوجيه"); return; }
                Map<String, Object> cd = new HashMap<>();
                cd.put("participants", Arrays.asList(myUid, targetUid));
                cd.put("lastMessage", last);
                cd.put("lastMessageAt", System.currentTimeMillis());
                cd.put("lastSender", myUid);
                cd.put("lastStoryReply", false);
                db.collection("chats").document(tcid).set(cd, com.google.firebase.firestore.SetOptions.merge());
                clearSel();
                toast("تمت إعادة توجيه " + sent + (sent == 1 ? " رسالة" : " رسائل"));
            }

            // =====================================================================
            //  تثبيت الرسائل: chats/{id}.pins = [{id, text, by, at}] (حد أقصى 10) + شريط الرسالة المثبتة
            // =====================================================================
            int pinIndexOf(String id) {
                if (id == null) return -1;
                for (int i = 0; i < pins.size(); i++) if (id.equals(pins.get(i).get("id"))) return i;
                return -1;
            }

            @SuppressWarnings("unchecked")
            void listenPins(final String cid) {
                if (pinsListener != null) pinsListener.remove();
                pinsListener = db.collection("chats").document(cid).addSnapshotListener((d, e) -> {
                    if (e != null || d == null || !cid.equals(currentChatId)) return;
                    List<Map<String, Object>> np = new ArrayList<>();
                    Object po = d.get("pins");
                    if (po instanceof List) for (Object o : (List<?>) po) if (o instanceof Map) np.add((Map<String, Object>) o);
                    pins = np;
                    renderPinnedBar();
                    if (selecting) refreshSel();
                });
            }

            void savePins(List<Map<String, Object>> np) {
                pins = np;
                renderPinnedBar();
                Map<String, Object> upd = new HashMap<>();
                upd.put("pins", np);
                db.collection("chats").document(currentChatId).set(upd, com.google.firebase.firestore.SetOptions.merge())
                    .addOnFailureListener(e -> toast("تعذر تحديث التثبيت"));
            }

            void togglePin(String id) {
                if (id == null || currentChatId.isEmpty()) return;
                int ex = pinIndexOf(id);
                List<Map<String, Object>> np = new ArrayList<>(pins);
                if (ex >= 0) {
                    np.remove(ex); pinIdx = -1;
                    toast("تم إلغاء تثبيت الرسالة");
                } else {
                    if (np.size() >= 10) { toast("الحد الأقصى 10 رسائل مثبتة"); return; }
                    Object[] m = msgMeta.get(id);
                    String type = m != null ? (String) m[0] : "text";
                    String txt = "audio".equals(type) ? "♬ بصمة صوتية" : "image".equals(type) ? "▧ صورة" : "video".equals(type) ? "▶ فيديو"
                            : "file".equals(type) ? "\uD83D\uDCCE " + (m != null && m.length > 6 && m[6] != null ? String.valueOf(m[6]) : "ملف")
                            : (m != null && m[1] != null ? bodyOf(String.valueOf(m[1])).trim() : "");
                    if (txt.length() > 90) txt = txt.substring(0, 90);
                    Map<String, Object> pm = new HashMap<>();
                    pm.put("id", id); pm.put("text", txt); pm.put("by", myUid); pm.put("at", System.currentTimeMillis());
                    np.add(pm); pinIdx = np.size() - 1;
                    toast("تم تثبيت الرسالة");
                }
                savePins(np);
            }

            int jumpWaitTries = 0;
            void jumpToMsg(final String id) {
                if (msgViewsById.get(id) == null && localPaging && jumpWaitTries++ < 60) {   // بقية التاريخ المحلي ما زالت تُرسم على دفعات: انتظرها قليلاً
                    uiH.postDelayed(() -> jumpToMsg(id), 150);
                    return;
                }
                jumpWaitTries = 0;
                if (msgViewsById.get(id) == null && olderQ.containsKey(id)) {   // الرسالة قديمة وما زالت تنتظر الرسم على الدفعات: ارسم الباقي الآن ثم انتقل
                    try {
                        java.util.ArrayList<OlderItem> all = new java.util.ArrayList<>(olderQ.values());
                        olderQ.clear(); olderTok++;
                        prependChunk(currentChatId, all);
                    } catch (Throwable ignored) { }
                    uiH.postDelayed(() -> jumpToMsg(id), 80);
                    return;
                }
                final View mv = msgViewsById.get(id);
                View ms = v("messagesScroll");
                if (mv == null || !(ms instanceof ScrollView)) { toast("الرسالة غير موجودة في المحادثة"); return; }
                int y = mv.getTop() - Math.max(0, (ms.getHeight() - mv.getHeight()) / 2);
                ((ScrollView) ms).smoothScrollTo(0, Math.max(0, y));
                uiH.postDelayed(() -> flashMsg(mv, id), 350);
            }

            private final Map<View, android.animation.ValueAnimator> flashAnims = new HashMap<>();

            /** تمييز الرسالة المردود عليها: رسالتي أبيض 20%، والمستلَمة بلون الثيم؛ ينبض مرتين ويتلاشى + نبضة تكبير خفيفة، بلا أي إطار. */
            void flashMsg(final View mv, final String id) {
                if (mv == null) return;
                android.animation.ValueAnimator prev = flashAnims.remove(mv);
                if (prev != null) prev.cancel();
                final Object[] fb = addBand(mv, 0);
                if (fb == null) return;
                final Drawable g = (Drawable) fb[1];
                final float peak = dark ? 0.26f : 0.30f;
                final android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f);
                va.setDuration(1500);
                va.setInterpolator(new android.view.animation.LinearInterpolator());
                va.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    float pulse = (float) (0.5 - 0.5 * Math.cos(4 * Math.PI * t));          // نبضتان
                    float fade = 1f - 0.55f * t;                                            // تخفت تدريجياً
                    g.setAlpha(Math.round(255 * peak * pulse * fade));
                });
                final Runnable done = () -> {
                    flashAnims.remove(mv);
                    removeBand(fb);
                    if (selIds.contains(id)) markSel(mv, true);
                };
                va.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator an) { done.run(); }
                    @Override public void onAnimationCancel(android.animation.Animator an) { done.run(); }
                });
                flashAnims.put(mv, va);
                va.start();
            }

            /** قائمة كل الرسائل المثبتة: بطاقة منحنية تحت الشريط؛ النقر على رسالة ينقلك إليها. */
            void showPinList(final View anchor) {
                if (anchor == null || pins.isEmpty()) return;
                final android.widget.PopupWindow[] pwRef = new android.widget.PopupWindow[1];
                final int accent = selAcc();
                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                col.setPadding(dp(6), dp(6), dp(6), dp(6));
                TextView title = new TextView(act);
                title.setText("الرسائل المثبتة (" + pins.size() + ")");
                title.setTextSize(13); title.setTextColor(accent); title.setTypeface(null, android.graphics.Typeface.BOLD);
                title.setGravity(Gravity.RIGHT);
                title.setPadding(dp(12), dp(8), dp(12), dp(6));
                col.addView(title, new LinearLayout.LayoutParams(-1, -2));
                for (int i = 0; i < pins.size(); i++) {
                    final Map<String, Object> pm = pins.get(i);
                    final int idx = i;
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), 0, dp(10), 0);
                    GradientDrawable base = new GradientDrawable();
                    base.setCornerRadius(dp(11));
                    base.setColor(i == pinIdx ? selAccA(0x22) : 0x00000000);
                    GradientDrawable pr = new GradientDrawable();
                    pr.setCornerRadius(dp(11));
                    pr.setColor(dark ? 0x1AFFFFFF : 0x120F172A);
                    android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
                    sl.addState(new int[]{android.R.attr.state_pressed}, pr);
                    sl.addState(new int[]{}, base);
                    row.setBackground(sl);
                    row.setClickable(true);
                    TextView num = new TextView(act);
                    num.setText("#" + (i + 1));
                    num.setTextSize(12.5f); num.setTextColor(accent); num.setTypeface(null, android.graphics.Typeface.BOLD);
                    row.addView(num, new LinearLayout.LayoutParams(dp(30), -2));
                    TextView t = new TextView(act);
                    t.setText(String.valueOf(pm.get("text") == null ? "" : pm.get("text")));
                    t.setTextSize(14); t.setTextColor(Tk.crInk(cText()));
                    t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    t.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                    t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                    row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                    row.setOnClickListener(x -> {
                        pwRef[0].dismiss();
                        pinIdx = idx;
                        renderPinnedBar();
                        jumpToMsg(String.valueOf(pm.get("id")));
                    });
                    col.addView(row, new LinearLayout.LayoutParams(-1, dp(44)));
                }
                android.widget.ScrollView sv = new android.widget.ScrollView(act);
                sv.setVerticalScrollBarEnabled(false);
                sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                sv.addView(col);
                // القائمة بنفس ألوان حقول المحادثة (نفس لون وحدّ شريط الرسالة المثبتة وحقل الكتابة)
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor((Tk.chatPal == null && dark ? Tk.BAB_CAPSULE_DARK : Tk.crCard(cSf())) | 0xFF000000);
                bg.setCornerRadius(dp(18));
                bg.setStroke(dp(1), Tk.crLine(cBorder()));
                card.setBackground(bg);
                card.setClipToOutline(true);
                card.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
                // زر «إلغاء تحديد الكل»: ثابت أسفل القائمة، يلغي تثبيت كل الرسائل بعد تأكيد
                View sep = new View(act);
                sep.setBackgroundColor(Tk.crLine(cBorder()));
                card.addView(sep, new LinearLayout.LayoutParams(-1, dp(1)));
                TextView clr = new TextView(act);
                clr.setText("إلغاء تحديد الكل");
                clr.setTextSize(14); clr.setTextColor(accent); clr.setTypeface(null, android.graphics.Typeface.BOLD);
                clr.setGravity(Gravity.CENTER);
                clr.setClickable(true);
                GradientDrawable clrPr = new GradientDrawable();
                clrPr.setColor(selAccA(0x22));
                android.graphics.drawable.StateListDrawable clrSl = new android.graphics.drawable.StateListDrawable();
                clrSl.addState(new int[]{android.R.attr.state_pressed}, clrPr);
                clrSl.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0));
                clr.setBackground(clrSl);
                clr.setOnClickListener(x -> {
                    pwRef[0].dismiss();
                    MsgMenu.showMsgConfirm(act, dark, "إلغاء تحديد الكل", "هل تريد إلغاء تثبيت كل الرسائل المثبتة؟", "تأكيد", () -> {
                        pinIdx = -1;
                        savePins(new ArrayList<>());
                    });
                });
                card.addView(clr, new LinearLayout.LayoutParams(-1, dp(48)));
                int w = Math.max(anchor.getWidth(), dp(240));
                int h = Math.min(dp(40) + pins.size() * dp(44) + dp(12) + dp(49), dp(360));
                android.widget.PopupWindow pw = new android.widget.PopupWindow(card, w, h, true);
                pwRef[0] = pw;
                pw.setOutsideTouchable(true);
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setElevation(dp(14));
                card.setAlpha(0f); card.setScaleY(0.92f); card.setPivotY(0f);
                pw.showAsDropDown(anchor, 0, dp(6));
                card.animate().alpha(1f).scaleY(1f).setDuration(160).start();
            }

            /** شريط الرسالة المثبتة تحت رأس المحادثة: خطوط المؤشر + «رسالة مثبتة #n» + النص + زر إلغاء التثبيت. */
            void renderPinnedBar() {
                View tb = v("chatTopBar");
                if (!(tb instanceof LinearLayout)) return;
                LinearLayout top = (LinearLayout) tb;
                View old = top.findViewWithTag("pinnedBar");
                if (old != null) top.removeView(old);
                if (pins.isEmpty()) { pinIdx = -1; vpPlace(); return; }
                if (pinIdx < 0 || pinIdx >= pins.size()) pinIdx = pins.size() - 1;
                final int idx = pinIdx;
                final Map<String, Object> p = pins.get(idx);
                final int n = pins.size();

                // ترتيب ثابت من اليسار لليمين (LTR صريح لتجنّب أي انعكاس): [≡ قائمة] [إلغاء التثبيت] [النص] [مؤشر الخطوط]
                LinearLayout bar = new LinearLayout(act);
                bar.setTag("pinnedBar");
                bar.setOrientation(LinearLayout.HORIZONTAL);
                bar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                bar.setGravity(Gravity.CENTER_VERTICAL);
                bar.setPadding(dp(6), dp(6), dp(10), dp(6));
                bar.setBackground(shape(Tk.chatPal == null && dark ? Tk.BAB_CAPSULE_DARK : Tk.crCard(cSf()), 18, Tk.crLine(cBorder())));   // .pinned-bar{background:var(--cr-card);border:1px solid var(--cr-line)}
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
                blp.setMargins(dp(10), -dp(3), dp(10), 0);   // الهيدر paddingBottom=6dp ← الفاصل الفعلي 3dp
                bar.setLayoutParams(blp);

                // أكثر من رسالتين مثبتتين: زر «خطان أفقيان» على اليسار يفتح قائمة بكل الرسائل المثبتة
                if (n > 2) {
                    final int accent = selAcc();
                    View listBtn = new View(act) {
                        @Override protected void onDraw(android.graphics.Canvas c) {
                            android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                            pt.setColor(accent);
                            pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                            pt.setStrokeWidth(dp(2));
                            float cx = getWidth() / 2f, cy = getHeight() / 2f, hw = dp(8);
                            c.drawLine(cx - hw, cy - dp(3.5f), cx + hw, cy - dp(3.5f), pt);
                            c.drawLine(cx - hw, cy + dp(3.5f), cx + hw, cy + dp(3.5f), pt);
                        }
                    };
                    listBtn.setContentDescription("قائمة الرسائل المثبتة");
                    listBtn.setOnClickListener(x -> showPinList(bar));
                    BabylonFx.press(listBtn, 0.9f);
                    bar.addView(listBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
                }

                if (n <= 2) {   // أكثر من رسالتين: يختفي دبوس إلغاء التثبيت ويبقى زر الخطين (قائمة المثبتات فيها إلغاء الكل)
                ImageView xb = new ImageView(act);
                xb.setImageResource(R.drawable.ic_sel_unpin); xb.setColorFilter(selAcc());   // نفس دبوس إلغاء التثبيت في شريط تحديد الرسالة
                xb.setPadding(dp(8), dp(8), dp(8), dp(8));
                xb.setContentDescription("إلغاء التثبيت");
                xb.setOnClickListener(x -> MsgMenu.showMsgConfirm(act, dark, "إلغاء التثبيت", "هل تريد إلغاء تثبيت هذه الرسالة؟", "تأكيد", () -> {
                    List<Map<String, Object>> np = new ArrayList<>(pins);
                    int at = pinIndexOf(String.valueOf(p.get("id")));
                    if (at >= 0) np.remove(at);
                    pinIdx = -1;
                    savePins(np);
                }));
                BabylonFx.press(xb, 0.9f);
                bar.addView(xb, new LinearLayout.LayoutParams(dp(36), dp(36)));
                }

                // نص الرسالة المثبتة: ملاصق لليمين
                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                TextView hd = new TextView(act);
                hd.setText("رسالة مثبتة" + (n > 1 ? " #" + (idx + 1) : ""));
                hd.setTextSize(13); hd.setTextColor(selAcc()); hd.setTypeface(null, android.graphics.Typeface.BOLD);
                hd.setGravity(Gravity.RIGHT);
                hd.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
                col.addView(hd, new LinearLayout.LayoutParams(-1, -2));
                TextView tx = new TextView(act);
                tx.setTextSize(13.5f); tx.setTextColor(Tk.crInk(cText()));
                tx.setText(MsgViews.iconize(act, String.valueOf(p.get("text") == null ? "" : p.get("text")), Tk.crInk(cText()), 15)); tx.setAlpha(0.85f);
                tx.setMaxLines(1); tx.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tx.setTypeface(null, android.graphics.Typeface.BOLD);
                tx.setGravity(Gravity.RIGHT);
                tx.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
                col.addView(tx, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
                cl.setMarginStart(dp(4)); cl.setMarginEnd(dp(10));
                bar.addView(col, cl);
                col.setOnClickListener(x -> {
                    jumpToMsg(String.valueOf(p.get("id")));
                    if (n > 1) { pinIdx = (idx - 1 + n) % n; renderPinnedBar(); }
                });

                // مؤشر الخطوط عند اليمين
                LinearLayout line = new LinearLayout(act);
                line.setOrientation(LinearLayout.VERTICAL);
                for (int i = 0; i < n; i++) {
                    View seg = new View(act);
                    GradientDrawable sg = new GradientDrawable();
                    sg.setCornerRadius(dp(14));
                    sg.setColor(i == idx ? selAcc() : selAccA(0x55));   // مؤشر الرسالة المثبتة بلون الثيم
                    seg.setBackground(sg);
                    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, 0, 1f);
                    if (i > 0) sl.topMargin = dp(2);
                    line.addView(seg, sl);
                }
                bar.addView(line, new LinearLayout.LayoutParams(dp(3), dp(34)));
                top.addView(bar);
                vpPlace();   // شريط الصوتية يبقى تحت الرسالة المثبتة
            }

            // ---- حذف: لدي فقط / لدى الكل (messageDeleteModal)
            java.util.Set<String> hiddenSet() {
                return new java.util.HashSet<>(sp.getStringSet("hidden_msgs_" + currentChatId, new java.util.HashSet<String>()));
            }

            /** اسم الطرف الآخر في المحادثة المفتوحة (كما في رأس المحادثة). */
            String peerName() {
                try { return dispName(otherUid, otherOrigName.isEmpty() ? otherName : otherOrigName); }
                catch (Throwable t) { return "المستخدم"; }
            }

            /** يحذف رسائل من Firestore لدى الجميع مباشرة (بلا نافذة تأكيد إضافية) ثم يزيلها من الشاشة. */
            void deleteMsgsForAll(final java.util.List<String> ids, final View single) {
                final String cid = currentChatId;
                if (cid.isEmpty() || ids.isEmpty()) { toast("تعذر تحديد الرسائل"); return; }
                com.google.firebase.firestore.WriteBatch wb = db.batch();
                for (String id : ids) wb.delete(db.collection("chats").document(cid).collection("messages").document(id));
                wb.commit().addOnSuccessListener(x -> {
                    for (String id : ids) removeMsgView(id, ids.size() == 1 ? single : null);
                    fixChatPreviewAfterDelete(cid, true);
                    toast(ids.size() == 1 ? "تم حذف الرسالة لدى الجميع" : "تم حذف الرسائل لدى الجميع");
                }).addOnFailureListener(e -> toast(e instanceof com.google.firebase.firestore.FirebaseFirestoreException
                        && ((com.google.firebase.firestore.FirebaseFirestoreException) e).getCode() == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
                        ? "تعذر الحذف: قواعد Firestore لا تسمح بذلك" : "تعذر حذف الرسالة؛ تحقق من الاتصال والصلاحيات"));
            }

            void msgDeleteDialog(final View b) {
                final String id = idOfView(b);
                final String cid = currentChatId;
                Object[] m = id != null ? msgMeta.get(id) : null;
                final boolean mine = m != null && Boolean.TRUE.equals(m[4]);
                String time = "";
                if (m != null && m.length > 5 && m[5] instanceof Number) {
                    time = new java.text.SimpleDateFormat("h:mm", Locale.US).format(new java.util.Date(((Number) m[5]).longValue()));
                }
                final String nm = peerName();
                MsgMenu.showMsgDelete(act, dark, "حذف الرسالة", "هل ترغب حقًا في حذف هذه الرسالة؟",
                        mine ? "حذف من عند " + nm + " أيضًا" : null,
                        both -> {
                            if (both && id != null && !cid.isEmpty()) { deleteMsgsForAll(java.util.Collections.singletonList(id), b); return; }
                            if (id != null) { java.util.Set<String> h = hiddenSet(); h.add(id); sp.edit().putStringSet("hidden_msgs_" + cid, h).apply(); }
                            removeMsgView(id, b);
                            fixChatPreviewAfterDelete(cid, false);
                        });
            }

            /** آخر رسالة ما زالت ظاهرة في المحادثة المفتوحة: {preview, ts, mine} أو null إن لم تبقَ رسائل. */
            Object[] lastRemainingMsg() {
                Object[] best = null; long bt = -1;
                for (Map.Entry<String, Object[]> e : msgMeta.entrySet()) {
                    Object[] m = e.getValue();
                    if (m == null || m.length < 6 || !(m[5] instanceof Number) || e.getKey().startsWith("ghost_")) continue;
                    long ts = ((Number) m[5]).longValue();
                    if (ts < bt) continue;
                    String type = String.valueOf(m[0]), pv;
                    if ("file".equals(type)) pv = "\uD83D\uDCCE " + (m.length > 6 && m[6] != null ? m[6] : "ملف");
                    else if ("image".equals(type)) pv = "📷 صورة";
                    else if ("video".equals(type)) pv = "▶ فيديو";
                    else if ("audio".equals(type)) pv = "🎤 رسالة صوتية";
                    else pv = m[1] == null ? "" : String.valueOf(m[1]);
                    bt = ts; best = new Object[]{pv, ts, Boolean.TRUE.equals(m[4])};
                }
                return best;
            }

            /** بعد الحذف: وصف المحادثة في القائمة يتبع آخر رسالة متبقية (لدى الكل: يُحدَّث مستند المحادثة، لدي فقط: تجاوز محلي). */
            void fixChatPreviewAfterDelete(final String cid, boolean forAll) {
                try {
                    if (cid == null || cid.isEmpty() || !cid.equals(currentChatId)) return;
                    Object[] lr = lastRemainingMsg();
                    String pv = lr == null ? "" : (String) lr[0];
                    if (forAll) {
                        Map<String, Object> cd = new HashMap<>();
                        cd.put("participants", Arrays.asList(myUid, otherUid));
                        cd.put("lastMessage", pv);
                        if (lr != null) { cd.put("lastMessageAt", lr[1]); cd.put("lastSender", Boolean.TRUE.equals(lr[2]) ? myUid : otherUid); }
                        cd.put("lastStoryReply", false);
                        db.collection("chats").document(cid).set(cd, com.google.firebase.firestore.SetOptions.merge());
                        return;
                    }
                    Long docTs = chatTsMap.get(otherUid);
                    long base = docTs == null ? 0L : docTs;
                    String old = sp.getString("lastov_" + cid, null);
                    if (old != null) { try { base = Long.parseLong(old.split("\\|", 3)[0]); } catch (Throwable ignored) { } }
                    long ts = lr == null ? base : ((Number) lr[1]).longValue();
                    sp.edit().putString("lastov_" + cid, base + "|" + ts + "|" + pv).apply();
                    for (int i = 0; i < chatData.size(); i++) {
                        String[] r = chatData.get(i);
                        if (r.length > 4 && r[4].equals(otherUid)) {
                            chatData.set(i, new String[]{r[0], pv, ts > 0 ? listTime(ts) : r[2], r[3], r[4]});
                            break;
                        }
                    }
                    chatTsMap.put(otherUid, ts);
                    buildChats();
                } catch (Throwable ignored) { }
            }

            void removeMsgView(String id, View b) {
                View mv = id != null ? msgViewsById.remove(id) : null;
                if (mv == null) mv = b;
                if (id != null) { myReact.remove(id); selIds.remove(id); msgMeta.remove(id); }
                if (mv != null && mv.getParent() instanceof ViewGroup) ((ViewGroup) mv.getParent()).removeView(mv);
                pruneDaySeps();
                if (selecting) refreshSel();
            }

            /** يحذف فاصل اليوم (اليوم/أمس/التاريخ) إن لم تبقَ تحته أي رسالة، ويحدّث مفتاح آخر يوم كي يعود الفاصل عند وصول رسالة جديدة. */
            void pruneDaySeps() {
                LinearLayout area = (LinearLayout) v("messagesArea");
                if (area == null) return;
                for (int i = 0; i < area.getChildCount(); i++) {
                    View c = area.getChildAt(i);
                    if (!daySeps.containsKey(c)) continue;
                    boolean has = false;
                    for (int j = i + 1; j < area.getChildCount(); j++) {
                        View n = area.getChildAt(j);
                        if (daySeps.containsKey(n)) break;
                        has = true; break;
                    }
                    if (!has) { area.removeViewAt(i); daySeps.remove(c); i--; }
                }
                String last = "";
                for (int i = 0; i < area.getChildCount(); i++) { String k = daySeps.get(area.getChildAt(i)); if (k != null) last = k; }
                lastDayKey = last;
            }

            // ---- التفاعلات: reactions.<uid> = إيموجي (نفس صيغة الـ HTML). نفس الإيموجي مرة ثانية يزيل تفاعلك فقط.
            void reactTo(View b, String emoji) {
                String id = idOfView(b);
                if (id == null || currentChatId.isEmpty() || myUid == null || myUid.isEmpty()) return;
                String cur = myReact.get(id);
                Object val = emoji.equals(cur) ? com.google.firebase.firestore.FieldValue.delete() : emoji;
                db.collection("chats").document(currentChatId).collection("messages").document(id)
                    .update("reactions." + myUid, val)
                    .addOnFailureListener(e -> toast("تعذر إرسال التفاعل"));
            }

            /** يرسم شارات التفاعل أسفل الفقاعة (reactions-row) أو داخل زاوية الصورة (media-react). */
            @SuppressWarnings("unchecked")
            void applyReactions(String id, View bubble, Object raw) {
                if (bubble == null) return;
                java.util.LinkedHashMap<String, int[]> map = new java.util.LinkedHashMap<>();   // emoji -> {count, mine}
                final java.util.HashMap<String, java.util.ArrayList<String>> who = new java.util.HashMap<>();   // emoji -> المتفاعلون
                final boolean known = reactRaw.containsKey(id);   // false = أول رسم عند تحميل المحادثة (بلا حركة)
                final java.util.HashMap<String, Integer> prevCnt = new java.util.HashMap<>();   // emoji -> عدده قبل هذا التحديث
                Object prevRaw = reactRaw.get(id);
                if (prevRaw instanceof java.util.Map) {
                    for (Object pv : ((java.util.Map<String, Object>) prevRaw).values()) {
                        if (pv instanceof String && ((String) pv).length() > 0) { Integer c0 = prevCnt.get(pv); prevCnt.put((String) pv, c0 == null ? 1 : c0 + 1); }
                    }
                }
                reactRaw.put(id, raw);
                final int myVer = (reactVer.containsKey(id) ? reactVer.get(id) : 0) + 1;   // يلغي أي swap قديم معلّق (يمنع صفّين مكرّرين)
                reactVer.put(id, myVer);
                String mineE = null;
                if (raw instanceof java.util.Map) {
                    for (java.util.Map.Entry<String, Object> en : ((java.util.Map<String, Object>) raw).entrySet()) {
                        if (!(en.getValue() instanceof String)) continue;
                        String e = (String) en.getValue();
                        if (e.length() == 0) continue;
                        int[] o = map.get(e); if (o == null) { o = new int[]{0, 0}; map.put(e, o); }
                        o[0]++;
                        java.util.ArrayList<String> wl = who.get(e); if (wl == null) { wl = new java.util.ArrayList<>(); who.put(e, wl); }
                        if (en.getKey().equals(myUid)) { o[1] = 1; mineE = e; wl.add(0, en.getKey()); } else wl.add(en.getKey());
                    }
                }
                if (mineE != null) myReact.put(id, mineE); else myReact.remove(id);

                final View old = bubble.findViewWithTag("reactRow");
                final java.util.HashSet<String> prev = new java.util.HashSet<>();
                if (old instanceof ViewGroup) {
                    ViewGroup og = (ViewGroup) old;
                    for (int q = 0; q < og.getChildCount(); q++) {
                        Object tg = og.getChildAt(q).getTag();
                        if (tg instanceof String && ((String) tg).startsWith("rc:")) prev.add(((String) tg).substring(3));
                    }
                }
                // تفاعلات أُزيلت: تُحرَّك قبل حذفها
                final java.util.ArrayList<View> gone = new java.util.ArrayList<>();
                if (old instanceof ViewGroup && known) {
                    ViewGroup og = (ViewGroup) old;
                    for (int q = 0; q < og.getChildCount(); q++) {
                        Object tg = og.getChildAt(q).getTag();
                        if (tg instanceof String && ((String) tg).startsWith("rc:") && !map.containsKey(((String) tg).substring(3))) gone.add(og.getChildAt(q));
                    }
                }

                final LinearLayout rowL;
                if (map.isEmpty()) rowL = null;
                else {
                    rowL = new LinearLayout(act);
                    rowL.setOrientation(LinearLayout.HORIZONTAL);
                    rowL.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                    rowL.setTag("reactRow");
                    int shown = 0;
                    final boolean ownBubble = bubble.getTag() instanceof String && ((String) bubble.getTag()).contains("bubMine");   // الفقاعة رسالتي (ذهبي/لون الثيم)
                    for (java.util.Map.Entry<String, int[]> en : map.entrySet()) {
                        if (shown == 3) break;
                        final String chipEmoji = en.getKey();
                        View chip = reactChip(chipEmoji, en.getValue()[0], en.getValue()[1] == 1, who.get(chipEmoji), bubble instanceof FrameLayout, ownBubble);
                        chip.setTag("rc:" + chipEmoji);
                        // النقر على تفاعل موجود = تفاعلك بنفس الإيموجي (تظهر صورتك بجانبه)، وإعادة النقر تزيله
                        chip.setOnClickListener(x -> { if (selecting) toggleSel(bubble); else reactTo(bubble, chipEmoji); });
                        chip.setOnLongClickListener(x -> bubble.performLongClick());
                        BabylonFx.press(chip, 0.94f);
                        rowL.addView(chip);
                        shown++;
                    }
                    if (map.size() > shown) rowL.addView(reactChip("+" + (map.size() - shown), 1, false, null, bubble instanceof FrameLayout, ownBubble));
                }

                final Runnable swap = () -> {
                    try {
                        Integer cv = reactVer.get(id);
                        if (cv == null || cv != myVer) return;                      // جاء تحديث أحدث: تجاهل هذا
                        if (bubble.getWindowToken() == null && bubble.getParent() == null) return;   // الفقاعة أُزيلت
                        // احذف كل صفوف التفاعل القديمة (لا واحداً فقط) حتى لا يتراكم صفّان
                        for (int guard = 0; guard < 4; guard++) {
                            View r0 = bubble.findViewWithTag("reactRow");
                            if (r0 == null) break;
                            if (r0.getParent() instanceof ViewGroup) ((ViewGroup) r0.getParent()).removeView(r0); else break;
                        }
                        if (rowL == null) return;
                        if (bubble instanceof FrameLayout) {            // صورة: شارة داخل الزاوية السفلية
                            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
                            lp.gravity = Gravity.BOTTOM | Gravity.LEFT;
                            lp.setMargins(dp(8), 0, 0, dp(8));
                            ((FrameLayout) bubble).addView(rowL, lp);
                        } else if ("bubEmoji".equals(bubble.getTag()) && placeEmojiReactions(bubble, rowL)) {
                            // إيموجي: التفاعل في سطر الوقت نفسه، في الجهة المقابلة للوقت (يسار الوقت لرسائلي)
                        } else if (bubble instanceof LinearLayout) {   // نص/صوت: صف أسفل الفقاعة (تحت الوقت و✓) كما في التصميم الأصلي
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                            lp.gravity = "bubEmoji".equals(bubble.getTag()) ? Gravity.CENTER_HORIZONTAL : Gravity.START;   // إيموجي: التفاعل في المنتصف
                            lp.topMargin = dp(4);
                            ((LinearLayout) bubble).addView(rowL, lp);
                        }
                        if (known) {                                    // حركة الإيموجي فقط: للجديد أو للذي زاد عدده
                            for (int q = 0; q < rowL.getChildCount(); q++) {
                                Object tg = rowL.getChildAt(q).getTag();
                                if (!(tg instanceof String) || !((String) tg).startsWith("rc:")) continue;
                                String em = ((String) tg).substring(3);
                                int[] now = map.get(em);
                                Integer was = prevCnt.get(em);
                                if (now != null && (was == null || now[0] > was)) reactPopIn(rowL.getChildAt(q), em, was == null);
                            }
                        }
                    } catch (Throwable t) { android.util.Log.e("BABYLON_REACT", "swap", t); }
                };
                if (gone.isEmpty()) bubble.post(swap);   // بعد انتهاء المرور الحالي على الواجهة (لا تعديل أثناء القياس/الرسم)
                else {
                    final int[] left = {gone.size()};
                    for (View gv : gone) reactPopOut(gv, () -> { if (--left[0] == 0) bubble.post(swap); });
                }
            }

            /** رسالة نصية: يضع كبسولة التفاعل بجانب الوقت و✓ في السطر نفسه وبنفس المستوى. */
            boolean placeTextReactions(View bubble, View rowL) {
                View meta = bubble.findViewWithTag("textMeta");
                if (meta == null || !(meta.getParent() instanceof ViewGroup)) return false;
                LinearLayout wrap;
                if (meta.getParent() instanceof LinearLayout && "textMetaRow".equals(((View) meta.getParent()).getTag())) wrap = (LinearLayout) meta.getParent();
                else {
                    ViewGroup par = (ViewGroup) meta.getParent();
                    if (!(par instanceof LinearLayout)) return false;
                    int idx = par.indexOfChild(meta);
                    par.removeView(meta);
                    wrap = new LinearLayout(act);
                    wrap.setTag("textMetaRow");
                    wrap.setOrientation(LinearLayout.HORIZONTAL);
                    wrap.setGravity(Gravity.CENTER_VERTICAL);
                    wrap.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                    wrap.addView(meta, new LinearLayout.LayoutParams(-2, -2));
                    LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
                    wl.gravity = Gravity.START;
                    par.addView(wrap, idx, wl);
                }
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
                rp.setMarginStart(dp(8));
                rp.gravity = Gravity.CENTER_VERTICAL;
                // الكبسولة أطول من سطر الوقت: نلغي الفرق بهوامش سالبة فيبقى ارتفاع السطر كما هو وتتوسّط الكبسولة الوقت و✓ على نفس المستوى
                int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                rowL.measure(spec, spec); meta.measure(spec, spec);
                int extra = rowL.getMeasuredHeight() - meta.getMeasuredHeight();
                if (extra > 0) { rp.topMargin = -(extra / 2); rp.bottomMargin = -(extra - extra / 2); }
                wrap.addView(rowL, rp);
                wrap.setClipChildren(false); wrap.setClipToPadding(false);
                for (View pv = wrap; pv != null; pv = pv.getParent() instanceof View ? (View) pv.getParent() : null) {
                    if (pv instanceof ViewGroup) { ((ViewGroup) pv).setClipChildren(false); ((ViewGroup) pv).setClipToPadding(false); }
                    if (pv == bubble) break;
                }
                return true;
            }

            /** رسالة إيموجي: يضع التفاعل بجانب كبسولة الوقت في السطر نفسه (الوقت يميناً ← التفاعل يساراً، والعكس). */
            boolean placeEmojiReactions(View bubble, View rowL) {
                View meta = bubble.findViewWithTag("emojiMeta");
                if (meta == null || !(meta.getParent() instanceof ViewGroup)) return false;
                MsgViews.MetaReactRow wrap;
                if (meta.getParent() instanceof MsgViews.MetaReactRow) wrap = (MsgViews.MetaReactRow) meta.getParent();
                else {
                    ViewGroup par = (ViewGroup) meta.getParent();
                    if (!(par instanceof LinearLayout)) return false;
                    int idx = par.indexOfChild(meta);
                    ViewGroup.LayoutParams old = meta.getLayoutParams();
                    int g = Gravity.LEFT, top = 0, right = 0;
                    if (old instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams ol = (LinearLayout.LayoutParams) old;
                        if (ol.gravity != -1) g = ol.gravity;
                        top = ol.topMargin; right = ol.rightMargin;
                    }
                    par.removeView(meta);
                    wrap = new MsgViews.MetaReactRow(act, true);   // رسائل الإيموجي: الوقت و✓ أقصى اليمين دائماً والتفاعل أقصى اليسار
                    ViewGroup.MarginLayoutParams mlp = new ViewGroup.MarginLayoutParams(-2, -2);
                    mlp.topMargin = top; mlp.rightMargin = right;
                    wrap.addView(meta, mlp);
                    par.addView(wrap, idx, new LinearLayout.LayoutParams(-1, -2));
                }
                // كبسولة التفاعل في السطر نفسه عند الحافة المقابلة للوقت؛ السطر يقيس الكبسولتين فلا تتراكبان (وتنزل تحت الوقت إن ضاق العرض)
                wrap.addView(rowL, new ViewGroup.MarginLayoutParams(-2, -2));
                for (View pv = wrap; pv != null; pv = pv.getParent() instanceof View ? (View) pv.getParent() : null) {
                    if (pv instanceof ViewGroup) { ((ViewGroup) pv).setClipChildren(false); ((ViewGroup) pv).setClipToPadding(false); }
                    if (pv == bubble) break;
                }
                return true;
            }

            /** ظهور تفاعل: الكبسولة تظهر بتلاشٍ هادئ فقط (بلا قفز/دوران)، والحركة للإيموجي نفسه حسب نوعه (ضحك/بكاء/قلب…). */
            void reactPopIn(final View chip, final String emoji, boolean fresh) {
                try {
                    if (fresh) { chip.setAlpha(0f); chip.animate().alpha(1f).setDuration(140).start(); }
                    chip.post(() -> {
                        try {
                            if (chip instanceof ViewGroup && ((ViewGroup) chip).getChildCount() > 0)
                                EmojiFx.play(((ViewGroup) chip).getChildAt(0), emoji);
                        } catch (Throwable ignored) { }
                    });
                } catch (Throwable ignored) { }
            }

            /** إزالة تفاعل: ينكمش مع دوران معاكس ويتلاشى ثم يُحذف. */
            void reactPopOut(final View chip, final Runnable end) {
                // الإزالة: تلاشٍ سريع فقط (بلا تكبير/دوران للكبسولة)
                chip.animate().alpha(0f).setDuration(140).withEndAction(() -> { try { end.run(); } catch (Throwable ignored) { } }).start();
            }

            final java.util.HashMap<String, Integer> reactVer = new java.util.HashMap<>();   // msgId -> رقم آخر رسم للتفاعلات
            final java.util.HashMap<String, Object> reactRaw = new java.util.HashMap<>();   // msgId -> خريطة التفاعلات الخام (لإعادة الرسم عند وصول الصور)

            /** يعيد رسم شارات كل الرسائل (بعد وصول صور المتفاعلين). */
            void refreshAllReactions() {
                for (java.util.Map.Entry<String, View> en : new java.util.ArrayList<>(msgViewsById.entrySet())) {
                    Object r = reactRaw.get(en.getKey());
                    if (r != null) { try { applyReactions(en.getKey(), en.getValue(), r); } catch (Throwable ignored) { } }
                }
            }

            /** دائرة صورة المتفاعل (أو حرف على ذهبي متدرج إن لم توجد صورة). */
            class ReactAv extends View {
                final Bitmap bmp; final String letter;
                final android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                final android.graphics.Matrix mx = new android.graphics.Matrix();
                ReactAv(Bitmap b, String l) { super(act); bmp = b; letter = l; }
                @Override protected void onDraw(android.graphics.Canvas c) {
                    float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
                    pt.reset(); pt.setAntiAlias(true);
                    if (bmp != null && !bmp.isRecycled()) {
                        android.graphics.BitmapShader bs = new android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
                        float sc = Math.max(2f * r / bmp.getWidth(), 2f * r / bmp.getHeight());
                        mx.reset(); mx.setScale(sc, sc);
                        mx.postTranslate(w / 2f - bmp.getWidth() * sc / 2f, h / 2f - bmp.getHeight() * sc / 2f);
                        bs.setLocalMatrix(mx);
                        pt.setShader(bs);
                        c.drawCircle(w / 2f, h / 2f, r, pt);
                    } else {
                        pt.setShader(new android.graphics.LinearGradient(0, 0, w, h, 0xFFE8C25A, 0xFFB88A1C, android.graphics.Shader.TileMode.CLAMP));
                        c.drawCircle(w / 2f, h / 2f, r, pt);
                        pt.setShader(null); pt.setColor(0xFFFFFFFF); pt.setTextAlign(android.graphics.Paint.Align.CENTER);
                        pt.setTextSize(r * 1.0f); pt.setFakeBoldText(true);
                        android.graphics.Paint.FontMetrics fm = pt.getFontMetrics();
                        c.drawText(letter, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, pt);
                    }
                }
            }

            /** شارة تفاعل بشكل كبسولة: إيموجي + صور المتفاعلين متداخلة (أو العدد إن زادوا عن 3).
             *  تفاعلي أنا = كبسولة بلون الثيم الممتلئ، وتفاعل غيري = كبسولة بلون الثيم الخفيف. */
            View reactChip(String emoji, int count, boolean mine, java.util.List<String> uids, boolean media) { return reactChip(emoji, count, mine, uids, media, false); }

            /** ownBubble = الشارة على فقاعة رسالتي: كبسولة بيضاء بصبغة خفيفة من لون الثيم (نهاري وليلي) لتتضح فوق فقاعتي؛ وحدّ بلون الثيم لتفاعلي أنا. */
            View reactChip(String emoji, int count, boolean mine, java.util.List<String> uids, boolean media, boolean ownBubble) {
                final int acc = selAcc();
                final boolean onMineBubble = ownBubble && !media;
                LinearLayout c = new LinearLayout(act);
                c.setOrientation(LinearLayout.HORIZONTAL);
                c.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                c.setGravity(Gravity.CENTER_VERTICAL);
                c.setPadding(dp(6), dp(3), dp(3), dp(3));
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(20));
                if (onMineBubble) {
                    g.setColor((androidx_blend(0xFFFFFFFF, acc | 0xFF000000, 0.10f) & 0x00FFFFFF) | 0xBF000000);   // أبيض شفاف (زجاجي) + قليل من لون الثيم
                    // بلا إطار/شريط حول كبسولة التفاعل
                } else
                g.setColor(mine ? ((acc & 0x00FFFFFF) | 0xB3000000) : (media ? 0x66000000 : ((acc & 0x00FFFFFF) | 0x33000000)));
                c.setBackground(g);
                TextView t = new TextView(act);
                t.setText(emoji); t.setTextSize(emoji.startsWith("+") ? 11 : 17); t.setIncludeFontPadding(false);   // الإيموجي +2dp (كان 15)
                t.setTextColor(onMineBubble ? acc : (mine || media ? 0xFFFFFFFF : acc));
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
                tl.setMarginEnd(dp(5)); tl.setMarginStart(dp(2));
                c.addView(t, tl);
                if (uids != null && !uids.isEmpty() && uids.size() <= 3) {
                    for (int i = 0; i < uids.size(); i++) {
                        String u = uids.get(i);
                        Bitmap bm = u.equals(myUid) ? photoBmp : (u.equals(otherUid) && otherPhotoBmp != null ? otherPhotoBmp : peerPhotos.get(u));
                        if (bm == null && !u.equals(myUid)) ensurePeerPhoto(u);
                        String nm = u.equals(myUid) ? userName : (u.equals(otherUid) ? otherName : "");
                        String lt = nm != null && nm.length() > 0 ? nm.substring(0, 1).toUpperCase() : "?";
                        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(19), dp(19));
                        if (i > 0) al.setMarginStart(dp(-4));
                        c.addView(new ReactAv(bm, lt), al);
                    }
                } else if (count > 1) {
                    TextView n = new TextView(act);
                    n.setText(String.valueOf(count)); n.setTextSize(11); n.setTypeface(null, android.graphics.Typeface.BOLD);
                    n.setTextColor(onMineBubble ? acc : (mine || media ? 0xFFFFFFFF : acc)); n.setIncludeFontPadding(false);
                    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
                    nl.setMarginEnd(dp(4));
                    c.addView(n, nl);
                } else c.setPadding(dp(7), dp(3), dp(7), dp(3));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
                cl.setMarginEnd(dp(4));
                c.setLayoutParams(cl);
                return c;
            }

            // ---- تحميل الصورة إلى المعرض (Pictures/Babylon)
            void saveImageMsg(final String url) {
                if (url == null) return;
                toast("جارٍ التحميل…");
                new Thread(() -> {
                    try {
                        byte[] data;
                        if (url.startsWith("http")) {
                            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                            conn.setDoInput(true); conn.connect();
                            java.io.InputStream is = conn.getInputStream();
                            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[8192]; int n;
                            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                            is.close();
                            data = bo.toByteArray();
                        } else data = android.util.Base64.decode(url, android.util.Base64.DEFAULT);
                        String mime = (data.length > 3 && data[0] == (byte) 0x89 && data[1] == 'P') ? "image/png"
                                : (data.length > 3 && data[0] == 'R' && data[1] == 'I') ? "image/webp" : "image/jpeg";
                        String ext = mime.equals("image/png") ? ".png" : mime.equals("image/webp") ? ".webp" : ".jpg";
                        String name = "Babylon_" + System.currentTimeMillis() + ext;
                        if (Build.VERSION.SDK_INT >= 29) {
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime);
                            cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Babylon");
                            Uri u = act.getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                            java.io.OutputStream os = act.getContentResolver().openOutputStream(u);
                            os.write(data); os.close();
                        } else {
                            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Babylon");
                            dir.mkdirs();
                            File f = new File(dir, name);
                            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                            fo.write(data); fo.close();
                            android.media.MediaScannerConnection.scanFile(act, new String[]{f.getAbsolutePath()}, new String[]{mime}, null);
                        }
                        act.runOnUiThread(() -> toast("تم حفظ الصورة في المعرض"));
                    } catch (Throwable t) { act.runOnUiThread(() -> toast("تعذر التنزيل")); }
                }).start();
            }

            /** replyOwnerName في الـ HTML: "أنت" لرسالتي، وإلا اسم الطرف الآخر (مع الاسم المخصص). */
            String replyOwner(boolean mineMsg) {
                if (mineMsg) return "أنت";
                return dispName(otherUid, otherOrigName.isEmpty() ? otherName : otherOrigName);
            }

            void cancelReply() { replyText = null; replyId = null; replyKind = "text"; editing = null; vis("replyPreviewBar", false); }
            void scrollDown() {
                View ms = v("messagesScroll");
                if (ms != null) {
                    ms.post(() -> ((ScrollView) ms).fullScroll(View.FOCUS_DOWN));
                }
            }

            void send() {
                String t = txt("messageInput");
                if (t.length() == 0) return;
                if (otherDeleted) { toast("لا يمكن مراسلة حساب محذوف"); return; }
                if (blocked) { toast("هذا المستخدم محظور"); return; }
                if (currentChatId.isEmpty() || otherUid.isEmpty()) return;

                String fullText = t;   // نص الرسالة بلا بادئة؛ الرد في حقول replyTo* مثل الـ HTML

                if (editing != null) {
                    setMsg(editing, t, true, now() + " (معدّلة)");
                    EditText mi = et("messageInput");
                    if (mi != null) mi.setText("");
                    cancelReply();
                    return;
                }

                // أكثر من 500 إيموجي (رسالة إيموجي فقط): تُقسَّم إلى رسائل، كل واحدة 500 إيموجي كحدّ أقصى، والباقي في رسالة تالية
                java.util.ArrayList<String> emAll = MsgViews.emojiClusters(fullText);
                if (emAll != null && emAll.size() > EMOJI_CHUNK) {
                    sendEmojiChunks(emAll);
                    return;
                }

                SendFx.arm(et("messageInput"), fullText);   // حركة خروج الفقاعة من الحقل
                Map<String, Object> msg = new HashMap<>();
                msg.put("type", "text");
                msg.put("text", fullText);
                msg.put("sender", myUid);
                msg.put("timestamp", System.currentTimeMillis());
                msg.put("read", false);   // بدونه لا يطابق استعلام read==false فتظهر ✓✓ دائماً
                if (replyText != null) {
                    msg.put("replyTo", replyText);
                    msg.put("replyToId", replyId == null ? "" : replyId);
                    msg.put("replyToSenderId", replyMine ? myUid : otherUid);
                    msg.put("replyToType", replyKind);
                }
                if (blockedByThem) {   // حظرني الطرف الآخر: تظهر عندي فقط ولا تصله أبداً
                    sendGhost(msg);
                    EditText mg = et("messageInput");
                    if (mg != null) mg.setText("");
                    cancelReply();
                    return;
                }
                // أقصى سرعة: الحقل يُفرَّغ فوراً، والرسالة + ميتا المحادثة في دفعة واحدة (طلب شبكة واحد) وتظهر محلياً دون انتظار السيرفر
                EditText mi = et("messageInput");
                if (mi != null) mi.setText("");
                cancelReply();
                com.google.firebase.firestore.DocumentReference msgRef = db.collection("chats").document(currentChatId).collection("messages").document();
                Map<String, Object> chatDoc = new HashMap<>();
                chatDoc.put("participants", Arrays.asList(myUid, otherUid));
                chatDoc.put("lastMessage", fullText);
                chatDoc.put("lastMessageAt", System.currentTimeMillis());
                chatDoc.put("lastSender", myUid);
                chatDoc.put("lastStoryReply", false);
                com.google.firebase.firestore.WriteBatch wb = db.batch();
                wb.set(msgRef, msg);
                wb.set(db.collection("chats").document(currentChatId), chatDoc, com.google.firebase.firestore.SetOptions.merge());
                wb.commit();
            }

            static final int EMOJI_CHUNK = 500;   // أقصى عدد إيموجي في رسالة واحدة

            /** يقسّم رسالة إيموجي طويلة إلى رسائل (500 + الباقي...) ويرسلها بالترتيب؛ الرد (إن وُجد) يُرفق بالأولى فقط. */
            void sendEmojiChunks(java.util.ArrayList<String> all) {
                EditText mi = et("messageInput");
                if (mi != null) mi.setText("");
                final java.util.ArrayList<String> parts = new java.util.ArrayList<>();
                for (int i = 0; i < all.size(); i += EMOJI_CHUNK) {
                    StringBuilder sb = new StringBuilder();
                    for (int k = i; k < Math.min(all.size(), i + EMOJI_CHUNK); k++) sb.append(all.get(k));
                    parts.add(sb.toString());
                }
                final long base = System.currentTimeMillis();
                com.google.firebase.firestore.WriteBatch wb = blockedByThem ? null : db.batch();
                String last = "";
                for (int i = 0; i < parts.size(); i++) {
                    Map<String, Object> msg = new HashMap<>();
                    msg.put("type", "text");
                    msg.put("text", parts.get(i));
                    msg.put("sender", myUid);
                    msg.put("timestamp", base + i);   // ترتيب ثابت للأجزاء
                    msg.put("read", false);
                    if (i == 0 && replyText != null) {
                        msg.put("replyTo", replyText);
                        msg.put("replyToId", replyId == null ? "" : replyId);
                        msg.put("replyToSenderId", replyMine ? myUid : otherUid);
                        msg.put("replyToType", replyKind);
                    }
                    last = parts.get(i);
                    if (blockedByThem) sendGhost(msg);
                    else wb.set(db.collection("chats").document(currentChatId).collection("messages").document(), msg);
                }
                cancelReply();
                if (blockedByThem) return;
                Map<String, Object> chatDoc = new HashMap<>();
                chatDoc.put("participants", Arrays.asList(myUid, otherUid));
                chatDoc.put("lastMessage", last);
                chatDoc.put("lastMessageAt", base + parts.size() - 1);
                chatDoc.put("lastSender", myUid);
                chatDoc.put("lastStoryReply", false);
                wb.set(db.collection("chats").document(currentChatId), chatDoc, com.google.firebase.firestore.SetOptions.merge());
                wb.commit();
            }

            /** رسالة وهمية: تُرسم وتُحفظ محلياً فقط (لا Firestore ولا ميتا للمحادثة). */
            void sendGhost(Map<String, Object> msg) {
                String id = "ghost_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 10000);
                msg.put("read", false);
                try { renderMsgData(currentChatId, id, msg, false, true, null); } catch (Throwable ignored) { }
                LocalDb.addGhost(currentChatId, id, msg);
            }

            /** عند فتح المحادثة: يعيد رسم الرسائل الوهمية المحفوظة (الأحدث من آخر رسالة حقيقية فقط كي يبقى الترتيب سليماً). */
            void renderGhosts(String chatId, com.google.firebase.firestore.QuerySnapshot snapshots) {
                try {
                    org.json.JSONArray arr = LocalDb.listGhosts(chatId);
                    if (arr.length() == 0) return;
                    long maxReal = 0L;
                    for (DocumentSnapshot ds : snapshots.getDocuments()) { Long t = ds.getLong("timestamp"); if (t != null && t > maxReal) maxReal = t; }
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject o = arr.getJSONObject(i);
                        String id = o.optString("id");
                        if (id.isEmpty() || renderedMsgIds.contains(id) || o.optLong("timestamp", 0L) < maxReal) continue;
                        HashMap<String, Object> d = new HashMap<>();
                        java.util.Iterator<String> it = o.keys();
                        while (it.hasNext()) { String k = it.next(); if (!"id".equals(k)) d.put(k, o.get(k)); }
                        renderMsgData(chatId, id, d, false, false, null);
                    }
                } catch (Throwable ignored) { }
            }

            void updateChatMeta(String preview) {
                Map<String, Object> chatDoc = new HashMap<>();
                chatDoc.put("participants", Arrays.asList(myUid, otherUid));
                chatDoc.put("lastMessage", preview);
                chatDoc.put("lastMessageAt", System.currentTimeMillis());
                chatDoc.put("lastSender", myUid);
                chatDoc.put("lastStoryReply", false);   // رسالة عادية: يزول عنوان «رداً على القصة»
                db.collection("chats").document(currentChatId).set(chatDoc, com.google.firebase.firestore.SetOptions.merge());   // merge: لا تُمسح pins
            }

            void sendMedia(String type, String base64Data, long duration) { sendMedia(type, base64Data, duration, null); }

            /** ملصق/GIF/صورة قادمة من لوحة المفاتيح: GIF وPNG وWebP الصغيرة تُرسل كما هي (تحافظ على الحركة والشفافية). */
            void sendKeyboardContent(final Uri uri, final String mime, final Runnable release) {
                if (otherDeleted) { toast("لا يمكن إرسال ملفات إلى حساب محذوف"); if (release != null) release.run(); return; }
                if (currentChatId.isEmpty() || otherUid.isEmpty() || blocked) { if (release != null) release.run(); return; }
                new Thread(() -> {
                    try {
                        boolean keep = "image/gif".equals(mime) || "image/png".equals(mime) || "image/webp".equals(mime);
                        String b64 = null, outMime = mime;
                        if (keep) {
                            byte[] raw = readCapped(uri, 600 * 1024);
                            if (raw != null) b64 = android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP);
                        }
                        if (b64 == null) {
                            if ("image/gif".equals(mime)) throw new Exception("ملف الـ GIF كبير جداً");
                            b64 = encodeImage(uri, 1280, 640 * 1024, false);
                            outMime = "image/jpeg";
                        }
                        final String fb = b64, fm = outMime;
                        act.runOnUiThread(() -> sendMedia("image", fb, 0, fm));
                    } catch (Exception e) {
                        act.runOnUiThread(() -> toast("فشل إرسال المحتوى: " + e.getMessage()));
                    } finally {
                        if (release != null) release.run();
                    }
                }).start();
            }

            /** يقرأ الملف كاملاً، أو يرجع null إن تجاوز الحدّ (حدّ مستند Firestore 1MB). */
            byte[] readCapped(Uri uri, int cap) throws Exception {
                java.io.InputStream in = act.getContentResolver().openInputStream(uri);
                if (in == null) return null;
                try {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384]; int n, total = 0;
                    while ((n = in.read(buf)) > 0) { total += n; if (total > cap) return null; bos.write(buf, 0, n); }
                    return bos.toByteArray();
                } finally { in.close(); }
            }

            void sendMedia(String type, String base64Data, long duration, String mime) {
                if (otherDeleted) { toast("لا يمكن إرسال ملفات إلى حساب محذوف"); return; }
                if (currentChatId.isEmpty() || otherUid.isEmpty() || blocked) return;
                Map<String, Object> msg = new HashMap<>();
                msg.put("type", type);
                msg.put("data", base64Data);
                msg.put("duration", duration);
                if (mime != null) msg.put("mime", mime);
                msg.put("sender", myUid);
                msg.put("timestamp", System.currentTimeMillis());
                msg.put("read", false);
                if (replyText != null) {   // الرد على رسالة يشمل الصور والصوتيات أيضاً (bbReplyFields في الـ HTML)
                    msg.put("replyTo", replyText);
                    msg.put("replyToId", replyId == null ? "" : replyId);
                    msg.put("replyToSenderId", replyMine ? myUid : otherUid);
                    msg.put("replyToType", replyKind);
                }
                if (blockedByThem) { sendGhost(msg); cancelReply(); return; }   // حظرني: وهمية عندي فقط
                db.collection("chats").document(currentChatId).collection("messages")
                    .add(msg);
                cancelReply();

                String preview = type.equals("image") ? ("image/gif".equals(mime) ? "🎞 GIF" : "📷 صورة")
                        : type.equals("audio") ? "🎤 رسالة صوتية" : "";
                updateChatMeta(preview);
            }


            // =====================================================================
            //  إرسال الصور والفيديو (منقول من openMediaComposer / sendImage / sendChatVideo / bbAddSwap في الـ HTML):
            //  المعرض ← نافذة التجهيز (قص/مدة/دقة/وصف) ← بطاقة «قيد الإرسال» (معاينة مموّهة + حلقة + إلغاء) ← رسالة الوسائط.
            // =====================================================================
            final MediaComposer.Host mediaHost = new MediaComposer.Host() {
                @Override public void onSend(MediaComposer.Req r) { if (r.video) sendChatVideo(r); else sendChatImage(r); }
                @Override public void onEditCaption(String id, String caption) { editMediaCaption(id, caption); }
            };

            Map<String, Object> replyFields() {
                Map<String, Object> rf = new HashMap<>();
                if (replyText != null) {
                    rf.put("replyTo", replyText);
                    rf.put("replyToId", replyId == null ? "" : replyId);
                    rf.put("replyToSenderId", replyMine ? myUid : otherUid);
                    rf.put("replyToType", replyKind);
                }
                return rf;
            }

            /** ينسخ الملف المختار إلى الذاكرة فور اختياره (snapshotFile في الـ HTML) ثم يفتح نافذة التجهيز. */
            void prepareMedia(final Uri uri) {
                if (uri == null || currentChatId.isEmpty() || otherUid.isEmpty() || blocked) return;
                String mm = null, nm = null; long sz = -1;
                try {
                    mm = act.getContentResolver().getType(uri);
                    android.database.Cursor c = act.getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE}, null, null, null);
                    if (c != null) {
                        try { if (c.moveToFirst()) { if (!c.isNull(0)) nm = c.getString(0); if (!c.isNull(1)) sz = c.getLong(1); } } finally { c.close(); }
                    }
                } catch (Throwable ignored) { }
                final String name = nm == null ? "" : nm;
                if (mm == null || mm.isEmpty()) mm = fileMimeOf(name);
                final String mime = mm;
                final boolean isVid = mime.startsWith("video/"), isImg = mime.startsWith("image/");
                if (!isVid && !isImg) { toast("اختر صورة أو فيديو فقط"); return; }
                if (isVid && sz > ChatMediaUp.MAX_VIDEO_MB * 1048576L) { toast("حجم المقطع كبير (الأقصى " + ChatMediaUp.MAX_VIDEO_MB + " ميجا)"); return; }
                if (isImg && sz > 15L * 1048576L) { toast("الصورة كبيرة جداً"); return; }
                int di = name.lastIndexOf('.');
                final String ext = di >= 0 && name.length() - di <= 6 ? name.substring(di) : (isVid ? ".mp4" : ".jpg");
                new Thread(() -> {
                    try {
                        File dir = new File(act.getCacheDir(), "chat_pick");
                        dir.mkdirs();
                        File[] old = dir.listFiles();
                        if (old != null) for (File of : old) { if (System.currentTimeMillis() - of.lastModified() > 3600000L) of.delete(); }
                        final File f = new File(dir, "pick_" + System.currentTimeMillis() + ext);
                        java.io.InputStream in = act.getContentResolver().openInputStream(uri);
                        if (in == null) throw new Exception("open");
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                        fo.close(); in.close();
                        if (f.length() == 0) throw new Exception("empty");
                        act.runOnUiThread(() -> {
                            if (isVid && f.length() > ChatMediaUp.MAX_VIDEO_MB * 1048576L) { toast("حجم المقطع كبير (الأقصى " + ChatMediaUp.MAX_VIDEO_MB + " ميجا)"); return; }
                            if (isImg && f.length() > 15L * 1048576L) { toast("الصورة كبيرة جداً"); return; }
                            if (currentChatId.isEmpty()) return;
                            MediaComposer.open(act, dark, f, mime, mediaHost);
                        });
                    } catch (Throwable t) {
                        act.runOnUiThread(() -> toast("تعذر قراءة الملف من الجهاز، اختره مرة أخرى"));
                    }
                }).start();
            }

            /** بطاقة «قيد الإرسال» في آخر المحادثة (يمين). */
            View addPendingView(ChatMediaUp.Pending p) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ChatMediaUp.mediaWidth(act), -2);
                lp.gravity = Gravity.RIGHT;
                lp.setMargins(0, dp(4), 0, dp(4));
                p.view.setLayoutParams(lp);
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(p.view);
                return p.view;
            }

            void removePendingView(View pv) {
                if (pv != null && pv.getParent() instanceof ViewGroup) ((ViewGroup) pv.getParent()).removeView(pv);
            }

            void finishMediaSend(final String chatId, final String peer, boolean ghost, Map<String, Object> msg, String preview) {
                if (ghost) {
                    if (chatId.equals(currentChatId)) sendGhost(msg);
                    return;
                }
                db.collection("chats").document(chatId).collection("messages").add(msg);
                Map<String, Object> chatDoc = new HashMap<>();
                chatDoc.put("participants", Arrays.asList(myUid, peer));
                chatDoc.put("lastMessage", preview);
                chatDoc.put("lastMessageAt", System.currentTimeMillis());
                chatDoc.put("lastSender", myUid);
                chatDoc.put("lastStoryReply", false);
                db.collection("chats").document(chatId).set(chatDoc, com.google.firebase.firestore.SetOptions.merge());
            }

            /** sendImage: أعلى دقة (الأصلية إلى Cloudinary)، وإن فشل الرفع: ضغط + إرسالها داخل الرسالة. تنتظر ثانيتين على الأقل كما في الـ HTML. */
            void sendChatImage(final MediaComposer.Req r) {
                if (otherDeleted) { toast("لا يمكن إرسال ملفات إلى حساب محذوف"); return; }
                if (currentChatId.isEmpty() || otherUid.isEmpty() || blocked) return;
                final File file = r.cropped != null ? r.cropped : r.file;
                if (file == null || !file.exists()) { toast("تعذر تجهيز الصورة"); return; }
                final String chatId = currentChatId, peer = otherUid;
                final boolean ghost = blockedByThem;
                final Map<String, Object> rf = replyFields();
                cancelReply();
                mediaQuote = null;
                final String caption = r.caption == null ? "" : r.caption;
                final String srcMime = r.cropped != null ? "image/jpeg" : (r.mime == null ? "" : r.mime);
                final ChatMediaUp.Cancel cancel = new ChatMediaUp.Cancel();
                final ChatMediaUp.Pending ph = ChatMediaUp.pending(act, timeLabel(System.currentTimeMillis()), "", false);
                final View phv = addPendingView(ph);
                ph.cancelBtn.setOnClickListener(x -> { cancel.cancel(); removePendingView(phv); toast("تم إلغاء الإرسال"); });
                scrollDown();
                new Thread(() -> {
                    final long t0 = android.os.SystemClock.uptimeMillis();
                    final Bitmap pv = ChatMediaUp.decodeSmall(file, 96);
                    if (pv != null) act.runOnUiThread(() -> ph.img.setImageBitmap(pv));
                    String data = null, outMime = srcMime;
                    String thumb = ChatMediaUp.tinyThumb(file, false);
                    try {
                        try {
                            org.json.JSONObject js = ChatMediaUp.upload(file, "image", "chat", cancel, null);
                            String u = js.getString("secure_url");
                            if (!srcMime.matches("(?i)image/(jpeg|png|gif|webp)")) { u = u.replaceAll("\\.[^/.]+$", ".jpg"); outMime = "image/jpeg"; }
                            data = u;
                        } catch (Throwable e) {
                            if (cancel.cancelled) return;
                            data = null;
                        }
                        if (data == null) {
                            if (("image/gif".equals(srcMime) || "image/webp".equals(srcMime)) && file.length() <= 650000) {
                                java.io.FileInputStream fi = new java.io.FileInputStream(file);
                                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                                byte[] buf = new byte[16384]; int n;
                                while ((n = fi.read(buf)) > 0) bo.write(buf, 0, n);
                                fi.close();
                                data = android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP);
                            } else {
                                Bitmap b = MediaComposer.decodeFile(file, 2048, true);
                                if (b != null) {
                                    int dim = 1024; float q = 0.72f; String out = "";
                                    for (int i = 0; i < 6; i++) {
                                        float sc = Math.min(1f, dim / (float) Math.max(b.getWidth(), b.getHeight()));
                                        Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * sc)), Math.max(1, Math.round(b.getHeight() * sc)), true);
                                        java.io.ByteArrayOutputStream bo2 = new java.io.ByteArrayOutputStream();
                                        s.compress(Bitmap.CompressFormat.JPEG, Math.round(q * 100), bo2);
                                        out = android.util.Base64.encodeToString(bo2.toByteArray(), android.util.Base64.NO_WRAP);
                                        if (out.length() < 850000) break;
                                        dim = Math.round(dim * 0.8f); q = Math.max(0.5f, q - 0.08f);
                                    }
                                    if (out.length() < 900000) { data = out; outMime = "image/jpeg"; }
                                }
                            }
                        }
                        long wait = 2000L - (android.os.SystemClock.uptimeMillis() - t0);
                        if (wait > 0) { try { Thread.sleep(wait); } catch (InterruptedException ignored) { } }
                        if (cancel.cancelled) return;
                        final String fData = data, fMime = outMime, fThumb = thumb;
                        act.runOnUiThread(() -> {
                            if (cancel.cancelled) return;
                            removePendingView(phv);
                            if (fData == null) { toast("تعذر تجهيز الصورة، جرب صورة أخرى (" + (srcMime.isEmpty() ? "نوع غير معروف" : srcMime) + " " + (file.length() / 1024) + "KB)"); return; }
                            long nowT = System.currentTimeMillis();
                            Map<String, Object> msg = new HashMap<>();
                            msg.put("type", "image");
                            msg.put("data", fData);
                            msg.put("mime", fMime);
                            msg.put("duration", 0L);
                            if (fData.startsWith("http")) { msg.put("imageUrl", fData); if (!fThumb.isEmpty()) msg.put("thumb", fThumb); }
                            if (!caption.isEmpty()) msg.put("caption", caption);
                            msg.put("sender", myUid); msg.put("senderId", myUid);
                            msg.put("timestamp", nowT); msg.put("createdAt", nowT);
                            msg.put("read", false);
                            msg.putAll(rf);
                            finishMediaSend(chatId, peer, ghost, msg, "image/gif".equals(fMime) ? "🎞 GIF" : "📷 صورة");
                        });
                    } catch (Throwable t) {
                        if (cancel.cancelled) return;
                        act.runOnUiThread(() -> { removePendingView(phv); toast("تعذر إرسال الصورة"); });
                    }
                }).start();
            }

            /** sendChatVideo: رفع إلى Cloudinary مع «الحجم | المرفوع»، ثم رابط معدّل (قص/دقة) وانتظار جاهزيته، ثم الرسالة. */
            void sendChatVideo(final MediaComposer.Req r) {
                if (otherDeleted) { toast("لا يمكن إرسال ملفات إلى حساب محذوف"); return; }
                if (currentChatId.isEmpty() || otherUid.isEmpty() || blocked) return;
                final File file = r.file;
                if (file == null || !file.exists()) { toast("تعذر قراءة الملف من الجهاز، اختره مرة أخرى"); return; }
                if (file.length() > ChatMediaUp.MAX_VIDEO_MB * 1048576L) { toast("حجم المقطع كبير (الأقصى " + ChatMediaUp.MAX_VIDEO_MB + " ميجا)"); return; }
                final String chatId = currentChatId, peer = otherUid;
                final boolean ghost = blockedByThem;
                final Map<String, Object> rf = replyFields();
                cancelReply();
                mediaQuote = null;
                final String caption = r.caption == null ? "" : r.caption;
                final long total = file.length();
                final ChatMediaUp.Cancel cancel = new ChatMediaUp.Cancel();
                final ChatMediaUp.Pending ph = ChatMediaUp.pending(act, timeLabel(System.currentTimeMillis()), ChatMediaUp.fmtVP(total) + " | 0 KB", true);
                final View phv = addPendingView(ph);
                ph.cancelBtn.setOnClickListener(x -> { cancel.cancel(); removePendingView(phv); toast("تم إلغاء الإرسال"); });
                scrollDown();
                new Thread(() -> {
                    final Bitmap fr = ChatMediaUp.frame(file, 100000L);
                    if (fr != null) {
                        final Bitmap sm = Bitmap.createScaledBitmap(fr, Math.max(1, fr.getWidth() / 8), Math.max(1, fr.getHeight() / 8), true);
                        act.runOnUiThread(() -> ph.img.setImageBitmap(sm));
                    }
                    final String thumb = ChatMediaUp.tinyThumb(file, true);
                    try {
                        final long[] last = {0};
                        org.json.JSONObject js = ChatMediaUp.upload(file, "video", "chat", cancel, (sent, tot) -> {
                            long nowMs = System.currentTimeMillis();
                            if (nowMs - last[0] < 120 && sent < tot) return;
                            last[0] = nowMs;
                            final long s2 = sent;
                            act.runOnUiThread(() -> ph.pct.setText(ChatMediaUp.fmtVP(total) + " | " + ChatMediaUp.fmtVP(s2)));
                        });
                        if (cancel.cancelled) return;
                        String secure = js.getString("secure_url");
                        double jdur = js.optDouble("duration", 0);
                        String plainPoster = secure.replace("/video/upload/", "/video/upload/so_0,w_480,c_limit/").replaceAll("\\.[^/.]+$", ".jpg");
                        ChatMediaUp.VideoEdit ed = ChatMediaUp.videoEdit(secure, r, r.dur > 0 ? r.dur : jdur);
                        String videoUrl, posterUrl; int durSec;
                        if (ed.edited) {
                            act.runOnUiThread(() -> ph.pct.setText("معالجة…"));
                            String st = ChatMediaUp.waitVideoReady(ed.url, cancel);
                            if (cancel.cancelled) return;
                            if ("bad".equals(st)) {
                                act.runOnUiThread(() -> toast("تعذر تطبيق التعديلات، تم إرسال الفيديو الأصلي"));
                                videoUrl = secure; posterUrl = plainPoster; durSec = (int) Math.round(jdur);
                            } else {
                                videoUrl = ed.url; posterUrl = ed.poster; durSec = ed.duration > 0 ? ed.duration : (int) Math.round(jdur);
                            }
                        } else {
                            videoUrl = secure; posterUrl = ed.poster != null ? ed.poster : plainPoster; durSec = ed.duration > 0 ? ed.duration : (int) Math.round(jdur);
                        }
                        final String fVideo = videoUrl, fPoster = posterUrl; final int fDur = durSec;
                        act.runOnUiThread(() -> {
                            if (cancel.cancelled) return;
                            removePendingView(phv);
                            long nowT = System.currentTimeMillis();
                            Map<String, Object> msg = new HashMap<>();
                            msg.put("type", "video");
                            msg.put("videoUrl", fVideo);
                            msg.put("posterUrl", fPoster);
                            msg.put("data", fPoster);
                            msg.put("duration", (long) fDur);
                            if (!thumb.isEmpty()) msg.put("thumb", thumb);
                            if (!caption.isEmpty()) msg.put("caption", caption);
                            msg.put("sender", myUid); msg.put("senderId", myUid);
                            msg.put("timestamp", nowT); msg.put("createdAt", nowT);
                            msg.put("read", false);
                            msg.putAll(rf);
                            finishMediaSend(chatId, peer, ghost, msg, "▶ فيديو");
                        });
                    } catch (final Throwable t) {
                        if (cancel.cancelled) return;
                        act.runOnUiThread(() -> {
                            removePendingView(phv);
                            String em = t.getMessage();
                            toast("تعذر رفع الفيديو" + (em == null || em.isEmpty() ? "" : ": " + em));
                        });
                    }
                }).start();
            }

            /** تعديل وصف صورة/فيديو مرسلة (doSend في وضع التعديل). */
            void editMediaCaption(final String id, final String caption) {
                if (id == null || currentChatId.isEmpty()) return;
                final String cid = currentChatId;
                Object val = caption == null || caption.isEmpty() ? com.google.firebase.firestore.FieldValue.delete() : caption;
                db.collection("chats").document(cid).collection("messages").document(id).update("caption", val)
                    .addOnSuccessListener(x -> { toast("تم تعديل الرسالة بنجاح"); if (cid.equals(currentChatId)) refreshMediaCaption(id, caption); })
                    .addOnFailureListener(e -> toast("تعذر تعديل الرسالة"));
            }

            /** يعيد بناء فقاعة الوسائط في مكانها عند تغيّر الوصف (إضافة/تعديل/حذف). */
            void refreshMediaCaption(String id, String caption) {
                try {
                    View old = msgViewsById.get(id);
                    Object[] m = msgMeta.get(id);
                    if (old == null || m == null || !(old.getParent() instanceof ViewGroup)) return;
                    String type = String.valueOf(m[0]);
                    if (!"image".equals(type) && !"video".equals(type)) return;
                    String cap = caption == null ? "" : caption;
                    if (cap.equals(m[1] == null ? "" : String.valueOf(m[1]))) return;
                    m[1] = cap;
                    ViewGroup par = (ViewGroup) old.getParent();
                    int idx = par.indexOfChild(old);
                    boolean mine = Boolean.TRUE.equals(m[4]);
                    long ts = m[5] instanceof Number ? ((Number) m[5]).longValue() : System.currentTimeMillis();
                    Integer st = tickState.get(id);
                    mediaQuote = m.length > 9 && m[9] != null ? String.valueOf(m[9]) : null;
                    View nv = buildMediaMsg("video".equals(type), String.valueOf(m[2]), m.length > 8 && m[8] != null ? String.valueOf(m[8]) : "", cap, mine, timeLabel(ts), st == null ? MsgViews.SENT : st.intValue());
                    mediaQuote = null;
                    par.removeViewAt(idx);
                    par.addView(nv, idx);
                    if (nv instanceof LinearLayout) style(nv);
                    msgViewsById.put(id, nv);
                    if (selRings != null) selRings.remove(old);
                } catch (Throwable ignored) { }
            }

            /** فقاعة صورة/فيديو: بلا وصف = إطار بلا فقاعة (عرض min(72%,280dp)، حواف 16، الوقت فوق الوسائط)، ومع وصف = فقاعة عادية بحشوة 2dp والوصف تحت الوسائط. */
            View buildMediaMsg(final boolean video, final String src, final String poster, final String caption, final boolean mine, String time, int state) {
                final boolean hasCap = caption != null && !caption.isEmpty();
                final int W = ChatMediaUp.mediaWidth(act);
                final float bsc = ChatMediaUp.bs(act);
                final int kind = video ? 4 : 1;
                final ClipFrame mf = new ClipFrame(act);
                final float rTop = dp(hasCap ? 18 : 16), rBot = dp(hasCap ? 8 : 16);
                final float[] radii = {rTop, rTop, rTop, rTop, rBot, rBot, rBot, rBot}; mf.setRadii(radii);
                {   // إطار 1dp بلون الثيم حول الصورة/الفيديو
                    GradientDrawable bd = new GradientDrawable(); bd.setColor(0x00000000); bd.setCornerRadii(radii);
                    bd.setStroke(dp(1), Tk.chatPal != null ? (Tk.chatPal.accent | 0xFF000000) : (dark ? 0xFFE4C45B : 0xFFC29D30)); mf.setForeground(bd);
                }
                mf.setClipToOutline(true);
                mf.setBackgroundColor(video ? 0xFF000000 : (dark ? 0xFF202C33 : 0xFFF0F0F0));
                mf.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View vw, Outline o) {
                        android.graphics.Path p = new android.graphics.Path();
                        p.addRoundRect(new android.graphics.RectF(0, 0, vw.getWidth(), vw.getHeight()), radii, android.graphics.Path.Direction.CW);
                        o.setConvexPath(p);
                    }
                });
                ChatMediaUp.AspectImageView iv = video
                        ? new ChatMediaUp.AspectImageView(act, Math.round(120 * act.getResources().getDisplayMetrics().density * bsc), Math.round(120 * act.getResources().getDisplayMetrics().density * bsc), dp(360))
                        : new ChatMediaUp.AspectImageView(act, dp(150), 0, 0);
                mf.addView(iv, new FrameLayout.LayoutParams(-1, -2));
                String imgSrc = video ? poster : src;
                if (imgSrc != null && !imgSrc.isEmpty()) {
                    iv.setImageDrawable(Skeleton.shimmer(dark, 0f));   // هيكل لامع حتى تصل الصورة
                    loadImageAsync(iv, imgSrc);
                }
                final FrameLayout play;
                if (video) {
                    play = new FrameLayout(act);
                    GradientDrawable pg = new GradientDrawable();
                    pg.setShape(GradientDrawable.OVAL); pg.setColor(0x80000000);
                    play.setBackground(pg);
                    ImageView pi = new ImageView(act);
                    pi.setImageResource(R.drawable.ic_mc_play);
                    pi.setColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
                    play.addView(pi, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
                    int ps = Math.round(52 * act.getResources().getDisplayMetrics().density * bsc);
                    mf.addView(play, new FrameLayout.LayoutParams(ps, ps, Gravity.CENTER));
                } else play = null;

                final View ov;
                if (!hasCap) {
                    LinearLayout chip = ChatMediaUp.timeChip(act, mine, time, state);
                    FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
                    tlp.bottomMargin = dp(7); tlp.leftMargin = dp(8);
                    mf.addView(chip, tlp);
                    if (mediaQuote != null) {   // اقتباس الرد فوق الوسائط
                        View qv = MsgViews.quoteView(act, mediaQuote, true);
                        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
                        qlp.setMargins(dp(6), dp(6), dp(6), 0);
                        mf.addView(qv, qlp);
                        style(qv);
                        GradientDrawable qg = new GradientDrawable();
                        qg.setColor(0xB3000000); qg.setCornerRadius(dp(10));
                        qv.setBackground(qg);
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(W, -2);
                    lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;
                    lp.setMargins(0, dp(4), 0, dp(4));
                    mf.setLayoutParams(lp);
                    ov = mf;
                } else {
                    final LinearLayout bub = MsgViews.textBubble(act, caption, mine, time, state, fontSp);
                    bub.setPadding(dp(2), dp(2), dp(2), dp(5));
                    int at = 0;
                    if (mediaQuote != null) { MsgViews.addQuote(act, bub, mediaQuote, mine); at = 1; }
                    bub.addView(mf, at, new LinearLayout.LayoutParams(-1, -2));
                    try {
                        View cv = bub.getChildAt(at + 1);
                        if (cv instanceof TextView) cv.setPadding(dp(11), dp(6), dp(11), dp(4));
                        View tm = bub.getChildAt(at + 2);
                        if (tm != null) tm.setPadding(dp(9), 0, dp(9), 0);
                    } catch (Throwable ignored) { }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(W, -2);
                    lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;
                    lp.setMargins(0, dp(4), 0, dp(4));
                    bub.setLayoutParams(lp);
                    ov = bub;
                }
                ov.setOnClickListener(x -> {
                    if (selecting) { toggleSel(ov); return; }
                    boolean onMedia = rawIn(mf, tapX, tapY);   // النقر على المساحة الفارغة المقابلة للوسائط = نقر على الرسالة نفسها (قائمتها) لا فتح العارض
                    if (!onMedia) { msgMenu(ov, mine, kind, src); return; }
                    if (video) {
                        boolean onPlay = false;
                        if (play != null) {
                            int[] pl = new int[2]; play.getLocationOnScreen(pl);
                            int pad = dp(10);
                            onPlay = tapX >= pl[0] - pad && tapX <= pl[0] + play.getWidth() + pad && tapY >= pl[1] - pad && tapY <= pl[1] + play.getHeight() + pad;
                        }
                        if (onPlay) openMediaViewer(ov, true, src, poster, mine); else msgMenu(ov, mine, kind, src);
                    } else openMediaViewer(ov, false, src, "", mine);
                });
                ov.setOnLongClickListener(x -> { msgSelect(ov, mine, kind, src); return true; });
                attachSwipeReply(ov, mine);
                return ov;
            }

            View addMediaMsg(boolean video, String src, String poster, String caption, boolean mine, String time, int state) {
                View ov = buildMediaMsg(video, src, poster, caption, mine, time, state);
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(ov);
                if (ov instanceof LinearLayout) style(ov);
                return ov;
            }

            /** عارض الصورة/الفيديو (openImageViewer / openVideoViewer في الـ HTML). */
            void openMediaViewer(final View bubble, final boolean video, final String src, String poster, final boolean mine) {
                final String id = idOfView(bubble);
                MediaViewer.Cb cb = new MediaViewer.Cb() {
                    @Override public void download() { if (video) saveVideoMsg(src); else saveImageMsg(src); }
                    @Override public void delete() { View b = id == null ? null : msgViewsById.get(id); if (b != null) msgDeleteDialog(b); }
                };
                if (video) MediaViewer.showVideo(act, src, poster, mine, id != null, cb);
                else MediaViewer.showImage(act, src, mine, id != null, cb);
            }

            /** تحميل الفيديو إلى معرض الهاتف (Movies/Babylon). */
            void saveVideoMsg(final String url) {
                if (url == null || url.isEmpty()) return;
                toast("جارٍ تحميل الفيديو…");
                new Thread(() -> {
                    try {
                        String name = "babylon-video-" + System.currentTimeMillis() + ".mp4";
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                        conn.setConnectTimeout(20000); conn.setReadTimeout(60000); conn.connect();
                        if (conn.getResponseCode() / 100 != 2) throw new Exception("http " + conn.getResponseCode());
                        java.io.InputStream is = conn.getInputStream();
                        java.io.OutputStream os; File legacy = null;
                        if (Build.VERSION.SDK_INT >= 29) {
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, name);
                            cv.put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                            cv.put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/Babylon");
                            Uri u = act.getContentResolver().insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
                            os = act.getContentResolver().openOutputStream(u);
                        } else {
                            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), "Babylon");
                            dir.mkdirs();
                            legacy = new File(dir, name);
                            os = new java.io.FileOutputStream(legacy);
                        }
                        byte[] buf = new byte[16384]; int n;
                        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                        os.close(); is.close(); conn.disconnect();
                        if (legacy != null) android.media.MediaScannerConnection.scanFile(act, new String[]{legacy.getAbsolutePath()}, new String[]{"video/mp4"}, null);
                        act.runOnUiThread(() -> toast("تم تحميل الفيديو في المعرض"));
                    } catch (Throwable t) { act.runOnUiThread(() -> toast("تعذر تنزيل الفيديو")); }
                }).start();
            }

            void editMediaFromMenu(View b, int kind, String url) {
                String id = idOfView(b);
                if (id == null) return;
                Object[] m = msgMeta.get(id);
                String cap = m != null && m[1] != null ? String.valueOf(m[1]) : "";
                String poster = m != null && m.length > 8 && m[8] != null ? String.valueOf(m[8]) : "";
                MediaComposer.openEdit(act, dark, id, kind == 4, url, poster, cap, mediaHost);
            }

            // =====================================================================
            //  إرسال الملفات (مطابق لـ sendChatFile / bbFileCardHtml في الـ HTML): رفع إلى Cloudinary (raw) ثم رسالة فيها
            //  fileUrl / fileName / fileSize / fileType. الحد الأقصى 25 ميجا. بطاقة الملف: مربع الامتداد + الاسم + الحجم.
            // =====================================================================
            final int MAX_FILE_MB = 25;

            void pickFile() {
                if (blocked) return;
                pendingFileCallback = uri -> sendFile(uri);
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("*/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    act.startActivityForResult(Intent.createChooser(i, "اختر ملفاً"), REQ_PICK_FILE);
                } catch (Exception e) { toast("لا يوجد تطبيق لاختيار الملفات"); }
            }

            /** رسالة ملف في المحادثة؛ placeholder = بطاقة «جارٍ الرفع» بلا نقر. */
            LinearLayout addFileMsg(final String url, final String name, long size, final boolean mine, String time, int state, boolean placeholder) {
                final LinearLayout b = MsgViews.fileBubble(act, name, MsgViews.fileSizeLabel(size), mine, time, state, mediaQuote);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.gravity = mine ? Gravity.RIGHT : Gravity.LEFT;
                lp.setMargins(0, dp(4), 0, dp(4));
                b.setLayoutParams(lp);
                if (!placeholder) {
                    b.setOnClickListener(x -> {
                        if (selecting) { toggleSel(b); return; }
                        View card = MsgViews.fileCardView(b);
                        boolean onCard = false;
                        if (card != null) {   // النقر على صف البطاقة (المربع/الاسم) يفتح الملف، وغيره يفتح قائمة الرسالة
                            int[] cl = new int[2]; card.getLocationOnScreen(cl);
                            onCard = tapX >= cl[0] && tapX <= cl[0] + card.getWidth() && tapY >= cl[1] && tapY <= cl[1] + card.getHeight();
                        }
                        if (onCard) openFileMsg(url, name); else msgMenu(b, mine, 3, url);
                    });
                    b.setOnLongClickListener(x -> { msgSelect(b, mine, 3, url); return true; });
                    attachSwipeReply(b, mine);
                }
                LinearLayout msgArea = (LinearLayout) v("messagesArea");
                if (msgArea != null) msgArea.addView(b);
                style(b);
                return b;
            }

            void sendFile(final Uri uri) {
                if (uri == null || currentChatId.isEmpty() || otherUid.isEmpty() || blocked) return;
                String nm = null; long sz = -1; String mime = null;
                try {
                    mime = act.getContentResolver().getType(uri);
                    android.database.Cursor c = act.getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE}, null, null, null);
                    if (c != null) {
                        try { if (c.moveToFirst()) { if (!c.isNull(0)) nm = c.getString(0); if (!c.isNull(1)) sz = c.getLong(1); } } finally { c.close(); }
                    }
                } catch (Throwable ignored) { }
                if (nm == null || nm.trim().isEmpty()) { String ls = uri.getLastPathSegment(); nm = ls == null || ls.isEmpty() ? "ملف" : ls; }
                if (sz < 0) { try { android.content.res.AssetFileDescriptor afd = act.getContentResolver().openAssetFileDescriptor(uri, "r"); if (afd != null) { sz = afd.getLength(); afd.close(); } } catch (Throwable ignored) { } }
                if (sz == 0) { toast("الملف فارغ"); return; }
                if (sz > MAX_FILE_MB * 1048576L) { toast("حجم الملف كبير (الأقصى " + MAX_FILE_MB + " ميجا)"); return; }
                if (mime == null || mime.isEmpty()) mime = fileMimeOf(nm);

                final String fName = nm, fMime = mime; final long fSize = sz;
                final String chatId = currentChatId, peer = otherUid;
                final boolean ghost = blockedByThem;
                // الرد على رسالة يشمل الملفات أيضاً (bbReplyFields في الـ HTML)
                final Map<String, Object> rf = new HashMap<>();
                if (replyText != null) {
                    rf.put("replyTo", replyText);
                    rf.put("replyToId", replyId == null ? "" : replyId);
                    rf.put("replyToSenderId", replyMine ? myUid : otherUid);
                    rf.put("replyToType", replyKind);
                }
                cancelReply();

                mediaQuote = null;
                final LinearLayout ph = addFileMsg(null, fName, 0, true, timeLabel(System.currentTimeMillis()), MsgViews.WAIT, true);
                final TextView phSize = MsgViews.fileSizeView(ph);
                final String total = fSize > 0 ? MsgViews.fileSizeLabel(fSize) : "";
                if (phSize != null) phSize.setText("0 B" + (total.isEmpty() ? "" : " / " + total));
                scrollDown();

                new Thread(() -> {
                    try {
                        final long[] last = {0};
                        final String fileUrl = uploadChatFile(uri, fName, fSize, done -> {
                            long nowMs = System.currentTimeMillis();
                            if (nowMs - last[0] < 120) return;
                            last[0] = nowMs;
                            act.runOnUiThread(() -> { if (phSize != null) phSize.setText(MsgViews.fileSizeLabel(done) + (total.isEmpty() ? "" : " / " + total)); });
                        });
                        act.runOnUiThread(() -> {
                            if (phSize != null) phSize.setText(total.isEmpty() ? "" : total + " / " + total);
                            long nowT = System.currentTimeMillis();
                            Map<String, Object> msg = new HashMap<>();
                            msg.put("type", "file");
                            msg.put("fileUrl", fileUrl);
                            msg.put("fileName", fName);
                            msg.put("fileSize", fSize);
                            msg.put("fileType", fMime);
                            msg.put("sender", myUid);
                            msg.put("senderId", myUid);
                            msg.put("timestamp", nowT);
                            msg.put("createdAt", nowT);
                            msg.put("read", false);
                            msg.putAll(rf);
                            if (ghost) {
                                if (chatId.equals(currentChatId)) sendGhost(msg);
                            } else {
                                db.collection("chats").document(chatId).collection("messages").add(msg);
                                Map<String, Object> chatDoc = new HashMap<>();
                                chatDoc.put("participants", Arrays.asList(myUid, peer));
                                chatDoc.put("lastMessage", "\uD83D\uDCCE " + fName);
                                chatDoc.put("lastMessageAt", nowT);
                                chatDoc.put("lastSender", myUid);
                                chatDoc.put("lastStoryReply", false);
                                db.collection("chats").document(chatId).set(chatDoc, com.google.firebase.firestore.SetOptions.merge());
                            }
                            if (ph.getParent() instanceof ViewGroup) ((ViewGroup) ph.getParent()).removeView(ph);   // الرسالة الحقيقية تحلّ محل البطاقة المؤقتة
                        });
                    } catch (final Throwable t) {
                        act.runOnUiThread(() -> {
                            if (ph.getParent() instanceof ViewGroup) ((ViewGroup) ph.getParent()).removeView(ph);
                            String em = t.getMessage();
                            toast("تعذر رفع الملف" + (em == null || em.isEmpty() ? "" : ": " + em));
                        });
                    }
                }).start();
            }

            /** رفع multipart إلى Cloudinary (raw/upload) مع تقدّم بالبايت؛ يرجع secure_url. */
            String uploadChatFile(Uri uri, String fileName, long fileSize, final LongCb progress) throws Exception {
                final String CLD_CLOUD = "xuljmnmh", CLD_PRESET = "stories_unsigned";
                final String boundary = "----BabylonFile" + System.currentTimeMillis();
                final String crlf = "\r\n";
                StringBuilder pre = new StringBuilder();
                pre.append("--").append(boundary).append(crlf).append("Content-Disposition: form-data; name=\"upload_preset\"").append(crlf).append(crlf).append(CLD_PRESET).append(crlf);
                pre.append("--").append(boundary).append(crlf).append("Content-Disposition: form-data; name=\"folder\"").append(crlf).append(crlf).append("chat_files").append(crlf);
                String safe = fileName.replace("\"", "_").replace("\r", "").replace("\n", "");
                pre.append("--").append(boundary).append(crlf).append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(safe).append("\"").append(crlf)
                   .append("Content-Type: application/octet-stream").append(crlf).append(crlf);
                byte[] head = pre.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                byte[] tail = (crlf + "--" + boundary + "--" + crlf).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://api.cloudinary.com/v1_1/" + CLD_CLOUD + "/raw/upload").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(20000); c.setReadTimeout(120000);
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                if (fileSize > 0) c.setFixedLengthStreamingMode(head.length + fileSize + tail.length); else c.setChunkedStreamingMode(65536);
                java.io.InputStream in = null;
                try {
                    java.io.OutputStream out = c.getOutputStream();
                    out.write(head);
                    in = act.getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("تعذر قراءة الملف");
                    byte[] buf = new byte[32768]; int n; long sent = 0;
                    while ((n = in.read(buf)) > 0) {
                        sent += n;
                        if (sent > MAX_FILE_MB * 1048576L) throw new Exception("حجم الملف كبير (الأقصى " + MAX_FILE_MB + " ميجا)");
                        out.write(buf, 0, n);
                        if (progress != null) progress.on(sent);
                    }
                    out.write(tail); out.flush(); out.close();
                    int code = c.getResponseCode();
                    java.io.InputStream rs = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    if (rs != null) { byte[] b2 = new byte[8192]; int k; while ((k = rs.read(b2)) > 0) bos.write(b2, 0, k); rs.close(); }
                    org.json.JSONObject r = null;
                    try { r = new org.json.JSONObject(bos.toString("UTF-8")); } catch (Throwable ignored) { }
                    if (code >= 200 && code < 300 && r != null && r.optString("secure_url", "").length() > 0) return r.getString("secure_url");
                    String em = r != null && r.optJSONObject("error") != null ? r.optJSONObject("error").optString("message", "" + code) : "رمز " + code;
                    throw new Exception(em);
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignored) { }
                    c.disconnect();
                }
            }

            /** نوع MIME حسب الامتداد (MIME في الـ HTML). */
            String fileMimeOf(String name) {
                String ext = "";
                int i = name == null ? -1 : name.lastIndexOf('.');
                if (i >= 0) ext = name.substring(i + 1).toLowerCase(Locale.US);
                String m = ext.isEmpty() ? null : android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (m == null) {
                    if (ext.equals("html") || ext.equals("htm")) m = "text/html";
                    else if (ext.equals("apk")) m = "application/vnd.android.package-archive";
                    else if (ext.equals("txt") || ext.equals("md") || ext.equals("log")) m = "text/plain";
                    else if (ext.equals("json")) m = "application/json";
                }
                return m == null ? "application/octet-stream" : m;
            }

            /** ينزّل الملف إلى كاش التطبيق (مرة واحدة) ثم يعرض قائمة التطبيقات القادرة على فتحه (openWith في الـ HTML). */
            void openFileMsg(final String url, final String name) {
                if (url == null || url.isEmpty()) return;
                toast("جارٍ تجهيز الملف…");
                new Thread(() -> {
                    try {
                        File dir = new File(act.getCacheDir(), "chat_files"); dir.mkdirs();
                        String safe = name == null || name.isEmpty() ? "file" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
                        File f = new File(dir, Integer.toHexString(url.hashCode()) + "_" + safe);
                        if (!f.exists() || f.length() == 0) {
                            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                            conn.setConnectTimeout(20000); conn.setReadTimeout(60000); conn.connect();
                            if (conn.getResponseCode() / 100 != 2) throw new Exception("http " + conn.getResponseCode());
                            java.io.InputStream is = conn.getInputStream();
                            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                            byte[] buf = new byte[16384]; int n;
                            while ((n = is.read(buf)) > 0) fo.write(buf, 0, n);
                            fo.close(); is.close(); conn.disconnect();
                        }
                        final Uri u = androidx.core.content.FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", f);
                        final String mime = fileMimeOf(name);
                        act.runOnUiThread(() -> {
                            Intent v = new Intent(Intent.ACTION_VIEW);
                            v.setDataAndType(u, mime);
                            v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            Intent ch = Intent.createChooser(v, "فتح باستخدام");
                            ch.setClipData(ClipData.newRawUri("", u));
                            ch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            try { act.startActivity(ch); }
                            catch (Exception e) {
                                try { act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }   // لا تطبيق يفتح الملف محلياً: افتح الرابط خارجياً
                                catch (Exception e2) { toast("لا يوجد تطبيق يفتح هذا الملف"); }
                            }
                        });
                    } catch (Throwable t) { act.runOnUiThread(() -> toast("تعذر فتح الملف")); }
                }).start();
            }

            /** تحميل الملف إلى مجلد التنزيلات (Download/Babylon Chat). */
            void saveFileMsg(final String url, final String name) {
                if (url == null || url.isEmpty()) return;
                toast("جارٍ تحميل الملف…");
                new Thread(() -> {
                    try {
                        String fn = name == null || name.isEmpty() ? "file" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
                        String mime = fileMimeOf(fn);
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                        conn.setConnectTimeout(20000); conn.setReadTimeout(60000); conn.connect();
                        if (conn.getResponseCode() / 100 != 2) throw new Exception("http " + conn.getResponseCode());
                        java.io.InputStream is = conn.getInputStream();
                        java.io.OutputStream os;
                        File legacy = null;
                        if (Build.VERSION.SDK_INT >= 29) {
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fn);
                            cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
                            cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/Babylon Chat");
                            Uri u = act.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                            if (u == null) throw new Exception("insert");
                            os = act.getContentResolver().openOutputStream(u);
                        } else {
                            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Babylon Chat");
                            dir.mkdirs();
                            legacy = new File(dir, fn);
                            os = new java.io.FileOutputStream(legacy);
                        }
                        byte[] buf = new byte[16384]; int n;
                        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                        os.close(); is.close(); conn.disconnect();
                        if (legacy != null) android.media.MediaScannerConnection.scanFile(act, new String[]{legacy.getAbsolutePath()}, new String[]{mime}, null);
                        act.runOnUiThread(() -> toast("تم حفظ الملف في مجلد التنزيلات"));
                    } catch (Throwable t) { act.runOnUiThread(() -> toast("تعذر تنزيل الملف")); }
                }).start();
            }

            void pickImage() {
                if (blocked) return;
                pendingMediaCallback = uri -> prepareMedia(uri);
                GalleryActivity.pick(act, REQ_PICK_MEDIA, true);   // استوديو التطبيق (صور وفيديو)
            }

            void uploadImage(Uri uri) {
                if (currentChatId.isEmpty()) return;
                new Thread(() -> {
                    try {
                        final String b64 = encodeImage(uri, 1280, 640 * 1024, false);
                        act.runOnUiThread(() -> sendMedia("image", b64, 0));
                    } catch (Exception e) {
                        act.runOnUiThread(() -> toast("فشل معالجة الصورة: " + e.getMessage()));
                    }
                }).start();
            }

            String encodeImage(Uri uri, int maxSide, int maxBytes, boolean square) throws Exception {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                java.io.InputStream is0 = act.getContentResolver().openInputStream(uri);
                BitmapFactory.decodeStream(is0, null, o);
                if (is0 != null) is0.close();
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > maxSide * 2) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                java.io.InputStream is1 = act.getContentResolver().openInputStream(uri);
                Bitmap bmp = BitmapFactory.decodeStream(is1, null, o2);
                if (is1 != null) is1.close();
                if (bmp == null) throw new Exception("صورة غير صالحة");

                if (Build.VERSION.SDK_INT >= 24) {
                    try {
                        java.io.InputStream is2 = act.getContentResolver().openInputStream(uri);
                        int ori = new android.media.ExifInterface(is2).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
                        if (is2 != null) is2.close();
                        float deg = ori == android.media.ExifInterface.ORIENTATION_ROTATE_90 ? 90
                                : ori == android.media.ExifInterface.ORIENTATION_ROTATE_180 ? 180
                                : ori == android.media.ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
                        if (deg != 0) {
                            android.graphics.Matrix m = new android.graphics.Matrix();
                            m.postRotate(deg);
                            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                        }
                    } catch (Exception ignore) { }
                }
                if (square) {
                    int side = Math.min(bmp.getWidth(), bmp.getHeight());
                    bmp = Bitmap.createBitmap(bmp, (bmp.getWidth() - side) / 2, (bmp.getHeight() - side) / 2, side, side);
                }
                float sc = Math.min(1f, (float) maxSide / Math.max(bmp.getWidth(), bmp.getHeight()));
                if (sc < 1f) bmp = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * sc), Math.round(bmp.getHeight() * sc), true);

                for (int round = 0; round < 6; round++) {
                    for (int q = 85; q >= 30; q -= 10) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
                        byte[] out = bos.toByteArray();
                        if (out.length <= maxBytes) return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP);
                    }
                    bmp = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * 0.75f)), Math.max(1, Math.round(bmp.getHeight() * 0.75f)), true);
                }
                throw new Exception("الصورة كبيرة جداً");
            }

            /** يضيف الصورة الجديدة إلى سجلّ صوري (users/{uid}/photos)، ويحفظ القديمة فيه إن كان السجل فارغاً. */
            void addToPhotoHistory(final String oldB64, final String newB64) {
                try {
                    final com.google.firebase.firestore.CollectionReference col = db.collection("users").document(myUid).collection("photos");
                    col.limit(1).get().addOnSuccessListener(qs -> {
                        try {
                            if (qs.isEmpty() && oldB64 != null && !oldB64.isEmpty() && !oldB64.equals(newB64)) {
                                java.util.HashMap<String, Object> o = new java.util.HashMap<>();
                                o.put("b", oldB64);
                                o.put("ts", new com.google.firebase.Timestamp(new java.util.Date(System.currentTimeMillis() - 2000)));
                                col.add(o);
                            }
                            java.util.HashMap<String, Object> n = new java.util.HashMap<>();
                            n.put("b", newB64);
                            n.put("ts", com.google.firebase.firestore.FieldValue.serverTimestamp());
                            col.add(n).addOnCompleteListener(t -> { photoListCache.remove(myUid); try { refreshOwnPhotoCount(); } catch (Throwable ignored) { } });
                        } catch (Throwable ignored) { }
                    });
                } catch (Throwable ignored) { }
            }

            /** يحمّل قائمة صور المستخدم (الأحدث أولاً، والصورة الحالية دائماً أولها). عند الفشل: الحالية فقط. */
            void loadPhotoList(final String uid, final String curB64, final ListCb cb) {
                if (uid == null || curB64 == null || curB64.isEmpty()) { cb.done(new java.util.ArrayList<>()); return; }
                java.util.List<String> cached = photoListCache.get(uid);
                if (cached != null && !cached.isEmpty() && cached.get(0).equals(curB64)) { cb.done(cached); return; }
                db.collection("users").document(uid).collection("photos")
                        .orderBy("ts", com.google.firebase.firestore.Query.Direction.DESCENDING).limit(10).get()
                        .addOnSuccessListener(qs -> {
                            java.util.ArrayList<String> out = new java.util.ArrayList<>();
                            out.add(curB64);
                            for (com.google.firebase.firestore.DocumentSnapshot d : qs.getDocuments()) {
                                String b = d.getString("b");
                                if (b != null && !b.isEmpty()) photoDocByB64.put(b, d.getId());
                                if (b != null && !b.isEmpty() && !out.contains(b)) out.add(b);
                            }
                            photoListCache.put(uid, out);
                            cb.done(out);
                        })
                        .addOnFailureListener(e -> {
                            java.util.ArrayList<String> one = new java.util.ArrayList<>();
                            one.add(curB64);
                            cb.done(one);
                        });
            }

            void refreshOwnPhotoCount() {
                if (userPhoto == null || userPhoto.isEmpty() || heroMe == null) return;
                loadPhotoList(myUid, userPhoto, l -> { if (heroMe != null) heroMe.setPhotoIds(heroIds(l), photoLoader()); });
            }

            /** قائمة صور الهيرو: الأولى (الحالية) دائماً، وغيرها بدون الروابط (لا نفكّها هنا). */
            java.util.List<String> heroIds(java.util.List<String> l) {
                java.util.ArrayList<String> o = new java.util.ArrayList<>();
                for (int i = 0; i < l.size(); i++) if (i == 0 || !l.get(i).startsWith("http")) o.add(l.get(i));
                return o;
            }

            Bitmap decodePhotoB64(String b) {
                try {
                    if (b == null || b.isEmpty() || b.startsWith("http")) return null;
                    String raw = b.contains(",") ? b.substring(b.indexOf(',') + 1) : b;
                    byte[] by = android.util.Base64.decode(raw, android.util.Base64.DEFAULT);
                    return BitmapFactory.decodeByteArray(by, 0, by.length);
                } catch (Throwable t) { return null; }
            }

            ProfileHero.PhotoLoader photoLoader() { return id -> decodePhotoB64(id); }

            /** يفتح عارض الصور بكل صور المستخدم (إن وُجد أكثر من واحدة) ويبدأ من الحالية. */
            void openGallery(final String uid, final String curB64, final Bitmap curBmp, final CharSequence nm, final CharSequence st) {
                openGallery(uid, curB64, curBmp, nm, st, null);
            }

            /** startId = معرّف الصورة التي يبدأ منها العارض (الصورة المعروضة في الهيرو)؛ null = الحالية. */
            void openGallery(final String uid, final String curB64, final Bitmap curBmp, final CharSequence nm, final CharSequence st, final String startId) {
                if (curBmp == null) return;
                final boolean own = myUid != null && myUid.equals(uid);
                loadPhotoList(uid, curB64, list -> {
                    if (list.size() <= 1) {
                        viewerIds = new java.util.ArrayList<>(java.util.Collections.singletonList(curB64));
                        viewerOwn = own;
                        PhotoViewer.show(act, java.util.Collections.singletonList(curBmp), nm, st, 0, photoViewerMenu());
                        return;
                    }
                    new Thread(() -> {
                        final java.util.ArrayList<Bitmap> bms = new java.util.ArrayList<>();
                        final java.util.ArrayList<String> ids = new java.util.ArrayList<>();
                        for (String b : list) {
                            try {
                                if (b.equals(curB64)) { bms.add(curBmp); ids.add(b); continue; }
                                if (b.startsWith("http")) continue;
                                Bitmap bm = decodePhotoB64(b);
                                if (bm != null) { bms.add(bm); ids.add(b); }
                            } catch (Throwable ignored) { }
                        }
                        if (bms.isEmpty()) { bms.add(curBmp); ids.add(curB64); }
                        int k0 = startId != null ? ids.indexOf(startId) : 0;
                        final int startAt = Math.max(0, k0);
                        act.runOnUiThread(() -> {
                            viewerIds = ids;
                            viewerOwn = own;
                            PhotoViewer.show(act, bms, nm, st, startAt, photoViewerMenu());
                        });
                    }).start();
                });
            }

            /** ⋮ داخل العارض بكامل الشاشة: نفس قائمة ⋮ في الملف الشخصي (حفظ / اعتماد / حذف). */
            PhotoViewer.MenuHandler photoViewerMenu() {
                return (anchor, i, bmp) -> photoMenu(anchor, bmp, i, i >= 0 && i < viewerIds.size() ? viewerIds.get(i) : null, viewerOwn);
            }

            int photoCountNow() {
                if (PhotoViewer.isOpen()) return viewerIds.size();
                return heroMe != null ? heroMe.getCount() : 1;
            }

            /** اعتماد الصورة: تصبح صورة ملفي الحالية (يراها الجميع). */
            void approveMyPhoto(final String id, final int idx) {
                if (id == null || id.isEmpty() || myUid == null) return;
                if (id.equals(userPhoto)) { toast("هذه هي صورتك الحالية"); return; }
                db.collection("users").document(myUid).update("photo", id)
                    .addOnSuccessListener(a -> {
                        userPhoto = id;
                        photoListCache.remove(myUid);
                        try { fillProfile(); } catch (Throwable ignored) { }
                        toast("تم اعتماد الصورة");
                        try {
                            if (PhotoViewer.isOpen()) {
                                PhotoViewer.moveToFront(idx);
                                if (idx > 0 && idx < viewerIds.size()) viewerIds.add(0, viewerIds.remove(idx));
                            }
                        } catch (Throwable ignored) { }
                        loadPhotoList(myUid, userPhoto, l -> { if (heroMe != null) heroMe.setPhotoIds(heroIds(l), photoLoader(), 0); });
                    })
                    .addOnFailureListener(e -> toast("تعذّر اعتماد الصورة"));
            }

            /** حذف الصورة بعد التأكيد. لا يمكن حذف الصورة الوحيدة. */
            void confirmDeleteMyPhoto(final String id, final int idx) {
                if (id == null || id.isEmpty() || myUid == null) return;
                String sub = "سيتم حذف هذه الصورة نهائياً.";
                if (id.equals(userPhoto)) sub += photoCountNow() <= 1 ? "<br>وسيبقى ملفك بدون صورة." : "<br>وستصبح الصورة التالية هي صورة ملفك.";
                cardDialog("حذف الصورة", sub, null, "حذف", true, () -> deleteMyPhoto(id, idx));
            }

            void deleteMyPhoto(final String id, final int idx) {
                final boolean wasCurrent = id.equals(userPhoto);
                loadPhotoList(myUid, userPhoto, list -> {
                    String repl = "";
                    if (wasCurrent) for (String s2 : list) if (!s2.equals(id)) { repl = s2; break; }
                    final String newMain = repl;
                    final String docId = photoDocByB64.get(id);
                    if (docId == null && !wasCurrent) { toast("تعذّر حذف الصورة"); return; }
                    final Runnable ui = () -> {
                        photoDocByB64.remove(id);
                        photoListCache.remove(myUid);
                        if (wasCurrent) { userPhoto = newMain; try { fillProfile(); } catch (Throwable ignored) { } }
                        if (userPhoto == null || userPhoto.isEmpty()) { try { if (heroMe != null) heroMe.reset(); } catch (Throwable ignored) { } }
                        toast("تم حذف الصورة");
                        try {
                            if (PhotoViewer.isOpen()) {
                                PhotoViewer.removeAt(idx);
                                if (idx >= 0 && idx < viewerIds.size()) viewerIds.remove(idx);
                            }
                        } catch (Throwable ignored) { }
                        loadPhotoList(myUid, userPhoto, l -> { if (heroMe != null) heroMe.setPhotoIds(heroIds(l), photoLoader(), -1); });
                    };
                    final Runnable setMain = () -> {
                        if (!wasCurrent) { ui.run(); return; }
                        db.collection("users").document(myUid).update("photo", newMain)
                            .addOnSuccessListener(x -> ui.run())
                            .addOnFailureListener(e -> toast("تعذّر حذف الصورة"));
                    };
                    if (docId == null) { setMain.run(); return; }
                    db.collection("users").document(myUid).collection("photos").document(docId).delete()
                        .addOnSuccessListener(x -> setMain.run())
                        .addOnFailureListener(e -> toast("تعذّر حذف الصورة"));
                });
            }

            void pickProfilePhoto() {
                pendingImageCallback = uri -> saveProfilePhoto(uri);
                GalleryActivity.pick(act, REQ_PICK_IMAGE, false);   // استوديو التطبيق (صور فقط)
            }

            void saveProfilePhoto(Uri uri) {
                toast("جاري حفظ الصورة...");
                new Thread(() -> {
                    try {
                        final String b64 = encodeImage(uri, 1080, 450 * 1024, true);   // 1080×1080 عالية الدقة (حد Firestore للمستند 1MiB)
                        final String oldPhoto = userPhoto;
                        act.runOnUiThread(() -> db.collection("users").document(myUid).update("photo", b64)
                            .addOnSuccessListener(a -> {
                                userPhoto = b64;
                                addToPhotoHistory(oldPhoto, b64);
                                try { fillProfile(); } catch (Throwable ignored) {}
                                toast("تم تحديث الصورة");
                            })
                            .addOnFailureListener(er -> toast("فشل: " + er.getMessage())));
                    } catch (Exception e) {
                        act.runOnUiThread(() -> toast("فشل معالجة الصورة: " + e.getMessage()));
                    }
                }).start();
            }

            void applyPhotoTo(TextView t) {
                if (t == null || photoBmp == null) return;
                androidx.core.graphics.drawable.RoundedBitmapDrawable d =
                        androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(act.getResources(), photoBmp);
                d.setCircular(true);
                d.setAntiAlias(true);
                d.setMipMap(true);          // تصغير 1080→حجم العرض بدون تسنّن
                photoBmp.setHasMipMap(true);
                t.setBackground(t == tv("pAvatarText") ? withRing(d, true) : d);
                t.setText("");
            }

            void applyProfilePhoto() {
                if (userPhoto == null || userPhoto.isEmpty()) {
                    boolean had = photoBmp != null;
                    photoBmp = null; shownPhoto = "";
                    if (had) {      // حُذفت الصورة: يعود الأفاتار إلى الحرف الذهبي ويُفرَّغ الهيرو وقائمة الصور
                        try { fixAvatar("pAvatarText"); } catch (Throwable ignored) { }
                        try { TextView sx = tv("sxAvatar"); if (sx != null) sx.setBackground(Tk.ringAvatar(sx, dark)); } catch (Throwable ignored) { }
                        try { if (heroMe != null) { heroMe.reset(); heroMe.setPhotoIds(new java.util.ArrayList<String>(), null, 0); } } catch (Throwable ignored) { }
                        try { buildStories(); } catch (Throwable ignored) { }
                    }
                    return;
                }
                if (!userPhoto.equals(shownPhoto)) {
                    try {
                        byte[] b = android.util.Base64.decode(userPhoto, android.util.Base64.DEFAULT);
                        photoBmp = BitmapFactory.decodeByteArray(b, 0, b.length);
                        shownPhoto = userPhoto;
                    } catch (Exception e) { photoBmp = null; return; }
                }
                applyPhotoTo(tv("pAvatarText"));
                applyPhotoTo(tv("sxAvatar"));
                try { refreshOwnPhotoCount(); } catch (Throwable ignored) { }
                try { buildStories(); } catch (Throwable ignored) { }   // صورتي في «قصتي» بعد وصولها
            }

            void toggleRecording() {
                if (blocked) return;
                if (!isRecording && !recPreview) startRecord();
            }

            // ---------------- التسجيل الصوتي: مطابق لـ #recordingBar في الـ HTML (تسجيل ← معاينة ← إرسال)
            boolean recPreview = false, recPlaying = false, forceAac = false;
            /** تسجيلات معاينة محفوظة لكل محادثة (chatId → {File, مدة بالمللي ثانية}) تبقى عند الخروج وتعود عند دخول نفس المحادثة. */
            final java.util.HashMap<String, Object[]> savedRec = new java.util.HashMap<>();
            long recDurMs = 0;
            MediaPlayer recPlayer = null;
            ValueAnimator recAnim = null;
            long recAnimT0 = 0;
            final java.util.ArrayList<View> waveBars = new java.util.ArrayList<>();
            Runnable recPlayTick = null;

            String fmtRec(long ms) {
                long s = Math.max(0, ms / 1000);
                return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
            }

            /** لون أعمدة موجة التسجيل: لون الثيم الحالي معتماً تماماً (كي لا تختلط الدرجات بعد تبديل الثيم). */
            int waveColor() { return (Tk.chatPal != null ? Tk.chatPal.mineFrom : cGold()) | 0xFF000000; }

            /** يعيد تلوين الأعمدة الموجودة بلون الثيم الحالي (يُستدعى عند تغيير الثيم أثناء التسجيل/المعاينة). */
            void recolorWave() {
                int c = waveColor();
                for (View b : waveBars) b.setBackground(shape(c, 2, 0));
            }

            void buildWave() {
                final LinearLayout w = (LinearLayout) v("recWave");
                if (w == null) return;
                w.removeAllViews();           // بناء جديد في كل تسجيل: لا أعمدة قديمة بألوان ثيم سابق
                waveBars.clear();
                int width = w.getWidth() > 0 ? w.getWidth() : act.getResources().getDisplayMetrics().widthPixels / 2;
                int n = Math.max(8, (width + dp(4)) / dp(7));        // عمود 3dp + فراغ 4dp
                final int col = waveColor();
                for (int i = 1; i <= n; i++) {
                    View b = new View(act);
                    int h = dp(10);
                    if (i % 3 == 0) h = dp(19);
                    if (i % 5 == 0) h = dp(23);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(3), h);
                    lp.setMarginEnd(dp(4));
                    b.setLayoutParams(lp);
                    b.setBackground(shape(col, 2, 0));   // موجة التسجيل تتبع الثيم
                    w.addView(b);
                    waveBars.add(b);
                }
            }

            void tickWave() {
                double t = (System.nanoTime() - recAnimT0) / 1e9;
                for (int i = 0; i < waveBars.size(); i++) {
                    int k = (i + 1) % 4;                               // 4n+1 → -.2s ، 4n+2 → -.5s ، 4n+3 → -.35s
                    double d = k == 1 ? 0.2 : k == 2 ? 0.5 : k == 3 ? 0.35 : 0;
                    double x = (t + d) / 0.72;
                    double fr = x - Math.floor(x);
                    double vv = (((long) Math.floor(x)) % 2 == 0) ? fr : 1 - fr;   // alternate
                    double e = vv * vv * (3 - 2 * vv);                              // ease-in-out
                    View b = waveBars.get(i);
                    b.setScaleY((float) (0.45 + 0.55 * e));
                    b.setAlpha((float) (0.6 + 0.4 * e));
                }
                View dot = v("recDot");
                if (dot != null && (!recPreview || recPlaying)) {      // recordingPulse 1s (يستمر الخفقان أثناء تشغيل المعاينة)
                    double ph = t % 1.0;
                    double pu = ph < 0.5 ? ph * 2 : 2 - 2 * ph;
                    dot.setAlpha((float) (1 - 0.65 * pu));
                    dot.setScaleX((float) (1 - 0.2 * pu));
                    dot.setScaleY((float) (1 - 0.2 * pu));
                }
            }

            void startRecAnim() {
                if (recAnim != null) return;
                recAnimT0 = System.nanoTime();
                recAnim = ValueAnimator.ofFloat(0f, 1f);
                recAnim.setDuration(1000);
                recAnim.setRepeatCount(ValueAnimator.INFINITE);
                recAnim.setInterpolator(new android.view.animation.LinearInterpolator());
                recAnim.addUpdateListener(a -> tickWave());
                recAnim.start();
            }

            void stopRecAnim() {
                if (recAnim != null) { recAnim.cancel(); recAnim = null; }
                for (View b : waveBars) { b.setScaleY(0.8f); b.setAlpha(0.85f); }   // .rec-preview: scaleY(.8) opacity .85
                View dot = v("recDot");
                if (dot != null) { dot.setAlpha(1f); dot.setScaleX(1f); dot.setScaleY(1f); }
            }

            void setRecUi() {
                boolean pv = recPreview;
                vis("recPlay", pv); vis("recStop", !pv); vis("recSend", pv);
                View rcol = v("recPlay") != null ? (View) v("recPlay").getParent() : null;
                if (rcol != null) {   // المعاينة 7/5: الصندوق أطول بـ 2dp من الأعلى و2dp من الأسفل، وX أبعد عن نهايته بـ 2dp؛ التسجيل 4/4 (متمركز)
                    rcol.setPadding(0, dp(pv ? 7 : 4), 0, dp(pv ? 5 : 4));
                }
                TextView lb = tv("recLabel");
                if (lb != null) { lb.setText(pv ? "تم التسجيل" : "جاري التسجيل"); lb.setTextColor(pv ? (Tk.chatPal != null ? Tk.chatPal.accent : (dark ? 0xFFE4C45B : 0xFFB8861B)) : 0xFFF87171); } // «تم التسجيل» ذهبي
                View dot = v("recDot");
                if (dot != null) {
                    GradientDrawable g = new GradientDrawable();
                    g.setShape(GradientDrawable.OVAL);
                    g.setColor(pv ? (recPlaying ? 0xFF22C55E : 0xFF9AA4B2) : 0xFFF87171);
                    dot.setBackground(g);
                }
                TextView c = tv("recCancel");
                if (c != null) {
                    ViewGroup.LayoutParams lp = c.getLayoutParams();
                    lp.height = dp(pv ? 23 : 36);
                    c.setLayoutParams(lp);
                    c.setTranslationY(pv ? -dp(2) : 0f);   // المعاينة: × أبعد 2dp إضافية عن نهاية الحقل باتجاه زر التشغيل (حجم الصندوق ثابت)
                }
                TextView p = tv("recPlay");
                if (p != null) {
                    p.setCompoundDrawablesRelativeWithIntrinsicBounds(recPlaying ? R.drawable.ic_rec_pause : R.drawable.ic_rec_play, 0, 0, 0);
                    tintIcons(p);
                }
                if (!pv || recPlaying) startRecAnim();
                else stopRecAnim();
            }

            /** يبدّل بين حقل الكتابة وشريط التسجيل (الـ HTML يخفي textInputBar أثناء التسجيل). */
            void showRecordingUi(boolean on) {
                vis("recordingBar", on);
                vis("textInputBar", !on && !blocked);
                if (on) {
                    recPreview = false; recPlaying = false;
                    TextView rt = tv("recTimer");
                    if (rt != null) rt.setText("00:00");
                    final View w = v("recWave");
                    if (w != null) w.post(() -> { buildWave(); setRecUi(); });
                    setRecUi();
                } else {
                    if (recAnim != null) { recAnim.cancel(); recAnim = null; }
                }
            }

            void releaseRecPlayer() {
                if (recPlayTick != null) recHandler.removeCallbacks(recPlayTick);
                if (recPlayer != null) {
                    try { recPlayer.stop(); } catch (Exception ignored) { }
                    try { recPlayer.release(); } catch (Exception ignored) { }
                    recPlayer = null;
                }
                recPlaying = false;
            }

            void startRecord() {
                if (act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingMicCallback = this::startRecord;
                    act.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
                    return;
                }
                try {
                    File dir = MediaFiles.voice();
                    if (!dir.exists()) dir.mkdirs();
                    final boolean ogg = Build.VERSION.SDK_INT >= 29 && !forceAac;   // OGG/Opus يتطلب أندرويد 10+، وما دونه يبقى AAC
                    audioFile = new File(dir, "rec_" + System.currentTimeMillis() + (ogg ? ".ogg" : ".m4a"));

                    if (Build.VERSION.SDK_INT >= 31) recorder = new MediaRecorder(act);
                    else recorder = new MediaRecorder();
                    recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
                    if (ogg) {
                        recorder.setOutputFormat(MediaRecorder.OutputFormat.OGG);
                        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS);
                        recorder.setAudioEncodingBitRate(64000);   // 64kbps أحادي = جودة شبه شفافة للصوت، ودقيقة كاملة ≈ 640KB base64 (حد Firestore 1MB)
                        recorder.setAudioChannels(1);
                        recorder.setAudioSamplingRate(48000);   // 48kHz هو أعلى تردد يدعمه Opus (ولا يدعم 44100)
                    } else {
                        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                        recorder.setAudioEncodingBitRate(64000);
                        recorder.setAudioChannels(1);
                        recorder.setAudioSamplingRate(44100);   // مدعوم في كل الأجهزة
                    }
                    recorder.setOutputFile(audioFile.getAbsolutePath());
                    recorder.prepare();
                    recorder.start();
                    isRecording = true;
                    recordStart = System.currentTimeMillis();

                    hideKb();
                    showRecordingUi(true);
                    recTick = new Runnable() {
                        @Override public void run() {
                            if (!isRecording) return;
                            long ms = System.currentTimeMillis() - recordStart;
                            TextView rt = tv("recTimer");
                            if (rt != null) rt.setText(fmtRec(ms));
                            if (ms >= 60000) { toast("وصلت الحد الأقصى للتسجيل (دقيقة)"); stopRecordPreview(); return; }
                            recHandler.postDelayed(this, 250);
                        }
                    };
                    recHandler.post(recTick);
                } catch (Exception e) {
                    try { if (recorder != null) recorder.release(); } catch (Exception ignored) { }
                    recorder = null; isRecording = false;
                    if (Build.VERSION.SDK_INT >= 29 && !forceAac) {   // جهاز لا يدعم OGG/Opus فعلياً: نكمل بـ AAC تلقائياً
                        forceAac = true;
                        startRecord();
                        return;
                    }
                    toast("فشل بدء التسجيل: " + e.getMessage());
                    showRecordingUi(false);
                }
            }

            /** زر الإيقاف: ينهي التسجيل وينتقل لوضع الاستماع قبل الإرسال. */
            void stopRecordPreview() {
                if (recorder == null) return;
                long dur = System.currentTimeMillis() - recordStart;
                try { recorder.stop(); } catch (Exception e) { dur = 0; }
                try { recorder.release(); } catch (Exception e) { }
                recorder = null;
                isRecording = false;
                if (recTick != null) recHandler.removeCallbacks(recTick);
                if (audioFile == null || !audioFile.exists() || dur < 800) {
                    if (audioFile != null) audioFile.delete();
                    showRecordingUi(false);
                    toast("التسجيل قصير جداً");
                    return;
                }
                recDurMs = dur;
                enterPreview();
            }

            /** يدخل وضع الاستماع قبل الإرسال للملف audioFile بمدة recDurMs. */
            void enterPreview() {
                recPreview = true; recPlaying = false;
                try {
                    recPlayer = new MediaPlayer();
                    recPlayer.setDataSource(audioFile.getAbsolutePath());
                    recPlayer.prepare();
                    recPlayer.setOnCompletionListener(mp -> {
                        recPlaying = false;
                        if (recPlayTick != null) recHandler.removeCallbacks(recPlayTick);
                        try { mp.seekTo(0); } catch (Exception ignored) { }
                        TextView rt = tv("recTimer");
                        if (rt != null) rt.setText(fmtRec(recDurMs));
                        setRecUi();
                    });
                } catch (Exception e) { recPlayer = null; }
                TextView rt = tv("recTimer");
                if (rt != null) rt.setText(fmtRec(recDurMs));
                setRecUi();
            }

            void toggleRecPlay() {
                if (recPlayer == null) return;
                if (recPlaying) {
                    try { recPlayer.pause(); } catch (Exception ignored) { }
                    recPlaying = false;
                    if (recPlayTick != null) recHandler.removeCallbacks(recPlayTick);
                } else {
                    try { recPlayer.start(); } catch (Exception ignored) { return; }
                    recPlaying = true;
                    recPlayTick = new Runnable() {
                        @Override public void run() {
                            if (!recPlaying || recPlayer == null) return;
                            TextView rt = tv("recTimer");
                            if (rt != null) rt.setText(fmtRec(recPlayer.getCurrentPosition()));
                            recHandler.postDelayed(this, 200);
                        }
                    };
                    recHandler.post(recPlayTick);
                }
                setRecUi();
            }

            /** عند مغادرة المحادثة: التسجيل الجاري يُنهى ويُحفظ، والمعاينة تُحفظ (لا حذف) لتعود عند دخول نفس المحادثة. */
            void parkRecording() {
                try {
                    if (isRecording) stopRecordPreview();          // يتحول لمعاينة (أو يُحذف إن كان أقصر من 0.8ث)
                    if (recPreview && audioFile != null && audioFile.exists() && currentChatId != null && !currentChatId.isEmpty()) {
                        releaseRecPlayer();
                        savedRec.put(currentChatId, new Object[]{audioFile, recDurMs});
                        recPreview = false; audioFile = null;
                    } else if (recPreview) {
                        cancelRecord();
                    }
                    showRecordingUi(false);
                } catch (Throwable ignored) { }
            }

            /** يستعيد معاينة التسجيل المحفوظة لهذه المحادثة إن وُجدت. */
            void restoreRecording(String chatId) {
                Object[] r = savedRec.remove(chatId);
                if (r == null) return;
                File f = (File) r[0];
                if (f == null || !f.exists() || blocked) { if (f != null) f.delete(); return; }
                showRecordingUi(true);
                audioFile = f; recDurMs = (Long) r[1];
                enterPreview();
            }

            /** زر الإرسال في وضع المعاينة. */
            void sendRecording() {
                if (!recPreview || audioFile == null || !audioFile.exists()) return;
                releaseRecPlayer();
                recPreview = false;
                showRecordingUi(false);
                uploadAudio(audioFile, recDurMs);
            }

            /** زر × : إلغاء التسجيل أو المعاينة وحذف الملف. */
            void cancelRecord() {
                if (recorder != null) {
                    try { recorder.stop(); } catch (Exception e) { }
                    try { recorder.release(); } catch (Exception e) { }
                    recorder = null;
                }
                isRecording = false;
                if (recTick != null) recHandler.removeCallbacks(recTick);
                releaseRecPlayer();
                recPreview = false;
                if (audioFile != null) audioFile.delete();
                showRecordingUi(false);
            }

            void uploadAudio(File f, long dur) {
                if (currentChatId.isEmpty()) return;
                new Thread(() -> {
                    try {
                        java.io.FileInputStream fi = new java.io.FileInputStream(f);
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192]; int n;
                        while ((n = fi.read(buf)) > 0) bo.write(buf, 0, n);
                        fi.close();
                        byte[] bytes = bo.toByteArray();
                        if (bytes.length > 650 * 1024) {
                            f.delete();
                            act.runOnUiThread(() -> toast("التسجيل طويل جداً"));
                            return;
                        }
                        final String b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
                        act.runOnUiThread(() -> { sendMedia("audio", b64, dur); f.delete(); });
                    } catch (Exception e) {
                        act.runOnUiThread(() -> toast("فشل: " + e.getMessage()));
                    }
                }).start();
            }

            /** كتم الأشخاص محلياً على الجهاز (مثل babylon_muted_users في الـ HTML). */
            boolean isMutedUid(String uid) {
                return uid != null && uid.length() > 0 && sp.getStringSet("muted_users", new java.util.HashSet<String>()).contains(uid);
            }

            void toggleMuteUid(String uid) {
                java.util.Set<String> set = new java.util.HashSet<>(sp.getStringSet("muted_users", new java.util.HashSet<String>()));
                if (!set.remove(uid)) set.add(uid);
                sp.edit().putStringSet("muted_users", set).apply();
            }

            /** صف خيار القائمة (babylon-chat-more-menu-pro): [سهم ‹] [النص] [أيقونة في مربع ذهبي] — الترتيب مضبوط يدوياً (RTL غير مفعّل). */
            View chatMenuItem(int iconRes, String label) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(54));
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                final int mAcc = Tk.chatPal != null ? Tk.chatPal.accent : cGold();   // قائمة ⋮ تتبع ثيم المحادثة
                GradientDrawable pr = new GradientDrawable(); pr.setColor((mAcc & 0x00FFFFFF) | (0x26 << 24)); pr.setCornerRadius(dp(15));
                android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
                sl.addState(new int[]{android.R.attr.state_pressed}, pr);
                row.setBackground(sl);
                row.setClickable(true);

                ImageView chev = new ImageView(act);
                chev.setImageResource(R.drawable.ic_menu_chevron_left);
                chev.setColorFilter(cText());
                chev.setAlpha(0.32f);
                row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));

                TextView t = new TextView(act);
                t.setText(label);
                t.setTextSize(15);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setTextColor(cText());
                t.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
                tl.setMargins(dp(8), 0, dp(12), 0);
                row.addView(t, tl);

                ImageView ic = new ImageView(act);
                ic.setImageResource(iconRes);
                ic.setColorFilter(mAcc);
                ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                ic.setPadding(dp(8), dp(8), dp(8), dp(8));
                GradientDrawable ibg = new GradientDrawable(); ibg.setColor((mAcc & 0x00FFFFFF) | (0x24 << 24)); ibg.setCornerRadius(dp(13));
                ic.setBackground(ibg);
                row.addView(ic, new LinearLayout.LayoutParams(dp(36), dp(36)));
                return row;
            }

            /** زر الاتصال بالسماعة في رأس المحادثة: مكالمة صوتية مع الطرف الآخر. */
            void startVoiceCall() {
                if (otherUid == null || otherUid.isEmpty()) return;
                if (myBlocks.contains(otherUid)) { toast("ألغِ حظر هذا المستخدم أولاً"); return; }
                CallActivity.startOutgoing(act, otherUid, otherName == null ? "" : otherName);
            }

            /**
             * قائمة ⋮ (babylon-chat-more-menu-pro): بطاقة بانحناء 22 وحد رمادي ناعم، تنبثق من زر الثلاث نقاط نفسه
             * (تلتصق بحافته من جهته وتتمدد من نقطة منتصفه)، وعناصرها تدخل متتابعة.
             */
            void chatMenu() {
                final View cm = v("chatMore");
                final View host = v("chatView");
                if (cm == null || host == null) return;
                final boolean mutedNow = isMutedUid(otherUid);
                final int screenW = act.getResources().getDisplayMetrics().widthPixels;
                final int popW = Math.min(dp(220), screenW - dp(24));

                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                card.setPadding(dp(8), dp(4), dp(8), dp(4));
                GradientDrawable bg = new GradientDrawable();
                // نفس لون بطاقات ثيم المحادثة (بابل نهاري: كريمي، ثيم آخر: --cr-card)، لا أبيض/أزرق غريب
                bg.setColor(Tk.chatPal != null ? (Tk.chatPal.other | 0xFF000000) : (dark ? 0xFF17212B : Tk.BAB_CAPSULE));
                bg.setCornerRadius(dp(22));
                bg.setStroke(dp(1), Tk.chatPal != null ? Tk.chatPal.line : (dark ? 0xFF2B3A4C : Tk.BAB_LINE));
                card.setBackground(bg);
                final android.widget.PopupWindow pw = new android.widget.PopupWindow(card, popW,
                        ViewGroup.LayoutParams.WRAP_CONTENT, true);
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setOutsideTouchable(true);

                View mute = chatMenuItem(mutedNow ? R.drawable.ic_menu_bell : R.drawable.ic_menu_bell_off,
                        mutedNow ? "إلغاء كتم المحادثة" : "كتم المحادثة");
                mute.setOnClickListener(x -> {
                    pw.dismiss();
                    if (otherUid == null || otherUid.isEmpty()) return;
                    toggleMuteUid(otherUid);
                    muted = !mutedNow;
                    toast(mutedNow ? "تم إلغاء كتم المحادثة" : "تم كتم هذا الشخص على جهازك");
                });
                card.addView(mute);

                View search = chatMenuItem(R.drawable.ic_menu_search, "البحث عن رسالة");
                search.setOnClickListener(x -> {
                    pw.dismiss();
                    openChatSearch();
                });
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, -2);
                sLp.topMargin = dp(2);
                card.addView(search, sLp);

                // ---- الموضع: ملتصقة بحافة زر ⋮ من جهته (يسار/يمين الشاشة) وتحته مباشرة
                int[] loc = new int[2];
                cm.getLocationInWindow(loc);
                final int bw = cm.getWidth();
                final boolean leftSide = loc[0] + bw / 2f < screenW / 2f;
                final int margin = dp(12);
                int xoff, gravity;
                final float popLeft;
                if (leftSide) {
                    xoff = Math.max(0, margin - loc[0]);
                    gravity = Gravity.START;
                    popLeft = loc[0] + xoff;
                } else {
                    xoff = Math.min(0, (screenW - margin) - (loc[0] + bw));
                    gravity = Gravity.END;
                    popLeft = loc[0] + bw + xoff - popW;
                }
                final float pivotX = (loc[0] + bw / 2f) - popLeft;   // منتصف زر ⋮ داخل البطاقة
                pw.showAsDropDown(cm, xoff, dp(5), gravity);   // 2dp + 3dp: القائمة أخفض قليلاً عن زر ⋮

                // ---- حركة الانبثاق من الزر: تمدد من نقطة منتصفه مع ظهور تدريجي، وعناصر تدخل متتابعة
                card.setPivotX(pivotX);
                card.setPivotY(0f);
                card.setAlpha(0f); card.setScaleX(0.35f); card.setScaleY(0.35f);
                card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(230)
                        .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0.8f, 0.3f, 1f)).start();
                for (int i = 0; i < card.getChildCount(); i++) {
                    View it = card.getChildAt(i);
                    it.setAlpha(0f); it.setTranslationY(-dp(6));
                    it.animate().alpha(1f).translationY(0f).setStartDelay(70 + i * 45L).setDuration(200).start();
                }
            }

            // ====================== بحث الرسائل داخل المحادثة (مطابق لـ babylon-chat-search-pro في الـ HTML) ======================
            final ArrayList<Object[]> csHits = new ArrayList<>();   // {id, النص, النص المُوحَّد, رسالتي؟, الوقت}
            int csIdx = -1;
            boolean csCompact = false, csSilent = false;
            String[] csTok = new String[0];
            String csTargetId = null;

            /** توحيد النص العربي: حذف التشكيل والتطويل، توحيد الألف والياء والتاء المربوطة والأرقام (-1 = حذف). */
            int csMapChar(char c) {
                if ((c >= 0x064B && c <= 0x065F) || c == 0x0670 || c == 0x0640) return -1;
                if (c == '\u0623' || c == '\u0625' || c == '\u0622' || c == '\u0671') return '\u0627';
                if (c == '\u0649' || c == '\u0626') return '\u064A';
                if (c == '\u0629') return '\u0647';
                if (c == '\u0624') return '\u0648';
                if (c >= 0x0660 && c <= 0x0669) return '0' + (c - 0x0660);
                if (c >= 0x06F0 && c <= 0x06F9) return '0' + (c - 0x06F0);
                return Character.toLowerCase(c);
            }

            /** {النص المُوحَّد, خريطة موضع المحرف المُوحَّد → موضعه في النص الأصلي} */
            Object[] csNorm(String s) {
                StringBuilder b = new StringBuilder(s.length());
                int[] map = new int[s.length()];
                int n = 0;
                for (int i = 0; i < s.length(); i++) {
                    int r = csMapChar(s.charAt(i));
                    if (r < 0) continue;
                    b.append((char) r);
                    map[n++] = i;
                }
                return new Object[]{b.toString(), map};
            }

            String[] csTokens(String q) {
                ArrayList<String> o = new ArrayList<>();
                for (String t : ((String) csNorm(q)[0]).split("\\s+")) if (!t.isEmpty() && !o.contains(t) && o.size() < 6) o.add(t);
                return o.toArray(new String[0]);
            }

            ArrayList<int[]> csRanges(String text, String[] tk) {
                Object[] nm = csNorm(text);
                String n = (String) nm[0];
                int[] map = (int[]) nm[1];
                ArrayList<int[]> r = new ArrayList<>();
                for (String t : tk) {
                    int p = 0, i;
                    while ((i = n.indexOf(t, p)) >= 0) { r.add(new int[]{map[i], map[i + t.length() - 1] + 1}); p = i + t.length(); }
                }
                Collections.sort(r, (x, y) -> x[0] - y[0]);
                ArrayList<int[]> m = new ArrayList<>();
                for (int[] x : r) {
                    int[] l = m.isEmpty() ? null : m.get(m.size() - 1);
                    if (l != null && x[0] <= l[1]) l[1] = Math.max(l[1], x[1]); else m.add(new int[]{x[0], x[1]});
                }
                return m;
            }

            /** مقتطف النتيجة: يُقصّ حول أول تطابق إن طال عن 150 حرفاً، والكلمات المطابقة مظلَّلة. */
            CharSequence csSnippet(String text, String[] tk) {
                ArrayList<int[]> r = csRanges(text, tk);
                int a = 0, b = text.length();
                String pre = "", suf = "";
                if (text.length() > 150) {
                    int f = r.isEmpty() ? 0 : r.get(0)[0];
                    a = Math.max(0, f - 40); b = Math.min(text.length(), a + 150);
                    if (a > 0) pre = "\u2026 ";
                    if (b < text.length()) suf = " \u2026";
                }
                SpannableStringBuilder sb = new SpannableStringBuilder(pre);
                int pos = a;
                for (int[] x : r) {
                    int st = Math.max(x[0], a), en = Math.min(x[1], b);
                    if (en <= st || st < pos) continue;
                    sb.append(text, pos, st);
                    int from = sb.length();
                    sb.append(text, st, en);
                    sb.setSpan(new android.text.style.BackgroundColorSpan(0x4DC99A1C), from, sb.length(), 0);
                    pos = en;
                }
                sb.append(text, pos, b).append(suf);
                return sb;
            }

            String csN(long n) {
                try { return java.text.NumberFormat.getInstance(new Locale("ar", "EG")).format(n); } catch (Throwable e) { return String.valueOf(n); }
            }

            String csTime(long ts) {
                if (ts <= 0) return "";
                try {
                    java.util.Calendar n = java.util.Calendar.getInstance(), c = java.util.Calendar.getInstance();
                    c.setTimeInMillis(ts);
                    Locale ar = new Locale("ar", "EG");
                    if (n.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) && n.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR))
                        return new SimpleDateFormat("h:mm a", ar).format(new Date(ts));
                    return new SimpleDateFormat(n.get(java.util.Calendar.YEAR) != c.get(java.util.Calendar.YEAR) ? "d MMM yyyy" : "d MMM", ar).format(new Date(ts));
                } catch (Throwable e) { return ""; }
            }

            /** رسائل المحادثة النصية المرسومة، الأحدث أولاً (يُزال اقتباس الرد من بدايتها). */
            ArrayList<Object[]> csItems() {
                ArrayList<Object[]> out = new ArrayList<>();
                for (Map.Entry<String, Object[]> en : msgMeta.entrySet()) {
                    Object[] m = en.getValue();
                    if (m == null || m.length < 6 || !"text".equals(m[0]) || !(m[1] instanceof String)) continue;
                    String t = (String) m[1];
                    if (t.startsWith("\u21A9 ")) { int nl = t.indexOf('\n'); if (nl >= 0) t = t.substring(nl + 1); }
                    if (t.trim().isEmpty()) continue;
                    long ts = m[5] instanceof Number ? ((Number) m[5]).longValue() : 0L;
                    out.add(new Object[]{en.getKey(), t, csNorm(t)[0], Boolean.TRUE.equals(m[4]), ts});
                }
                Collections.sort(out, (x, y) -> Long.compare((Long) y[4], (Long) x[4]));
                return out;
            }

            GradientDrawable csGoldBg(float rDp, boolean oval) {
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, Tk.accentPair(0xFFE0BD4A, 0xFFB8891A));
                if (oval) g.setShape(GradientDrawable.OVAL); else g.setCornerRadius(dp(rDp));
                return g;
            }

            /** لون لوحة البحث (وشريط الإشعارات خلفها): --cr-card للثيم، وإلا بطاقة بيضاء/#17212B. معتم دائماً. */
            int csPanelBg() {
                int c = Tk.crCard(cSf());
                int a = (c >>> 24) & 0xFF;
                if (a < 255 && Tk.chatPal != null) return androidx_blend(Tk.chatPal.chatBg | 0xFF000000, c, a / 255f);
                return c | 0xFF000000;
            }

            /** ألوان اللوحة كلها تتبع ثيم المحادثة: الخلفية والحقل والنصوص وأزرار الأسهم وعدّاد النتائج. */
            void csTheme() {
                View p = v("chatSearchPanel");
                if (p == null) return;
                float r = dp(csCompact ? 20 : 24);
                GradientDrawable pg = new GradientDrawable();
                pg.setColor(csPanelBg());
                pg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
                if (Tk.chatPal != null) {
                    // الإطار بلا حافة علوية: لا خط فاصل بين شريط الإشعارات ولوحة البحث
                    GradientDrawable ps = new GradientDrawable();
                    ps.setColor(Color.TRANSPARENT);
                    ps.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
                    ps.setStroke(dp(1), Tk.crLine(cBorder()));
                    p.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{pg, new TopClipDrawable(ps, dp(2))}));
                } else p.setBackground(pg);
                if (Build.VERSION.SDK_INT >= 21) p.setElevation(dp(6));
                // نفس لون وشكل حقل كتابة الرسالة (msginp): الخلفية + النص + التلميح، وزر الرجوع بنفس اللون
                boolean th = Tk.chatPal != null;
                int inkC = th ? Tk.crInk(cText()) : cText(), mutedC = th ? Tk.crMuted(cMuted()) : cMuted();
                View back = v("csX");
                if (back instanceof ImageView) { back.setBackground(msgInpBg(false)); ((ImageView) back).setColorFilter(inkC); }
                final View fld = v("csField");
                if (fld != null) fld.setBackground(msgInpBg(false));
                View ic = v("csIc");
                if (ic instanceof ImageView) ((ImageView) ic).setColorFilter(mutedC);
                EditText in = et("chatMessageSearchInput");
                if (in != null) {
                    in.setTextColor(inkC); in.setHintTextColor(mutedC);
                    in.setOnFocusChangeListener((vv, has) -> { if (fld != null) fld.setBackground(msgInpBg(has)); if (has) Tk.selectionTint(in, selAcc()); });
                    Tk.selectionTint(in, selAcc());   // تظليل التحديد ومقبضاه والمؤشر بلون ثيم المحادثة (مثل حقل الرسالة)
                }
                View cl = v("csClear");
                if (cl instanceof ImageView) {
                    cl.setBackground(null);   // × بدون دائرة خلفية
                    ((ImageView) cl).setColorFilter(cMuted());
                }
                TextView cc = tv("csCount");
                if (cc != null) cc.setTextColor(th ? mutedC : cMuted());
                for (String id : new String[]{"csUp", "csDown"}) {
                    View b = v(id);
                    if (b instanceof ImageView) { b.setBackground(csGoldBg(12, false)); ((ImageView) b).setColorFilter(th ? Tk.chatPal.textMine : 0xFFFFFFFF); }
                }
                View clr = v("csClear");
                if (clr instanceof ImageView) ((ImageView) clr).setColorFilter(mutedC);
            }

            void openChatSearch() {
                View p = v("chatSearchPanel");
                final EditText in = et("chatMessageSearchInput");
                if (p == null || in == null) return;
                csClearTarget();
                csHits.clear(); csIdx = -1; csCompact = false;
                csTheme();
                vis("linear607", false);                  // اللوحة تحلّ محلّ رأس المحادثة كما في الـ HTML
                View pb = v("chatTopBar") instanceof ViewGroup ? ((ViewGroup) v("chatTopBar")).findViewWithTag("pinnedBar") : null;
                if (pb != null) pb.setVisibility(View.GONE);
                p.setVisibility(View.VISIBLE);
                applyChatInsets();
                syncBars();
                csSilent = true; in.setText(""); csSilent = false;
                vis("csClear", false); vis("csNav", false); vis("chatMessageSearchResults", false);
                LinearLayout list = (LinearLayout) v("csList");
                if (list != null) list.removeAllViews();
                in.requestFocus();
                uiH.postDelayed(() -> {
                    try { ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(in, InputMethodManager.SHOW_IMPLICIT); } catch (Throwable ignored) { }
                }, 60);
            }

            void closeChatSearch() {
                View p = v("chatSearchPanel");
                boolean wasOpen = p != null && p.getVisibility() == View.VISIBLE;
                csClearTarget();
                csHits.clear(); csIdx = -1; csCompact = false;
                EditText in = et("chatMessageSearchInput");
                if (in != null) { csSilent = true; in.setText(""); csSilent = false; }
                if (p != null) p.setVisibility(View.GONE);
                vis("linear607", true);
                if (wasOpen) { applyChatInsets(); syncBars(); }
                if (wasOpen) { try { renderPinnedBar(); } catch (Throwable ignored) { } hideKb(); }
            }

            void csClearTarget() {
                if (csTargetId == null) return;
                View mv = msgViewsById.get(csTargetId);
                if (mv != null) markSel(mv, selIds.contains(csTargetId));
                removeBand(csBand); csBand = null;
                csTargetId = null;
            }

            /** نتيجة البحث الحالية: نفس الشريط الخفيف الممتد، يبقى حتى النتيجة التالية أو إغلاق البحث. */
            Object[] csBand;
            void csMarkTarget(String id) {
                csClearTarget();
                View mv = msgViewsById.get(id);
                if (mv == null) return;
                csTargetId = id;
                csBand = addBand(mv, bandAlpha());
            }

            void csJump(String id) {
                View mv = msgViewsById.get(id), ms = v("messagesScroll"), area = v("messagesArea");
                if (mv == null || !(ms instanceof ScrollView) || area == null) { toast("الرسالة غير موجودة في المحادثة"); return; }
                int padT = ms.getPaddingTop(), padB = ms.getPaddingBottom();
                float regionCenter = padT + (ms.getHeight() - padT - padB) / 2f;
                float contentCenter = area.getTop() + mv.getTop() + mv.getHeight() / 2f;
                ((ScrollView) ms).smoothScrollTo(0, Math.max(0, Math.round(contentCenter - regionCenter)));
                csMarkTarget(id);
            }

            void csUpdateNav() {
                View nav = v("csNav");
                TextView cnt = tv("csCount");
                View up = v("csUp"), dn = v("csDown");
                if (nav == null || cnt == null) return;
                int n = csHits.size();
                nav.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
                if (n == 0) return;
                cnt.setText(csIdx < 0 ? (csN(n) + " نتيجة") : (csN(csIdx + 1) + " من " + csN(n)));
                boolean canUp = csIdx < n - 1, canDn = csIdx > 0;
                if (up != null) { up.setEnabled(canUp); up.setAlpha(canUp ? 1f : 0.32f); }
                if (dn != null) { dn.setEnabled(canDn); dn.setAlpha(canDn ? 1f : 0.32f); }
            }

            void csStyleRow(View row, boolean active) {
                int acc = selAcc();
                row.setBackground(active ? shape((acc & 0x00FFFFFF) | 0x21000000, 14, 0) : null);
                if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0)
                    ((ViewGroup) row).getChildAt(0).setBackgroundColor(active ? acc : 0x00000000);
            }

            void csMarkActive() {
                LinearLayout list = (LinearLayout) v("csList");
                View sv = v("chatMessageSearchResults");
                if (list == null) return;
                View cur = null;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View c = list.getChildAt(i);
                    if (c.getTag() instanceof Integer) { boolean on = (Integer) c.getTag() == csIdx; csStyleRow(c, on); if (on) cur = c; }
                }
                if (cur != null && sv instanceof ScrollView) {
                    ScrollView s2 = (ScrollView) sv;
                    if (cur.getTop() < s2.getScrollY()) s2.smoothScrollTo(0, cur.getTop());
                    else if (cur.getBottom() > s2.getScrollY() + s2.getHeight()) s2.smoothScrollTo(0, cur.getBottom() - s2.getHeight());
                }
            }

            /** أقصى ارتفاع لقائمة النتائج: min(54% من الشاشة، 460dp) كما في الـ HTML. */
            void csFit() {
                View sv = v("chatMessageSearchResults"), list = v("csList");
                if (sv == null || list == null) return;
                android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
                list.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels - dp(20), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int max = (int) Math.min(dm.heightPixels * 0.54f, dp(460));
                ViewGroup.LayoutParams lp = sv.getLayoutParams();
                lp.height = Math.min(list.getMeasuredHeight(), max);
                sv.setLayoutParams(lp);
            }

            void csSetCompact(boolean c) {
                csCompact = c;
                EditText in = et("chatMessageSearchInput");
                boolean has = in != null && in.getText().toString().trim().length() > 0;
                vis("chatMessageSearchResults", !c && has);
                csTheme();
                if (!c && has) csFit();
            }

            void csRenderList() {
                LinearLayout list = (LinearLayout) v("csList");
                if (list == null) return;
                list.removeAllViews();
                boolean thm = Tk.chatPal != null;
                int muted = thm ? Tk.crMuted(cMuted()) : cMuted(), text = thm ? Tk.crInk(cText()) : cText(), gold = selAcc();
                if (csHits.isEmpty()) {
                    LinearLayout e = new LinearLayout(act);
                    e.setOrientation(LinearLayout.VERTICAL); e.setGravity(Gravity.CENTER_HORIZONTAL);
                    e.setPadding(dp(14), dp(26), dp(14), dp(26));
                    ImageView ei = new ImageView(act);
                    ei.setImageResource(R.drawable.ic_cs_empty); ei.setColorFilter(gold); ei.setAlpha(0.7f);
                    LinearLayout.LayoutParams eip = new LinearLayout.LayoutParams(dp(40), dp(40));
                    eip.bottomMargin = dp(10);
                    e.addView(ei, eip);
                    TextView t1 = new TextView(act);
                    t1.setText("لا توجد نتائج مطابقة"); t1.setTextSize(14.5f); t1.setTextColor(muted); t1.setGravity(Gravity.CENTER);
                    e.addView(t1);
                    TextView t2 = new TextView(act);
                    t2.setText("جرّب كلمة أخرى أو جزءًا أقصر منها"); t2.setTextSize(12.5f); t2.setTextColor(muted); t2.setAlpha(0.85f); t2.setGravity(Gravity.CENTER);
                    e.addView(t2);
                    list.addView(e, new LinearLayout.LayoutParams(-1, -2));
                    return;
                }
                int cap = Math.min(csHits.size(), 80);
                boolean prevItem = false;
                for (int i = 0; i < cap; i++) {
                    Object[] x = csHits.get(i);
                    boolean mine = Boolean.TRUE.equals(x[3]);
                    long ts = (Long) x[4];
                    String who = mine ? "أنت" : (otherName == null || otherName.isEmpty() ? "" : otherName);
                    String ini = mine ? (userName != null && !userName.trim().isEmpty() ? userName.trim() : "\u0623") : (who.isEmpty() ? "\u061F" : who);
                    ini = new String(Character.toChars(ini.codePointAt(0)));

                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                    row.setTag(Integer.valueOf(i));
                    View bar = new View(act);
                    row.addView(bar, new LinearLayout.LayoutParams(dp(3), -1));
                    LinearLayout inner = new LinearLayout(act);
                    inner.setOrientation(LinearLayout.HORIZONTAL);
                    inner.setPadding(dp(10), dp(9), dp(10), dp(9));
                    row.addView(inner, new LinearLayout.LayoutParams(0, -2, 1f));

                    TextView av = new TextView(act);
                    av.setText(ini); av.setTextSize(15f); av.setTypeface(null, android.graphics.Typeface.BOLD); av.setTextColor(0xFFFFFFFF); av.setGravity(Gravity.CENTER);
                    av.setBackground(csGoldBg(0, true));
                    LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(dp(36), dp(36));
                    avp.setMarginEnd(dp(10));
                    inner.addView(av, avp);

                    LinearLayout body = new LinearLayout(act);
                    body.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout meta = new LinearLayout(act);
                    meta.setOrientation(LinearLayout.HORIZONTAL); meta.setGravity(Gravity.CENTER_VERTICAL);
                    TextView nm = new TextView(act);
                    nm.setText(who); nm.setTextSize(12f); nm.setTypeface(null, android.graphics.Typeface.BOLD); nm.setTextColor(gold);
                    nm.setSingleLine(true); nm.setEllipsize(TextUtils.TruncateAt.END);
                    meta.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView tm = new TextView(act);
                    tm.setText(csTime(ts)); tm.setTextSize(12f); tm.setTextColor(muted);
                    LinearLayout.LayoutParams tmp = new LinearLayout.LayoutParams(-2, -2);
                    tmp.setMarginStart(dp(8));
                    meta.addView(tm, tmp);
                    LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
                    mp.bottomMargin = dp(2);
                    body.addView(meta, mp);
                    TextView tx = new TextView(act);
                    tx.setText(csSnippet((String) x[1], csTok)); tx.setTextSize(14.5f); tx.setTextColor(text);
                    tx.setLineSpacing(0, 1.25f); tx.setMaxLines(2); tx.setEllipsize(TextUtils.TruncateAt.END);
                    tx.setGravity(Gravity.START);
                    body.addView(tx, new LinearLayout.LayoutParams(-1, -2));
                    inner.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

                    csStyleRow(row, i == csIdx);
                    final int fi = i;
                    row.setOnClickListener(vw -> csSelect(fi));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    if (prevItem) rlp.topMargin = dp(2);
                    list.addView(row, rlp);
                    prevItem = true;
                }
                if (csHits.size() > cap) {
                    TextView more = new TextView(act);
                    more.setText("يتم عرض أول " + csN(cap) + " نتيجة، حدّد البحث أكثر لتضييق النتائج");
                    more.setTextSize(12f); more.setTextColor(muted); more.setGravity(Gravity.CENTER);
                    more.setPadding(dp(12), dp(8), dp(12), dp(8));
                    list.addView(more);
                }
            }

            void searchInChat(String q0) {
                if (csSilent) return;
                csRun(false);
            }

            void csRun(boolean keep) {
                EditText in = et("chatMessageSearchInput");
                View sv = v("chatMessageSearchResults");
                LinearLayout list = (LinearLayout) v("csList");
                if (in == null || sv == null || list == null) return;
                String raw = in.getText().toString(), q = raw.trim();
                vis("csClear", raw.length() > 0);
                csCompact = false; csTheme();
                if (!keep) csIdx = -1;
                list.removeAllViews();
                if (q.isEmpty()) { csHits.clear(); csIdx = -1; sv.setVisibility(View.GONE); csUpdateNav(); return; }
                csTok = csTokens(q);
                csHits.clear();
                for (Object[] x : csItems()) {
                    boolean ok = true;
                    for (String t : csTok) if (!((String) x[2]).contains(t)) { ok = false; break; }
                    if (ok) csHits.add(x);
                }
                if (csIdx >= csHits.size()) csIdx = -1;
                csRenderList();
                sv.setVisibility(View.VISIBLE);
                csFit();
                csUpdateNav();
            }

            void csSelect(final int i) {
                if (i < 0 || i >= csHits.size()) return;
                csIdx = i;
                csSetCompact(true);                       // على الجوال: تختفي القائمة ويبقى الشريط وأسهم التنقل
                hideKb();
                csUpdateNav(); csMarkActive();
                final String id = (String) csHits.get(i)[0];
                uiH.postDelayed(() -> { if (csIdx == i) csJump(id); }, 260);
                uiH.postDelayed(() -> { if (csIdx == i) csJump(id); }, 700);   // بعد استقرار حجم الشاشة وإخفاء الكيبورد
            }

            void csStep(int d) {
                int n = csHits.size();
                if (n == 0) return;
                csSelect(csIdx < 0 ? 0 : Math.max(0, Math.min(n - 1, csIdx + d)));
            }

            void csEnter() {
                if (csIdx < 0 && !csHits.isEmpty()) csSelect(0); else csStep(1);
            }

            /** بحث المستخدمين: كل الواجهة والمنطق في SearchPage (مطابقة لصفحة البحث في الـ HTML). */
            void searchUsers(String q) {
                if (searchPage != null) searchPage.onQuery(q);
            }

            // ====================== ثيم وخلفية المحادثة (buildThemeStrip / setTheme / applyPrefs في الـ HTML) ======================
            /** شريط الثيمات: بطاقات 96dp، مصغّر 132dp بحدّ 3dp (ذهبي للمحدد وبحجم 1.03)، فقاعتان وزخرفة الثيم والرمز الكبير والاسم. */
            /** بطاقة خلفية من الاستوديو: تظهر أول شريط الثيمات (مصغّرة الصورة الحالية أو أيقونة +). */
            void addWallpaperCard(LinearLayout strip) {
                final boolean has = ChatWallpaper.has(act);
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(96), -2);
                cp.setMarginEnd(dp(10));
                card.setLayoutParams(cp);

                FrameLayout ring = new FrameLayout(act);
                ring.setPadding(dp(3), dp(3), dp(3), dp(3));
                GradientDrawable rb = new GradientDrawable();
                rb.setColor(0x00000000);
                rb.setCornerRadius(dp(17));
                rb.setStroke(dp(2), has ? cGold() : 0x00000000);
                ring.setBackground(rb);
                card.addView(ring, new LinearLayout.LayoutParams(-1, dp(138)));

                FrameLayout thumb = new FrameLayout(act);
                GradientDrawable tb = new GradientDrawable();
                tb.setColor(cSf());
                tb.setCornerRadius(dp(13));
                thumb.setBackground(tb);
                thumb.setClipToOutline(true);
                thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View vw, android.graphics.Outline o) { o.setRoundRect(0, 0, vw.getWidth(), vw.getHeight(), dp(13)); }
                });
                ring.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
                ImageView iv = new ImageView(act);
                if (has && ChatWallpaper.bitmap(act) != null) {
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setImageBitmap(ChatWallpaper.bitmap(act));
                    thumb.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                } else {
                    iv.setImageResource(R.drawable.ic_gallery_big);
                    iv.setColorFilter(cGold());
                    FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER);
                    thumb.addView(iv, ip);
                }
                TextView lab = new TextView(act);
                lab.setText(has ? "صورتك" : "من الاستوديو");
                lab.setTextSize(12.5f);
                lab.setGravity(Gravity.CENTER);
                lab.setTextColor(has ? cGold() : cMuted());
                lab.setTypeface(null, android.graphics.Typeface.BOLD);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(6);
                card.addView(lab, lp);

                card.setOnClickListener(x -> {
                    if (has) ChatWallpaper.showOptions(act, dark, () -> pickWallpaper(), () -> { ChatWallpaper.remove(act); applyWallpaperNow(); });
                    else pickWallpaper();
                });
                strip.addView(card, 0);
            }

            void pickWallpaper() {
                pendingImageCallback = uri -> {
                    toast("جارٍ تجهيز الصورة...");
                    ChatWallpaper.saveFromUri(act, uri, ok -> {
                        if (ok) { toast("تم تعيين خلفية المحادثة"); applyWallpaperNow(); }
                        else toast("تعذّر تجهيز الصورة");
                    });
                };
                GalleryActivity.pick(act, REQ_PICK_IMAGE, false);
            }

            /** يعيد رسم المعاينة وشريط الثيمات والمحادثة وأشرطة النظام بعد تغيير الخلفية. */
            void applyWallpaperNow() {
                try { if (chatPreview != null) chatPreview.apply(chatTheme, dark, fontSp, radius); } catch (Throwable ignored) { }
                try { buildThemeStrip(); } catch (Throwable ignored) { }
                try { style(v("chatView")); } catch (Throwable ignored) { }
                try { syncBars(); } catch (Throwable ignored) { }
            }

            void buildThemeStrip() {
                LinearLayout s = (LinearLayout) v("themeStrip");
                if (s == null) return;
                s.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                if (s.getParent() instanceof View) ((View) s.getParent()).setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                s.removeAllViews();
                s.setPadding(dp(4), dp(4), dp(4), dp(12));
                s.setClipChildren(false); s.setClipToPadding(false);
                addWallpaperCard(s);   // أول بطاقة: خلفية من الاستوديو
                for (final ChatThemes.Spec spc : ChatThemes.ALL) {
                    final ChatThemes.Pal p = spc.pal(dark);
                    boolean sel = spc.id.equals(chatTheme);
                    LinearLayout card = new LinearLayout(act);
                    card.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(96), -2);
                    cp.setMarginEnd(dp(10));
                    card.setLayoutParams(cp);

                    // حلقة الاختيار: إطار ذهبي بزوايا ناعمة حول البطاقة مع فاصل 3dp، دون تكبير يقصّ الحواف
                    FrameLayout ring = new FrameLayout(act);
                    ring.setPadding(dp(3), dp(3), dp(3), dp(3));
                    GradientDrawable rb = new GradientDrawable();
                    rb.setColor(0x00000000);
                    rb.setCornerRadius(dp(17));
                    rb.setStroke(dp(2), sel ? cGold() : 0x00000000);
                    ring.setBackground(rb);
                    card.addView(ring, new LinearLayout.LayoutParams(-1, dp(138)));

                    FrameLayout thumb = new FrameLayout(act);
                    GradientDrawable tb = new GradientDrawable();
                    tb.setColor(p.chatBg);
                    tb.setCornerRadius(dp(13));
                    thumb.setBackground(tb);
                    thumb.setClipToOutline(true);
                    thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                        @Override public void getOutline(View vw, android.graphics.Outline o) { o.setRoundRect(0, 0, vw.getWidth(), vw.getHeight(), dp(13)); }
                    });
                    ring.addView(thumb, new FrameLayout.LayoutParams(-1, -1));

                    ChatPattern pat = new ChatPattern(act).grid(3, 34f, 15f, 24)
                            .style(spc.symbols, p.pattern, Math.min(0.4f, p.patternOp * 2.4f));
                    thumb.addView(pat, new FrameLayout.LayoutParams(-1, -1));

                    float inner = 96f - 6f;   // عرض صندوق الحشوة داخل الحدّ
                    float[] r12 = {dp(12), dp(12), dp(12), dp(12), dp(12), dp(12), dp(12), dp(12)};
                    View thMine = new View(act);
                    thMine.setBackground(ChatThemes.bubble(p, true, r12, 0f));
                    FrameLayout.LayoutParams lm = new FrameLayout.LayoutParams(dp(inner * 0.72f), dp(22), Gravity.TOP | Gravity.LEFT);
                    lm.leftMargin = dp(inner * 0.16f); lm.topMargin = dp(16);
                    thumb.addView(thMine, lm);
                    View thOther = new View(act);
                    thOther.setBackground(ChatThemes.bubble(p, false, r12, 0f));
                    FrameLayout.LayoutParams lo = new FrameLayout.LayoutParams(dp(inner * 0.62f), dp(22), Gravity.TOP | Gravity.LEFT);
                    lo.leftMargin = dp(inner * 0.12f); lo.topMargin = dp(48);
                    thumb.addView(thOther, lo);
                    ChatPattern.Glyph hero = new ChatPattern.Glyph(act).set(spc.hero, p.pattern);
                    FrameLayout.LayoutParams lh = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    lh.bottomMargin = dp(8);
                    thumb.addView(hero, lh);

                    TextView nm = new TextView(act);
                    nm.setText(spc.name);
                    nm.setTextSize(12);
                    nm.setGravity(Gravity.CENTER);
                    nm.setTextColor(sel ? cGold() : cMuted());
                    nm.setTypeface(null, sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                    LinearLayout.LayoutParams ln = new LinearLayout.LayoutParams(-1, -2);
                    ln.topMargin = dp(6);
                    card.addView(nm, ln);

                    final String id = spc.id;
                    card.setOnClickListener(x -> setChatTheme(id));
                    s.addView(card);
                }
            }

            void setChatTheme(String id) {
                if (!ChatThemes.has(id)) return;
                chatTheme = id;
                saveChatPrefs();
                syncChatTheme();
                if (chatPreview != null) chatPreview.apply(chatTheme, dark, fontSp, radius);
                try { buildThemeStrip(); } catch (Throwable ignored) { }
                style(v("chatView"));
                try { syncBars(); } catch (Throwable ignored) { }
                try { recolorWave(); } catch (Throwable ignored) { }   // موجة التسجيل بلون الثيم الجديد فوراً
                try { if (blkBanner != null) applyChatBlockUi(); } catch (Throwable ignored) { }   // لافتة الحظر تتبع الثيم فوراً
                try { renderPinnedBar(); } catch (Throwable ignored) { }   // شريط التثبيت يتبع الثيم فوراً
                try { if (vpBar != null && vpShown && vpMode.length() > 0) vpStyle(vpMode); } catch (Throwable ignored) { }   // الشريط الصوتي داخل المحادثة يتبع ثيم المحادثة فوراً
            }

            void saveChatPrefs() {
                sp.edit().putString("chatTheme", chatTheme).putInt("font", fontSp).putInt("radius", radius).apply();
                syncPrefsToCloud();
            }

            /** users/{uid}.chatPrefs = {theme, font, radius} بعد 800ms من آخر تغيير (syncPrefsToCloud في الـ HTML) */
            void syncPrefsToCloud() {
                if (prefsSyncRun != null) uiH.removeCallbacks(prefsSyncRun);
                prefsSyncRun = () -> {
                    if (db == null || myUid == null || myUid.isEmpty()) return;
                    Map<String, Object> cp = new HashMap<>();
                    cp.put("theme", chatTheme); cp.put("font", fontSp); cp.put("radius", radius);
                    Map<String, Object> m = new HashMap<>();
                    m.put("chatPrefs", cp);
                    try { db.collection("users").document(myUid).set(m, com.google.firebase.firestore.SetOptions.merge()); } catch (Throwable ignored) { }
                };
                uiH.postDelayed(prefsSyncRun, 800);
            }

            /** عند أول تحميل لوثيقة المستخدم: تُعتمد chatPrefs السحابية (syncPrefsFromUser في الـ HTML) */
            void syncPrefsFromUser(com.google.firebase.firestore.DocumentSnapshot doc) {
                if (prefsFromCloudDone || doc == null) return;
                prefsFromCloudDone = true;
                Object o = doc.get("chatPrefs");
                if (!(o instanceof Map)) { syncPrefsToCloud(); return; }
                Map<?, ?> c = (Map<?, ?>) o;
                Object th = c.get("theme");
                if (th instanceof String && ChatThemes.has((String) th)) chatTheme = (String) th;
                Object f = c.get("font");
                if (f instanceof Number) { int n = ((Number) f).intValue(); if (n >= ChatThemes.FONT_MIN && n <= ChatThemes.FONT_MAX) fontSp = n; }
                Object r = c.get("radius");
                if (r instanceof Number) { int n = ((Number) r).intValue(); if (n >= ChatThemes.RADIUS_MIN && n <= ChatThemes.RADIUS_MAX) radius = n; }
                sp.edit().putString("chatTheme", chatTheme).putInt("font", fontSp).putInt("radius", radius).apply();
                SeekBar fr0 = (SeekBar) v("fontRange"), rr0 = (SeekBar) v("radiusRange");
                if (fr0 != null) fr0.setProgress(fontSp - ChatThemes.FONT_MIN);
                if (rr0 != null) rr0.setProgress(radius - ChatThemes.RADIUS_MIN);
                TextView fv0 = tv("fontVal"), rv0 = tv("radiusVal");
                if (fv0 != null) fv0.setText("" + fontSp);
                if (rv0 != null) rv0.setText("" + radius);
                applyTheme();
                applyBubbles();
            }

            void setMsgTextSize(View x) {
                Object t = x.getTag();
                if (x instanceof TextView && t instanceof String && (t.equals("mtM") || t.equals("mtO"))) ((TextView) x).setTextSize(fontSp);
                if (x instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) x;
                    for (int i = 0; i < g.getChildCount(); i++) setMsgTextSize(g.getChildAt(i));
                }
            }

            /** applyPrefs: حجم الخط وانحناء الفقاعات على المعاينة وعلى رسائل المحادثة المفتوحة */
            void applyBubbles() {
                dropSessions();
                LinearLayout a = (LinearLayout) v("messagesArea");
                if (a != null) {
                    for (int i = 0; i < a.getChildCount(); i++) {
                        View c = a.getChildAt(i);
                        if (c instanceof TextView) ((TextView) c).setTextSize(fontSp);
                    }
                    setMsgTextSize(a);
                }
                if (chatPreview != null) chatPreview.apply(chatTheme, dark, fontSp, radius);
                style(a);
            }

            void setSeg(String id, boolean hidden) {
                setOn(v(id + "_show"), !hidden, "goldo");
                setOn(v(id + "_hide"), hidden, "goldo");
            }
            // ============ صفحة الإشعارات: حالة إذن الهاتف + فتح إعدادات النظام ============
            boolean notifFocusHooked = false;

            // ============ الجلسات: الأجهزة التي يعمل عليها الحساب (حد أقصى Sessions.MAX) ============
            com.google.firebase.firestore.ListenerRegistration sessWatch = null;
            String sessEndedMsg = null;

            /** يسجّل هذا الجهاز ويراقب جلسته: إن أُنهيت من جهاز آخر أو بسبب الحد يخرج الحساب من هذا الجهاز. */
            void startSessions() {
                if (myUid == null || myUid.isEmpty()) return;
                Sessions.register(act, myUid, ok -> {
                    if (!ok || loggedOut) return;
                    try { if (sessWatch != null) sessWatch.remove(); } catch (Throwable ignored) { }
                    sessWatch = Sessions.watchSelf(act, myUid, () -> {
                        if (loggedOut) return;
                        sessEndedMsg = "تم إنهاء هذه الجلسة من جهاز آخر";
                        logout();
                    });
                });
            }

            TextView sessText(String t, float sp, int color, boolean bold) {
                TextView x = new TextView(act);
                x.setText(t); x.setTextSize(sp); x.setTextColor(color);
                if (bold) x.setTypeface(null, android.graphics.Typeface.BOLD);
                return x;
            }

            /** يبني قائمة الأجهزة في صفحة الجلسات. */
            // ================= لوحة المطور =================
            /** المخوّلون بلوحة المطور: حسابان محدّدان بالإيميل فقط (hamodeygame45@gmail.com ، anldheb429@gmail.com) لا بالمعرّف ولا اليوزر. */
            boolean isDeveloper() {
                // إيميل حساب تسجيل الدخول الفعلي فقط؛ userEmail لا يُعتمد لأن له قيمة افتراضية عند خلوّه
                try { return mAuth != null && mAuth.getCurrentUser() != null && DevAccess.isDevEmail(mAuth.getCurrentUser().getEmail()); } catch (Throwable e) { return false; }
            }

            void syncDevVisibility() { try { vis("devSection", isDeveloper()); } catch (Throwable ignored) { } }

            TextView devRow(LinearLayout card, String label, final String value, boolean copy) {
                LinearLayout r = new LinearLayout(act);
                r.setOrientation(LinearLayout.VERTICAL);
                r.setPadding(dp(16), dp(12), dp(16), dp(12));
                TextView l = sessText(label, 12f, cMuted(), true);
                r.addView(l, new LinearLayout.LayoutParams(-2, -2));
                TextView vv = sessText(value == null || value.isEmpty() ? "—" : value, 14.5f, cText(), false);
                vv.setTextIsSelectable(false);
                LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
                vl.topMargin = dp(3);
                r.addView(vv, vl);
                if (copy && value != null && !value.isEmpty()) {
                    r.setOnClickListener(x -> {
                        try { ((ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("dev", value)); toast("تم النسخ"); } catch (Throwable ignored) { }
                    });
                }
                if (card.getChildCount() > 0) {
                    View ln = new View(act);
                    ln.setBackgroundColor(cBorder());
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
                    lp.setMargins(dp(14), 0, dp(14), 0);
                    card.addView(ln, lp);
                }
                card.addView(r, new LinearLayout.LayoutParams(-1, -2));
                return vv;
            }

            TextView devBtn(String label, boolean danger, View.OnClickListener l) {
                TextView b = dlgBtn(label, danger ? cRed() : cGold(), 0xFFFFFFFF, 0);
                if (!danger) b.setBackground(goldShape(14));
                b.setOnClickListener(l);
                return b;
            }

            // ---- إحصائيات المستخدمين (aggregate count: لا تُحمَّل المستندات)
            void loadDevStats(final TextView total, final TextView now, final TextView week) {
                final long t = System.currentTimeMillis();
                final String fail = "تعذّر الجلب";
                db.collection("users").count().get(com.google.firebase.firestore.AggregateSource.SERVER)
                    .addOnSuccessListener(r -> total.setText(String.valueOf(r.getCount())))
                    .addOnFailureListener(e -> total.setText(fail));
                db.collection("users").whereGreaterThan("lastSeen", t - 7L * 24 * 3600 * 1000).count().get(com.google.firebase.firestore.AggregateSource.SERVER)
                    .addOnSuccessListener(r -> week.setText(String.valueOf(r.getCount())))
                    .addOnFailureListener(e -> week.setText(fail));
                // «الآن» = متصل (online) ونبضته أحدث من 45 ثانية (نفس تعريف «متصل الآن» في المحادثة)
                db.collection("users").whereGreaterThan("lastSeen", t - 45000L).get()
                    .addOnSuccessListener(qs -> { int n = 0; for (DocumentSnapshot d : qs.getDocuments()) if (Boolean.TRUE.equals(d.getBoolean("online"))) n++; now.setText(String.valueOf(n)); })
                    .addOnFailureListener(e -> now.setText(fail));
            }

            // ---- الإذاعة
            LinearLayout devBcLog;
            ListenerRegistration devBcReg;

            void sendBroadcast(String text, final EditText field) {
                if (!isDeveloper()) return;
                Map<String, Object> m = new HashMap<>();
                m.put("text", text);
                m.put("ts", System.currentTimeMillis());
                m.put("senderUid", myUid);
                m.put("senderName", userUsername.isEmpty() ? userName : "@" + userUsername);
                db.collection("broadcasts").add(m)
                    .addOnSuccessListener(r -> { field.setText(""); toast("تم إرسال الإذاعة"); try { PushClient.pingBroadcast(r.getId()); } catch (Throwable ignored) { } })
                    .addOnFailureListener(e -> toast("تعذر إرسال الإذاعة: تحقق من قواعد Firestore"));
            }

            void stopBroadcastLog() { if (devBcReg != null) { devBcReg.remove(); devBcReg = null; } }

            void listenBroadcastLog() {
                stopBroadcastLog();
                final LinearLayout log = devBcLog;
                if (log == null) return;
                log.addView(sessText("جارٍ التحميل…", 13f, cMuted(), false));
                devBcReg = db.collection("broadcasts").orderBy("ts", Query.Direction.DESCENDING).limit(30).addSnapshotListener((qs, e) -> {
                    if (log != devBcLog) return;
                    log.removeAllViews();
                    if (e != null || qs == null) { log.addView(sessText("تعذّر تحميل السجل، تحقق من قواعد Firestore", 13.5f, cRed(), true)); return; }
                    if (qs.isEmpty()) { log.addView(sessText("لا توجد إذاعات بعد", 13.5f, cMuted(), false)); return; }
                    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy/MM/dd  hh:mm a", java.util.Locale.US);
                    for (final DocumentSnapshot d : qs.getDocuments()) {
                        Long ts = d.getLong("ts");
                        String who = d.getString("senderName");
                        LinearLayout card = new LinearLayout(act);
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setBackground(shape(cSf(), 16, cBorder()));
                        card.setPadding(dp(14), dp(12), dp(14), dp(12));
                        TextView body = sessText(d.getString("text") == null ? "" : d.getString("text"), 14.5f, cText(), false);
                        body.setLineSpacing(0, 1.25f);
                        card.addView(body, new LinearLayout.LayoutParams(-1, -2));
                        TextView meta = sessText((ts == null ? "" : f.format(new java.util.Date(ts))) + (who == null || who.isEmpty() ? "" : "  •  " + who), 11.5f, cMuted(), false);
                        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2); mp.topMargin = dp(8);
                        card.addView(meta, mp);
                        card.setOnLongClickListener(x -> {
                            confirm("حذف من السجل", "تُحذف هذه الإذاعة من السجل. الإشعارات التي وصلت لا تُسحب.", "حذف", () -> d.getReference().delete().addOnFailureListener(er -> toast("تعذر الحذف")));
                            return true;
                        });
                        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2); cl.bottomMargin = dp(10);
                        log.addView(card, cl);
                    }
                    TextView hint = sessText("اضغط مطولاً على إذاعة لحذفها من السجل", 11.5f, cMuted(), false);
                    log.addView(hint);
                });
            }

            void buildDevPanel() {
                final LinearLayout box = (LinearLayout) v("devList");
                if (box == null) return;
                box.removeAllViews();
                if (!isDeveloper()) { box.addView(sessText("غير مصرّح", 14f, cRed(), true)); return; }
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
                cp.bottomMargin = dp(14);

                // ---- إحصائيات المستخدمين
                TextView ts0 = sessText("إحصائيات المستخدمين", 12.5f, cGold(), true);
                LinearLayout.LayoutParams ts0p = new LinearLayout.LayoutParams(-2, -2); ts0p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(ts0, ts0p);
                LinearLayout st = new LinearLayout(act);
                st.setOrientation(LinearLayout.VERTICAL);
                st.setBackground(shape(cSf(), 18, cBorder()));
                final TextView stTotal = devRow(st, "عدد المستخدمين", "…", false);
                final TextView stNow = devRow(st, "النشطون الآن", "…", false);
                final TextView stWeek = devRow(st, "نشطوا آخر أسبوع", "…", false);
                box.addView(st, cp);
                loadDevStats(stTotal, stNow, stWeek);
                LinearLayout.LayoutParams rbp = new LinearLayout.LayoutParams(-1, dp(46)); rbp.bottomMargin = dp(18);
                box.addView(devBtn("تحديث الإحصائيات", false, x -> { stTotal.setText("…"); stNow.setText("…"); stWeek.setText("…"); loadDevStats(stTotal, stNow, stWeek); }), rbp);

                // ---- الإذاعة: رسالة عامة لكل المستخدمين + السجل
                TextView tb0 = sessText("إرسال رسالة عامة (إذاعة)", 12.5f, cGold(), true);
                LinearLayout.LayoutParams tb0p = new LinearLayout.LayoutParams(-2, -2); tb0p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(tb0, tb0p);
                final EditText bcIn = new EditText(act);
                bcIn.setHint("اكتب نص الإذاعة…");
                bcIn.setHintTextColor(cMuted());
                bcIn.setTextColor(cText());
                bcIn.setTextSize(15);
                bcIn.setMinLines(3); bcIn.setMaxLines(8);
                bcIn.setGravity(Gravity.TOP | Gravity.START);
                bcIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                bcIn.setBackground(shape(dark ? 0xFF0F1923 : 0xFFF4F7FB, 14, cBorder()));
                bcIn.setPadding(dp(14), dp(12), dp(14), dp(12));
                LinearLayout.LayoutParams bil = new LinearLayout.LayoutParams(-1, -2); bil.bottomMargin = dp(10);
                box.addView(bcIn, bil);
                LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(-1, dp(46)); sbp.bottomMargin = dp(16);
                box.addView(devBtn("إرسال للجميع", false, x -> {
                    final String txt = bcIn.getText().toString().trim();
                    if (txt.isEmpty()) { toast("اكتب نص الإذاعة أولاً"); return; }
                    confirm("إرسال إذاعة", "ستصل هذه الرسالة إلى جميع المستخدمين كإشعار. تأكيد الإرسال؟", "إرسال", () -> sendBroadcast(txt, bcIn));
                }), sbp);
                TextView tl0 = sessText("سجل الإذاعات", 12.5f, cGold(), true);
                LinearLayout.LayoutParams tl0p = new LinearLayout.LayoutParams(-2, -2); tl0p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(tl0, tl0p);
                devBcLog = new LinearLayout(act);
                devBcLog.setOrientation(LinearLayout.VERTICAL);
                box.addView(devBcLog, new LinearLayout.LayoutParams(-1, -2));
                ((LinearLayout.LayoutParams) devBcLog.getLayoutParams()).bottomMargin = dp(18);
                listenBroadcastLog();

                // ---- الحظر: IP وإيميل (يفتح شاشة إدارة الحظر)
                TextView tbn = sessText("الحظر", 12.5f, cGold(), true);
                LinearLayout.LayoutParams tbnp = new LinearLayout.LayoutParams(-2, -2); tbnp.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(tbn, tbnp);
                LinearLayout.LayoutParams bnp = new LinearLayout.LayoutParams(-1, dp(46)); bnp.bottomMargin = dp(18);
                box.addView(devBtn("إدارة الحظر (IP والإيميل)", false, x -> act.startActivity(new Intent(act, BanAdminActivity.class))), bnp);

                TextView t1 = sessText("الحساب", 12.5f, cGold(), true);
                LinearLayout.LayoutParams t1p = new LinearLayout.LayoutParams(-2, -2); t1p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(t1, t1p);
                LinearLayout acc = new LinearLayout(act);
                acc.setOrientation(LinearLayout.VERTICAL);
                acc.setBackground(shape(cSf(), 18, cBorder()));
                devRow(acc, "الاسم", userName, false);
                devRow(acc, "اسم المستخدم", userUsername.isEmpty() ? "" : "@" + userUsername, true);
                devRow(acc, "UID (اضغط للنسخ)", myUid, true);
                devRow(acc, "الإيميل", userEmail, true);
                box.addView(acc, cp);

                TextView t2 = sessText("التطبيق والجهاز", 12.5f, cGold(), true);
                LinearLayout.LayoutParams t2p = new LinearLayout.LayoutParams(-2, -2); t2p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(t2, t2p);
                LinearLayout app = new LinearLayout(act);
                app.setOrientation(LinearLayout.VERTICAL);
                app.setBackground(shape(cSf(), 18, cBorder()));
                String ver = "";
                try { android.content.pm.PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0); ver = pi.versionName + " (" + (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode) + ")"; } catch (Throwable ignored) { }
                devRow(app, "إصدار التطبيق", ver, false);
                devRow(app, "الجهاز", Build.MANUFACTURER + " " + Build.MODEL, false);
                devRow(app, "أندرويد", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")", false);
                box.addView(app, cp);

                TextView t3 = sessText("أدوات", 12.5f, cGold(), true);
                LinearLayout.LayoutParams t3p = new LinearLayout.LayoutParams(-2, -2); t3p.setMargins(dp(6), 0, dp(6), dp(8));
                box.addView(t3, t3p);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(46)); bp.bottomMargin = dp(10);
                box.addView(devBtn("نسخ معلومات التشخيص", false, x -> {
                    StringBuilder sb = new StringBuilder();
                    sb.append("user=@").append(userUsername).append("\nuid=").append(myUid)
                      .append("\ndevice=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                      .append("\nandroid=").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")");
                    try { ((ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("diag", sb.toString())); toast("تم نسخ معلومات التشخيص"); } catch (Throwable ignored) { }
                }), bp);
                box.addView(devBtn("مسح الخزن المحلي للمحادثات", true, x -> confirm("مسح الخزن المحلي", "تُحذف نسخة الرسائل المخزّنة على هذا الجهاز فقط وتُنزَّل من جديد عند فتح كل محادثة. لا يتأثر شيء على السيرفر.", "مسح", () -> {
                    try { LocalDb.clearAll(); dropSessions(); toast("تم مسح الخزن المحلي"); } catch (Throwable t) { toast("تعذر المسح"); }
                })), bp);
            }

            void loadSessions() {
                final LinearLayout box = (LinearLayout) v("sessionsList");
                if (box == null) return;
                box.removeAllViews();
                box.addView(sessText("جارٍ التحميل…", 13f, cMuted(), false));
                Sessions.list(act, myUid, rows -> {
                    if (!"sessionsView".equals(curPage) && box.getChildCount() == 0) return;
                    box.removeAllViews();
                    TextView info = sessText("يمكن أن يعمل حسابك على " + Sessions.MAX + " أجهزة كحدّ أقصى في الوقت نفسه. الجهاز الرئيسي هو الجلسة الأقدم، وهو وحده يستطيع إنهاء الجلسات الأخرى. عند الدخول من جهاز جديد والحدّ ممتلئ تُنهى الجلسة الأقل نشاطاً (عدا الرئيسي) تلقائياً.", 12.5f, cMuted(), true);
                    info.setLineSpacing(0, 1.25f);
                    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
                    ip.setMargins(dp(6), 0, dp(6), dp(14));
                    box.addView(info, ip);
                    if (rows == null) { box.addView(sessText("تعذّر تحميل الجلسات، تحقق من الاتصال وقواعد Firestore", 13.5f, cRed(), true)); return; }
                    TextView cnt = sessText("الأجهزة النشطة: " + rows.size() + " / " + Sessions.MAX, 12.5f, cGold(), true);
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                    cp.setMargins(dp(6), 0, dp(6), dp(8));
                    box.addView(cnt, cp);
                    boolean adm0 = false;
                    for (Sessions.Row r0 : rows) if (r0.current && r0.admin) adm0 = true;
                    final boolean iAmAdmin = adm0;
                    if (!iAmAdmin && rows.size() > 1) {
                        TextView note = sessText("الجهاز الرئيسي (الأقدم) وحده يستطيع إنهاء الجلسات الأخرى.", 12.5f, cMuted(), true);
                        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
                        np.setMargins(dp(6), 0, dp(6), dp(10));
                        box.addView(note, np);
                    }
                    int others = 0;
                    for (final Sessions.Row r : rows) {
                        LinearLayout card = new LinearLayout(act);
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setPadding(dp(16), dp(14), dp(16), dp(14));
                        card.setBackground(shape(cSf(), 20, cBorder()));
                        LinearLayout top = new LinearLayout(act);
                        top.setOrientation(LinearLayout.HORIZONTAL);
                        top.setGravity(Gravity.CENTER_VERTICAL);
                        TextView nm = sessText(r.name, 15.5f, cText(), true);
                        top.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
                        if (r.current) {
                            TextView b = sessText(r.admin ? "هذا الجهاز · الرئيسي" : "هذا الجهاز", 11.5f, cGold(), true);
                            b.setBackground(shape(androidx_blend(cSf(), cGold(), dark ? 0.16f : 0.14f), 12, 0));
                            b.setPadding(dp(10), dp(3), dp(10), dp(3));
                            top.addView(b);
                        }
                        card.addView(top);
                        TextView sub = sessText((r.platform.isEmpty() ? "" : r.platform + " · ") + Sessions.ago(r.lastActive), 12.5f, cMuted(), false);
                        LinearLayout.LayoutParams sp0 = new LinearLayout.LayoutParams(-2, -2);
                        sp0.topMargin = dp(4);
                        card.addView(sub, sp0);
                        if (r.admin && !r.current) {
                            TextView b2 = sessText("الجهاز الرئيسي", 11.5f, cGold(), true);
                            b2.setBackground(shape(androidx_blend(cSf(), cGold(), dark ? 0.16f : 0.14f), 12, 0));
                            b2.setPadding(dp(10), dp(3), dp(10), dp(3));
                            top.addView(b2);
                        }
                        if (!r.current && iAmAdmin) {
                            others++;
                            TextView end = sessText("إنهاء الجلسة", 13f, cRed(), true);
                            end.setGravity(Gravity.CENTER);
                            end.setBackground(shape(0, 14, cRed()));
                            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, dp(40));
                            ep.topMargin = dp(12);
                            end.setOnClickListener(x -> confirm("إنهاء الجلسة", "سيُسجَّل خروج «" + r.name + "» من حسابك.", "إنهاء", () ->
                                    Sessions.end(myUid, r.id, ok -> { toast(ok ? "تم إنهاء الجلسة" : "تعذّر إنهاء الجلسة"); loadSessions(); })));
                            card.addView(end, ep);
                        }
                        LinearLayout.LayoutParams cardP = new LinearLayout.LayoutParams(-1, -2);
                        cardP.bottomMargin = dp(10);
                        box.addView(card, cardP);
                    }
                    if (others > 0) {
                        TextView all = sessText("إنهاء جميع الجلسات الأخرى", 14f, 0xFFFFFFFF, true);
                        all.setGravity(Gravity.CENTER);
                        all.setBackground(shape(cRed(), 16, 0));
                        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(46));
                        ap.topMargin = dp(8);
                        all.setOnClickListener(x -> confirm("إنهاء الجلسات الأخرى", "سيُسجَّل خروج كل الأجهزة الأخرى ويبقى هذا الجهاز فقط.", "إنهاء الكل", () ->
                                Sessions.endOthers(act, myUid, ok -> { toast(ok ? "تم إنهاء الجلسات الأخرى" : "تعذّر إنهاء الجلسات"); loadSessions(); })));
                        box.addView(all, ap);
                    }
                });
            }

            /** شريحة الحالة أعلى صفحة الإشعارات: خضراء إن كانت إشعارات التطبيق مسموحة في الهاتف، وحمراء إن كانت معطّلة. */
            void refreshNotifStatus() {
                try {
                    TextView st = tv("notifSysStatus");
                    if (st == null) return;
                    boolean on = androidx.core.app.NotificationManagerCompat.from(act).areNotificationsEnabled();
                    st.setText(on ? "إشعارات الهاتف مفعّلة" : "إشعارات الهاتف معطّلة — اضغط «إعدادات الهاتف»");
                    st.setTag(on ? "card green" : "card red");
                    style(st);
                    if (!notifFocusHooked) {   // العودة من إعدادات النظام تحدّث الحالة فوراً
                        View pg = v("notificationSettingsView");
                        if (pg != null) {
                            notifFocusHooked = true;
                            pg.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
                                if (hasFocus && "notificationSettingsView".equals(curPage)) refreshNotifStatus();
                            });
                        }
                    }
                } catch (Throwable ignored) { }
            }

            /** يفتح إعدادات قناة «التشغيل في الخلفية» ليعطّلها المستخدم فيختفي الإشعار الدائم والخدمة تبقى تعمل. */
            void openServiceChannelSettings() {
                try {
                    if (Build.VERSION.SDK_INT >= 26) {
                        act.startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.getPackageName())
                                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, Notifier.SERVICE_CHANNEL));
                        return;
                    }
                } catch (Throwable ignored) { }
                openSysNotifSettings();
            }

            /** يفتح صفحة إشعارات التطبيق في إعدادات النظام (أو تفاصيل التطبيق إن لم تتوفر). */
            void openSysNotifSettings() {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.getPackageName());
                    act.startActivity(i);
                } catch (Throwable t) {
                    try {
                        act.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + act.getPackageName())));
                    } catch (Throwable ignored) { }
                }
            }

            void setOnOff(String id, boolean on) {
                setOn(v(id + "OnBtn"), on, "goldo");
                setOn(v(id + "OffBtn"), !on, "goldo");
            }
            void confirm(String title, String msg, final Runnable ok) { confirm(title, msg, "تأكيد", ok); }
            /** نافذة التأكيد بنفس بطاقة باقي النوافذ (cardDialog) بدل نافذة النظام. */
            void confirm(String title, String msg, String okText, final Runnable ok) {
                cardDialog(title, android.text.TextUtils.htmlEncode(msg), null, okText, true, ok);
            }
            void logout() {
                loggedOut = true;   // قبل أي شيء: لا تُعتبر الرسائل مقروءة بعد الخروج
                try { if (messagesListener != null) { messagesListener.remove(); messagesListener = null; } } catch (Throwable ignored) { }
                avatarsClear();
                dropSessions();
                try { LocalDb.clearAll(); } catch (Throwable ignored) { }
                vpStop();   // تسجيل الخروج يوقف الصوتية (if(cur&&!currentUser) stop() في الـ HTML)
                try { for (ListenerRegistration ur : unreadRegs.values()) ur.remove(); unreadRegs.clear(); unreadByUid.clear(); verifiedByUid.clear(); devByUid.clear(); lastSeenByUid.clear(); } catch (Throwable ignored) { }
                try { Notifier.unregister(act, myUid); Notifier.setOpenChat(""); } catch (Throwable ignored) { }   // لا إشعارات للحساب بعد الخروج
                try { if (sessWatch != null) { sessWatch.remove(); sessWatch = null; } } catch (Throwable ignored) { }
                try { Sessions.removeSelf(act, myUid); } catch (Throwable ignored) { }   // جلسة هذا الجهاز تُحذف عند الخروج
                Tk.chatPal = null;
                AppSettings.setActiveUid("guest");

                mAuth.signOut();
                sp.edit().putBoolean("logged", false).apply();
                Intent out = new Intent(act, Main2Activity.class);
                if (sessEndedMsg != null) out.putExtra("bb_toast", sessEndedMsg);
                startActivity(out);
                act.finish();
            }
            void input(String title, String hint, final String key, final String okMsg) {
                dlgHintNext = hint;   // نفس بطاقة باقي النوافذ (cardDialog) بدل نافذة النظام
                dlgEmailNext = "email".equals(key);
                cardDialog(title, null, "", "حفظ", false, () -> {
                    String s = dlgValue == null ? "" : dlgValue.trim();
                    if (s.length() > 0) {
                        Map<String, Object> upd = new HashMap<>();
                        upd.put(key, s);
                        db.collection("users").document(myUid).update(upd)
                            .addOnSuccessListener(a -> { loadMyProfile(); toast(okMsg); })
                            .addOnFailureListener(er -> toast("فشل: " + er.getMessage()));
                    }
                });
            }

            /** القائمة الصغيرة فوق زر الوسائط (#bbMediaMenu في الـ HTML): شريط أفقي بزرّين (المعرض، الملفات) 46×39، حشوة 4، انحناء 16، يظهر بحركة نمو من أسفله. */
            void showMediaMenu(final View anchor) {
                if (anchor == null) return;
                final boolean th = Tk.chatPal != null;
                final int baseC = th ? Tk.chatPal.other : (dark ? 0xFF1C2836 : Tk.BAB_CAPSULE);          // خلفية شريط الكتابة (أقرب خلفية معتمة للحقل)
                final int inpC = th ? Tk.composerInner(dark) : (dark ? 0x1A7F8CA0 : Tk.composerInner(false));          // لون حقل الكتابة فوقها
                final int ink = th ? Tk.crMuted(cMuted()) : cMuted();                                 // لون أيقونة زر الوسائط
                final int pad = dp(14);                                                                // هامش النافذة لظهور الظل
                final int barW = dp(106), barH = dp(49);

                final FrameLayout rootF = new FrameLayout(act);
                rootF.setClipChildren(false); rootF.setClipToPadding(false);
                rootF.setPadding(pad, pad, pad, pad);
                final LinearLayout bar = new LinearLayout(act);
                bar.setOrientation(LinearLayout.HORIZONTAL);
                bar.setGravity(Gravity.CENTER_VERTICAL);
                bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);   // المعرض أولاً من اليمين ثم الملفات (كصفحة RTL)
                bar.setPadding(dp(5), dp(5), dp(5), dp(5));
                GradientDrawable g1 = new GradientDrawable(); g1.setColor(baseC); g1.setCornerRadius(dp(16));
                GradientDrawable g2 = new GradientDrawable(); g2.setColor(inpC); g2.setCornerRadius(dp(16));
                bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{g1, g2}));
                // ظل مطابق لظل زر «إلغاء» في نافذة حذف القصة: elevation = 4dp
                bar.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View vw, android.graphics.Outline o) { o.setRoundRect(0, 0, vw.getWidth(), vw.getHeight(), dp(16)); }
                });
                bar.setElevation(dp(4));
                rootF.addView(bar, new FrameLayout.LayoutParams(barW, barH));

                final PopupWindow pw = new PopupWindow(rootF, barW + pad * 2, barH + pad * 2, true);
                pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                pw.setElevation(0f);   // لا ظل إضافي من النافذة نفسها
                pw.setOutsideTouchable(true);
                pw.setAnimationStyle(0);

                final Runnable[] acts = new Runnable[2];
                acts[0] = () -> pickImage();
                acts[1] = () -> pickFile();
                int[] icons = {R.drawable.ic_attach_gallery, R.drawable.ic_attach_folder};
                String[] labels = {"المعرض", "الملفات"};
                for (int i = 0; i < 2; i++) {
                    final int k = i;
                    ImageView b = new ImageView(act);
                    b.setImageResource(icons[i]);
                    b.setColorFilter(ink, android.graphics.PorterDuff.Mode.SRC_IN);
                    b.setScaleType(ImageView.ScaleType.CENTER);
                    b.setContentDescription(labels[i]);
                    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(46), dp(39));
                    if (i == 1) bl.setMarginEnd(0);
                    if (i == 0) bl.setMarginEnd(dp(4));
                    bar.addView(b, bl);
                    BabylonFx.press(b, 0.92f);
                    b.setOnClickListener(vv -> {
                        bar.animate().alpha(0f).translationZ(-dp(4)).setDuration(120).withEndAction(() -> { try { pw.dismiss(); } catch (Throwable ignored) { } acts[k].run(); }).start();   // الظل يختفي مع الشريط في نفس اللحظة
                    });
                }

                // الإحداثيات نسبة إلى نافذة النشاط نفسها (وليس الشاشة) كي لا تنزاح النافذة للأسفل بمقدار شريط الحالة/لوحة المفاتيح
                pw.setClippingEnabled(false);
                pw.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
                int[] loc = new int[2];
                anchor.getLocationInWindow(loc);
                View decor = act.getWindow().getDecorView();
                int winW = decor.getWidth() > 0 ? decor.getWidth() : act.getResources().getDisplayMetrics().widthPixels;
                int left = loc[0] + anchor.getWidth() / 2 - dp(53);
                left = Math.max(dp(8), Math.min(winW - dp(114), left));
                int top = loc[1] - dp(8) - barH;   // 8dp فوق زر الوسائط مباشرة
                // الحالة الابتدائية قبل إظهار النافذة: لا يظهر الشريط/الظل لإطار واحد بحجمه الكامل
                bar.setPivotX(barW / 2f); bar.setPivotY(barH);
                bar.setAlpha(0f); bar.setScaleX(0.4f); bar.setScaleY(0.6f); bar.setTranslationY(dp(10)); bar.setTranslationZ(-dp(4));
                try { pw.showAtLocation(decor, Gravity.NO_GRAVITY, left - pad, top - pad); } catch (Throwable t) { return; }

                // حركة الظهور: من أسفل الوسط، scale(.4,.6) + إزاحة 10 ← 1 (.22ث) والشفافية .15ث؛ الظل ينمو مع الشريط
                bar.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).translationZ(0f).setDuration(220)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0.9f, 0.3f, 1.15f)).start();
            }

            void click(String id) {
                if (id.equals("mainSearchBtn")) {
                    show("searchView");
                    if (searchPage != null) searchPage.onShown();
                }
                else if (id.equals("searchBack") || id.equals("navChats")) { if (!"homeView".equals(curPage)) show("homeView"); }   // الضغط على القسم الحالي لا يعيد تحميله ولا يعيد الأنيميشن
                else if (id.equals("navSettings")) { if (!"settingsView".equals(curPage)) show("settingsView"); }
                else if (id.equals("navProfile") || id.equals("sxHero")) {
                    if ("profileView".equals(curPage)) return;
                    if (userJoin.isEmpty()) loadMyProfile();   // يُحمَّل مرة واحدة فقط؛ التعديلات تحدّث الصفحة بنفسها
                    { LinearLayout mg = (LinearLayout) v("myStoriesGrid"); if (mg != null) mg.removeAllViews(); }   // يظهر الجديد بحركة دخول بدل وميض القديم
                    show("profileView");
                    loadProfileStories(true);   // القصص تُحمَّل عند دخول القسم فقط
                }
                else if (id.equals("fltAll")) setFilter(false);
                else if (id.equals("fltUnread")) setFilter(true);
                else if (id.equals("newGroupFab")) {
                    Intent gi = new Intent(act, GroupPickerActivity.class); gi.putExtra("mode", "create"); act.startActivity(gi);
                }
                else if (id.equals("pEdit") || id.equals("pBioRow")) openEdit();
                else if (id.equals("pPhoto")) pickProfilePhoto();
                else if (id.equals("pCover")) openCoverPicker();
                else if (id.equals("pUserRow")) {
                    if (userUsername == null || userUsername.length() == 0) return;   // لا اسم مستخدم: لا شيء يُنسخ
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    TextView pu = tv("pHeaderUser");
                    if (pu != null) cm.setPrimaryClip(ClipData.newPlainText("u", pu.getText().toString()));
                    toast("تم نسخ اسم المستخدم");
                }
                else if (id.equals("editBack") || id.equals("btnCancelEdit")) show("profileView");
                else if (id.equals("btnSaveProfile")) saveProfile();
                else if (id.equals("otherBack")) leaveOtherProfile();
                else if (id.equals("pTabStoriesBtn")) {
                    tabStories = true; vis("pTabStories", true);
                    setTab(v("pTabStoriesBtn"), true);
                }
                else if (id.equals("otherMsgBtn")) {
                    if (searchPage != null) searchPage.recordVisit(otherUid);   // recordRecentVisit في الـ HTML
                    openChat(otherName, otherUid);
                }
                else if (id.equals("otherBlockBtn")) toggleBlock();
                else if (id.equals("otherMoreBtn")) otherMenu();
                else if (id.equals("settingsThemeToggle")) {
                    View tg = v("settingsThemeToggle");
                    int[] loc = new int[2];
                    tg.getLocationOnScreen(loc);
                    BabylonFx.themeReveal(act, v("root"), loc[0] + tg.getWidth() / 2f, loc[1] + tg.getHeight() / 2f, bars, sbTop, navBottom, () -> {
                        dark = !dark;
                        sp.edit().putBoolean("dark", dark).apply();
                        applyTheme();
                    });
                }
                else if (id.equals("itemChatSettings")) show("chatSettingsView");
                else if (id.equals("itemNotif")) show("notificationSettingsView");
                else if (id.equals("itemPrivacy")) show("privacySettingsView");
                else if (id.equals("itemSessions")) show("sessionsView");
                else if (id.equals("sessBack")) show("privacySettingsView");
                else if (id.equals("itemDev")) { if (isDeveloper()) show("devView"); }
                else if (id.equals("devBack")) show("settingsView");
                else if (id.equals("privacyBack") || id.equals("notifBack") || id.equals("chatSetBack")) show("settingsView");
                else if (id.equals("itemFeedback")) FeedbackActivity.open(act);
                else if (id.equals("itemShare")) {
                    // مشاركة التطبيق كملف APK مباشرة إلى أي تطبيق آخر (واتساب، بلوتوث، ملفات...)
                    final android.widget.Toast wait = android.widget.Toast.makeText(act, "جارٍ تجهيز ملف التطبيق…", android.widget.Toast.LENGTH_SHORT); wait.show();
                    new Thread(() -> {
                        try {
                            java.io.File src = new java.io.File(act.getApplicationInfo().sourceDir);
                            java.io.File dir = new java.io.File(act.getCacheDir(), "apk"); if (!dir.exists()) dir.mkdirs();
                            final java.io.File out = new java.io.File(dir, "BabylonChat.apk");
                            try (java.io.InputStream in = new java.io.FileInputStream(src); java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                                byte[] buf = new byte[64 * 1024]; int n; while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                            }
                            act.runOnUiThread(() -> {
                                try {
                                    Uri u = androidx.core.content.FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", out);
                                    Intent i = new Intent(Intent.ACTION_SEND);
                                    i.setType("application/vnd.android.package-archive");
                                    i.putExtra(Intent.EXTRA_STREAM, u);
                                    i.putExtra(Intent.EXTRA_SUBJECT, "Babylon Chat");
                                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    Intent ch = Intent.createChooser(i, "مشاركة التطبيق");
                                    ch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    act.startActivity(ch);
                                } catch (Throwable e) { android.widget.Toast.makeText(act, "تعذّرت مشاركة التطبيق", android.widget.Toast.LENGTH_SHORT).show(); }
                            });
                        } catch (Throwable e) { act.runOnUiThread(() -> android.widget.Toast.makeText(act, "تعذّر تجهيز ملف التطبيق", android.widget.Toast.LENGTH_SHORT).show()); }
                    }).start();
                }
                else if (id.equals("itemLogout")) confirm("تسجيل الخروج", "هل تريد تسجيل الخروج؟", "خروج", this::logout);
                else if (id.equals("itemDelete")) confirm("حذف الحساب", "سيتم حذف حسابك وبياناتك نهائياً. سنرسل كوداً إلى بريدك لتأكيد الحذف.", "متابعة", () -> {
                    if (currentUser == null) return;
                    final String bbMail = currentUser.getEmail();
                    currentUser.getIdToken(true).addOnSuccessListener(bbRes -> {
                        final String bbTok = bbRes.getToken();
                        final org.json.JSONObject bbBody = EmailCode.jo("purpose", "delete", "idToken", bbTok);
                        toast("جارٍ إرسال الكود...");
                        EmailCode.post(act, "/api/send-code", bbBody, (bbHttp, bbJ) -> {
                            if (bbHttp != 200) { toast(EmailCode.errMsg(bbHttp, bbJ)); return; }
                            EmailCode.showDialog(act, dark, "تأكيد حذف الحساب", "أرسلنا كوداً من 6 أرقام إلى\n" + bbMail + "\nبعد التأكيد سيظهر حسابك للآخرين باسم «حساب محذوف»، وتبقى رسائلك القديمة ظاهرة دون صورتك أو معلوماتك الشخصية.", false, bbBody, new EmailCode.Handler() {
                                @Override public void onCode(String code, String np, final EmailCode.Ctl ctl) {
                                    EmailCode.post(act, "/api/verify-code", EmailCode.jo("purpose", "delete", "idToken", bbTok, "code", code), (bbH2, bbJ2) -> {
                                        if (bbH2 == 200 && bbJ2.optBoolean("ok")) {
                                            ctl.ok();
                                            try { LocalDb.clearAll(); } catch (Throwable ignored) { }
                                            logout();   // السيرفر عطّل الحساب وحوّل ملفه إلى «حساب محذوف»؛ ننظّف الجهاز ونعود للدخول
                                        } else {
                                            ctl.err(EmailCode.errMsg(bbH2, bbJ2));
                                        }
                                    });
                                }
                                @Override public void onCancel() { }
                            });
                        });
                    }).addOnFailureListener(bbE -> toast("تعذّر الاتصال، تحقق من الإنترنت"));
                });
                else if (id.equals("itemChangePass")) {
                    if (currentUser != null && currentUser.getEmail() != null) {
                        final String bbMail = currentUser.getEmail();
                        final org.json.JSONObject bbBody = EmailCode.jo("purpose", "reset", "email", bbMail);
                        toast("جارٍ إرسال الكود...");
                        EmailCode.post(act, "/api/send-code", bbBody, (bbHttp, bbJ) -> {
                            if (bbHttp != 200) { toast(EmailCode.errMsg(bbHttp, bbJ)); return; }
                            EmailCode.showDialog(act, dark, "تغيير كلمة المرور", "أرسلنا كوداً من 6 أرقام إلى\n" + bbMail, true, bbBody, new EmailCode.Handler() {
                                @Override public void onCode(String code, String np, final EmailCode.Ctl ctl) {
                                    EmailCode.post(act, "/api/verify-code", EmailCode.jo("purpose", "reset", "email", bbMail, "code", code, "newPassword", np), (bbH2, bbJ2) -> {
                                        if (bbH2 == 200 && bbJ2.optBoolean("ok")) { ctl.ok(); toast("تم تغيير كلمة المرور"); }
                                        else ctl.err(EmailCode.errMsg(bbH2, bbJ2));
                                    });
                                }
                                @Override public void onCancel() { }
                            });
                        });
                    }
                }
                else if (id.equals("itemChangeEmail")) input("تغيير الإيميل", "name@domain.com", "email", "تم تحديث الإيميل");
                else if (id.equals("itemBlocked")) toast("لا يوجد مستخدمون محظورون");
                else if (id.equals("segLastSeen_show")) { db.collection("users").document(myUid).update("hideLastSeen", false); setSeg("segLastSeen", false); }
                else if (id.equals("segLastSeen_hide")) { db.collection("users").document(myUid).update("hideLastSeen", true); setSeg("segLastSeen", true); }
                else if (id.equals("segAvatar_show")) { db.collection("users").document(myUid).update("hideAvatar", false); setSeg("segAvatar", false); }
                else if (id.equals("segAvatar_hide")) { db.collection("users").document(myUid).update("hideAvatar", true); setSeg("segAvatar", true); }
                else if (id.equals("itemClearCache")) toast("تم مسح البيانات المؤقتة");
                else if (id.equals("itemWipe")) confirm("مسح جميع البيانات", "سيتم مسح كل بيانات التطبيق المحلية.", () -> {
                    sp.edit().clear().apply();
                    toast("تم المسح");
                    logout();
                });
                else if (id.equals("itemAbout")) aboutDialog();
                else if (id.equals("notifSysRow")) openSysNotifSettings();
                else if (id.equals("notifHideRow")) openServiceChannelSettings();
                else if (id.equals("pushOnBtn")) { sp.edit().putBoolean("push", true).apply(); setOnOff("push", true); }
                else if (id.equals("pushOffBtn")) { sp.edit().putBoolean("push", false).apply(); setOnOff("push", false); }
                else if (id.equals("soundOnBtn")) { sp.edit().putBoolean("sound", true).apply(); setOnOff("sound", true); }
                else if (id.equals("soundOffBtn")) { sp.edit().putBoolean("sound", false).apply(); setOnOff("sound", false); }
                else if (id.equals("ntfSoundOnBtn")) { sp.edit().putBoolean("notifSound", true).apply(); setOnOff("ntfSound", true); }
                else if (id.equals("ntfSoundOffBtn")) { sp.edit().putBoolean("notifSound", false).apply(); setOnOff("ntfSound", false); }
                else if (id.equals("chatBack")) closeChat();
                else if (id.equals("chatUserInfo")) { hideKb(); if (!wide) vis("chatView", false); openOther(curChat, otherUser, otherUid); profileFromChat = true; }
                else if (id.equals("chatCall")) startVoiceCall();
                else if (id.equals("chatMore")) chatMenu();
                else if (id.equals("csX")) closeChatSearch();
                else if (id.equals("csClear")) {
                    EditText cs = et("chatMessageSearchInput");
                    if (cs != null) { cs.setText(""); cs.requestFocus(); }
                }
                else if (id.equals("csUp")) csStep(1);
                else if (id.equals("csDown")) csStep(-1);
                else if (id.equals("replyCancel")) {
                    cancelReply();
                    EditText mi = et("messageInput");
                    if (mi != null) mi.setText("");
                }
                else if (id.equals("btnSend")) send();
                else if (id.equals("btnMic")) toggleRecording();
                else if (id.equals("recSend")) sendRecording();
                else if (id.equals("recStop")) stopRecordPreview();
                else if (id.equals("recPlay")) toggleRecPlay();
                else if (id.equals("recCancel")) cancelRecord();
                else if (id.equals("btnAttach")) showMediaMenu(v("btnAttach"));
            }

            void init() {
                View root = v("root");
                if (root != null) root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

                FrameLayout host = (FrameLayout) v("pagesHost");
                if (host == null) throw new RuntimeException("pagesHost غير موجود في mass.xml");

                String[] partFiles = {"part_profile", "part_settings"};
                for (String pf : partFiles) {
                    int lid = act.getResources().getIdentifier(pf, "layout", act.getPackageName());
                    if (lid == 0) {
                        throw new RuntimeException("ملف التصميم " + pf + " غير موجود");
                    }
                    ViewGroup pr = (ViewGroup) act.getLayoutInflater().inflate(lid, null);
                    while (pr.getChildCount() > 0) {
                        View c = pr.getChildAt(0);
                        pr.removeViewAt(0);
                        host.addView(c);
                    }
                }

                View govV = v("modalGovInput");
                if (govV instanceof Spinner) {
                    ((Spinner) govV).setAdapter(new ArrayAdapter<String>(act, android.R.layout.simple_spinner_dropdown_item, govs) {
                        @Override
                        public View getView(int pos, View cv, ViewGroup parent) {
                            TextView t = (TextView) super.getView(pos, cv, parent);
                            t.setTextColor(cText());
                            t.setTextSize(14);
                            t.setTypeface(null, android.graphics.Typeface.NORMAL);
                            t.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
                            t.setTextDirection(View.TEXT_DIRECTION_RTL);
                            t.setPadding(0, 0, 0, 0);
                            return t;
                        }
                        @Override
                        public View getDropDownView(int pos, View cv, ViewGroup parent) {
                            TextView t = (TextView) super.getDropDownView(pos, cv, parent);
                            t.setTextColor(cText());
                            t.setTextSize(14);
                            t.setTypeface(null, android.graphics.Typeface.NORMAL);
                            t.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
                            t.setTextDirection(View.TEXT_DIRECTION_RTL);
                            t.setBackgroundColor(dark ? 0xFF1D2A38 : 0xFFFFFFFF);
                            return t;
                        }
                    });
                    // قائمة المحافظات بتصميم التطبيق (بدل قائمة النظام): تُفتح عند اللمس
                    final Spinner govSp = (Spinner) govV;
                    govSp.setOnTouchListener((vv, ev) -> {
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP) showGovPicker(govSp);
                        return true;
                    });
                }

                View.OnClickListener L = x -> {
                    try {
                        click(act.getResources().getResourceEntryName(x.getId()));
                    } catch (Throwable ignored) { }
                };
                String[] ids = {"mainSearchBtn", "searchBack", "fltAll", "fltUnread",
                        "newGroupFab", "navChats", "navSettings", "navProfile", "pEdit", "pPhoto", "pCover",
                        "pBioRow", "pUserRow", "editBack", "btnCancelEdit", "btnSaveProfile", "otherBack",
                        "otherMsgBtn", "pTabStoriesBtn", "otherBlockBtn", "otherMoreBtn", "settingsThemeToggle", "sxHero",
                        "itemChatSettings", "itemNotif", "itemPrivacy", "privacyBack", "notifBack",
                        "chatSetBack", "itemFeedback", "itemShare", "itemLogout", "itemDelete", "itemChangePass",
                        "itemChangeEmail", "itemBlocked", "segLastSeen_show", "segLastSeen_hide",
                        "segAvatar_show", "segAvatar_hide", "itemClearCache", "itemWipe", "itemAbout",
                        "itemSessions", "sessBack", "itemDev", "devBack", "pushOnBtn", "pushOffBtn", "soundOnBtn", "soundOffBtn", "ntfSoundOnBtn", "ntfSoundOffBtn", "notifSysRow", "notifHideRow", "chatBack", "chatUserInfo",
                        "chatCall", "chatMore", "csX", "csClear", "csUp", "csDown", "replyCancel", "btnSend", "btnMic", "btnAttach", "recSend", "recCancel", "recStop", "recPlay"};
                for (String id : ids) {
                    View x = v(id);
                    if (x != null) x.setOnClickListener(L);
                }

                searchPage = new SearchPage(act, new SearchPage.Host() {
                    @Override public boolean dark() { return dark; }
                    @Override public String myUid() { return myUid; }
                    @Override public void openUser(String name, String username, String uid) { profileFromChat = false; openOther(name, username, uid); }
                });
                searchPage.bind();

                EditText si = et("searchInput");
                if (si != null) {
                    si.addTextChangedListener(new TextWatcher() {
                        public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                        public void onTextChanged(CharSequence s, int a, int b, int c) { try { searchUsers(s.toString()); } catch (Throwable ignored) {} }
                        public void afterTextChanged(Editable s) { }
                    });
                }
                EditText cms = et("chatMessageSearchInput");
                if (cms != null) {
                    cms.addTextChangedListener(new TextWatcher() {
                        public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                        public void onTextChanged(CharSequence s, int a, int b, int c) { try { searchInChat(s.toString()); } catch (Throwable ignored) {} }
                        public void afterTextChanged(Editable s) { }
                    });
                    cms.setOnEditorActionListener((t, actionId, ev) -> { csEnter(); return true; });
                    cms.setOnFocusChangeListener((vw, f) -> { if (f && csCompact) csSetCompact(false); });
                    cms.setOnClickListener(vw -> { if (csCompact) csSetCompact(false); });
                }

                SeekBar fr = (SeekBar) v("fontRange");
                if (fr != null) {
                    fr.setProgress(fontSp - ChatThemes.FONT_MIN);
                    fr.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        public void onProgressChanged(SeekBar s, int p, boolean u) {
                            fontSp = ChatThemes.FONT_MIN + p;
                            TextView fv = tv("fontVal");
                            if (fv != null) fv.setText("" + fontSp);
                            if (u) saveChatPrefs();
                            applyBubbles();
                        }
                        public void onStartTrackingTouch(SeekBar s) { }
                        public void onStopTrackingTouch(SeekBar s) { }
                    });
                }
                SeekBar rr = (SeekBar) v("radiusRange");
                if (rr != null) {
                    rr.setProgress(radius);
                    rr.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        public void onProgressChanged(SeekBar s, int p, boolean u) {
                            radius = ChatThemes.RADIUS_MIN + p;
                            TextView rv = tv("radiusVal");
                            if (rv != null) rv.setText("" + radius);
                            if (u) saveChatPrefs();
                            applyBubbles();
                        }
                        public void onStartTrackingTouch(SeekBar s) { }
                        public void onStopTrackingTouch(SeekBar s) { }
                    });
                }
                if (fr != null) { TextView fv = tv("fontVal"); if (fv != null) fv.setText("" + fontSp); }
                if (rr != null) { TextView rv = tv("radiusVal"); if (rv != null) rv.setText("" + radius); }

                setSeg("segLastSeen", sp.getBoolean("hideLast", false));
                setSeg("segAvatar", sp.getBoolean("hideAv", false));
                setOnOff("push", sp.getBoolean("push", true));
                setOnOff("sound", sp.getBoolean("sound", true));
                setOnOff("ntfSound", sp.getBoolean("notifSound", true));
                applyBubbles();
                applyTheme();

                try {
                    stories = new StoriesController(act, (FrameLayout) v("root"), (StoriesHost) v("homeView"), (ScrollView) v("vscroll39"),
                            (LinearLayout) v("topStories"), (HorizontalScrollView) v("storiesScroll"), (LinearLayout) v("storiesBar"),
                            (LinearLayout) v("hdrStories"), it -> {
                                if (it.me && !it.ring) startStoryPublish();                 // myStoryClick: لا قصة نشطة = نشر
                                else openStory(it.uid, it.me ? "قصتي" : it.name, it.letter, it.photo, it.blue, it.av);
                            });
                    ((StoriesHost) v("homeView")).setController(stories);
                    buildStories();
                } catch (Throwable ignored) { }
                loadMyProfileSmart();
                restoreChatsFromCache();   // الصفحة تُبنى فوراً من SQLite بلا انتظار الشبكة
                afterEntry(this::loadChats);   // مستمع المحادثات يبدأ في الخلفية بعد الدخول ويحدّث الصفحة عند التغيّر فقط (buildChatsIfChanged)
                show("homeView");
                try {
                    ProfileHero.Palette pal = new ProfileHero.Palette() {
                        @Override public int surface() { return cSf(); }
                        @Override public int text() { return cText(); }
                        @Override public int gold() { return cGold(); }
                        @Override public int red() { return cRed(); }
                        @Override public int blue() { return dark ? 0xFF60A5FA : 0xFF2563EB; }
                        @Override public int redIcon() { return dark ? 0xFFF87171 : 0xFFDC2626; }
                        @Override public void restyle() { polishProfile(); }
                    };
                    heroMe = new ProfileHero(act, (PullScrollView) v("profileView"), tv("pAvatarText"), v("linear643"),
                            tv("pHeaderName"), tv("pHeaderStatus"), v("linear644"), true, () -> photoBmp, null, null, pal);
                    heroOther = new ProfileHero(act, (PullScrollView) v("otherUserProfileView"), tv("otherAvatarText"), v("linear658"),
                            tv("otherHeaderName"), tv("otherHeaderStatus"), v("linear659"), false, () -> otherPhotoBmp,
                            v("otherBack"), v("otherMoreBtn"), pal);
                    heroMe.setCoverTheme(CoverThemes.byId(coverId));
                    heroOther.setCoverTheme(CoverThemes.byId(otherCoverId));
                    heroMe.setDotsListener(anchor -> {
                        String cid = heroMe.getCurrentId();
                        if (cid == null) cid = userPhoto;
                        Bitmap cb = heroMe.getCurrentBitmap();
                        photoMenu(anchor, cb != null ? cb : photoBmp, heroMe.getIndex(), cid, true);
                    });
                    heroMe.setFullViewListener((nm, st) -> openGallery(myUid, userPhoto, photoBmp, nm, st, heroMe.getCurrentId()));
                    heroOther.setFullViewListener((nm, st) -> openGallery(otherUid, otherPhotoRaw, otherPhotoBmp, nm, st, heroOther.getCurrentId()));
                    heroMe.setAvatarInset(ringTotalPx());       // الحلقة الذهبية خارج الصورة: المربع المكبّر يبدأ من حدود الصورة نفسها
                    heroOther.setAvatarInset(ringTotalPx());
                    afterEntry(() -> { try { refreshOwnPhotoCount(); } catch (Throwable ignored) { } });   // (شبكة) بعد الدخول
                } catch (Throwable ignored) { }
                try {
                    BabylonFx.shine(tv("textview621"));
                    BabylonFx.fabIn(v("newGroupFab"));
                    BabylonFx.barUp(v("bottomNav"), 60);
                    for (String pid : new String[]{"navChats", "navSettings", "navProfile", "mainSearchBtn", "fltAll", "fltUnread"})
                        BabylonFx.press(v(pid), 0.94f);
                    BabylonFx.press(v("newGroupFab"), 0.92f);
                    setupComposer();
                    setupChatGlass();
                    BabylonFx.press(v("btnSend"), 0.9f);
                    BabylonFx.press(v("btnMic"), 0.9f);
                    BabylonFx.press(v("settingsThemeToggle"), 0.95f);
                } catch (Throwable ignored) { }
            }
        }

        UI ui = new UI();
        ui.init();
        try { ui.startSessions(); } catch (Throwable ignored) { }
        final UI uiRef = ui;
        // مزامنة «القصص التي شوهدت» من السحابة (تبقى بعد تسجيل الخروج وإعادة التثبيت)
        afterEntry(() -> {   // مزامنة مشاهدات القصص (شبكة): بعد الدخول وفي الخلفية
            try {
                StoryViewer.syncSeen(this, db, myUid, () -> runOnUiThread(() -> {
                    try { uiRef.buildStories(); } catch (Throwable ignored) { }
                    try { uiRef.refreshProfileRings(); } catch (Throwable ignored) { }
                }));
            } catch (Throwable ignored) { }
        });
        deepOpener = ui::openProfileByUsername;
        chatOpener = ui::openChat;
        if (pendingChatUid != null) { final String pu2 = pendingChatUid, pn2 = pendingChatName; pendingChatUid = null; pendingChatName = null; getWindow().getDecorView().postDelayed(() -> { try { uiRef.openChat(pn2 == null ? "" : pn2, pu2); } catch (Throwable ignored) { } }, 700); }
        if (pendingDeepUser != null) { final String pu = pendingDeepUser; pendingDeepUser = null; getWindow().getDecorView().post(() -> uiRef.openProfileByUsername(pu)); }
        backHook = ui::onBack;
        wideHook = ui::applyWide;
        touchHook = ev -> { ui.globalTap(ev); ui.dragSelTouch(ev); };
        vpStopHook = ui::vpStop;
        dropSessionsHook = ui::dropSessions;
        revealBarsHook = () -> { ui.bars.setFrozen(false); ui.syncBars(); };

        ui.bars.setup();
        ui.applyWide();   // الشاشة العريضة: قسمان (محادثات | محادثة)
        ui.syncBars();

        final View rootView = findViewById(R.id.root);
        if (rootView != null) {
            rootView.setOnApplyWindowInsetsListener((v, insets) -> {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();           // شريط النظام + لوحة المفاتيح إن ظهرت
                int nav = Math.min(bottom, insets.getStableInsetBottom());   // شريط الإيماءات/الأزرار فقط: 0 في الهواتف التي لا تملك شريطاً
                boolean topChanged = top != ui.sbTop;
                ui.sbTop = top;
                ui.navBottom = nav;
                ui.padBottom = bottom;
                ui.applyInsets();
                ui.keepEditVisible();                   // ارتفاع لوحة المفاتيح/شريط الإيموجي تغيّر: أبقِ حقل النبذة ظاهراً
                // صفحات الملف الشخصي بلا padding علوي (الغلاف خلف الشريط)
                if (topChanged) ui.polishProfile();     // ارتفاع الغلاف = 176dp + ارتفاع شريط الحالة
                return insets;
            });
            rootView.requestApplyInsets();
            noOverScroll(rootView);
        }
    }

    /** يعطّل ارتداد/تمدد السحب في كل ScrollView حتى لا يظهر الشريط الأبيض أعلى الشاشة. */
    private static void noOverScroll(View v) {
        if (v == null) return;
        v.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) noOverScroll(g.getChildAt(i));
        }
    }

    private static void applyHeaderSeal(android.widget.TextView titleTv, CharSequence rawName, boolean verified) {
        if (titleTv == null) return;
        String safeName = rawName == null ? "" : rawName.toString();
        android.view.ViewParent parent = titleTv.getParent();
        android.widget.LinearLayout row = null;
        if (parent instanceof android.widget.LinearLayout && "babylon_seal_row".equals(((android.view.View) parent).getTag())) {
            row = (android.widget.LinearLayout) parent;
        } else if (parent instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) parent;
            int idx = vg.indexOfChild(titleTv);
            android.view.ViewGroup.LayoutParams oldLp = titleTv.getLayoutParams();
            row = new android.widget.LinearLayout(titleTv.getContext());
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LOCALE);
            row.setTag("babylon_seal_row");
            if (oldLp != null) {
                android.widget.LinearLayout.LayoutParams rowLp = new android.widget.LinearLayout.LayoutParams(oldLp.width, oldLp.height);
                if (oldLp instanceof android.view.ViewGroup.MarginLayoutParams) {
                    android.view.ViewGroup.MarginLayoutParams mp = (android.view.ViewGroup.MarginLayoutParams) oldLp;
                    android.widget.LinearLayout.MarginLayoutParams rmp = (android.widget.LinearLayout.MarginLayoutParams) rowLp;
                    rmp.setMargins(mp.leftMargin, mp.topMargin, mp.rightMargin, mp.bottomMargin);
                }
                row.setLayoutParams(rowLp);
            }
            vg.removeViewAt(idx);
            android.widget.LinearLayout.LayoutParams tvLp = new android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(titleTv, tvLp);

            android.widget.TextView badgeTv = new android.widget.TextView(titleTv.getContext());
            badgeTv.setTag("babylon_seal_badge");
            badgeTv.setIncludeFontPadding(false);
            badgeTv.setSingleLine(true);
            android.widget.LinearLayout.LayoutParams bLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            );
            bLp.setMarginStart(Math.max(1, Math.round(titleTv.getTextSize() * 0.22f)));
            row.addView(badgeTv, bLp);
            vg.addView(row, idx);
        }

        titleTv.setSingleLine(true);
        titleTv.setMaxLines(1);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleTv.setIncludeFontPadding(false);
        titleTv.setText(safeName);

        if (row != null) {
            android.view.View badgeView = row.findViewWithTag("babylon_seal_badge");
            if (badgeView instanceof android.widget.TextView) {
                android.widget.TextView badgeTv = (android.widget.TextView) badgeView;
                if (verified) {
                    int sz = Math.max(1, Math.round(titleTv.getTextSize() * 0.95f));
                    int gp = Math.max(1, Math.round(titleTv.getTextSize() * 0.12f));
                    badgeTv.setVisibility(android.view.View.VISIBLE);
                    badgeTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, titleTv.getTextSize());
                    badgeTv.setText(SearchPage.withSeal("", sz, gp), android.widget.TextView.BufferType.SPANNABLE);
                    SearchPage.Seal.live(badgeTv);
                } else {
                    badgeTv.setVisibility(android.view.View.GONE);
                    badgeTv.setText("");
                }
            }
        }
    }

}
