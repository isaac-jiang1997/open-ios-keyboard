package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import java.util.Collections;
import java.util.List;

/**
 * Transparent overlay view that renders the iOS-style key preview "bubble" AND the
 * horizontal long-press variant selector bar above the pressed key.
 */
public final class KeyPopupView extends View {

    /** Whether the bubble should be rendered. When {@code false}, {@link #onDraw} is a no-op. */
    private boolean visible;

    /** Label drawn inside the bubble (e.g. "A"). {@code null} when hidden. */
    private String label;

    /** Optional long-press alternatives bar; non-empty switches rendering to variant picker mode. */
    private List<String> alternatives = Collections.emptyList();
    private int selectedAlternativeIndex = 0;
    private float alternativeCellWidthPx = 1f;
    private float alternativeBarLeftPx = 0f;

    /**
     * The pressed key's bounds in the keyboard's local coordinate space, copied
     * defensively so callers may reuse their own {@link RectF} instances.
     */
    private final RectF anchorInKeyboard = new RectF();

    /**
     * The keyboard view's top edge expressed in this overlay's coordinate space.
     * Used by {@link #onDraw} to translate the anchor rect into popup-view
     * coordinates without holding a reference to the keyboard view.
     */
    private int keyboardTopInPopupCoords;

    private IosKeyboardTheme.Palette palette = IosKeyboardTheme.Palette.LIGHT;

    // Reusable draw resources. Allocated once to keep onDraw allocation-free.
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bubblePath = new Path();
    private final RectF popupRect = new RectF();
    private final RectF cellRect = new RectF();
    /** [topL_x, topL_y, topR_x, topR_y, botR_x, botR_y, botL_x, botL_y] in px. */
    private final float[] cornerRadii = new float[8];

    public KeyPopupView(Context context) {
        super(context);
        // Render via onDraw rather than skip drawing entirely.
        setWillNotDraw(false);
        // Stay transparent to touches; the keyboard view owns the touch stream.
        setClickable(false);
        setFocusable(false);
        setBackground(null);

        bubblePaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        textPaint.setTextAlign(Paint.Align.CENTER);
        palette = IosKeyboardTheme.Palette.of(context);
    }

    void setPalette(IosKeyboardTheme.Palette palette) {
        this.palette = palette == null ? IosKeyboardTheme.Palette.LIGHT : palette;
        if (visible) {
            invalidate();
        }
    }

    /**
     * Report zero intrinsic height so that the parent FrameLayout's size is
     * determined entirely by the keyboard column, not by this overlay.
     * FrameLayout will re-measure MATCH_PARENT children with the final height
     * in its second pass, so the overlay still covers the full keyboard area.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        if (heightMode == MeasureSpec.EXACTLY) {
            // Second pass from FrameLayout: accept the assigned height.
            setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec));
        } else {
            // First pass: report zero so we don't inflate the parent.
            setMeasuredDimension(width, 0);
        }
    }

    /**
     * Show the bubble for the given key.
     *
     * @param label the text to render inside the bubble (typically the key's label)
     * @param anchorInKeyboard the pressed key's bounds in keyboard-local coordinates;
     *     copied defensively so the caller may mutate or reuse the original
     * @param keyboardTopInPopupCoords the keyboard view's top edge in this view's
     *     coordinate space (used to translate {@code anchorInKeyboard} into
     *     popup-view coordinates at draw time)
     */
    public void show(String label, RectF anchorInKeyboard, int keyboardTopInPopupCoords) {
        this.label = label;
        this.alternatives = Collections.emptyList();
        this.selectedAlternativeIndex = 0;
        this.anchorInKeyboard.set(anchorInKeyboard);
        this.keyboardTopInPopupCoords = keyboardTopInPopupCoords;
        this.visible = true;
        invalidate();
    }

    public void update(String label, RectF anchorInKeyboard, int keyboardTopInPopupCoords) {
        this.label = label;
        this.alternatives = Collections.emptyList();
        this.selectedAlternativeIndex = 0;
        this.anchorInKeyboard.set(anchorInKeyboard);
        this.keyboardTopInPopupCoords = keyboardTopInPopupCoords;
        this.visible = true;
        invalidate();
    }

    public void showAlternatives(
            List<String> options,
            int selectedIndex,
            RectF anchorInKeyboard,
            int keyboardTopInPopupCoords
    ) {
        if (options == null || options.isEmpty()) {
            hide();
            return;
        }
        this.alternatives = options;
        this.selectedAlternativeIndex = Math.max(0, Math.min(selectedIndex, options.size() - 1));
        this.label = options.get(this.selectedAlternativeIndex);
        this.anchorInKeyboard.set(anchorInKeyboard);
        this.keyboardTopInPopupCoords = keyboardTopInPopupCoords;
        this.visible = true;
        invalidate();
    }

