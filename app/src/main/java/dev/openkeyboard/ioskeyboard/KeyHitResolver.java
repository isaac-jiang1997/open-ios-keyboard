package dev.openkeyboard.ioskeyboard;

import java.util.List;
import java.util.Locale;

/**
 * Pure hit-testing for keyboard keys. Fast taps often land in the visual gap
 * between keys or roll onto a neighbor on finger-up; this resolver fills gaps,
 * applies hysteresis so a pressed key is sticky, and classifies taps vs slides.
 */
final class KeyHitResolver {
    static final class KeyRef {
        final int id;
        final float left;
        final float top;
        final float right;
        final float bottom;
        final boolean stickyFunction;
        final int letterIndex;

        KeyRef(int id, float left, float top, float right, float bottom, boolean stickyFunction) {
            this(id, left, top, right, bottom, stickyFunction, -1);
        }

        KeyRef(
                int id,
                float left,
                float top,
                float right,
                float bottom,
                boolean stickyFunction,
                int letterIndex
        ) {
            this.id = id;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.stickyFunction = stickyFunction;
            this.letterIndex = letterIndex;
        }

        boolean containsInner(float x, float y, float insetRatio) {
            float dx = (right - left) * insetRatio;
            float dy = (bottom - top) * insetRatio;
            return x >= left + dx && x < right - dx && y >= top + dy && y < bottom - dy;
        }

        boolean contains(float x, float y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        boolean containsInflated(float x, float y, float pad) {
            return x >= left - pad && x < right + pad && y >= top - pad && y < bottom + pad;
        }

        float distance(float x, float y) {
            float dx = 0f;
            if (x < left) {
                dx = left - x;
            } else if (x > right) {
                dx = x - right;
            }
            float dy = 0f;
            if (y < top) {
                dy = top - y;
            } else if (y > bottom) {
                dy = y - bottom;
            }
            return (float) Math.hypot(dx, dy);
        }

        float centerDistance(float x, float y) {
            return (float) Math.hypot(x - (left + right) * 0.5f, y - (top + bottom) * 0.5f);
        }

        float minSide() {
            return Math.min(Math.max(1f, right - left), Math.max(1f, bottom - top));
        }
    }

    private KeyHitResolver() {
    }

    static int hit(
            List<KeyRef> keys,
            float x,
            float y,
            int stickyId,
            float hysteresisPx,
            float snapPx
    ) {
        if (keys == null || keys.isEmpty()) {
            return -1;
        }
        if (stickyId >= 0) {
            KeyRef sticky = findById(keys, stickyId);
            if (sticky != null && sticky.containsInflated(x, y, hysteresisPx)) {
                return stickyId;
            }
        }
        for (int i = keys.size() - 1; i >= 0; i--) {
            KeyRef key = keys.get(i);
            if (key.contains(x, y)) {
                return key.id;
            }
        }
        int bestId = -1;
        float bestDistance = Float.MAX_VALUE;
        float bestCenter = Float.MAX_VALUE;
        for (int i = 0; i < keys.size(); i++) {
            KeyRef key = keys.get(i);
            float distance = key.distance(x, y);
            if (distance > snapPx) {
                continue;
            }
            float center = key.centerDistance(x, y);
            if (distance < bestDistance - 0.01f
                    || (Math.abs(distance - bestDistance) <= 0.01f && center < bestCenter)) {
                bestDistance = distance;
                bestCenter = center;
                bestId = key.id;
            }
        }
        return bestId;
    }

    /**
     * Context-weighted hit resolution for blind-typing accuracy:
     * <ul>
     *   <li>Dead-center hits (inner 52% of a key) always win unambiguously.</li>
     *   <li>Sticky hysteresis always keeps the currently pressed key while inside its zone.</li>
     *   <li>Borderline edge hits (outer 24% border) and gap hits apply a gentle linguistic
     *       probability bias ({@code letterBiases[0..25]} scaled by {@code maxBiasPx}) so
     *       slight thumb drift toward an unlikely neighbor resolves to the intended letter.</li>
     * </ul>
     */
    static int hitWeighted(
            List<KeyRef> keys,
            float x,
            float y,
            int stickyId,
            float hysteresisPx,
            float snapPx,
            float[] letterBiases,
            float maxBiasPx
    ) {
        if (letterBiases == null || letterBiases.length < 26 || maxBiasPx <= 0f) {
            return hit(keys, x, y, stickyId, hysteresisPx, snapPx);
        }
        if (keys == null || keys.isEmpty()) {
            return -1;
        }
        if (stickyId >= 0) {
            KeyRef sticky = findById(keys, stickyId);
            if (sticky != null && sticky.containsInflated(x, y, hysteresisPx)) {
                return stickyId;
            }
        }
        // Unambiguous inner-core hits never get overridden by language priors.
        for (int i = keys.size() - 1; i >= 0; i--) {
            KeyRef key = keys.get(i);
            if (key.containsInner(x, y, 0.24f)) {
                return key.id;
            }
        }
        // Borderline edge or gap hit: score candidates by edge distance minus linguistic bias.
        int bestId = -1;
        float bestScore = Float.MAX_VALUE;
        float bestCenter = Float.MAX_VALUE;
        for (int i = 0; i < keys.size(); i++) {
            KeyRef key = keys.get(i);
            float distance = key.distance(x, y);
            if (distance > snapPx) {
                continue;
            }
            float bias = (key.letterIndex >= 0 && key.letterIndex < 26)
                    ? letterBiases[key.letterIndex] * maxBiasPx
                    : 0f;
            float score = distance - bias;
            float center = key.centerDistance(x, y);
            if (score < bestScore - 0.01f
                    || (Math.abs(score - bestScore) <= 0.01f && center < bestCenter)) {
                bestScore = score;
                bestCenter = center;
                bestId = key.id;
            }
        }
        return bestId;
    }

