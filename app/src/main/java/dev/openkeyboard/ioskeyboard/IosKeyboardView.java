package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class IosKeyboardView extends View {
    interface Listener {
        void onKey(KeyboardKey key);
        void onBackspace();
        void onDeleteWord();
        void onMoveCursor(int delta);
        void onAlternativeCommit(String text);
        void onTemporarySymbolCommit(String output);
    }

    private static final long BACKSPACE_ARM_MS = 70;
    private static final long BACKSPACE_REPEAT_DELAY_MS = 430;
    private static final long BACKSPACE_REPEAT_INTERVAL_MS = 58;
    private static final long SPACE_TRACKPAD_DELAY_MS = 320;
    private static final long ALTERNATIVES_DELAY_MS = 360;
    private static final long SYMBOL_SLIDE_DELAY_MS = 160;
    private static final float SPACE_TRACKPAD_STEP_DP = 12f;
    private static final float BACKSPACE_SWIPE_WORD_DP = 34f;
    private static final float EMOJI_REF_WIDTH = 1320f;
    private static final float EMOJI_REF_HEIGHT = 980f;
    private static final float EMOJI_GRID_TOP = 32f;
    private static final float EMOJI_GRID_BOTTOM = 790f;
    private static final float EMOJI_ROW_STEP = 148f;
    private static final String[] EMOJI_CATEGORIES = {"◴", "☺", "🐶", "🍎", "⚽", "🚗", "💡", "♡", "⚑"};
    private static final int[] EMOJI_CATEGORY_ROW_ANCHORS = {0, 2, 10, 12, 14, 15, 16, 17, 19};

    private IosKeyboardTheme.Palette palette = IosKeyboardTheme.Palette.LIGHT;
    private KeyboardPreferences preferences;
    private KeyboardFeedback feedback;
    private Bitmap staticKeysBitmap;
    private Canvas staticKeysCanvas;
    private boolean staticKeysDirty = true;
    private float[] dynamicHitBiases;
    private List<String> recentEmojis = Collections.emptyList();
    private KeyboardMode symbolSlideReturnMode;
    private int symbolSlidePointerId = -1;
    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specialKeyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shiftActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint actionKeyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint characterPressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint functionPressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint actionPressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint characterShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint functionShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capsLockMarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint caretUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emojiPressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emojiDividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emojiSelectedCatPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path reusablePath = new android.graphics.Path();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SparseArray<Pointer> pointers = new SparseArray<>();
    private OverScroller emojiScroller;
    private VelocityTracker emojiVelocityTracker;
    private int minFlingVelocity;
    private int maxFlingVelocity;

    private Listener listener;
    private KeyboardMode mode = KeyboardMode.LETTERS;
    private InputLanguage language = InputLanguage.ENGLISH;
    private ChineseKeyboardLayout chineseKeyboardLayout = ChineseKeyboardLayout.QWERTY;
    private boolean shifted = true;
    private boolean capsLocked = false;
    private boolean composing = false;
    private boolean sensitiveInput = false;
    private String returnKeyLabel = "return";
    private boolean returnKeyIsAction = false;
    private boolean punctuationStripVisible = false;
    private KeyboardKey pressedKey;
    private long lastShiftTapMs = 0L;
    private List<List<KeyboardKey>> rows;
    private final List<KeyboardKey> flatKeys = new ArrayList<>();
    private final List<KeyHitResolver.KeyRef> hitRefs = new ArrayList<>();
    private KeyPopupController popupController;
    private KeyPopupView popupView;
    private boolean keyPopupEnabled = true;
    private boolean layoutDirty;
    private int touchSlop;
    private float tapSlopPx;
    private float hysteresisPx;
    private float snapPx;
    private float hitYOffsetPx;
    private float emojiScrollY = 0f;
    private float emojiLastTouchY = 0f;
    private float emojiDownX = 0f;
    private float emojiDownY = 0f;
    private boolean emojiTouchMoved = false;
    private int selectedEmojiCategory = 0;
    private int pressedEmojiCategory = -1;
    private final int[] keyboardWindowLocation = new int[2];
    private final int[] popupWindowLocation = new int[2];

    public IosKeyboardView(Context context) {
        super(context);
        init();
    }

    public IosKeyboardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void setDynamicHitBiases(float[] biases) {
        this.dynamicHitBiases = biases;
    }

    void setRecentEmojis(List<String> recent) {
        this.recentEmojis = recent == null ? Collections.emptyList() : recent;
        if (mode == KeyboardMode.EMOJI) {
            rebuildRows();
            invalidate();
        }
    }

    void refreshPreferences() {
        staticKeysDirty = true;
        requestLayout();
        invalidate();
    }

    void applyPalette(IosKeyboardTheme.Palette palette) {
        this.palette = palette == null ? IosKeyboardTheme.Palette.LIGHT : palette;
        keyPaint.setColor(this.palette.keyBg);
        specialKeyPaint.setColor(this.palette.specialKeyBg);
        shiftActivePaint.setColor(this.palette.shiftActiveBg);
        actionKeyPaint.setColor(this.palette.actionBlue);
        characterPressedPaint.setColor(this.palette.charPressedBg);
        functionPressedPaint.setColor(this.palette.funcPressedBg);
        actionPressedPaint.setColor(this.palette.actionPressedBg);
        characterShadowPaint.setColor(this.palette.charShadow);
        functionShadowPaint.setColor(this.palette.funcShadow);
        iconPaint.setColor(this.palette.textPrimary);
        iconFillPaint.setColor(this.palette.textPrimary);
        capsLockMarkPaint.setColor(this.palette.shiftActiveIcon);
        caretUnderlinePaint.setColor(this.palette.textPrimary);
        emojiPressPaint.setColor(this.palette.emojiPressedBg);
        emojiDividerPaint.setColor(this.palette.divider);
        emojiSelectedCatPaint.setColor(this.palette.emojiPressedBg);
        textPaint.setColor(this.palette.textPrimary);
        staticKeysDirty = true;
        invalidate();
    }

    void dismissPopup() {
        cancelAllPointers();
        if (popupController != null) {
            applyPopupCommand(popupController.onDismiss());
        }
        if (popupView != null) {
            popupView.hide();
        }
        invalidate();
    }

    @Override
    public void computeScroll() {
        if (mode == KeyboardMode.EMOJI && emojiScroller != null && emojiScroller.computeScrollOffset()) {
            emojiScrollY = Math.max(0f, Math.min(maxEmojiScroll(), emojiScroller.getCurrY()));
            updateSelectedEmojiCategoryFromScroll();
            postInvalidateOnAnimation();
        }
    }

    void setAutoShift(boolean enabled) {
        if (mode == KeyboardMode.LETTERS && language == InputLanguage.ENGLISH && !capsLocked) {
            shifted = enabled;
            rebuildRows();
            invalidate();
        }
    }

    void setMode(KeyboardMode mode) {
        if (this.mode != mode) {
            cancelAllPointers();
            pressedKey = null;
            if (emojiScroller != null) {
                emojiScroller.forceFinished(true);
            }
            if (mode == KeyboardMode.EMOJI) {
                emojiScrollY = 0f;
                selectedEmojiCategory = 0;
            }
        }
        this.mode = mode;
        rebuildRows();
        invalidate();
    }

    void setLanguage(InputLanguage language) {
        cancelAllPointers();
        this.language = language;
        shifted = language == InputLanguage.ENGLISH && mode == KeyboardMode.LETTERS && shifted;
        capsLocked = false;
        rebuildRows();
        invalidate();
    }

    void setChineseKeyboardLayout(ChineseKeyboardLayout chineseKeyboardLayout) {
        cancelAllPointers();
        this.chineseKeyboardLayout = chineseKeyboardLayout;
        rebuildRows();
        invalidate();
    }

    void setComposing(boolean composing) {
        if (this.composing == composing) {
            return;
        }
        this.composing = composing;
        rebuildRows();
        invalidate();
    }

    void setPunctuationStripVisible(boolean visible) {
        if (punctuationStripVisible == visible) {
            return;
        }
        punctuationStripVisible = visible;
        rebuildRows();
        invalidate();
    }

    void consumeLetterShift() {
        if (mode == KeyboardMode.LETTERS && shifted && !capsLocked) {
            shifted = false;
            rebuildRows();
            invalidate();
        }
    }

    void toggleShift() {
        long now = SystemClock.uptimeMillis();
        if (now - lastShiftTapMs < 420) {
            capsLocked = !capsLocked;
            shifted = capsLocked;
        } else if (capsLocked) {
            capsLocked = false;
            shifted = false;
        } else {
            shifted = !shifted;
        }
        lastShiftTapMs = now;
        rebuildRows();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int desiredHeight = desiredKeyboardHeight(width);
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        releaseStaticKeysCache();
        layoutKeys(w, h);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAllPointers();
        handler.removeCallbacks(emojiRepeatBackspace);
        recycleEmojiVelocityTracker();
        releaseStaticKeysCache();
        if (emojiScroller != null) {
            emojiScroller.forceFinished(true);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode == KeyboardMode.EMOJI) {
            drawEmojiPanel(canvas);
            return;
        }
        // Trackpad mode or live Shift chord renders directly to reflect dynamic labels.
        if (isSpaceTrackpadActive() || isShiftPointerHeld()) {
            canvas.drawColor(palette.keyboardBg);
            for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                if (isCoveredByPunctuationStrip(rowIndex)) {
                    continue;
                }
                for (KeyboardKey key : rows.get(rowIndex)) {
                    drawKey(canvas, key, isKeyPressed(key));
                }
            }
            return;
        }
        ensureStaticKeysBitmap();
        if (staticKeysBitmap != null) {
            canvas.drawBitmap(staticKeysBitmap, 0f, 0f, null);
            // Only redraw the 1-2 actively pressed keys over the cached layer.
            for (int i = 0; i < pointers.size(); i++) {
                Pointer p = pointers.valueAt(i);
                if (!p.spaceTrackpadArmed && p.pressedKey != null) {
                    drawKey(canvas, p.pressedKey, true);
                }
            }
            return;
        }
        canvas.drawColor(palette.keyboardBg);
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            if (isCoveredByPunctuationStrip(rowIndex)) {
                continue;
            }
            for (KeyboardKey key : rows.get(rowIndex)) {
                drawKey(canvas, key, isKeyPressed(key));
            }
        }
    }

    private void ensureStaticKeysBitmap() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || rows == null) {
            return;
        }
        if (staticKeysBitmap == null
                || staticKeysBitmap.isRecycled()
                || staticKeysBitmap.getWidth() != w
                || staticKeysBitmap.getHeight() != h) {
            releaseStaticKeysCache();
            try {
                staticKeysBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                staticKeysCanvas = new Canvas(staticKeysBitmap);
                staticKeysDirty = true;
            } catch (OutOfMemoryError ignored) {
                staticKeysBitmap = null;
                staticKeysCanvas = null;
                return;
            }
        }
        if (staticKeysDirty && staticKeysCanvas != null) {
            staticKeysCanvas.drawColor(palette.keyboardBg);
            for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                if (isCoveredByPunctuationStrip(rowIndex)) {
                    continue;
                }
                for (KeyboardKey key : rows.get(rowIndex)) {
                    drawKey(staticKeysCanvas, key, false);
                }
            }
            staticKeysDirty = false;
        }
    }

    private void releaseStaticKeysCache() {
        if (staticKeysBitmap != null) {
            if (!staticKeysBitmap.isRecycled()) {
                staticKeysBitmap.recycle();
            }
            staticKeysBitmap = null;
            staticKeysCanvas = null;
        }
        staticKeysDirty = true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (mode == KeyboardMode.EMOJI) {
            return handleEmojiTouchEvent(event);
        }
        int action = event.getActionMasked();
        if (Build.VERSION.SDK_INT >= 26 && action == MotionEvent.ACTION_DOWN) {
            requestUnbufferedDispatch(event);
        }
        int index = event.getActionIndex();
        int pointerId = event.getPointerId(index);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                cancelAllPointers();
                onPointerDown(pointerId, event.getX(index), event.getY(index));
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                onPointerDown(pointerId, event.getX(index), event.getY(index));
                return true;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getPointerCount(); i++) {
                    onPointerMove(event.getPointerId(i), event.getX(i), event.getY(i));
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                onPointerUp(pointerId, event.getX(index), event.getY(index));
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelAllPointers();
                if (keyPopupEnabled) {
                    applyPopupCommand(popupController.onCancel());
                }
                flushDeferredLayout();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private boolean handleEmojiTouchEvent(MotionEvent event) {
        if (emojiVelocityTracker == null) {
            emojiVelocityTracker = VelocityTracker.obtain();
        }
        emojiVelocityTracker.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (emojiScroller != null && !emojiScroller.isFinished()) {
                    emojiScroller.abortAnimation();
                }
                emojiDownX = event.getX();
                emojiDownY = event.getY();
                emojiLastTouchY = event.getY();
                emojiTouchMoved = false;
                pressedKey = emojiKeyAt(event.getX(), event.getY());
                pressedEmojiCategory = pressedKey == null
                        ? emojiCategoryAt(event.getX(), event.getY())
                        : -1;
                if (pressedKey != null || pressedEmojiCategory >= 0) {
                    if (feedback != null) {
                        feedback.onKeyPress(this, pressedKey != null ? pressedKey.action : KeyAction.CHARACTER);
                    }
                    if (pressedKey != null && pressedKey.action == KeyAction.BACKSPACE) {
                        if (listener != null) {
                            listener.onBackspace();
                        }
                        handler.postDelayed(emojiRepeatBackspace, BACKSPACE_REPEAT_DELAY_MS);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - emojiDownX;
                float dyFromDown = event.getY() - emojiDownY;
                float dy = event.getY() - emojiLastTouchY;
                if (!emojiTouchMoved
                        && (Math.abs(dx) > touchSlop || Math.abs(dyFromDown) > touchSlop)) {
                    emojiTouchMoved = true;
                    pressedKey = null;
                    pressedEmojiCategory = -1;
                    handler.removeCallbacks(emojiRepeatBackspace);
                }
                if (emojiTouchMoved) {
                    scrollEmojiBy(-dy);
                }
                emojiLastTouchY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                KeyboardKey released = emojiTouchMoved ? null : pressedKey;
                int releasedCategory = emojiTouchMoved ? -1 : pressedEmojiCategory;
                pressedKey = null;
                pressedEmojiCategory = -1;
                handler.removeCallbacks(emojiRepeatBackspace);
                if (emojiTouchMoved && emojiScroller != null && emojiVelocityTracker != null) {
                    emojiVelocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                    int velocityY = (int) -emojiVelocityTracker.getYVelocity();
                    if (Math.abs(velocityY) >= minFlingVelocity) {
                        emojiScroller.fling(
                                0, Math.round(emojiScrollY),
                                0, velocityY,
                                0, 0,
                                0, Math.round(maxEmojiScroll()));
                        postInvalidateOnAnimation();
                    }
                }
                recycleEmojiVelocityTracker();
                invalidate();
                if (released != null && released.action != KeyAction.BACKSPACE && listener != null) {
                    listener.onKey(released);
                } else if (releasedCategory >= 0) {
                    selectEmojiCategory(releasedCategory);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressedKey = null;
                pressedEmojiCategory = -1;
                emojiTouchMoved = false;
                handler.removeCallbacks(emojiRepeatBackspace);
                recycleEmojiVelocityTracker();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void recycleEmojiVelocityTracker() {
        if (emojiVelocityTracker != null) {
            emojiVelocityTracker.recycle();
            emojiVelocityTracker = null;
        }
    }

    private KeyboardKey emojiKeyAt(float x, float y) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        List<KeyboardKey> bottom = rows.get(rows.size() - 1);
        for (KeyboardKey key : bottom) {
            if (key.hit(x, y)) {
                return key;
            }
        }
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        float gridTop = EMOJI_GRID_TOP * sy;
        float gridBottom = EMOJI_GRID_BOTTOM * sy;
        if (y < gridTop || y > gridBottom) {
            return null;
        }
        float contentY = y + emojiScrollY;
        for (int rowIndex = rows.size() - 2; rowIndex >= 0; rowIndex--) {
            List<KeyboardKey> row = rows.get(rowIndex);
            for (KeyboardKey key : row) {
                if (key.hit(x, contentY)) {
                    return key;
                }
            }
        }
        return null;
    }

    private int emojiCategoryAt(float x, float y) {
        float sx = getWidth() / EMOJI_REF_WIDTH;
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        float top = 820f * sy;
        float bottom = 950f * sy;
        if (y < top || y > bottom) {
            return -1;
        }
        for (int i = 0; i < EMOJI_CATEGORIES.length; i++) {
            float cx = (235 + i * 110) * sx;
            float hitRadius = 52f * sx;
            if (Math.abs(x - cx) <= hitRadius) {
                return i;
            }
        }
        return -1;
    }

    private void selectEmojiCategory(int category) {
        if (rows == null || rows.size() <= 1) {
            return;
        }
        if (emojiScroller != null) {
            emojiScroller.forceFinished(true);
        }
        int clampedCategory = Math.max(0, Math.min(category, EMOJI_CATEGORY_ROW_ANCHORS.length - 1));
        int rowIndex = Math.min(EMOJI_CATEGORY_ROW_ANCHORS[clampedCategory], rows.size() - 2);
        selectedEmojiCategory = clampedCategory;
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        float target = rowIndex * EMOJI_ROW_STEP * sy;
        emojiScrollY = Math.max(0f, Math.min(maxEmojiScroll(), target));
        invalidate();
    }

    private void scrollEmojiBy(float dy) {
        float previous = emojiScrollY;
        emojiScrollY = Math.max(0f, Math.min(maxEmojiScroll(), emojiScrollY + dy));
        if (emojiScrollY != previous) {
            updateSelectedEmojiCategoryFromScroll();
            invalidate();
        }
    }

    private void updateSelectedEmojiCategoryFromScroll() {
        if (getHeight() <= 0) {
            return;
        }
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        float rowStepPx = EMOJI_ROW_STEP * sy;
        if (rowStepPx <= 1f) {
            return;
        }
        int topRow = Math.round(emojiScrollY / rowStepPx);
        int matched = 0;
        for (int i = 0; i < EMOJI_CATEGORY_ROW_ANCHORS.length; i++) {
            if (topRow >= EMOJI_CATEGORY_ROW_ANCHORS[i]) {
                matched = i;
            } else {
                break;
            }
        }
        selectedEmojiCategory = matched;
    }

    private void clampEmojiScroll() {
        emojiScrollY = Math.max(0f, Math.min(maxEmojiScroll(), emojiScrollY));
    }

    private float maxEmojiScroll() {
        if (rows == null || rows.size() <= 1 || getHeight() <= 0) {
            return 0f;
        }
        float maxBottom = 0f;
        for (int rowIndex = 0; rowIndex < rows.size() - 1; rowIndex++) {
            for (KeyboardKey key : rows.get(rowIndex)) {
                maxBottom = Math.max(maxBottom, key.bounds.bottom);
            }
        }
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        return Math.max(0f, maxBottom - EMOJI_GRID_BOTTOM * sy + 14f * sy);
    }

    private float emojiScaleY(int width) {
        int height = getHeight() > 0 ? getHeight() : desiredKeyboardHeight(width);
        return height / EMOJI_REF_HEIGHT;
    }

    private void init() {
        setWillNotDraw(false);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        iconFillPaint.setStyle(Paint.Style.FILL);

        caretUnderlinePaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setTextAlign(Paint.Align.CENTER);
        preferences = KeyboardPreferences.getInstance(getContext());
        feedback = new KeyboardFeedback(getContext());
        ViewConfiguration vc = ViewConfiguration.get(getContext());
        touchSlop = vc.getScaledTouchSlop();
        minFlingVelocity = vc.getScaledMinimumFlingVelocity();
        maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
        emojiScroller = new OverScroller(getContext());
        tapSlopPx = Math.max(touchSlop * 2.0f, dp(16));
        hysteresisPx = dp(12);
        snapPx = dp(24);
        popupController = new KeyPopupController();
        applyPalette(IosKeyboardTheme.Palette.of(getContext()));
        rebuildRows();
    }

    private void rebuildRows() {
        if (pointers.size() > 0 && symbolSlidePointerId < 0) {
            layoutDirty = true;
            return;
        }
        layoutDirty = false;
        staticKeysDirty = true;
        rows = IosKeyboardLayout.rows(
                mode,
                shifted,
                capsLocked,
                language,
                chineseKeyboardLayout,
                composing,
                punctuationStripVisible,
                recentEmojis);
        if (getWidth() > 0 && getHeight() > 0) {
            layoutKeys(getWidth(), getHeight());
        }
    }

    private void layoutKeys(int width, int height) {
        if (rows == null) {
            return;
        }
        if (layoutFromIosReference(width, height)) {
            rebuildHitIndex();
            return;
        }

        float outerPadding = dp(3);
        float horizontalGap = dp(5.5f);
        float verticalGap = dp(11);
        float bottomInset = dp(8);
        float topInset = dp(8);
        float rowHeight = (height - topInset - bottomInset - verticalGap * (rows.size() - 1)) / rows.size();
        float letterUnitWidth = (width - outerPadding * 2 - horizontalGap * 9) / 10f;

        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<KeyboardKey> row = rows.get(rowIndex);
            float y = topInset + rowIndex * (rowHeight + verticalGap);

            if (mode == KeyboardMode.LETTERS
                    && !(language == InputLanguage.CHINESE && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY)
                    && rowIndex < 3) {
                layoutLetterRow(width, rowIndex, row, y, rowHeight, outerPadding,
                        horizontalGap, letterUnitWidth);
            } else {
                layoutWeightedRow(width, row, y, rowHeight, outerPadding, horizontalGap);
            }
        }
        rebuildHitIndex();
    }

    private boolean layoutFromIosReference(int width, int height) {
        if (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && mode == KeyboardMode.LETTERS) {
            layoutChineseNineKey(width, 660f, false);
            if (punctuationStripVisible) {
                layoutPunctuationStrip(width);
            }
            ensureKeyboardBottomPadding(height);
            return true;
        }
        if (mode == KeyboardMode.NUMBERS
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            layoutChineseNineKey(width, 660f, true);
            ensureKeyboardBottomPadding(height);
            return true;
        }
        if ((mode == KeyboardMode.SYMBOLS || mode == KeyboardMode.SYMBOLS_MORE)
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            layoutChineseNineKeySymbols(width);
            ensureKeyboardBottomPadding(height);
            return true;
        }
        if (mode == KeyboardMode.LETTERS
                && (language == InputLanguage.ENGLISH
                || chineseKeyboardLayout != ChineseKeyboardLayout.NINE_KEY)) {
            layoutQwertyLetters(width);
            ensureKeyboardBottomPadding(height);
            return true;
        }
        if (mode == KeyboardMode.NUMBERS || mode == KeyboardMode.SYMBOLS || mode == KeyboardMode.SYMBOLS_MORE) {
            layoutQwertySymbols(width);
            ensureKeyboardBottomPadding(height);
            return true;
        }
        if (mode == KeyboardMode.EMOJI) {
            layoutEmojiPanel(width);
            return true;
        }
        return false;
    }

    private void layoutEmojiPanel(int width) {
        float sx = width / EMOJI_REF_WIDTH;
        float sy = emojiScaleY(width);
        float left = 34f * sx;
        float right = width - 34f * sx;
        float cellWidth = (right - left) / 8f;
        float cellHeight = 118f * sy;
        float cellHorizontalInset = 10f * sx;
        float[] centersX = new float[8];
        for (int i = 0; i < centersX.length; i++) {
            centersX[i] = left + cellWidth * (i + 0.5f);
        }
        int emojiRows = Math.max(0, rows.size() - 1);
        for (int rowIndex = 0; rowIndex < emojiRows; rowIndex++) {
            List<KeyboardKey> row = rows.get(rowIndex);
            for (int i = 0; i < row.size(); i++) {
                float cx = centersX[Math.min(i, centersX.length - 1)];
                float cy = (EMOJI_GRID_TOP + 54f + rowIndex * EMOJI_ROW_STEP) * sy;
                row.get(i).bounds.set(
                        cx - cellWidth / 2f + cellHorizontalInset,
                        cy - cellHeight / 2f,
                        cx + cellWidth / 2f - cellHorizontalInset,
                        cy + cellHeight / 2f);
            }
        }
        if (!rows.isEmpty()) {
            List<KeyboardKey> bottom = rows.get(rows.size() - 1);
            if (bottom.size() > 0) {
                bottom.get(0).bounds.set(30 * sx, 835 * sy, 145 * sx, 940 * sy);
            }
            if (bottom.size() > 1) {
                bottom.get(1).bounds.set(1175 * sx, 835 * sy, 1300 * sx, 940 * sy);
            }
        }
        clampEmojiScroll();
    }

    private void layoutQwertyLetters(int width) {
        float ref = 662f;
        applyFrames(rows.get(0), width, ref, new float[][]{
                {12, 24, 113, 135}, {144, 24, 113, 135}, {276, 24, 111, 135}, {406, 24, 113, 135}, {538, 24, 113, 135},
                {670, 24, 111, 135}, {800, 24, 113, 135}, {932, 24, 113, 135}, {1064, 24, 113, 135}, {1196, 24, 111, 135}
        });
        applyFrames(rows.get(1), width, ref, new float[][]{
                {78, 192, 113, 135}, {210, 192, 113, 135}, {342, 192, 111, 135}, {472, 192, 113, 135}, {604, 192, 113, 135},
                {736, 192, 111, 135}, {866, 192, 113, 135}, {998, 192, 113, 135}, {1130, 192, 111, 135}
        });
        applyFrames(rows.get(2), width, ref, new float[][]{
                {12, 360, 153, 135}, {210, 360, 113, 135}, {342, 360, 111, 135}, {472, 360, 113, 135}, {604, 360, 113, 135},
                {736, 360, 111, 135}, {866, 360, 113, 135}, {998, 360, 113, 135}, {1156, 360, 151, 135}
        });
        applyFrames(rows.get(3), width, ref, new float[][]{
                {12, 528, 145, 135}, {176, 528, 147, 135}, {342, 528, 637, 135}, {998, 528, 309, 135}
        });
    }

    private void layoutQwertySymbols(int width) {
        float ref = 662f;
        applyFrames(rows.get(0), width, ref, new float[][]{
                {12, 24, 113, 135}, {144, 24, 113, 135}, {276, 24, 111, 135}, {406, 24, 113, 135}, {538, 24, 113, 135},
                {670, 24, 111, 135}, {800, 24, 113, 135}, {932, 24, 113, 135}, {1064, 24, 113, 135}, {1196, 24, 111, 135}
        });
        applyFrames(rows.get(1), width, ref, new float[][]{
                {12, 192, 113, 135}, {144, 192, 113, 135}, {276, 192, 111, 135}, {406, 192, 113, 135}, {538, 192, 113, 135},
                {670, 192, 111, 135}, {800, 192, 113, 135}, {932, 192, 113, 135}, {1064, 192, 113, 135}, {1196, 192, 111, 135}
        });
        layoutQwertySymbolThirdRow(width, ref);
        applyFrames(rows.get(3), width, ref, new float[][]{
                {12, 528, 145, 135}, {176, 528, 147, 135}, {342, 528, 637, 135}, {998, 528, 309, 135}
        });
    }

    private void layoutQwertySymbolThirdRow(int width, float referenceHeight) {
        List<KeyboardKey> row = rows.get(2);
        if (row.size() != 7) {
            applyFrames(row, width, referenceHeight, new float[][]{
                    {12, 360, 153, 135}, {188, 360, 135, 135}, {346, 360, 135, 135}, {504, 360, 135, 135},
                    {662, 360, 135, 135}, {820, 360, 135, 135}, {978, 360, 135, 135}, {1156, 360, 151, 135}
            });
            return;
        }

        float sx = width / 1320f;
        float sy = desiredKeyboardHeight(width) / referenceHeight;
        float y = 360f * sy;
        float h = 135f * sy;
        float x = 12f * sx;
        float gap = 22f * sx;
        float sideWidth = 153f * sx;
        float deleteWidth = 151f * sx;
        float right = 1307f * sx;
        float middleWidth = (right - x - sideWidth - deleteWidth - gap * 6f) / 5f;

        row.get(0).bounds.set(x, y, x + sideWidth, y + h);
        x += sideWidth + gap;
        for (int i = 1; i <= 5; i++) {
            row.get(i).bounds.set(x, y, x + middleWidth, y + h);
            x += middleWidth + gap;
        }
        row.get(6).bounds.set(x, y, x + deleteWidth, y + h);
    }

    private void layoutChineseNineKeySymbols(int width) {
        float ref = 688f;
        applyFrames(rows.get(0), width, ref, new float[][]{
                {12, 50, 113, 135}, {144, 50, 113, 135}, {276, 50, 111, 135}, {406, 50, 113, 135}, {538, 50, 113, 135},
                {670, 50, 111, 135}, {800, 50, 113, 135}, {932, 50, 113, 135}, {1064, 50, 113, 135}, {1196, 50, 111, 135}
        });
        applyFrames(rows.get(1), width, ref, new float[][]{
                {12, 218, 113, 135}, {144, 218, 113, 135}, {276, 218, 111, 135}, {406, 218, 113, 135}, {538, 218, 113, 135},
                {670, 218, 111, 135}, {800, 218, 113, 135}, {932, 218, 113, 135}, {1064, 218, 113, 135}, {1196, 218, 111, 135}
        });
        applyFrames(rows.get(2), width, ref, new float[][]{
                {12, 386, 153, 135}, {188, 386, 135, 135}, {346, 386, 135, 135}, {504, 386, 135, 135},
                {662, 386, 135, 135}, {820, 386, 135, 135}, {978, 386, 135, 135}, {1156, 386, 151, 135}
        });
        applyFrames(rows.get(3), width, ref, new float[][]{
                {12, 554, 309, 135}, {342, 554, 637, 135}, {998, 554, 309, 135}
        });
    }

    private void layoutChineseNineKey(int width, float ref, boolean hasFourBottomKeys) {
        applyFrames(rows.get(0), width, ref, new float[][]{
                {10, 4, 245, 147}, {274, 4, 245, 147}, {538, 4, 245, 147}, {802, 4, 245, 147}, {1066, 4, 245, 147}
        });
        applyFrames(rows.get(1), width, ref, new float[][]{
                {10, 172, 245, 147}, {274, 172, 245, 147}, {538, 172, 245, 147}, {802, 172, 245, 147}, {1066, 172, 245, 147}
        });
        applyFrames(rows.get(2), width, ref, new float[][]{
                {10, 340, 245, 147}, {274, 340, 245, 147}, {538, 340, 245, 147}, {802, 340, 245, 147}, {1066, 340, 245, 315}
        });
        if (hasFourBottomKeys) {
            applyFrames(rows.get(3), width, ref, new float[][]{
                    {10, 508, 245, 147}, {274, 508, 245, 147}, {538, 508, 245, 147}, {802, 508, 245, 147}
            });
        } else {
            applyFrames(rows.get(3), width, ref, new float[][]{
                    {10, 508, 245, 147}, {274, 508, 245, 147}, {538, 508, 509, 147}
            });
        }
    }

    private void layoutPunctuationStrip(int width) {
        if (rows.size() < 5) {
            return;
        }
        if (rows.size() > 2 && rows.get(2).size() > 4) {
            KeyboardKey sideAction = rows.get(2).get(4);
            sideAction.bounds.set(
                    sideAction.bounds.left,
                    sideAction.bounds.top,
                    sideAction.bounds.right,
                    sideAction.bounds.top + sideAction.bounds.width() * 147f / 245f);
        }
        List<KeyboardKey> strip = rows.get(4);
        float sx = width / 1320f;
        float sy = desiredKeyboardHeight(width) / 660f;
        float y = 508f * sy;
        float height = 147f * sy;
        float left = 10f * sx;
        float right = 1310f * sx;
        float gap = 10f * sx;
        float itemWidth = (right - left - gap * (strip.size() - 1)) / strip.size();
        for (int i = 0; i < strip.size(); i++) {
            float x = left + i * (itemWidth + gap);
            strip.get(i).bounds.set(x, y, x + itemWidth, y + height);
        }
    }

    private void applyFrames(List<KeyboardKey> row, int width, float referenceHeight, float[][] frames) {
        float sx = width / 1320f;
        float sy = desiredKeyboardHeight(width) / referenceHeight;
        int count = Math.min(row.size(), frames.length);
        for (int i = 0; i < count; i++) {
            float[] f = frames[i];
            row.get(i).bounds.set(f[0] * sx, f[1] * sy, (f[0] + f[2]) * sx, (f[1] + f[3]) * sy);
        }
    }

    private void ensureKeyboardBottomPadding(int height) {
        float maxBottom = 0f;
        for (List<KeyboardKey> row : rows) {
            for (KeyboardKey key : row) {
                maxBottom = Math.max(maxBottom, key.bounds.bottom);
            }
        }
        float allowedBottom = height - dp(4);
        float overflow = maxBottom - allowedBottom;
        if (overflow <= 0f) {
            return;
        }
        for (List<KeyboardKey> row : rows) {
            for (KeyboardKey key : row) {
                key.bounds.offset(0f, -overflow);
            }
        }
    }

    private void layoutLetterRow(
            int width,
            int rowIndex,
            List<KeyboardKey> row,
            float y,
            float rowHeight,
            float outerPadding,
            float horizontalGap,
            float letterUnitWidth
    ) {
        float x = outerPadding;
        if (rowIndex == 1) {
            float rowWidth = row.size() * letterUnitWidth + (row.size() - 1) * horizontalGap;
            x = (width - rowWidth) / 2f;
        } else if (rowIndex == 2) {
            float rowWidth = 0f;
            for (KeyboardKey key : row) {
                rowWidth += key.widthUnits * letterUnitWidth;
            }
            rowWidth += (row.size() - 1) * horizontalGap;
            x = (width - rowWidth) / 2f;
        }

        for (KeyboardKey key : row) {
            float keyWidth = key.widthUnits * letterUnitWidth;
            key.bounds.set(x, y, x + keyWidth, y + rowHeight);
            x += keyWidth + horizontalGap;
        }
    }

    private void layoutWeightedRow(
            int width,
            List<KeyboardKey> row,
            float y,
            float rowHeight,
            float outerPadding,
            float horizontalGap
    ) {
        float totalUnits = 0f;
        for (KeyboardKey key : row) {
            totalUnits += key.widthUnits;
        }
        float available = width - outerPadding * 2 - horizontalGap * (row.size() - 1);
        float unitWidth = available / totalUnits;
        float x = outerPadding;
        for (KeyboardKey key : row) {
            float keyWidth = unitWidth * key.widthUnits;
            key.bounds.set(x, y, x + keyWidth, y + rowHeight);
            x += keyWidth + horizontalGap;
        }
    }

    private Paint pressedFillFor(KeyboardKey key) {
        if (key.action == KeyAction.RETURN) {
            return actionPressedPaint;
        }
        if (isSpecial(key)) {
            return functionPressedPaint;
        }
        return characterPressedPaint;
    }

    void setKeyPopupView(KeyPopupView popupView) {
        this.popupView = popupView;
        if (!keyPopupEnabled && popupView != null) {
            popupView.hide();
        }
    }

    private void applyPopupCommand(KeyPopupController.Command cmd) {
        if (popupView == null || cmd == null) {
            return;
        }
        int keyboardTop = keyboardTopInPopupCoords();
        switch (cmd.kind) {
            case SHOW:
                popupView.show(cmd.label, cmd.anchor, keyboardTop);
                break;
            case UPDATE:
                popupView.update(cmd.label, cmd.anchor, keyboardTop);
                break;
            case HIDE:
                popupView.hide();
                break;
            case NOOP:
            default:
                break;
        }
    }

    private int keyboardTopInPopupCoords() {
        if (popupView == null) {
            return getTop();
        }
        getLocationInWindow(keyboardWindowLocation);
        popupView.getLocationInWindow(popupWindowLocation);
        return keyboardWindowLocation[1] - popupWindowLocation[1];
    }

    private void drawKeyShadow(Canvas canvas, KeyboardKey key, RectF r, float radius) {
        Paint shadowPaint = isSpecial(key) ? functionShadowPaint : characterShadowPaint;
        float scale = IosKeyboardTheme.scale(getWidth());
        // KEY_SHADOW_OFFSET_DP * scale is naturally ≈ 1pt on the iOS reference width
        // (≤ 1f when scale ≤ 1); Math.max(1f, ...) guarantees the sliver stays visible
        // on smaller widths without ever exceeding 1pt at the reference resolution.
        float offset = Math.max(1f, IosKeyboardTheme.KEY_SHADOW_OFFSET_DP * scale);
        canvas.drawRoundRect(r.left, r.top + offset, r.right, r.bottom + offset,
                radius, radius, shadowPaint);
    }

    private void drawKey(Canvas canvas, KeyboardKey key, boolean pressed) {
        if (isPunctuationStripKey(key)) {
            drawPunctuationStripKey(canvas, key);
            return;
        }

        boolean effectiveShifted = isEffectiveShifted();
        Paint fill = isSpecial(key) ? specialKeyPaint : keyPaint;
        if (key.action == KeyAction.RETURN && returnKeyIsAction) {
            fill = actionKeyPaint;
        } else if (key.action == KeyAction.RETURN) {
            fill = specialKeyPaint;
        }
        // Shift key turns high-contrast active fill when ON, Caps Lock, or chord-held.
        if (key.action == KeyAction.SHIFT && effectiveShifted) {
            fill = shiftActivePaint;
        }
        if (pressed) {
            fill = pressedFillFor(key);
        }
        RectF r = key.bounds;
        float scale = IosKeyboardTheme.scale(getWidth());
        float radius = Math.max(dp(5), 12f * scale);
        drawKeyShadow(canvas, key, r, radius);
        canvas.drawRoundRect(r, radius, radius, fill);

        boolean trackpadActive = isSpaceTrackpadActive();
        if (trackpadActive && key.action != KeyAction.SPACE) {
            return;
        }

        boolean isActionReturn = key.action == KeyAction.RETURN && returnKeyIsAction;
        textPaint.setColor(isActionReturn ? Color.WHITE : palette.textPrimary);
        textPaint.setTextSize(textSizeFor(key));
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        if (key.action == KeyAction.BACKSPACE) {
            drawBackspaceIcon(canvas, r);
        } else if (key.action == KeyAction.SHIFT) {
            drawShiftIcon(canvas, r, effectiveShifted);
        } else if (key.action == KeyAction.MODE_EMOJI) {
            drawSmileIcon(canvas, r);
        } else if (isNineKeyLetterCluster(key)) {
            drawNineKeyLetterCluster(canvas, key, r);
        } else if (isNineKeyPunctuationCluster(key)) {
            drawNineKeyPunctuationCluster(canvas, key, r);
        } else if (isNineKeyCaretKey(key)) {
            drawNineKeyCaretKey(canvas, r);
        } else {
            String label = displayLabel(key);
            if (key.action == KeyAction.CHARACTER
                    && mode == KeyboardMode.LETTERS
                    && !(language == InputLanguage.CHINESE
                    && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY)) {
                label = KeyHitResolver.applyLetterCase(label, effectiveShifted);
            }
            drawLabel(canvas, label, r, textPaint);
        }

        if (key.action == KeyAction.SHIFT && capsLocked) {
            drawCapsLockMark(canvas, r);
        }
    }

    private void drawPunctuationStripKey(Canvas canvas, KeyboardKey key) {
        float scale = IosKeyboardTheme.scale(getWidth());
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(palette.textPrimary);
        textPaint.setTextSize(Math.max(dp(18), 42f * scale));
        drawLabel(canvas, key.label, key.bounds, textPaint);
    }

    private void drawBackspaceIcon(Canvas canvas, RectF r) {
        float scale = IosKeyboardTheme.scale(getWidth());
        float cx = r.centerX();
        float cy = r.centerY();
        float w = 52f * scale;
        float h = 38f * scale;
        // Filled shape (iOS style)
        reusablePath.reset();
        reusablePath.moveTo(cx - w * 0.18f, cy - h * 0.5f);
        reusablePath.lineTo(cx + w * 0.5f, cy - h * 0.5f);
        reusablePath.quadTo(cx + w * 0.62f, cy - h * 0.5f, cx + w * 0.62f, cy - h * 0.38f);
        reusablePath.lineTo(cx + w * 0.62f, cy + h * 0.38f);
        reusablePath.quadTo(cx + w * 0.62f, cy + h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
        reusablePath.lineTo(cx - w * 0.18f, cy + h * 0.5f);
        reusablePath.lineTo(cx - w * 0.62f, cy);
        reusablePath.close();
        iconFillPaint.setColor(palette.textPrimary);
        canvas.drawPath(reusablePath, iconFillPaint);
        // Contrasting X inside the filled shape
        iconPaint.setColor(palette.backspaceCross);
        iconPaint.setStrokeWidth(Math.max(dp(1.5f), 3.8f * scale));
        canvas.drawLine(cx + w * 0.06f, cy - h * 0.18f, cx + w * 0.34f, cy + h * 0.18f, iconPaint);
        canvas.drawLine(cx + w * 0.34f, cy - h * 0.18f, cx + w * 0.06f, cy + h * 0.18f, iconPaint);
        iconPaint.setColor(palette.textPrimary);
    }

    private void drawShiftIcon(Canvas canvas, RectF r, boolean effectiveShifted) {
        float scale = IosKeyboardTheme.scale(getWidth());
        iconPaint.setColor(palette.textPrimary);
        iconPaint.setStrokeWidth(Math.max(dp(1.4f), 3.4f * scale));
        float cx = r.centerX();
        float cy = r.centerY() + 2f * scale;
        float w = 48f * scale;
        float h = 44f * scale;
        reusablePath.reset();
        reusablePath.moveTo(cx, cy - h * 0.58f);
        reusablePath.lineTo(cx + w * 0.46f, cy - h * 0.08f);
        reusablePath.lineTo(cx + w * 0.22f, cy - h * 0.08f);
        reusablePath.lineTo(cx + w * 0.22f, cy + h * 0.5f);
        reusablePath.lineTo(cx - w * 0.22f, cy + h * 0.5f);
        reusablePath.lineTo(cx - w * 0.22f, cy - h * 0.08f);
        reusablePath.lineTo(cx - w * 0.46f, cy - h * 0.08f);
        reusablePath.close();
        // iOS: hollow (stroke) when OFF, filled when ON, Caps Lock, or chord-held
        if (effectiveShifted) {
            iconFillPaint.setColor(palette.shiftActiveIcon);
            canvas.drawPath(reusablePath, iconFillPaint);
        } else {
            canvas.drawPath(reusablePath, iconPaint);
        }
    }

    private void drawSmileIcon(Canvas canvas, RectF r) {
        float scale = IosKeyboardTheme.scale(getWidth());
        iconPaint.setColor(palette.textPrimary);
        iconPaint.setStrokeWidth(Math.max(dp(1.4f), 4f * scale));
        float cx = r.centerX();
        float cy = r.centerY();
        float radius = 35f * scale;
        canvas.drawCircle(cx, cy, radius, iconPaint);
        iconFillPaint.setColor(palette.textPrimary);
        canvas.drawCircle(cx - 13f * scale, cy - 9f * scale, 4f * scale, iconFillPaint);
        canvas.drawCircle(cx + 13f * scale, cy - 9f * scale, 4f * scale, iconFillPaint);
        canvas.drawArc(cx - 17f * scale, cy - 6f * scale, cx + 17f * scale,
                cy + 24f * scale, 10, 160, false, iconPaint);
    }

    private void drawNineKeyPunctuationCluster(Canvas canvas, KeyboardKey key, RectF r) {
        float scale = IosKeyboardTheme.scale(getWidth());
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setColor(palette.textPrimary);
        textPaint.setTextAlign(Paint.Align.CENTER);

        if ("，。?!".equals(key.label)) {
            drawCompactPunctuationText(canvas, r, scale);
            return;
        }

        textPaint.setTextSize(Math.max(dp(15), 34f * scale));
        drawLabel(canvas, key.label, r, textPaint);
    }

    private void drawNineKeyLetterCluster(Canvas canvas, KeyboardKey key, RectF r) {
        float scale = IosKeyboardTheme.scale(getWidth());
        String letters = key.label;
        int count = letters.length();
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setColor(palette.textPrimary);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(Math.max(dp(18), (count == 4 ? 40f : 42f) * scale));
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = r.centerY() - (fm.ascent + fm.descent) / 2f;
        float gap = Math.max(dp(2), (count == 4 ? 8f : 9f) * scale);
        float totalWidth = gap * Math.max(0, count - 1);
        for (int i = 0; i < count; i++) {
            totalWidth += textPaint.measureText(letters, i, i + 1);
        }
        float x = r.centerX() - totalWidth / 2f;
        for (int i = 0; i < count; i++) {
            float letterWidth = textPaint.measureText(letters, i, i + 1);
            canvas.drawText(letters, i, i + 1, x + letterWidth / 2f, baseline, textPaint);
            x += letterWidth + gap;
        }
    }

    private void drawCompactPunctuationText(Canvas canvas, RectF r, float scale) {
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(palette.textPrimary);

        float cx = r.centerX();
        float cy = r.centerY();
        float markSize = Math.max(dp(17), 39f * scale);
        textPaint.setTextSize(markSize);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        drawPunctuationGlyphOnBaseline(canvas, ",", cx - 39f * scale,
                baseline - 7f * scale, Math.max(dp(19), 43f * scale));
        drawManualIdeographicPeriod(canvas, cx - 17f * scale, cy + 9f * scale, scale);
        textPaint.setTextSize(markSize);
        canvas.drawText("?", cx + 19f * scale, baseline, textPaint);
        canvas.drawText("!", cx + 43f * scale, baseline, textPaint);
    }

    private void drawPunctuationGlyphOnBaseline(
            Canvas canvas,
            String glyph,
            float cx,
            float baseline,
            float textSize) {
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(palette.textPrimary);
        textPaint.setTextSize(textSize);
        canvas.drawText(glyph, cx, baseline, textPaint);
    }

    private void drawManualIdeographicPeriod(Canvas canvas, float cx, float cy, float scale) {
        Paint paint = iconPaint;
        paint.setColor(palette.textPrimary);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(1f), 2.35f * scale));
        float radius = Math.max(dp(2.4f), 5.1f * scale);
        canvas.drawCircle(cx, cy, radius, paint);
    }

    private void drawNineKeyCaretKey(Canvas canvas, RectF r) {
        float scale = IosKeyboardTheme.scale(getWidth());
        float cx = r.centerX();
        float cy = r.centerY();
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT);
        textPaint.setColor(palette.textPrimary);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(Math.max(dp(18), 42f * scale));
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        canvas.drawText("^^", cx, cy - (fm.ascent + fm.descent) / 2f - 8f * scale, textPaint);
        caretUnderlinePaint.setStrokeWidth(Math.max(dp(1.5f), 4f * scale));
        canvas.drawLine(cx - 14f * scale, cy + 22f * scale, cx + 14f * scale, cy + 22f * scale, caretUnderlinePaint);
    }

    private void drawEmojiPanel(Canvas canvas) {
        canvas.drawColor(palette.emojiBg);
        float sx = getWidth() / EMOJI_REF_WIDTH;
        float sy = getHeight() / EMOJI_REF_HEIGHT;
        float gridTop = EMOJI_GRID_TOP * sy;
        float gridBottom = EMOJI_GRID_BOTTOM * sy;

        canvas.save();
        canvas.clipRect(0f, gridTop, getWidth(), gridBottom);
        canvas.translate(0f, -emojiScrollY);
        int emojiRows = Math.max(0, rows.size() - 1);
        for (int rowIndex = 0; rowIndex < emojiRows; rowIndex++) {
            for (KeyboardKey key : rows.get(rowIndex)) {
                float drawTop = key.bounds.top - emojiScrollY;
                float drawBottom = key.bounds.bottom - emojiScrollY;
                if (drawBottom < gridTop || drawTop > gridBottom) {
                    continue;
                }
                if (key == pressedKey && !emojiTouchMoved) {
                    canvas.drawOval(key.bounds, emojiPressPaint);
                }
                textPaint.setColor(palette.textPrimary);
                textPaint.setTextSize(Math.max(dp(24), 56f * sx));
                drawLabel(canvas, key.label, key.bounds, textPaint);
            }
        }
        canvas.restore();

        emojiDividerPaint.setStrokeWidth(Math.max(1f, 1.2f * sy));
        canvas.drawLine(0f, 812 * sy, getWidth(), 812 * sy, emojiDividerPaint);

        if (!rows.isEmpty()) {
            List<KeyboardKey> bottom = rows.get(rows.size() - 1);
            textPaint.setColor(palette.textPrimary);
            textPaint.setTextSize(Math.max(dp(17), 38f * sx));
            if (bottom.size() > 0) {
                drawLabel(canvas, "ABC", bottom.get(0).bounds, textPaint);
            }
            if (bottom.size() > 1) {
                drawBackspaceIcon(canvas, bottom.get(1).bounds);
            }
        }

        textPaint.setColor(palette.textSecondary);
        textPaint.setTextSize(Math.max(dp(20), 42f * sx));
        canvas.drawCircle((235 + selectedEmojiCategory * 110) * sx, 888 * sy, 43 * sx, emojiSelectedCatPaint);
        for (int i = 0; i < EMOJI_CATEGORIES.length; i++) {
            canvas.drawText(EMOJI_CATEGORIES[i], (235 + i * 110) * sx, 902 * sy, textPaint);
        }
    }

    private void drawCapsLockMark(Canvas canvas, RectF r) {
        capsLockMarkPaint.setStrokeWidth(dp(2));
        float y = r.bottom - dp(10);
        canvas.drawLine(r.centerX() - dp(7), y, r.centerX() + dp(7), y, capsLockMarkPaint);
    }

    void setReturnKeyAppearance(String label, boolean isAction) {
        String nextLabel = label == null ? "return" : label;
        if (nextLabel.equals(this.returnKeyLabel) && this.returnKeyIsAction == isAction) {
            return;
        }
        this.returnKeyLabel = nextLabel;
        this.returnKeyIsAction = isAction;
        staticKeysDirty = true;
        invalidate();
    }

    void setSensitiveInput(boolean sensitive) {
        this.sensitiveInput = sensitive;
    }

    boolean isSensitiveInput() {
        return sensitiveInput;
    }

    private String displayLabel(KeyboardKey key) {
        if (key.action == KeyAction.RETURN) {
            return returnKeyLabel;
        }
        if (key.action == KeyAction.SHIFT) {
            return "⇧";
        }
        if (key.action == KeyAction.BACKSPACE) {
            return "⌫";
        }
        if (key.action == KeyAction.SWITCH_INPUT_METHOD) {
            return "◎";
        }
        return key.label;
    }

    private void drawLabel(Canvas canvas, String label, RectF r, TextPaint paint) {
        if (label == null || label.isEmpty()) {
            return;
        }
        float originalSize = paint.getTextSize();
        Paint.Align originalAlign = paint.getTextAlign();
        paint.setTextAlign(Paint.Align.CENTER);
        if (label.indexOf('\n') < 0) {
            fitSingleLineTextSize(label, r, paint);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = r.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, r.centerX(), baseline, paint);
        } else {
            String[] lines = label.split("\n", -1);
            fitTextSize(lines, r, paint);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * (lines.length > 1 ? 0.92f : 1f);
            float firstBaseline = r.centerY() - (lineHeight * (lines.length - 1)) / 2f
                    - (fm.ascent + fm.descent) / 2f;
            for (int i = 0; i < lines.length; i++) {
                canvas.drawText(lines[i], r.centerX(), firstBaseline + i * lineHeight, paint);
            }
        }
        paint.setTextSize(originalSize);
        paint.setTextAlign(originalAlign);
    }

    private void fitSingleLineTextSize(String line, RectF r, TextPaint paint) {
        float maxWidth = Math.max(dp(18), r.width() - Math.max(dp(10), 28f * IosKeyboardTheme.scale(getWidth())));
        float minSize = dp(13);
        float measured = paint.measureText(line);
        if (measured > maxWidth && measured > 0f) {
            paint.setTextSize(Math.max(minSize, paint.getTextSize() * (maxWidth / measured)));
        }
    }

    private void fitTextSize(String[] lines, RectF r, TextPaint paint) {
        float maxWidth = Math.max(dp(18), r.width() - Math.max(dp(10), 28f * IosKeyboardTheme.scale(getWidth())));
        float minSize = dp(13);
        while (paint.getTextSize() > minSize) {
            boolean fits = true;
            for (String line : lines) {
                if (paint.measureText(line) > maxWidth) {
                    fits = false;
                    break;
                }
            }
            if (fits) {
                return;
            }
            paint.setTextSize(paint.getTextSize() * 0.92f);
        }
    }

    private float textSizeFor(KeyboardKey key) {
        float scale = IosKeyboardTheme.scale(getWidth());
        if (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            if (key.action == KeyAction.RETURN || key.action == KeyAction.CONFIRM_COMPOSITION) {
                return Math.max(dp(18), 44f * scale);
            }
            if (key.action == KeyAction.SWITCH_CHINESE_LAYOUT) {
                return Math.max(dp(16), 38f * scale);
            }
            if (key.action == KeyAction.SPACE
                    || key.action == KeyAction.SELECT_WORDS
                    || key.action == KeyAction.SEPARATOR) {
                return Math.max(dp(17), 43f * scale);
            }
            if (key.action != KeyAction.CHARACTER) {
                return Math.max(dp(17), 42f * scale);
            }
            return Math.max(dp(18), 54f * scale);
        }
        if (key.action == KeyAction.RETURN) {
            return Math.max(dp(18), 46f * scale);
        }
        if (key.label != null && key.label.contains("\n")) {
            return Math.max(dp(16), 32f * scale);
        }
        if (key.action == KeyAction.CHARACTER) {
            return Math.max(dp(19), 64f * scale);
        }
        if (key.action == KeyAction.SPACE) {
            return Math.max(dp(16), 42f * scale);
        }
        return Math.max(dp(16), 42f * scale);
    }

    private boolean isSpecial(KeyboardKey key) {
        if (key.action == KeyAction.PUNCTUATION_PICKER
                || key.action == KeyAction.SEPARATOR
                || key.action == KeyAction.SELECT_WORDS
                || (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && key.action == KeyAction.SWITCH_CHINESE_LAYOUT)) {
            return false;
        }
        return key.action != KeyAction.CHARACTER && key.action != KeyAction.SPACE;
    }

    private boolean isNineKeyPunctuationCluster(KeyboardKey key) {
        return language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && (key.action == KeyAction.CHARACTER || key.action == KeyAction.PUNCTUATION_PICKER)
                && ("，。?!".equals(key.label) || ".,;".equals(key.label));
    }

    private boolean isNineKeyLetterCluster(KeyboardKey key) {
        if (language != InputLanguage.CHINESE
                || chineseKeyboardLayout != ChineseKeyboardLayout.NINE_KEY
                || key.action != KeyAction.CHARACTER
                || key.label == null) {
            return false;
        }
        String letters = key.label.replace(" ", "");
        return letters.length() >= 3 && letters.length() <= 4 && letters.matches("[A-Z]+");
    }

    private boolean isNineKeyCaretKey(KeyboardKey key) {
        return language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && ("^^".equals(key.label) || "^^_".equals(key.label));
    }

    private boolean isPunctuationStripKey(KeyboardKey key) {
        return punctuationStripVisible
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && mode == KeyboardMode.LETTERS
                && key.action == KeyAction.CHARACTER
                && key.label != null
                && key.label.length() <= 2
                && key.bounds.top > 0f;
    }

    private boolean isCoveredByPunctuationStrip(int rowIndex) {
        return punctuationStripVisible
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && mode == KeyboardMode.LETTERS
                && rows != null
                && rows.size() > 4
                && rowIndex == 3;
    }

    private KeyboardKey locateKey(float x, float y, KeyboardKey sticky, boolean useHysteresis) {
        if (hitRefs.isEmpty()) {
            rebuildHitIndex();
        }
        float sampleY = KeyHitResolver.correctY(hitRefs, x, y, hitYOffsetPx);
        int stickyId = indexOfKey(sticky);
        float hysteresis = (useHysteresis
                && sticky != null
                && !KeyHitResolver.isStickyFunction(sticky.action))
                ? hysteresisPx
                : 0f;
        int id;
        boolean useDynamicWeights = !useHysteresis
                && mode == KeyboardMode.LETTERS
                && dynamicHitBiases != null
                && preferences != null
                && preferences.isDynamicHitTargetEnabled()
                && !(language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY);
        if (useDynamicWeights) {
            float maxBiasPx = Math.max(dp(4), Math.min(dp(8), snapPx * 0.34f));
            id = KeyHitResolver.hitWeighted(
                    hitRefs, x, sampleY, stickyId, hysteresis, snapPx, dynamicHitBiases, maxBiasPx);
        } else {
            id = KeyHitResolver.hit(hitRefs, x, sampleY, stickyId, hysteresis, snapPx);
        }
        if (id < 0 || id >= flatKeys.size()) {
            return null;
        }
        return flatKeys.get(id);
    }

    private int indexOfKey(KeyboardKey key) {
        if (key == null) {
            return -1;
        }
        for (int i = 0; i < flatKeys.size(); i++) {
            if (flatKeys.get(i) == key) {
                return i;
            }
        }
        return -1;
    }

    private void rebuildHitIndex() {
        flatKeys.clear();
        hitRefs.clear();
        if (rows == null) {
            return;
        }
        float minSide = Float.MAX_VALUE;
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            if (isCoveredByPunctuationStrip(rowIndex)) {
                continue;
            }
            List<KeyboardKey> row = rows.get(rowIndex);
            for (int i = 0; i < row.size(); i++) {
                KeyboardKey key = row.get(i);
                int id = flatKeys.size();
                flatKeys.add(key);
                RectF b = key.bounds;
                int letterIndex = -1;
                if (key.action == KeyAction.CHARACTER
                        && key.output != null
                        && key.output.length() == 1) {
                    char lower = Character.toLowerCase(key.output.charAt(0));
                    if (lower >= 'a' && lower <= 'z') {
                        letterIndex = lower - 'a';
                    }
                }
                hitRefs.add(new KeyHitResolver.KeyRef(
                        id, b.left, b.top, b.right, b.bottom,
                        KeyHitResolver.isStickyFunction(key.action),
                        letterIndex));
                minSide = Math.min(minSide, Math.min(Math.max(1f, b.width()), Math.max(1f, b.height())));
            }
        }
        if (minSide < Float.MAX_VALUE) {
            hysteresisPx = Math.max(dp(10), minSide * 0.34f);
            snapPx = Math.max(dp(18), minSide * 0.42f);
            tapSlopPx = Math.max(touchSlop * 2.0f, Math.max(dp(16), minSide * 0.38f));
            // Subtle upward bias for gaps only (never large enough to steal taps from the row below).
            hitYOffsetPx = Math.min(dp(3.5f), Math.max(dp(2f), minSide * 0.08f));
        }
        staticKeysDirty = true;
    }

    private boolean shouldShowKeyPopup() {
        return keyPopupEnabled
                && !sensitiveInput
                && !(language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY);
    }

    private boolean isShiftPointerHeld() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (!p.consumed
                    && p.downKey != null
                    && p.downKey.action == KeyAction.SHIFT
                    && !p.leftDownKey) {
                return true;
            }
        }
        return false;
    }

    private boolean isEffectiveShifted() {
        return shifted || capsLocked || isShiftPointerHeld();
    }

    private void markShiftChordUsed() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.downKey != null && p.downKey.action == KeyAction.SHIFT && !p.leftDownKey) {
                p.shiftChordUsed = true;
            }
        }
    }

    private boolean isSpaceTrackpadActive() {
        for (int i = 0; i < pointers.size(); i++) {
            if (pointers.valueAt(i).spaceTrackpadArmed) {
                return true;
            }
        }
        return false;
    }

    private boolean isKeyPressed(KeyboardKey key) {
        if (key == null) {
            return false;
        }
        if (mode == KeyboardMode.EMOJI) {
            return key == pressedKey;
        }
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (!p.spaceTrackpadArmed && p.pressedKey == key) {
                return true;
            }
        }
        return false;
    }

    private void onPointerDown(int pointerId, float x, float y) {
        commitRollover();
        Pointer pointer = new Pointer(pointerId);
        pointer.downX = x;
        pointer.downY = y;
        pointer.lastX = x;
        pointer.lastY = y;
        pointer.downKey = locateKey(x, y, null, false);
        pointer.pressedKey = pointer.downKey;
        pointers.put(pointerId, pointer);
        if (pointer.downKey != null) {
            if (shouldShowKeyPopup()) {
                KeyboardKey popupKey = casedPopupKey(pointer.downKey);
                applyPopupCommand(popupController.onPress(popupKey, mode));
            }
            if (feedback != null) {
                feedback.onKeyPress(this, pointer.downKey.action);
            }
            if (pointer.downKey.action == KeyAction.BACKSPACE) {
                handler.postDelayed(pointer.armBackspace, BACKSPACE_ARM_MS);
            } else if (pointer.downKey.action == KeyAction.SPACE
                    && !composing
                    && pointers.size() == 1) {
                handler.postDelayed(pointer.armSpaceTrackpad, SPACE_TRACKPAD_DELAY_MS);
            } else if ((pointer.downKey.action == KeyAction.MODE_123
                    || pointer.downKey.action == KeyAction.MODE_SYMBOLS)
                    && mode == KeyboardMode.LETTERS
                    && pointers.size() == 1) {
                handler.postDelayed(pointer.armSymbolSlide, SYMBOL_SLIDE_DELAY_MS);
            } else if (pointers.size() == 1 && !sensitiveInput) {
                List<String> alts = KeyAlternatives.forKey(casedPopupKey(pointer.downKey), language, mode);
                if (!alts.isEmpty()) {
                    pointer.pendingAlternatives = alts;
                    handler.postDelayed(pointer.armAlternatives, ALTERNATIVES_DELAY_MS);
                }
            }
            invalidate();
        }
    }

    private void onPointerMove(int pointerId, float x, float y) {
        Pointer pointer = pointers.get(pointerId);
        if (pointer == null) {
            return;
        }
        pointer.lastX = x;
        pointer.lastY = y;
        if (pointer.alternativesActive && popupView != null) {
            int nextIndex = popupView.resolveAlternativeIndexForX(x);
            if (nextIndex != pointer.selectedAlternativeIndex) {
                pointer.selectedAlternativeIndex = nextIndex;
                popupView.setSelectedAlternativeIndex(nextIndex);
                if (feedback != null) {
                    feedback.onCursorStep(this);
                }
            }
            return;
        }
        if (pointer.spaceTrackpadArmed) {
            float stepPx = Math.max(dp(10), dp(SPACE_TRACKPAD_STEP_DP));
            float deltaX = x - pointer.trackpadAnchorX;
            int steps = (int) (deltaX / stepPx);
            if (steps != 0) {
                pointer.trackpadAnchorX += steps * stepPx;
                if (feedback != null) {
                    feedback.onCursorStep(this);
                }
                if (listener != null) {
                    listener.onMoveCursor(steps);
                }
            }
            return;
        }
        // Backspace left-swipe word delete (iOS/Gboard signature gesture)
        if (!pointer.consumed
                && !pointer.backspaceSwipeDeleted
                && pointer.downKey != null
                && pointer.downKey.action == KeyAction.BACKSPACE) {
            float dx = x - pointer.downX;
            float dy = Math.abs(y - pointer.downY);
            if (dx <= -dp(BACKSPACE_SWIPE_WORD_DP) && dy <= dp(40)) {
                pointer.backspaceSwipeDeleted = true;
                pointer.consumed = true;
                pointer.cancelBackspace();
                if (feedback != null) {
                    feedback.onLongPress(this);
                }
                if (listener != null) {
                    listener.onDeleteWord();
                }
                invalidate();
                return;
            }
        }
        // Fast drag off 123 / #@¥ immediately activates temporary symbol-slide layer.
        if (!pointer.symbolSlideActive
                && pointer.downKey != null
                && (pointer.downKey.action == KeyAction.MODE_123
                || pointer.downKey.action == KeyAction.MODE_SYMBOLS)
                && mode == KeyboardMode.LETTERS
                && pointers.size() == 1
                && !KeyHitResolver.isTap(pointer.downX, pointer.downY, x, y, dp(14))) {
            enterSymbolSlide(pointer);
        }
        KeyboardKey current = locateKey(x, y, pointer.pressedKey, true);
        if (current == pointer.pressedKey) {
            return;
        }
        if (current != pointer.downKey) {
            pointer.leftDownKey = true;
            pointer.cancelSpaceTrackpad();
            pointer.cancelAlternatives();
        }
        boolean leftBackspace = pointer.pressedKey != null
                && pointer.pressedKey.action == KeyAction.BACKSPACE;
        pointer.pressedKey = current;
        if (leftBackspace && (current == null || current.action != KeyAction.BACKSPACE)) {
            pointer.cancelBackspace();
        }
        if (!pointer.consumed
                && !pointer.symbolSlideActive
                && current != null
                && current.action == KeyAction.BACKSPACE
                && !pointer.backspaceArmed) {
            pointer.cancelBackspace();
            handler.postDelayed(pointer.armBackspace, BACKSPACE_ARM_MS);
        }
        if (shouldShowKeyPopup()) {
            if (current == null) {
                applyPopupCommand(popupController.onMoveOut());
            } else {
                applyPopupCommand(popupController.onMoveTo(casedPopupKey(current), mode));
            }
        }
        invalidate();
    }

    private void onPointerUp(int pointerId, float x, float y) {
        Pointer pointer = pointers.get(pointerId);
        if (pointer == null) {
            return;
        }
        pointer.cancelAllTimers();

        if (pointer.alternativesActive) {
            String chosen = (pointer.pendingAlternatives != null
                    && pointer.selectedAlternativeIndex >= 0
                    && pointer.selectedAlternativeIndex < pointer.pendingAlternatives.size())
                    ? pointer.pendingAlternatives.get(pointer.selectedAlternativeIndex)
                    : null;
            pointers.remove(pointerId);
            if (popupView != null) {
                popupView.hide();
            }
            if (popupController != null) {
                popupController.onDismiss();
            }
            invalidate();
            if (chosen != null && listener != null) {
                listener.onAlternativeCommit(chosen);
            }
            flushDeferredLayout();
            return;
        }

        if (pointer.symbolSlideActive) {
            KeyboardKey released = locateKey(x, y, null, false);
            KeyboardMode restoreMode = symbolSlideReturnMode != null ? symbolSlideReturnMode : KeyboardMode.LETTERS;
            symbolSlideReturnMode = null;
            symbolSlidePointerId = -1;
            pointers.remove(pointerId);
            if (keyPopupEnabled) {
                applyPopupCommand(popupController.onRelease());
            }
            mode = restoreMode;
            rebuildRows();
            invalidate();
            if (released != null
                    && released.action == KeyAction.CHARACTER
                    && released.output != null
                    && listener != null) {
                listener.onTemporarySymbolCommit(released.output);
            }
            return;
        }

        boolean wasTrackpad = pointer.spaceTrackpadArmed;
        boolean wasShiftChord = pointer.shiftChordUsed;
        boolean wasSwipeDelete = pointer.backspaceSwipeDeleted;
        KeyboardKey fireKey = (pointer.consumed || wasTrackpad || wasShiftChord || wasSwipeDelete)
                ? null
                : resolveFireKey(pointer, x, y);
        boolean armed = pointer.backspaceArmed;
        pointers.remove(pointerId);
        if (pointers.size() == 0) {
            if (keyPopupEnabled) {
                applyPopupCommand(popupController.onRelease());
            }
        } else {
            updatePopupForRemainingPointers();
        }
        invalidate();
        if (listener != null && fireKey != null) {
            if (fireKey.action == KeyAction.BACKSPACE) {
                if (!armed) {
                    listener.onBackspace();
                }
            } else {
                dispatchKey(fireKey);
            }
        }
        flushDeferredLayout();
    }

    private void enterSymbolSlide(Pointer pointer) {
        if (pointer == null || pointer.symbolSlideActive || pointer.downKey == null) {
            return;
        }
        pointer.cancelSymbolSlide();
        pointer.symbolSlideActive = true;
        symbolSlideReturnMode = mode;
        symbolSlidePointerId = pointer.id;
        KeyboardMode target = pointer.downKey.action == KeyAction.MODE_SYMBOLS
                ? KeyboardMode.SYMBOLS
                : KeyboardMode.NUMBERS;
        mode = target;
        rebuildRows();
        pointer.pressedKey = locateKey(pointer.lastX, pointer.lastY, null, false);
        if (feedback != null) {
            feedback.onCursorStep(this);
        }
        invalidate();
    }

    private KeyboardKey resolveFireKey(Pointer pointer, float x, float y) {
        KeyboardKey upKey = locateKey(x, y, null, false);
        boolean startedOnBackspace = pointer.downKey != null
                && pointer.downKey.action == KeyAction.BACKSPACE;
        if (startedOnBackspace) {
            if (pointer.backspaceArmed) {
                return null;
            }
            // Sliding off Backspace cancels instead of firing Return or neighbor keys.
            if (!pointer.leftDownKey || (pointer.pressedKey != null
                    && pointer.pressedKey.action == KeyAction.BACKSPACE)) {
                return pointer.downKey;
            }
            return null;
        }
        boolean downSticky = pointer.downKey != null
                && KeyHitResolver.isStickyFunction(pointer.downKey.action);
        int downId = indexOfKey(pointer.downKey);
        int pressedId = indexOfKey(pointer.pressedKey);
        int upId = indexOfKey(upKey);
        Integer fireId = KeyHitResolver.resolveReleaseWysiwyg(
                downId, pressedId, upId, pointer.leftDownKey, downSticky);
        if (fireId == null || fireId < 0 || fireId >= flatKeys.size()) {
            return null;
        }
        return flatKeys.get(fireId);
    }

    private void commitRollover() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer held = pointers.valueAt(i);
            if (held.consumed
                    || held.spaceTrackpadArmed
                    || held.alternativesActive
                    || held.symbolSlideActive
                    || held.downKey == null) {
                continue;
            }
            if (!KeyHitResolver.shouldRolloverCommit(held.downKey.action)) {
                continue;
            }
            held.consumed = true;
            held.cancelAllTimers();
            KeyboardKey fireKey = resolveFireKey(held, held.lastX, held.lastY);
            if (fireKey != null && fireKey.action != KeyAction.BACKSPACE) {
                dispatchKey(fireKey);
            }
        }
    }

    private KeyboardKey casedPopupKey(KeyboardKey key) {
        if (key == null || key.action != KeyAction.CHARACTER || mode != KeyboardMode.LETTERS) {
            return key;
        }
        String casedLabel = KeyHitResolver.applyLetterCase(key.label, isEffectiveShifted());
        if (casedLabel == null || casedLabel.equals(key.label)) {
            return key;
        }
        KeyboardKey copy = new KeyboardKey(casedLabel, key.output, key.action, key.widthUnits);
        copy.bounds.set(key.bounds);
        return copy;
    }

    private void dispatchKey(KeyboardKey key) {
        if (listener == null || key == null) {
            return;
        }
        if (key.action == KeyAction.CHARACTER) {
            boolean chordShift = isShiftPointerHeld();
            if (chordShift) {
                markShiftChordUsed();
            }
            String output = KeyHitResolver.applyLetterCase(key.output, shifted || capsLocked || chordShift);
            if (output != null && !output.equals(key.output)) {
                KeyboardKey cased = new KeyboardKey(key.label, output, key.action, key.widthUnits);
                cased.bounds.set(key.bounds);
                listener.onKey(cased);
                return;
            }
        }
        listener.onKey(key);
    }

    private void updatePopupForRemainingPointers() {
        if (!shouldShowKeyPopup()) {
            applyPopupCommand(popupController.onMoveOut());
            return;
        }
        for (int i = pointers.size() - 1; i >= 0; i--) {
            KeyboardKey key = pointers.valueAt(i).pressedKey;
            if (key != null) {
                applyPopupCommand(popupController.onMoveTo(casedPopupKey(key), mode));
                return;
            }
        }
        applyPopupCommand(popupController.onMoveOut());
    }

    private void cancelAllPointers() {
        for (int i = 0; i < pointers.size(); i++) {
            pointers.valueAt(i).cancelAllTimers();
        }
        pointers.clear();
        if (symbolSlidePointerId >= 0) {
            KeyboardMode restore = symbolSlideReturnMode != null ? symbolSlideReturnMode : KeyboardMode.LETTERS;
            symbolSlidePointerId = -1;
            symbolSlideReturnMode = null;
            if (mode != restore) {
                mode = restore;
                rebuildRows();
            }
        }
    }

    private void flushDeferredLayout() {
        if (layoutDirty && pointers.size() == 0) {
            rebuildRows();
            invalidate();
        }
    }

    private final Runnable emojiRepeatBackspace = new Runnable() {
        @Override
        public void run() {
            if (pressedKey != null && pressedKey.action == KeyAction.BACKSPACE && listener != null) {
                listener.onBackspace();
                handler.postDelayed(this, BACKSPACE_REPEAT_INTERVAL_MS);
            }
        }
    };

    private final class Pointer {
        final int id;
        KeyboardKey downKey;
        KeyboardKey pressedKey;
        float downX;
        float downY;
        float lastX;
        float lastY;
        float trackpadAnchorX;
        boolean backspaceArmed;
        boolean backspaceSwipeDeleted;
        boolean spaceTrackpadArmed;
        boolean alternativesActive;
        boolean symbolSlideActive;
        boolean leftDownKey;
        boolean shiftChordUsed;
        boolean consumed;
        List<String> pendingAlternatives;
        int selectedAlternativeIndex;
        final Runnable armBackspace = new Runnable() {
            @Override
            public void run() {
                if (consumed || pressedKey == null
                        || pressedKey.action != KeyAction.BACKSPACE
                        || listener == null) {
                    return;
                }
                backspaceArmed = true;
                listener.onBackspace();
                handler.postDelayed(repeatBackspace, BACKSPACE_REPEAT_DELAY_MS - BACKSPACE_ARM_MS);
            }
        };
        final Runnable repeatBackspace = new Runnable() {
            @Override
            public void run() {
                if (consumed || pressedKey == null
                        || pressedKey.action != KeyAction.BACKSPACE
                        || listener == null) {
                    return;
                }
                listener.onBackspace();
                handler.postDelayed(this, BACKSPACE_REPEAT_INTERVAL_MS);
            }
        };
        final Runnable armSpaceTrackpad = new Runnable() {
            @Override
            public void run() {
                if (consumed || leftDownKey || composing || pointers.size() != 1
                        || downKey == null || downKey.action != KeyAction.SPACE) {
                    return;
                }
                spaceTrackpadArmed = true;
                consumed = true;
                trackpadAnchorX = lastX;
                if (keyPopupEnabled) {
                    applyPopupCommand(popupController.onMoveOut());
                }
                if (feedback != null) {
                    feedback.onLongPress(IosKeyboardView.this);
                }
                invalidate();
            }
        };
        final Runnable armAlternatives = new Runnable() {
            @Override
            public void run() {
                if (consumed || leftDownKey || pointers.size() != 1
                        || downKey == null || popupView == null
                        || pendingAlternatives == null || pendingAlternatives.isEmpty()) {
                    return;
                }
                alternativesActive = true;
                consumed = true;
                selectedAlternativeIndex = 0;
                if (feedback != null) {
                    feedback.onLongPress(IosKeyboardView.this);
                }
                popupView.showAlternatives(
                        pendingAlternatives,
                        0,
                        downKey.bounds,
                        keyboardTopInPopupCoords());
                invalidate();
            }
        };
        final Runnable armSymbolSlide = new Runnable() {
            @Override
            public void run() {
                if (consumed || leftDownKey || pointers.size() != 1
                        || downKey == null
                        || (downKey.action != KeyAction.MODE_123
                        && downKey.action != KeyAction.MODE_SYMBOLS)) {
                    return;
                }
                enterSymbolSlide(Pointer.this);
            }
        };

        Pointer(int id) {
            this.id = id;
        }

        void cancelBackspace() {
            handler.removeCallbacks(armBackspace);
            handler.removeCallbacks(repeatBackspace);
        }

        void cancelSpaceTrackpad() {
            handler.removeCallbacks(armSpaceTrackpad);
        }

        void cancelAlternatives() {
            handler.removeCallbacks(armAlternatives);
        }

        void cancelSymbolSlide() {
            handler.removeCallbacks(armSymbolSlide);
        }

        void cancelAllTimers() {
            cancelBackspace();
            cancelSpaceTrackpad();
            cancelAlternatives();
            cancelSymbolSlide();
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    int desiredKeyboardHeightForWidth(int width) {
        return desiredKeyboardHeight(width);
    }

    private int desiredKeyboardHeight(int width) {
        float referenceHeight;
        if (mode == KeyboardMode.LETTERS
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            referenceHeight = 660f;
        } else if ((mode == KeyboardMode.NUMBERS || mode == KeyboardMode.SYMBOLS || mode == KeyboardMode.SYMBOLS_MORE)
                && language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            referenceHeight = 660f;
        } else if (mode == KeyboardMode.NUMBERS || mode == KeyboardMode.SYMBOLS || mode == KeyboardMode.SYMBOLS_MORE) {
            referenceHeight = 662f;
        } else if (mode == KeyboardMode.EMOJI) {
            referenceHeight = 980f;
        } else {
            referenceHeight = 662f;
        }
        float presetScale = (preferences != null && mode != KeyboardMode.EMOJI)
                ? preferences.heightPreset().scale
                : 1.0f;
        int scaled = Math.max(dp(186), (int) (width * referenceHeight / 1320f * presetScale + 0.5f));
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int maxAllowed = mode == KeyboardMode.EMOJI
                ? Math.min(dp(340), Math.max(dp(210), (int) (screenHeight * 0.50f)))
                : Math.min(dp(292), Math.max(dp(168), (int) (screenHeight * 0.45f)));
        return Math.min(scaled, maxAllowed);
    }
}
