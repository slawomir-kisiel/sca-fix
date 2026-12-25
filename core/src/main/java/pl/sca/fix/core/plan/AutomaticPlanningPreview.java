package pl.sca.fix.core.plan;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.MavenProcessAdapter;
import pl.sca.fix.core.maven.MavenToolConfiguration;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.SystemProcessRunner;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.report.CanonicalReportJsonCodec;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationJsonCodec;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.FileSystemPort;

/** Manual preview of automatic plan preparation from persisted core artifacts. */
public final class AutomaticPlanningPreview {
    private AutomaticPlanningPreview() { }

    public static void main(String[] args) {
        try { System.out.print(run(args)); }
        catch (Exception exception) {
            System.err.println("Automatic planning preview failed: " + exception.getMessage());
            if (hasFlag(args, "verbose")) exception.printStackTrace(System.err);
            System.exit(1);
        }
    }

    static String run(String[] args) throws Exception {
        Map<String, String> options = options(args);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Path repository = Path.of(options.get("repository")).toAbsolutePath().normalize();
        CorrelationResult correlation = new CorrelationJsonCodec().read(Files.readAllBytes(Path.of(options.get("correlation"))));
        CanonicalScanReport report = options.containsKey("report")
                ? new CanonicalReportJsonCodec().read(Files.readAllBytes(Path.of(options.get("report")))) : null;
        List<PlanningProject> projects = mapper.readValue(Files.readAllBytes(Path.of(options.get("effective-poms"))),
                new TypeReference<>() { });
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = loadVersions(mapper,
                Path.of(options.get("versions")));
        FileSystemPort files = new NioFileSystemAdapter();
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        MavenPort maven = new MavenProcessAdapter(new SystemProcessRunner(hasFlag(args, "verbose")), files,
                MavenToolConfiguration.defaults(windows));
        UpdateLevel updateLevel = UpdateLevel.parse(options.getOrDefault("update-level", "MINOR"));
        UpdateLevel cveLevel = UpdateLevel.parse(options.getOrDefault("cve-override-update-level", "PATCH"));
        PipelineVersionPolicy versionPolicy = new PipelineVersionPolicy(updateLevel,
                CustomUpdateLevelRules.empty(), patterns(options.get("version-pattern")), RejectPatternRules.empty(),
                cveLevel, CustomUpdateLevelRules.empty(), patterns(options.get("cve-override-version-pattern")),
                RejectPatternRules.empty(), new pl.sca.fix.core.maven.VersionRecommendationService());
        TransactionalPlanningService planner = new TransactionalPlanningService(
                TransactionalPlanningService.Dependencies.defaults(files, maven));
        TransactionalPlanningService.Result planned = planner.plan(new TransactionalPlanningService.Request(
                report, correlation, projects, List.of(), PlanningVersionCatalog.complete(versions), repository,
                repository.resolve("target/scafix/poms"), versionPolicy, options.get("commit-sha"),
                ParentPropertyOverrideStrategy.valueOf(options
                        .getOrDefault("parent-property-override-strategy", "DEEPEST_PARENT").toUpperCase()), false));
        PlanDocument plan = new PlanDocument(1, "preview", java.time.Instant.now(),
                new PlanRepository(repository.toString(), options.get("commit-sha")), updateLevel,
                planned.items(), planned.warnings(), planned.errors());
        AutomaticPlanningResult result = new AutomaticPlanningResult(plan,
                new PlanningSummary(report == null ? 0 : report.cves().size(),
                        report == null ? 0 : report.vulnerableLibraries().size(),
                        correlation == null ? 0 : correlation.entries().stream()
                                .mapToInt(item -> item.occurrences().size()).sum(),
                        planned.items().size(), 0, planned.warnings()));
        Path output = Path.of(options.getOrDefault("output", "plan.json")).toAbsolutePath().normalize();
        Files.createDirectories(output.getParent());
        Files.write(output, new PlanDocumentJsonCodec().write(result.plan()));
        StringBuilder text = new StringBuilder();
        text.append("findings: ").append(result.summary().findings()).append('\n');
        text.append("libraryGroups: ").append(result.summary().libraryGroups()).append('\n');
        text.append("occurrences: ").append(result.summary().occurrences()).append('\n');
        text.append("plannedItems: ").append(result.summary().plannedItems()).append('\n');
        text.append("skippedItems: ").append(result.summary().skippedItems()).append('\n');
        text.append("reasons: ").append(result.summary().reasons()).append('\n');
        text.append("output: ").append(output).append('\n');
        return text.toString();
    }

    private static Map<String, List<VersionCacheDocument.VersionEntry>> loadVersions(ObjectMapper mapper, Path path) throws Exception {
        Map<String, List<VersionCacheDocument.VersionEntry>> result = new LinkedHashMap<>();
        List<Path> files = Files.isDirectory(path) ? Files.walk(path).filter(item -> item.getFileName().toString().equals("versions.json")).sorted().toList() : List.of(path);
        for (Path file : files) {
            VersionCacheDocument document = mapper.readValue(Files.readAllBytes(file), VersionCacheDocument.class);
            Map<String, VersionCacheDocument.VersionEntry> entries = new LinkedHashMap<>();
            document.repositories().forEach(repository -> {
                java.util.stream.Stream.concat(repository.releases().versions().stream(),
                        repository.snapshots().versions().stream()).forEach(version -> entries.putIfAbsent(version,
                        new VersionCacheDocument.VersionEntry(version, List.of(repository.url()),
                                pl.sca.fix.core.maven.MavenVersionComparator.isSnapshot(version) ? "SNAPSHOT" : "RELEASE")));
            });
            result.put(document.groupId() + ":" + document.artifactId(), entries.values().stream().toList());
        }
        return result;
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> result = new HashMap<>();
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if (!argument.startsWith("--")) throw new IllegalArgumentException("Unknown argument: " + argument);
            String key = argument.substring(2);
            if (key.equals("override-review") || key.equals("verbose")) { result.put(key, "true"); continue; }
            if (index + 1 >= args.length || args[index + 1].startsWith("--")) throw new IllegalArgumentException("Missing value for --" + key);
            result.put(key, args[++index]);
        }
        for (String key : List.of("correlation", "effective-poms", "versions", "repository", "commit-sha"))
            if (!result.containsKey(key) || result.get(key).isBlank()) throw new IllegalArgumentException("Required argument: --" + key);
        if (!result.containsKey("report") && !result.containsKey("override-review"))
            throw new IllegalArgumentException("Required argument: --report or --override-review");
        return result;
    }

    private static boolean hasFlag(String[] args, String flag) {
        for (String arg : args) if (("--" + flag).equals(arg)) return true;
        return false;
    }

    private static UpdateLevelPatternRules patterns(String value) {
        return UpdateLevelPatternRules.parse(value == null || value.isBlank() ? List.of()
                : java.util.Arrays.stream(value.split(",", -1)).toList());
    }
}
