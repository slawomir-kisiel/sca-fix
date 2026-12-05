package pl.sca.fix.core.dotnet.parser;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import pl.sca.fix.core.dotnet.model.DotNetChangeLocation;
import pl.sca.fix.core.dotnet.model.DotNetPackageDeclaration;
import pl.sca.fix.core.dotnet.model.DotNetProjectModel;
import pl.sca.fix.core.port.FileSystemPort;

/** Parses package and property declarations without requiring an installed .NET SDK. */
public final class DotNetProjectParser {
    private final FileSystemPort files;

    public DotNetProjectParser(FileSystemPort files) {
        this.files = files;
    }

    public DotNetProjectModel parse(Path projectPath, List<Path> relatedConfigurationFiles) {
        return parse(Path.of("."), projectPath, relatedConfigurationFiles);
    }

    public DotNetProjectModel parse(Path repositoryRoot, Path projectPath, List<Path> relatedConfigurationFiles) {
        Map<String, Property> properties = new LinkedHashMap<>();
        for (Path config : relatedConfigurationFiles == null ? List.<Path>of() : relatedConfigurationFiles) {
            readProperties(repositoryRoot.resolve(config), config, properties);
        }
        List<DotNetPackageDeclaration> central = new ArrayList<>();
        for (Path config : relatedConfigurationFiles == null ? List.<Path>of() : relatedConfigurationFiles) {
            if (config.getFileName().toString().equals("Directory.Packages.props"))
                readCentralPackages(repositoryRoot.resolve(config), config, properties, central);
        }
        List<DotNetPackageDeclaration> packages = new ArrayList<>();
        readProject(repositoryRoot.resolve(projectPath), projectPath, properties, central, packages);
        return new DotNetProjectModel(projectPath, packages, properties.values().stream()
                .map(Property::location).toList());
    }

    private void readProject(Path sourcePath, Path path, Map<String, Property> properties,
                             List<DotNetPackageDeclaration> central, List<DotNetPackageDeclaration> result) {
        Document document = document(sourcePath);
        NodeList nodes = document.getDocumentElement().getElementsByTagName("PackageReference");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            String id = value(element, "Include");
            if (id == null) id = value(element, "Update");
            if (id == null) continue;
            String packageId = id;
            String expression = value(element, "Version");
            if (expression == null) expression = childText(element, "Version");
            String condition = value(element, "Condition");
            String tfm = condition == null ? null : condition;
            if (expression == null) {
                DotNetPackageDeclaration managed = central.stream().filter(item -> item.packageId().equals(packageId))
                        .findFirst().orElse(null);
                if (managed != null) { result.add(new DotNetPackageDeclaration(id, managed.version(), managed.versionExpression(),
                        condition, tfm, managed.versionLocation(), true)); continue; }
                result.add(new DotNetPackageDeclaration(id, null, null, condition, tfm,
                        new DotNetChangeLocation(path, "PackageReference", null, condition), false));
                continue;
            }
            result.add(declaration(path, "PackageReference", id, expression, condition, tfm, properties, false));
        }
    }

    private void readCentralPackages(Path sourcePath, Path path, Map<String, Property> properties,
                                     List<DotNetPackageDeclaration> result) {
        Document document = document(sourcePath);
        NodeList nodes = document.getDocumentElement().getElementsByTagName("PackageVersion");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            String id = value(element, "Include");
            if (id == null) id = value(element, "Update");
            String expression = value(element, "Version");
            if (id != null && expression != null)
                result.add(declaration(path, "PackageVersion", id, expression, value(element, "Condition"), null,
                        properties, true));
        }
    }

    private DotNetPackageDeclaration declaration(Path path, String element, String id, String expression,
                                                 String condition, String tfm, Map<String, Property> properties,
                                                 boolean central) {
        String propertyName = propertyName(expression);
        String version = propertyName == null ? expression : properties.get(propertyName) == null
                ? null : properties.get(propertyName).value();
        DotNetChangeLocation location = propertyName != null && properties.containsKey(propertyName)
                ? properties.get(propertyName).location() : new DotNetChangeLocation(path, element, propertyName, condition);
        return new DotNetPackageDeclaration(id, version, expression, condition, tfm, location, central);
    }

    private void readProperties(Path sourcePath, Path path, Map<String, Property> properties) {
        if (!path.getFileName().toString().equals("Directory.Build.props")
                && !path.getFileName().toString().equals("Directory.Packages.props")) return;
        Document document = document(sourcePath);
        Element root = document.getDocumentElement();
        NodeList groups = root.getElementsByTagName("PropertyGroup");
        for (int i = 0; i < groups.getLength(); i++) {
            NodeList children = groups.item(i).getChildNodes();
            for (int j = 0; j < children.getLength(); j++) {
                if (!(children.item(j) instanceof Element property)) continue;
                String value = property.getTextContent();
                if (value != null && !value.isBlank()) properties.put(property.getTagName(),
                        new Property(value.trim(), new DotNetChangeLocation(path, property.getTagName(), property.getTagName(),
                                value(property.getParentNode() instanceof Element parent ? parent : root, "Condition"))));
            }
        }
    }

    private static String propertyName(String expression) {
        if (expression == null || !expression.startsWith("$(") || !expression.endsWith(")")) return null;
        return expression.substring(2, expression.length() - 1);
    }

    private static String value(Element element, String attribute) {
        String value = element.getAttribute(attribute);
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String childText(Element element, String name) {
        NodeList children = element.getElementsByTagName(name);
        return children.getLength() == 0 ? null : children.item(0).getTextContent().trim();
    }

    private Document document(Path path) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(files.readBytes(path)));
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to parse .NET XML " + path, exception);
        }
    }

    private record Property(String value, DotNetChangeLocation location) { }
}
