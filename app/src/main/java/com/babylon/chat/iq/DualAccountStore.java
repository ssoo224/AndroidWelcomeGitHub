package com.babylon.chat.iq;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public final class DualAccountStore {
    public static final int MAX_ACCOUNTS = 2;
    private static final String PREF = "babylon_dual_accounts_v1";
    private static final String KEY_LIST = "accounts_json";
    private static final String KEY_ACTIVE = "active_uid";

    public static final class Slot {
        public final String uid;
        public final String name;
        public final String handle;
        public final String photo;
        public final boolean verified;
        public final String token;
        public final String sessionJson;
        public final String customToken;

        public Slot(String uid, String name, String handle, String photo, boolean verified, String token, String sessionJson) {
            this(uid, name, handle, photo, verified, token, sessionJson, "");
        }
        public Slot(String uid, String name, String handle, String photo, boolean verified, String token, String sessionJson, String customToken) {
            this.uid = uid == null ? "" : uid.trim();
            this.name = name == null ? "" : name.trim();
            this.handle = handle == null ? "" : handle.trim();
            this.photo = photo == null ? "" : photo.trim();
            this.verified = verified;
            this.token = token == null ? "" : token;
            this.sessionJson = sessionJson == null ? "" : sessionJson;
            this.customToken = customToken == null ? "" : customToken;
        }

        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("uid", uid);
            o.put("name", name);
            o.put("handle", handle);
            o.put("photo", photo);
            o.put("verified", verified);
            o.put("token", token);
            o.put("sessionJson", sessionJson);
            o.put("customToken", customToken);
            return o;
        }

        public static Slot fromJson(JSONObject o) {
            return new Slot(
                o.optString("uid", ""),
                o.optString("name", ""),
                o.optString("handle", ""),
                o.optString("photo", ""),
                o.optBoolean("verified", false),
                o.optString("token", ""),
                o.optString("sessionJson", ""),
                o.optString("customToken", "")
            );
        }
    }

    private DualAccountStore() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Slot> list(Context ctx) {
        List<Slot> out = new ArrayList<>();
        try {
            String raw = prefs(ctx).getString(KEY_LIST, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && out.size() < MAX_ACCOUNTS; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    Slot s = Slot.fromJson(o);
                    if (!s.uid.isEmpty()) out.add(s);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static String activeUid(Context ctx) {
        return prefs(ctx).getString(KEY_ACTIVE, "");
    }

    public static boolean canAddMore(Context ctx) {
        return list(ctx).size() < MAX_ACCOUNTS;
    }

    public static boolean saveOrUpdate(Context ctx, Slot incoming, boolean setActive) {
        if (incoming == null || incoming.uid.isEmpty()) return false;
        List<Slot> cur = list(ctx);
        List<Slot> next = new ArrayList<>();
        boolean replaced = false;
        for (Slot s : cur) {
            if (s.uid.equals(incoming.uid)) {
                String p = !incoming.photo.isEmpty() ? incoming.photo : s.photo;
                boolean v = incoming.verified || s.verified;
                next.add(new Slot(incoming.uid, incoming.name, incoming.handle, p, v, incoming.token, incoming.sessionJson, incoming.customToken));
                replaced = true;
            } else {
                next.add(s);
            }
        }
        if (!replaced) {
            if (next.size() >= MAX_ACCOUNTS) return false;
            next.add(incoming);
        }
        return write(ctx, next, setActive ? incoming.uid : activeUid(ctx));
    }

    public static Slot removeAndPickNext(Context ctx, String uid) {
        List<Slot> cur = list(ctx);
        List<Slot> next = new ArrayList<>();
        for (Slot s : cur) {
            if (!s.uid.equals(uid)) next.add(s);
        }
        Slot fallback = next.isEmpty() ? null : next.get(0);
        write(ctx, next, fallback == null ? "" : fallback.uid);
        return fallback;
    }

    private static boolean write(Context ctx, List<Slot> items, String active) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size() && i < MAX_ACCOUNTS; i++) {
                arr.put(items.get(i).toJson());
            }
            prefs(ctx).edit()
                .putString(KEY_LIST, arr.toString())
                .putString(KEY_ACTIVE, active == null ? "" : active)
                .apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
