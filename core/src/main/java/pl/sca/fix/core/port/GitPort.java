package pl.sca.fix.core.port;

import java.nio.file.Path;
import java.util.List;

/** Git operations required by repository analysis and publication workflows.
 * Invalid repositories and failed Git commands are reported as {@link PortException}. */
public interface GitPort {
    GitStatus status(Path repository);

    default String currentCommitSha(Path repository) {
        return status(repository).commitSha();
    }

    List<Path> trackedFiles(Path repository);

    void add(Path repository, List<Path> paths);

    GitBranch createBranch(Path repository, String branchName);

    GitBranch checkoutBranch(Path repository, String branchName);

    void deleteBranch(Path repository, String branchName);

    String commit(Path repository, String message);

    void push(Path repository, String branchName);

    /** Pushes a branch using the requested safety mode. */
    default void push(Path repository, String branchName, GitPushMode mode) {
        if (mode != GitPushMode.NO_FORCE) {
            throw new PortException(PortException.Kind.INVALID_INPUT,
                    "This Git adapter does not support forced push mode");
        }
        push(repository, branchName);
    }

    /** Returns whether a local branch exists. */
    default boolean localBranchExists(Path repository, String branchName) {
        return false;
    }

    /** Restores tracked files to a commit. */
    default void resetHard(Path repository, String commitSha) {
        throw new PortException(PortException.Kind.INVALID_INPUT,
                "This Git adapter does not support reset");
    }
}
