package com.fanok.audiobooks.service;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class NotificationAudioFocusTest {
    @Test public void defaultRetainsSpeechPause() {
        AudioAttributes attributes = PlaybackSettings.notificationAudioAttributes(false);
        assertEquals(C.USAGE_MEDIA, attributes.usage);
        assertEquals(C.AUDIO_CONTENT_TYPE_SPEECH, attributes.contentType);
    }
    @Test public void optionalDuckingChangesOnlyContentClassification() {
        AudioAttributes original = PlaybackSettings.notificationAudioAttributes(false);
        AudioAttributes duck = PlaybackSettings.notificationAudioAttributes(true);
        assertEquals(C.AUDIO_CONTENT_TYPE_MUSIC, duck.contentType);
        assertEquals(original.usage, duck.usage);
        assertEquals(original.flags, duck.flags);
        assertEquals(original.allowedCapturePolicy, duck.allowedCapturePolicy);
    }
    @Test public void revertingSettingRestoresOriginalAttributes() {
        AudioAttributes original = PlaybackSettings.notificationAudioAttributes(false);
        PlaybackSettings.notificationAudioAttributes(true);
        assertEquals(original, PlaybackSettings.notificationAudioAttributes(false));
    }
}
