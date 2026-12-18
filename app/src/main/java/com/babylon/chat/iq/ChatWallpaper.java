package com.babylon.chat.iq;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.BitmapShader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import com.google.firebase.auth.FirebaseAuth;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Local chat wallpaper storage and presentation helpers. */
public final class ChatWallpaper {
    private ChatWallpaper() {}

    private static final String FILE_NAME = "chat_wallpaper.jpg";
    private static final String TEMP_FILE_NAME = "chat_wallpaper.tmp";
    private static final int MAX_DECODE_SIDE = 2048;

    private static String uidScope() {
        try {
            String uid = FirebaseAuth.getInstance().getUid();
            if (uid == null) return "guest";
            String clean = uid.trim().replaceAll("[^A-Za-z0-9._-]", "_");
            return clean.isEmpty() ? "guest" : clean;
        } catch (Throwable ignored) {
            return "guest";
        }
    }

    private static File dir(Context context) {
        File d = new File(new File(context.getFilesDir(), "wallpapers"), uidScope());
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File file(Context context) {
        return new File(dir(context), FILE_NAME);
    }

    private static File tempFile(Context context) {
        return new File(dir(context), TEMP_FILE_NAME);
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
        return bitmap == null ? null : new WallpaperDrawable(bitmap, dark);
    }

    /** Drawable deliberately has no intrinsic dimensions, so a tall photo cannot expand wrap-content previews. */
    private static final class WallpaperDrawable extends Drawable {
        private final Bitmap bitmap;
        private final BitmapShader shader;
        private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shaderMatrix = new Matrix();
        private final int veilAlpha;

        WallpaperDrawable(Bitmap bitmap, boolean dark) {
            this.bitmap = bitmap;
            this.shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            this.imagePaint.setShader(shader);
            this.veilAlpha = dark ? 58 : 20;
            this.veilPaint.setColor(Color.BLACK);
            this.veilPaint.setAlpha(veilAlpha);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty() || bitmap.isRecycled()) return;
            float scale = Math.max(bounds.width() / (float) bitmap.getWidth(),
                    bounds.height() / (float) bitmap.getHeight());
            float dx = bounds.left + (bounds.width() - bitmap.getWidth() * scale) / 2f;
            float dy = bounds.top + (bounds.height() - bitmap.getHeight() * scale) / 2f;
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(dx, dy);
            shader.setLocalMatrix(shaderMatrix);
            canvas.drawRect(bounds, imagePaint);
            canvas.drawRect(bounds, veilPaint);
        }

        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
        @Override public void setAlpha(int alpha) {
            imagePaint.setAlpha(alpha);
            veilPaint.setAlpha(veilAlpha * alpha / 255);
            invalidateSelf();
        }
        @Override public void setColorFilter(ColorFilter colorFilter) {
            imagePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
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
            File tmp = tempFile(context);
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
            File temporary = tempFile(activity);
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
            try { tempFile(activity).delete(); } catch (Throwable ignored) {}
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
