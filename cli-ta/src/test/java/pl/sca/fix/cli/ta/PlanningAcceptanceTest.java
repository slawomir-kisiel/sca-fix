package pl.sca.fix.cli.ta;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.cli.CliApplication;

/** Full CLI acceptance tests backed by real POM, Git, Maven and report fixtures. */
class PlanningAcceptanceTest {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    @TempDir
    Path temporaryDirectory;

    @Test
    void plansEveryFixtureCase() throws Exception {
        Path casesRoot = Path.of("src", "test", "resources", "cases");
        List<PlanningFixtureLoader.FixtureCase> cases = PlanningFixtureLoader.discover(casesRoot,
                System.getProperty("testCase"));
        for (PlanningFixtureLoader.FixtureCase testCase : cases) runCase(testCase);
    }

    private void runCase(PlanningFixtureLoader.FixtureCase testCase) throws Exception {
        String uniqueName = testCase.relativePath().replace('/', '-').replace('\\', '-');
        Path caseRoot = temporaryDirectory.resolve(uniqueName);
        Path repository = caseRoot.resolve("repository");
        Path workspaceRoot = caseRoot.resolve("workspaces");
        Path pomsRoot = caseRoot.resolve("poms");
            Path mavenSettings = caseRoot.resolve("settings.xml");
        Path mavenRepository = Files.createTempDirectory("sca-fix-maven-repository-");
        List<Path> mavenRepositoryLinks = new java.util.ArrayList<>();
        String previousMavenRepository = System.getProperty("maven.repo.local");
        try {
            copyTree(testCase.repository(), repository);
            prepareMavenRepository(mavenRepository, testCase.directory().resolve("maven-repository"),
                    mavenRepositoryLinks);
            writeFixtureMavenSettings(mavenSettings);
            enforceOfflineMaven(repository, mavenRepository, mavenSettings);
            initializeGit(repository);
            copyVersionCache(testCase.directory(), pomsRoot.resolveSibling("versions"));
            System.setProperty("maven.repo.local", mavenRepository.toAbsolutePath().toString());

            List<String> arguments = new java.util.ArrayList<>(List.of(
                    "scan", "--repository", repository.toAbsolutePath().toString(),
                    "--config", testCase.configuration().toAbsolutePath().toString(),
                    "--report-source", "file", "--report-input", testCase.report().toAbsolutePath().toString(),
                    "--result", "UPGRADE",
                    "--workspace-root", workspaceRoot.toAbsolutePath().toString(),
                    "--poms-root", pomsRoot.toAbsolutePath().toString()));
            if (!testCase.projects().isEmpty()) {
                arguments.add("--projects");
                arguments.add(String.join(",", testCase.projects()));
            }
            int exitCode = CliApplication.run(arguments.toArray(String[]::new));
            assertTrue(exitCode == 0 || exitCode == 1,
                    testCase.relativePath() + " CLI execution failed with exit code " + exitCode);

            Path workspace = onlyDirectory(workspaceRoot);
            Path actualPlan = workspace.resolve("plan.json");
            assertTrue(Files.isRegularFile(actualPlan), testCase.relativePath() + " did not produce plan.json");
            JsonNode plan = JSON.readTree(Files.readString(actualPlan));
            assertPlanMatches(testCase.relativePath(), testCase.expectedPlan(), plan, repository);
            boolean hasApplicableUpgrade = plan.path("items").isArray()
                    && java.util.stream.StreamSupport.stream(plan.path("items").spliterator(), false)
                    .anyMatch(item -> "PLANNED".equalsIgnoreCase(item.path("status").asText())
                            || "APPLIED".equalsIgnoreCase(item.path("status").asText()));
            assertEquals(hasApplicableUpgrade ? 1 : 0, exitCode,
                    testCase.relativePath() + " --result UPGRADE did not match plan contents");
            assertFixtureRepositoryUnchanged(repository);
            if (testCase.applyExpectedRepository() != null) {
                int applyExitCode = CliApplication.run(new String[] {
                        "apply", "--plan", actualPlan.toAbsolutePath().toString(),
                        "--repository", repository.toAbsolutePath().toString(),
                        "--workspace-root", workspaceRoot.toAbsolutePath().toString()
                });
                assertEquals(0, applyExitCode, testCase.relativePath() + " apply failed");
                assertAppliedRepository(testCase.applyExpectedRepository(), repository);
            }
        } finally {
            if (previousMavenRepository == null) System.clearProperty("maven.repo.local");
            else System.setProperty("maven.repo.local", previousMavenRepository);
            deleteMavenRepository(mavenRepository, mavenRepositoryLinks);
        }
    }

