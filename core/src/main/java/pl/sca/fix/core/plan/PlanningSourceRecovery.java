package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.port.FileSystemPort;

/** Detects unfinished source transactions and restores them on explicit request. */
public final class PlanningSourceRecovery {
    private final FileSystemPort files;

    public PlanningSourceRecovery(FileSystemPort files) {
        this.files = Objects.requireNonNull(files, "files must not be null");
    }

    public RecoveryState inspect(Path repository) {
        List<Path> backups = new ArrayList<>();
        List<Path> temporary = new ArrayList<>();
        Path root = repository.toAbsolutePath().normalize();
        Path gitDirectory = root.resolve(".git");
        for (Path file : files.listFiles(root)) {
            if (file.toAbsolutePath().normalize().startsWith(gitDirectory)) continue;
            String name = file.getFileName().toString();
            if (name.endsWith(PlanningSourceTransaction.BACKUP_SUFFIX)) backups.add(file);
            if (name.endsWith(PlanningSourceTransaction.TEMP_SUFFIX)) temporary.add(file);
        }
        return new RecoveryState(List.copyOf(backups), List.copyOf(temporary));
    }

    /** Restores every source file represented by a backup and removes the backup. */
    public RecoveryState repair(Path repository) {
        RecoveryState state = inspect(repository);
        for (Path backup : state.backups()) {
            Path source = backup.resolveSibling(backup.getFileName().toString()
                    .substring(0, backup.getFileName().toString().length()
                            - PlanningSourceTransaction.BACKUP_SUFFIX.length()));
            files.writeBytes(source, files.readBytes(backup));
            files.deleteIfExists(backup);
        }
        return state;
    }

    public record RecoveryState(List<Path> backups, List<Path> temporary) {
        public boolean unstable() { return !backups.isEmpty() || !temporary.isEmpty(); }
    }
}
