package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

final class RimeChineseInputEngine implements ChineseInputEngine {
    private static final String ASSET_VERSION = "rime-assets-2026-12-09.1-t9-abbrev";
    private static final String SCHEMA_PINYIN = "openphone_pinyin";
    private static final String SCHEMA_T9 = "openphone_t9";
    private static final int KEY_BACKSPACE = 0xff08;
    private static final int KEY_APOSTROPHE = '\'';

    private static volatile int engineEpoch = 0;

    private RimeNativeBridge.Snapshot snapshot = RimeNativeBridge.Snapshot.EMPTY;
    private ChineseKeyboardLayout layout = ChineseKeyboardLayout.NINE_KEY;
    private String activeSchema = "";
    private String pendingCommit = "";
    private boolean learningAllowed = true;
    private final int createdEpoch;
    private final File sharedDir;
    private final File userDir;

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

    static boolean clearUserData(Context context) {
        if (context == null) {
            return false;
        }
        engineEpoch++;
        if (RimeNativeBridge.isLibraryLoaded()) {
            RimeNativeBridge.finalizeEngine();
        }
        File baseDir = new File(context.getApplicationContext().getFilesDir(), "rime");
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
            // Drop cached compiled binaries so updated schemas/dicts are redeployed cleanly.
            deleteRecursively(new File(userDir, "build"));
        }
        if (!userDir.exists() && !userDir.mkdirs()) {
            throw new IOException("Cannot create Rime user directory");
        }
        if (!RimeNativeBridge.initialize(sharedDir, userDir)) {
            throw new IOException("Cannot initialize librime");
        }
        setLayout(layout);
    }

    @Override
    public boolean isReady() {
        return createdEpoch == engineEpoch
                && RimeNativeBridge.isLibraryLoaded()
                && RimeNativeBridge.isInitialized();
    }

    private boolean ensureAlive() {
        // Never synchronously initialize librime on the UI thread (full dictionary
        // deployment can take many seconds and trigger ANR). If the engine was torn
        // down (e.g. Clear Local Data), KeyboardImeService detects !isReady() and
        // reloads asynchronously on the background executor.
        return isReady();
    }

    @Override
    public void setLayout(ChineseKeyboardLayout layout) {
        this.layout = layout == null ? ChineseKeyboardLayout.NINE_KEY : layout;
        if (!ensureAlive()) {
            return;
        }
        String targetSchema = this.layout == ChineseKeyboardLayout.NINE_KEY ? SCHEMA_T9 : SCHEMA_PINYIN;
        if (!targetSchema.equals(activeSchema)) {
            snapshot = RimeNativeBridge.selectSchema(targetSchema);
            pendingCommit = snapshot.commit;
            activeSchema = targetSchema;
        }
    }

    @Override
    public void setLearningAllowed(boolean allowed) {
        learningAllowed = allowed;
    }

    @Override
    public void reset() {
        if (!ensureAlive()) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            pendingCommit = "";
            return;
        }
        snapshot = RimeNativeBridge.clear();
        pendingCommit = "";
    }

    @Override
    public boolean hasComposition() {
        return !snapshot.preedit.isEmpty();
    }

    @Override
    public String preedit() {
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
        processKey(letter.toLowerCase(Locale.US).charAt(0));
    }

    @Override
    public void appendNineKeyDigit(String digit) {
        if (digit == null || digit.length() != 1) {
            return;
        }
        char c = digit.charAt(0);
        if (c >= '0' && c <= '9') {
            processKey(c);
        }
    }

    @Override
    public void appendSeparator() {
        processKey(KEY_APOSTROPHE);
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
        processKey(KEY_BACKSPACE);
        return true;
    }

    @Override
    public SelectionResult selectCandidate(String text) {
        if (!ensureAlive()) {
            reset();
            return new SelectionResult(text, false);
        }
        int rawIndex = snapshot.rawIndexFor(text);
        if (rawIndex >= 0) {
            if (!learningAllowed) {
                reset();
                return new SelectionResult(text, false);
            }
            snapshot = RimeNativeBridge.selectCandidate(rawIndex);
            String commit = snapshot.commit;
            pendingCommit = "";
            if (!commit.isEmpty()) {
                return new SelectionResult(commit, !snapshot.preedit.isEmpty());
            }
            if (!snapshot.preedit.isEmpty()) {
                // Partial candidate selection: Rime confirmed the leading segment
                // and still holds the remaining syllables in its composition.
                return new SelectionResult("", true);
            }
            return new SelectionResult(text, false);
        }
        // Candidate originated outside Rime (e.g. custom phrase or abbreviation table):
        // clear Rime composition cleanly so no stale tokens leak into the next word.
        reset();
        return new SelectionResult(text, false);
    }

    @Override
    public SelectionResult selectBestCandidateOrRaw() {
        if (!ensureAlive()) {
            return new SelectionResult(commitRaw(), false);
        }
        if (!snapshot.candidates.isEmpty()) {
            if (!learningAllowed) {
                String text = snapshot.candidates.get(0);
                reset();
                return new SelectionResult(text, false);
            }
            int rawIndex = snapshot.rawIndexAt(0);
            snapshot = RimeNativeBridge.selectCandidate(rawIndex >= 0 ? rawIndex : 0);
            String commit = snapshot.commit;
            pendingCommit = "";
            if (!commit.isEmpty()) {
                return new SelectionResult(commit, !snapshot.preedit.isEmpty());
            }
            if (!snapshot.preedit.isEmpty()) {
                return new SelectionResult("", true);
            }
            return new SelectionResult(commitRaw(), false);
        }
        return new SelectionResult(commitRaw(), false);
    }

    @Override
    public String commitRaw() {
        if (!ensureAlive()) {
            String fallback = snapshot.preedit;
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            pendingCommit = "";
            return fallback;
        }
        String fallback = snapshot.preedit;
        snapshot = RimeNativeBridge.commitComposition();
        String commit = snapshot.commit;
        pendingCommit = "";
        if (!commit.isEmpty()) {
            return commit;
        }
        reset();
        return fallback;
    }

    private void processKey(int keyCode) {
        if (!ensureAlive()) {
            snapshot = RimeNativeBridge.Snapshot.EMPTY;
            return;
        }
        snapshot = RimeNativeBridge.processKey(keyCode);
        if (!snapshot.commit.isEmpty()) {
            pendingCommit = pendingCommit + snapshot.commit;
        }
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
