package com.freemaf.agent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Framework-managed pool of Qwen Chrome profiles (S2 chunk 1, step 2.1.3).
 * Pool key is the account nickname (D45); directory names are nickname-independent (D39).
 * State is JSON persisted on every mutation (R-E). No Config key is read or written.
 */
// DECISIONS D39 + D45 + D28 + D18 + D42 [j01] and D59 govern this pool:
//   D39 + D45: the framework creates the profile folders itself as profile-NN; the pool key is the
//   nickname read from the logged-in DOM; the user never creates folders manually.
//   D28: a newly added account is inserted as the NEXT pool entry and stays at that position.
//   D18 + D42: sequential rotation; the closure timestamp is persisted; the cooldown is 24 h from it;
//   the site-published reset time is never read (D42 supersedes D37).
//   D59 [j06:S2-CHUNK2-2.4.1-20261218_062325]: closedAtMs is written when EITHER instance counter
//   reaches 45; an adopted cooled-down account resets both its counters and its closedAtMs.
//   The state file is saved on every mutation (planner rule R-E of the S2 chunk-1 plan), never at exit only.
public final class QwenProfilePool {

    public record QwenAccount(String nickname, String dirName, int executorGenerations, int reviewerGenerations, long closedAtMs) {
        public QwenAccount {
            nickname = nickname == null ? "" : nickname;
            dirName = dirName == null ? "" : dirName;
        }
    }

    private static final int SCHEMA_VERSION = 2;
    private static final String DIR_PREFIX = "profile-";
    private static final String STATE_FILE_NAME = Path.of(AgentConstants.POOL_STATE_FILE).getFileName().toString();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path storeRoot;
    private final Path stateFile;
    private final List<QwenAccount> accounts = new ArrayList<>();
    private int currentIndex = 0;
    private int reviewerIndex = -1;

    public QwenProfilePool(Path storeRoot) {
        this.storeRoot = storeRoot.toAbsolutePath().normalize();
        this.stateFile = this.storeRoot.resolve(STATE_FILE_NAME);
    }

    public static QwenProfilePool production() {
        return new QwenProfilePool(Path.of(AgentConstants.PROFILE_STORE_DIR));
    }

