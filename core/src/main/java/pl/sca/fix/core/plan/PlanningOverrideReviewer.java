package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomParser;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.ProjectTree;

/** Reviews CVE overrides and shadowed parent properties without changing the checkout permanently. */
public final class PlanningOverrideReviewer {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningOverrideReviewer.class);
    private static final Pattern DEPENDENCY_MANAGEMENT = Pattern.compile(
            "<dependencyManagement\\b[^>]*>.*?</dependencyManagement>", Pattern.DOTALL);
    private static final Pattern DEPENDENCY = Pattern.compile(
            "<dependency\\b[^>]*>.*?</dependency>", Pattern.DOTALL);
    private static final Pattern GROUP = Pattern.compile("<groupId>\\s*([^<]+?)\\s*</groupId>");
    private static final Pattern ARTIFACT = Pattern.compile("<artifactId>\\s*([^<]+?)\\s*</artifactId>");
    private static final Pattern VERSION = Pattern.compile("<version>\\s*\\$\\{([^}]+)}\\s*</version>");
    private static final Pattern VERSION_ELEMENT = Pattern.compile("<version>\\s*[^<]+?\\s*</version>");

    private final FileSystemPort files;
    private final MavenPort maven;
    private final EffectivePomParser parser;
    private final PomSourceModelReader sourceReader;
    private final Path probeDirectory;

    public PlanningOverrideReviewer(FileSystemPort files, MavenPort maven, Path probeDirectory) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.parser = new EffectivePomParser(files);
        this.sourceReader = new PomSourceModelReader(files);
        this.probeDirectory = Objects.requireNonNull(probeDirectory, "probeDirectory must not be null");
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, Path repository, String commitSha,
                                               UpdateLevel updateLevel) {
        return review(projects, List.of(), Map.of(), repository, commitSha, updateLevel,
                UpdateLevelPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, Path repository, String commitSha,
                                               UpdateLevel updateLevel, UpdateLevelPatternRules patternRules) {
        return review(projects, List.of(), Map.of(), repository, commitSha, updateLevel, patternRules);
    }

    /**
     * Reviews overrides using the already analysed dependency trees and version
     * candidates.  All direct dependencies leading to one overridden artifact
     * are selected before the probe is run, so the effective POM is generated
     * once for the combined temporary change.
     */
    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel) {
        return review(projects, trees, versions, repository, commitSha, updateLevel,
                UpdateLevelPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel,
            UpdateLevelPatternRules patternRules) {
        return review(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                RejectPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel,
            UpdateLevelPatternRules patternRules, RejectPatternRules rejectRules) {
        LOG.info("Starting OverrideReview repository={} projects={}", repository,
                projects == null ? 0 : projects.size());
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanItem> items = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        for (PlanningProject project : projects == null ? List.<PlanningProject>of() : projects) {
            if (!project.editable() || !files.exists(project.pomPath()) || files.isDirectory(project.pomPath())) continue;
            for (ParentPropertyDeclaration declaration : parentPropertyDeclarations(project, repository)) {
                try {
                    ParentPropertyReview result = reviewParentProperty(project, declaration,
                            repository, commitSha);
                    entries.addAll(result.entries());
                    items.addAll(result.items());
                    warnings.addAll(result.warnings());
                    errors.addAll(result.errors());
                } catch (RuntimeException exception) {
                    errors.add(new PlanIssue("OVERRIDE_REVIEW_FAILED",
                            "projectId=" + project.projectId() + " property=" + declaration.propertyName()
                                    + " message=" + exception.getMessage()));
                }
            }
            for (OverrideDeclaration declaration : declarations(project.pomPath())) {
                OverrideReviewEntry entry;
                List<DirectUpdate> updates = directUpdates(project, trees, versions, declaration, updateLevel,
                        patternRules, rejectRules);
                updates = commonPropertyUpdates(updates, warnings, project, declaration);
                try {
                    ProbeResult probe = reviewOne(project, declaration, updates, commitSha);
                    entry = probe.entry();
                    updates = probe.updates();
                } catch (RuntimeException exception) {
                    PlanIssue issue = new PlanIssue("OVERRIDE_REVIEW_FAILED",
                            "projectId=" + project.projectId() + " pomPath=" + project.pomPath()
                                    + " library=" + declaration.groupId() + ":" + declaration.artifactId()
                                    + " message=" + exception.getMessage());
                    entry = declaration.entry(project, OverrideReviewStatus.INCONCLUSIVE, issue, null);
                }
                entries.add(entry);
                for (DirectUpdate update : updates) {
                    items.add(updateItem(project, declaration, update, repository, commitSha));
                    warnings.add(new PlanIssue("OVERRIDE_DIRECT_UPDATE_AVAILABLE",
                            "projectId=" + project.projectId() + " directDependency=" + update.key()
                                    + " currentVersion=" + update.currentVersion()
                                    + " recommendedVersion=" + update.targetVersion()
                                    + " override=" + declaration.groupId() + ":" + declaration.artifactId()));
                }
                if (entry.issue() != null) {
                    if (entry.status() == OverrideReviewStatus.INCONCLUSIVE) errors.add(entry.issue());
                    else warnings.add(entry.issue());
                }
                if (entry.status() == OverrideReviewStatus.REDUNDANT) {
                    String pomPath = repository.toAbsolutePath().normalize()
                            .relativize(project.pomPath().toAbsolutePath().normalize()).toString().replace('\\', '/');
                    String before = entry.resolvedVersionBefore();
                    String after = entry.resolvedVersionAfter() == null ? before : entry.resolvedVersionAfter();
                    items.add(new PlanItem(stableId(pomPath, declaration),
                            new PlanProject(project.effectivePom().groupId(), project.effectivePom().artifactId(),
                                    project.effectivePom().version(), pomPath),
                            new PlanArtifact(declaration.groupId(), declaration.artifactId()), before, after,
                            "REMOVE_CVE_OVERRIDE", null, project.effectivePom().metadata().hash(), commitSha,
                            "PLANNED", List.of(), List.of(), Map.of(
                                    "propertyName", declaration.propertyName(),
                                    "forcedVersion", declaration.forcedVersion(),
                                    "operation", "REMOVE_CVE_OVERRIDE")));
                }
            }
        }
        Map<String, PlanItem> uniqueItems = new java.util.LinkedHashMap<>();
        items.forEach(item -> uniqueItems.putIfAbsent(item.itemId(), item));
        items = new ArrayList<>(uniqueItems.values());
        items.sort(Comparator.comparing(PlanItem::itemId));
        LOG.info("Finished OverrideReview overrides={} redundant={} warnings={} errors={}", entries.size(),
                items.size(), warnings.size(), errors.size());
        List<StrategyDecision> decisions = items.stream().map(item -> decision(item, projects, repository)).toList();
        return new PlanningOverrideReviewResult(entries, decisions,
                List.copyOf(new LinkedHashSet<>(warnings)), List.copyOf(new LinkedHashSet<>(errors)));
    }

    /**
     * Returns only direct dependencies that lead through the analysed trees to
     * an application-owned CVE override.  This set is used to populate the
     * version cache before review; unrelated transitive and managed entries
     * must not trigger repository lookups.
     */
    public Set<String> versionKeysForReview(List<PlanningProject> projects, List<ProjectTree> trees) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (PlanningProject project : projects == null ? List.<PlanningProject>of() : projects) {
            if (!project.editable() || !files.exists(project.pomPath()) || files.isDirectory(project.pomPath())) continue;
            for (OverrideDeclaration declaration : declarations(project.pomPath())) {
                result.addAll(directDependencyKeys(project, trees, declaration));
            }
        }
        return Set.copyOf(result);
    }

    private static StrategyDecision decision(PlanItem item, List<PlanningProject> projects, Path repository) {
        PlanningStrategy strategy = PlanningStrategy.valueOf(item.strategy());
        Path absolutePom = repository.resolve(item.project().pomPath()).toAbsolutePath().normalize();
        PlanningProject target = (projects == null ? List.<PlanningProject>of() : projects).stream()
                .filter(project -> project.pomPath().toAbsolutePath().normalize().equals(absolutePom))
                .findFirst().orElseGet(() -> new PlanningProject(item.project().groupId() + ":"
                        + item.project().artifactId(), absolutePom,
                        new EffectivePom(new EffectivePom.Metadata(item.pomSha256() == null ? "unknown" : item.pomSha256(),
                                Instant.EPOCH), item.project().groupId(), item.project().artifactId(),
                                item.project().version(), null, List.of(), List.of(), List.of()), true));
        String propertyName = item.details().get("propertyName");
        if (strategy == PlanningStrategy.CVE_OVERRIDE || strategy == PlanningStrategy.REMOVE_CVE_OVERRIDE) {
            propertyName = item.details().getOrDefault("propertyName",
                    "cve-override." + item.artifact().artifactId() + ".version");
        }
        List<String> targetElements = switch (strategy) {
            case DIRECT_DEPENDENCY -> List.of("/project/dependencies/dependency/version");
            case DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency/version");
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY ->
                    List.of("/project/properties/" + propertyName);
            case CVE_OVERRIDE, REMOVE_CVE_OVERRIDE -> List.of(
                    "/project/dependencyManagement/dependencies/dependency",
                    "/project/properties/" + propertyName);
            case UPGRADE_PARENT -> List.of("/project/parent/version");
            case UPGRADE_EXT_PARENT -> List.of("/project/parent/version");
        };
        List<String> libraries = item.details().containsKey("affectedDependencies")
                ? java.util.Arrays.stream(item.details().get("affectedDependencies").split(","))
                        .filter(value -> !value.isBlank()).map(value -> value + ":" + item.currentVersion()).toList()
                : List.of(item.artifact().groupId() + ":" + item.artifact().artifactId() + ":" + item.currentVersion());
        List<String> cves = item.details().containsKey("affectedCves")
                ? java.util.Arrays.stream(item.details().get("affectedCves").split(","))
                        .filter(value -> !value.isBlank()).toList() : List.of();
        return new StrategyDecision(strategy, target, item.artifact(), item.currentVersion(), item.targetVersion(),
                targetElements, propertyName, section(strategy, target.effectivePom(), item.artifact()),
                libraries, cves, List.of(), item.details(), item.warnings());
    }

    private static VersionSource.SourceSection section(PlanningStrategy strategy, EffectivePom pom,
                                                       PlanArtifact artifact) {
        return switch (strategy) {
            case DIRECT_DEPENDENCY -> VersionSource.SourceSection.DEPENDENCIES;
            case DEPENDENCY_MANAGEMENT, CVE_OVERRIDE, REMOVE_CVE_OVERRIDE ->
                    VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
            case UPGRADE_PARENT -> VersionSource.SourceSection.UNKNOWN;
            case UPGRADE_EXT_PARENT -> VersionSource.SourceSection.UNKNOWN;
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY ->
                    pom.dependencies().stream().anyMatch(item -> item.key().equals(artifact.groupId() + ":"
                            + artifact.artifactId())) ? VersionSource.SourceSection.DEPENDENCIES
                            : VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
        };
    }

    private ProbeResult reviewOne(PlanningProject project, OverrideDeclaration declaration,
                                  List<DirectUpdate> updates, String commitSha) {
        String original = files.readText(project.pomPath(), StandardCharsets.UTF_8);
        String before = resolvedVersion(project.effectivePom(), declaration);
        Path backup = project.pomPath().resolveSibling(project.pomPath().getFileName() + ".scafix-override-" + UUID.randomUUID());
        // Do not derive Maven output names from projectId. It may contain unresolved
        // Maven expressions such as ${revision}; Maven expands those expressions
        // while creating the file, so the path passed to the caller would no longer
        // point to the generated output. Probe files are internal implementation
        // details and therefore use an opaque, placeholder-free name.
        String probeId = UUID.randomUUID().toString();
        Path output = probeDirectory.resolve("effective-pom-" + probeId + ".xml");
        boolean moved = false;
        try {
            LOG.info("Starting OverrideReview probe projectId={} library={}:{}", project.projectId(),
                    declaration.groupId(), declaration.artifactId());
            files.createDirectories(probeDirectory);
            files.move(project.pomPath(), backup);
            moved = true;
            String probePom = declaration.removeFrom(original);
            for (DirectUpdate update : updates) probePom = applyUpdate(probePom, update);
            files.writeBytes(project.pomPath(), probePom.getBytes(StandardCharsets.UTF_8));
            var effectiveResult = maven.generateEffectivePom(new MavenEffectivePomRequest(project.pomPath(), output));
            if (!effectiveResult.successful()) throw new PortException(PortException.Kind.PROCESS_FAILED,
                    "Maven failed to generate effective POM: " + effectiveResult.processResult().stderr());
            EffectivePom afterPom = parser.parseModel(output,
                    new EffectivePom.Metadata(files.sha256(backup), files.lastModified(backup)), project.effectivePom().pomChain());
            String after = resolvedVersion(afterPom, declaration);
            OverrideReviewStatus status = after == null ? OverrideReviewStatus.REVIEW_REQUIRED
                    : MavenVersionComparator.compareVersions(after, before) >= 0
                    ? OverrideReviewStatus.REDUNDANT : OverrideReviewStatus.KEEP;
            String reason = status == OverrideReviewStatus.REDUNDANT ? "OVERRIDE_REDUNDANT" : "OVERRIDE_REQUIRED";
            PlanIssue issue = new PlanIssue(reason, "projectId=" + project.projectId() + " library="
                    + declaration.groupId() + ":" + declaration.artifactId() + " versionBefore=" + before
                    + " versionAfter=" + after);
            LOG.info("Finished OverrideReview probe projectId={} library={}:{} status={}", project.projectId(),
                    declaration.groupId(), declaration.artifactId(), status);
            return new ProbeResult(declaration.entry(project, status, issue, after), updates);
        } catch (PortException exception) {
            return new ProbeResult(declaration.entry(project, OverrideReviewStatus.INCONCLUSIVE,
                    new PlanIssue("MAVEN_ANALYSIS_FAILED", "projectId=" + project.projectId()
                            + " library=" + declaration.groupId() + ":" + declaration.artifactId()
                            + " message=" + exception.getMessage()), null), updates);
        } finally {
            try {
                files.deleteIfExists(project.pomPath());
                if (moved) files.move(backup, project.pomPath());
                files.deleteIfExists(output);
            } catch (RuntimeException restoreFailure) {
                throw new PortException(PortException.Kind.IO,
                        "Unable to restore POM after OverrideReview: " + project.pomPath(), restoreFailure);
            }
        }
    }

    private List<DirectUpdate> directUpdates(PlanningProject project, List<ProjectTree> trees,
                                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                             OverrideDeclaration declaration, UpdateLevel updateLevel,
                                             UpdateLevelPatternRules patternRules,
                                             RejectPatternRules rejectRules) {
        VersionUpdatePolicy updatePolicy = new DefaultVersionUpdatePolicy(updateLevel,
                CustomUpdateLevelRules.empty(), patternRules, rejectRules);
        ProjectTree tree = (trees == null ? List.<ProjectTree>of() : trees).stream()
                .filter(item -> item.projectId().equals(project.projectId())).findFirst().orElse(null);
        if (tree == null) return List.of();
        Set<String> directKeys = directDependencyKeys(project, trees, declaration);
        List<DirectUpdate> result = new ArrayList<>();
        for (String key : directKeys) {
            EffectivePom.Dependency dependency = project.effectivePom().dependencies().stream()
                    .filter(item -> item.key().equals(key)).findFirst().orElseGet(() ->
                            project.effectivePom().dependencyManagement().stream()
                                    .filter(item -> item.key().equals(key)).findFirst().orElse(null));
            if (dependency == null || dependency.version() == null) continue;
            Source source = source(project.pomPath(), dependency.groupId(), dependency.artifactId());
            if (source == null || source.propertyName() == null && source.literalVersion() == null) continue;
            VersionRecommendation recommendation = updatePolicy.recommend(dependency.groupId(), dependency.artifactId(),
                    dependency.version(), versions == null ? List.of() : versions.getOrDefault(key, List.of()));
            if (recommendation.recommendedVersion() == null) continue;
            result.add(new DirectUpdate(dependency.groupId(), dependency.artifactId(), dependency.version(),
                    recommendation.recommendedVersion(), source.strategy(), source.propertyName(),
                    recommendation.eligibleVersions(), source.scope(), source.type(), source.classifier()));
        }
        return result.stream().distinct().sorted(Comparator.comparing(DirectUpdate::key)).toList();
    }

    private static List<DirectUpdate> commonPropertyUpdates(List<DirectUpdate> updates, List<PlanIssue> warnings,
            PlanningProject project, OverrideDeclaration declaration) {
        Map<String, List<DirectUpdate>> groups = new java.util.LinkedHashMap<>();
        for (DirectUpdate update : updates) {
            String key = update.propertyName() == null ? "dependency:" + update.key()
                    : "property:" + update.propertyName();
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(update);
        }
        List<DirectUpdate> result = new ArrayList<>();
        for (Map.Entry<String, List<DirectUpdate>> entry : groups.entrySet()) {
            List<DirectUpdate> group = entry.getValue();
            if (group.size() == 1 || group.get(0).propertyName() == null) {
                result.addAll(group);
                continue;
            }
            Set<String> common = new LinkedHashSet<>(group.get(0).eligibleVersions());
            group.stream().skip(1).forEach(update -> common.retainAll(update.eligibleVersions()));
            if (common.isEmpty()) {
                warnings.add(new PlanIssue("OVERRIDE_SHARED_PROPERTY_NO_COMMON_VERSION",
                        "projectId=" + project.projectId() + " property=" + group.get(0).propertyName()
                                + " override=" + declaration.groupId() + ":" + declaration.artifactId()
                                + " directDependencies=" + group.stream().map(DirectUpdate::key).sorted().toList()));
                continue;
            }
            String target = common.stream().max(MavenVersionComparator::compareVersions).orElseThrow();
            for (DirectUpdate update : group) result.add(update.withTarget(target));
        }
        return result.stream().distinct().sorted(Comparator.comparing(DirectUpdate::key)).toList();
    }

    private static Set<String> directDependencyKeys(PlanningProject project, List<ProjectTree> trees,
                                                    OverrideDeclaration declaration) {
        ProjectTree tree = (trees == null ? List.<ProjectTree>of() : trees).stream()
                .filter(item -> item.projectId().equals(project.projectId())).findFirst().orElse(null);
        if (tree == null || tree.tree().root() == null) return Set.of();
        String target = declaration.groupId() + ":" + declaration.artifactId();
        LinkedHashSet<String> directKeys = new LinkedHashSet<>();
        for (DependencyTreeNode child : tree.tree().root().children()) {
            String directKey = child.coordinate().groupId() + ":" + child.coordinate().artifactId();
            if (!directKey.equals(target)) collectDirectDependencies(child, directKey, target, directKeys);
        }
        return directKeys;
    }

    private static void collectDirectDependencies(DependencyTreeNode node, String directKey, String target,
                                                   LinkedHashSet<String> result) {
        if (node.coordinate().groupId().concat(":").concat(node.coordinate().artifactId()).equals(target)) {
            result.add(directKey);
            return;
        }
        for (DependencyTreeNode child : node.children()) collectDirectDependencies(child, directKey, target, result);
    }

    private static String applyUpdate(String xml, DirectUpdate update) {
        if (update.propertyName() != null) {
            Matcher properties = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL).matcher(xml);
            if (!properties.find()) return xml;
            String body = properties.group(1);
            Pattern property = Pattern.compile("(<" + Pattern.quote(update.propertyName())
                    + "\\b[^>]*>\\s*)[^<]+?(\\s*</" + Pattern.quote(update.propertyName()) + "\\s*>)",
                    Pattern.DOTALL);
            Matcher match = property.matcher(body);
            if (!match.find()) return xml;
            String changedBody = body.substring(0, match.start()) + match.group(1) + update.targetVersion()
                    + match.group(2) + body.substring(match.end());
            return xml.substring(0, properties.start(1)) + changedBody + xml.substring(properties.end(1));
        }
        Pattern dependency = Pattern.compile("<dependency\\b[^>]*>.*?</dependency>", Pattern.DOTALL);
        Matcher matcher = dependency.matcher(xml);
        Matcher management = DEPENDENCY_MANAGEMENT.matcher(xml);
        List<int[]> managementRanges = new ArrayList<>();
        while (management.find()) managementRanges.add(new int[]{management.start(), management.end()});
        while (matcher.find()) {
            String block = matcher.group();
            boolean insideManagement = managementRanges.stream().anyMatch(range -> matcher.start() >= range[0]
                    && matcher.end() <= range[1]);
            if (insideManagement != "DEPENDENCY_MANAGEMENT".equals(update.strategy())
                    || !hasCoordinate(block, update.groupId(), update.artifactId())
                    || !matchesOptional(block, "scope", update.scope())
                    || !matchesOptional(block, "type", update.type())
                    || !matchesOptional(block, "classifier", update.classifier())
                    || !VERSION_ELEMENT.matcher(block).find()) continue;
            String replacement = VERSION_ELEMENT.matcher(block).replaceFirst(Matcher.quoteReplacement("<version>"
                    + update.targetVersion() + "</version>"));
            return xml.substring(0, matcher.start()) + replacement + xml.substring(matcher.end());
        }
        return xml;
    }

    private static boolean matchesOptional(String block, String element, String expected) {
        Matcher value = Pattern.compile("<" + element + "\\b[^>]*>\\s*([^<]+?)\\s*</" + element + "\\s*>")
                .matcher(block);
        String actual = value.find() ? value.group(1).trim() : null;
        return Objects.equals(expected, actual);
    }

    private PlanItem updateItem(PlanningProject project, OverrideDeclaration declaration, DirectUpdate update,
                                Path repository, String commitSha) {
        String pomPath = repository.toAbsolutePath().normalize().relativize(
                project.pomPath().toAbsolutePath().normalize()).toString().replace('\\', '/');
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("operation", "ADD_OR_UPDATE");
        details.put("overrideProperty", declaration.propertyName());
        if (update.propertyName() != null) details.put("propertyName", update.propertyName());
        return new PlanItem(hash(pomPath + "|" + update.key() + "|" + update.targetVersion()).substring(0, 16),
                new PlanProject(project.effectivePom().groupId(), project.effectivePom().artifactId(),
                        project.effectivePom().version(), pomPath),
                new PlanArtifact(update.groupId(), update.artifactId()), update.currentVersion(), update.targetVersion(),
                update.strategy(), null, project.effectivePom().metadata().hash(), commitSha, "PLANNED", List.of(),
                List.of(), details);
    }

    private PlanItem parentPropertyRemovalItem(ParentPropertyDeclaration declaration,
                                               PropertySource source, String currentVersion, String targetVersion,
                                               String pomSha256, Path repository, String commitSha) {
        Path repositoryRoot = repository.toAbsolutePath().normalize();
        Path absolutePom = source.pomPath().toAbsolutePath().normalize();
        String pomPath = repositoryRoot.relativize(absolutePom).toString().replace('\\', '/');
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("propertyName", declaration.propertyName());
        details.put("operation", "REMOVE");
        details.put("localPropertyValue", source.localValue());
        details.put("affectedDependencies", declaration.dependencies().stream()
                .map(EffectivePom.Dependency::key).distinct().sorted()
                .collect(java.util.stream.Collectors.joining(",")));
        return new PlanItem(hash(pomPath + "|" + declaration.propertyName() + "|REMOVE_PROPERTY")
                        .substring(0, 16),
                new PlanProject(source.coordinates().groupId(), source.coordinates().artifactId(),
                        source.coordinates().version(), pomPath),
                new PlanArtifact(affected.groupId(), affected.artifactId()), currentVersion, targetVersion,
                "REMOVE_PROPERTY", null, pomSha256, commitSha,
                "PLANNED", List.of(), List.of(), details);
    }

    /**
     * Tries removing matching local property declarations from the project down
     * its editable parent chain. A successful removal remains active during the
     * next probe, so each level is checked against the value inherited from the
     * level immediately above it.
     */
    private ParentPropertyReview reviewParentProperty(PlanningProject project,
                                                       ParentPropertyDeclaration declaration,
                                                       Path repository, String commitSha) {
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanItem> items = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        Map<Path, Path> backups = new java.util.LinkedHashMap<>();
        Map<Path, String> originalHashes = new java.util.HashMap<>();
        List<Path> outputs = new ArrayList<>();
        EffectivePom currentModel = project.effectivePom();
        try {
            files.createDirectories(probeDirectory);
            for (PropertySource source : declaration.sources()) {
                Map<String, String> beforeVersions = resolvedVersions(currentModel, declaration.dependencies());
                if (beforeVersions.values().stream().anyMatch(Objects::isNull)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            null, null, entries, warnings, errors);
                    break;
                }

                String original = files.readText(source.pomPath(), StandardCharsets.UTF_8);
                originalHashes.putIfAbsent(source.pomPath(), files.sha256(source.pomPath()));
                String withoutProperty = removeLocalProperty(original, declaration.propertyName());
                if (original.equals(withoutProperty)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            firstVersion(beforeVersions), null, entries, warnings, errors);
                    break;
                }
                if (!backups.containsKey(source.pomPath())) {
                    Path backup = source.pomPath().resolveSibling(source.pomPath().getFileName()
                            + ".scafix-property-" + UUID.randomUUID());
                    files.move(source.pomPath(), backup);
                    backups.put(source.pomPath(), backup);
                }
                files.writeBytes(source.pomPath(), withoutProperty.getBytes(StandardCharsets.UTF_8));

                Path output = probeDirectory.resolve("effective-pom-property-" + UUID.randomUUID() + ".xml");
                outputs.add(output);
                EffectivePom effectiveAfter;
                try {
                    var effectiveResult = maven.generateEffectivePom(
                            new MavenEffectivePomRequest(project.pomPath(), output));
                    if (!effectiveResult.successful()) throw new PortException(PortException.Kind.PROCESS_FAILED,
                            "Maven failed to generate effective POM: " + effectiveResult.processResult().stderr());
                    effectiveAfter = parser.parseModel(output, project.effectivePom().metadata(),
                            project.effectivePom().pomChain());
                } catch (PortException exception) {
                    if (exception.kind() != PortException.Kind.PROCESS_FAILED) throw exception;
                    recordUnresolvedParentProperty(declaration, source, firstVersion(beforeVersions),
                            exception.kind().name(), entries, warnings);
                    break;
                }
                Map<String, String> afterVersions = resolvedVersions(effectiveAfter, declaration.dependencies());
                if (afterVersions.values().stream().anyMatch(Objects::isNull)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            firstVersion(beforeVersions), firstVersion(afterVersions), entries, warnings, errors);
                    break;
                }

                boolean downgrade = beforeVersions.entrySet().stream().anyMatch(entry ->
                        MavenVersionComparator.compareVersions(afterVersions.get(entry.getKey()), entry.getValue()) < 0);
                if (downgrade) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.KEEP,
                            firstVersion(beforeVersions), firstVersion(afterVersions), entries, warnings, errors);
                    break;
                }

                String currentVersion = firstVersion(beforeVersions);
                String targetVersion = firstVersion(afterVersions);
                items.add(parentPropertyRemovalItem(declaration, source, currentVersion,
                        targetVersion, originalHashes.get(source.pomPath()), repository, commitSha));
                recordPropertyReview(declaration, source, OverrideReviewStatus.REDUNDANT,
                        currentVersion, targetVersion, entries, warnings, errors);
                currentModel = effectiveAfter;
            }
        } catch (PortException exception) {
            errors.add(new PlanIssue("PARENT_PROPERTY_REVIEW_FAILED",
                    "projectId=" + project.projectId() + " property=" + declaration.propertyName()
                            + " message=" + exception.getMessage()));
        } finally {
            try {
                List<Map.Entry<Path, Path>> moved = new ArrayList<>(backups.entrySet());
                java.util.Collections.reverse(moved);
                for (Map.Entry<Path, Path> backup : moved) {
                    files.deleteIfExists(backup.getKey());
                    files.move(backup.getValue(), backup.getKey());
                }
                outputs.forEach(files::deleteIfExists);
            } catch (RuntimeException restoreFailure) {
                throw new PortException(PortException.Kind.IO,
                        "Unable to restore POM after parent property review: " + project.pomPath(), restoreFailure);
            }
        }
        return new ParentPropertyReview(entries, items, warnings, errors);
    }

    private static Map<String, String> resolvedVersions(EffectivePom pom,
                                                        List<EffectivePom.Dependency> dependencies) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        dependencies.stream().map(EffectivePom.Dependency::key).distinct().sorted()
                .forEach(key -> result.put(key, resolvedVersion(pom, key)));
        return result;
    }

    private static String firstVersion(Map<String, String> versions) {
        return versions.values().stream().filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static void recordPropertyReview(ParentPropertyDeclaration declaration,
                                            PropertySource source, OverrideReviewStatus status,
                                            String before, String after, List<OverrideReviewEntry> entries,
                                            List<PlanIssue> warnings, List<PlanIssue> errors) {
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        String ownerId = source.coordinates().groupId() + ":" + source.coordinates().artifactId()
                + ":" + source.coordinates().version();
        String reason = status == OverrideReviewStatus.INCONCLUSIVE ? "PARENT_PROPERTY_VALUE_UNRESOLVED"
                : status == OverrideReviewStatus.REDUNDANT ? "PARENT_PROPERTY_OVERRIDE_REDUNDANT"
                : "PARENT_PROPERTY_OVERRIDE_NEWER";
        PlanIssue issue = new PlanIssue(reason, "projectId=" + ownerId + " property="
                + declaration.propertyName() + " versionBefore=" + before + " versionAfter=" + after
                + (status == OverrideReviewStatus.REDUNDANT ? " strategy=REMOVE_PROPERTY" : ""));
        entries.add(new OverrideReviewEntry(ownerId, source.pomPath().toString(), affected.groupId(),
                affected.artifactId(), declaration.propertyName(), before, before, after, status, issue,
                declaration.dependencies().stream().map(EffectivePom.Dependency::key).toList()));
        if (status == OverrideReviewStatus.INCONCLUSIVE) errors.add(issue);
        else warnings.add(issue);
    }

    private static void recordUnresolvedParentProperty(ParentPropertyDeclaration declaration,
            PropertySource source, String before, String cause, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        String ownerId = source.coordinates().groupId() + ":" + source.coordinates().artifactId()
                + ":" + source.coordinates().version();
        String message = "projectId=" + ownerId + " property=" + declaration.propertyName()
                + " sourcePom=" + source.pomPath()
                + " could not resolve effective POM after temporary property removal; property is kept"
                + (cause == null || cause.isBlank() ? "" : " failureKind=" + cause);
        PlanIssue issue = new PlanIssue("PARENT_PROPERTY_VALUE_UNRESOLVED", message);
        entries.add(new OverrideReviewEntry(ownerId, source.pomPath().toString(), affected.groupId(),
                affected.artifactId(), declaration.propertyName(), before, before, null,
                OverrideReviewStatus.INCONCLUSIVE, issue,
                declaration.dependencies().stream().map(EffectivePom.Dependency::key).toList()));
        warnings.add(issue);
    }

    private static String removeLocalProperty(String xml, String propertyName) {
        Matcher section = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL).matcher(xml);
        if (!section.find()) return xml;
        String body = section.group(1);
        Pattern property = Pattern.compile("(<" + Pattern.quote(propertyName)
                + "\\b[^>]*>\\s*)[^<]*(\\s*</" + Pattern.quote(propertyName) + "\\s*>)", Pattern.DOTALL);
        Matcher match = property.matcher(body);
        if (!match.find()) return xml;
        String updatedBody = match.replaceFirst("");
        return xml.substring(0, section.start(1)) + updatedBody + xml.substring(section.end(1));
    }

    private Source source(Path pom, String groupId, String artifactId) {
        try {
            String xml = files.readText(pom, StandardCharsets.UTF_8);
            String withoutManagement = DEPENDENCY_MANAGEMENT.matcher(xml).replaceAll("");
            Source direct = sourceIn(withoutManagement, groupId, artifactId, "DIRECT_DEPENDENCY");
            if (direct != null) return direct;
            Matcher management = DEPENDENCY_MANAGEMENT.matcher(xml);
            while (management.find()) {
                Source managed = sourceIn(management.group(), groupId, artifactId, "DEPENDENCY_MANAGEMENT");
                if (managed != null) return managed;
            }
            return null;
        } catch (Exception exception) {
            return null;
        }
    }

    private static Source sourceIn(String xml, String groupId, String artifactId, String strategy) {
        Matcher dependency = DEPENDENCY.matcher(xml);
        while (dependency.find()) {
            String block = dependency.group();
            if (!hasCoordinate(block, groupId, artifactId)) continue;
            Matcher property = VERSION.matcher(block);
            if (property.find()) {
                String name = property.group(1).trim();
                return name.startsWith("cve-override.") ? null : new Source("PROPERTY", name, null,
                        optionalValue(block, "scope"), optionalValue(block, "type"), optionalValue(block, "classifier"));
            }
            Matcher literal = VERSION_ELEMENT.matcher(block);
            if (literal.find()) {
                String value = literal.group().replaceFirst("^<version>\\s*", "")
                        .replaceFirst("\\s*</version>$", "").trim();
                return value.isBlank() ? null : new Source(strategy, null, value,
                        optionalValue(block, "scope"), optionalValue(block, "type"), optionalValue(block, "classifier"));
            }
        }
        return null;
    }

    private static boolean hasCoordinate(String block, String groupId, String artifactId) {
        return Pattern.compile("<groupId>\\s*" + Pattern.quote(groupId) + "\\s*</groupId>").matcher(block).find()
                && Pattern.compile("<artifactId>\\s*" + Pattern.quote(artifactId) + "\\s*</artifactId>").matcher(block).find();
    }

    private static String optionalValue(String block, String element) {
        Matcher matcher = Pattern.compile("<" + element + "\\b[^>]*>\\s*([^<]+?)\\s*</" + element + "\\s*>")
                .matcher(block);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private record Source(String strategy, String propertyName, String literalVersion,
                          String scope, String type, String classifier) { }

    private record DirectUpdate(String groupId, String artifactId, String currentVersion, String targetVersion,
                                String strategy, String propertyName, List<String> eligibleVersions,
                                String scope, String type, String classifier) {
        private DirectUpdate {
            eligibleVersions = List.copyOf(eligibleVersions == null ? List.of() : eligibleVersions);
        }
        private String key() { return groupId + ":" + artifactId; }
        private DirectUpdate withTarget(String version) {
            return new DirectUpdate(groupId, artifactId, currentVersion, version, strategy, propertyName,
                    eligibleVersions, scope, type, classifier);
        }
    }

    private record ParentPropertyDeclaration(String propertyName, List<EffectivePom.Dependency> dependencies,
                                             List<PropertySource> sources) { }

    private record PropertySource(EffectivePom.PomSource coordinates, Path pomPath, String localValue) { }

    private record ParentPropertyReview(List<OverrideReviewEntry> entries, List<PlanItem> items,
                                       List<PlanIssue> warnings, List<PlanIssue> errors) {
        private ParentPropertyReview {
            entries = List.copyOf(entries);
            items = List.copyOf(items);
            warnings = List.copyOf(warnings);
            errors = List.copyOf(errors);
        }
    }

    private record ProbeResult(OverrideReviewEntry entry, List<DirectUpdate> updates) { }

    private static String resolvedVersion(EffectivePom pom, OverrideDeclaration declaration) {
        return resolvedVersion(pom, declaration.groupId() + ":" + declaration.artifactId());
    }

    private static String resolvedVersion(EffectivePom pom, String key) {
        return java.util.stream.Stream.concat(pom.dependencies().stream(), pom.dependencyManagement().stream())
                .filter(item -> item.key().equals(key))
                .map(EffectivePom.Dependency::version).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private List<ParentPropertyDeclaration> parentPropertyDeclarations(PlanningProject project, Path repository) {
        EffectivePom pom = project.effectivePom();
        Map<String, List<EffectivePom.Dependency>> dependencies = new java.util.LinkedHashMap<>();
        Map<String, String> localProperties = localProperties(project.pomPath());
        if (localProperties.isEmpty()) return List.of();
        Map<String, EffectivePom.Dependency> effectiveDependencies = new java.util.LinkedHashMap<>();
        java.util.stream.Stream.concat(pom.dependencies().stream(), pom.dependencyManagement().stream())
                .forEach(dependency -> {
                    effectiveDependencies.putIfAbsent(dependency.key(), dependency);
                    if (dependency.versionProperty() != null && localProperties.containsKey(dependency.versionProperty()))
                        dependencies.computeIfAbsent(dependency.versionProperty(), ignored -> new ArrayList<>())
                                .add(dependency);
                });
        for (Path sourcePom : localSourcePoms(project, repository)) {
            if (!files.exists(sourcePom)) continue;
            for (PomSourceModelReader.DependencyDefinition definition : sourceReader.read(sourcePom).dependencies()) {
                String property = propertyName(definition.version());
                EffectivePom.Dependency effective = effectiveDependencies.get(definition.key());
                if (property != null && localProperties.containsKey(property) && effective != null)
                    dependencies.computeIfAbsent(property, ignored -> new ArrayList<>()).add(effective);
            }
        }
        List<ParentPropertyDeclaration> result = new ArrayList<>();
        for (Map.Entry<String, List<EffectivePom.Dependency>> entry : dependencies.entrySet()) {
            String property = entry.getKey();
            if (property.startsWith("cve-override.") || !localProperties.containsKey(property)) continue;
            List<EffectivePom.Dependency> affected = entry.getValue().stream().distinct()
                    .sorted(Comparator.comparing(EffectivePom.Dependency::key)).toList();
            boolean externalParentSource = pom.parent() != null && externalParent(pom)
                    && affected.stream().anyMatch(dependency -> parentOwns(pom, dependency));
            List<PropertySource> sources = propertySources(project, repository, property);
            if (sources.size() < 2 && !externalParentSource) continue;
            result.add(new ParentPropertyDeclaration(property, affected, sources));
        }
        result.sort(Comparator.comparing(ParentPropertyDeclaration::propertyName));
        return List.copyOf(result);
    }

    private List<Path> localSourcePoms(PlanningProject project, Path repository) {
        Path root = repository.toAbsolutePath().normalize();
        LinkedHashSet<Path> result = new LinkedHashSet<>();
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path path = resolveLocalPom(root, source.pomPath());
            if (path != null) result.add(path);
        }
        Path own = project.pomPath().toAbsolutePath().normalize();
        if (own.startsWith(root)) result.add(own);
        return List.copyOf(result);
    }

    private static String propertyName(String expression) {
        if (expression == null) return null;
        Matcher matcher = Pattern.compile("^\\$\\{([^{}]+)}$").matcher(expression.trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    private List<PropertySource> propertySources(PlanningProject project, Path repository, String propertyName) {
        Path repositoryRoot = repository.toAbsolutePath().normalize();
        Path projectPom = project.pomPath().toAbsolutePath().normalize();
        List<PropertySource> result = new ArrayList<>();
        Set<Path> seen = new java.util.HashSet<>();
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path sourcePom = resolveLocalPom(repositoryRoot, source.pomPath());
            if (sourcePom == null || !seen.add(sourcePom) || !files.exists(sourcePom)) continue;
            Map<String, String> properties = localProperties(sourcePom);
            if (properties.containsKey(propertyName))
                result.add(new PropertySource(source, sourcePom, properties.get(propertyName)));
        }
        if (!seen.contains(projectPom) && files.exists(projectPom)
                && localProperties(projectPom).containsKey(propertyName)
                && projectPom.startsWith(repositoryRoot)) {
            String relative = repositoryRoot.relativize(projectPom).toString().replace('\\', '/');
            EffectivePom.PomSource source = new EffectivePom.PomSource(project.effectivePom().groupId(),
                    project.effectivePom().artifactId(), project.effectivePom().version(), relative,
                    files.sha256(projectPom), files.lastModified(projectPom), true);
            result.add(0, new PropertySource(source, projectPom, localProperties(projectPom).get(propertyName)));
        }
        if (result.size() > 1 && !result.get(0).pomPath().equals(projectPom)) {
            PropertySource current = result.stream().filter(source -> source.pomPath().equals(projectPom))
                    .findFirst().orElse(null);
            if (current != null) {
                result.remove(current);
                result.add(0, current);
            }
        }
        return List.copyOf(result);
    }

    private static Path resolveLocalPom(Path repositoryRoot, String value) {
        try {
            Path path = Path.of(value);
            Path absolute = (path.isAbsolute() ? path : repositoryRoot.resolve(path)).toAbsolutePath().normalize();
            return absolute.startsWith(repositoryRoot) ? absolute : null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private Map<String, String> localProperties(Path pom) {
        try {
            String xml = files.readText(pom, StandardCharsets.UTF_8);
            Matcher properties = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL).matcher(xml);
            if (!properties.find()) return Map.of();
            Map<String, String> result = new java.util.LinkedHashMap<>();
            Matcher property = Pattern.compile("<([A-Za-z_][A-Za-z0-9_.-]*)>\\s*([^<]*?)\\s*</\\1>")
                    .matcher(properties.group(1));
            while (property.find()) result.put(property.group(1), property.group(2).trim());
            return result;
        } catch (Exception exception) {
            return Map.of();
        }
    }

    private static boolean parentOwns(EffectivePom pom, EffectivePom.Dependency dependency) {
        EffectivePom.Dependency parent = pom.parent();
        return parent != null && dependency.versionLocation() != null && externalParent(pom)
                && (parent.groupId() + ":" + parent.artifactId() + ":" + parent.version())
                .equals(dependency.versionLocation().artifact());
    }

    private static boolean externalParent(EffectivePom pom) {
        EffectivePom.Dependency parent = pom.parent();
        if (parent == null || pom.pomChain().isEmpty()) return false;
        return pom.pomChain().stream().noneMatch(source -> source.local()
                && source.groupId().equals(parent.groupId())
                && source.artifactId().equals(parent.artifactId())
                && source.version().equals(parent.version()));
    }

    private List<OverrideDeclaration> declarations(Path pom) {
        try {
            String xml = files.readText(pom, StandardCharsets.UTF_8);
            Matcher management = DEPENDENCY_MANAGEMENT.matcher(xml);
            List<OverrideDeclaration> result = new ArrayList<>();
            while (management.find()) {
                Matcher dependency = DEPENDENCY.matcher(management.group());
                while (dependency.find()) {
                    String block = dependency.group();
                    Matcher group = GROUP.matcher(block), artifact = ARTIFACT.matcher(block), version = VERSION.matcher(block);
                    if (!group.find() || !artifact.find() || !version.find()) continue;
                    String groupId = group.group(1).trim();
                    String artifactId = artifact.group(1).trim();
                    String property = version.group(1).trim();
                    if (!property.startsWith("cve-override.")) {
                        continue;
                    }
                    String propertyPattern = "<" + Pattern.quote(property) + ">\\s*([^<]+?)\\s*</" + Pattern.quote(property) + ">";
                    Matcher propertyMatcher = Pattern.compile(propertyPattern).matcher(xml);
                    if (propertyMatcher.find())
                        result.add(new OverrideDeclaration(groupId, artifactId,
                            property, propertyMatcher.group(1).trim(), block));
                }
            }
            return result;
        } catch (Exception exception) {
            return List.of();
        }
    }

    private static String stableId(String pomPath, OverrideDeclaration declaration) {
        return hash(pomPath + "|" + declaration.groupId() + ":" + declaration.artifactId()
                + "|REMOVE_CVE_OVERRIDE").substring(0, 16);
    }

    private static String hash(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private record OverrideDeclaration(String groupId, String artifactId, String propertyName,
                                       String forcedVersion, String dependencyBlock) {
        private String removeFrom(String xml) {
            String result = xml.replace(dependencyBlock, "");
            if (result.contains("${" + propertyName + "}")) return result;
            Pattern property = Pattern.compile("<" + Pattern.quote(propertyName) + ">\\s*[^<]+?\\s*</"
                    + Pattern.quote(propertyName) + ">", Pattern.DOTALL);
            return property.matcher(result).replaceFirst("");
        }

        private OverrideReviewEntry entry(PlanningProject project, OverrideReviewStatus status,
                                          PlanIssue issue, String after) {
            return new OverrideReviewEntry(project.projectId(), project.pomPath().toString(), groupId, artifactId,
                    propertyName, forcedVersion, forcedVersion, after, status, issue, List.of(project.projectId()));
        }
    }
}
