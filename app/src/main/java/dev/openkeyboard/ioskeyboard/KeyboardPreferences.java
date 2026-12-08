package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Process-wide cached user preferences for keyboard feel, feedback, height, and input aids.
 * Reads happen purely from volatile fields in memory (zero SharedPreferences I/O on keystrokes).
 */
final class KeyboardPreferences {
    enum HapticStrength {
        OFF,
        LIGHT,
        MEDIUM
    }

    enum HeightPreset {
        COMPACT(0.92f),
        STANDARD(1.00f),
        COMFORTABLE(1.10f);

        final float scale;

        HeightPreset(float scale) {
            this.scale = scale;
        }
    }

    private static final String PREFS_NAME = "keyboard_preferences";
    private static final String KEY_HAPTIC = "haptic_strength";
    private static final String KEY_SOUND = "sound_enabled";
    private static final String KEY_HEIGHT = "height_preset";
    private static final String KEY_ENGLISH_PREDICTION = "english_prediction";
    private static final String KEY_ENGLISH_AUTOCORRECT = "english_autocorrect";
    private static final String KEY_DYNAMIC_HIT_TARGET = "dynamic_hit_target";

    private static volatile KeyboardPreferences instance;

    private final SharedPreferences prefs;
    private volatile HapticStrength hapticStrength;
    private volatile boolean soundEnabled;
    private volatile HeightPreset heightPreset;
    private volatile boolean englishPredictionEnabled;
    private volatile boolean englishAutoCorrectEnabled;
    private volatile boolean dynamicHitTargetEnabled;

    static KeyboardPreferences getInstance(Context context) {
        KeyboardPreferences current = instance;
        if (current == null) {
            synchronized (KeyboardPreferences.class) {
                current = instance;
                if (current == null) {
                    current = new KeyboardPreferences(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    private KeyboardPreferences(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        hapticStrength = readEnum(KEY_HAPTIC, HapticStrength.LIGHT);
        soundEnabled = prefs.getBoolean(KEY_SOUND, false);
        heightPreset = readEnum(KEY_HEIGHT, HeightPreset.STANDARD);
        englishPredictionEnabled = prefs.getBoolean(KEY_ENGLISH_PREDICTION, true);
        englishAutoCorrectEnabled = prefs.getBoolean(KEY_ENGLISH_AUTOCORRECT, true);
        dynamicHitTargetEnabled = prefs.getBoolean(KEY_DYNAMIC_HIT_TARGET, true);
    }

    HapticStrength hapticStrength() {
        return hapticStrength;
    }

    void setHapticStrength(HapticStrength strength) {
        HapticStrength value = strength == null ? HapticStrength.LIGHT : strength;
        hapticStrength = value;
        prefs.edit().putString(KEY_HAPTIC, value.name()).apply();
    }

    boolean isSoundEnabled() {
        return soundEnabled;
    }

    void setSoundEnabled(boolean enabled) {
        soundEnabled = enabled;
        prefs.edit().putBoolean(KEY_SOUND, enabled).apply();
    }

    HeightPreset heightPreset() {
        return heightPreset;
    }

    void setHeightPreset(HeightPreset preset) {
        HeightPreset value = preset == null ? HeightPreset.STANDARD : preset;
        heightPreset = value;
        prefs.edit().putString(KEY_HEIGHT, value.name()).apply();
    }

    boolean isEnglishPredictionEnabled() {
        return englishPredictionEnabled;
    }

    void setEnglishPredictionEnabled(boolean enabled) {
        englishPredictionEnabled = enabled;
        prefs.edit().putBoolean(KEY_ENGLISH_PREDICTION, enabled).apply();
    }

    boolean isEnglishAutoCorrectEnabled() {
        return englishAutoCorrectEnabled;
    }

    void setEnglishAutoCorrectEnabled(boolean enabled) {
        englishAutoCorrectEnabled = enabled;
        prefs.edit().putBoolean(KEY_ENGLISH_AUTOCORRECT, enabled).apply();
    }

    boolean isDynamicHitTargetEnabled() {
        return dynamicHitTargetEnabled;
    }

    void setDynamicHitTargetEnabled(boolean enabled) {
        dynamicHitTargetEnabled = enabled;
        prefs.edit().putBoolean(KEY_DYNAMIC_HIT_TARGET, enabled).apply();
    }

    private <T extends Enum<T>> T readEnum(String key, T fallback) {
        String raw = prefs.getString(key, fallback.name());
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), raw);
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return fallback;
        }
    }
}
