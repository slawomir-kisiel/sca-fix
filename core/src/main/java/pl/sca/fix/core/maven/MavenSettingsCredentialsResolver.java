package pl.sca.fix.core.maven;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/** Resolves Maven repository credentials from the user's settings.xml. */
public final class MavenSettingsCredentialsResolver {
    private final Path settingsPath;

    public MavenSettingsCredentialsResolver() {
        this(Path.of(System.getProperty("user.home"), ".m2", "settings.xml"));
    }

    public MavenSettingsCredentialsResolver(Path settingsPath) {
        this.settingsPath = settingsPath.toAbsolutePath().normalize();
    }

    public Resolution resolve(List<MavenRepositorySpec> repositories) {
        List<MavenRepositorySpec> input = repositories == null ? List.of() : repositories;
        if (!Files.isRegularFile(settingsPath)) return new Resolution(input, List.of());

        Parsed parsed;
        try {
            parsed = parse();
        } catch (Exception exception) {
            return new Resolution(input, List.of("settings.xml=" + settingsPath
                    + " could not be read: " + safeMessage(exception)));
        }

        List<String> warnings = new ArrayList<>(parsed.warnings());
        List<MavenRepositorySpec> resolved = input.stream()
                .map(repository -> merge(repository, parsed.credentials(), warnings))
                .toList();
        return new Resolution(resolved, warnings);
    }

    private MavenRepositorySpec merge(MavenRepositorySpec repository,
                                      Map<String, Credentials> credentials,
                                      List<String> warnings) {
        Credentials value = credentials.get(repository.id());
        if (value == null) return repository;
        String username = repository.username() == null ? value.username() : repository.username();
        String password = repository.password() == null ? value.password() : repository.password();
        return new MavenRepositorySpec(repository.id(), repository.url(), repository.releases(),
                repository.snapshots(), username, password);
    }

    private Parsed parse() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new ErrorHandler() {
            @Override public void warning(SAXParseException exception) throws SAXParseException { throw exception; }
            @Override public void error(SAXParseException exception) throws SAXParseException { throw exception; }
            @Override public void fatalError(SAXParseException exception) throws SAXParseException { throw exception; }
        });
        var document = builder.parse(new ByteArrayInputStream(Files.readAllBytes(settingsPath)));
        Element settings = document.getDocumentElement();
        Element servers = child(settings, "servers");
        if (servers == null) return new Parsed(Map.of(), List.of());

        Map<String, Credentials> result = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        NodeList children = servers.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node node = children.item(index);
            if (!(node instanceof Element server) || !"server".equals(server.getTagName())) continue;
            String id = text(server, "id");
            if (id == null || id.isBlank()) continue;
            String username = text(server, "username");
            String password = text(server, "password");
            if (encrypted(password)) {
                warnings.add("settings.xml=" + settingsPath + " contains encrypted password for server=" + id
                        + "; credentials were not used");
                password = null;
                username = null;
            }
            if (username != null || password != null)
                result.put(id.trim(), new Credentials(username, password));
        }
        return new Parsed(Map.copyOf(result), List.copyOf(warnings));
    }

    private static Element child(Element parent, String name) {
        if (parent == null) return null;
        NodeList children = parent.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node node = children.item(index);
            if (node instanceof Element element && name.equals(element.getTagName())) return element;
        }
        return null;
    }

    private static String text(Element parent, String name) {
        Element element = child(parent, name);
        if (element == null) return null;
        String value = element.getTextContent();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean encrypted(String password) {
        return password != null && password.startsWith("{") && password.endsWith("}");
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    public record Resolution(List<MavenRepositorySpec> repositories, List<String> warnings) {
        public Resolution {
            repositories = List.copyOf(repositories == null ? List.of() : repositories);
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
        }
    }

    private record Parsed(Map<String, Credentials> credentials, List<String> warnings) { }
    private record Credentials(String username, String password) { }
}