    public synchronized void load() {
        accounts.clear();
        currentIndex = 0;
        reviewerIndex = -1;
        if (!Files.isRegularFile(stateFile)) return;
        try {
            JsonNode root = MAPPER.readTree(Files.readString(stateFile, StandardCharsets.UTF_8));
            int version = root.path("schemaVersion").asInt(0);
            if (version != SCHEMA_VERSION && version != 1) AppLogger.warn("QwenProfilePool.load: unexpected schemaVersion=" + version);
            for (JsonNode node : root.path("accounts")) {
                accounts.add(new QwenAccount(node.path("nickname").asText(""), node.path("dirName").asText(""),
                        node.path("executorGenerations").asInt(0), node.path("reviewerGenerations").asInt(0),
                        node.path("closedAtMs").asLong(0L)));
            }
            int idx = root.path("currentIndex").asInt(0);
            if (idx >= 0 && idx < accounts.size()) currentIndex = idx;
            int storedReviewer = root.path("reviewerIndex").asInt(-1);
            if (version == 1) storedReviewer = reviewerIndex(currentIndex, accounts.size());
            reviewerIndex = resolveReviewerIndex(currentIndex, storedReviewer);
        } catch (IOException e) {
            AppLogger.warn("QwenProfilePool.load failed: " + e.getMessage());
            accounts.clear();
            currentIndex = 0;
            reviewerIndex = -1;
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(storeRoot);
            ObjectNode root = MAPPER.createObjectNode();
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("currentIndex", currentIndex);
            root.put("reviewerIndex", reviewerIndex);
            ArrayNode arr = root.putArray("accounts");
            for (QwenAccount account : accounts) {
                ObjectNode node = arr.addObject();
                node.put("nickname", account.nickname());
                node.put("dirName", account.dirName());
                node.put("executorGenerations", account.executorGenerations());
                node.put("reviewerGenerations", account.reviewerGenerations());
                node.put("closedAtMs", account.closedAtMs());
            }
            String json = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
            Path tmp = storeRoot.resolve(STATE_FILE_NAME + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException atomic) {
                Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            AppLogger.warn("QwenProfilePool.save failed: " + e.getMessage());
        }
    }

    public synchronized List<QwenAccount> accounts() {
        return Collections.unmodifiableList(accounts);
    }

    public synchronized int currentIndex() {
        return currentIndex;
    }

    public synchronized int reviewerIndex() {
        return reviewerIndex;
    }

    /** Step 2.4.2: reviewer instance account, always distinct from the executor current account. */
    public synchronized QwenAccount reviewerAccount() {
        int idx = resolveReviewerIndex(currentIndex, reviewerIndex);
        if (idx < 0) return null;
        return accounts.get(idx);
    }

    public synchronized QwenAccount current() {
        if (currentIndex < 0 || currentIndex >= accounts.size()) return null;
        return accounts.get(currentIndex);
    }

    public synchronized QwenAccount nextAccount() {
        int idx = nextIndex(currentIndex, accounts.size());
        if (idx < 0) return null;
        return accounts.get(idx);
    }

    public synchronized boolean isEmpty() {
        return accounts.isEmpty();
    }

    public Path profileDir(QwenAccount account) {
        if (account == null) return null;
        return storeRoot.resolve(account.dirName());
    }

    public synchronized boolean insertAsNext(String nickname, String dirName) {
        String key = nickname == null ? "" : nickname.trim();
        if (key.isEmpty()) {
            AppLogger.warn("QwenProfilePool.insertAsNext: blank nickname rejected");
            return false;
        }
        if (indexOf(key) >= 0) {
            AppLogger.warn("QwenProfilePool.insertAsNext: nickname already in pool: " + key);
            return false;
        }
        accounts.add(insertIndex(currentIndex, accounts.size()), new QwenAccount(key, dirName, 0, 0, 0L));
        reviewerIndex = resolveReviewerIndex(currentIndex, reviewerIndex);
        save();
        return true;
    }

    public synchronized void advance() {
        if (accounts.isEmpty()) return;
        currentIndex = nextIndex(currentIndex, accounts.size());
        reviewerIndex = resolveReviewerIndex(currentIndex, reviewerIndex);
        save();
    }

    /**
     * Step 2.4.2: rotate the reviewer position without moving the executor account. Returns false
     * when no third account exists (R2-I), which is the cooldown-pause and add-account signal.
     */
    public synchronized boolean advanceReviewer() {
        int idx = nextReviewerIndex(currentIndex, reviewerIndex, accounts.size());
        if (idx < 0) return false;
        reviewerIndex = idx;
        save();
        return true;
    }

    public synchronized void setExecutorGenerations(String nickname, int value) {
        int idx = indexOf(nickname);
        if (idx < 0) return;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dirName(), value, a.reviewerGenerations(), a.closedAtMs()));
        save();
    }

    public synchronized void setReviewerGenerations(String nickname, int value) {
        int idx = indexOf(nickname);
        if (idx < 0) return;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dirName(), a.executorGenerations(), value, a.closedAtMs()));
        save();
    }

    public synchronized void setClosedAt(String nickname, long closedAtMs) {
        int idx = indexOf(nickname);
        if (idx < 0) return;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dirName(), a.executorGenerations(), a.reviewerGenerations(), closedAtMs));
        save();
    }

    public Path createEmptyProfileDir() throws IOException {
        Files.createDirectories(storeRoot);
        List<String> existing = new ArrayList<>();
        for (QwenAccount account : accounts()) existing.add(account.dirName());
        try (var stream = Files.newDirectoryStream(storeRoot)) {
            for (Path path : stream) {
                if (Files.isDirectory(path)) existing.add(path.getFileName().toString());
            }
        }
        Path dir = storeRoot.resolve(nextDirName(existing));
        Files.createDirectories(dir);
        return dir;
    }

    /**
     * R1 (step 2.3R.2): reconcile the provisional dirName key with the real Qwen nickname once the
     * production launch confirmed the login. Renames the key in place and preserves dirName, both
     * counters, closedAtMs and currentIndex. A blank nickname is a no-op; a nickname already owned
     * by a DIFFERENT dirName is rejected with WARN and the provisional key stays.
     */
    public synchronized boolean reconcileIdentity(String dirName, String nickname) {
        if (dirName == null || dirName.isEmpty()) return false;
        String key = nickname == null ? "" : nickname.trim();
        if (key.isEmpty()) return false;
        int idx = -1;
        for (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dirName().equals(dirName)) { idx = ii; break; }
        }
        if (idx < 0) return false;
        QwenAccount account = accounts.get(idx);
        if (account.nickname().equals(key)) return true;
        for (int ii = 0; ii < accounts.size(); ii++) {
            if (ii != idx && accounts.get(ii).nickname().equals(key)) {
                AppLogger.warn("QwenProfilePool.reconcileIdentity: nickname owned by another profile: " + key);
                return false;
            }
        }
        accounts.set(idx, new QwenAccount(key, account.dirName(), account.executorGenerations(),
                account.reviewerGenerations(), account.closedAtMs()));
        save();
        AppLogger.info("QwenProfilePool.reconcileIdentity: " + dirName + " identity " + account.nickname()
                + " becomes " + key);
        return true;
    }

    /**
     * Step 2.3R10.2: promote the account identified by dirName to the executor CURRENT position.
     * Used by the one-new-profile recovery after AddProfileFlow inserts the fresh account as next.
     * The reviewer keeps its own account: nextAccount() still resolves to a different entry.
     */
    public synchronized boolean makeCurrent(String dirName) {
        if (dirName == null || dirName.isEmpty()) return false;
        for (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dirName().equals(dirName)) {
                currentIndex = ii;
                reviewerIndex = resolveReviewerIndex(currentIndex, reviewerIndex);
                save();
                AppLogger.info("QwenProfilePool.makeCurrent: " + dirName + " is now the executor current account");
                return true;
            }
        }
        AppLogger.warn("QwenProfilePool.makeCurrent: unknown dirName " + dirName);
        return false;
    }

    // DECISION D72 [j13:S6-6.3.2-R2-APPROVAL] - the add-account recovery was executor-only, so a pause
    //   caused by REVIEWER exhaustion installed the fresh account as executor and left the reviewer slot
    //   on the exhausted account; the next reviewer send re-fired the D68 gate forever (C-run 2026-12-20).
    //   This moves ONLY the reviewer slot. Supersedes the S6 no-Java-edit wording (user approval).
    /** D72: make the named account the REVIEWER account; the executor slot stays untouched. */
    public synchronized boolean makeReviewerCurrent(String dirName) {
        if (dirName == null || dirName.isEmpty()) return false;
        for (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dirName().equals(dirName)) {
                if (ii == currentIndex) {
                    AppLogger.warn("QwenProfilePool.makeReviewerCurrent: " + dirName + " is the executor account");
                    return false;
                }
                reviewerIndex = ii;
                save();
                AppLogger.info("QwenProfilePool.makeReviewerCurrent: " + dirName + " is now the reviewer account");
                return true;
            }
        }
        AppLogger.warn("QwenProfilePool.makeReviewerCurrent: unknown dirName " + dirName);
        return false;
    }

    private int indexOf(String nickname) {
        if (nickname == null) return -1;
        for (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).nickname().equals(nickname)) return ii;
        }
        return -1;
    }

    private int resolveReviewerIndex(int executorIndex, int preferred) {
        int size = accounts.size();
        if (size < 2) return -1;
        if (preferred >= 0 && preferred < size && preferred != executorIndex) return preferred;
        int candidate = nextReviewerIndex(executorIndex, preferred, size);
        if (candidate >= 0) return candidate;
        for (int ii = 0; ii < size; ii++) {
            if (ii != executorIndex) return ii;
        }
        return -1;
    }

    static int nextIndex(int current, int size) {
        if (size <= 0) return -1;
        int base = current;
        if (base < 0) base = 0;
        return (base + 1) % size;
    }

    static int insertIndex(int current, int size) {
        if (size <= 0) return 0;
        int base = current;
        if (base < 0) base = -1;
        int idx = base + 1;
        if (idx > size) idx = size;
        return idx;
    }

    static String nextDirName(List<String> existingDirNames) {
        int max = 0;
        if (existingDirNames != null) {
            for (String name : existingDirNames) {
                if (name == null || !name.startsWith(DIR_PREFIX)) continue;
                int value = 0;
                try {
                    value = Integer.parseInt(name.substring(DIR_PREFIX.length()));
                } catch (NumberFormatException e) {
                    continue;
                }
                if (value > max) max = value;
            }
        }
        return String.format("%s%02d", DIR_PREFIX, max + 1);
    }

    static boolean canStartPipeline(int accountCount) {
        return accountCount >= 2;
    }

    static int reviewerIndex(int current, int size) {
        if (size < 2) return -1;
        return nextIndex(current, size);
    }

    /** Step 2.4.2: next reviewer position skipping the executor index; -1 below three accounts. */
    static int nextReviewerIndex(int executorIndex, int reviewerIndex, int size) {
        if (size < 3) return -1;
        int base = reviewerIndex;
        if (base < 0 || base >= size) base = executorIndex;
        for (int step = 1; step <= size; step++) {
            int candidate = (base + step) % size;
            if (candidate != executorIndex) return candidate;
        }
        return -1;
    }

    public record PurgeResult(int dirsDeleted, int dirsFailed, boolean stateFileDeleted, java.util.List<String> failures) {
        public PurgeResult {
            failures = failures == null ? java.util.List.of() : java.util.Collections.unmodifiableList(failures);
        }
    }

    /**
     * S8 Feature 2: deletes every framework-owned profile directory and the pool state file,
     * then clears the in-memory pool. NEVER calls save() to avoid resurrection.
     * DECISION close-before-delete escalation R4/R6 [j15:S7-7.11-CLOSURE-20261222_044315].
     */
    public synchronized PurgeResult purgeAll() {
        java.util.List<String> failures = new java.util.ArrayList<>();
        int dirsDeleted = 0;
        int dirsFailed = 0;
        boolean stateFileDeleted = false;

        accounts.clear();
        currentIndex = 0;
        reviewerIndex = -1;

        if (!Files.exists(storeRoot)) {
            AppLogger.info("QwenProfilePool.purgeAll: storeRoot absent, memory cleared");
            return new PurgeResult(0, 0, false, failures);
        }

        try (var stream = Files.newDirectoryStream(storeRoot)) {
            for (Path path : stream) {
                if (Files.isDirectory(path) && path.getFileName().toString().startsWith(DIR_PREFIX)) {
                    try {
                        deleteRecursively(path);
                        dirsDeleted++;
                        AppLogger.info("QwenProfilePool.purgeAll: deleted " + path.getFileName());
                    } catch (IOException e) {
                        dirsFailed++;
                        String msg = "delete failed " + path.getFileName() + ": " + e.getMessage();
                        failures.add(msg);
                        AppLogger.warn("QwenProfilePool.purgeAll: " + msg);
                    }
                }
            }
        } catch (IOException e) {
            String msg = "scan failed: " + e.getMessage();
            failures.add(msg);
            AppLogger.warn("QwenProfilePool.purgeAll: " + msg);
        }

        try {
            if (Files.deleteIfExists(stateFile)) stateFileDeleted = true;
            Files.deleteIfExists(storeRoot.resolve(STATE_FILE_NAME + ".tmp"));
        } catch (IOException e) {
            String msg = "state file delete failed: " + e.getMessage();
            failures.add(msg);
            AppLogger.warn("QwenProfilePool.purgeAll: " + msg);
        }

        AppLogger.info("QwenProfilePool.purgeAll: dirsDeleted=" + dirsDeleted + " dirsFailed=" + dirsFailed + " stateFileDeleted=" + stateFileDeleted);
        return new PurgeResult(dirsDeleted, dirsFailed, stateFileDeleted, failures);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            stream.sorted(java.util.Comparator.reverseOrder())
                  .forEach(p -> {
                      try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                  });
        }
    }
}

