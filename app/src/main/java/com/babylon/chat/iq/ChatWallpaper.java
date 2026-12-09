package com.babylon.chat.iq;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.view.Gravity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Local chat wallpaper storage and presentation helpers. */
public final class ChatWallpaper {
    private ChatWallpaper() {}

    private static final String FILE_NAME = "chat_wallpaper.jpg";
    private static final String TEMP_FILE_NAME = "chat_wallpaper.tmp";
    private static final int MAX_DECODE_SIDE = 2048;

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    public static boolean has(Context context) {
        try {
            File f = file(context);
            return f.isFile() && f.length() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Bitmap bitmap(Context context) {
        if (!has(context)) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file(context).getAbsolutePath(), bounds);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(file(context).getAbsolutePath(), options);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Sampled decode keeps large camera photos from consuming excessive memory. */
    private static int sampleSize(int width, int height) {
        int sample = 1;
        int largest = Math.max(width, height);
        while (largest / (sample * 2) >= MAX_DECODE_SIDE) sample *= 2;
        return sample;
    }

    public static Drawable drawable(Context context, boolean dark) {
        Bitmap bitmap = bitmap(context);
        if (bitmap == null) return null;

        BitmapDrawable image = new BitmapDrawable(context.getResources(), bitmap);
        image.setGravity(Gravity.CENTER_CROP);
        // A subtle veil keeps message bubbles and controls readable over bright or busy photos.
        int veilAlpha = dark ? 58 : 20;
        return new LayerDrawable(new Drawable[]{image, new ColorDrawable(Color.argb(veilAlpha, 0, 0, 0))});
    }

    /** Returns an opaque average color for the system-bar background, rather than one corner pixel. */
    public static int barColor(Context context, boolean dark) {
        Bitmap bitmap = bitmap(context);
        if (bitmap == null) return dark ? 0xFF17212B : 0xFFFAF6F3;
        try {
            long red = 0, green = 0, blue = 0;
            int samples = 0;
            for (int y = 0; y < 5; y++) {
                for (int x = 0; x < 5; x++) {
                    int color = bitmap.getPixel((bitmap.getWidth() - 1) * x / 4,
                            (bitmap.getHeight() - 1) * y / 4);
                    red += Color.red(color);
                    green += Color.green(color);
                    blue += Color.blue(color);
                    samples++;
                }
            }
            return Color.rgb((int) (red / samples), (int) (green / samples), (int) (blue / samples));
        } catch (Throwable ignored) {
            return dark ? 0xFF17212B : 0xFFFAF6F3;
        } finally {
            if (!bitmap.isRecycled()) bitmap.recycle();
        }
    }

    public static void remove(Context context) {
        try {
            File f = file(context);
            if (f.exists()) f.delete();
            File tmp = new File(context.getFilesDir(), TEMP_FILE_NAME);
            if (tmp.exists()) tmp.delete();
        } catch (Throwable ignored) {}
    }

    public interface SaveCallback {
        void accept(boolean success);
    }

    public static void saveFromUri(Activity activity, Uri uri, SaveCallback callback) {
        if (activity == null || uri == null) {
            if (callback != null) callback.accept(false);
            return;
        }

        Bitmap bitmap = null;
        try {
            ContentResolver resolver = activity.getContentResolver();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream boundsInput = resolver.openInputStream(uri);
            if (boundsInput == null) throw new IllegalArgumentException("Could not open wallpaper URI");
            try {
                BitmapFactory.decodeStream(boundsInput, null, bounds);
            } finally {
                boundsInput.close();
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException("Invalid wallpaper image");

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            InputStream input = resolver.openInputStream(uri);
            if (input == null) throw new IllegalArgumentException("Could not reopen wallpaper URI");
            try {
                bitmap = BitmapFactory.decodeStream(input, null, options);
            } finally {
                input.close();
            }
            if (bitmap == null) throw new IllegalArgumentException("Invalid wallpaper image");

            File output = file(activity);
            File temporary = new File(activity.getFilesDir(), TEMP_FILE_NAME);
            boolean saved;
            try (FileOutputStream stream = new FileOutputStream(temporary)) {
                saved = bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream);
                stream.flush();
                stream.getFD().sync();
            }
            if (!saved) throw new IllegalStateException("Could not encode wallpaper image");
            if (output.exists() && !output.delete()) throw new IllegalStateException("Could not replace wallpaper");
            if (!temporary.renameTo(output)) throw new IllegalStateException("Could not save wallpaper");
            if (callback != null) callback.accept(has(activity));
        } catch (Throwable error) {
            try { new File(activity.getFilesDir(), TEMP_FILE_NAME).delete(); } catch (Throwable ignored) {}
            if (callback != null) callback.accept(false);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    public static void showOptions(Activity activity, boolean dark,
                                   Runnable chooseWallpaper, Runnable removeWallpaper) {
        if (activity == null) return;
        CharSequence[] items = {"اختيار صورة", "إزالة الصورة"};
        new AlertDialog.Builder(activity)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        if (chooseWallpaper != null) chooseWallpaper.run();
                    } else {
                        if (removeWallpaper != null) removeWallpaper.run();
                        else remove(activity);
                    }
                })
                .show();
    }
}
