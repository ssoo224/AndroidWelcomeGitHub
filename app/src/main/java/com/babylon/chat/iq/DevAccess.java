package com.babylon.chat.iq;

import java.util.Locale;

/** المطوّرون يُحدَّدون بالإيميل فقط (لا بالمعرّف ولا باسم المستخدم). */
final class DevAccess {
    private DevAccess() { }

    private static final String[] DEV_EMAILS = {
            "hamodeygame45@gmail.com",
            "anldheb429@gmail.com"
    };

    static boolean isDevEmail(String email) {
        if (email == null) return false;
        String e = email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) return false;
        for (String d : DEV_EMAILS) if (d.equals(e)) return true;
        return false;
    }
}
