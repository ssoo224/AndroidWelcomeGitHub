package com.babylon.chat.iq;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public final class ChatEnhancementsStore {
    public static final int MAX_PINS = 3;
    private static final String PREF = "babylon_chat_enhancements_v1";
    private static final String KEY_PINS = "pinned_chats";
    private static final String KEY_MUTE = "mute_until_json";
    private static final String KEY_DRAFTS = "drafts_json";

    private ChatEnhancementsStore() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<String> getPinned(Context ctx) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_PINS, "[]"));
            for (int i = 0; i < arr.length() && out.size() < MAX_PINS; i++) {
                String id = arr.optString(i, "").trim();
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static boolean isPinned(Context ctx, String chatId) {
        if (chatId == null) return false;
        return getPinned(ctx).contains(chatId.trim());
    }

    public static boolean togglePin(Context ctx, String chatId) {
        if (chatId == null || chatId.trim().isEmpty()) return false;
        String id = chatId.trim();
        List<String> pins = getPinned(ctx);
        boolean pinnedNow;
        if (pins.contains(id)) {
            pins.remove(id);
            pinnedNow = false;
        } else {
            if (pins.size() >= MAX_PINS) return false;
            pins.add(0, id);
            pinnedNow = true;
        }
        JSONArray arr = new JSONArray();
        for (String p : pins) arr.put(p);
        prefs(ctx).edit().putString(KEY_PINS, arr.toString()).apply();
        return pinnedNow;
    }

    public static void setMuteForHours(Context ctx, String chatId, int hours) {
        if (chatId == null || chatId.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_MUTE, "{}"));
            if (hours <= 0) {
                obj.remove(chatId.trim());
            } else {
                long until = System.currentTimeMillis() + (hours * 3600L * 1000L);
                obj.put(chatId.trim(), until);
            }
            prefs(ctx).edit().putString(KEY_MUTE, obj.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static long getMuteUntil(Context ctx, String chatId) {
        if (chatId == null || chatId.trim().isEmpty()) return 0L;
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_MUTE, "{}"));
            long until = obj.optLong(chatId.trim(), 0L);
            if (until > 0L && until <= System.currentTimeMillis()) {
                obj.remove(chatId.trim());
                prefs(ctx).edit().putString(KEY_MUTE, obj.toString()).apply();
                return 0L;
            }
            return until;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static boolean isMuted(Context ctx, String chatId) {
        return getMuteUntil(ctx, chatId) > System.currentTimeMillis();
    }

    public static String muteLabel(Context ctx, String chatId) {
        long until = getMuteUntil(ctx, chatId);
        long remMs = until - System.currentTimeMillis();
        if (remMs <= 0L) return "";
        long mins = Math.max(1L, remMs / 60000L);
        if (mins < 60L) return "مكتوم " + mins + " د";
        long hrs = mins / 60L;
        return hrs < 24L ? ("مكتوم " + hrs + " س") : ("مكتوم " + (hrs / 24L) + " ي");
    }

    public static void saveDraft(Context ctx, String chatId, String text) {
        if (chatId == null || chatId.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_DRAFTS, "{}"));
            String clean = text == null ? "" : text.trim();
            if (clean.isEmpty()) obj.remove(chatId.trim());
            else obj.put(chatId.trim(), clean);
            prefs(ctx).edit().putString(KEY_DRAFTS, obj.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static String getDraft(Context ctx, String chatId) {
        if (chatId == null || chatId.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_DRAFTS, "{}"));
            return obj.optString(chatId.trim(), "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static final String KEY_RECEIPTS = "receipt_ticks_json";

    public static void saveReceiptCache(Context ctx, String chatId, String ticks) {
        if (ctx == null || chatId == null || chatId.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_RECEIPTS, "{}"));
            if (ticks == null || ticks.isEmpty()) obj.remove(chatId.trim());
            else obj.put(chatId.trim(), ticks);
            prefs(ctx).edit().putString(KEY_RECEIPTS, obj.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static String getReceiptCache(Context ctx, String chatId) {
        if (ctx == null || chatId == null || chatId.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(prefs(ctx).getString(KEY_RECEIPTS, "{}"));
            return obj.optString(chatId.trim(), "");
        } catch (Throwable ignored) {
            return "";
        }
    }
}
