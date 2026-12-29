package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import pl.sca.fix.core.port.FileSystemPort;

/**
 * Owns reversible edits made to source POM files during planning.
 * The first source state is kept in {@code .scafix-backup}; a per-attempt
 * snapshot is kept in {@code .scafix-tmp}.
 */
public final class PlanningSourceTransaction {
    public static final String BACKUP_SUFFIX = ".scafix-backup";
    public static final String TEMP_SUFFIX = ".scafix-tmp";

    private final FileSystemPort files;
    private final Set<Path> touched = new LinkedHashSet<>();
    private final Map<Path, String> originalHashes = new LinkedHashMap<>();
    private final Map<Path, String> expectedHashes = new LinkedHashMap<>();
    private State state = State.OPEN;

    public enum State { OPEN, ROLLED_BACK, COMMITTED, FAILED }

    public PlanningSourceTransaction(FileSystemPort files) {
        this.files = Objects.requireNonNull(files, "files must not be null");
    }

    /** Saves the initial source state exactly once. */
    public void begin(Path source) {
        ensureOpen();
        Path pom = normalize(source);
        Path backup = backup(pom);
        if (!originalHashes.containsKey(pom)) {
            String hash = files.sha256(pom);
            if (!files.exists(backup)) files.writeBytes(backup, files.readBytes(pom));
            originalHashes.put(pom, hash);
            expectedHashes.put(pom, hash);
        }
        touched.add(pom);
    }

    /** Records the hash written by the transaction after a successful edit. */
    public void markWritten(Path source) {
        ensureOpen();
        Path pom = normalize(source);
        if (!originalHashes.containsKey(pom)) begin(pom);
        expectedHashes.put(pom, files.sha256(pom));
    }

    /** Saves the current state before one validation attempt. */
    public void snapshot(Path source) {
        Path pom = normalize(source);
        begin(pom);
        files.writeBytes(temp(pom), files.readBytes(pom));
    }

    /** Keeps the accepted source edit and removes the attempt snapshot. */
    public void accept(Path source) {
        Path pom = normalize(source);
        files.deleteIfExists(temp(pom));
        expectedHashes.put(pom, files.sha256(pom));
    }

    /** Restores the source state from the current attempt snapshot. */
    public void reject(Path source) {
        Path pom = normalize(source);
        Path attempt = temp(pom);
        if (files.exists(attempt)) files.writeBytes(pom, files.readBytes(attempt));
        files.deleteIfExists(attempt);
        expectedHashes.put(pom, files.sha256(pom));
    }

    /** Restores the initial state but keeps backups for the caller to finish. */
    public void rollbackToInitial() {
        ensureOpen();
        ArrayList<Path> rollbackOrder = new ArrayList<>(touched);
        Collections.reverse(rollbackOrder);
        for (Path pom : rollbackOrder) {
            verifyUnchangedSinceLastWrite(pom);
            Path backup = backup(pom);
            if (files.exists(backup)) files.writeBytes(pom, files.readBytes(backup));
            files.deleteIfExists(temp(pom));
            expectedHashes.put(pom, originalHashes.get(pom));
        }
    }

    /** Finalizes a successful apply and removes all transaction artifacts. */
    public void commit() {
        ensureOpen();
        for (Path pom : touched) {
            files.deleteIfExists(temp(pom));
            files.deleteIfExists(backup(pom));
        }
        touched.clear();
        originalHashes.clear();
        expectedHashes.clear();
        state = State.COMMITTED;
    }

    /** Restores all initial files and removes all transaction artifacts. */
    public void rollback() {
        rollbackToInitial();
        for (Path pom : touched) files.deleteIfExists(backup(pom));
        touched.clear();
        originalHashes.clear();
        expectedHashes.clear();
        state = State.ROLLED_BACK;
    }

    public Set<Path> touched() { return Set.copyOf(touched); }

    /** Returns sources whose current content differs from the transaction baseline. */
    public Set<Path> changedSources() {
        Set<Path> changed = new LinkedHashSet<>();
        for (Map.Entry<Path, String> entry : originalHashes.entrySet()) {
            Path source = entry.getKey();
            if (files.exists(source) && !entry.getValue().equals(files.sha256(source))) changed.add(source);
        }
        return Set.copyOf(changed);
    }
    /** Returns the hash captured before the first transaction edit. */
    public String originalHash(Path source) {
        return originalHashes.get(normalize(source));
    }

    /** Returns the hash expected for the current cumulative transaction state. */
    public String expectedHash(Path source) {
        return expectedHashes.get(normalize(source));
    }
    public State state() { return state; }
    public void fail() { state = State.FAILED; }

    public static Path backup(Path source) { return normalize(source).resolveSibling(source.getFileName() + BACKUP_SUFFIX); }
    public static Path temp(Path source) { return normalize(source).resolveSibling(source.getFileName() + TEMP_SUFFIX); }

    private void verifyUnchangedSinceLastWrite(Path pom) {
        String expected = expectedHashes.get(pom);
        if (expected != null && !expected.equals(files.sha256(pom))) {
            state = State.FAILED;
            throw new IllegalStateException("Source changed outside transaction: " + pom);
        }
    }

    private void ensureOpen() {
        if (state != State.OPEN) throw new IllegalStateException("Transaction is not open: " + state);
    }

    private static Path normalize(Path path) { return path.toAbsolutePath().normalize(); }
}