    public int resolveAlternativeIndexForX(float x) {
        if (alternatives == null || alternatives.isEmpty() || alternativeCellWidthPx <= 0f) {
            return 0;
        }
        int idx = (int) ((x - alternativeBarLeftPx) / alternativeCellWidthPx);
        return Math.max(0, Math.min(idx, alternatives.size() - 1));
    }

    public void setSelectedAlternativeIndex(int index) {
        if (alternatives == null || alternatives.isEmpty()) {
            return;
        }
        int clamped = Math.max(0, Math.min(index, alternatives.size() - 1));
        if (clamped != selectedAlternativeIndex) {
            selectedAlternativeIndex = clamped;
            label = alternatives.get(clamped);
            invalidate();
        }
    }

    /** Hide the bubble. Idempotent. */
    public void hide() {
        this.visible = false;
        this.label = null;
        this.alternatives = Collections.emptyList();
        this.selectedAlternativeIndex = 0;
        invalidate();
    }

    /** @return whether the bubble is currently visible. */
    public boolean isVisible() {
        return visible;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!visible || label == null) {
            return;
        }
        if (alternatives != null && !alternatives.isEmpty()) {
            drawAlternativesBar(canvas);
            return;
        }

        final float density = getResources().getDisplayMetrics().density;

        // Anchor rect translated into this view's coordinate space.
        final float anchorLeft = anchorInKeyboard.left;
        final float anchorRight = anchorInKeyboard.right;
        final float anchorTop = anchorInKeyboard.top + keyboardTopInPopupCoords;
        final float anchorCenterX = (anchorLeft + anchorRight) * 0.5f;
        final float anchorWidth = anchorRight - anchorLeft;
        final float anchorHeight = anchorInKeyboard.height();

        // Geometry constants (dp -> px).
        final float sideExpandPx = IosKeyboardTheme.POPUP_SIDE_EXPAND_DP * density;
        final float bottomTuckPx = IosKeyboardTheme.POPUP_BOTTOM_TUCK_DP * density;
        final float topRadiusPx = IosKeyboardTheme.POPUP_TOP_RADIUS_DP * density;
        final float bottomRadiusPx = IosKeyboardTheme.POPUP_BOTTOM_RADIUS_DP * density;
        // Match IosKeyboardView's per-key shadow offset rule: never less than 1px.
        final float shadowOffsetPx = Math.max(1f, IosKeyboardTheme.KEY_SHADOW_OFFSET_DP * density);

        // Popup rect: width = anchor.width + 2 * side-expand, height = anchor.height * multiplier,
        // bottom tucked just below the anchor's top edge so the bubble base hides the seam,
        // horizontally centered on the anchor.
        final float popupWidth = anchorWidth + 2f * sideExpandPx;
        final float popupHeight = anchorHeight * IosKeyboardTheme.POPUP_HEIGHT_MULTIPLIER;
        final float edgeInsetPx = 2f * density;
        float popupBottom = anchorTop + bottomTuckPx;
        float popupTop = popupBottom - popupHeight;
        if (popupTop < edgeInsetPx) {
            popupTop = edgeInsetPx;
            popupBottom = Math.max(popupTop + anchorHeight, popupBottom);
        }
        float popupLeft = anchorCenterX - popupWidth * 0.5f;
        float popupRight = anchorCenterX + popupWidth * 0.5f;
        int viewWidth = getWidth();
        if (viewWidth > 0) {
            if (popupLeft < edgeInsetPx) {
                popupRight += (edgeInsetPx - popupLeft);
                popupLeft = edgeInsetPx;
            }
            if (popupRight > viewWidth - edgeInsetPx) {
                popupLeft -= (popupRight - (viewWidth - edgeInsetPx));
                popupRight = viewWidth - edgeInsetPx;
                popupLeft = Math.max(edgeInsetPx, popupLeft);
            }
        }

        popupRect.set(popupLeft, popupTop, popupRight, popupBottom);

        // Asymmetric corner radii: top corners larger than bottom corners,
        // producing the iOS "上宽下窄、上圆下方" silhouette via a single rounded rect.
        cornerRadii[0] = topRadiusPx;    // top-left x
        cornerRadii[1] = topRadiusPx;    // top-left y
        cornerRadii[2] = topRadiusPx;    // top-right x
        cornerRadii[3] = topRadiusPx;    // top-right y
        cornerRadii[4] = bottomRadiusPx; // bottom-right x
        cornerRadii[5] = bottomRadiusPx; // bottom-right y
        cornerRadii[6] = bottomRadiusPx; // bottom-left x
        cornerRadii[7] = bottomRadiusPx; // bottom-left y

        bubblePath.rewind();
        bubblePath.addRoundRect(popupRect, cornerRadii, Path.Direction.CW);