    static boolean isTap(float downX, float downY, float x, float y, float slopPx) {
        float dx = x - downX;
        float dy = y - downY;
        return dx * dx + dy * dy <= slopPx * slopPx;
    }

    /**
     * Thumbs land slightly below the visual key. Leave direct inside-key hits alone
     * so tapping near a key's bottom edge never steals taps from the row below; only
     * apply the gentle upward bias when the raw touch lands in a vertical gap.
     */
    static float correctY(List<KeyRef> keys, float x, float y, float offsetPx) {
        if (offsetPx <= 0f || keys == null || keys.isEmpty()) {
            return y;
        }
        for (int i = keys.size() - 1; i >= 0; i--) {
            KeyRef key = keys.get(i);
            if (key.contains(x, y)) {
                return y;
            }
        }
        return y - offsetPx;
    }

    /**
     * Fast two-thumb typing presses the next key before the previous finger
     * lifts. Commit the held letter/space immediately so finger-up roll cannot
     * rewrite it, and so the next key is not dropped.
     */
    static boolean shouldRolloverCommit(KeyAction heldAction) {
        return heldAction == KeyAction.CHARACTER || heldAction == KeyAction.SPACE;
    }

    static String applyLetterCase(String output, boolean uppercase) {
        if (output == null || output.length() != 1) {
            return output;
        }
        char c = output.charAt(0);
        if ((c < 'A' || c > 'Z') && (c < 'a' || c > 'z')) {
            return output;
        }
        return uppercase
                ? output.toUpperCase(Locale.ROOT)
                : output.toLowerCase(Locale.ROOT);
    }

    static boolean isStickyFunction(KeyAction action) {
        if (action == null) {
            return false;
        }
        switch (action) {
            case CHARACTER:
            case SPACE:
            case SHIFT:
                return false;
            default:
                return true;
        }
    }

    /**
     * WYSIWYG release resolution:
     * - If the pointer never broke hysteresis away from {@code downId}, always fire
     *   {@code downId} so quick thumb taps cannot roll off onto a neighbor.
     * - Once the pointer explicitly slid to another key (updating the highlight and
     *   key popup), fire that highlighted {@code pressedId} for character/space/shift
     *   keys, or cancel ({@code null}) if {@code downId} was a sticky function key
     *   (such as Backspace, Return, or 123).
     */
    static Integer resolveReleaseWysiwyg(
            int downId,
            int pressedId,
            int upId,
            boolean leftDownKey,
            boolean downIsStickyFunction
    ) {
        if (downId < 0 && pressedId < 0 && upId < 0) {
            return null;
        }
        if (!leftDownKey) {
            return downId >= 0 ? downId : (pressedId >= 0 ? pressedId : upId);
        }
        if (downIsStickyFunction) {
            return (pressedId == downId && downId >= 0) ? downId : null;
        }
        if (pressedId >= 0) {
            return pressedId;
        }
        if (upId >= 0) {
            return upId;
        }
        return null;
    }

    /**
     * Decide which key a pointer-up should fire.
     *
     * @return the up key, the down key, or {@code null} to fire nothing
     */
    static Integer resolveRelease(int downId, int upId, boolean isTap, boolean downIsStickyFunction) {
        if (downId < 0 && upId < 0) {
            return null;
        }
        if (isTap) {
            return downId >= 0 ? downId : upId;
        }
        if (downIsStickyFunction && upId != downId) {
            return null;
        }
        if (upId >= 0) {
            return upId;
        }
        return downId >= 0 ? downId : null;
    }

    private static KeyRef findById(List<KeyRef> keys, int id) {
        for (int i = 0; i < keys.size(); i++) {
            KeyRef key = keys.get(i);
            if (key.id == id) {
                return key;
            }
        }
        return null;
    }
}
