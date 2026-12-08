package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

final class IosKeyboardTheme {
    static final float REFERENCE_WIDTH = 1320f;

    static final int KEYBOARD_BG = Color.rgb(209, 213, 219);
    static final int ACCESSORY_BG = Color.rgb(246, 247, 249);
    static final int KEY_BG = Color.WHITE;
    static final int SPECIAL_KEY_BG = Color.rgb(172, 177, 185);

    /** Press fill for {@code CHARACTER} keys: matches the default function key gray. */
    static final int CHARACTER_KEY_PRESSED_BG = SPECIAL_KEY_BG;
    /** Press fill for non-{@code RETURN} function keys: matches the default character key white. */
    static final int FUNCTION_KEY_PRESSED_BG = KEY_BG;
    /** Press fill for the {@code RETURN} action key: a deeper blue than {@link #ACTION_BLUE}. */
    static final int ACTION_KEY_PRESSED_BG = Color.rgb(0, 90, 195);

    /** Shadow color for {@code CHARACTER} keys: ≈30% black ({@code 0x4D000000}). */
    static final int CHARACTER_KEY_SHADOW = 0x4D000000;
    /** Shadow color for function keys: ≈25% black ({@code 0x40000000}). */
    static final int FUNCTION_KEY_SHADOW = 0x40000000;
    /** Vertical offset (in dp) for the alpha-based key shadow. */
    static final float KEY_SHADOW_OFFSET_DP = 1f;

    // ===== Key Popup geometry =====
    // Single source of truth for KeyPopupView. Do not inline these values elsewhere.
    /** Popup total height as a multiple of the anchored key's height. */
    static final float POPUP_HEIGHT_MULTIPLIER = 1.55f;
    /** Horizontal expansion (in dp) on each side beyond the anchored key's width. */
    static final float POPUP_SIDE_EXPAND_DP = 6f;
    /** Vertical tuck (in dp) by which the popup's bottom overlaps the key top, hiding the seam. */
    static final float POPUP_BOTTOM_TUCK_DP = 2f;
    /** Top-corner radius (in dp) of the popup bubble; must be greater than the bottom radius. */
    static final float POPUP_TOP_RADIUS_DP = 14f;
    /** Bottom-corner radius (in dp) of the popup bubble. */
    static final float POPUP_BOTTOM_RADIUS_DP = 6f;
    /** Popup label text size as a fraction of the popup bubble height. */
    static final float POPUP_TEXT_SCALE = 0.85f;

    static final int ACTION_BLUE = Color.rgb(0, 122, 255);
    static final int TEXT_PRIMARY = Color.BLACK;
    static final int TEXT_SECONDARY = Color.rgb(81, 86, 96);

    static final class Palette {
        final boolean dark;
        final int keyboardBg;
        final int keyBg;
        final int specialKeyBg;
        final int charPressedBg;
        final int funcPressedBg;
        final int shiftActiveBg;
        final int shiftActiveIcon;
        final int actionBlue;
        final int actionPressedBg;
        final int charShadow;
        final int funcShadow;
        final int textPrimary;
        final int textSecondary;
        final int backspaceCross;
        final int divider;
        final int dividerStrong;
        final int emojiBg;
        final int emojiPressedBg;
        final int popupBg;

        private Palette(
                boolean dark,
                int keyboardBg,
                int keyBg,
                int specialKeyBg,
                int charPressedBg,
                int funcPressedBg,
                int shiftActiveBg,
                int shiftActiveIcon,
                int actionBlue,
                int actionPressedBg,
                int charShadow,
                int funcShadow,
                int textPrimary,
                int textSecondary,
                int backspaceCross,
                int divider,
                int dividerStrong,
                int emojiBg,
                int emojiPressedBg,
                int popupBg
        ) {
            this.dark = dark;
            this.keyboardBg = keyboardBg;
            this.keyBg = keyBg;
            this.specialKeyBg = specialKeyBg;
            this.charPressedBg = charPressedBg;
            this.funcPressedBg = funcPressedBg;
            this.shiftActiveBg = shiftActiveBg;
            this.shiftActiveIcon = shiftActiveIcon;
            this.actionBlue = actionBlue;
            this.actionPressedBg = actionPressedBg;
            this.charShadow = charShadow;
            this.funcShadow = funcShadow;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.backspaceCross = backspaceCross;
            this.divider = divider;
            this.dividerStrong = dividerStrong;
            this.emojiBg = emojiBg;
            this.emojiPressedBg = emojiPressedBg;
            this.popupBg = popupBg;
        }

        static final Palette LIGHT = new Palette(
                false,
                KEYBOARD_BG,
                KEY_BG,
                SPECIAL_KEY_BG,
                CHARACTER_KEY_PRESSED_BG,
                FUNCTION_KEY_PRESSED_BG,
                KEY_BG,
                TEXT_PRIMARY,
                ACTION_BLUE,
                ACTION_KEY_PRESSED_BG,
                CHARACTER_KEY_SHADOW,
                FUNCTION_KEY_SHADOW,
                TEXT_PRIMARY,
                TEXT_SECONDARY,
                Color.WHITE,
                Color.rgb(188, 193, 201),
                Color.rgb(168, 173, 181),
                Color.rgb(239, 241, 246),
                Color.rgb(220, 224, 231),
                KEY_BG
        );

        static final Palette DARK = new Palette(
                true,
                Color.rgb(28, 28, 30),
                Color.rgb(83, 83, 86),
                Color.rgb(56, 56, 58),
                Color.rgb(112, 112, 116),
                Color.rgb(99, 99, 102),
                Color.WHITE,
                Color.BLACK,
                Color.rgb(10, 132, 255),
                Color.rgb(0, 100, 210),
                0x80000000,
                0x66000000,
                Color.WHITE,
                Color.rgb(174, 174, 178),
                Color.rgb(56, 56, 58),
                Color.rgb(58, 58, 60),
                Color.rgb(72, 72, 74),
                Color.rgb(28, 28, 30),
                Color.rgb(58, 58, 60),
                Color.rgb(99, 99, 102)
        );

        static Palette of(Context context) {
            return isDarkMode(context) ? DARK : LIGHT;
        }

        static Palette forDarkMode(boolean dark) {
            return dark ? DARK : LIGHT;
        }
    }

    private IosKeyboardTheme() {
    }

    static boolean isDarkMode(Context context) {
        if (context == null || context.getResources() == null) {
            return false;
        }
        int nightMode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return nightMode == Configuration.UI_MODE_NIGHT_YES;
    }

    static float scale(int width) {
        return width > 0 ? width / REFERENCE_WIDTH : 1f;
    }
}
