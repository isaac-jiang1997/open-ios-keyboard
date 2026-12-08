package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous {@link ChineseInputEngine} backed by {@code librime} running strictly on
 * {@link RimeEngineActor}.
 *
 * <p>All typing mutations ({@link #appendAsciiLetter}, {@link #appendNineKeyDigit},
 * {@link #appendSeparator}, {@link #backspace}, {@link #reset}, {@link #replaceNineKeyTokens})
 * return immediately on the UI thread without blocking on JNI. Under fast burst typing,
 * intermediate keys skip candidate-list extraction and only the newest sequence triggers a
 * snapshot callback back to the UI thread.
 */
final class RimeChineseInputEngine implements ChineseInputEngine {
    private static final String ASSET_VERSION = "rime-assets-2026-12-09.2-t9-hints";
    private static final String SCHEMA_PINYIN = "openphone_pinyin";
    private static final String SCHEMA_T9 = "openphone_t9";
    private static final int KEY_BACKSPACE = 0xff08;
    private static final int KEY_APOSTROPHE = '\'';
    private static final long SYNC_COMMIT_TIMEOUT_MS = 280L;

    private static volatile int engineEpoch = 0;

    private final RimeEngineActor actor = RimeEngineActor.getInstance();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicLong mutationSeq = new AtomicLong(0L);
    private final StringBuilder shadowInput = new StringBuilder();

    private volatile RimeNativeBridge.Snapshot snapshot = RimeNativeBridge.Snapshot.EMPTY;
    private volatile long snapshotSeq = 0L;
    private volatile boolean initializedOk;
    private ChineseKeyboardLayout layout = ChineseKeyboardLayout.NINE_KEY;
    private String activeSchema = "";
    private String pendingCommit = "";
    private boolean learningAllowed = true;
    private final int createdEpoch;
    private final File sharedDir;
    private final File userDir;
    private UpdateListener updateListener;

    static int currentEpoch() {
        return engineEpoch;
    }

    static RimeChineseInputEngine create(Context context) {
        if (!RimeNativeBridge.isLibraryLoaded()) {
            return null;
        }
        try {
            return new RimeChineseInputEngine(context.getApplicationContext());
        } catch (IOException ignored) {
            return null;
        }
    }

    static void clearUserDataAsync(Context context, Runnable onComplete) {
        if (context == null) {
            if (onComplete != null) {
                new Handler(Looper.getMainLooper()).post(onComplete);
            }
            return;
        }
        final Context appContext = context.getApplicationContext();
        engineEpoch++;
        RimeEngineActor.getInstance().post(() -> {
            clearUserDataInternal(appContext);
            if (onComplete != null) {
                new Handler(Looper.getMainLooper()).post(onComplete);
            }
        });
    }

    static boolean clearUserData(Context context) {
        if (context == null) {
            return false;
        }
        engineEpoch++;
        return clearUserDataInternal(context.getApplicationContext());
    }

    private static boolean clearUserDataInternal(Context appContext) {
        if (RimeNativeBridge.isLibraryLoaded()) {
            RimeNativeBridge.finalizeEngine();
        }
        File baseDir = new File(appContext.getFilesDir(), "rime");
        File userDir = new File(baseDir, "user");
        try {
            deleteRecursively(userDir);
            return userDir.exists() || userDir.mkdirs();
        } catch (IOException ignored) {
            return false;
        }
    }

    private RimeChineseInputEngine(Context context) throws IOException {
        createdEpoch = engineEpoch;
        File baseDir = new File(context.getFilesDir(), "rime");
        sharedDir = new File(baseDir, "shared");
        userDir = new File(baseDir, "user");
        boolean assetsUpdated = installSharedAssets(context.getAssets(), sharedDir);
        if (assetsUpdated) {
            deleteRecursively(new File(userDir, "build"));
        }
        if (!userDir.exists() && !userDir.mkdirs()) {
            throw new IOException("Cannot create Rime user directory");
        }
        boolean ok = RimeNativeBridge.initialize(sharedDir, userDir);
        if (!ok) {
            throw new IOException("Cannot initialize librime");
        }
        initializedOk = true;
        String targetSchema = layout == ChineseKeyboardLayout.NINE_KEY ? SCHEMA_T9 : SCHEMA_PINYIN;
        snapshot = RimeNativeBridge.selectSchema(targetSchema);
        activeSchema = targetSchema;
    }

    @Override
    public void setUpdateListener(UpdateListener listener) {
        this.updateListener = listener;
    }

    @Override
    public boolean isReady() {
        return initializedOk
                && createdEpoch == engineEpoch
                && RimeNativeBridge.isLibraryLoaded();
    }

    private boolean ensureAlive() {
        return isReady();
    }

    @Override
    public void setLayout(ChineseKeyboardLayout layout) {
        ChineseKeyboardLayout next = layout == null ? ChineseKeyboardLayout.NINE_KEY : layout;
        this.layout = next;
        if (!ensureAlive()) {
            return;
        }
        String targetSchema = next == ChineseKeyboardLayout.NINE_KEY ? SCHEMA_T9 : SCHEMA_PINYIN;
        if (targetSchema.equals(activeSchema)) {
            return;
        }
        activeSchema = targetSchema;
        shadowInput.setLength(0);
        pendingCommit = "";
        snapshot = RimeNativeBridge.Snapshot.EMPTY;
        long seq = mutationSeq.incrementAndGet();
        actor.post(() -> {
            if (!isReady()) {
                return;
            }
            RimeNativeBridge.Snapshot updated = RimeNativeBridge.selectSchema(targetSchema);
            deliverAsyncSnapshot(seq, updated, "");
        });
    }

    @Override
    public void setLearningAllowed(boolean allowed) {
        learningAllowed = allowed;
    }

    @Override
    public void reset() {
        shadowInput.setLength(0);
        pendingCommit = "";
        snapshot = RimeNativeBridge.Snapshot.EMPTY;
        if (!ensureAlive()) {
            return;
        }
        long seq = mutationSeq.incrementAndGet();
        actor.post(() -> {
            if (!isReady()) {
                return;
            }
            RimeNativeBridge.Snapshot cleared = RimeNativeBridge.clear();
            deliverAsyncSnapshot(seq, cleared, "");
        });
    }

    @Override
    public boolean hasComposition() {
        if (shadowInput.length() > 0) {
            return true;
        }
        return snapshotSeq == mutationSeq.get() && !snapshot.preedit.isEmpty();
    }

    @Override
    public String preedit() {
        if (snapshotSeq == mutationSeq.get() && !snapshot.preedit.isEmpty()) {
            return snapshot.preedit;
        }
        if (shadowInput.length() > 0) {
            return shadowInput.toString();
        }
        return snapshot.preedit;
    }

    @Override
    public List<String> candidates() {
        return snapshot.candidates;
    }

    @Override
    public List<String> candidateAnnotations() {
        return snapshot.candidateAnnotations;
    }

    @Override
    public void appendAsciiLetter(String letter) {
        if (letter == null || letter.length() != 1) {
            return;
        }
        char lower = letter.toLowerCase(Locale.US).charAt(0);
        shadowInput.append(lower);
        processKeyAsync(lower);
    }

    @Override
    public void appendNineKeyDigit(String digit) {
        if (digit == null || digit.length() != 1) {
            return;
        }
        char c = digit.charAt(0);
        if (c >= '0' && c <= '9') {
            shadowInput.append(c);
            processKeyAsync(c);
        }
    }

    @Override
    public void appendSeparator() {
        shadowInput.append('\'');
        processKeyAsync(KEY_APOSTROPHE);
    }

    @Override
    public void replaceNineKeyTokens(String tokens) {
        shadowInput.setLength(0);
        pendingCommit = "";
        final String safeTokens = tokens == null ? "" : tokens;
        for (int i = 0; i < safeTokens.length(); i++) {
            char c = safeTokens.charAt(i);
            if ((c >= '2' && c <= '9') || c == '\'') {
                shadowInput.append(c);
            }
        }
        if (!ensureAlive()) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            return;
        }
        final String replay = shadowInput.toString();
        final String targetSchema = layout == ChineseKeyboardLayout.NINE_KEY ? SCHEMA_T9 : SCHEMA_PINYIN;
        final boolean needSchemaSwitch = !targetSchema.equals(activeSchema);
        activeSchema = targetSchema;
        final long seq = mutationSeq.incrementAndGet();
        actor.post(() -> {
            if (!isReady()) {
                return;
            }
            if (needSchemaSwitch) {
                RimeNativeBridge.selectSchema(targetSchema);
            }
            RimeNativeBridge.clear();
            for (int i = 0; i < replay.length(); i++) {
                RimeNativeBridge.feedKey(replay.charAt(i));
            }
            if (seq == mutationSeq.get()) {
                deliverAsyncSnapshot(seq, RimeNativeBridge.snapshot(), "");
            }
        });
    }

    @Override
    public String consumePendingCommit() {
        String commit = pendingCommit;
        pendingCommit = "";
        return commit;
    }

    @Override
    public boolean backspace() {
        if (!hasComposition()) {
            return false;
        }
        if (shadowInput.length() > 0) {
            shadowInput.deleteCharAt(shadowInput.length() - 1);
        }
        if (shadowInput.length() == 0) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
        }
        processKeyAsync(KEY_BACKSPACE);
        return true;
    }

    @Override
    public SelectionResult selectCandidate(String text) {
        if (!ensureAlive()) {
            reset();
            return new SelectionResult(text, false);
        }
        final long seq = mutationSeq.incrementAndGet();
        final boolean allowLearn = learningAllowed;
        RimeNativeBridge.Snapshot latest = actor.callSync(() -> {
            if (!isReady()) {
                return null;
            }
            RimeNativeBridge.Snapshot current = RimeNativeBridge.snapshot();
            int rawIndex = current.rawIndexFor(text);
            if (rawIndex < 0) {
                RimeNativeBridge.clear();
                return new RimeNativeBridge.Snapshot(
                        text == null ? "" : text,
                        "",
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList());
            }
            if (!allowLearn) {
                RimeNativeBridge.clear();
                return new RimeNativeBridge.Snapshot(
                        text == null ? "" : text,
                        "",
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList());
            }
            return RimeNativeBridge.selectCandidate(rawIndex);
        }, SYNC_COMMIT_TIMEOUT_MS, null);

        if (latest == null) {
            reset();
            return new SelectionResult(text, false);
        }
        applySyncSnapshot(seq, latest);
        if (!latest.commit.isEmpty()) {
            return new SelectionResult(latest.commit, !latest.preedit.isEmpty());
        }
        if (!latest.preedit.isEmpty()) {
            return new SelectionResult("", true);
        }
        return new SelectionResult(text, false);
    }

    @Override
    public SelectionResult selectBestCandidateOrRaw() {
        if (!ensureAlive()) {
            return new SelectionResult(commitRaw(), false);
        }
        final long seq = mutationSeq.incrementAndGet();
        final boolean allowLearn = learningAllowed;
        RimeNativeBridge.Snapshot latest = actor.callSync(() -> {
            if (!isReady()) {
                return null;
            }
            RimeNativeBridge.Snapshot current = RimeNativeBridge.snapshot();
            if (current.candidates.isEmpty()) {
                return RimeNativeBridge.commitComposition();
            }
            if (!allowLearn) {
                String top = current.candidates.get(0);
                RimeNativeBridge.clear();
                return new RimeNativeBridge.Snapshot(
                        top,
                        "",
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList(),
                        java.util.Collections.emptyList());
            }
            int rawIndex = current.rawIndexAt(0);
            return RimeNativeBridge.selectCandidate(rawIndex >= 0 ? rawIndex : 0);
        }, SYNC_COMMIT_TIMEOUT_MS, null);

        if (latest == null) {
            return new SelectionResult(commitRaw(), false);
        }
        applySyncSnapshot(seq, latest);
        if (!latest.commit.isEmpty()) {
            return new SelectionResult(latest.commit, !latest.preedit.isEmpty());
        }
        if (!latest.preedit.isEmpty()) {
            return new SelectionResult("", true);
        }
        return new SelectionResult(commitRaw(), false);
    }

    @Override
    public String commitRaw() {
        String fallback = preedit();
        shadowInput.setLength(0);
        pendingCommit = "";
        if (!ensureAlive()) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            return fallback;
        }
        final long seq = mutationSeq.incrementAndGet();
        RimeNativeBridge.Snapshot latest = actor.callSync(() -> {
            if (!isReady()) {
                return null;
            }
            RimeNativeBridge.Snapshot res = RimeNativeBridge.commitComposition();
            if (res.commit.isEmpty()) {
                RimeNativeBridge.clear();
            }
            return res;
        }, SYNC_COMMIT_TIMEOUT_MS, null);

        snapshot = RimeNativeBridge.Snapshot.EMPTY;
        if (latest != null && !latest.commit.isEmpty()) {
            return latest.commit;
        }
        return fallback;
    }

    private void applySyncSnapshot(long seq, RimeNativeBridge.Snapshot latest) {
        if (seq == mutationSeq.get()) {
            snapshot = latest;
            snapshotSeq = seq;
            pendingCommit = "";
            shadowInput.setLength(0);
            if (!latest.preedit.isEmpty()) {
                shadowInput.append(latest.preedit);
            }
        }
    }

    private void processKeyAsync(int keyCode) {
        if (!ensureAlive()) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            return;
        }
        final long seq = mutationSeq.incrementAndGet();
        actor.post(() -> {
            if (!isReady()) {
                return;
            }
            String commit = RimeNativeBridge.feedKey(keyCode);
            // Coalesce burst keystrokes: only build the 80-candidate JNI snapshot when
            // no newer keystroke is queued behind us, or when Rime produced a commit.
            if (!commit.isEmpty() || seq == mutationSeq.get()) {
                RimeNativeBridge.Snapshot updated = RimeNativeBridge.snapshot();
                deliverAsyncSnapshot(seq, updated, commit);
            }
        });
    }

    private void deliverAsyncSnapshot(long seq, RimeNativeBridge.Snapshot updated, String commit) {
        mainHandler.post(() -> {
            if (commit != null && !commit.isEmpty()) {
                pendingCommit = pendingCommit + commit;
            }
            if (seq != mutationSeq.get()) {
                // Superseded by a newer keystroke; still flush commit if Rime emitted one.
                if (commit != null && !commit.isEmpty() && updateListener != null) {
                    updateListener.onEngineSnapshotUpdated();
                }
                return;
            }
            snapshot = updated == null ? RimeNativeBridge.Snapshot.EMPTY : updated;
            snapshotSeq = seq;
            if (snapshot.preedit.isEmpty()) {
                shadowInput.setLength(0);
            }
            if (updateListener != null) {
                updateListener.onEngineSnapshotUpdated();
            }
        });
    }

    private static boolean installSharedAssets(AssetManager assets, File sharedDir) throws IOException {
        File versionFile = new File(sharedDir, ".openphone_version");
        if (versionFile.exists()) {
            String existing = readUtf8(versionFile);
            if (ASSET_VERSION.equals(existing.trim())) {
                return false;
            }
        }
        deleteRecursively(sharedDir);
        if (!sharedDir.mkdirs()) {
            throw new IOException("Cannot create Rime shared directory");
        }
        copyAssetDirectory(assets, "rime", sharedDir);
        writeUtf8(versionFile, ASSET_VERSION);
        return true;
    }

    private static void copyAssetDirectory(AssetManager assets, String assetPath, File targetDir)
            throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            copyAssetFile(assets, assetPath, targetDir);
            return;
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("Cannot create " + targetDir);
        }
        for (String child : children) {
            String childPath = assetPath + "/" + child;
            File childTarget = new File(targetDir, child);
            String[] grandChildren = assets.list(childPath);
            if (grandChildren != null && grandChildren.length > 0) {
                copyAssetDirectory(assets, childPath, childTarget);
            } else {
                copyAssetFile(assets, childPath, childTarget);
            }
        }
    }

    private static void copyAssetFile(AssetManager assets, String assetPath, File targetFile)
            throws IOException {
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create " + parent);
        }
        try (InputStream input = assets.open(assetPath);
             OutputStream output = new FileOutputStream(targetFile)) {
            copyStream(input, output);
        }
    }

    private static String readUtf8(File file) throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) file.length()];
            int offset = 0;
            while (offset < buffer.length) {
                int read = input.read(buffer, offset, buffer.length - offset);
                if (read == -1) {
                    break;
                }
                offset += read;
            }
            return new String(buffer, 0, offset, StandardCharsets.UTF_8);
        }
    }

    private static void writeUtf8(File file, String value) throws IOException {
        try (OutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copyStream(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
    }

    private static void deleteRecursively(File file) throws IOException {
        if (!file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete()) {
            throw new IOException("Cannot delete " + file);
        }
    }
}
