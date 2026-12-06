package com.fanok.audiobooks.pojo;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.android_equalizer.EqualizerModel;
import com.fanok.audiobooks.android_equalizer.Settings;
import com.fanok.audiobooks.service.BalanceAudioProcessor;
import com.fanok.audiobooks.service.Checkpoint;
import com.google.gson.Gson;

public class StorageUtil {
    /** The preferences file of the checkpoints, speed and equalizer. */
    public static final String STORAGE = "STORAGE";

    /** Keys through which the player once received the chapter list and play state; dropped on the next checkpoint. */
    private static final String[] LEGACY_PLAYBACK_KEYS = {"audioArrayList", "audioIndex", "urlBook", "imageUrl", "timeStart"};
    /** The URL of the book whose checkpoint was last written while it played. */
    private static final String KEY_LAST_PLAYED = "checkpoint_last_played";
    /** Prefix of when a book's checkpoint was last written while it played (Загруженные «По дате прослушивания»). */
    private static final String KEY_PLAYED_AT = "played_at:";

    private SharedPreferences preferences;

    private final Context context;

    public StorageUtil(Context context) {
        this.context = context;
        this.preferences = context.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
    }

    /**
     * Writes the checkpoint as one record, under its book and as the latest one; {@code playing}: its book is also the
     * one played last ({@link #loadLastPlayedUrl}).
     */
    public void storeCheckpoint(@NonNull Checkpoint checkpoint, boolean playing, boolean synchronous) {
        Checkpoint stored = loadCheckpoint(checkpoint.bookUrl);
        // a pause or stop at the same place keeps when it was reached: it must not outrank a later place elsewhere
        String value = (checkpoint.equals(stored) ? stored : checkpoint).serialize();
        SharedPreferences.Editor editor = preferences.edit()
                .putString(Checkpoint.key(checkpoint.bookUrl), value)
                .putString(Checkpoint.KEY_LAST, value);
        if (playing) {
            editor.putString(KEY_LAST_PLAYED, checkpoint.bookUrl)
                    .putLong(KEY_PLAYED_AT + checkpoint.bookUrl, System.currentTimeMillis());
        }
        for (String legacy : LEGACY_PLAYBACK_KEYS) {
            editor.remove(legacy);
        }
        if (synchronous) {
            editor.commit();
        } else {
            editor.apply();
        }
    }

    /** @return the checkpoint of {@code bookUrl}, or null when none was written */
    @Nullable
    public Checkpoint loadCheckpoint(@NonNull String bookUrl) {
        Checkpoint checkpoint = Checkpoint.parse(preferences.getString(Checkpoint.key(bookUrl), null));
        return checkpoint != null && checkpoint.bookUrl.equals(bookUrl) ? checkpoint : null;
    }

    /** @return when the book was last heard (epoch ms), or -1 when not since this was kept */
    public long loadPlayedAt(@NonNull String bookUrl) {
        return preferences.getLong(KEY_PLAYED_AT + bookUrl, -1);
    }

    /** @return the most recently written checkpoint, or null */
    @Nullable
    public Checkpoint loadLastCheckpoint() {
        return Checkpoint.parse(preferences.getString(Checkpoint.KEY_LAST, null));
    }

    /**
     * @return the book last checkpointed while it played, or null: «Слушать последнюю книгу» resumes it, not one only
     * opened (loaded paused) since. Until the key was ever written (right after an update that brought it) the book of
     * {@link #loadLastCheckpoint} stands in; once it exists there is no fallback.
     */
    @Nullable
    public String loadLastPlayedUrl() {
        if (!preferences.contains(KEY_LAST_PLAYED)) {
            Checkpoint last = loadLastCheckpoint();
            return last == null ? null : last.bookUrl;
        }
        return preferences.getString(KEY_LAST_PLAYED, null);
    }

    public void storeCountAudioListnered(int count) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("countAudioListnered", count);
        editor.apply();
    }

    public int loadCountAudioListnered() {
        return preferences.getInt("countAudioListnered", 0);
    }

    public void storeCountAudioListneredForRating(int count) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("countAudioListneredForRating", count);
        editor.apply();
    }

    public int loadCountAudioListneredForRating() {
        return preferences.getInt("countAudioListneredForRating", 0);
    }

    public void storeShowRating(boolean b) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("showRating", b);
        editor.apply();
    }

    public boolean loadShowRating() {
        return preferences.getBoolean("showRating", true);
    }

    public void storeBattaryOptimizeDisenbled(boolean b) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("battaryOptimizeDisenbled", b);
        editor.apply();
    }

    public boolean loadBattaryOptimizeDisenbled() {
        preferences = context.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
        return preferences.getBoolean("battaryOptimizeDisenbled", false);
    }

    public void storeSpeed(float speed) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putFloat("speed", speed);
        editor.apply();
    }

    public float loadSpeed() {
        preferences = context.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
        return preferences.getFloat("speed", 1);
    }

    public void saveEqualizerSettings() {
        if (Settings.equalizerModel != null) {
            EqualizerSettings settings = new EqualizerSettings();
            settings.bassStrength = Settings.equalizerModel.getBassStrength();
            settings.presetPos = Settings.equalizerModel.getPresetPos();
            settings.reverbPreset = Settings.equalizerModel.getReverbPreset();
            settings.seekbarpos = Settings.equalizerModel.getSeekbarpos();
            settings.equalizerEnabled = Settings.isEqualizerEnabled;
            settings.balance = Settings.balance;
            settings.nightSound = Settings.nightSound;
            settings.boost = Settings.boost;

            Gson gson = new Gson();
            preferences.edit()
                    .putString("equalizer", gson.toJson(settings))
                    .apply();
        }
    }

    public void loadEqualizerSettings() {

        Gson gson = new Gson();
        EqualizerSettings settings = gson.fromJson(preferences.getString("equalizer", "{}"),
                EqualizerSettings.class);
        if (settings == null) {
            settings = new EqualizerSettings();
        }
        EqualizerModel model = new EqualizerModel();
        model.setBassStrength(settings.bassStrength);
        model.setPresetPos(settings.presetPos);
        model.setReverbPreset(settings.reverbPreset);
        model.setSeekbarpos(settings.seekbarpos);
        model.setEqualizerEnabled(settings.equalizerEnabled);

        Settings.isEqualizerReloaded = true;
        Settings.isEqualizerEnabled = settings.equalizerEnabled;
        Settings.bassStrength = settings.bassStrength;
        Settings.presetPos = settings.presetPos;
        Settings.reverbPreset = settings.reverbPreset;
        Settings.seekbarpos = settings.seekbarpos;
        Settings.balance = settings.balance;
        Settings.nightSound = settings.nightSound;
        Settings.boost = Math.max(0, Math.min(BalanceAudioProcessor.BOOST_MAX, settings.boost));
        Settings.equalizerModel = model;
        //the sink's own sound plays what was loaded at once, with the equalizer off too: what the dialog shows is heard
        BalanceAudioProcessor.setBalance(settings.balance);
        BalanceAudioProcessor.setBoost(Settings.boost);
        BalanceAudioProcessor.setNightSound(settings.nightSound);
        Settings.applyBass(settings.bassStrength);
    }
}
