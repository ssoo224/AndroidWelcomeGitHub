package com.babylon.chat.iq;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * استوديو صور حقيقي داخل التطبيق (مثل تيليجرام) بدل منتقي صور جوجل:
 * شبكة مصغّرات سريعة، ألبومات الجهاز، وفيديوهات (إن طُلبت) مع مدتها.
 * يُرجع الاختيار كـ Intent.getData() فتعمل معه كل معالجات onActivityResult القديمة كما هي.
 */
public class GalleryActivity extends Activity {

    static final String EXTRA_VIDEO = "gal_video";
    private static final int REQ_PERM = 31;

    /** يفتح الاستوديو؛ النتيجة تصل لـonActivityResult(requestCode) بـdata.getData(). */
    static void pick(Activity from, int requestCode, boolean allowVideo) {
        from.startActivityForResult(new Intent(from, GalleryActivity.class).putExtra(EXTRA_VIDEO, allowVideo), requestCode);
    }

    private static final class Item {
        long id, date, dur, bucket;
        boolean vid;
        String bname;
    }

    private static final class Album {
        long id;
        String name;
        int count;
    }

    private boolean dark, allowVideo, loaded;
    private UiKit.Pal p;
    private RecyclerView grid;
    private TextView albumBtn, msg, msgBtn, msgBtn2, banner;
    private FrameLayout content;
    private int cell, thumbPx;
    private final ArrayList<Item> all = new ArrayList<>();
    private ArrayList<Item> shown = new ArrayList<>();
    private final ArrayList<Album> albums = new ArrayList<>();
    private long curBucket = 0L;   // 0 = كل الصور
    private LruCache<Long, Bitmap> cache;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private RecyclerView.Adapter<VH> adapter;

    // ------------------------------------------------------------------ الإنشاء
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dark = AuthTheme.isDark(this);
        p = new UiKit.Pal(dark);
        allowVideo = getIntent().getBooleanExtra(EXTRA_VIDEO, false);
        UiKit.immersive(this, dark);

