package pl.sca.fix.core.dotnet.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Pattern;
import pl.sca.fix.core.port.FileSystemPort;

/** Applies one guarded, formatting-preserving edit to a .NET project XML file. */
public final class DotNetProjectEditor {
    private final FileSystemPort files;
    public DotNetProjectEditor(FileSystemPort files) { this.files = files; }

    public void apply(DotNetEditRequest request) {
        String actualHash = files.sha256(request.file());
        if (request.expectedHash() != null && !request.expectedHash().equals(actualHash))
            throw new IllegalStateException("SOURCE_HASH_MISMATCH: " + request.file());
        String content = files.readText(request.file(), StandardCharsets.UTF_8);
        String updated = replace(content, request);
        files.writeAtomically(request.file(), updated.getBytes(StandardCharsets.UTF_8));
    }

    private String replace(String content, DotNetEditRequest request) {
        String oldValue = java.util.regex.Pattern.quote(request.oldValue());
        String replacement = java.util.regex.Matcher.quoteReplacement(request.newValue());
        String property = request.location().propertyName();
        if (property != null) {
            Pattern pattern = Pattern.compile("(<(?:[\\w.-]+:)?" + Pattern.quote(property) + "\\b[^>]*>\\s*)"
                    + oldValue + "(\\s*</(?:[\\w.-]+:)?" + Pattern.quote(property) + ">)", Pattern.DOTALL);
            return replaceExactly(content, pattern, "$1" + replacement + "$2", request);
        }
        String id = Pattern.quote(request.packageId());
        Pattern attribute = Pattern.compile("(<(?:[\\w.-]+:)?" + Pattern.quote(request.location().element())
                + "\\b[^>]*\\b(?:Include|Update)=\\\"" + id + "\\\"[^>]*\\bVersion=\\\")"
                + oldValue + "(\\\")", Pattern.DOTALL);
        String changed = replaceExactly(content, attribute, "$1" + replacement + "$2", request);
        if (!changed.equals(content)) return changed;
        Pattern child = Pattern.compile("(<(?:[\\w.-]+:)?" + Pattern.quote(request.location().element())
                + "\\b[^>]*\\b(?:Include|Update)=\\\"" + id + "\\\"[^>]*>.*?<Version>\\s*)"
                + oldValue + "(\\s*</Version>)", Pattern.DOTALL);
        return replaceExactly(content, child, "$1" + replacement + "$2", request);
    }

    private static String replaceExactly(String content, Pattern pattern, String replacement, DotNetEditRequest request) {
        var matcher = pattern.matcher(content);
        int count = 0;
        StringBuffer result = new StringBuffer();
        while (matcher.find()) { count++; matcher.appendReplacement(result, replacement); }
        matcher.appendTail(result);
        if (count != 1) throw new IllegalStateException("EXPECTED_SINGLE_LOCATION_NOT_FOUND: " + request.file());
        return result.toString();
    }
}
