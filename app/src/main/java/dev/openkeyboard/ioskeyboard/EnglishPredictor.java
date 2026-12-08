package dev.openkeyboard.ioskeyboard;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight, 100% offline English word completion & auto-correction engine.
 *
 * <p>Loads {@code assets/english_words.tsv} asynchronously on {@link PinyinEngine#loadExecutor()},
 * supports instant contraction/typo correction, prefix completion, Damerau-Levenshtein distance-1
 * fuzzy recovery with QWERTY key-proximity scoring, and case preservation.
 */
final class EnglishPredictor {
    private static final String LEXICON_ASSET = "english_words.tsv";
    private static final int MAX_WORD_LENGTH = 32;
    private static final int MAX_BUCKET_LENGTH = 24;

    static final class WordEntry {
        final String word;
        final String lower;
        final int score;

        WordEntry(String word, int score) {
            this.word = word;
            this.lower = word.toLowerCase(Locale.US);
            this.score = score;
        }
    }

    static final class Prediction {
        static final Prediction EMPTY = new Prediction("", Collections.emptyList(), false);

        final String rawWord;
        final List<String> suggestions;
        final boolean autoCorrectPrimary;

        Prediction(String rawWord, List<String> suggestions, boolean autoCorrectPrimary) {
            this.rawWord = rawWord == null ? "" : rawWord;
            this.suggestions = suggestions == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(suggestions);
            this.autoCorrectPrimary = autoCorrectPrimary && !this.suggestions.isEmpty();
        }

        boolean isEmpty() {
            return rawWord.isEmpty() && suggestions.isEmpty();
        }

        String primarySuggestion() {
            return suggestions.isEmpty() ? "" : suggestions.get(0);
        }
    }

    private static final class Index {
        static final Index EMPTY = new Index(Collections.emptyList());

        final Map<String, WordEntry> exactByLower;
        final List<WordEntry>[] byFirstLetter;
        final List<WordEntry>[] byLength;

        @SuppressWarnings("unchecked")
        Index(List<WordEntry> entries) {
            exactByLower = new HashMap<>(Math.max(16, entries.size() * 2));
            byFirstLetter = new List[26];
            for (int i = 0; i < 26; i++) {
                byFirstLetter[i] = new ArrayList<>();
            }
            byLength = new List[MAX_BUCKET_LENGTH + 1];
            for (int i = 0; i <= MAX_BUCKET_LENGTH; i++) {
                byLength[i] = new ArrayList<>();
            }
            for (WordEntry entry : entries) {
                if (entry == null || entry.lower.isEmpty()) {
                    continue;
                }
                if (exactByLower.containsKey(entry.lower)) {
                    continue;
                }
                exactByLower.put(entry.lower, entry);
                char first = entry.lower.charAt(0);
                if (first >= 'a' && first <= 'z') {
                    byFirstLetter[first - 'a'].add(entry);
                }
                int len = entry.lower.length();
                if (len >= 2 && len <= MAX_BUCKET_LENGTH) {
                    byLength[len].add(entry);
                }
            }
        }
    }

    private static final Map<String, String> DIRECT_CORRECTIONS = buildDirectCorrections();
    private static final float[][] QWERTY_COORDS = buildQwertyCoords();

    private static volatile EnglishPredictor instance;

    private volatile Index index = Index.EMPTY;
    private final ConcurrentHashMap<String, Integer> userWordBoosts = new ConcurrentHashMap<>();

    static EnglishPredictor getInstance(Context context) {
        EnglishPredictor current = instance;
        if (current == null) {
            synchronized (EnglishPredictor.class) {
                current = instance;
                if (current == null) {
                    current = new EnglishPredictor(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    private EnglishPredictor(Context context) {
        final Context appContext = context.getApplicationContext();
        PinyinEngine.loadExecutor().execute(() -> loadFromAssets(appContext));
    }

    /** Package-private constructor for deterministic JVM unit tests. */
    EnglishPredictor(List<WordEntry> entries) {
        this.index = new Index(entries == null ? Collections.emptyList() : entries);
    }

    void recordWord(String word) {
        if (word == null || word.isEmpty()) {
            return;
        }
        String lower = word.toLowerCase(Locale.US);
        userWordBoosts.merge(lower, 1500, (oldVal, add) -> Math.min(30000, oldVal + add));
    }

    void clearUserBoosts() {
        userWordBoosts.clear();
    }

    Prediction predict(String rawWord) {
        if (rawWord == null || rawWord.isEmpty() || rawWord.length() > MAX_WORD_LENGTH) {
            return Prediction.EMPTY;
        }
        if (!isValidEnglishToken(rawWord)) {
            return Prediction.EMPTY;
        }
        String lower = rawWord.toLowerCase(Locale.US);
        Index currentIndex = this.index;

        // 1. Instant unambiguous contractions & top typos (always fast, even before lexicon finishes).
        String direct = DIRECT_CORRECTIONS.get(lower);
        if (direct != null) {
            String primary = applyCase(rawWord, direct);
            List<String> list = new ArrayList<>(2);
            list.add(primary);
            String secondary = bestPrefixCompletion(currentIndex, lower, primary);
            if (!secondary.isEmpty()) {
                list.add(applyCase(rawWord, secondary));
            }
            return new Prediction(rawWord, list, !primary.equals(rawWord));
        }

        // 2. Exact dictionary word: keep user's word (or canonical casing like "iPhone"/"I'm")
        //    and offer one top longer continuation in slot 3.
        WordEntry exact = currentIndex.exactByLower.get(lower);
        if (exact != null) {
            String primary = applyCase(rawWord, exact.word);
            boolean autoCorrect = !primary.equals(rawWord)
                    && (exact.word.equals("I") || exact.word.startsWith("I'"));
            List<String> list = new ArrayList<>(2);
            list.add(primary);
            String secondary = bestLongerPrefixCompletion(currentIndex, lower, primary);
            if (!secondary.isEmpty()) {
                list.add(applyCase(rawWord, secondary));
            }
            return new Prediction(rawWord, list, autoCorrect);
        }

        // 3. Prefix completion for mid-word typing (never surprise-autocorrects valid prefixes).
        List<WordEntry> prefixes = topPrefixMatches(currentIndex, lower, 2);
        if (!prefixes.isEmpty()) {
            List<String> list = new ArrayList<>(prefixes.size());
            for (WordEntry entry : prefixes) {
                String adapted = applyCase(rawWord, entry.word);
                if (!list.contains(adapted)) {
                    list.add(adapted);
                }
            }
            return new Prediction(rawWord, list, false);
        }

        // 4. Typo recovery via Damerau-Levenshtein distance 1 (words length >= 3).
        if (lower.length() >= 3 && lower.length() <= MAX_BUCKET_LENGTH) {
            List<WordEntry> fuzzy = topFuzzyMatches(currentIndex, lower, 2);
            if (!fuzzy.isEmpty()) {
                List<String> list = new ArrayList<>(fuzzy.size());
                for (WordEntry entry : fuzzy) {
                    String adapted = applyCase(rawWord, entry.word);
                    if (!list.contains(adapted)) {
                        list.add(adapted);
                    }
                }
                return new Prediction(rawWord, list, true);
            }
        }

        return new Prediction(rawWord, Collections.emptyList(), false);
    }

    /**
     * Extracts the contiguous English word immediately preceding the cursor, or {@code ""}
     * if the cursor is inside a URL, email, file path, number, or identifier.
     */
    static String extractTrailingEnglishWord(CharSequence textBeforeCursor) {
        if (textBeforeCursor == null || textBeforeCursor.length() == 0) {
            return "";
        }
        int end = textBeforeCursor.length();
        int start = end;
        int letterCount = 0;
        while (start > 0 && (end - start) < MAX_WORD_LENGTH) {
            char c = textBeforeCursor.charAt(start - 1);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                letterCount++;
                start--;
            } else if (c == '\'') {
                start--;
            } else {
                break;
            }
        }
        if (letterCount == 0 || start == end) {
            return "";
        }
        // Skip leading apostrophe (e.g. quoted 'hello).
        while (start < end && textBeforeCursor.charAt(start) == '\'') {
            start++;
        }
        if (start >= end) {
            return "";
        }
        // Do not predict/autocorrect URLs, emails, code identifiers, or alphanumeric tokens.
        if (start > 0) {
            char before = textBeforeCursor.charAt(start - 1);
            if ((before >= '0' && before <= '9')
                    || before == '_'
                    || before == '.'
                    || before == '/'
                    || before == '@'
                    || before == ':'
                    || before == '\\') {
                return "";
            }
        }
        return textBeforeCursor.subSequence(start, end).toString();
    }

    private List<WordEntry> topPrefixMatches(Index idx, String lower, int limit) {
        char first = lower.charAt(0);
        if (first < 'a' || first > 'z') {
            return Collections.emptyList();
        }
        List<WordEntry> bucket = idx.byFirstLetter[first - 'a'];
        WordEntry best1 = null;
        int score1 = Integer.MIN_VALUE;
        WordEntry best2 = null;
        int score2 = Integer.MIN_VALUE;
        for (int i = 0; i < bucket.size(); i++) {
            WordEntry entry = bucket.get(i);
            if (!entry.lower.startsWith(lower)) {
                continue;
            }
            // Prefer frequent words and gentle preference for concise completions.
            int rank = effectiveScore(entry) - Math.min(4000, (entry.lower.length() - lower.length()) * 350);
            if (rank > score1) {
                best2 = best1;
                score2 = score1;
                best1 = entry;
                score1 = rank;
            } else if (limit > 1 && rank > score2) {
                best2 = entry;
                score2 = rank;
            }
        }
        List<WordEntry> out = new ArrayList<>(limit);
        if (best1 != null) {
            out.add(best1);
        }
        if (best2 != null && limit > 1) {
            out.add(best2);
        }
        return out;
    }

    private String bestPrefixCompletion(Index idx, String lower, String exclude) {
        List<WordEntry> matches = topPrefixMatches(idx, lower, 2);
        for (WordEntry entry : matches) {
            if (!entry.word.equalsIgnoreCase(exclude)) {
                return entry.word;
            }
        }
        return "";
    }

    private String bestLongerPrefixCompletion(Index idx, String lower, String exclude) {
        char first = lower.charAt(0);
        if (first < 'a' || first > 'z') {
            return "";
        }
        List<WordEntry> bucket = idx.byFirstLetter[first - 'a'];
        WordEntry best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < bucket.size(); i++) {
            WordEntry entry = bucket.get(i);
            if (entry.lower.length() <= lower.length() || !entry.lower.startsWith(lower)) {
                continue;
            }
            if (entry.word.equalsIgnoreCase(exclude)) {
                continue;
            }
            int rank = effectiveScore(entry) - (entry.lower.length() - lower.length()) * 400;
            if (rank > bestScore) {
                bestScore = rank;
                best = entry;
            }
        }
        return best == null ? "" : best.word;
    }

    private List<WordEntry> topFuzzyMatches(Index idx, String lower, int limit) {
        int len = lower.length();
        int minLen = Math.max(2, len - 1);
        int maxLen = Math.min(MAX_BUCKET_LENGTH, len + 1);
        WordEntry best1 = null;
        int score1 = Integer.MIN_VALUE;
        WordEntry best2 = null;
        int score2 = Integer.MIN_VALUE;

        for (int bucketLen = minLen; bucketLen <= maxLen; bucketLen++) {
            List<WordEntry> bucket = idx.byLength[bucketLen];
            for (int i = 0; i < bucket.size(); i++) {
                WordEntry entry = bucket.get(i);
                int dist = damerauLevenshteinAtMostOne(lower, entry.lower);
                if (dist != 1) {
                    continue;
                }
                int rank = effectiveScore(entry);
                if (entry.lower.charAt(0) == lower.charAt(0)) {
                    rank += 6000;
                }
                if (len == bucketLen && isSingleAdjacentKeyMistype(lower, entry.lower)) {
                    rank += 5000;
                }
                if (rank > score1) {
                    best2 = best1;
                    score2 = score1;
                    best1 = entry;
                    score1 = rank;
                } else if (limit > 1 && rank > score2) {
                    best2 = entry;
                    score2 = rank;
                }
            }
        }
        List<WordEntry> out = new ArrayList<>(limit);
        if (best1 != null) {
            out.add(best1);
        }
        if (best2 != null && limit > 1) {
            out.add(best2);
        }
        return out;
    }

    private int effectiveScore(WordEntry entry) {
        Integer boost = userWordBoosts.get(entry.lower);
        return entry.score + (boost == null ? 0 : boost);
    }

    /**
     * Exact Damerau-Levenshtein distance capped at 2 (zero allocations).
     * Returns {@code 0} if equal, {@code 1} if within one substitution, insertion, deletion,
     * or adjacent transposition, and {@code 2} otherwise.
     */
    static int damerauLevenshteinAtMostOne(String a, String b) {
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > 1) {
            return 2;
        }
        if (la == lb) {
            int firstDiff = -1;
            for (int i = 0; i < la; i++) {
                if (a.charAt(i) != b.charAt(i)) {
                    firstDiff = i;
                    break;
                }
            }
            if (firstDiff < 0) {
                return 0;
            }
            // Check single substitution: rest must match identically.
            boolean subOk = true;
            for (int i = firstDiff + 1; i < la; i++) {
                if (a.charAt(i) != b.charAt(i)) {
                    subOk = false;
                    break;
                }
            }
            if (subOk) {
                return 1;
            }
            // Check adjacent transposition at (firstDiff, firstDiff + 1).
            if (firstDiff + 1 < la
                    && a.charAt(firstDiff) == b.charAt(firstDiff + 1)
                    && a.charAt(firstDiff + 1) == b.charAt(firstDiff)) {
                for (int i = firstDiff + 2; i < la; i++) {
                    if (a.charAt(i) != b.charAt(i)) {
                        return 2;
                    }
                }
                return 1;
            }
            return 2;
        }
        // Lengths differ by 1: ensure shorter is 's' and longer is 'l'.
        String s = la < lb ? a : b;
        String l = la < lb ? b : a;
        int i = 0;
        int j = 0;
        boolean skipped = false;
        while (i < s.length() && j < l.length()) {
            if (s.charAt(i) == l.charAt(j)) {
                i++;
                j++;
            } else if (!skipped) {
                skipped = true;
                j++;
            } else {
                return 2;
            }
        }
        return 1;
    }

    private static boolean isSingleAdjacentKeyMistype(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int diffIdx = -1;
        for (int i = 0; i < a.length(); i++) {
            if (a.charAt(i) != b.charAt(i)) {
                if (diffIdx >= 0) {
                    return false;
                }
                diffIdx = i;
            }
        }
        if (diffIdx < 0) {
            return false;
        }
        return isQwertyAdjacent(a.charAt(diffIdx), b.charAt(diffIdx));
    }

    private static boolean isQwertyAdjacent(char a, char b) {
        if (a < 'a' || a > 'z' || b < 'a' || b > 'z') {
            return false;
        }
        float[] pa = QWERTY_COORDS[a - 'a'];
        float[] pb = QWERTY_COORDS[b - 'a'];
        float dx = pa[0] - pb[0];
        float dy = pa[1] - pb[1];
        return (dx * dx + dy * dy) <= 1.65f;
    }

    static String applyCase(String templateRaw, String target) {
        if (target == null || target.isEmpty() || templateRaw == null || templateRaw.isEmpty()) {
            return target == null ? "" : target;
        }
        boolean allUpper = templateRaw.length() >= 2;
        boolean anyLetter = false;
        for (int i = 0; i < templateRaw.length(); i++) {
            char c = templateRaw.charAt(i);
            if (c >= 'a' && c <= 'z') {
                allUpper = false;
                anyLetter = true;
            } else if (c >= 'A' && c <= 'Z') {
                anyLetter = true;
            }
        }
        if (allUpper && anyLetter) {
            return target.toUpperCase(Locale.US);
        }
        // Preserve intrinsic proper-noun / mixed-case dictionary tokens (e.g., I'm, iPhone, GitHub).
        if (hasUpperCase(target)) {
            return target;
        }
        char first = templateRaw.charAt(0);
        if (first >= 'A' && first <= 'Z') {
            return Character.toUpperCase(target.charAt(0)) + target.substring(1);
        }
        return target;
    }

    private static boolean hasUpperCase(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidEnglishToken(String raw) {
        boolean hasLetter = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                hasLetter = true;
            } else if (c != '\'') {
                return false;
            }
        }
        return hasLetter;
    }

    private void loadFromAssets(Context context) {
        List<WordEntry> entries = new ArrayList<>(5000);
        try (InputStream input = context.getAssets().open(LEXICON_ASSET);
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int tab = line.indexOf('\t');
                String word = tab >= 0 ? line.substring(0, tab).trim() : line.trim();
                if (word.isEmpty()) {
                    continue;
                }
                int score = 100;
                if (tab >= 0 && tab + 1 < line.length()) {
                    try {
                        score = Integer.parseInt(line.substring(tab + 1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                entries.add(new WordEntry(word, score));
            }
        } catch (IOException ignored) {
        }
        if (!entries.isEmpty()) {
            index = new Index(entries);
        }
    }

    private static Map<String, String> buildDirectCorrections() {
        Map<String, String> map = new HashMap<>(128);
        // Unambiguous contractions & standalone pronoun
        map.put("i", "I");
        map.put("im", "I'm");
        map.put("ive", "I've");
        map.put("dont", "don't");
        map.put("doesnt", "doesn't");
        map.put("didnt", "didn't");
        map.put("cant", "can't");
        map.put("wont", "won't");
        map.put("wouldnt", "wouldn't");
        map.put("couldnt", "couldn't");
        map.put("shouldnt", "shouldn't");
        map.put("isnt", "isn't");
        map.put("arent", "aren't");
        map.put("wasnt", "wasn't");
        map.put("werent", "weren't");
        map.put("hasnt", "hasn't");
        map.put("havent", "haven't");
        map.put("hadnt", "hadn't");
        map.put("youre", "you're");
        map.put("youve", "you've");
        map.put("youll", "you'll");
        map.put("youd", "you'd");
        map.put("theyre", "they're");
        map.put("theyve", "they've");
        map.put("theyll", "they'll");
        map.put("theyd", "they'd");
        map.put("weve", "we've");
        map.put("thats", "that's");
        map.put("whats", "what's");
        map.put("whos", "who's");
        map.put("heres", "here's");
        map.put("theres", "there's");
        map.put("lets", "let's");
        map.put("hes", "he's");
        map.put("shes", "she's");
        map.put("itll", "it'll");
        map.put("aint", "ain't");
        map.put("yall", "y'all");
        // High-frequency unambiguous typos
        map.put("teh", "the");
        map.put("hte", "the");
        map.put("taht", "that");
        map.put("thier", "their");
        map.put("recieve", "receive");
        map.put("beleive", "believe");
        map.put("seperate", "separate");
        map.put("occured", "occurred");
        map.put("definately", "definitely");
        map.put("definitly", "definitely");
        map.put("becuase", "because");
        map.put("beacuse", "because");
        map.put("adn", "and");
        map.put("nad", "and");
        map.put("wiht", "with");
        map.put("wtih", "with");
        map.put("fomr", "from");
        map.put("tme", "time");
        map.put("tiem", "time");
        map.put("waht", "what");
        map.put("whta", "what");
        map.put("jsut", "just");
        map.put("jstu", "just");
        map.put("knwo", "know");
        map.put("konw", "know");
        map.put("abotu", "about");
        map.put("abuot", "about");
        map.put("peopel", "people");
        map.put("poeple", "people");
        map.put("realy", "really");
        map.put("relly", "really");
        map.put("tommorow", "tomorrow");
        map.put("tomorow", "tomorrow");
        map.put("untill", "until");
        map.put("wich", "which");
        map.put("whcih", "which");
        map.put("freind", "friend");
        map.put("wierd", "weird");
        map.put("adress", "address");
        map.put("calender", "calendar");
        map.put("comming", "coming");
        map.put("completly", "completely");
        map.put("diffrent", "different");
        map.put("enviroment", "environment");
        map.put("finaly", "finally");
        map.put("goverment", "government");
        map.put("happend", "happened");
        map.put("immediatly", "immediately");
        map.put("intresting", "interesting");
        map.put("knowlege", "knowledge");
        map.put("langauge", "language");
        map.put("neccessary", "necessary");
        map.put("probaly", "probably");
        map.put("recommand", "recommend");
        map.put("remeber", "remember");
        map.put("schedual", "schedule");
        map.put("sentance", "sentence");
        map.put("similiar", "similar");
        map.put("succesful", "successful");
        map.put("suprise", "surprise");
        map.put("truely", "truly");
        map.put("unfortunatly", "unfortunately");
        map.put("usefull", "useful");
        map.put("writting", "writing");
        map.put("thansk", "thanks");
        map.put("helllo", "hello");
        map.put("helo", "hello");
        map.put("wrold", "world");
        map.put("goood", "good");
        map.put("todya", "today");
        map.put("alwyas", "always");
        map.put("alwasy", "always");
        map.put("evry", "every");
        map.put("mornign", "morning");
        map.put("awsome", "awesome");
        map.put("sorrry", "sorry");
        map.put("pleae", "please");
        map.put("plese", "please");
        map.put("beutiful", "beautiful");
        map.put("keybaord", "keyboard");
        map.put("keybord", "keyboard");
        map.put("mesage", "message");
        map.put("messge", "message");
        return Collections.unmodifiableMap(map);
    }

    private static float[][] buildQwertyCoords() {
        float[][] coords = new float[26][2];
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        float[] rowOffsets = {0f, 0.5f, 1.5f};
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int c = 0; c < row.length(); c++) {
                int idx = row.charAt(c) - 'a';
                coords[idx][0] = c + rowOffsets[r];
                coords[idx][1] = r;
            }
        }
        return coords;
    }
}
