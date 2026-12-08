package dev.openkeyboard.ioskeyboard;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Context-aware invisible hit-target probability model (inspired by iOS UIKeyboard and
 * AOSP LatinIME ProximityInfo).
 *
 * <p>Key visual frames stay 100% unchanged; when a touch lands in a gap or near the outer
 * border between neighboring keys, likely next letters receive a gentle virtual distance
 * advantage based on either Mandarin pinyin phonotactics (Chinese 26-key) or English
 * character bigrams.
 */
final class DynamicHitTarget {
    private static final Set<String> PINYIN_PREFIXES = buildPinyinPrefixes();
    private static final Set<String> PINYIN_SYLLABLES = buildPinyinSyllables();
    private static final float[][] ENGLISH_BIGRAM_WEIGHTS = buildEnglishBigramWeights();

    private DynamicHitTarget() {
    }

    /**
     * Computes a 26-element weight array (indexed {@code 'a'..'z'}, range {@code 0f..1f})
     * representing how likely each next letter is given {@code language} and the trailing
     * {@code activePrefix} (current pinyin composing text or current English word prefix).
     */
    static float[] nextLetterBiases(InputLanguage language, String activePrefix) {
        float[] biases = new float[26];
        if (activePrefix == null || activePrefix.isEmpty()) {
            return biases;
        }
        String lower = cleanAsciiLower(activePrefix);
        if (lower.isEmpty()) {
            return biases;
        }
        if (language == InputLanguage.CHINESE) {
            fillPinyinBiases(lower, biases);
        } else if (language == InputLanguage.ENGLISH) {
            fillEnglishBiases(lower, biases);
        }
        return biases;
    }

    private static void fillPinyinBiases(String lower, float[] biases) {
        // Inspect the trailing syllable fragment (up to last 5 letters).
        int maxTail = Math.min(5, lower.length());
        boolean matchedIncompleteTail = false;
        for (int tailLen = maxTail; tailLen >= 1; tailLen--) {
            String tail = lower.substring(lower.length() - tailLen);
            if (!PINYIN_PREFIXES.contains(tail) && !PINYIN_SYLLABLES.contains(tail)) {
                continue;
            }
            boolean isCompleteSyllable = PINYIN_SYLLABLES.contains(tail);
            for (int i = 0; i < 26; i++) {
                char next = (char) ('a' + i);
                String extended = tail + next;
                if (PINYIN_SYLLABLES.contains(extended) || PINYIN_PREFIXES.contains(extended)) {
                    // Strong boost for letters that legally continue the current syllable.
                    biases[i] = Math.max(biases[i], isCompleteSyllable ? 0.65f : 0.95f);
                    matchedIncompleteTail = true;
                }
            }
            if (!isCompleteSyllable && matchedIncompleteTail) {
                // Tail cannot stand alone yet (e.g. "q", "sh", "zh", "xua"): only legal
                // continuations should be boosted.
                return;
            }
            if (isCompleteSyllable) {
                // After a complete syllable, any valid Mandarin initial can start the next syllable.
                boostMandarinInitials(biases, 0.35f);
                return;
            }
        }
        boostMandarinInitials(biases, 0.35f);
    }

    private static void boostMandarinInitials(float[] biases, float weight) {
        // Mandarin pinyin never starts a syllable with i, u, or v.
        for (int i = 0; i < 26; i++) {
            char c = (char) ('a' + i);
            if (c != 'i' && c != 'u' && c != 'v') {
                biases[i] = Math.max(biases[i], weight);
            }
        }
    }

