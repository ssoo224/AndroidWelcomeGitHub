package com.babylon.chat.iq;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * تحديث التطبيق من داخله:
 *  1) عند فتح التطبيق يقرأ update.json من آخر إصدار على GitHub Releases
 *  2) إن كان هناك إصدار أحدث تظهر بطاقة تحديث (ما الجديد + زر تحديث)
 *  3) التنزيل مع شريط تقدّم، ثم طلب صلاحية «تثبيت التطبيقات» إن لزم، ثم يفتح شاشة التثبيت تلقائياً
 */
final class UpdateChecker {
    private UpdateChecker() { }

    /** ملف المعلومات المرفق مع كل إصدار (رابط ثابت يشير دائماً لآخر إصدار، بلا حد طلبات). */
    static final String UPDATE_URL = "https://github.com/ssoo224/AndroidWelcomeGitHub/releases/latest/download/update.json";

    private static final long RECHECK_MS = 10 * 60 * 1000L;
    private static long lastCheck = 0L;
    private static int dismissedCode = -1;     // «لاحقاً» لهذا الإصدار حتى يُغلق التطبيق
    private static Dialog shown;

    /** false = التحديث اختياري مع زر «لاحقاً». يصير إلزامياً فقط إذا "force": true أو رقم الإصدار أقل من "minVersionCode" في update.json. */
    private static final boolean ALWAYS_FORCE = false;
    private static volatile Info pending;          // آخر تحديث وُجد ولم يُثبَّت بعد
    private static volatile boolean pendingForce;

    private static final class Info {
        int code, minCode;
        String name = "", notes = "", apk = "", sha256 = "";
        long size;
        boolean force, optional;
    }