    private static void initializeGit(Path repository) throws Exception {
        run(repository, "git", "init");
        // Fixture hashes describe the committed source bytes. Ignore machine-wide Git
        // autocrlf/eol settings so Windows and Unix runs see identical POM content.
        run(repository, "git", "config", "core.autocrlf", "false");
        run(repository, "git", "config", "core.eol", "lf");
        run(repository, "git", "config", "user.email", "cli-ta@example.invalid");
        run(repository, "git", "config", "user.name", "CLI TA");
        run(repository, "git", "add", ".");
        run(repository, "git", "commit", "-m", "fixture");
    }

    private static void enforceOfflineMaven(Path repository, Path mavenRepository, Path mavenSettings) throws IOException {
        try (Stream<Path> stream = Files.walk(repository)) {
            for (Path pom : stream.filter(path -> path.getFileName().toString().equals("pom.xml")).toList()) {
                Path config = pom.getParent().resolve(".mvn").resolve("maven.config");
                Files.createDirectories(config.getParent());
                String current = Files.exists(config) ? Files.readString(config) : "";
                if (!current.lines().anyMatch(line -> line.trim().equals("-o")
                        || line.trim().equals("--offline"))) {
                    current += (current.isEmpty() || current.endsWith("\n") ? "" : "\n") + "-o\n";
                }
                String repositoryPath = pom.getParent().toAbsolutePath().normalize()
                        .relativize(mavenRepository.toAbsolutePath().normalize()).toString().replace('\\', '/');
                String repositoryOption = "-Dmaven.repo.local=" + repositoryPath;
                if (!current.lines().anyMatch(line -> line.trim().startsWith("-Dmaven.repo.local=")))
                    current += repositoryOption + "\n";
                String settingsOption = mavenSettings.toAbsolutePath().normalize().toString();
                if (!current.lines().anyMatch(line -> line.trim().equals("-s")))
                    current += "-s\n" + settingsOption + "\n";
                Files.writeString(config, current);
            }
        }
    }

    private static void writeFixtureMavenSettings(Path target) throws IOException {
        Path userSettings = Path.of(System.getProperty("user.home"), ".m2", "settings.xml");
        String settings = Files.isRegularFile(userSettings) ? Files.readString(userSettings) : "<settings/>\n";
        // Keep plugin repositories so offline Maven can validate locally cached plugins,
        // but do not let host-specific artifact repositories leak into effective POMs.
        settings = settings.replaceAll("(?s)<repositories>.*?</repositories>", "");
        Files.writeString(target, settings);
    }

