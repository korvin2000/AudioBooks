package com.fanok.audiobooks.diagnostics;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Only explicitly reviewed setting keys and canonical values may enter diagnostic output. */
final class SettingsTrace {
    private static final String UNKNOWN = "unknown", REDACTED = "redacted";
    private static final Map<String, Rule> RULES;
    static {
        Map<String, Rule> rules = new HashMap<>();
        for (String key : ("history_procent book_marks_shown toolbar_title toolbar_favorite toolbar_favorite_author "
                + "toolbar_favorite_reader toolbar_share toolbar_speed toolbar_download toolbar_sleep_timer toolbar_car_mode "
                + "toolbar_equalizer toolbar_bookmarks toolbar_settings toolbar_open_site toolbar_main_screen toolbar_refresh "
                + "autoPlayPref reproductionPref chapterButtonsPref seekButtonsPref seekToPausePref rewind_back "
                + "safeNavigationPref scrollToSelectedPref skip_silence auto_export offline search_pref pref_play_last_book "
                + "auto_update flip_pause cutting_file external_widgets pref_error_reports").split(" ")) {
            rules.put(key, v -> v instanceof Boolean ? v.toString() : REDACTED);
        }
        values(rules, "pref_theme", "dark", "light", "black");
        values(rules, "books_adapter_layout_pref", "list", "medium_list", "big_list");
        values(rules, "seek_mode", "smooth", "single", "double");
        values(rules, "seek_step", "10", "20", "30", "45");
        values(rules, "seek_step_short", "5", "10", "15", "20");
        values(rules, "seek_step_long", "30", "45", "60", "90");
        values(rules, "folder_layout", "nested", "flat");
        values(rules, "pref_proxy_mode", "off", "builtin", "auto");
        values(rules, "pref_sort_favorite", "date", "name", "genre", "autor", "artist", "series", "saved");
        values(rules, "pref_start_screen", "0", "1", "2", "3", "4", "5", "6", "7");
        rules.put("pref_font_scale", v -> number(v, 50, 200));
        rules.put("skip_silence_level", v -> number(v, 1, 5));
        rules.put("bufferSize", v -> v instanceof String && ((String) v).matches("[0-9]{1,3}")
                ? number(Integer.valueOf((String) v), 1, 999) : REDACTED);
        RULES = Collections.unmodifiableMap(rules);
    }
    private interface Rule { String normalize(Object value); }
    private static void values(Map<String, Rule> rules, String key, String... allowed) {
        rules.put(key, v -> v instanceof String && Arrays.asList(allowed).contains(v) ? (String) v : REDACTED);
    }
    private static String number(Object v, int lo, int hi) {
        return v instanceof Integer && (Integer) v >= lo && (Integer) v <= hi ? v.toString() : REDACTED;
    }
    private final Map<String, String> previous = new HashMap<>();
    SettingsTrace(Map<String, ?> initial) {
        // Missing storage is reported as unknown, not as an invented or assumed default.
        for (String key : RULES.keySet()) previous.put(key, value(key, initial.get(key)));
    }
    static boolean known(String key) { return RULES.containsKey(key); }
    private static String value(String key, Object raw) { return raw == null ? UNKNOWN : RULES.get(key).normalize(raw); }
    /** Null means an unlisted key or a duplicate observed state. Never retains unlisted values. */
    String changed(String key, Object raw) {
        if (!known(key)) return null;
        String next = value(key, raw), old = previous.put(key, next);
        if (Objects.equals(old, next)) return null;
        return "key=" + key + " old=" + old + " new=" + next;
    }
}