    // ------------------------------------------------------------------ الفحص
    static void check(final Activity act) {
        if (act == null || act.isFinishing()) return;
        if (shown != null && shown.isShowing()) return;
        if (pending != null && pendingForce) {   // تحديث إلزامي لم يُثبَّت: نعرضه فوراً بلا انتظار ولا فحص جديد
            show(act, pending, true);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastCheck < RECHECK_MS) return;
        lastCheck = now;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Thread.sleep(1200);   // بعد ما تستقر الشاشة وشاشة البداية
                    cleanOld(act);
                    final Info i = fetch();
                    if (i == null) return;
                    final int mine = installedCode(act);
                    if (i.code <= mine) { pending = null; return; }
                    final boolean force = i.force || mine < i.minCode || (ALWAYS_FORCE && !i.optional);
                    pending = i;
                    pendingForce = force;
                    if (!force && i.code == dismissedCode) return;
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (act.isFinishing() || (shown != null && shown.isShowing())) return;
                            show(act, i, force);
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }).start();
    }

    private static Info fetch() throws Exception {
        HttpURLConnection c = open(UPDATE_URL, 8000);
        if (c.getResponseCode() != 200) return null;
        String txt = readAll(c.getInputStream());
        c.disconnect();
        JSONObject j = new JSONObject(txt);
        Info i = new Info();
        i.code = j.optInt("versionCode", 0);
        i.name = j.optString("versionName", "");
        i.notes = j.optString("notes", "").trim();
        i.apk = j.optString("apk", "");
        i.sha256 = j.optString("sha256", "").toLowerCase();
        i.size = j.optLong("size", 0L);
        i.minCode = j.optInt("minVersionCode", 0);
        i.force = j.optBoolean("force", false);
        i.optional = j.optBoolean("optional", false);
        return (i.code > 0 && i.apk.startsWith("https://")) ? i : null;
    }

    @SuppressWarnings("deprecation")
    private static int installedCode(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return (int) (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Throwable t) { return Integer.MAX_VALUE; }
    }

    @SuppressWarnings("deprecation")
    private static String installedName(Activity a) {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; }
        catch (Throwable t) { return ""; }
    }

    /** يحذف ملف تحديث قديم مُحمَّل بعد أن صار التطبيق محدّثاً. */
    private static void cleanOld(Activity a) {
        try {
            File dir = new File(a.getCacheDir(), "apk");
            File[] fs = dir.listFiles();
            if (fs == null) return;
            for (File f : fs) if (f.getName().startsWith("BabylonChat-update")) f.delete();
        } catch (Throwable ignored) { }
    }

    private static HttpURLConnection open(String url, int timeoutMs) throws Exception {
        for (int hop = 0; hop < 6; hop++) {   // نتبع التحويلات يدوياً (GitHub يحوّل إلى خادم الملفات)
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(Math.max(timeoutMs, 20000));
            c.setRequestProperty("User-Agent", "BabylonChat-Updater");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) break;
                url = loc;
                continue;
            }
            return c;
        }
        throw new java.io.IOException("redirects");
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }

    // ------------------------------------------------------------------ تصميم البطاقة (نفس طابع التطبيق)
    private static int dp(Activity a, float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static GradientDrawable shape(Activity a, int fill, float rDp, int stroke, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(a, rDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(a, strokeDp)), stroke);
        return g;
    }

    private static TextView text(Activity a, String t, float sp, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    private static final class St {
        boolean downloading, cancelled, waitingPerm;
        File apk;
    }

    private static void show(final Activity act, final Info info, final boolean force) {
        final boolean dark = AuthTheme.isDark(act);
        final int cSurface = dark ? 0xFF17212B : 0xFFFFFFFF;
        final int cBorder = dark ? 0x24FFFFFF : 0xFFE3E8EF;
        final int cText = dark ? 0xFFF1F5F9 : 0xFF17212B;
        final int cMuted = dark ? 0xFFA5B2C2 : 0xFF6B7A8C;
        final int cField = dark ? 0xFF0F1923 : 0xFFF4F7FB;
        final int goldText = dark ? 0xFFE4C45B : 0xFFB8860B;
        final int red = 0xFFD93040;
        final St st = new St();

        final Dialog dlg = new Dialog(act) {
            @Override public void onWindowFocusChanged(boolean hasFocus) {
                super.onWindowFocusChanged(hasFocus);
                // رجع المستخدم من شاشة «السماح بالتثبيت»: نكمل التثبيت تلقائياً
                if (hasFocus && st.waitingPerm && st.apk != null && canInstall(act)) {
                    st.waitingPerm = false;
                    install(act, st.apk);
                }
            }
        };
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(!force);
        dlg.setCanceledOnTouchOutside(false);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setPadding(dp(act, 22), dp(act, 22), dp(act, 22), dp(act, 16));
        card.setBackground(shape(act, cSurface, 24, cBorder, 1.2f));

        TextView icon = text(act, "", 24, cText, false);
        icon.setBackground(shape(act, dark ? 0x33C8991B : 0x22C8991B, 30, 0, 0));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(act, 60), dp(act, 60));
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(icon, ip);

        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(act, 14);
        card.addView(text(act, force ? "تحديث إلزامي متوفر" : "يتوفر تحديث جديد", 18, cText, true), tp);

        TextView subTv = text(act, "تحسينات وإصلاحات", 13.5f, cMuted, false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(act, 6);
        card.addView(subTv, sp);
        if (force) {
            TextView fn = text(act, "لازم تحدّث حتى تكمل استخدام التطبيق", 12.5f, red, true);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
            fp.topMargin = dp(act, 8);
            card.addView(fn, fp);
        }

        // شريط التقدّم (مخفي حتى يبدأ التنزيل)
        final FrameLayout track = new FrameLayout(act);
        track.setBackground(shape(act, cField, 4, cBorder, 1f));
        final View fill = new View(act);
        GradientDrawable fg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFF5D76E, 0xFFC8991B});
        fg.setCornerRadius(dp(act, 4));
        fill.setBackground(fg);
        track.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        track.setVisibility(View.GONE);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(-1, dp(act, 8));
        trp.topMargin = dp(act, 16);
        card.addView(track, trp);

        final TextView status = text(act, "", 12.5f, cMuted, false);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(-1, -2);
        stp.topMargin = dp(act, 8);
        card.addView(status, stp);

        // الأزرار
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        final TextView okBtn = text(act, "تحديث الآن", 15, 0xFFFFFFFF, true);
        GradientDrawable gg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF5D76E, 0xFFC8991B});
        gg.setCornerRadius(dp(act, 14));
        okBtn.setBackground(gg);
        final TextView noBtn = text(act, "لاحقاً", 15, cText, true);
        noBtn.setBackground(shape(act, cSurface, 14, cBorder, 1.2f));
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(act, 48), 1f);
        b1.setMarginEnd(dp(act, 5));
        row.addView(okBtn, b1);
        if (!force) {
            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(act, 48), 1f);
            b2.setMarginStart(dp(act, 5));
            row.addView(noBtn, b2);
        }
        LinearLayout.LayoutParams rowp = new LinearLayout.LayoutParams(-1, -2);
        rowp.topMargin = dp(act, 16);
        card.addView(row, rowp);

        // ----- منطق التنزيل والتثبيت
        final Runnable[] startDownload = new Runnable[1];

        final class Ui {
            void progress(final int pct, long done, long total) {
                final int p = Math.max(0, Math.min(100, pct));
                track.post(new Runnable() {
                    @Override public void run() {
                        ViewGroup.LayoutParams lp = fill.getLayoutParams();
                        lp.width = (int) (track.getWidth() * (p / 100f));
                        fill.setLayoutParams(lp);
                    }
                });
                status.setTextColor(cMuted);
                status.setText(total > 0
                        ? "جارٍ التنزيل " + p + "%  (" + mb(done) + " / " + mb(total) + " م.ب)"
                        : "جارٍ التنزيل " + mb(done) + " م.ب");
            }
            void idle(String err) {
                st.downloading = false;
                track.setVisibility(View.GONE);
                okBtn.setEnabled(true);
                okBtn.setAlpha(1f);
                okBtn.setText(err == null ? "تحديث الآن" : "إعادة المحاولة");
                noBtn.setText("لاحقاً");
                if (err == null) status.setVisibility(View.GONE);
                else { status.setTextColor(red); status.setText(err); status.setVisibility(View.VISIBLE); }
            }
            void downloading() {
                st.downloading = true;
                track.setVisibility(View.VISIBLE);
                status.setVisibility(View.VISIBLE);
                okBtn.setEnabled(false);
                okBtn.setAlpha(0.6f);
                okBtn.setText("جارٍ التنزيل...");
                noBtn.setText("إلغاء");
            }
            void ready() {
                st.downloading = false;
                progress(100, 0, 0);
                status.setTextColor(goldText);
                status.setText("تم التنزيل ✅");
                okBtn.setEnabled(true);
                okBtn.setAlpha(1f);
                okBtn.setText("تثبيت الآن");
                noBtn.setText("لاحقاً");
            }
        }
        final Ui ui = new Ui();

        final Runnable proceedInstall = new Runnable() {
            @Override public void run() {
                if (st.apk == null) return;
                if (canInstall(act)) {
                    install(act, st.apk);
                } else {
                    // نطلب صلاحية «تثبيت التطبيقات» ثم نكمل تلقائياً عند الرجوع
                    st.waitingPerm = true;
                    status.setVisibility(View.VISIBLE);
                    status.setTextColor(goldText);
                    status.setText("فعّل «السماح من هذا المصدر» ثم ارجع، وسيكمل التثبيت تلقائياً");
                    openInstallSettings(act);
                }
            }
        };

        startDownload[0] = new Runnable() {
            @Override public void run() {
                ui.downloading();
                st.cancelled = false;
                ui.progress(0, 0, info.size);
                new Thread(new Runnable() {
                    @Override public void run() {
                        String err = null;
                        File out = null;
                        try {
                            File dir = new File(act.getCacheDir(), "apk");
                            if (!dir.exists()) dir.mkdirs();
                            File part = new File(dir, "BabylonChat-update.apk.part");
                            out = new File(dir, "BabylonChat-update.apk");
                            part.delete();
                            out.delete();
                            HttpURLConnection c = open(info.apk, 15000);
                            if (c.getResponseCode() != 200) throw new java.io.IOException("http " + c.getResponseCode());
                            long total = c.getContentLength() > 0 ? c.getContentLength() : info.size;
                            MessageDigest md = MessageDigest.getInstance("SHA-256");
                            InputStream in = c.getInputStream();
                            FileOutputStream fo = new FileOutputStream(part);
                            byte[] buf = new byte[32 * 1024];
                            long done = 0, lastUi = 0;
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                if (st.cancelled) break;
                                fo.write(buf, 0, n);
                                md.update(buf, 0, n);
                                done += n;
                                long now = System.currentTimeMillis();
                                if (now - lastUi > 150) {
                                    lastUi = now;
                                    final long d2 = done, t2 = total;
                                    act.runOnUiThread(new Runnable() {
                                        @Override public void run() { ui.progress(t2 > 0 ? (int) (d2 * 100 / t2) : 0, d2, t2); }
                                    });
                                }
                            }
                            fo.close();
                            in.close();
                            c.disconnect();
                            if (st.cancelled) { part.delete(); return; }
                            if (total > 0 && done != total) throw new java.io.IOException("size");
                            if (!info.sha256.isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (byte b : md.digest()) sb.append(String.format("%02x", b));
                                if (!sb.toString().equals(info.sha256)) { part.delete(); err = "الملف تالف، أعد المحاولة"; }
                            }
                            if (err == null && !part.renameTo(out)) err = "تعذّر حفظ الملف";
                            if (err == null) out.setReadable(true, false);
                        } catch (Throwable t) {
                            err = "فشل التنزيل، تحقق من الإنترنت وأعد المحاولة";
                        }
                        final String fe = err;
                        final File fout = out;
                        act.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!dlg.isShowing()) return;
                                if (fe != null) { ui.idle(fe); return; }
                                st.apk = fout;
                                ui.ready();
                                proceedInstall.run();   // مباشرة بعد التنزيل: صلاحية التثبيت ثم شاشة التثبيت
                            }
                        });
                    }
                }).start();
            }
        };

        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (st.downloading) return;
                if (st.apk != null && st.apk.exists()) proceedInstall.run();
                else startDownload[0].run();
            }
        });

        noBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (st.downloading) {   // إلغاء التنزيل والرجوع للحالة الأولى
                    st.cancelled = true;
                    ui.idle(null);
                    return;
                }
                dismissedCode = info.code;
                dlg.dismiss();
            }
        });

        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface di) { st.cancelled = true; shown = null; }
        });

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            int sw = act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(sw - dp(act, 48), dp(act, 340)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(force ? 0.92f : 0.6f);
        }
        shown = dlg;
        dlg.show();
    }

    private static String mb(long b) {
        return String.format(java.util.Locale.US, "%.1f", b / 1048576.0);
    }

    // ------------------------------------------------------------------ التثبيت
    private static boolean canInstall(Activity a) {
        return Build.VERSION.SDK_INT < 26 || a.getPackageManager().canRequestPackageInstalls();
    }

    private static void openInstallSettings(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
        } catch (Throwable t) {
            try { a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); } catch (Throwable ignored) { }
        }
    }

    private static void install(Activity a, File apk) {
        try {
            Uri u = Build.VERSION.SDK_INT >= 24
                    ? FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", apk)
                    : Uri.fromFile(apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable ignored) { }
    }

    /* BABYLON_UPDATE_REDESIGN_V1 */
    private static android.graphics.drawable.Drawable babylonUpdateBadge(final android.content.Context ctx, final int gold, final int darkCore) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        return new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX(), cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.46f;

                android.graphics.Paint halo = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                halo.setShader(new android.graphics.RadialGradient(
                    cx, cy, r * 1.05f,
                    new int[]{0x33FACC15, 0x14D97706, 0x00000000},
                    new float[]{0f, 0.65f, 1f},
                    android.graphics.Shader.TileMode.CLAMP
                ));
                c.drawCircle(cx, cy, r * 1.05f, halo);

                android.graphics.Paint ring = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                ring.setStyle(android.graphics.Paint.Style.STROKE);
                ring.setStrokeWidth(Math.max(2f * d, r * 0.08f));
                ring.setColor(0x88EAB308);
                c.drawCircle(cx, cy, r * 0.84f, ring);

                android.graphics.Paint grad = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                grad.setShader(new android.graphics.LinearGradient(
                    cx, cy - r * 0.62f, cx, cy + r * 0.62f,
                    new int[]{0xFFFDE047, gold, 0xFFB45309},
                    null,
                    android.graphics.Shader.TileMode.CLAMP
                ));
                android.graphics.Path chevron = new android.graphics.Path();
                chevron.moveTo(cx, cy - r * 0.54f);
                chevron.lineTo(cx + r * 0.40f, cy + r * 0.04f);
                chevron.lineTo(cx + r * 0.16f, cy + r * 0.04f);
                chevron.lineTo(cx + r * 0.16f, cy + r * 0.50f);
                chevron.lineTo(cx - r * 0.16f, cy + r * 0.50f);
                chevron.lineTo(cx - r * 0.16f, cy + r * 0.04f);
                chevron.lineTo(cx - r * 0.40f, cy + r * 0.04f);
                chevron.close();
                c.drawPath(chevron, grad);

                android.graphics.Paint spark = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                spark.setColor(darkCore);
                c.drawCircle(cx, cy - r * 0.12f, Math.max(1.5f * d, r * 0.08f), spark);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    private static void applyBabylonUpdateTheme(
            final android.app.Activity act,
            final android.view.View card,
            final android.widget.ImageView icon,
            final android.widget.TextView okBtn,
            final android.view.View laterBtn,
            final int cBg,
            final int cCard,
            final int cGold
    ) {
        try {
            float d = act.getResources().getDisplayMetrics().density;
            double lum = (0.299 * android.graphics.Color.red(cBg)
                        + 0.587 * android.graphics.Color.green(cBg)
                        + 0.114 * android.graphics.Color.blue(cBg)) / 255.0;
            boolean dark = lum < 0.5;

            if (card != null) {
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    dark ? new int[]{0xFF1A202B, 0xFF0F131A} : new int[]{0xFFFFFFFF, 0xFFF8FAFC}
                );
                bg.setCornerRadius(28f * d);
                bg.setStroke(Math.max(1, Math.round(1.4f * d)), dark ? 0x99EAB308 : 0xFFE2E8F0);
                card.setBackground(bg);
                card.setPadding(Math.round(22 * d), Math.round(24 * d), Math.round(22 * d), Math.round(22 * d));
            }

            if (icon != null) {
                android.graphics.drawable.GradientDrawable ringBg = new android.graphics.drawable.GradientDrawable();
                ringBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                ringBg.setColor(dark ? 0xFF151A23 : 0xFFFEF9C3);
                ringBg.setStroke(Math.max(1, Math.round(1.2f * d)), 0x77EAB308);
                icon.setBackground(ringBg);
                icon.setPadding(Math.round(12 * d), Math.round(12 * d), Math.round(12 * d), Math.round(12 * d));
                icon.setImageDrawable(babylonUpdateBadge(act, cGold == 0 ? 0xFFEAB308 : cGold, dark ? 0xFF0F131A : 0xFFFFFFFF));
            }

            if (okBtn != null) {
                android.graphics.drawable.GradientDrawable okBg = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFACC15, 0xFFEAB308, 0xFFD97706}
                );
                okBg.setCornerRadius(18f * d);
                okBg.setStroke(Math.max(1, Math.round(d)), 0x66FEF08A);
                okBtn.setBackground(okBg);
                okBtn.setTextColor(0xFF11151C);
            }

            if (laterBtn != null) {
                android.graphics.drawable.GradientDrawable lBg = new android.graphics.drawable.GradientDrawable();
                lBg.setColor(dark ? 0xFF1B2230 : 0xFFF1F5F9);
                lBg.setCornerRadius(18f * d);
                lBg.setStroke(Math.max(1, Math.round(d)), dark ? 0xFF334155 : 0xFFCBD5E1);
                laterBtn.setBackground(lBg);
                if (laterBtn instanceof android.widget.TextView) {
                    ((android.widget.TextView) laterBtn).setTextColor(dark ? 0xFFE2E8F0 : 0xFF334155);
                }
            }
        } catch (Throwable ignored) {}
    }

    /* BABYLON_FORCE_UPDATE_SCREEN_V2 */
    private static android.graphics.drawable.Drawable babylonLogoBDrawable(final android.content.Context ctx) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        return new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX(), cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.48f;

                android.graphics.Paint aura = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                aura.setShader(new android.graphics.RadialGradient(
                    cx, cy, r * 1.15f,
                    new int[]{0x33D4AF37, 0x14D4AF37, 0x00000000},
                    new float[]{0f, 0.65f, 1f},
                    android.graphics.Shader.TileMode.CLAMP
                ));
                c.drawCircle(cx, cy, r * 1.15f, aura);

                android.graphics.Paint outerRing = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                outerRing.setStyle(android.graphics.Paint.Style.STROKE);
                outerRing.setStrokeWidth(Math.max(2f * d, r * 0.05f));
                outerRing.setColor(0x44B8962E);
                c.drawCircle(cx, cy, r * 0.96f, outerRing);

                android.graphics.Paint disc = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                disc.setShader(new android.graphics.LinearGradient(
                    cx, cy - r * 0.78f, cx, cy + r * 0.78f,
                    new int[]{0xFFD6B24C, 0xFFB8922A},
                    null,
                    android.graphics.Shader.TileMode.CLAMP
                ));
                c.drawCircle(cx, cy, r * 0.76f, disc);

                // حرف B هندسي أبيض مطابق لشعار Babylon
                android.graphics.Paint glyph = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                glyph.setColor(0xFFFFFFFF);
                glyph.setStyle(android.graphics.Paint.Style.STROKE);
                glyph.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                glyph.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                float sw = Math.max(4.5f * d, r * 0.14f);
                glyph.setStrokeWidth(sw);

                float left = cx - r * 0.24f;
                float top = cy - r * 0.34f;
                float bot = cy + r * 0.34f;
                float mid = cy;
                c.drawLine(left, top, left, bot, glyph);

                android.graphics.RectF topLoop = new android.graphics.RectF(left, top, cx + r * 0.30f, mid + r * 0.02f);
                android.graphics.RectF botLoop = new android.graphics.RectF(left, mid - r * 0.02f, cx + r * 0.34f, bot);
                c.drawArc(topLoop, -90f, 180f, false, glyph);
                c.drawArc(botLoop, -90f, 180f, false, glyph);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    private static android.graphics.drawable.Drawable babylonSparkleDrawable(final android.content.Context ctx) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        return new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX(), cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.45f;
                android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xFFC59B27);
                android.graphics.Path star = new android.graphics.Path();
                star.moveTo(cx, cy - r);
                star.quadraticTo(cx, cy, cx + r, cy);
                star.quadraticTo(cx, cy, cx, cy + r);
                star.quadraticTo(cx, cy, cx - r, cy);
                star.quadraticTo(cx, cy, cx, cy - r);
                star.close();
                c.drawPath(star, p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    private static android.app.Dialog showBabylonForceUpdateDialog(
            final android.app.Activity act,
            final String notesText,
            final Runnable onUpdateClick
    ) {
        final android.app.Dialog dlg = new android.app.Dialog(act, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        dlg.setCancelable(false);
        dlg.setCanceledOnTouchOutside(false);

        final float d = act.getResources().getDisplayMetrics().density;
        android.widget.ScrollView sv = new android.widget.ScrollView(act);
        sv.setFillViewport(true);

        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFFF7F2E4, 0xFFF4EEDB, 0xFFFBF8F0}
        );
        sv.setBackground(bg);

        android.widget.LinearLayout root = new android.widget.LinearLayout(act);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setGravity(android.view.Gravity.CENTER);
        int padH = Math.round(24 * d);
        int padV = Math.round(36 * d);
        root.setPadding(padH, padV, padH, padV);

        android.widget.ImageView logo = new android.widget.ImageView(act);
        int logoSize = Math.round(148 * d);
        android.widget.LinearLayout.LayoutParams lpLogo = new android.widget.LinearLayout.LayoutParams(logoSize, logoSize);
        lpLogo.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        lpLogo.bottomMargin = Math.round(22 * d);
        logo.setImageDrawable(babylonLogoBDrawable(act));
        root.addView(logo, lpLogo);

        android.widget.TextView title = new android.widget.TextView(act);
        title.setText("تحديث مطلوب");
        title.setTextColor(0xFF1F242D);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
        title.setGravity(android.view.Gravity.CENTER);
        root.addView(title);

        android.widget.TextView sub = new android.widget.TextView(act);
        sub.setText("لازم تحدّث التطبيق حتى يكمل يشتغل.");
        sub.setTextColor(0xFF6B7280);
        sub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        sub.setGravity(android.view.Gravity.CENTER);
        android.widget.LinearLayout.LayoutParams lpSub = new android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpSub.topMargin = Math.round(8 * d);
        lpSub.bottomMargin = Math.round(28 * d);
        root.addView(sub, lpSub);

        // بطاقة شنو الجديد (بدون أرقام نسخ)
        android.widget.LinearLayout card = new android.widget.LinearLayout(act);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
        cardBg.setColor(0xFFFFFDF8);
        cardBg.setCornerRadius(20f * d);
        cardBg.setStroke(Math.max(1, Math.round(1.2f * d)), 0xFFE6DEC8);
        card.setBackground(cardBg);
        card.setPadding(Math.round(18 * d), Math.round(16 * d), Math.round(18 * d), Math.round(16 * d));

        android.widget.LinearLayout headRow = new android.widget.LinearLayout(act);
        headRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        headRow.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        headRow.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LTR);

        android.widget.TextView whatsNewLbl = new android.widget.TextView(act);
        whatsNewLbl.setText("شنو الجديد");
        whatsNewLbl.setTextColor(0xFF1F242D);
        whatsNewLbl.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        whatsNewLbl.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        headRow.addView(whatsNewLbl);

        android.widget.ImageView sp = new android.widget.ImageView(act);
        int spSize = Math.round(18 * d);
        android.widget.LinearLayout.LayoutParams lpSp = new android.widget.LinearLayout.LayoutParams(spSize, spSize);
        lpSp.leftMargin = Math.round(6 * d);
        sp.setImageDrawable(babylonSparkleDrawable(act));
        headRow.addView(sp, lpSp);
        card.addView(headRow);

        android.widget.TextView body = new android.widget.TextView(act);
        String cleanNotes = (notesText == null || notesText.trim().isEmpty())
            ? "تحسينات شاملة على الأداء والاستقرار والواجهة."
            : notesText.trim();
        body.setText(cleanNotes);
        body.setTextColor(0xFF4B5563);
        body.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        body.setTextDirection(android.view.View.TEXT_DIRECTION_RTL);
        android.widget.LinearLayout.LayoutParams lpBody = new android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpBody.topMargin = Math.round(8 * d);
        card.addView(body, lpBody);

        android.widget.LinearLayout.LayoutParams lpCard = new android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpCard.bottomMargin = Math.round(22 * d);
        root.addView(card, lpCard);

        // زر واحد إجباري: تحديث الآن (بدون زر لاحقاً)
        final android.widget.Button btn = new android.widget.Button(act);
        btn.setText("تحديث الآن");
        btn.setAllCaps(false);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.drawable.GradientDrawable btnBg = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xFFC59B27, 0xFFAE8419}
        );
        btnBg.setCornerRadius(16f * d);
        btn.setBackground(btnBg);
        btn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                btn.setEnabled(false);
                btn.setText("جاري التحميل...");
                if (onUpdateClick != null) onUpdateClick.run();
            }
        });

        android.widget.LinearLayout.LayoutParams lpBtn = new android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            Math.round(54 * d)
        );
        root.addView(btn, lpBtn);

        sv.addView(root);
        dlg.setContentView(sv);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface dialog, int keyCode, android.view.KeyEvent event) {
                return keyCode == android.view.KeyEvent.KEYCODE_BACK;
            }
        });
        dlg.show();
        return dlg;
    }
}
