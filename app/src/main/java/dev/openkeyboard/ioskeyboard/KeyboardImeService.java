package dev.openkeyboard.ioskeyboard;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class KeyboardImeService extends InputMethodService
        implements IosKeyboardView.Listener, CandidateStripView.Listener,
        ExpandedCandidatePanelView.Listener, IosAccessoryBarView.Listener {
    private static final int CANDIDATE_STRIP_HEIGHT_DP = 58;
    private static final int POPUP_OVERHANG_DP = 64;
    private static final long PUNCTUATION_CYCLE_TIMEOUT_MS = 900L;
    private static final int MAX_T9_ANNOTATION_FALLBACKS = 8;
    private static final int MAX_T9_HYBRID_STITCHES = 4;
    private static final String PREFS_NAME = "keyboard_state";
    private static final String PREF_LANGUAGE = "language";
    private static final String PREF_CHINESE_LAYOUT = "chinese_layout";

    private static final List<String> PUNCTUATION_CANDIDATES = Collections.unmodifiableList(Arrays.asList(
            "，", "。", "？", "！", "、", "；", "：", "…", "—", "“", "”", "（", "）", "《", "》"));
    private static final List<String> PUNCTUATION_STRIP_CANDIDATES = Collections.unmodifiableList(Arrays.asList(
            "。", "？", "！", "……", "~", "#", "：", "、", "“”"));
    private static final List<String> PUNCTUATION_PANEL_CANDIDATES = Collections.unmodifiableList(Arrays.asList(
            "。", "？", "！", "……", "~", "#", "：", "、", "“”",
            "，", "；", "—", "…", "\"\"", "'",
            "（）", "()", "《》", "〈〉", "「」", "『』", "〔〕", "【】", "[]", "{}", "<>",
            "@", "*", "_", "～", "%", "&", "·", "•", "/", "\\", "|",
            "+", "-", "×", "÷", "=", "^", "°", "℃", "℉",
            "¥", "￥", "$", "£", "€", "←", "↑", "→", "↓"));

    private IosKeyboardView keyboardView;
    private CandidateStripView candidateStripView;
    private ExpandedCandidatePanelView expandedCandidatePanelView;
    private IosAccessoryBarView accessoryBarView;
    private KeyPopupView keyPopupView;
    private ChineseInputEngine chineseInputEngine;
    private PinyinEngine localPinyinEngine;
    private final T9PinyinDecoder t9PinyinDecoder = new T9PinyinDecoder();
    private final StringBuilder t9CompositionTokens = new StringBuilder();
    private final StringBuilder t9SelectedText = new StringBuilder();
    private final StringBuilder t9SelectedPinyinHistory = new StringBuilder();
    private final List<T9SelectionHistory.Segment> t9SelectionStack = new ArrayList<>();
    private T9PinyinDecoder.Result t9PinyinResult = T9PinyinDecoder.EMPTY;
    private String activePinyinText = "";
    private List<String> activeChineseCandidates = Collections.emptyList();
    private List<String> activeChineseCandidateAnnotations = Collections.emptyList();
    private String selectedT9Pinyin = "";
    private int selectedT9PinyinDigitLength = 0;
    private InputLanguage language = InputLanguage.CHINESE;
    private ChineseKeyboardLayout chineseKeyboardLayout = ChineseKeyboardLayout.NINE_KEY;
    private KeyboardMode keyboardMode = KeyboardMode.LETTERS;
    private boolean shouldAutoShift = false;
    private boolean learningAllowed = true;
    private boolean punctuationPickerVisible;
    private boolean punctuationCycleActive;
    private int punctuationCycleIndex = -1;
    private long lastPunctuationTapMs;
    private String lastPunctuationText = "";
    private boolean candidatePanelExpanded;
    private EditorInputPolicy editorPolicy = EditorInputPolicy.from(null);
    private boolean suppressCandidates;
    private boolean handlingSelectionUpdate;
    private final RichInputConnection richIc = new RichInputConnection();
    private KeyboardPreferences preferences;
    private EmojiHistoryStore emojiHistoryStore;
    private EnglishPredictor englishPredictor;
    private EnglishPredictor.Prediction currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
    private String lastAutoCorrectedFrom = "";
    private String lastAutoCorrectedTo = "";
    private String lastAutoCorrectedSuffix = "";
    private boolean suppressEnglishPredictionForCurrentWord;
    private boolean undoChipVisible;
    private String undoChipDeletedText = "";
    private long inlineAutofillGeneration;
    private boolean hasInlineAutofill;
    private List<View> pendingInlineScrollable = Collections.emptyList();
    private List<View> pendingInlinePinned = Collections.emptyList();
    private RimeChineseInputEngine pendingRime;
    private boolean rimeLoadStarted;
    private int rimeLoadEpoch = -1;
    private IosKeyboardTheme.Palette palette = IosKeyboardTheme.Palette.LIGHT;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = KeyboardPreferences.getInstance(this);
        emojiHistoryStore = EmojiHistoryStore.getInstance(this);
        englishPredictor = EnglishPredictor.getInstance(this);
        palette = IosKeyboardTheme.Palette.of(this);
        restoreBaseInputMode();
        styleImeSystemBars();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyTheme();
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        int overhang = currentTopOverhangPx();
        if (overhang > 0) {
            outInsets.contentTopInsets += overhang;
            outInsets.visibleTopInsets += overhang;
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE;
        }
    }

    private int currentTopOverhangPx() {
        if (candidateStripView == null || candidateStripView.getVisibility() != View.GONE) {
            return 0;
        }
        if (keyboardMode == KeyboardMode.EMOJI || suppressCandidates) {
            return 0;
        }
        return dp(POPUP_OVERHANG_DP);
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        return true;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public View onCreateInputView() {
        if (preferences == null) {
            preferences = KeyboardPreferences.getInstance(this);
        }
        if (emojiHistoryStore == null) {
            emojiHistoryStore = EmojiHistoryStore.getInstance(this);
        }
        if (englishPredictor == null) {
            englishPredictor = EnglishPredictor.getInstance(this);
        }
        if (localPinyinEngine == null) {
            localPinyinEngine = PinyinEngine.getInstance(this);
        }
        if (chineseInputEngine == null) {
            chineseInputEngine = new LegacyPinyinInputEngine(this);
            startRimeLoad();
        }
        styleImeSystemBars();
        chineseInputEngine.setLayout(chineseKeyboardLayout);
        chineseInputEngine.setLearningAllowed(learningAllowed);
        candidateStripView = new CandidateStripView(this);
        candidateStripView.setListener(this);
        if (hasInlineAutofill && (!pendingInlineScrollable.isEmpty() || !pendingInlinePinned.isEmpty())) {
            candidateStripView.setInlineAutofillSuggestions(pendingInlineScrollable, pendingInlinePinned);
            pendingInlineScrollable = Collections.emptyList();
            pendingInlinePinned = Collections.emptyList();
        }
        expandedCandidatePanelView = new ExpandedCandidatePanelView(this);
        expandedCandidatePanelView.setListener(this);
        expandedCandidatePanelView.setVisibility(View.GONE);

        keyboardView = new IosKeyboardView(this);
        keyboardView.setListener(this);
        keyboardView.setLanguage(language);
        keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
        keyboardView.setAutoShift(shouldAutoShift);
        keyboardView.setRecentEmojis(emojiHistoryStore.recentEmojis());

        accessoryBarView = new IosAccessoryBarView(this);
        accessoryBarView.setListener(this);

        keyPopupView = new KeyPopupView(this);
        keyboardView.setKeyPopupView(keyPopupView);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(keyboardView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        column.addView(accessoryBarView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout root = new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int width = View.MeasureSpec.getSize(widthMeasureSpec);
                int widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
                int wrapHeightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                int overhang = currentTopOverhangPx();
                int candidateHeight = candidateStripView.getVisibility() == View.GONE
                        ? 0
                        : dp(CANDIDATE_STRIP_HEIGHT_DP);
                int panelHeight = expandedCandidatePanelView.getVisibility() == View.GONE
                        ? 0
                        : keyboardAreaHeight(width);

                column.measure(widthSpec, wrapHeightSpec);
                candidateStripView.measure(widthSpec,
                        View.MeasureSpec.makeMeasureSpec(candidateHeight, View.MeasureSpec.EXACTLY));
                expandedCandidatePanelView.measure(widthSpec,
                        View.MeasureSpec.makeMeasureSpec(panelHeight, View.MeasureSpec.EXACTLY));
                int desiredHeight = overhang + column.getMeasuredHeight() + candidateHeight + panelHeight;
                int maxHeight = View.MeasureSpec.getSize(heightMeasureSpec);
                if (maxHeight > 0) {
                    desiredHeight = Math.min(desiredHeight, maxHeight);
                }

                int exactHeightSpec = View.MeasureSpec.makeMeasureSpec(desiredHeight, View.MeasureSpec.EXACTLY);
                keyPopupView.measure(widthSpec, exactHeightSpec);
                setMeasuredDimension(width, desiredHeight);
            }

            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                int width = right - left;
                int height = bottom - top;
                int overhang = currentTopOverhangPx();
                int columnHeight = column.getMeasuredHeight();
                int candidateHeight = candidateStripView.getMeasuredHeight();
                int panelHeight = expandedCandidatePanelView.getMeasuredHeight();
                candidateStripView.layout(0, overhang, width, overhang + candidateHeight);
                expandedCandidatePanelView.layout(
                        0,
                        overhang + candidateHeight,
                        width,
                        overhang + candidateHeight + panelHeight);
                int columnTop = Math.max(overhang + candidateHeight + panelHeight, height - columnHeight);
                column.layout(0, columnTop, width, columnTop + columnHeight);
                keyPopupView.layout(0, 0, width, height);
            }
        };
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setClipChildren(false);
        root.addView(candidateStripView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(CANDIDATE_STRIP_HEIGHT_DP)));
        root.addView(expandedCandidatePanelView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        root.addView(keyPopupView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        applyTheme();
        updateReturnKeyAppearance(getCurrentInputEditorInfo());
        updateCandidates();
        return root;
    }

    @Override
    public InlineSuggestionsRequest onCreateInlineSuggestionsRequest(Bundle uiExtras) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null;
        }
        return InlineAutofillHelper.createRequest(this, palette);
    }

    @Override
    public boolean onInlineSuggestionsResponse(InlineSuggestionsResponse response) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false;
        }
        final long generation = ++inlineAutofillGeneration;
        InlineAutofillHelper.inflateResponse(this, response, generation, (gen, scrollable, pinned) -> {
            if (gen != inlineAutofillGeneration) {
                return;
            }
            boolean any = !scrollable.isEmpty() || !pinned.isEmpty();
            hasInlineAutofill = any;
            if (candidateStripView != null) {
                pendingInlineScrollable = Collections.emptyList();
                pendingInlinePinned = Collections.emptyList();
                if (any) {
                    candidateStripView.setInlineAutofillSuggestions(scrollable, pinned);
                } else {
                    candidateStripView.clearInlineAutofill();
                }
                updateCandidates();
                candidateStripView.requestLayout();
            } else {
                pendingInlineScrollable = any ? scrollable : Collections.emptyList();
                pendingInlinePinned = any ? pinned : Collections.emptyList();
            }
        });
        return true;
    }

    private void clearInlineAutofillState() {
        inlineAutofillGeneration++;
        hasInlineAutofill = false;
        pendingInlineScrollable = Collections.emptyList();
        pendingInlinePinned = Collections.emptyList();
        if (candidateStripView != null) {
            candidateStripView.clearInlineAutofill();
        }
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        applyTheme();
        ensureChineseEngineAlive();
        if (!restarting) {
            finishAndResetComposition();
            clearInlineAutofillState();
            clearUndoChip();
            clearAutoCorrectUndo();
            suppressEnglishPredictionForCurrentWord = false;
            currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
            richIc.clearUndoSnapshot();
        }
        applyEditorPolicy(attribute);
        refreshAutoShiftFromContext(getCurrentInputConnection(), attribute);
        if (keyboardView != null) {
            if (editorPolicy.forceNumberPad) {
                setKeyboardMode(KeyboardMode.NUMBERS);
            } else {
                resetTransientKeyboardMode();
            }
            keyboardView.setLanguage(language);
            keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
            keyboardView.setAutoShift(shouldAutoShift);
            keyboardView.setSensitiveInput(suppressCandidates);
            keyboardView.refreshPreferences();
            updateReturnKeyAppearance(attribute);
        }
        updateCandidates();
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        applyTheme();
        ensureChineseEngineAlive();
        resetTransientKeyboardMode();
        if (keyboardView != null) {
            keyboardView.refreshPreferences();
        }
        refreshAutoShiftFromContext(getCurrentInputConnection(), info);
        updateReturnKeyAppearance(info);
        updateCandidates();
    }

    private void updateReturnKeyAppearance(EditorInfo info) {
        if (keyboardView == null) {
            return;
        }
        boolean isChinese = language == InputLanguage.CHINESE;
        if (info == null || editorPolicy.sendNewline) {
            keyboardView.setReturnKeyAppearance(
                    isChinese ? "\u6362\u884C" : "return", false);
            return;
        }
        int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean isAction;
        String label;
        switch (action) {
            case EditorInfo.IME_ACTION_SEARCH:
                label = isChinese ? "\u641C\u7D22" : "search";
                isAction = true;
                break;
            case EditorInfo.IME_ACTION_GO:
                label = isChinese ? "\u524D\u5F80" : "go";
                isAction = true;
                break;
            case EditorInfo.IME_ACTION_SEND:
                label = isChinese ? "\u53D1\u9001" : "send";
                isAction = true;
                break;
            case EditorInfo.IME_ACTION_NEXT:
                label = isChinese ? "\u4E0B\u4E00\u9879" : "next";
                isAction = true;
                break;
            case EditorInfo.IME_ACTION_DONE:
                label = isChinese ? "\u5B8C\u6210" : "done";
                isAction = true;
                break;
            default:
                label = isChinese ? "\u6362\u884C" : "return";
                isAction = false;
                break;
        }
        keyboardView.setReturnKeyAppearance(label, isAction);
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        finishAndResetComposition();
        clearInlineAutofillState();
        clearUndoChip();
        clearAutoCorrectUndo();
        suppressEnglishPredictionForCurrentWord = false;
        currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
        richIc.clearUndoSnapshot();
        punctuationPickerVisible = false;
        hideCandidatePanel();
        resetTransientKeyboardMode();
        updateCandidates();
    }

    @Override
    public void onUpdateSelection(
            int oldSelStart,
            int oldSelEnd,
            int newSelStart,
            int newSelEnd,
            int candidatesStart,
            int candidatesEnd
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        if (handlingSelectionUpdate) {
            return;
        }
        if (!hasActiveComposition()) {
            if (newSelStart != oldSelStart || newSelEnd != oldSelEnd) {
                if (language == InputLanguage.ENGLISH && keyboardMode == KeyboardMode.LETTERS) {
                    updateCandidates();
                }
            }
            return;
        }
        if (!richIc.shouldResetOnSelectionUpdate(
                newSelStart, newSelEnd, candidatesStart, candidatesEnd, SystemClock.uptimeMillis())) {
            return;
        }
        handlingSelectionUpdate = true;
        if (candidatesStart >= 0) {
            richIc.finishComposingText(getCurrentInputConnection());
        }
        resetCompositionState();
        handlingSelectionUpdate = false;
        updateCandidates();
    }

    @Override
    public void onCurrentInputMethodSubtypeChanged(InputMethodSubtype subtype) {
        super.onCurrentInputMethodSubtypeChanged(subtype);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            commitPendingComposition(ic);
        }
        if (subtype == null) {
            return;
        }
        String locale = subtype.getLocale();
        if (locale == null) {
            locale = "";
        }
        String normalized = locale.toLowerCase(java.util.Locale.US);
        if (normalized.startsWith("en")) {
            language = InputLanguage.ENGLISH;
        } else if (normalized.startsWith("zh")) {
            language = InputLanguage.CHINESE;
        }
        saveBaseInputMode();
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        if (keyboardView != null) {
            resetTransientKeyboardMode();
            updateReturnKeyAppearance(getCurrentInputEditorInfo());
        }
        updateCandidates();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        resetTransientKeyboardMode();
        if (keyboardView != null) {
            keyboardView.dismissPopup();
        } else if (keyPopupView != null) {
            keyPopupView.hide();
        }
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        resetTransientKeyboardMode();
        if (keyboardView != null) {
            keyboardView.dismissPopup();
        } else if (keyPopupView != null) {
            keyPopupView.hide();
        }
    }

    @Override
    public void onKey(KeyboardKey key) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }

        switch (key.action) {
            case CHARACTER:
                handleCharacter(ic, key.output);
                break;
            case SHIFT:
                keyboardView.toggleShift();
                break;
            case BACKSPACE:
                onBackspace();
                break;
            case SPACE:
                handleSpace(ic);
                break;
            case RETURN:
                handleReturn(ic);
                break;
            case MODE_123:
                commitPendingComposition(ic);
                setKeyboardMode(KeyboardMode.NUMBERS);
                break;
            case MODE_ABC:
                setKeyboardMode(KeyboardMode.LETTERS);
                keyboardView.setAutoShift(shouldAutoShift);
                break;
            case MODE_SYMBOLS:
                commitPendingComposition(ic);
                if (keyboardMode == KeyboardMode.SYMBOLS
                        && language == InputLanguage.CHINESE
                        && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
                    setKeyboardMode(KeyboardMode.SYMBOLS_MORE);
                } else {
                    setKeyboardMode(KeyboardMode.SYMBOLS);
                }
                break;
            case MODE_EMOJI:
                commitPendingComposition(ic);
                hidePunctuationPicker();
                setKeyboardMode(KeyboardMode.EMOJI);
                keyboardView.setAutoShift(false);
                break;
            case PUNCTUATION_PICKER:
                handlePunctuationCycle(ic);
                break;
            case SEPARATOR:
                handleSeparator(ic);
                break;
            case SELECT_WORDS:
            case CONFIRM_COMPOSITION:
                commitFirstCandidate(ic);
                break;
            case SWITCH_CHINESE_LAYOUT:
                switchChineseKeyboardLayout(ic);
                break;
            case SWITCH_LANGUAGE:
                switchLanguage(ic);
                break;
            case SWITCH_INPUT_METHOD:
                switchInputMethod();
                break;
        }
    }

    @Override
    public void onGlobe() {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            cycleInputMode(ic);
        }
    }

    @Override
    public void onGlobeLongPress() {
        switchInputMethod();
    }

    @Override
    public void onMoveCursor(int delta) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || delta == 0) {
            return;
        }
        clearUndoChip();
        clearAutoCorrectUndo();
        int steps = Math.min(8, Math.abs(delta));
        int keyCode = delta > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        for (int i = 0; i < steps; i++) {
            richIc.sendSoftKey(ic, keyCode);
        }
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onDeleteWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        clearAutoCorrectUndo();
        clearUndoChip();
        hidePunctuationPicker();
        ensureChineseEngineAlive();
        if (hasActiveComposition()) {
            resetCompositionState();
            richIc.clearComposingText(ic);
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        String deleted = richIc.deleteWordBeforeCursor(ic);
        if (!deleted.isEmpty()) {
            showUndoDeleteChip(deleted);
        }
        suppressEnglishPredictionForCurrentWord = false;
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onAlternativeCommit(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || text == null || text.isEmpty()) {
            return;
        }
        clearUndoChip();
        clearAutoCorrectUndo();
        hidePunctuationPicker();
        if (hasActiveComposition()) {
            commitPendingComposition(ic);
        }
        richIc.commitText(ic, text);
        if (PunctuationPairs.isWrapPair(text)) {
            richIc.sendSoftKey(ic, KeyEvent.KEYCODE_DPAD_LEFT);
        }
        if (keyboardView != null) {
            keyboardView.consumeLetterShift();
        }
        suppressEnglishPredictionForCurrentWord = false;
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onTemporarySymbolCommit(String output) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || output == null || output.isEmpty()) {
            return;
        }
        clearUndoChip();
        hidePunctuationPicker();
        if (hasActiveComposition()) {
            commitPendingComposition(ic);
        }
        keyboardMode = KeyboardMode.LETTERS;
        if (language == InputLanguage.ENGLISH
                && isWordEndingPunctuation(output)
                && tryApplyEnglishAutoCorrect(ic, output)) {
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        clearAutoCorrectUndo();
        richIc.commitText(ic, output);
        if (PunctuationPairs.isWrapPair(output)) {
            richIc.sendSoftKey(ic, KeyEvent.KEYCODE_DPAD_LEFT);
        }
        suppressEnglishPredictionForCurrentWord = false;
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onEnglishSuggestion(String text, boolean isRawWord) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || text == null || text.isEmpty()) {
            return;
        }
        clearUndoChip();
        clearAutoCorrectUndo();
        String raw = currentEnglishPrediction.rawWord;
        if (isRawWord) {
            richIc.commitText(ic, " ");
            if (learningAllowed && englishPredictor != null && !raw.isEmpty()) {
                englishPredictor.recordWord(raw);
            }
        } else if (!raw.isEmpty()) {
            CharSequence before = ic.getTextBeforeCursor(raw.length(), 0);
            if (before != null && raw.contentEquals(before)) {
                richIc.replaceCharsBeforeCursor(ic, raw.length(), text + " ");
            } else {
                richIc.commitText(ic, text + " ");
            }
            if (learningAllowed && englishPredictor != null) {
                englishPredictor.recordWord(text);
            }
        } else {
            richIc.commitText(ic, text + " ");
        }
        suppressEnglishPredictionForCurrentWord = false;
        if (keyboardView != null) {
            keyboardView.consumeLetterShift();
        }
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onBackspace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        clearUndoChip();
        ensureChineseEngineAlive();
        if (isChineseNineKeyComposing()) {
            if (t9CompositionTokens.length() > 0) {
                int removedCount = removeLastT9Token();
                for (int i = 0; i < removedCount; i++) {
                    if (chineseInputEngine != null && chineseInputEngine.hasComposition()) {
                        chineseInputEngine.backspace();
                    }
                }
            } else {
                restoreLastT9SelectedSyllable();
            }
            hidePunctuationPicker();
            syncComposition(ic);
            return;
        }
        if (chineseInputEngine != null && chineseInputEngine.backspace()) {
            hidePunctuationPicker();
            syncComposition(ic);
            return;
        }
        hidePunctuationPicker();
        if (tryRevertEnglishAutoCorrect(ic)) {
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        clearAutoCorrectUndo();
        richIc.deleteLastGrapheme(ic);
        if (language == InputLanguage.ENGLISH) {
            CharSequence before = ic.getTextBeforeCursor(16, 0);
            if (EnglishPredictor.extractTrailingEnglishWord(before).isEmpty()) {
                suppressEnglishPredictionForCurrentWord = false;
            }
        }
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    @Override
    public void onCandidate(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            hideCandidatePanel();
            if (punctuationPickerVisible) {
                commitPunctuationCandidate(ic, text);
            } else if (isChineseNineKeyComposing() && isT9PinyinSelectionActive()) {
                commitSelectedT9SyllableCandidate(ic, text);
            } else {
                commitCandidate(ic, text);
            }
        }
    }

    @Override
    public void onPinyinCandidate(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || text == null || text.isEmpty() || !isChineseNineKeyComposing()) {
            return;
        }
        String pinyin = normalizeT9PinyinCandidate(text);
        int digitLength = leadingDigitLengthForPinyin(pinyin);
        if (pinyin.isEmpty() || digitLength <= 0) {
            return;
        }
        selectedT9Pinyin = pinyin;
        selectedT9PinyinDigitLength = digitLength;
        activePinyinText = displayTextForSelectedPinyin(pinyin, digitLength);
        activeChineseCandidates = candidatesForSelectedPinyin(pinyin);
        activeChineseCandidateAnnotations = repeatAnnotation(activeChineseCandidates.size(), pinyin);
        richIc.setComposingText(ic, t9ComposingDisplayText());
        updateCandidates();
    }

    @Override
    public void onExpandCandidates() {
        if (expandedPanelCandidates().size() <= 6) {
            return;
        }
        candidatePanelExpanded = !candidatePanelExpanded;
        updateExpandedCandidatePanel();
    }

    @Override
    public void onExpandedCandidate(String text) {
        onCandidate(text);
    }

    private void handleCharacter(InputConnection ic, String output) {
        clearUndoChip();
        ensureChineseEngineAlive();
        if (punctuationPickerVisible && PUNCTUATION_CANDIDATES.contains(output)) {
            clearAutoCorrectUndo();
            commitPunctuationCandidate(ic, output);
            return;
        }
        hidePunctuationPicker();
        if (keyboardMode == KeyboardMode.EMOJI) {
            clearAutoCorrectUndo();
            if (hasActiveComposition()) {
                commitPendingComposition(ic);
            }
            richIc.commitText(ic, output);
            if (learningAllowed && emojiHistoryStore != null) {
                emojiHistoryStore.record(output);
            }
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        if (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && keyboardMode == KeyboardMode.LETTERS
                && isNineKeyPinyinDigit(output)) {
            clearAutoCorrectUndo();
            markComposingMutation(!hasActiveComposition());
            clearSelectedT9Pinyin();
            if (chineseInputEngine != null) {
                chineseInputEngine.setLayout(chineseKeyboardLayout);
                chineseInputEngine.appendNineKeyDigit(output);
            }
            commitPendingEngineText(ic);
            t9CompositionTokens.append(output);
            syncComposition(ic);
            return;
        }
        if (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && keyboardMode == KeyboardMode.LETTERS
                && "1".equals(output)) {
            clearAutoCorrectUndo();
            commitPendingComposition(ic);
            richIc.commitText(ic, "，");
            updateCandidates();
            return;
        }
        if (language == InputLanguage.CHINESE
                && keyboardMode == KeyboardMode.LETTERS
                && isAsciiLetter(output)) {
            clearAutoCorrectUndo();
            char c = output.charAt(0);
            // In Chinese 26-key mode, uppercase letters (Shift / Shift-chord / Caps Lock)
            // commit Latin uppercase directly, matching iOS mixed Chinese-English typing.
            if (chineseKeyboardLayout == ChineseKeyboardLayout.QWERTY && c >= 'A' && c <= 'Z') {
                if (hasActiveComposition()) {
                    commitPendingComposition(ic);
                }
                richIc.commitText(ic, output);
                keyboardView.consumeLetterShift();
                updateCandidates();
                return;
            }
            markComposingMutation(!hasActiveComposition());
            if (chineseInputEngine != null) {
                chineseInputEngine.setLayout(chineseKeyboardLayout);
                chineseInputEngine.appendAsciiLetter(output);
            }
            commitPendingEngineText(ic);
            syncComposition(ic);
            return;
        }
        if (hasActiveComposition()) {
            commitPendingComposition(ic);
        }
        if (language == InputLanguage.ENGLISH
                && isWordEndingPunctuation(output)
                && tryApplyEnglishAutoCorrect(ic, output)) {
            keyboardView.consumeLetterShift();
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        clearAutoCorrectUndo();
        richIc.commitText(ic, output);
        if (language == InputLanguage.ENGLISH && (isAsciiLetter(output) || "'".equals(output))) {
            suppressEnglishPredictionForCurrentWord = false;
        } else {
            suppressEnglishPredictionForCurrentWord = false;
        }
        keyboardView.consumeLetterShift();
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    private void handleReturn(InputConnection ic) {
        clearUndoChip();
        clearAutoCorrectUndo();
        hidePunctuationPicker();
        if (commitFirstCandidate(ic)) {
            return;
        }
        if (editorPolicy.performEditorAction) {
            ic.performEditorAction(editorPolicy.editorAction);
        } else {
            richIc.sendSoftKey(ic, KeyEvent.KEYCODE_ENTER);
        }
        suppressEnglishPredictionForCurrentWord = false;
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    private void handleSpace(InputConnection ic) {
        clearUndoChip();
        hidePunctuationPicker();
        if (commitFirstCandidate(ic)) {
            return;
        }
        if (language == InputLanguage.ENGLISH
                && !suppressCandidates
                && tryApplyEnglishAutoCorrect(ic, " ")) {
            refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
            updateCandidates();
            return;
        }
        clearAutoCorrectUndo();
        suppressEnglishPredictionForCurrentWord = false;
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        if (language == InputLanguage.ENGLISH
                && !suppressCandidates
                && shouldInsertDoubleSpacePeriod(before)) {
            richIc.replaceCharsBeforeCursor(ic, 1, ". ");
        } else {
            richIc.commitText(ic, " ");
        }
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        updateCandidates();
    }

    private void handleSeparator(InputConnection ic) {
        hidePunctuationPicker();
        if (!isChineseNineKeyComposing()) {
            return;
        }
        if (t9CompositionTokens.length() == 0
                || t9CompositionTokens.charAt(t9CompositionTokens.length() - 1) == '\'') {
            return;
        }
        markComposingMutation(false);
        t9CompositionTokens.append('\'');
        if (chineseInputEngine != null) {
            chineseInputEngine.appendSeparator();
        }
        syncComposition(ic);
    }

    private void switchLanguage(InputConnection ic) {
        if (editorPolicy.forceEnglish || editorPolicy.forceNumberPad) {
            return;
        }
        commitPendingComposition(ic);
        hidePunctuationPicker();
        hideCandidatePanel();
        language = language == InputLanguage.CHINESE ? InputLanguage.ENGLISH : InputLanguage.CHINESE;
        saveBaseInputMode();
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        if (keyboardView != null) {
            setKeyboardMode(KeyboardMode.LETTERS);
            keyboardView.setLanguage(language);
            keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
            keyboardView.setAutoShift(shouldAutoShift);
            updateReturnKeyAppearance(getCurrentInputEditorInfo());
        }
        updateCandidates();
    }

    private void cycleInputMode(InputConnection ic) {
        if (editorPolicy.forceEnglish || editorPolicy.forceNumberPad) {
            return;
        }
        commitPendingComposition(ic);
        hidePunctuationPicker();
        hideCandidatePanel();
        // Complete 3-state cycle: Chinese 9-key -> Chinese 26-key -> English -> Chinese 9-key.
        if (language == InputLanguage.CHINESE && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            chineseKeyboardLayout = ChineseKeyboardLayout.QWERTY;
        } else if (language == InputLanguage.CHINESE) {
            language = InputLanguage.ENGLISH;
        } else {
            language = InputLanguage.CHINESE;
            chineseKeyboardLayout = ChineseKeyboardLayout.NINE_KEY;
        }
        saveBaseInputMode();
        refreshAutoShiftFromContext(ic, getCurrentInputEditorInfo());
        if (chineseInputEngine != null) {
            chineseInputEngine.setLayout(chineseKeyboardLayout);
        }
        if (keyboardView != null) {
            setKeyboardMode(KeyboardMode.LETTERS);
            keyboardView.setLanguage(language);
            keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
            keyboardView.setAutoShift(shouldAutoShift);
            updateReturnKeyAppearance(getCurrentInputEditorInfo());
        }
        updateCandidates();
    }

    private void switchChineseKeyboardLayout(InputConnection ic) {
        if (editorPolicy.forceEnglish || editorPolicy.forceNumberPad) {
            return;
        }
        commitPendingComposition(ic);
        hidePunctuationPicker();
        hideCandidatePanel();
        chineseKeyboardLayout = chineseKeyboardLayout == ChineseKeyboardLayout.QWERTY
                ? ChineseKeyboardLayout.NINE_KEY
                : ChineseKeyboardLayout.QWERTY;
        language = InputLanguage.CHINESE;
        saveBaseInputMode();
        if (chineseInputEngine != null) {
            chineseInputEngine.setLayout(chineseKeyboardLayout);
        }
        if (keyboardView != null) {
            setKeyboardMode(KeyboardMode.LETTERS);
            keyboardView.setLanguage(language);
            keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
            keyboardView.setAutoShift(false);
            updateReturnKeyAppearance(getCurrentInputEditorInfo());
        }
        updateCandidates();
    }

    private boolean commitFirstCandidate(InputConnection ic) {
        if (language != InputLanguage.CHINESE
                || chineseInputEngine == null
                || (!chineseInputEngine.hasComposition() && !isChineseNineKeyComposing())) {
            return false;
        }
        if (isChineseNineKeyComposing() && isT9PinyinSelectionActive()) {
            String text = activeChineseCandidates.isEmpty()
                    ? selectedT9Pinyin
                    : activeChineseCandidates.get(0);
            commitSelectedT9SyllableCandidate(ic, text);
            return true;
        }
        if (isChineseNineKeyComposing()
                && t9CompositionTokens.length() == 0
                && t9SelectedText.length() > 0) {
            ic.commitText(t9SelectedText.toString(), 1);
            finishCommittedChineseText();
            return true;
        }
        if (isChineseNineKeyComposing()) {
            if (activeChineseCandidates.isEmpty()) {
                ChineseInputEngine.SelectionResult result = chineseInputEngine.selectBestCandidateOrRaw();
                if (!result.committedText.isEmpty()) {
                    String committed = t9SelectedText.length() > 0
                            ? t9SelectedText + result.committedText
                            : result.committedText;
                    ic.commitText(committed, 1);
                    if (chineseInputEngine.hasComposition()) {
                        chineseInputEngine.reset();
                    }
                    finishCommittedChineseText();
                    return true;
                }
                if (result.hasRemainingComposition) {
                    syncComposition(ic);
                    return true;
                }
                updateCandidates();
                return false;
            }
            commitCandidate(ic, activeChineseCandidates.get(0));
            return true;
        }

        List<String> candidates = currentCandidates();
        if (candidates.isEmpty()) {
            ChineseInputEngine.SelectionResult result = chineseInputEngine.selectBestCandidateOrRaw();
            if (!result.committedText.isEmpty()) {
                ic.commitText(result.committedText, 1);
                if (result.hasRemainingComposition) {
                    syncComposition(ic);
                } else {
                    finishCommittedChineseText();
                }
                return true;
            }
            if (result.hasRemainingComposition) {
                syncComposition(ic);
                return true;
            }
            updateCandidates();
            return false;
        }
        commitCandidate(ic, candidates.get(0));
        return true;
    }

    private void commitPendingComposition(InputConnection ic) {
        if (isChineseNineKeyComposing()) {
            if (t9CompositionTokens.length() == 0 && t9SelectedText.length() > 0) {
                ic.commitText(t9SelectedText.toString(), 1);
                finishCommittedChineseText();
                return;
            }
            String best = activeChineseCandidates.isEmpty()
                    ? (chineseInputEngine == null ? "" : chineseInputEngine.commitRaw())
                    : activeChineseCandidates.get(0);
            if (chineseInputEngine != null) {
                chineseInputEngine.reset();
            }
            String committed = t9SelectedText.length() > 0 ? t9SelectedText + best : best;
            if (!committed.isEmpty()) {
                ic.commitText(committed, 1);
            } else {
                ic.finishComposingText();
            }
            finishCommittedChineseText();
            return;
        }
        if (chineseInputEngine == null || !chineseInputEngine.hasComposition()) {
            return;
        }
        List<String> candidates = currentCandidates();
        if (!candidates.isEmpty()) {
            ChineseInputEngine.SelectionResult result = chineseInputEngine.selectCandidate(candidates.get(0));
            StringBuilder committed = new StringBuilder();
            if (!result.committedText.isEmpty()) {
                committed.append(result.committedText);
            }
            if (result.hasRemainingComposition || chineseInputEngine.hasComposition()) {
                String rest = chineseInputEngine.commitRaw();
                if (!rest.isEmpty()) {
                    committed.append(rest);
                }
            }
            if (committed.length() > 0) {
                ic.commitText(committed.toString(), 1);
            } else {
                ic.finishComposingText();
            }
            finishCommittedChineseText();
            return;
        }
        String raw = chineseInputEngine.commitRaw();
        if (!raw.isEmpty()) {
            ic.commitText(raw, 1);
        } else {
            ic.finishComposingText();
        }
        finishCommittedChineseText();
    }

    private void commitPendingEngineText(InputConnection ic) {
        if (chineseInputEngine == null) {
            return;
        }
        String text = chineseInputEngine.consumePendingCommit();
        if (text != null && !text.isEmpty()) {
            ic.commitText(text, 1);
            finishCommittedChineseText();
        }
    }

    private void commitCandidate(InputConnection ic, String text) {
        boolean t9Composing = isChineseNineKeyComposing();
        String learningContext = language == InputLanguage.CHINESE
                ? currentChineseLearningContext()
                : "";
        int t9DigitsBefore = t9Composing
                ? T9SelectionHistory.countDigits(t9CompositionTokens.toString())
                : 0;

        ChineseInputEngine.SelectionResult result = chineseInputEngine == null
                ? new ChineseInputEngine.SelectionResult(text, false)
                : chineseInputEngine.selectCandidate(text);

        if (result.committedText.isEmpty() && result.hasRemainingComposition) {
            if (t9Composing) {
                handleT9PartialRimeSelection(ic, text, t9DigitsBefore);
            } else {
                // 26-key multi-segment selection: Rime confirmed the leading segment
                // and still holds the remaining syllables in its composition.
                markComposingMutation(false);
                syncComposition(ic);
            }
            return;
        }

        String committed = result.committedText;
        if (!committed.isEmpty() && language == InputLanguage.CHINESE) {
            String learnedCandidate = t9Composing && t9SelectedText.length() > 0
                    ? t9SelectedText + committed
                    : committed;
            if (!learningContext.isEmpty()) {
                recordChineseCandidateSelection(learningContext, learnedCandidate);
            }
        }
        if (!committed.isEmpty()) {
            if (t9Composing && t9SelectedText.length() > 0) {
                committed = t9SelectedText + committed;
            }
            ic.commitText(committed, 1);
        }
        if (t9Composing && chineseInputEngine != null && chineseInputEngine.hasComposition()) {
            chineseInputEngine.reset();
        }
        if (!t9Composing && result.hasRemainingComposition) {
            markComposingMutation(true);
            syncComposition(ic);
        } else {
            finishCommittedChineseText();
        }
    }

    private void handleT9PartialRimeSelection(InputConnection ic, String text, int t9DigitsBefore) {
        int remainingDigits = chineseInputEngine == null
                ? 0
                : T9SelectionHistory.countDigits(chineseInputEngine.preedit());
        int consumedDigits = t9DigitsBefore - remainingDigits;
        if (consumedDigits > 0 && consumedDigits < t9DigitsBefore) {
            String consumedRawTokens = consumeLeadingT9Tokens(consumedDigits);
            String segmentPinyin = localPinyinEngine == null
                    ? ""
                    : localPinyinEngine.pinyinForCandidateMatchingDigits(text, consumedRawTokens);
            if (!segmentPinyin.isEmpty()) {
                appendT9SelectedPinyinHistory(segmentPinyin);
            }
            t9SelectionStack.add(new T9SelectionHistory.Segment(text, segmentPinyin, consumedRawTokens));
            t9SelectedText.append(text);
            clearSelectedT9Pinyin();
            rebuildChineseEngineForRemainingT9();
            markComposingMutation(false);
            syncComposition(ic);
            return;
        }
        // Fallback if Rime didn't report a clean partial digit delta: commit full text and reset.
        String committed = t9SelectedText.length() > 0 ? t9SelectedText + text : text;
        if (chineseInputEngine != null) {
            chineseInputEngine.reset();
        }
        ic.commitText(committed, 1);
        finishCommittedChineseText();
    }

    private void commitSelectedT9SyllableCandidate(InputConnection ic, String text) {
        if (text == null || text.isEmpty() || !isT9PinyinSelectionActive()) {
            return;
        }
        if (learningAllowed && localPinyinEngine != null) {
            localPinyinEngine.recordSelection(selectedT9Pinyin, text);
        }
        String consumedRawTokens = consumeLeadingT9Tokens(selectedT9PinyinDigitLength);
        appendT9SelectedPinyinHistory(selectedT9Pinyin);
        t9SelectionStack.add(new T9SelectionHistory.Segment(text, selectedT9Pinyin, consumedRawTokens));
        t9SelectedText.append(text);
        clearSelectedT9Pinyin();
        rebuildChineseEngineForRemainingT9();

        if (t9CompositionTokens.length() == 0) {
            ic.commitText(t9SelectedText.toString(), 1);
            finishCommittedChineseText();
            return;
        }
        markComposingMutation(false);
        syncComposition(ic);
    }

    private void finishCommittedChineseText() {
        shouldAutoShift = false;
        richIc.resetComposingTracking();
        clearT9State();
        if (keyboardView != null) {
            keyboardView.setAutoShift(false);
        }
        updateCandidates();
    }

    private void syncComposition(InputConnection ic) {
        if (isChineseNineKeyLettersMode()) {
            if (t9CompositionTokens.length() == 0 && t9SelectedText.length() == 0) {
                activePinyinText = "";
                t9PinyinResult = T9PinyinDecoder.EMPTY;
                activeChineseCandidates = Collections.emptyList();
                activeChineseCandidateAnnotations = Collections.emptyList();
                richIc.clearComposingText(ic);
            } else if (t9CompositionTokens.length() == 0) {
                activePinyinText = "";
                t9PinyinResult = T9PinyinDecoder.EMPTY;
                activeChineseCandidates = Collections.emptyList();
                activeChineseCandidateAnnotations = Collections.emptyList();
                richIc.setComposingText(ic, t9ComposingDisplayText());
            } else {
                recalculateT9State();
                richIc.setComposingText(ic, t9ComposingDisplayText());
            }
            updateCandidates();
            return;
        }
        if (chineseInputEngine == null || !chineseInputEngine.hasComposition()) {
            richIc.clearComposingText(ic);
        } else {
            richIc.setComposingText(ic, chineseInputEngine.preedit());
        }
        updateCandidates();
    }

    private List<String> currentCandidates() {
        if (isChineseNineKeyComposing()) {
            return activeChineseCandidates;
        }
        if (chineseInputEngine == null || !chineseInputEngine.hasComposition()) {
            return Collections.emptyList();
        }
        chineseInputEngine.setLayout(chineseKeyboardLayout);
        List<String> candidates = chineseInputEngine.candidates();
        if (!learningAllowed || localPinyinEngine == null) {
            return candidates;
        }
        String context = currentChineseLearningContext();
        if (context.isEmpty()) {
            return candidates;
        }
        List<String> customPhrases = localPinyinEngine.customPhrasesFor(context);
        List<String> prioritized = localPinyinEngine.prioritizeBySelectionFrequency(context, candidates);
        if (customPhrases.isEmpty()) {
            return prioritized;
        }
        List<String> merged = new ArrayList<>(customPhrases.size() + prioritized.size());
        for (String phrase : customPhrases) {
            if (!merged.contains(phrase)) {
                merged.add(phrase);
            }
        }
        for (String candidate : prioritized) {
            if (!merged.contains(candidate)) {
                merged.add(candidate);
            }
        }
        return Collections.unmodifiableList(merged);
    }

    private void setKeyboardMode(KeyboardMode mode) {
        hidePunctuationPicker();
        hideCandidatePanel();
        keyboardMode = mode;
        if (keyboardView != null) {
            if (mode == KeyboardMode.EMOJI && emojiHistoryStore != null) {
                keyboardView.setRecentEmojis(emojiHistoryStore.recentEmojis());
            }
            keyboardView.setMode(mode);
        }
        updateCandidates();
    }

    private void updateCandidates() {
        adoptPendingRimeIfIdle();
        InputConnection ic = getCurrentInputConnection();
        if (keyboardView != null) {
            keyboardView.setComposing(isChineseNineKeyComposing());
        }
        updateDynamicHitTargets(ic);
        if (candidateStripView != null) {
            boolean undoActive = undoChipVisible && richIc.hasUndoSnapshot();
            boolean chineseQwertyComposing = language == InputLanguage.CHINESE
                    && chineseInputEngine != null
                    && chineseInputEngine.hasComposition();
            boolean chineseNineKeyComposing = isChineseNineKeyComposing();
            boolean showInlineAutofill = InlineAutofillClipMath.shouldShowInlineAutofill(
                    hasInlineAutofill && candidateStripView.hasInlineAutofillSuggestions(),
                    undoActive,
                    punctuationPickerVisible,
                    chineseNineKeyComposing || chineseQwertyComposing,
                    keyboardMode == KeyboardMode.EMOJI);

            if (suppressCandidates) {
                currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
                hideCandidatePanel();
                if (showInlineAutofill) {
                    candidateStripView.setReserveSpaceWhenEmpty(true);
                    candidateStripView.showInlineAutofill();
                } else {
                    candidateStripView.setReserveSpaceWhenEmpty(false);
                    candidateStripView.setCandidates(Collections.emptyList(), "");
                }
                return;
            }
            candidateStripView.setReserveSpaceWhenEmpty(shouldReserveCandidateStrip());
            if (undoActive) {
                hideCandidatePanel();
                candidateStripView.setUndoDeleteAction(formatUndoDeleteLabel(undoChipDeletedText), () -> {
                    InputConnection currentIc = getCurrentInputConnection();
                    clearUndoChip();
                    if (currentIc != null) {
                        richIc.undoLastDelete(currentIc);
                        refreshAutoShiftFromContext(currentIc, getCurrentInputEditorInfo());
                    }
                    updateCandidates();
                });
                return;
            }
            if (punctuationPickerVisible) {
                currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
                candidateStripView.setPunctuationCandidates(PUNCTUATION_STRIP_CANDIDATES);
                updateExpandedCandidatePanel();
                return;
            }
            if (chineseNineKeyComposing) {
                currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
                candidateStripView.setCandidateRows(
                        orderedT9PinyinCandidates(),
                        activeChineseCandidates,
                        true);
                updateExpandedCandidatePanel();
                return;
            }
            if (chineseQwertyComposing) {
                currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
                candidateStripView.setCandidates(currentCandidates(), chineseInputEngine.preedit());
                updateExpandedCandidatePanel();
                return;
            }
            if (showInlineAutofill) {
                currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
                hideCandidatePanel();
                candidateStripView.showInlineAutofill();
                return;
            }
            if (language == InputLanguage.ENGLISH) {
                hideCandidatePanel();
                refreshEnglishPrediction(ic);
                if (!currentEnglishPrediction.isEmpty()) {
                    boolean autoCorrectHighlight = preferences != null
                            && preferences.isEnglishAutoCorrectEnabled()
                            && currentEnglishPrediction.autoCorrectPrimary;
                    candidateStripView.setEnglishPredictions(
                            currentEnglishPrediction.rawWord,
                            currentEnglishPrediction.suggestions,
                            autoCorrectHighlight);
                } else {
                    candidateStripView.setCandidates(Collections.emptyList(), "");
                }
                return;
            }
            currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
            candidateStripView.setCandidates(Collections.emptyList(), "");
            updateExpandedCandidatePanel();
        }
    }

    private List<String> expandedPanelCandidates() {
        if (punctuationPickerVisible) {
            return PUNCTUATION_PANEL_CANDIDATES;
        }
        if (isChineseNineKeyComposing()) {
            return activeChineseCandidates == null ? Collections.emptyList() : activeChineseCandidates;
        }
        return currentCandidates();
    }

    private void updateExpandedCandidatePanel() {
        if (expandedCandidatePanelView == null || candidateStripView == null) {
            return;
        }
        List<String> candidates = expandedPanelCandidates();
        if (!candidatePanelExpanded || candidates.size() <= 6) {
            hideCandidatePanel();
            return;
        }
        expandedCandidatePanelView.setCandidates(candidates,
                punctuationPickerVisible ? PUNCTUATION_STRIP_CANDIDATES.size() : 6);
        expandedCandidatePanelView.setVisibility(View.VISIBLE);
        if (keyboardView != null) {
            keyboardView.setVisibility(View.GONE);
        }
        candidateStripView.setExpanded(true);
        expandedCandidatePanelView.requestLayout();
    }

    private void hideCandidatePanel() {
        candidatePanelExpanded = false;
        if (expandedCandidatePanelView != null) {
            expandedCandidatePanelView.setVisibility(View.GONE);
            expandedCandidatePanelView.setCandidates(Collections.emptyList());
            expandedCandidatePanelView.requestLayout();
        }
        if (keyboardView != null) {
            keyboardView.setVisibility(View.VISIBLE);
        }
        if (candidateStripView != null) {
            candidateStripView.setExpanded(false);
        }
    }

    private int keyboardAreaHeight(int width) {
        if (keyboardView != null) {
            return keyboardView.desiredKeyboardHeightForWidth(width);
        }
        float referenceHeight = 662f;
        if (keyboardMode == KeyboardMode.EMOJI) {
            referenceHeight = 980f;
        } else if (language == InputLanguage.CHINESE && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY) {
            referenceHeight = 660f;
        }
        return Math.max(dp(196), (int) (width * referenceHeight / IosKeyboardTheme.REFERENCE_WIDTH + 0.5f));
    }

    private boolean shouldReserveCandidateStrip() {
        if (keyboardMode == KeyboardMode.EMOJI) {
            return false;
        }
        if (hasInlineAutofill) {
            return true;
        }
        if (suppressCandidates) {
            return false;
        }
        if (punctuationPickerVisible || undoChipVisible) {
            return true;
        }
        if (language == InputLanguage.CHINESE) {
            return true;
        }
        return language == InputLanguage.ENGLISH
                && preferences != null
                && preferences.isEnglishPredictionEnabled();
    }

    private void hidePunctuationPicker() {
        punctuationPickerVisible = false;
        resetPunctuationCycle();
    }

    private void commitPunctuationCandidate(InputConnection ic, String text) {
        punctuationPickerVisible = false;
        ic.beginBatchEdit();
        ic.finishComposingText();
        replaceActivePunctuationIfPossible(ic);
        ic.commitText(text, 1);
        ic.endBatchEdit();
        if (PunctuationPairs.isWrapPair(text)) {
            richIc.sendSoftKey(ic, KeyEvent.KEYCODE_DPAD_LEFT);
        }
        resetPunctuationCycle();
        shouldAutoShift = false;
        if (keyboardView != null) {
            keyboardView.setAutoShift(false);
        }
        updateCandidates();
    }

    private void handlePunctuationCycle(InputConnection ic) {
        if (chineseInputEngine != null && chineseInputEngine.hasComposition()) {
            commitFirstCandidate(ic);
        }
        hideCandidatePanel();
        long now = SystemClock.uptimeMillis();
        ic.beginBatchEdit();
        boolean continueCycle = punctuationCycleActive
                && now - lastPunctuationTapMs <= PUNCTUATION_CYCLE_TIMEOUT_MS
                && replaceActivePunctuationIfPossible(ic);
        punctuationCycleIndex = continueCycle
                ? (punctuationCycleIndex + 1) % PUNCTUATION_CANDIDATES.size()
                : 0;
        String punctuation = PUNCTUATION_CANDIDATES.get(punctuationCycleIndex);
        ic.finishComposingText();
        ic.commitText(punctuation, 1);
        ic.endBatchEdit();
        punctuationCycleActive = true;
        lastPunctuationTapMs = now;
        lastPunctuationText = punctuation;
        punctuationPickerVisible = true;
        shouldAutoShift = false;
        if (keyboardView != null) {
            keyboardView.setAutoShift(false);
        }
        updateCandidates();
    }

    private boolean replaceActivePunctuationIfPossible(InputConnection ic) {
        if (!punctuationCycleActive || lastPunctuationText.isEmpty()) {
            return false;
        }
        CharSequence before = ic.getTextBeforeCursor(lastPunctuationText.length(), 0);
        if (before == null || !lastPunctuationText.contentEquals(before)) {
            resetPunctuationCycle();
            return false;
        }
        ic.deleteSurroundingText(lastPunctuationText.length(), 0);
        return true;
    }

    private void resetPunctuationCycle() {
        punctuationCycleActive = false;
        punctuationCycleIndex = -1;
        lastPunctuationTapMs = 0L;
        lastPunctuationText = "";
    }

    private void restoreBaseInputMode() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        language = enumPreference(prefs, PREF_LANGUAGE, InputLanguage.CHINESE);
        chineseKeyboardLayout = enumPreference(prefs, PREF_CHINESE_LAYOUT, ChineseKeyboardLayout.NINE_KEY);
    }

    private void saveBaseInputMode() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(PREF_LANGUAGE, language.name())
                .putString(PREF_CHINESE_LAYOUT, chineseKeyboardLayout.name())
                .apply();
    }

    private <T extends Enum<T>> T enumPreference(SharedPreferences prefs, String key, T fallback) {
        String value = prefs.getString(key, fallback.name());
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), value);
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return fallback;
        }
    }

    private void resetTransientKeyboardMode() {
        hidePunctuationPicker();
        hideCandidatePanel();
        KeyboardMode mode = editorPolicy != null && editorPolicy.forceNumberPad
                ? KeyboardMode.NUMBERS
                : KeyboardMode.LETTERS;
        keyboardMode = mode;
        if (keyboardView != null) {
            keyboardView.setMode(mode);
            keyboardView.setLanguage(language);
            keyboardView.setChineseKeyboardLayout(chineseKeyboardLayout);
            keyboardView.setAutoShift(language == InputLanguage.ENGLISH && shouldAutoShift);
        }
        if (chineseInputEngine != null) {
            chineseInputEngine.setLayout(chineseKeyboardLayout);
        }
    }

    private boolean isChineseNineKeyLettersMode() {
        return language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.NINE_KEY
                && keyboardMode == KeyboardMode.LETTERS;
    }

    private boolean isChineseNineKeyComposing() {
        return isChineseNineKeyLettersMode()
                && (t9CompositionTokens.length() > 0 || t9SelectedText.length() > 0);
    }

    private void recalculateT9State() {
        if (t9CompositionTokens.length() == 0) {
            activePinyinText = "";
            t9PinyinResult = T9PinyinDecoder.EMPTY;
            activeChineseCandidates = Collections.emptyList();
            activeChineseCandidateAnnotations = Collections.emptyList();
            return;
        }
        t9PinyinResult = t9PinyinDecoder.decode(t9CompositionTokens.toString());
        if (isT9PinyinSelectionActive()) {
            activePinyinText = displayTextForSelectedPinyin(selectedT9Pinyin, selectedT9PinyinDigitLength);
            activeChineseCandidates = candidatesForSelectedPinyin(selectedT9Pinyin);
            activeChineseCandidateAnnotations = repeatAnnotation(activeChineseCandidates.size(), selectedT9Pinyin);
        } else {
            List<String> originalEngineCandidates = chineseInputEngine == null
                    ? Collections.emptyList()
                    : chineseInputEngine.candidates();
            List<String> originalEngineAnnotations = chineseInputEngine == null
                    ? Collections.emptyList()
                    : chineseInputEngine.candidateAnnotations();
            List<String> engineCandidates = originalEngineCandidates;
            List<String> engineAnnotations = originalEngineAnnotations;
            if (learningAllowed && localPinyinEngine != null) {
                String context = currentT9LearningContext(t9PinyinResult.bestDisplayText);
                if (!context.isEmpty()) {
                    engineCandidates = localPinyinEngine.prioritizeBySelectionFrequency(context, engineCandidates);
                    engineAnnotations = alignCandidateAnnotations(
                            originalEngineCandidates,
                            originalEngineAnnotations,
                            engineCandidates);
                }
            }
            List<String> customNineKey = (learningAllowed && localPinyinEngine != null)
                    ? localPinyinEngine.customPhrasesForNineKey(t9CompositionTokens.toString())
                    : Collections.emptyList();
            List<String> abbreviationCandidates = localPinyinEngine == null
                    ? Collections.emptyList()
                    : localPinyinEngine.abbreviationCandidatesForNineKey(
                            t9CompositionTokens.toString(),
                            learningAllowed);
            boolean promoteAbbreviation = shouldPromoteT9AbbreviationCandidates(
                    engineCandidates, engineAnnotations, abbreviationCandidates);
            List<String> hybridCandidates = new ArrayList<>();
            List<String> hybridAnnotations = new ArrayList<>();
            buildHybridStitchedT9Candidates(
                    t9CompositionTokens.toString().replace("'", ""),
                    engineCandidates,
                    engineAnnotations,
                    hybridCandidates,
                    hybridAnnotations);
            activePinyinText = t9PinyinResult.bestDisplayText;
            activeChineseCandidates = mergeT9Candidates(
                    customNineKey,
                    hybridCandidates,
                    engineCandidates,
                    abbreviationCandidates,
                    promoteAbbreviation);
            activeChineseCandidateAnnotations = mergeT9CandidateAnnotations(
                    customNineKey,
                    hybridCandidates,
                    hybridAnnotations,
                    engineCandidates,
                    engineAnnotations,
                    abbreviationCandidates,
                    promoteAbbreviation);
            activePinyinText = preferredT9DisplayText(
                    t9PinyinResult.bestDisplayText,
                    activeChineseCandidateAnnotations);
        }
    }

    /**
     * When Rime matches a leading prefix (e.g. {@code 64426} → 你好) while trailing digits
     * remain unconsumed (e.g. {@code 35} → 大家/点击 abbreviation), stitches the prefix with
     * top O(1) tail abbreviations so continuous long-sentence 9-key typing never stalls.
     */
    private void buildHybridStitchedT9Candidates(
            String digits,
            List<String> engineCandidates,
            List<String> engineAnnotations,
            List<String> outCandidates,
            List<String> outAnnotations) {
        if (localPinyinEngine == null
                || digits == null
                || digits.length() < 4
                || engineCandidates == null
                || engineCandidates.isEmpty()) {
            return;
        }
        String topCand = engineCandidates.get(0);
        if (topCand == null || topCand.isEmpty() || topCand.matches("[0-9']+")) {
            return;
        }
        String topAnn = (engineAnnotations != null && !engineAnnotations.isEmpty())
                ? normalizeCandidateAnnotation(engineAnnotations.get(0))
                : "";
        if (topAnn.isEmpty()) {
            topAnn = localPinyinEngine.pinyinPrefixForCandidateMatchingDigits(topCand, digits);
        }
        if (topAnn.isEmpty()) {
            return;
        }
        int matchedDigits = T9PinyinDecoder.digitsForPinyin(topAnn).length();
        if (matchedDigits <= 0 || matchedDigits >= digits.length()) {
            return;
        }
        String tailDigits = digits.substring(matchedDigits);
        if (tailDigits.length() < 2) {
            return;
        }
        List<String> tailAbbrevs = localPinyinEngine.abbreviationCandidatesForNineKey(
                tailDigits, learningAllowed);
        if (tailAbbrevs == null || tailAbbrevs.isEmpty()) {
            return;
        }
        int limit = Math.min(MAX_T9_HYBRID_STITCHES, tailAbbrevs.size());
        for (int i = 0; i < limit; i++) {
            String tail = tailAbbrevs.get(i);
            if (tail == null || tail.isEmpty()) {
                continue;
            }
            String stitched = topCand + tail;
            if (outCandidates.contains(stitched)) {
                continue;
            }
            String tailAnn = localPinyinEngine.pinyinForCandidateMatchingAbbreviationDigits(tail, tailDigits);
            if (tailAnn.isEmpty()) {
                tailAnn = T9AbbreviationDecoder.preferredDisplayForDigits(tailDigits);
            }
            outCandidates.add(stitched);
            outAnnotations.add((topAnn + " " + tailAnn).trim());
        }
    }

    private List<String> mergeT9Candidates(
            List<String> customCandidates,
            List<String> hybridCandidates,
            List<String> engineCandidates,
            List<String> abbreviationCandidates,
            boolean promoteAbbreviation) {
        List<String> merged = new ArrayList<>();
        appendT9Candidates(merged, customCandidates);
        if (promoteAbbreviation) {
            appendT9Candidates(merged, abbreviationCandidates);
        }
        appendT9Candidates(merged, hybridCandidates);
        appendT9Candidates(merged, engineCandidates);
        if (!promoteAbbreviation) {
            appendT9Candidates(merged, abbreviationCandidates);
        }
        if (merged.isEmpty() && activePinyinText != null && !activePinyinText.isEmpty()) {
            merged.add(activePinyinText.replace(" ", ""));
        }
        return Collections.unmodifiableList(merged);
    }

    private List<String> mergeT9CandidateAnnotations(
            List<String> customCandidates,
            List<String> hybridCandidates,
            List<String> hybridAnnotations,
            List<String> engineCandidates,
            List<String> annotations,
            List<String> abbreviationCandidates,
            boolean promoteAbbreviation) {
        List<String> mergedCandidates = new ArrayList<>();
        List<String> mergedAnnotations = new ArrayList<>();
        String digits = t9CompositionTokens.toString().replace("'", "");
        if (customCandidates != null) {
            for (String candidate : customCandidates) {
                if (candidate != null && !candidate.isEmpty() && !mergedCandidates.contains(candidate)) {
                    mergedCandidates.add(candidate);
                    mergedAnnotations.add(t9PinyinResult.bestDisplayText);
                }
            }
        }
        if (promoteAbbreviation) {
            appendT9AbbreviationAnnotations(
                    abbreviationCandidates,
                    mergedCandidates,
                    mergedAnnotations,
                    digits);
        }
        if (hybridCandidates != null) {
            for (int i = 0; i < hybridCandidates.size(); i++) {
                String candidate = hybridCandidates.get(i);
                if (candidate != null && !candidate.isEmpty() && !mergedCandidates.contains(candidate)) {
                    mergedCandidates.add(candidate);
                    String ann = hybridAnnotations != null && i < hybridAnnotations.size()
                            ? hybridAnnotations.get(i)
                            : "";
                    mergedAnnotations.add(normalizeCandidateAnnotation(ann));
                }
            }
        }
        int fallbackLookups = 0;
        if (engineCandidates != null) {
            for (int i = 0; i < engineCandidates.size(); i++) {
                String candidate = engineCandidates.get(i);
                if (candidate == null || candidate.isEmpty() || candidate.matches("[0-9']+")) {
                    continue;
                }
                if (!mergedCandidates.contains(candidate)) {
                    mergedCandidates.add(candidate);
                    String annotation = annotations != null && i < annotations.size() ? annotations.get(i) : "";
                    annotation = normalizeCandidateAnnotation(annotation);
                    // Only run reverse-pinyin backtracking on top candidates needed for preedit display.
                    if (annotation.isEmpty()
                            && localPinyinEngine != null
                            && fallbackLookups < MAX_T9_ANNOTATION_FALLBACKS) {
                        fallbackLookups++;
                        annotation = localPinyinEngine.pinyinForCandidateMatchingDigits(candidate, digits);
                        if (annotation.isEmpty()) {
                            annotation = localPinyinEngine.pinyinPrefixForCandidateMatchingDigits(candidate, digits);
                        }
                    }
                    mergedAnnotations.add(annotation);
                }
            }
        }
        if (!promoteAbbreviation) {
            appendT9AbbreviationAnnotations(
                    abbreviationCandidates,
                    mergedCandidates,
                    mergedAnnotations,
                    digits);
        }
        if (mergedCandidates.isEmpty() && activePinyinText != null && !activePinyinText.isEmpty()) {
            mergedAnnotations.add(activePinyinText);
        }
        return Collections.unmodifiableList(mergedAnnotations);
    }

    private void appendT9Candidates(List<String> merged, List<String> candidates) {
        if (candidates == null) {
            return;
        }
        for (String candidate : candidates) {
            if (candidate == null || candidate.isEmpty() || candidate.matches("[0-9']+")) {
                continue;
            }
            if (!merged.contains(candidate)) {
                merged.add(candidate);
            }
        }
    }

    private void appendT9AbbreviationAnnotations(
            List<String> candidates,
            List<String> mergedCandidates,
            List<String> mergedAnnotations,
            String digits) {
        if (candidates == null) {
            return;
        }
        for (String candidate : candidates) {
            if (candidate == null || candidate.isEmpty() || candidate.matches("[0-9']+")
                    || mergedCandidates.contains(candidate)) {
                continue;
            }
            mergedCandidates.add(candidate);
            String annotation = localPinyinEngine == null
                    ? ""
                    : localPinyinEngine.pinyinForCandidateMatchingAbbreviationDigits(candidate, digits);
            if (annotation.isEmpty()) {
                annotation = T9AbbreviationDecoder.preferredDisplayForDigits(digits);
            }
            mergedAnnotations.add(annotation);
        }
    }

    private boolean shouldPromoteT9AbbreviationCandidates(
            List<String> engineCandidates,
            List<String> engineAnnotations,
            List<String> abbreviationCandidates) {
        if (abbreviationCandidates == null || abbreviationCandidates.isEmpty()) {
            return false;
        }
        String digits = t9CompositionTokens.toString().replace("'", "");
        if (digits.length() < 2) {
            return false;
        }
        // If Rime produced no match or only matched a strict prefix of the typed digits
        // (e.g. "35" = 大家, "6442635", or "77" = 试试), surface the full-length T9
        // abbreviation candidates first so candidates never appear stuck on an earlier prefix.
        if (engineCandidates == null || engineCandidates.isEmpty()) {
            return true;
        }
        if (engineAnnotations != null && !engineAnnotations.isEmpty()) {
            String topAnnotation = normalizeCandidateAnnotation(engineAnnotations.get(0));
            if (!topAnnotation.isEmpty()) {
                int matchedDigits = T9PinyinDecoder.digitsForPinyin(topAnnotation).length();
                if (matchedDigits > 0 && matchedDigits < digits.length()) {
                    return true;
                }
            }
        }
        char first = digits.charAt(0);
        for (int i = 1; i < digits.length(); i++) {
            if (digits.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    private List<String> alignCandidateAnnotations(
            List<String> originalCandidates,
            List<String> originalAnnotations,
            List<String> reorderedCandidates) {
        if (reorderedCandidates == null || reorderedCandidates.isEmpty()) {
            return Collections.emptyList();
        }
        if (originalCandidates == null || originalAnnotations == null
                || originalCandidates.isEmpty() || originalAnnotations.isEmpty()) {
            return Collections.emptyList();
        }
        boolean[] used = new boolean[originalCandidates.size()];
        List<String> aligned = new ArrayList<>(reorderedCandidates.size());
        for (String candidate : reorderedCandidates) {
            int index = indexOfUnusedCandidate(originalCandidates, used, candidate);
            aligned.add(index >= 0 && index < originalAnnotations.size() ? originalAnnotations.get(index) : "");
        }
        return aligned;
    }

    private int indexOfUnusedCandidate(List<String> candidates, boolean[] used, String target) {
        if (target == null) {
            return -1;
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (!used[i] && target.equals(candidates.get(i))) {
                used[i] = true;
                return i;
            }
        }
        return -1;
    }

    private List<String> repeatAnnotation(int size, String annotation) {
        if (size <= 0) {
            return Collections.emptyList();
        }
        List<String> annotations = new ArrayList<>(size);
        String normalized = normalizeCandidateAnnotation(annotation);
        for (int i = 0; i < size; i++) {
            annotations.add(normalized);
        }
        return Collections.unmodifiableList(annotations);
    }

    private String normalizeCandidateAnnotation(String annotation) {
        if (annotation == null) {
            return "";
        }
        return annotation
                .replace('`', ' ')
                .replace('\'', ' ')
                .trim();
    }

    private String preferredT9DisplayText(String fallback, List<String> annotations) {
        if (annotations != null) {
            for (String annotation : annotations) {
                String normalized = normalizeCandidateAnnotation(annotation);
                if (!normalized.isEmpty()) {
                    return normalized;
                }
            }
        }
        return fallback == null ? "" : fallback;
    }

    private List<String> orderedT9PinyinCandidates() {
        List<String> candidates = t9PinyinResult.pinyinCandidates;
        if (candidates.isEmpty()) {
            candidates = pinyinCandidatesFromAnnotations();
        }
        String firstSyllable = firstPinyinSyllable(activePinyinText);
        if (firstSyllable.isEmpty()
                || candidates.isEmpty()
                || candidates.get(0).equals(firstSyllable)
                || !candidates.contains(firstSyllable)) {
            return candidates;
        }
        List<String> ordered = new ArrayList<>(candidates.size());
        ordered.add(firstSyllable);
        for (String candidate : candidates) {
            if (!firstSyllable.equals(candidate)) {
                ordered.add(candidate);
            }
        }
        return Collections.unmodifiableList(ordered);
    }

    private String firstPinyinSyllable(String text) {
        String normalized = normalizeCandidateAnnotation(text);
        if (normalized.isEmpty()) {
            return "";
        }
        int space = normalized.indexOf(' ');
        return space > 0 ? normalized.substring(0, space) : normalized;
    }

    private List<String> pinyinCandidatesFromAnnotations() {
        if (activeChineseCandidateAnnotations == null || activeChineseCandidateAnnotations.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> candidates = new ArrayList<>();
        for (String annotation : activeChineseCandidateAnnotations) {
            String first = firstPinyinSyllable(annotation);
            if (!first.isEmpty() && !candidates.contains(first)) {
                candidates.add(first);
            }
        }
        return Collections.unmodifiableList(candidates);
    }

    private int removeLastT9Token() {
        if (t9CompositionTokens.length() == 0) {
            return 0;
        }
        clearSelectedT9Pinyin();
        int removedCount = 1;
        t9CompositionTokens.deleteCharAt(t9CompositionTokens.length() - 1);
        while (t9CompositionTokens.length() > 0
                && t9CompositionTokens.charAt(t9CompositionTokens.length() - 1) == '\'') {
            t9CompositionTokens.deleteCharAt(t9CompositionTokens.length() - 1);
            removedCount++;
        }
        return removedCount;
    }

    private void clearT9State() {
        t9CompositionTokens.setLength(0);
        t9SelectedText.setLength(0);
        t9SelectedPinyinHistory.setLength(0);
        t9SelectionStack.clear();
        t9PinyinResult = T9PinyinDecoder.EMPTY;
        activePinyinText = "";
        activeChineseCandidates = Collections.emptyList();
        activeChineseCandidateAnnotations = Collections.emptyList();
        clearSelectedT9Pinyin();
    }

    private void appendT9SelectedPinyinHistory(String pinyin) {
        String normalized = normalizePinyinForLearning(pinyin);
        if (normalized.isEmpty()) {
            return;
        }
        if (t9SelectedPinyinHistory.length() > 0) {
            t9SelectedPinyinHistory.append(' ');
        }
        t9SelectedPinyinHistory.append(normalized);
    }

    private void restoreLastT9SelectedSyllable() {
        if (!t9SelectionStack.isEmpty()) {
            T9SelectionHistory.Segment lastSeg = t9SelectionStack.remove(t9SelectionStack.size() - 1);
            if (!lastSeg.text.isEmpty() && t9SelectedText.length() >= lastSeg.text.length()) {
                t9SelectedText.delete(t9SelectedText.length() - lastSeg.text.length(), t9SelectedText.length());
            } else {
                removeLastSelectedT9TextCodePoint();
            }
            if (!lastSeg.pinyin.isEmpty()) {
                String history = t9SelectedPinyinHistory.toString();
                t9SelectedPinyinHistory.setLength(0);
                t9SelectedPinyinHistory.append(T9SelectionHistory.dropLastSyllable(history));
            }
            String restoredTokens = !lastSeg.rawTokens.isEmpty()
                    ? T9SelectionHistory.prependRawTokens(t9CompositionTokens.toString(), lastSeg.rawTokens)
                    : T9SelectionHistory.prependDigits(t9CompositionTokens.toString(), lastSeg.pinyin);
            t9CompositionTokens.setLength(0);
            t9CompositionTokens.append(restoredTokens);
            rebuildChineseEngineForRemainingT9();
            return;
        }
        String history = t9SelectedPinyinHistory.toString();
        String last = T9SelectionHistory.lastSyllable(history);
        t9SelectedPinyinHistory.setLength(0);
        t9SelectedPinyinHistory.append(T9SelectionHistory.dropLastSyllable(history));
        removeLastSelectedT9TextCodePoint();
        if (last.isEmpty()) {
            return;
        }
        String restored = T9SelectionHistory.prependDigits(t9CompositionTokens.toString(), last);
        t9CompositionTokens.setLength(0);
        t9CompositionTokens.append(restored);
        rebuildChineseEngineForRemainingT9();
    }

    private void recordChineseCandidateSelection(String context, String candidate) {
        if (!learningAllowed || localPinyinEngine == null
                || context == null || context.isEmpty()
                || candidate == null || candidate.isEmpty()) {
            return;
        }
        String normalizedContext = normalizePinyinForLearning(context);
        if (!normalizedContext.isEmpty()) {
            localPinyinEngine.recordSelection(normalizedContext, candidate);
        }
    }

    private String currentChineseLearningContext() {
        if (isChineseNineKeyComposing()) {
            return currentT9LearningContext();
        }
        if (chineseInputEngine != null && chineseInputEngine.hasComposition()) {
            return chineseInputEngine.preedit();
        }
        return "";
    }

    private String currentT9LearningContext() {
        return currentT9LearningContext(activePinyinText);
    }

    private String currentT9LearningContext(String activeText) {
        String selected = t9SelectedPinyinHistory.toString();
        String active = activeText == null ? "" : activeText;
        if (selected.isEmpty()) {
            return active;
        }
        if (active.isEmpty()) {
            return selected;
        }
        return selected + " " + active;
    }

    private String normalizePinyinForLearning(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.toLowerCase(java.util.Locale.US);
        StringBuilder out = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || c == '\'' || c == ' ') {
                out.append(c);
            }
        }
        return out.toString();
    }

    private boolean isT9PinyinSelectionActive() {
        return selectedT9Pinyin != null
                && !selectedT9Pinyin.isEmpty()
                && selectedT9PinyinDigitLength > 0;
    }

    private void clearSelectedT9Pinyin() {
        selectedT9Pinyin = "";
        selectedT9PinyinDigitLength = 0;
    }

    private String t9ComposingDisplayText() {
        if (t9SelectedText.length() == 0) {
            return activePinyinText;
        }
        if (activePinyinText == null || activePinyinText.isEmpty()) {
            return t9SelectedText.toString();
        }
        return t9SelectedText + activePinyinText;
    }

    private String normalizeT9PinyinCandidate(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.trim().toLowerCase(java.util.Locale.US);
        StringBuilder out = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z') {
                out.append(c);
            } else if (c == ' ' || c == '\'') {
                break;
            }
        }
        return out.toString();
    }

    private int leadingDigitLengthForPinyin(String pinyin) {
        String digits = T9PinyinDecoder.digitsForPinyin(pinyin);
        if (digits.isEmpty() || digits.length() > t9CompositionTokens.length()) {
            return 0;
        }
        String remaining = t9CompositionTokens.toString().replace("'", "");
        if (!remaining.startsWith(digits)) {
            return 0;
        }
        return digits.length();
    }

    private String displayTextForSelectedPinyin(String pinyin, int digitLength) {
        String remainder = remainingDigitsAfterLeadingLength(digitLength);
        T9PinyinDecoder.Result remainderResult = t9PinyinDecoder.decode(remainder);
        if (remainderResult.bestDisplayText.isEmpty()) {
            return pinyin;
        }
        return pinyin + " " + remainderResult.bestDisplayText;
    }

    private List<String> candidatesForSelectedPinyin(String pinyin) {
        if (localPinyinEngine == null) {
            return Collections.singletonList(pinyin);
        }
        List<String> candidates = localPinyinEngine.exactCandidatesWithRimeFallback(pinyin, learningAllowed);
        if (candidates == null || candidates.isEmpty()) {
            return Collections.singletonList(pinyin);
        }
        return candidates;
    }

    private String remainingDigitsAfterLeadingLength(int digitLength) {
        String digits = t9CompositionTokens.toString().replace("'", "");
        if (digitLength >= digits.length()) {
            return "";
        }
        return digits.substring(digitLength);
    }

    private String consumeLeadingT9Tokens(int digitLength) {
        if (digitLength <= 0) {
            return "";
        }
        int removedDigits = 0;
        int removeChars = 0;
        while (removeChars < t9CompositionTokens.length() && removedDigits < digitLength) {
            char c = t9CompositionTokens.charAt(removeChars);
            if (c >= '2' && c <= '9') {
                removedDigits++;
            }
            removeChars++;
        }
        while (removeChars < t9CompositionTokens.length() && t9CompositionTokens.charAt(removeChars) == '\'') {
            removeChars++;
        }
        String consumed = t9CompositionTokens.substring(0, removeChars);
        t9CompositionTokens.delete(0, removeChars);
        return consumed;
    }

    private void rebuildChineseEngineForRemainingT9() {
        if (chineseInputEngine == null) {
            return;
        }
        chineseInputEngine.setLayout(chineseKeyboardLayout);
        chineseInputEngine.replaceNineKeyTokens(t9CompositionTokens.toString());
    }

    private void removeLastSelectedT9TextCodePoint() {
        if (t9SelectedText.length() == 0) {
            return;
        }
        int offset = t9SelectedText.offsetByCodePoints(t9SelectedText.length(), -1);
        t9SelectedText.delete(offset, t9SelectedText.length());
    }

    private void markComposingMutation(boolean startingFresh) {
        if (startingFresh) {
            richIc.markComposingStarting();
        } else {
            richIc.touchComposingMutation();
        }
    }

    private void ensureChineseEngineAlive() {
        if (chineseInputEngine instanceof RimeChineseInputEngine && !chineseInputEngine.isReady()) {
            // Rime was finalized (e.g., Clear Local Data in MainActivity). Immediately fall
            // back to the lightweight engine and trigger async redeploy off the UI thread.
            chineseInputEngine.setUpdateListener(null);
            chineseInputEngine = new LegacyPinyinInputEngine(this);
            chineseInputEngine.setLayout(chineseKeyboardLayout);
            chineseInputEngine.setLearningAllowed(learningAllowed);
            pendingRime = null;
            rimeLoadStarted = false;
            startRimeLoad();
        }
    }

    private void startRimeLoad() {
        int targetEpoch = RimeChineseInputEngine.currentEpoch();
        if (rimeLoadStarted && rimeLoadEpoch == targetEpoch) {
            return;
        }
        rimeLoadStarted = true;
        rimeLoadEpoch = targetEpoch;
        RimeEngineActor.getInstance().post(() -> {
            final RimeChineseInputEngine rime = RimeChineseInputEngine.create(getApplicationContext());
            if (rime == null) {
                mainHandler.post(() -> {
                    if (rimeLoadEpoch == targetEpoch) {
                        rimeLoadStarted = false;
                    }
                });
                return;
            }
            mainHandler.post(() -> {
                if (rime.isReady()) {
                    pendingRime = rime;
                    adoptPendingRimeIfIdle();
                } else {
                    rimeLoadStarted = false;
                    startRimeLoad();
                }
            });
        });
    }

    private void adoptPendingRimeIfIdle() {
        if (pendingRime == null || hasActiveComposition()) {
            return;
        }
        if (!pendingRime.isReady()) {
            pendingRime = null;
            rimeLoadStarted = false;
            startRimeLoad();
            return;
        }
        if (chineseInputEngine != null) {
            chineseInputEngine.setUpdateListener(null);
        }
        pendingRime.setUpdateListener(this::onChineseEngineSnapshotUpdated);
        pendingRime.setLayout(chineseKeyboardLayout);
        pendingRime.setLearningAllowed(learningAllowed);
        chineseInputEngine = pendingRime;
        pendingRime = null;
    }

    private void onChineseEngineSnapshotUpdated() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        commitPendingEngineText(ic);
        if (hasActiveComposition()) {
            syncComposition(ic);
        } else {
            updateCandidates();
        }
    }

    private void refreshEnglishPrediction(InputConnection ic) {
        if (englishPredictor == null
                || suppressCandidates
                || keyboardMode != KeyboardMode.LETTERS
                || suppressEnglishPredictionForCurrentWord
                || (preferences != null && !preferences.isEnglishPredictionEnabled())) {
            currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
            return;
        }
        CharSequence before = ic == null ? null : ic.getTextBeforeCursor(40, 0);
        String word = EnglishPredictor.extractTrailingEnglishWord(before);
        if (word.isEmpty()) {
            suppressEnglishPredictionForCurrentWord = false;
            currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
            return;
        }
        currentEnglishPrediction = englishPredictor.predict(word);
    }

    private boolean tryApplyEnglishAutoCorrect(InputConnection ic, String suffix) {
        if (ic == null
                || suppressCandidates
                || suppressEnglishPredictionForCurrentWord
                || preferences == null
                || !preferences.isEnglishAutoCorrectEnabled()) {
            return false;
        }
        if (currentEnglishPrediction.isEmpty() || !currentEnglishPrediction.autoCorrectPrimary) {
            refreshEnglishPrediction(ic);
        }
        if (currentEnglishPrediction.isEmpty() || !currentEnglishPrediction.autoCorrectPrimary) {
            return false;
        }
        String raw = currentEnglishPrediction.rawWord;
        String replacement = currentEnglishPrediction.primarySuggestion();
        if (raw.isEmpty() || replacement.isEmpty() || raw.equals(replacement)) {
            return false;
        }
        CharSequence before = ic.getTextBeforeCursor(raw.length(), 0);
        if (before == null || !raw.contentEquals(before)) {
            return false;
        }
        String safeSuffix = suffix == null ? "" : suffix;
        richIc.replaceCharsBeforeCursor(ic, raw.length(), replacement + safeSuffix);
        lastAutoCorrectedFrom = raw;
        lastAutoCorrectedTo = replacement;
        lastAutoCorrectedSuffix = safeSuffix;
        currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
        if (learningAllowed && englishPredictor != null) {
            englishPredictor.recordWord(replacement);
        }
        return true;
    }

    private boolean tryRevertEnglishAutoCorrect(InputConnection ic) {
        if (ic == null || lastAutoCorrectedTo.isEmpty()) {
            return false;
        }
        String committed = lastAutoCorrectedTo + lastAutoCorrectedSuffix;
        CharSequence before = ic.getTextBeforeCursor(committed.length(), 0);
        if (before == null || !committed.contentEquals(before)) {
            return false;
        }
        String original = lastAutoCorrectedFrom;
        clearAutoCorrectUndo();
        richIc.replaceCharsBeforeCursor(ic, committed.length(), original);
        suppressEnglishPredictionForCurrentWord = true;
        currentEnglishPrediction = EnglishPredictor.Prediction.EMPTY;
        return true;
    }

    private void clearAutoCorrectUndo() {
        lastAutoCorrectedFrom = "";
        lastAutoCorrectedTo = "";
        lastAutoCorrectedSuffix = "";
    }

    private void showUndoDeleteChip(String deleted) {
        if (deleted == null || deleted.isEmpty()) {
            return;
        }
        undoChipVisible = true;
        undoChipDeletedText = deleted;
    }

    private void clearUndoChip() {
        undoChipVisible = false;
        undoChipDeletedText = "";
    }

    private String formatUndoDeleteLabel(String deleted) {
        String compact = deleted == null ? "" : deleted.trim();
        if (compact.isEmpty()) {
            compact = deleted == null ? "" : deleted;
        }
        if (compact.length() > 10) {
            compact = compact.substring(0, 10) + "…";
        }
        if (language == InputLanguage.CHINESE) {
            return "撤销删除 “" + compact + "”";
        }
        return "Undo \u201C" + compact + "\u201D";
    }

    private void updateDynamicHitTargets(InputConnection ic) {
        if (keyboardView == null) {
            return;
        }
        if ((preferences != null && !preferences.isDynamicHitTargetEnabled())
                || keyboardMode != KeyboardMode.LETTERS) {
            keyboardView.setDynamicHitBiases(null);
            return;
        }
        if (language == InputLanguage.CHINESE
                && chineseKeyboardLayout == ChineseKeyboardLayout.QWERTY) {
            String prefix = chineseInputEngine != null && chineseInputEngine.hasComposition()
                    ? chineseInputEngine.preedit()
                    : "";
            keyboardView.setDynamicHitBiases(
                    DynamicHitTarget.nextLetterBiases(InputLanguage.CHINESE, prefix));
            return;
        }
        if (language == InputLanguage.ENGLISH && !suppressCandidates) {
            CharSequence before = ic == null ? null : ic.getTextBeforeCursor(16, 0);
            String word = EnglishPredictor.extractTrailingEnglishWord(before);
            keyboardView.setDynamicHitBiases(
                    DynamicHitTarget.nextLetterBiases(InputLanguage.ENGLISH, word));
            return;
        }
        keyboardView.setDynamicHitBiases(null);
    }

    private boolean isWordEndingPunctuation(String output) {
        if (output == null || output.length() != 1) {
            return false;
        }
        char c = output.charAt(0);
        return c == ',' || c == '.' || c == '!' || c == '?' || c == ';' || c == ':';
    }

    private void applyEditorPolicy(EditorInfo info) {
        restoreBaseInputMode();
        editorPolicy = EditorInputPolicy.from(info);
        learningAllowed = editorPolicy.allowLearning;
        suppressCandidates = editorPolicy.suppressCandidates;
        if (editorPolicy.forceEnglish) {
            language = InputLanguage.ENGLISH;
        }
        if (chineseInputEngine != null) {
            chineseInputEngine.setLearningAllowed(learningAllowed);
            chineseInputEngine.setLayout(chineseKeyboardLayout);
        }
    }

    private void finishAndResetComposition() {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && hasActiveComposition()) {
            richIc.finishComposingText(ic);
        }
        resetCompositionState();
    }

    private void resetCompositionState() {
        richIc.resetComposingTracking();
        if (chineseInputEngine != null) {
            chineseInputEngine.reset();
        }
        hideCandidatePanel();
        clearT9State();
        if (keyboardView != null) {
            keyboardView.setComposing(false);
        }
        adoptPendingRimeIfIdle();
    }

    private boolean hasActiveComposition() {
        return isChineseNineKeyComposing()
                || (chineseInputEngine != null && chineseInputEngine.hasComposition());
    }

    private void applyTheme() {
        palette = IosKeyboardTheme.Palette.of(this);
        if (keyboardView != null) {
            keyboardView.applyPalette(palette);
        }
        if (candidateStripView != null) {
            candidateStripView.applyPalette(palette);
        }
        if (expandedCandidatePanelView != null) {
            expandedCandidatePanelView.applyPalette(palette);
        }
        if (accessoryBarView != null) {
            accessoryBarView.applyPalette(palette);
        }
        if (keyPopupView != null) {
            keyPopupView.setPalette(palette);
        }
        styleImeSystemBars();
    }

    private void styleImeSystemBars() {
        android.app.Dialog dialog = getWindow();
        if (dialog == null) {
            return;
        }
        android.view.Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.setNavigationBarColor(palette.keyboardBg);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.setNavigationBarDividerColor(palette.keyboardBg);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            int flags = window.getDecorView().getSystemUiVisibility();
            if (palette.dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }
        // Keep the decor transparent so the touch-through popup overhang above the
        // keyboard never paints an opaque bar over the host app.
        window.getDecorView().setBackgroundColor(Color.TRANSPARENT);
    }

    private boolean isAsciiLetter(String output) {
        if (output == null || output.length() != 1) {
            return false;
        }
        char c = output.charAt(0);
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private boolean isNineKeyPinyinDigit(String output) {
        return output != null
                && output.length() == 1
                && output.charAt(0) >= '2'
                && output.charAt(0) <= '9';
    }

    private boolean shouldInsertDoubleSpacePeriod(CharSequence before) {
        if (before == null || before.length() < 2) {
            return false;
        }
        char previous = before.charAt(before.length() - 1);
        char beforePrevious = before.charAt(before.length() - 2);
        return previous == ' '
                && beforePrevious != ' '
                && beforePrevious != '\n'
                && beforePrevious != '.'
                && beforePrevious != '!'
                && beforePrevious != '?';
    }

    private void switchInputMethod() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (switchToNextInputMethod(false)) {
            return;
        }
        if (imm != null) {
            imm.showInputMethodPicker();
        }
    }

    private void refreshAutoShiftFromContext(InputConnection ic, EditorInfo info) {
        CharSequence before = ic == null ? null : ic.getTextBeforeCursor(4, 0);
        int capsMode = 0;
        if (ic != null && info != null && info.inputType != 0 && editorPolicy.allowAutoCapitalize) {
            capsMode = ic.getCursorCapsMode(info.inputType);
        }
        shouldAutoShift = EditorInputPolicy.shouldAutoCapitalize(editorPolicy, language, before, capsMode);
        if (keyboardView != null) {
            keyboardView.setAutoShift(shouldAutoShift);
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
