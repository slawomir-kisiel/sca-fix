package pl.sca.fix.core.dotnet.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import pl.sca.fix.core.dotnet.nuget.NuGetVersionResult;
import pl.sca.fix.core.report.UpdateLevel;

/** Selects the highest compatible NuGet SemVer candidate without network access. */
public final class NuGetVersionRecommendationService {
    public NuGetVersionRecommendation recommend(String current, List<NuGetVersionResult.Version> candidates,
                                                UpdateLevel level, String targetFramework) {
        UpdateLevel effective = level == null ? UpdateLevel.MINOR : level;
        SemVer currentVersion = SemVer.parse(current);
        List<NuGetVersionRecommendation.RejectedVersion> rejected = new ArrayList<>();
        List<SemVer> accepted = new ArrayList<>();
        for (NuGetVersionResult.Version candidate : candidates == null ? List.<NuGetVersionResult.Version>of() : candidates) {
            SemVer parsed;
            try { parsed = SemVer.parse(candidate.value()); }
            catch (IllegalArgumentException exception) { rejected.add(new NuGetVersionRecommendation.RejectedVersion(candidate.value(), "INVALID_VERSION")); continue; }
            if (parsed.prerelease() && !currentVersion.prerelease()) { rejected.add(new NuGetVersionRecommendation.RejectedVersion(candidate.value(), "PRERELEASE_NOT_ALLOWED")); continue; }
            if (parsed.compareTo(currentVersion) <= 0) { rejected.add(new NuGetVersionRecommendation.RejectedVersion(candidate.value(), "NOT_NEWER_THAN_CURRENT")); continue; }
            if (!allowed(currentVersion, parsed, effective)) { rejected.add(new NuGetVersionRecommendation.RejectedVersion(candidate.value(), effective + "_CHANGE_NOT_ALLOWED")); continue; }
            accepted.add(parsed);
        }
        accepted.sort(Comparator.naturalOrder());
        return new NuGetVersionRecommendation(current, accepted.isEmpty() ? null : accepted.get(accepted.size() - 1).original(),
                effective, targetFramework, rejected);
    }

    private static boolean allowed(SemVer current, SemVer candidate, UpdateLevel level) {
        return switch (level) {
            case MAJOR -> true;
            case MINOR -> current.major() == candidate.major();
            case PATCH -> current.major() == candidate.major() && current.minor() == candidate.minor();
        };
    }

    record SemVer(int major, int minor, int patch, int revision, String qualifier, String original) implements Comparable<SemVer> {
        static SemVer parse(String value) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException("version is blank");
            String[] parts = value.split("-", 2);
            String[] numbers = parts[0].split("\\.");
            if (numbers.length < 2 || numbers.length > 4) throw new IllegalArgumentException("invalid NuGet version: " + value);
            int[] parsed = new int[4];
            for (int i = 0; i < numbers.length; i++) parsed[i] = Integer.parseInt(numbers[i]);
            return new SemVer(parsed[0], parsed[1], parsed.length > 2 ? parsed[2] : 0, parsed.length > 3 ? parsed[3] : 0,
                    parts.length == 2 ? parts[1] : "", value);
        }
        boolean prerelease() { return !qualifier.isBlank(); }
        @Override public int compareTo(SemVer other) {
            int result = Comparator.comparingInt(SemVer::major).thenComparingInt(SemVer::minor)
                    .thenComparingInt(SemVer::patch).thenComparingInt(SemVer::revision).compare(this, other);
            if (result != 0) return result;
            if (qualifier.isBlank() && !other.qualifier.isBlank()) return 1;
            if (!qualifier.isBlank() && other.qualifier.isBlank()) return -1;
            return qualifier.compareTo(other.qualifier);
        }
    }
}
