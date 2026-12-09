package com.babylon.chat.iq;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Local chat wallpaper storage used by the chat UI. */
public final class ChatWallpaper {
    private ChatWallpaper() {}

    private static final String FILE_NAME = "chat_wallpaper.jpg";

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
            return BitmapFactory.decodeFile(file(context).getAbsolutePath());
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Drawable drawable(Context context, boolean dark) {
        Bitmap bitmap = bitmap(context);
        if (bitmap == null) return null;
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    public static int barColor(Context context, boolean dark) {
        Bitmap bitmap = bitmap(context);
        if (bitmap == null) return dark ? 0xFF17212B : 0xFFFAF6F3;
        try {
            int c = bitmap.getPixel(0, 0);
            return (0xFF000000) | (c & 0x00FFFFFF);
        } catch (Throwable ignored) {
            return dark ? 0xFF17212B : 0xFFFAF6F3;
        }
    }

    public static void remove(Context context) {
        try {
            File f = file(context);
            if (f.exists()) f.delete();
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

        try {
            ContentResolver resolver = activity.getContentResolver();
            InputStream input = resolver.openInputStream(uri);
            if (input == null) throw new IllegalArgumentException("Could not open wallpaper URI");

            Bitmap bitmap;
            try {
                bitmap = BitmapFactory.decodeStream(input);
            } finally {
                input.close();
            }
            if (bitmap == null) throw new IllegalArgumentException("Invalid wallpaper image");

            File output = file(activity);
            FileOutputStream stream = new FileOutputStream(output);
            boolean saved;
            try {
                saved = bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream);
                stream.flush();
            } finally {
                stream.close();
            }
            if (callback != null) callback.accept(saved && has(activity));
        } catch (Throwable error) {
            if (callback != null) callback.accept(false);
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