        // Soft shadow: the same path translated downward by shadowOffsetPx, filled
        // with the alpha-based character-key shadow color so it visually matches the
        // shadows drawn by IosKeyboardView for keys.
        shadowPaint.setColor(palette.charShadow);
        canvas.save();
        canvas.translate(0f, shadowOffsetPx);
        canvas.drawPath(bubblePath, shadowPaint);
        canvas.restore();

        // Bubble fill.
        bubblePaint.setColor(palette.popupBg);
        canvas.drawPath(bubblePath, bubblePaint);

        // Label: centered horizontally; vertically biased toward the upper half of the
        // bubble (the lower portion is the narrow neck that tucks into the key, so the
        // text reads better when it sits above the geometric center).
        textPaint.setColor(palette.textPrimary);
        float targetSize = anchorHeight * IosKeyboardTheme.POPUP_TEXT_SCALE;
        float maxTextWidth = Math.max(8f * density, popupRect.width() - 8f * density);
        textPaint.setTextSize(targetSize);
        float measured = textPaint.measureText(label);
        if (measured > maxTextWidth && measured > 0f) {
            textPaint.setTextSize(Math.max(12f * density, targetSize * (maxTextWidth / measured)));
        }
        final Paint.FontMetrics fm = textPaint.getFontMetrics();
        // 0.40 places the text center at 40% from the top of the bubble.
        final float textCenterY = popupRect.top + popupRect.height() * 0.40f;
        final float baseline = textCenterY - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, popupRect.centerX(), baseline, textPaint);
    }

    private void drawAlternativesBar(Canvas canvas) {
        final float density = getResources().getDisplayMetrics().density;
        final int count = alternatives.size();
        final float anchorTop = anchorInKeyboard.top + keyboardTopInPopupCoords;
        final float anchorCenterX = anchorInKeyboard.centerX();
        final float anchorHeight = Math.max(36f * density, anchorInKeyboard.height());

        final float padX = 5f * density;
        final float padY = 5f * density;
        final float minCellWidth = 38f * density;
        final float barHeight = anchorHeight * 1.18f;
        final float edgeInset = 4f * density;
        final int viewWidth = getWidth();

        float cellWidth = Math.max(minCellWidth, anchorInKeyboard.width() * 1.02f);
        float maxBarWidth = viewWidth > 0 ? Math.max(minCellWidth * count, viewWidth - edgeInset * 2f) : cellWidth * count + padX * 2f;
        if (cellWidth * count + padX * 2f > maxBarWidth) {
            cellWidth = Math.max(28f * density, (maxBarWidth - padX * 2f) / count);
        }
        float barWidth = cellWidth * count + padX * 2f;

        float left = anchorCenterX - barWidth * 0.5f;
        float right = left + barWidth;
        if (viewWidth > 0) {
            if (left < edgeInset) {
                left = edgeInset;
                right = left + barWidth;
            }
            if (right > viewWidth - edgeInset) {
                right = viewWidth - edgeInset;
                left = Math.max(edgeInset, right - barWidth);
            }
        }
        float bottom = anchorTop - 4f * density;
        float top = bottom - barHeight;
        if (top < edgeInset) {
            top = edgeInset;
            bottom = top + barHeight;
        }

        alternativeBarLeftPx = left + padX;
        alternativeCellWidthPx = cellWidth;
        popupRect.set(left, top, right, bottom);

        float radius = 12f * density;
        shadowPaint.setColor(palette.charShadow);
        canvas.save();
        canvas.translate(0f, 2f * density);
        canvas.drawRoundRect(popupRect, radius, radius, shadowPaint);
        canvas.restore();

        bubblePaint.setColor(palette.popupBg);
        canvas.drawRoundRect(popupRect, radius, radius, bubblePaint);

        highlightPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setColor(palette.actionBlue);

        float itemRadius = 8f * density;
        float baseTextSize = Math.min(22f * density, anchorHeight * 0.50f);
        for (int i = 0; i < count; i++) {
            float cellLeft = alternativeBarLeftPx + i * cellWidth;
            float cellRight = cellLeft + cellWidth;
            cellRect.set(cellLeft + 1f * density, top + padY, cellRight - 1f * density, bottom - padY);
            boolean selected = i == selectedAlternativeIndex;
            if (selected) {
                canvas.drawRoundRect(cellRect, itemRadius, itemRadius, highlightPaint);
            }
            String option = alternatives.get(i);
            textPaint.setColor(selected ? android.graphics.Color.WHITE : palette.textPrimary);
            textPaint.setTextSize(baseTextSize);
            float measured = textPaint.measureText(option);
            float maxTextW = Math.max(12f * density, cellRect.width() - 6f * density);
            if (measured > maxTextW && measured > 0f) {
                textPaint.setTextSize(Math.max(11f * density, baseTextSize * (maxTextW / measured)));
            }
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = cellRect.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(option, cellRect.centerX(), baseline, textPaint);
        }
    }
}