    private static void prepareMavenRepository(Path target, Path fixtureArtifacts, List<Path> links) throws IOException {
        Files.createDirectories(target);
        Path userRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString())).toAbsolutePath();
        if (Files.isDirectory(userRepository)) overlayRepository(userRepository, fixtureArtifacts, target, links);
        else if (Files.isDirectory(fixtureArtifacts)) copyTree(fixtureArtifacts, target);
    }

    private static void overlayRepository(Path userRepository, Path fixtureArtifacts, Path target,
                                          List<Path> links) throws IOException {
        Set<String> fixtureNames = new HashSet<>();
        if (Files.isDirectory(fixtureArtifacts)) try (Stream<Path> entries = Files.list(fixtureArtifacts)) {
            entries.forEach(path -> fixtureNames.add(path.getFileName().toString()));
        }
        try (Stream<Path> entries = Files.list(userRepository)) {
            for (Path source : entries.toList()) {
                Path destination = target.resolve(source.getFileName());
                Path fixture = fixtureArtifacts.resolve(source.getFileName());
                if (!fixtureNames.contains(source.getFileName().toString())) {
                    if (Files.isDirectory(source)) {
                        linkDirectory(source, destination);
                        links.add(destination);
                    } else Files.copy(source, destination);
                } else if (Files.isDirectory(source) && Files.isDirectory(fixture)) {
                    Files.createDirectories(destination);
                    overlayRepository(source, fixture, destination, links);
                }
            }
        }
        if (Files.isDirectory(fixtureArtifacts)) {
            try (Stream<Path> entries = Files.walk(fixtureArtifacts)) {
                for (Path source : entries.sorted().toList()) {
                    if (source.equals(fixtureArtifacts)) continue;
                    Path destination = target.resolve(fixtureArtifacts.relativize(source));
                    if (Files.isDirectory(source)) Files.createDirectories(destination);
                    else {
                        Files.createDirectories(destination.getParent());
                        Files.copy(source, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    private static void linkDirectory(Path source, Path link) throws IOException {
        try {
            Files.createSymbolicLink(link, source.toAbsolutePath());
        } catch (IOException | UnsupportedOperationException exception) {
            if (!System.getProperty("os.name", "").toLowerCase().contains("win")) throw exception;
            Process process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J",
                    link.toString(), source.toAbsolutePath().toString()).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes());
            try {
                if (process.waitFor() != 0)
                    throw new IOException("Unable to link Maven cache directory " + source + " -> " + link + ": " + output);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while linking Maven cache directory " + source, interrupted);
            }
        }
    }

    private static void deleteMavenRepository(Path root, List<Path> links) throws IOException {
        for (Path link : links) {
            if (Files.exists(link)) java.nio.file.Files.delete(link);
        }
        deleteTree(root);
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void run(Path directory, String... command) throws Exception {
        Process process = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        int code = process.waitFor();
        assertEquals(0, code, String.join(" ", command) + " failed:\n" + output);
    }

    private static Path onlyDirectory(Path root) throws IOException {
        try (Stream<Path> stream = Files.list(root)) {
            List<Path> directories = stream.filter(Files::isDirectory).toList();
            assertEquals(1, directories.size(), "Expected one CLI workspace under " + root);
            return directories.get(0);
        }
    }

    private static void copyVersionCache(Path caseDirectory, Path target) throws IOException {
        Path source = caseDirectory.resolve("versions-cache");
        if (Files.isDirectory(source)) copyTree(source, target);
    }

    private static void assertFixtureRepositoryUnchanged(Path repository) throws Exception {
        Process process = new ProcessBuilder("git", "status", "--porcelain=v1")
                .directory(repository.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertEquals(0, process.waitFor(), "Unable to inspect fixture Git status");
        assertTrue(output.isBlank(), "CLI left temporary POM changes behind:\n" + output);
    }

    private static void assertAppliedRepository(Path expectedRoot, Path repository) throws IOException {
        try (Stream<Path> paths = Files.walk(expectedRoot)) {
            for (Path expected : paths.filter(Files::isRegularFile).toList()) {
                Path relative = expectedRoot.relativize(expected);
                Path actual = repository.resolve(relative).normalize();
                assertTrue(Files.isRegularFile(actual), "Applied file is missing: " + relative);
                if (expected.getFileName().toString().endsWith(".xml")) {
                    assertEquals(xmlShape(expected), xmlShape(actual), "Applied XML differs: " + relative);
                } else {
                    assertEquals(Files.readString(expected), Files.readString(actual),
                            "Applied file differs: " + relative);
                }
            }
        }
    }

    private static String xmlShape(Path file) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Element root = factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
            return xmlShape(root);
        } catch (Exception exception) {
            throw new IOException("Unable to parse applied XML: " + file, exception);
        }
    }

    private static String xmlShape(Element element) {
        StringBuilder result = new StringBuilder("<").append(element.getNodeName());
        NamedNodeMap attributes = element.getAttributes();
        List<String> names = new java.util.ArrayList<>();
        for (int index = 0; index < attributes.getLength(); index++)
            names.add(attributes.item(index).getNodeName());
        names.sort(String::compareTo);
        for (String name : names) result.append(' ').append(name).append('=').append(element.getAttribute(name));
        result.append('>');
        List<Element> children = new java.util.ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < element.getChildNodes().getLength(); index++) {
            Node child = element.getChildNodes().item(index);
            if (child instanceof Element childElement) children.add(childElement);
            else if (child.getNodeType() == Node.TEXT_NODE) text.append(child.getTextContent());
        }
        if (children.isEmpty()) result.append(text.toString().replaceAll("\\s+", " ").trim());
        else for (Element child : children) result.append(xmlShape(child));
        return result.append("</").append(element.getNodeName()).append('>').toString();
    }

    private static void assertPlanMatches(String name, Path expectedFile, JsonNode actual, Path repository) throws IOException {
        JsonNode normalizedActual = normalize(actual);
        JsonNode expected = JSON.readTree(Files.readString(expectedFile));
        JsonNode normalizedExpected = normalizeExpected(expected, repository);
        List<String> differences = ExpectedPlanMatcher.differences(normalizedExpected, normalizedActual);
        assertTrue(differences.isEmpty(), name + " plan mismatch:\n" + String.join("\n", differences)
                + "\nActual normalized plan:\n" + normalizedActual.toPrettyString());
    }

    private static JsonNode normalizeExpected(JsonNode source, Path repository) throws IOException {
        ObjectNode expected = (ObjectNode) normalize(source);
        JsonNode items = expected.get("items");
        if (items != null && items.isArray()) {
            Map<String, Integer> pomOccurrences = new HashMap<>();
            for (JsonNode item : items) {
                String pomPath = item.path("project").path("pomPath").asText();
                Path pom = repository.resolve(pomPath).normalize();
                assertTrue(pom.startsWith(repository.toAbsolutePath().normalize()) && Files.isRegularFile(pom),
                        "Expected plan references a missing or external POM: " + pomPath);
                // Most fixtures describe a plan generated from the original
                // checkout and therefore omit the hash for convenience.  A
                // cumulative plan may contain a later item for the same POM,
                // whose hash intentionally represents the state after an
                // earlier accepted transaction edit.  Preserve such an
                // explicitly declared hash instead of replacing it with the
                // initial fixture hash.
                ObjectNode object = (ObjectNode) item;
                int occurrence = pomOccurrences.merge(pomPath, 1, Integer::sum);
                JsonNode expectedHash = object.get("pomSha256");
                boolean hashMatcher = expectedHash instanceof ObjectNode matcher
                        && matcher.size() == 1 && matcher.has("matches");
                if (!hashMatcher && (occurrence == 1 || !object.has("pomSha256")
                        || object.path("pomSha256").asText().isBlank())) {
                    object.put("pomSha256", sha256(pom));
                }
            }
        }
        return expected;
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static JsonNode normalize(JsonNode source) {
        ObjectNode plan = source.deepCopy();
        plan.remove(List.of("planId", "createdAt"));
        JsonNode repository = plan.get("repository");
        if (repository instanceof ObjectNode repo) repo.remove(List.of("path", "commitSha"));
        JsonNode items = plan.get("items");
        if (items != null && items.isArray()) {
            items.forEach(item -> {
                if (item instanceof ObjectNode object) object.remove(List.of("itemId", "baseCommitSha"));
            });
        }
        return plan;
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> stream = Files.walk(source)) {
            for (Path path : stream.sorted().toList()) {
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else { Files.createDirectories(destination.getParent()); Files.copy(path, destination); }
            }
        }
    }

}
