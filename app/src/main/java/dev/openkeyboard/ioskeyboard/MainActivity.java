package dev.openkeyboard.ioskeyboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private UserDictionaryStore userDictionaryStore;
    private KeyboardPreferences preferences;
    private KeyboardFeedback feedback;
    private LinearLayout phrasesList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        userDictionaryStore = UserDictionaryStore.getInstance(this);
        preferences = KeyboardPreferences.getInstance(this);
        feedback = new KeyboardFeedback(this);

        int padding = dp(24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padding, padding, padding, padding);
        root.setBackgroundColor(getColor(R.color.onboarding_bg));

        TextView title = new TextView(this);
        title.setText(R.string.onboarding_title);
        title.setTextColor(getColor(R.color.onboarding_text));
        title.setTextSize(30);
        title.setGravity(Gravity.START);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        root.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        Button enable = new Button(this);
        enable.setText(R.string.enable_keyboard);
        enable.setAllCaps(false);
        enable.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        LinearLayout.LayoutParams enableParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52));
        enableParams.setMargins(0, dp(20), 0, 0);
        root.addView(enable, enableParams);

        Button switcher = new Button(this);
        switcher.setText(R.string.switch_keyboard);
        switcher.setAllCaps(false);
        switcher.setOnClickListener(v -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) {
                imm.showInputMethodPicker();
            }
        });
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52));
        switchParams.setMargins(0, dp(10), 0, 0);
        root.addView(switcher, switchParams);

        root.addView(sectionHeader(R.string.preferences_title));
        root.addView(buildPreferencesGroup());

        root.addView(sectionHeader(R.string.custom_phrase_title));

        EditText pinyin = new EditText(this);
        pinyin.setSingleLine(true);
        pinyin.setTextColor(getColor(R.color.onboarding_text));
        pinyin.setHintTextColor(getColor(R.color.onboarding_subtle));
        pinyin.setHint(R.string.custom_phrase_pinyin_hint);
        root.addView(pinyin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        EditText phrase = new EditText(this);
        phrase.setSingleLine(true);
        phrase.setTextColor(getColor(R.color.onboarding_text));
        phrase.setHintTextColor(getColor(R.color.onboarding_subtle));
        phrase.setHint(R.string.custom_phrase_text_hint);
        root.addView(phrase, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        Button addPhrase = new Button(this);
        addPhrase.setText(R.string.add_phrase);
        addPhrase.setAllCaps(false);
        addPhrase.setOnClickListener(v -> {
            userDictionaryStore.addCustomPhrase(
                    pinyin.getText().toString(),
                    phrase.getText().toString());
            pinyin.setText("");
            phrase.setText("");
            refreshPhraseList();
        });
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50));
        addParams.setMargins(0, dp(8), 0, 0);
        root.addView(addPhrase, addParams);

        Button clear = new Button(this);
        clear.setText(R.string.clear_local_data);
        clear.setAllCaps(false);
        clear.setOnClickListener(v -> confirmClearLocalData());
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50));
        clearParams.setMargins(0, dp(10), 0, 0);
        root.addView(clear, clearParams);

        phrasesList = new LinearLayout(this);
        phrasesList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        listParams.setMargins(0, dp(12), 0, 0);
        root.addView(phrasesList, listParams);
        refreshPhraseList();

        TextView privacy = new TextView(this);
        privacy.setText(R.string.privacy_note);
        privacy.setTextColor(getColor(R.color.onboarding_subtle));
        privacy.setTextSize(13);
        LinearLayout.LayoutParams privacyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        privacyParams.setMargins(0, dp(24), 0, dp(6));
        root.addView(privacy, privacyParams);

        TextView license = new TextView(this);
        license.setText(R.string.license_note);
        license.setTextColor(getColor(R.color.onboarding_subtle));
        license.setTextSize(13);
        root.addView(license, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(getColor(R.color.onboarding_bg));
        scrollView.addView(root);
        setContentView(scrollView);
    }

    private TextView sectionHeader(int resId) {
        TextView header = new TextView(this);
        header.setText(resId);
        header.setTextColor(getColor(R.color.onboarding_text));
        header.setTextSize(20);
        header.setTypeface(header.getTypeface(), Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(24), 0, dp(10));
        header.setLayoutParams(params);
        return header;
    }

    private LinearLayout buildPreferencesGroup() {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.onboarding_surface));
        bg.setCornerRadius(dp(14));
        group.setBackground(bg);
        group.setPadding(dp(16), dp(4), dp(16), dp(4));

        group.addView(buildSegmentedRow(
                R.string.pref_haptic,
                new int[]{R.string.pref_haptic_off, R.string.pref_haptic_light, R.string.pref_haptic_medium},
                preferences.hapticStrength().ordinal(),
                (view, index) -> {
                    KeyboardPreferences.HapticStrength[] values = KeyboardPreferences.HapticStrength.values();
                    preferences.setHapticStrength(values[index]);
                    feedback.onKeyPress(view, KeyAction.CHARACTER);
                }));
        group.addView(rowDivider());

        group.addView(buildSegmentedRow(
                R.string.pref_height,
                new int[]{R.string.pref_height_compact, R.string.pref_height_standard, R.string.pref_height_comfortable},
                preferences.heightPreset().ordinal(),
                (view, index) -> {
                    KeyboardPreferences.HeightPreset[] values = KeyboardPreferences.HeightPreset.values();
                    preferences.setHeightPreset(values[index]);
                }));
        group.addView(rowDivider());

        group.addView(buildSwitchRow(
                R.string.pref_sound,
                preferences.isSoundEnabled(),
                enabled -> preferences.setSoundEnabled(enabled)));
        group.addView(rowDivider());

        final View autoCorrectDivider = rowDivider();
        final View autoCorrectRow = buildSwitchRow(
                R.string.pref_english_autocorrect,
                preferences.isEnglishAutoCorrectEnabled(),
                enabled -> preferences.setEnglishAutoCorrectEnabled(enabled));

        group.addView(buildSwitchRow(
                R.string.pref_english_prediction,
                preferences.isEnglishPredictionEnabled(),
                enabled -> {
                    preferences.setEnglishPredictionEnabled(enabled);
                    int vis = enabled ? View.VISIBLE : View.GONE;
                    autoCorrectDivider.setVisibility(vis);
                    autoCorrectRow.setVisibility(vis);
                }));

        int initialAutoCorrectVis = preferences.isEnglishPredictionEnabled() ? View.VISIBLE : View.GONE;
        autoCorrectDivider.setVisibility(initialAutoCorrectVis);
        autoCorrectRow.setVisibility(initialAutoCorrectVis);
        group.addView(autoCorrectDivider);
        group.addView(autoCorrectRow);
        group.addView(rowDivider());

        group.addView(buildSwitchRow(
                R.string.pref_dynamic_hit,
                preferences.isDynamicHitTargetEnabled(),
                enabled -> preferences.setDynamicHitTargetEnabled(enabled)));

        return group;
    }

    private interface SegmentSelectedListener {
        void onSelected(View view, int index);
    }

    private interface ToggleListener {
        void onToggled(boolean enabled);
    }

    private LinearLayout buildSegmentedRow(
            int labelResId,
            int[] optionResIds,
            int selectedIndex,
            SegmentSelectedListener listener
    ) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        TextView label = new TextView(this);
        label.setText(labelResId);
        label.setTextColor(getColor(R.color.onboarding_text));
        label.setTextSize(16);
        row.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout segments = new LinearLayout(this);
        segments.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable track = new GradientDrawable();
        track.setColor(getColor(R.color.onboarding_bg));
        track.setCornerRadius(dp(9));
        segments.setBackground(track);
        segments.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams segParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36));
        segParams.setMargins(0, dp(10), 0, 0);

        final TextView[] buttons = new TextView[optionResIds.length];
        for (int i = 0; i < optionResIds.length; i++) {
            final int idx = i;
            TextView btn = new TextView(this);
            btn.setText(optionResIds[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(14);
            btn.setOnClickListener(v -> {
                styleSegmentButtons(buttons, idx);
                listener.onSelected(v, idx);
            });
            buttons[i] = btn;
            segments.addView(btn, new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1f));
        }
        styleSegmentButtons(buttons, selectedIndex);
        row.addView(segments, segParams);
        return row;
    }

    private void styleSegmentButtons(TextView[] buttons, int selectedIndex) {
        int accent = getColor(R.color.onboarding_button);
        int textNormal = getColor(R.color.onboarding_text);
        for (int i = 0; i < buttons.length; i++) {
            boolean active = i == selectedIndex;
            if (active) {
                GradientDrawable pill = new GradientDrawable();
                pill.setColor(accent);
                pill.setCornerRadius(dp(7));
                buttons[i].setBackground(pill);
                buttons[i].setTextColor(Color.WHITE);
                buttons[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                buttons[i].setBackground(null);
                buttons[i].setTextColor(textNormal);
                buttons[i].setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private LinearLayout buildSwitchRow(int labelResId, boolean checked, ToggleListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        TextView label = new TextView(this);
        label.setText(labelResId);
        label.setTextColor(getColor(R.color.onboarding_text));
        label.setTextSize(16);
        row.addView(label, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f));

        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> listener.onToggled(isChecked));
        row.addView(toggle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private View rowDivider() {
        View view = new View(this);
        view.setBackgroundColor(getColor(R.color.onboarding_divider));
        view.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)));
        return view;
    }

    private void refreshPhraseList() {
        if (phrasesList == null) {
            return;
        }
        phrasesList.removeAllViews();
        for (UserDictionaryStore.CustomPhraseEntry entry : userDictionaryStore.listCustomPhraseEntries()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            TextView item = new TextView(this);
            item.setText(entry.pinyin + " -> " + entry.phrase);
            item.setTextColor(getColor(R.color.onboarding_text));
            item.setTextSize(15);
            row.addView(item, new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f));

            TextView delete = new TextView(this);
            delete.setText(R.string.delete_phrase);
            delete.setTextColor(getColor(R.color.onboarding_subtle));
            delete.setTextSize(14);
            delete.setPadding(dp(12), dp(6), dp(4), dp(6));
            delete.setOnClickListener(v -> {
                userDictionaryStore.removeCustomPhrase(entry.pinyin, entry.phrase);
                refreshPhraseList();
            });
            row.addView(delete, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            phrasesList.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    private void confirmClearLocalData() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.clear_local_data)
                .setMessage(R.string.clear_local_data_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_local_data_confirm_action, (dialog, which) -> clearLocalData())
                .show();
    }

    private void clearLocalData() {
        boolean prefsCleared = userDictionaryStore.clearAll();
        EmojiHistoryStore.getInstance(this).clear();
        EnglishPredictor.getInstance(this).clearUserBoosts();
        refreshPhraseList();
        RimeEngineActor.getInstance().post(() -> {
            boolean rimeCleared = RimeChineseInputEngine.clearUserData(getApplicationContext());
            int message = prefsCleared && rimeCleared
                    ? R.string.clear_local_data_done
                    : R.string.clear_local_data_failed;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
