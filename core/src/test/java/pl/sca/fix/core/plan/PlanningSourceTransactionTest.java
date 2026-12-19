package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.NioFileSystemAdapter;

class PlanningSourceTransactionTest {
    @TempDir Path directory;

    @Test
    void acceptsChangesAndRemovesAttemptSnapshotButKeepsBackupUntilCommit() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, "original", StandardCharsets.UTF_8);
        PlanningSourceTransaction transaction = new PlanningSourceTransaction(new NioFileSystemAdapter());

        transaction.snapshot(pom);
        Files.writeString(pom, "accepted", StandardCharsets.UTF_8);
        transaction.accept(pom);

        assertEquals("accepted", Files.readString(pom));
        assertTrue(Files.exists(PlanningSourceTransaction.backup(pom)));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
        transaction.rollback();
        assertEquals("original", Files.readString(pom));
        assertFalse(Files.exists(PlanningSourceTransaction.backup(pom)));
    }

    @Test
    void rejectsAttemptWithoutDiscardingEarlierAcceptedState() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, "original", StandardCharsets.UTF_8);
        PlanningSourceTransaction transaction = new PlanningSourceTransaction(new NioFileSystemAdapter());

        transaction.snapshot(pom);
        Files.writeString(pom, "accepted", StandardCharsets.UTF_8);
        transaction.accept(pom);
        transaction.snapshot(pom);
        Files.writeString(pom, "rejected", StandardCharsets.UTF_8);
        transaction.reject(pom);

        assertEquals("accepted", Files.readString(pom));
        transaction.commit();
        assertFalse(Files.exists(PlanningSourceTransaction.backup(pom)));
    }

    @Test
    void repairsLeftoverBackupsAndKeepsTemporaryFilesVisible() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, "changed", StandardCharsets.UTF_8);
        Files.writeString(PlanningSourceTransaction.backup(pom), "original", StandardCharsets.UTF_8);
        Files.writeString(PlanningSourceTransaction.temp(pom), "attempt", StandardCharsets.UTF_8);
        PlanningSourceRecovery recovery = new PlanningSourceRecovery(new NioFileSystemAdapter());

        PlanningSourceRecovery.RecoveryState state = recovery.repair(directory);

        assertEquals("original", Files.readString(pom));
        assertFalse(Files.exists(PlanningSourceTransaction.backup(pom)));
        assertTrue(Files.exists(PlanningSourceTransaction.temp(pom)));
        assertEquals(1, state.backups().size());
        assertEquals(1, state.temporary().size());
    }

    @Test
    void detectsChangesMadeOutsideTheTransactionBeforeRollback() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, "original", StandardCharsets.UTF_8);
        PlanningSourceTransaction transaction = new PlanningSourceTransaction(new NioFileSystemAdapter());

        transaction.snapshot(pom);
        Files.writeString(pom, "transaction-change", StandardCharsets.UTF_8);
        transaction.accept(pom);
        Files.writeString(pom, "external-change", StandardCharsets.UTF_8);

        assertThrows(IllegalStateException.class, transaction::rollback);
        assertEquals(PlanningSourceTransaction.State.FAILED, transaction.state());
        assertEquals("external-change", Files.readString(pom));
        assertTrue(Files.exists(PlanningSourceTransaction.backup(pom)));
    }

    @Test
    void recordsTerminalStateAfterCommit() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, "original", StandardCharsets.UTF_8);
        PlanningSourceTransaction transaction = new PlanningSourceTransaction(new NioFileSystemAdapter());

        transaction.snapshot(pom);
        Files.writeString(pom, "accepted", StandardCharsets.UTF_8);
        transaction.accept(pom);
        transaction.commit();

        assertEquals(PlanningSourceTransaction.State.COMMITTED, transaction.state());
        assertTrue(transaction.touched().isEmpty());
        assertFalse(Files.exists(PlanningSourceTransaction.backup(pom)));
    }
}
