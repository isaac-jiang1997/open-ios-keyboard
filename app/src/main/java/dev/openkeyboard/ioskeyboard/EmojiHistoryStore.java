package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Local LRU store for the user's 16 most recently used emojis, persisted in app-private
 * {@link SharedPreferences} and backfilled with popular defaults.
 */
final class EmojiHistoryStore {
    static final int MAX_RECENT = 16;
    private static final String PREFS_NAME = "emoji_history";
    private static final String KEY_RECENT = "recent_list";
    private static final String SEP = "\u001f";

    static final List<String> DEFAULT_RECENT = Collections.unmodifiableList(Arrays.asList(
            "😂", "❤️", "🥹", "👍", "🙏", "😊", "😭", "🔥",
            "👌", "🤔", "😅", "🎉", "👏", "🥰", "😎", "👀"));

    private static volatile EmojiHistoryStore instance;

    private final SharedPreferences prefs;
    private final List<String> recent = new ArrayList<>(MAX_RECENT);

    static EmojiHistoryStore getInstance(Context context) {
        EmojiHistoryStore current = instance;
        if (current == null) {
            synchronized (EmojiHistoryStore.class) {
                current = instance;
                if (current == null) {
                    current = new EmojiHistoryStore(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    private EmojiHistoryStore(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        load();
    }

    synchronized void record(String emoji) {
        if (emoji == null || emoji.isEmpty()) {
            return;
        }
        recent.remove(emoji);
        recent.add(0, emoji);
        while (recent.size() > MAX_RECENT) {
            recent.remove(recent.size() - 1);
        }
        persist();
    }

    synchronized List<String> recentEmojis() {
        List<String> result = new ArrayList<>(MAX_RECENT);
        result.addAll(recent);
        for (String fallback : DEFAULT_RECENT) {
            if (result.size() >= MAX_RECENT) {
                break;
            }
            if (!result.contains(fallback)) {
                result.add(fallback);
            }
        }
        return Collections.unmodifiableList(result);
    }

    synchronized void clear() {
        recent.clear();
        prefs.edit().clear().apply();
    }

    private void load() {
        recent.clear();
        String raw = prefs.getString(KEY_RECENT, "");
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] parts = raw.split(SEP);
        for (String part : parts) {
            if (!part.isEmpty() && !recent.contains(part) && recent.size() < MAX_RECENT) {
                recent.add(part);
            }
        }
    }

    private void persist() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < recent.size(); i++) {
            if (i > 0) {
                out.append(SEP);
            }
            out.append(recent.get(i));
        }
        prefs.edit().putString(KEY_RECENT, out.toString()).apply();
    }
}