        int sw = getResources().getDisplayMetrics().widthPixels;
        int cols = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density >= 600 ? 4 : 3;
        cell = sw / cols;
        thumbPx = Math.min(512, Math.round(cell * 1.2f));
        cache = new LruCache<Long, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 8)) {
            @Override protected int sizeOf(Long k, Bitmap v) { return v.getByteCount(); }
        };

        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(p.bg);
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // ---- الشريط العلوي: إغلاق يساراً + اختيار الألبوم يميناً
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6), UiKit.dp(this, 10), UiKit.dp(this, 6));
        TextView close = UiKit.text(this, "✕", 20, p.ink, true);
        close.setBackground(UiKit.shape(this, p.surface, 22, p.border, 1.2f));
        close.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(close, new LinearLayout.LayoutParams(UiKit.dp(this, 44), UiKit.dp(this, 44)));
        albumBtn = UiKit.text(this, allowVideo ? "كل الوسائط ▾" : "كل الصور ▾", 17, p.ink, true);
        albumBtn.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        albumBtn.setPadding(UiKit.dp(this, 12), 0, UiKit.dp(this, 12), 0);
        albumBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showAlbums(); } });
        top.addView(albumBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // ---- شريط «وصول محدود» (أندرويد 14)
        banner = UiKit.text(this, "الاستوديو يعرض الصور التي سمحت بها فقط — اضغط للسماح بالكل", 13, 0xFFFFFFFF, true);
        banner.setBackground(UiKit.shape(this, UiKit.GOLD, 0, 0, 0));
        banner.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        banner.setVisibility(View.GONE);
        banner.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestPermissions(neededPerms(), REQ_PERM); }
        });
        col.addView(banner, new LinearLayout.LayoutParams(-1, -2));

        content = new FrameLayout(this);
        col.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        grid = new RecyclerView(this);
        grid.setLayoutManager(new GridLayoutManager(this, cols));
        grid.setHasFixedSize(true);
        grid.setClipToPadding(false);
        grid.setItemAnimator(null);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        // ---- رسالة الحالة (لا صلاحية / فارغ) + زرّان
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(UiKit.dp(this, 32), 0, UiKit.dp(this, 32), 0);
        msg = UiKit.text(this, "", 15.5f, p.muted, false);
        msg.setLineSpacing(0, 1.3f);
        box.addView(msg, new LinearLayout.LayoutParams(-1, -2));
        msgBtn = UiKit.goldBtn(this, "السماح بالوصول للصور");
        LinearLayout.LayoutParams mb = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 48));
        mb.topMargin = UiKit.dp(this, 18);
        box.addView(msgBtn, mb);
        msgBtn2 = UiKit.outBtn(this, "فتح إعدادات التطبيق", p);
        LinearLayout.LayoutParams mb2 = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 48));
        mb2.topMargin = UiKit.dp(this, 10);
        box.addView(msgBtn2, mb2);
        box.setVisibility(View.GONE);
        box.setTag("state");
        content.addView(box, new FrameLayout.LayoutParams(-1, -1));
        msgBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestPermissions(neededPerms(), REQ_PERM); }
        });
        msgBtn2.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                } catch (Throwable ignored) { }
            }
        });

        setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                col.setPadding(0, ins.getSystemWindowInsetTop(), 0, 0);
                grid.setPadding(0, 0, 0, ins.getSystemWindowInsetBottom());
                return ins;
            }
        });

        if (hasAccess()) loadAll();
        else requestPermissions(neededPerms(), REQ_PERM);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!loaded && hasAccess()) loadAll();   // رجع من إعدادات التطبيق بعد السماح
    }

    @Override protected void onDestroy() {
        pool.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ الصلاحيات
    private String[] neededPerms() {
        if (Build.VERSION.SDK_INT >= 34) {
            return allowVideo
                    ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                    : new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return allowVideo
                    ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO}
                    : new String[]{Manifest.permission.READ_MEDIA_IMAGES};
        }
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private boolean granted(String perm) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean fullAccess() {
        if (Build.VERSION.SDK_INT >= 33) return granted(Manifest.permission.READ_MEDIA_IMAGES) && (!allowVideo || granted(Manifest.permission.READ_MEDIA_VIDEO));
        return granted(Manifest.permission.READ_EXTERNAL_STORAGE);
    }

    private boolean hasAccess() {
        if (fullAccess()) return true;
        if (Build.VERSION.SDK_INT >= 34) return granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        if (Build.VERSION.SDK_INT >= 33) return granted(Manifest.permission.READ_MEDIA_IMAGES) || (allowVideo && granted(Manifest.permission.READ_MEDIA_VIDEO));
        return false;
    }

    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        super.onRequestPermissionsResult(rc, perms, res);
        if (rc != REQ_PERM) return;
        if (hasAccess()) loadAll();
        else showState("لازم تسمح للتطبيق بالوصول للصور حتى تظهر الاستوديو.\nإذا ما ظهر طلب الإذن، افتح إعدادات التطبيق وفعّل الصور والوسائط.", true);
    }

    private void showState(String text, boolean withButtons) {
        View st = content.findViewWithTag("state");
        if (st == null) return;
        msg.setText(text);
        msgBtn.setVisibility(withButtons ? View.VISIBLE : View.GONE);
        msgBtn2.setVisibility(withButtons ? View.VISIBLE : View.GONE);
        st.setVisibility(View.VISIBLE);
        grid.setVisibility(View.GONE);
    }

    private void hideState() {
        View st = content.findViewWithTag("state");
        if (st != null) st.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ قراءة الصور
    private void loadAll() {
        loaded = true;
        hideState();
        banner.setVisibility(Build.VERSION.SDK_INT >= 34 && !fullAccess() ? View.VISIBLE : View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                final ArrayList<Item> list = new ArrayList<>();
                try {
                    query(list, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false);
                    if (allowVideo) query(list, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true);
                } catch (Throwable ignored) { }
                Collections.sort(list, new Comparator<Item>() {
                    @Override public int compare(Item a, Item b) { return Long.compare(b.date, a.date); }
                });
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        all.clear();
                        all.addAll(list);
                        buildAlbums();
                        applyFilter();
                    }
                });
            }
        }).start();
    }

    private void query(ArrayList<Item> out, Uri uri, boolean video) {
        String[] proj = video
                ? new String[]{"_id", "bucket_id", "bucket_display_name", "date_added", "duration"}
                : new String[]{"_id", "bucket_id", "bucket_display_name", "date_added"};
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, proj, null, null, "date_added DESC");
            if (c == null) return;
            while (c.moveToNext()) {
                Item it = new Item();
                it.id = c.getLong(0);
                it.bucket = c.getLong(1);
                it.bname = c.getString(2);
                it.date = c.getLong(3);
                it.vid = video;
                it.dur = video ? c.getLong(4) : 0L;
                out.add(it);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static String niceName(String n) {
        if (n == null || n.isEmpty()) return "غير معروف";
        String l = n.toLowerCase(Locale.US);
        if (l.equals("camera")) return "الكاميرا";
        if (l.equals("screenshots") || l.equals("screenshot")) return "لقطات الشاشة";
        if (l.equals("download") || l.equals("downloads")) return "التنزيلات";
        if (l.equals("pictures")) return "الصور";
        return n;
    }

    private void buildAlbums() {
        LinkedHashMap<Long, Album> m = new LinkedHashMap<>();
        for (Item it : all) {
            Album a = m.get(it.bucket);
            if (a == null) { a = new Album(); a.id = it.bucket; a.name = niceName(it.bname); m.put(it.bucket, a); }
            a.count++;
        }
        albums.clear();
        albums.addAll(m.values());
        Collections.sort(albums, new Comparator<Album>() {
            @Override public int compare(Album a, Album b) { return Integer.compare(b.count, a.count); }
        });
    }

    private void applyFilter() {
        ArrayList<Item> out = new ArrayList<>();
        for (Item it : all) if (curBucket == 0L || it.bucket == curBucket) out.add(it);
        shown = out;
        String name = allowVideo ? "كل الوسائط" : "كل الصور";
        for (Album a : albums) if (a.id == curBucket) name = a.name;
        albumBtn.setText(name + " ▾");
        adapter.notifyDataSetChanged();
        grid.scrollToPosition(0);
        if (shown.isEmpty()) showState("لا توجد صور على هذا الجهاز", false);
        else hideState();
    }

    private void showAlbums() {
        if (albums.isEmpty()) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.shape(this, p.surface, 22, p.border, 1.2f));
        card.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 8));
        card.addView(UiKit.text(this, "اختر ألبوماً", 17, p.ink, true), new LinearLayout.LayoutParams(-1, UiKit.dp(this, 40)));

        ScrollView sv = new UiKit.MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.6f));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        card.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        addAlbumRow(list, dlg, 0L, allowVideo ? "كل الوسائط" : "كل الصور", all.size());
        for (Album a : albums) addAlbumRow(list, dlg, a.id, a.name, a.count);

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - UiKit.dp(this, 48), UiKit.dp(this, 340)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
        }
        dlg.show();
    }

    private void addAlbumRow(LinearLayout list, final Dialog dlg, final long id, String name, int count) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(this, 14), 0, UiKit.dp(this, 14), 0);
        boolean sel = id == curBucket;
        TextView cnt = UiKit.text(this, String.valueOf(count), 13, p.muted, false);
        row.addView(cnt, new LinearLayout.LayoutParams(-2, -2));
        TextView nm = UiKit.text(this, name, 15.5f, sel ? p.goldText : p.ink, sel);
        nm.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        row.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { curBucket = id; dlg.dismiss(); applyFilter(); }
        });
        list.addView(row, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 50)));
    }

    // ------------------------------------------------------------------ الشبكة
    private static final class VH extends RecyclerView.ViewHolder {
        final ImageView iv;
        final TextView badge;
        VH(View v, ImageView i, TextView b) { super(v); iv = i; badge = b; }
    }

    private final class Adapter extends RecyclerView.Adapter<VH> {
        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            FrameLayout w = new FrameLayout(GalleryActivity.this);
            w.setLayoutParams(new RecyclerView.LayoutParams(cell, cell));
            ImageView iv = new ImageView(GalleryActivity.this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(p.field);
            int m = UiKit.dp(GalleryActivity.this, 1);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -1);
            ip.setMargins(m, m, m, m);
            w.addView(iv, ip);
            TextView badge = UiKit.text(GalleryActivity.this, "", 11, 0xFFFFFFFF, true);
            badge.setBackground(UiKit.shape(GalleryActivity.this, 0x99000000, 8, 0, 0));
            badge.setPadding(UiKit.dp(GalleryActivity.this, 6), UiKit.dp(GalleryActivity.this, 2), UiKit.dp(GalleryActivity.this, 6), UiKit.dp(GalleryActivity.this, 2));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
            bp.setMargins(UiKit.dp(GalleryActivity.this, 6), 0, 0, UiKit.dp(GalleryActivity.this, 6));
            w.addView(badge, bp);
            return new VH(w, iv, badge);
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            final Item it = shown.get(pos);
            final long key = it.id * 2L + (it.vid ? 1L : 0L);
            h.iv.setTag(key);
            Bitmap bm = cache.get(key);
            if (bm != null) h.iv.setImageBitmap(bm);
            else { h.iv.setImageDrawable(null); loadThumb(it, key, h.iv); }
            if (it.vid) { h.badge.setVisibility(View.VISIBLE); h.badge.setText(fmtDur(it.dur)); }
            else h.badge.setVisibility(View.GONE);
            h.itemView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { choose(it); }
            });
        }

        @Override public int getItemCount() { return shown.size(); }
    }

    private static String fmtDur(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private Uri uriOf(Item it) {
        return ContentUris.withAppendedId(it.vid ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.id);
    }

    private void loadThumb(final Item it, final long key, final ImageView iv) {
        try {
            pool.execute(new Runnable() {
                @Override public void run() {
                    final Bitmap b = makeThumb(it);
                    if (b == null) return;
                    cache.put(key, b);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            Object tag = iv.getTag();
                            if (tag instanceof Long && ((Long) tag).longValue() == key) iv.setImageBitmap(b);
                        }
                    });
                }
            });
        } catch (Throwable ignored) { }
    }

    private Bitmap makeThumb(Item it) {
        ContentResolver cr = getContentResolver();
        try {
            if (Build.VERSION.SDK_INT >= 29) return cr.loadThumbnail(uriOf(it), new Size(thumbPx, thumbPx), null);
            if (it.vid) return MediaStore.Video.Thumbnails.getThumbnail(cr, it.id, MediaStore.Video.Thumbnails.MINI_KIND, null);
            return MediaStore.Images.Thumbnails.getThumbnail(cr, it.id, MediaStore.Images.Thumbnails.MINI_KIND, null);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ الاختيار
    private void choose(Item it) {
        setResult(RESULT_OK, new Intent().setData(uriOf(it)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }
}
