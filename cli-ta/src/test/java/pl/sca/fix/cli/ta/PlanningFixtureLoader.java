package pl.sca.fix.cli.ta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Discovers and validates source-controlled full-CLI planning fixtures. */
final class PlanningFixtureLoader {
    private static final ObjectMapper JSON = new ObjectMapper();

    private PlanningFixtureLoader() { }

    static List<FixtureCase> discover(Path casesRoot, String selector) throws IOException {
        Path root = casesRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new IOException("Fixture directory does not exist: " + root);
        List<FixtureCase> all = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path manifest : files.filter(path -> path.getFileName().toString().equals("case.json"))
                    .sorted().toList()) {
                all.add(read(root, manifest));
            }
        }
        if (all.isEmpty()) throw new IOException("No case.json files found under " + root);
        String selected = selector == null ? "" : selector.trim().replace('\\', '/');
        List<FixtureCase> matching = all.stream().filter(item -> selected.isEmpty()
                || item.relativePath().equals(selected)
                || item.relativePath().startsWith(selected + "/")
                || item.directory().getFileName().toString().equals(selected)
                || segments(item.relativePath()).contains(selected)).toList();
        if (matching.isEmpty()) {
            throw new IOException("No CLI acceptance case matches '" + selected + "'. Available cases: "
                    + all.stream().map(FixtureCase::relativePath).sorted().toList());
        }
        return matching.stream().sorted(Comparator.comparing(FixtureCase::relativePath)).toList();
    }

    private static FixtureCase read(Path root, Path manifest) throws IOException {
        Path directory = manifest.getParent().toAbsolutePath().normalize();
        JsonNode definition;
        try {
            definition = JSON.readTree(Files.readAllBytes(manifest));
        } catch (RuntimeException exception) {
            throw new IOException("Invalid case.json: " + manifest + " (" + exception.getMessage() + ")", exception);
        }
        if (definition == null || !definition.isObject()) throw new IOException("case.json must be an object: " + manifest);
        String name = text(definition, "name", directory.getFileName().toString());
        Path configuration = resolve(directory, text(definition, "configuration", null), "configuration",
                manifest, root.getParent());
        Path expected = resolve(directory, text(definition, "expectedPlan", null), "expectedPlan", manifest, directory);
        Path report = resolve(directory, text(definition, "report", "report.json"), "report", manifest, directory);
        Path repository = resolve(directory, text(definition, "repository", "repository"), "repository", manifest, directory);
        Path applyExpectedRepository = optionalDirectory(directory, definition.get("applyExpectedRepository"),
                "applyExpectedRepository", manifest);
        List<String> projects = strings(definition.get("projects"), manifest);
        requireFile(configuration, "configuration", manifest);
        requireFile(expected, "expectedPlan", manifest);
        requireFile(report, "report", manifest);
        if (!Files.isDirectory(repository)) throw new IOException("repository directory is missing: " + repository);
        if (!Files.isRegularFile(repository.resolve("pom.xml")))
            throw new IOException("repository/pom.xml is missing: " + manifest);
        if (name.isBlank()) throw new IOException("case name must not be blank: " + manifest);
        return new FixtureCase(name, root.relativize(directory).toString().replace('\\', '/'), directory,
                configuration, expected, report, repository, projects, applyExpectedRepository);
    }

    private static String text(JsonNode node, String key, String fallback) throws IOException {
        JsonNode value = node.get(key);
        if (value == null && fallback != null) return fallback;
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IOException("case.json requires non-blank string '" + key + "'");
        return value.asText();
    }

    private static List<String> strings(JsonNode value, Path manifest) throws IOException {
        if (value == null || value.isNull()) return List.of();
        if (value.isTextual()) return List.of(value.asText());
        if (!value.isArray() || value.isEmpty()) throw new IOException("case.json 'projects' must be a string or non-empty array: " + manifest);
        List<String> projects = new ArrayList<>();
        for (JsonNode project : value) {
            if (!project.isTextual() || project.asText().isBlank())
                throw new IOException("case.json 'projects' entries must be non-blank strings: " + manifest);
            projects.add(project.asText());
        }
        return List.copyOf(projects);
    }

    private static Path resolve(Path directory, String value, String field, Path manifest, Path allowedBase)
            throws IOException {
        Path path;
        try {
            Path supplied = Path.of(value);
            if (supplied.isAbsolute()) throw new IOException("case.json '" + field + "' must be relative: " + manifest);
            path = directory.resolve(supplied).normalize();
        } catch (RuntimeException exception) {
            throw new IOException("Invalid case.json path '" + field + "' in " + manifest, exception);
        }
        if (!path.startsWith(allowedBase)) throw new IOException("case.json '" + field + "' escapes its allowed root: " + manifest);
        return path;
    }

    private static void requireFile(Path path, String field, Path manifest) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("case.json '" + field + "' file is missing: " + manifest + " -> " + path);
    }

    private static Path optionalDirectory(Path directory, JsonNode value, String field, Path manifest) throws IOException {
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.asText().isBlank())
            throw new IOException("case.json '" + field + "' must be a non-blank string: " + manifest);
        Path path = directory.resolve(value.asText()).normalize();
        if (!path.startsWith(directory) || !Files.isDirectory(path))
            throw new IOException("case.json '" + field + "' directory is missing or escapes fixture: " + manifest);
        return path;
    }

    private static List<String> segments(String path) {
        return List.of(path.split("/"));
    }

    record FixtureCase(String name, String relativePath, Path directory, Path configuration,
                       Path expectedPlan, Path report, Path repository, List<String> projects,
                       Path applyExpectedRepository) { }
}
