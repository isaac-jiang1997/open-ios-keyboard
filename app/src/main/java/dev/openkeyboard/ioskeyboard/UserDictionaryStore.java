package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class UserDictionaryStore {
    private static final String PREFS_NAME = "local_user_dictionary";
    private static final String PHRASE_PREFIX = "phrase:";
    private static final String FREQUENCY_PREFIX = "frequency:";
    private static final int MAX_SELECTION_COUNT = 10000;
    private static final int FREQUENCY_DECAY_DIVISOR = 2;
    private static final int MAX_DIGEST_CACHE_SIZE = 4096;
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private static volatile UserDictionaryStore instance;

    private final SharedPreferences preferences;
    private final Set<String> pinyinsWithFrequencies = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> frequencyCache = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> customPhraseCache = new ConcurrentHashMap<>();
    private final Map<String, String> sha256Cache = new ConcurrentHashMap<>();

    static UserDictionaryStore getInstance(Context context) {
        UserDictionaryStore current = instance;
        if (current == null) {
            synchronized (UserDictionaryStore.class) {
                current = instance;
                if (current == null) {
                    current = new UserDictionaryStore(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    UserDictionaryStore(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        removeLegacyFrequencyKeys();
        hydrateCaches();
    }

    private void hydrateCaches() {
        pinyinsWithFrequencies.clear();
        frequencyCache.clear();
        customPhraseCache.clear();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key.startsWith(FREQUENCY_PREFIX) && value instanceof Integer) {
                int pinyinEnd = key.indexOf(':', FREQUENCY_PREFIX.length());
                if (pinyinEnd > FREQUENCY_PREFIX.length()) {
                    pinyinsWithFrequencies.add(key.substring(FREQUENCY_PREFIX.length(), pinyinEnd));
                    frequencyCache.put(key, (Integer) value);
                }
            } else if (key.startsWith(PHRASE_PREFIX) && value instanceof Set) {
                String pinyin = key.substring(PHRASE_PREFIX.length());
                Set<String> copied = new HashSet<>();
                for (Object item : (Set<?>) value) {
                    if (item instanceof String && !((String) item).isEmpty()) {
                        copied.add((String) item);
                    }
                }
                if (!copied.isEmpty()) {
                    customPhraseCache.put(pinyin, copied);
                }
            }
        }
    }

    void addCustomPhrase(String rawPinyin, String rawPhrase) {
        String pinyin = normalizePinyin(rawPinyin);
        String phrase = rawPhrase == null ? "" : rawPhrase.trim();
        if (pinyin.isEmpty() || phrase.isEmpty()) {
            return;
        }
        Set<String> existing = customPhraseCache.get(pinyin);
        Set<String> phrases = existing == null ? new HashSet<>() : new HashSet<>(existing);
        phrases.add(phrase);
        customPhraseCache.put(pinyin, phrases);
        preferences.edit().putStringSet(PHRASE_PREFIX + pinyin, new HashSet<>(phrases)).apply();
    }

    void removeCustomPhrase(String rawPinyin, String rawPhrase) {
        String pinyin = normalizePinyin(rawPinyin);
        String phrase = rawPhrase == null ? "" : rawPhrase.trim();
        if (pinyin.isEmpty() || phrase.isEmpty()) {
            return;
        }
        Set<String> existing = customPhraseCache.get(pinyin);
        if (existing == null || !existing.contains(phrase)) {
            return;
        }
        Set<String> updated = new HashSet<>(existing);
        updated.remove(phrase);
        if (updated.isEmpty()) {
            customPhraseCache.remove(pinyin);
            preferences.edit().remove(PHRASE_PREFIX + pinyin).apply();
        } else {
            customPhraseCache.put(pinyin, updated);
            preferences.edit().putStringSet(PHRASE_PREFIX + pinyin, new HashSet<>(updated)).apply();
        }
    }

    List<String> customPhrasesFor(String rawPinyin) {
        String pinyin = normalizePinyin(rawPinyin);
        if (pinyin.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> phrases = customPhraseCache.get(pinyin);
        if (phrases == null || phrases.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>(phrases);
        if (result.size() > 1 && pinyinsWithFrequencies.contains(pinyin)) {
            result.sort((a, b) -> {
                int frequency = Integer.compare(selectionCount(pinyin, b), selectionCount(pinyin, a));
                return frequency != 0 ? frequency : a.compareTo(b);
            });
        } else if (result.size() > 1) {
            Collections.sort(result);
        }
        return result;
    }

    List<String> customPinyinKeysStartingWith(String rawPrefix) {
        String prefix = normalizePinyin(rawPrefix);
        if (customPhraseCache.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String pinyin : customPhraseCache.keySet()) {
            if (pinyin.startsWith(prefix)) {
                result.add(pinyin);
            }
        }
        Collections.sort(result);
        return result;
    }

    boolean hasSelectionHistory(String rawPinyin) {
        String pinyin = normalizePinyin(rawPinyin);
        return !pinyin.isEmpty() && pinyinsWithFrequencies.contains(pinyin);
    }

    void recordSelection(String rawPinyin, String candidate) {
        String pinyin = normalizePinyin(rawPinyin);
        if (pinyin.isEmpty() || candidate == null || candidate.isEmpty()) {
            return;
        }
        String key = frequencyKey(pinyin, candidate);
        String legacyKey = legacyFrequencyKey(pinyin, candidate);
        Integer cached = frequencyCache.get(key);
        int current = cached != null
                ? cached
                : Math.max(preferences.getInt(key, 0), preferences.getInt(legacyKey, 0));
        SharedPreferences.Editor editor = preferences.edit().remove(legacyKey);
        if (current >= MAX_SELECTION_COUNT) {
            current = decayFrequenciesForPinyin(editor, pinyin, key, current);
        }
        int next = Math.min(MAX_SELECTION_COUNT, current + 1);
        pinyinsWithFrequencies.add(pinyin);
        frequencyCache.put(key, next);
        editor.putInt(key, next).apply();
    }

    int selectionCount(String rawPinyin, String candidate) {
        String pinyin = normalizePinyin(rawPinyin);
        if (pinyin.isEmpty() || candidate == null || candidate.isEmpty()
                || !pinyinsWithFrequencies.contains(pinyin)) {
            return 0;
        }
        Integer cached = frequencyCache.get(frequencyKey(pinyin, candidate));
        return cached == null ? 0 : cached;
    }

    List<String> describeCustomPhrases() {
        List<String> rows = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : customPhraseCache.entrySet()) {
            String pinyin = entry.getKey();
            for (String value : entry.getValue()) {
                rows.add(pinyin + " -> " + value);
            }
        }
        Collections.sort(rows);
        return rows;
    }

    List<CustomPhraseEntry> listCustomPhraseEntries() {
        List<CustomPhraseEntry> rows = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : customPhraseCache.entrySet()) {
            String pinyin = entry.getKey();
            for (String value : entry.getValue()) {
                rows.add(new CustomPhraseEntry(pinyin, value));
            }
        }
        rows.sort((a, b) -> {
            int cmp = a.pinyin.compareTo(b.pinyin);
            return cmp != 0 ? cmp : a.phrase.compareTo(b.phrase);
        });
        return rows;
    }

    boolean clearAll() {
        pinyinsWithFrequencies.clear();
        frequencyCache.clear();
        customPhraseCache.clear();
        return preferences.edit().clear().commit();
    }

    String normalizePinyin(String rawPinyin) {
        if (rawPinyin == null) {
            return "";
        }
        String lower = rawPinyin.toLowerCase(Locale.US);
        StringBuilder out = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || c == '\'') {
                out.append(c);
            }
        }
        return out.toString();
    }

    private String frequencyKey(String pinyin, String candidate) {
        return FREQUENCY_PREFIX + pinyin + ":" + sha256Hex(candidate);
    }

    private int decayFrequenciesForPinyin(
            SharedPreferences.Editor editor,
            String pinyin,
            String selectedKey,
            int selectedCurrent) {
        String prefix = FREQUENCY_PREFIX + pinyin + ":";
        int selectedAfterDecay = Math.max(1, selectedCurrent / FREQUENCY_DECAY_DIVISOR);
        for (Map.Entry<String, Integer> entry : frequencyCache.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(prefix)) {
                continue;
            }
            int decayed = Math.max(1, entry.getValue() / FREQUENCY_DECAY_DIVISOR);
            frequencyCache.put(key, decayed);
            editor.putInt(key, decayed);
            if (key.equals(selectedKey)) {
                selectedAfterDecay = decayed;
            }
        }
        return selectedAfterDecay;
    }

    private String legacyFrequencyKey(String pinyin, String candidate) {
        return FREQUENCY_PREFIX + pinyin + ":" + Integer.toHexString(candidate.hashCode()) + ":" + candidate;
    }

    private void removeLegacyFrequencyKeys() {
        SharedPreferences.Editor editor = null;
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(FREQUENCY_PREFIX) && !isCurrentFrequencyKey(key)) {
                if (editor == null) {
                    editor = preferences.edit();
                }
                editor.remove(key);
            }
        }
        if (editor != null) {
            editor.apply();
        }
    }

    private boolean isCurrentFrequencyKey(String key) {
        int pinyinEnd = key.indexOf(':', FREQUENCY_PREFIX.length());
        if (pinyinEnd < 0) {
            return false;
        }
        String digest = key.substring(pinyinEnd + 1);
        if (digest.length() != 64) {
            return false;
        }
        for (int i = 0; i < digest.length(); i++) {
            char c = digest.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    private String sha256Hex(String value) {
        String cached = sha256Cache.get(value);
        if (cached != null) {
            return cached;
        }
        String computed;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[bytes.length * 2];
            for (int i = 0; i < bytes.length; i++) {
                int v = bytes[i] & 0xff;
                hex[i * 2] = HEX_DIGITS[v >>> 4];
                hex[i * 2 + 1] = HEX_DIGITS[v & 0x0f];
            }
            computed = new String(hex);
        } catch (NoSuchAlgorithmException ignored) {
            computed = Integer.toHexString(value.hashCode());
        }
        if (sha256Cache.size() >= MAX_DIGEST_CACHE_SIZE) {
            sha256Cache.clear();
        }
        sha256Cache.put(value, computed);
        return computed;
    }

    static final class CustomPhraseEntry {
        final String pinyin;
        final String phrase;

        CustomPhraseEntry(String pinyin, String phrase) {
            this.pinyin = pinyin;
            this.phrase = phrase;
        }
    }
}
