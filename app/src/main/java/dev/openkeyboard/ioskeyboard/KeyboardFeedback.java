package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * Zero-permission tactile & audio feedback controller tuned for crisp iOS-like key taps.
 * Uses {@link View#performHapticFeedback} (hardware linear motor without requiring VIBRATE
 * permission) and system {@link AudioManager} keypress effects when enabled.
 */
final class KeyboardFeedback {
    private final KeyboardPreferences preferences;
    private final AudioManager audioManager;

    KeyboardFeedback(Context context) {
        Context app = context.getApplicationContext();
        this.preferences = KeyboardPreferences.getInstance(app);
        this.audioManager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
    }

    void onKeyPress(View view, KeyAction action) {
        performHaptic(view, false);
        playSound(action);
    }

    void onLongPress(View view) {
        if (view == null || preferences.hapticStrength() == KeyboardPreferences.HapticStrength.OFF) {
            return;
        }
        view.performHapticFeedback(
                HapticFeedbackConstants.LONG_PRESS,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    void onCursorStep(View view) {
        if (view == null || preferences.hapticStrength() == KeyboardPreferences.HapticStrength.OFF) {
            return;
        }
        int constant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
                ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                : HapticFeedbackConstants.CLOCK_TICK;
        view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    void onCandidateTap(View view) {
        performHaptic(view, true);
    }

    private void performHaptic(View view, boolean subtle) {
        if (view == null) {
            return;
        }
        KeyboardPreferences.HapticStrength strength = preferences.hapticStrength();
        if (strength == KeyboardPreferences.HapticStrength.OFF) {
            return;
        }
        int constant;
        if (subtle || strength == KeyboardPreferences.HapticStrength.LIGHT) {
            constant = HapticFeedbackConstants.CLOCK_TICK;
        } else {
            constant = HapticFeedbackConstants.KEYBOARD_TAP;
        }
        view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    private void playSound(KeyAction action) {
        if (!preferences.isSoundEnabled() || audioManager == null || action == null) {
            return;
        }
        int effect;
        switch (action) {
            case BACKSPACE:
                effect = AudioManager.FX_KEYPRESS_DELETE;
                break;
            case RETURN:
            case CONFIRM_COMPOSITION:
                effect = AudioManager.FX_KEYPRESS_RETURN;
                break;
            case SPACE:
            case SELECT_WORDS:
                effect = AudioManager.FX_KEYPRESS_SPACEBAR;
                break;
            default:
                effect = AudioManager.FX_KEYPRESS_STANDARD;
                break;
        }
        audioManager.playSoundEffect(effect, -1f);
    }
}