    private static void fillEnglishBiases(String lower, float[] biases) {
        char prev = lower.charAt(lower.length() - 1);
        if (prev < 'a' || prev > 'z') {
            return;
        }
        System.arraycopy(ENGLISH_BIGRAM_WEIGHTS[prev - 'a'], 0, biases, 0, 26);

        // High-precision trigram overrides for the most common English digrams.
        if (lower.length() >= 2) {
            String pair = lower.substring(lower.length() - 2);
            if ("th".equals(pair)) {
                boostLetters(biases, "eaior", 0.95f);
            } else if ("qu".equals(pair)) {
                boostLetters(biases, "eiao", 0.95f);
            } else if ("ch".equals(pair) || "sh".equals(pair) || "wh".equals(pair)) {
                boostLetters(biases, "eaiou", 0.85f);
            } else if ("in".equals(pair)) {
                boostLetters(biases, "gtdesc", 0.85f);
            } else if ("an".equals(pair)) {
                boostLetters(biases, "dtycg", 0.85f);
            } else if ("ti".equals(pair)) {
                boostLetters(biases, "onemcs", 0.85f);
            }
        }
    }

    private static void boostLetters(float[] biases, String letters, float weight) {
        for (int i = 0; i < letters.length(); i++) {
            int idx = letters.charAt(i) - 'a';
            if (idx >= 0 && idx < 26) {
                biases[idx] = Math.max(biases[idx], weight);
            }
        }
    }

    private static String cleanAsciiLower(String raw) {
        String lower = raw.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z') {
                sb.append(c);
            } else if (c == ' ' || c == '\'') {
                sb.setLength(0);
            }
        }
        return sb.toString();
    }

    private static Set<String> buildPinyinSyllables() {
        String[] all = {
                "a", "ai", "an", "ang", "ao",
                "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biao", "bie", "bin", "bing", "bo", "bu",
                "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
                "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
                "e", "ei", "en", "eng", "er",
                "fa", "fan", "fang", "fei", "fen", "feng", "fo", "fou", "fu",
                "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
                "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
                "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
                "ka", "kai", "kan", "kang", "kao", "ke", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
                "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lue", "lun", "luo", "lv", "lve",
                "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
                "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nue", "nuo", "nv", "nve",
                "o", "ou",
                "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
                "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
                "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "ruan", "rui", "run", "ruo",
                "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
                "ta", "tai", "tan", "tang", "tao", "te", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
                "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
                "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
                "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
                "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo"
        };
        Set<String> set = new HashSet<>(all.length * 2);
        for (String s : all) {
            set.add(s);
        }
        return set;
    }

    private static Set<String> buildPinyinPrefixes() {
        Set<String> syllables = buildPinyinSyllables();
        Set<String> prefixes = new HashSet<>(syllables.size() * 2);
        for (String s : syllables) {
            for (int len = 1; len < s.length(); len++) {
                prefixes.add(s.substring(0, len));
            }
        }
        return prefixes;
    }

    private static float[][] buildEnglishBigramWeights() {
        float[][] table = new float[26][26];
        // Top English continuation letters per preceding character (ordered by corpus frequency).
        String[] topNext = {
                /* a */ "ntrslcdimpvbg",
                /* b */ "euloayrits",
                /* c */ "oehatirulkc",
                /* d */ "eioasurlyd",
                /* e */ "rndsalctmvepi",
                /* f */ "orieautfl",
                /* g */ "ehoraiunls",
                /* h */ "eaiotuyr",
                /* i */ "ntscolredamg",
                /* j */ "uoeai",
                /* k */ "eisnoyla",
                /* l */ "eialoydtsu",
                /* m */ "eaoipubmy",
                /* n */ "dtgeocsiankly",
                /* o */ "nrutlmfswpdc",
                /* p */ "erolaipuths",
                /* q */ "u",
                /* r */ "eioatnsdrcylu",
                /* s */ "tehoiauspclm",
                /* t */ "heioartsuylw",
                /* u */ "rnsltpgdcmbe",
                /* v */ "eioa",
                /* w */ "haieonrs",
                /* x */ "ptcieauo",
                /* y */ "oseiatml",
                /* z */ "eaoiz"
        };
        for (int row = 0; row < 26; row++) {
            String chars = topNext[row];
            for (int rank = 0; rank < chars.length(); rank++) {
                int col = chars.charAt(rank) - 'a';
                if (col >= 0 && col < 26) {
                    float score = Math.max(0.20f, 0.90f - rank * 0.07f);
                    table[row][col] = score;
                }
            }
        }
        return table;
    }
}
