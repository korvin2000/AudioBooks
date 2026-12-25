package com.fanok.audiobooks.diagnostics;

import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class SettingsTraceTest {
    @Test public void actualBooleanChangesAndUnknownAreAccurate() {
        Map<String,Object> initial = new HashMap<>();
        initial.put("offline", false);
        SettingsTrace trace = new SettingsTrace(initial);
        assertEquals("key=offline old=false new=true", trace.changed("offline", true));
        assertNull(trace.changed("offline", true));
        assertEquals("key=offline old=true new=unknown", trace.changed("offline", null));
        assertEquals("key=skip_silence old=unknown new=true", trace.changed("skip_silence", true));
    }
    @Test public void valuesAreCanonicalAndBounded() {
        SettingsTrace trace = new SettingsTrace(new HashMap<>());
        assertEquals("key=pref_theme old=unknown new=dark", trace.changed("pref_theme", "dark"));
        assertEquals("key=pref_theme old=dark new=redacted", trace.changed("pref_theme", "https://secret.example"));
        assertEquals("key=pref_font_scale old=unknown new=150", trace.changed("pref_font_scale", 150));
        assertEquals("key=pref_font_scale old=150 new=redacted", trace.changed("pref_font_scale", 99999));
        assertEquals("key=bufferSize old=unknown new=120", trace.changed("bufferSize", "120"));
        assertEquals("key=bufferSize old=120 new=redacted", trace.changed("bufferSize", "user secret"));
    }
    @Test public void unlistedKeysNeverEnterOutput() {
        Map<String,Object> initial = new HashMap<>();
        initial.put("arbitrary.private.key", "sensitive initial");
        SettingsTrace trace = new SettingsTrace(initial);
        assertFalse(SettingsTrace.known("parentalControl"));
        assertNull(trace.changed("parentalControl", "1234"));
        assertNull(trace.changed("pref_proxy_custom", "https://user:pass@host"));
        assertNull(trace.changed("arbitrary.private.key", "sensitive new"));
        assertNull(trace.changed(null, "private"));
    }
}
