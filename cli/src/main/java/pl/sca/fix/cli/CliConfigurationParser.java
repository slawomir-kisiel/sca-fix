package pl.sca.fix.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VersionMatch;
import pl.sca.fix.core.plan.ValidateChange;
import pl.sca.fix.core.plan.PlanSkipRule;
import pl.sca.fix.core.plan.ParentPropertyOverrideStrategy;
import pl.sca.fix.core.plan.AmbiguousStrategy;
import pl.sca.fix.core.plan.ManagedExternalProjectRules;
import pl.sca.fix.core.pipeline.BuildPlatform;

/** Parses and validates CLI configuration without starting any external process. */
public final class CliConfigurationParser {
    private static final Logger LOG = LoggerFactory.getLogger(CliConfigurationParser.class);
    private static final Set<String> LIST_KEYS = Set.of(
            "projects", "skip-projects", "folders", "skip-folders", "disable-strategy", "skip-libraries", "custom-update-level",
            "cve-override-custom-update-level", "version-pattern",
            "cve-override-version-pattern", "reject-pattern",
            "cve-override-reject-pattern", "managed-external-projects");
    private static final Set<String> KNOWN = Set.of("schemaVersion", "repository", "projects", "report-source", "report-input",
            "report-output", "plan", "update-level", "ambiguous-strategy", "version-info-ttl",
            "ignore-local-changes", "commit", "push", "override-review", "repair", "workspace-root", "poms-root",
            "reportAvailable", "apply", "skip-projects", "folders", "skip-folders", "disable-strategy", "skip-libraries", "cve-override-update-level", "verbose", "proxy-host", "proxy-port", "proxy-username", "proxy-password",
            "nvd-api-key", "nvd-api-server-id", "oss-index-server-id", "dependency-check-version", "report-format",
            "custom-update-level", "cve-override-custom-update-level",
            "version-pattern", "cve-override-version-pattern",
            "reject-pattern", "cve-override-reject-pattern",
            "managed-external-projects",
            "parent-property-override-strategy", "threads", "result", "pushBranch", "branch", "pushMode", "platform",
            "commit-message-pattern", "version-match", "validate-change");
    private static final Set<String> CONFIG_KEYS = new HashSet<>(KNOWN);
    static { CONFIG_KEYS.add("updateAll"); }
    private static final Map<String, String> CONFIG_ALIASES = Map.ofEntries(
            Map.entry("updateLevel", "update-level"), Map.entry("ambiguousStrategy", "ambiguous-strategy"),
            Map.entry("versionInfoTtl", "version-info-ttl"), Map.entry("ignoreLocalChanges", "ignore-local-changes"),
            Map.entry("overrideReview", "override-review"), Map.entry("workspaceRoot", "workspace-root"),
            Map.entry("pomsRoot", "poms-root"), Map.entry("reportAvailable", "reportAvailable"),
            Map.entry("reportSource", "report-source"), Map.entry("reportInput", "report-input"),
            Map.entry("reportOutput", "report-output"),
            Map.entry("proxyHost", "proxy-host"), Map.entry("proxyPort", "proxy-port"),
            Map.entry("proxyUsername", "proxy-username"), Map.entry("proxyPassword", "proxy-password"),
            Map.entry("disableStrategy", "disable-strategy"), Map.entry("disabledStrategies", "disable-strategy"),
            Map.entry("skipProjects", "skip-projects"), Map.entry("folders", "folders"),
            Map.entry("skipFolders", "skip-folders"),
            Map.entry("skipLibraries", "skip-libraries"), Map.entry("cveOverrideUpdateLevel", "cve-override-update-level"),
            Map.entry("customUpdateLevels", "custom-update-level"),
            Map.entry("cveOverrideCustomUpdateLevels", "cve-override-custom-update-level"),
            Map.entry("versionPatterns", "version-pattern"),
            // PipelineConfiguration writes the component field name to workspace config.
            Map.entry("updateLevelPatterns", "version-pattern"),
            Map.entry("cveOverrideVersionPatterns", "cve-override-version-pattern"),
            // PipelineConfiguration serializes the canonical field name. Keep it
            // accepted when a workspace is resumed with --continue.
            Map.entry("cveOverrideUpdateLevelPatterns", "cve-override-version-pattern"),
            Map.entry("rejectPatterns", "reject-pattern"),
            Map.entry("cveOverrideRejectPatterns", "cve-override-reject-pattern"),
            Map.entry("managedExternalProjects", "managed-external-projects"),
            Map.entry("nvdApiKey", "nvd-api-key"), Map.entry("nvdApiServerId", "nvd-api-server-id"),
            Map.entry("ossIndexServerId", "oss-index-server-id"), Map.entry("dependencyCheckVersion", "dependency-check-version"),
            Map.entry("reportFormat", "report-format"),
            Map.entry("parentPropertyOverrideStrategy", "parent-property-override-strategy"),
            Map.entry("threads", "threads"), Map.entry("resultMode", "result"), Map.entry("pushBranch", "push"),
            Map.entry("branch", "branch"),
            Map.entry("pushMode", "push"),
            Map.entry("updateAll", "updateAll"),
            Map.entry("commitMessagePattern", "commit-message-pattern"),
            Map.entry("versionMatch", "version-match"),
            Map.entry("validateChange", "validate-change"));
    private static final Set<String> BOOLEAN = Set.of("ignore-local-changes", "commit", "override-review", "repair", "apply", "updateAll");
    private final ObjectMapper mapper = new ObjectMapper();

    public CliConfiguration parse(String... arguments) {
        List<String> args = List.of(arguments == null ? new String[0] : arguments);
        if (args.isEmpty()) error("MISSING_COMMAND", null, "A command is required: scan, override-review or apply");
        CliCommand command = command(args.get(0));
        Map<String, Object> values = defaults();
        int index = 1;
        ScanMode mode = ScanMode.NEW;
        String workspaceId = null;
        String configFile = null;
        boolean help = false;
        boolean transitionModeSeen = false;
        boolean workspaceOptionSeen = false;
        Map<String, Object> cliValues = new LinkedHashMap<>();
        while (index < args.size()) {
            String token = args.get(index++);
            if (token.equals("--help") || token.equals("-h")) { help = true; continue; }
            if (token.equals("--verbose")) { cliValues.put("verbose", true); continue; }
            if (token.startsWith("--verbose=")) {
                cliValues.put("verbose", booleanValue("verbose", token.substring("--verbose=".length())));
                continue;
            }
            if (token.equals("--continue") || token.equals("--restart")) {
                if (transitionModeSeen) error("MODE_CONFLICT", token, "--continue and --restart are mutually exclusive");
                if (command == CliCommand.APPLY) error("MODE_NOT_ALLOWED", token, "Apply does not accept scan mode options");
                if (index >= args.size()) error("MISSING_VALUE", token, "Workspace ID is required");
                mode = token.equals("--continue") ? ScanMode.CONTINUE : ScanMode.RESTART;
                transitionModeSeen = true;
                workspaceId = args.get(index++);
                continue;
            }
            if (!token.startsWith("--")) error("UNKNOWN_ARGUMENT", token, "Unknown argument: " + token);
            String name = token.substring(2);
            String inline = null;
            int equals = name.indexOf('=');
            if (equals >= 0) { inline = name.substring(equals + 1); name = name.substring(0, equals); }
            if (name.equals("config")) {
                configFile = value(token, inline, args, index); if (inline == null) index++;
                continue;
            }
            if (name.equals("workspace")) {
                workspaceOptionSeen = true;
                workspaceId = value(token, inline, args, index); if (inline == null) index++;
                continue;
            }
            String key = name;
            if (key.equals("update-all")) key = "updateAll";
            if (key.equals("no-ignore-local-changes")) { cliValues.put("ignore-local-changes", false); continue; }
            if (!KNOWN.contains(key) && !name.equals("update-all"))
                error("UNKNOWN_ARGUMENT", token, "Unknown argument: " + token);
            if (BOOLEAN.contains(key)) {
                cliValues.put(key, inline == null ? true : booleanValue(key, inline));
            } else {
                String value = value(token, inline, args, index); if (inline == null) index++;
                mergeValue(cliValues, key, value);
            }
        }
        if (workspaceId != null && (mode == ScanMode.CONTINUE || command == CliCommand.APPLY)) {
            String workspaceRoot = String.valueOf(cliValues.getOrDefault("workspace-root", values.get("workspace-root")));
            mergeWorkspace(values, workspaceId, workspaceRoot);
        }
        if (configFile != null) mergeFile(values, Path.of(configFile));
        mergeValues(values, cliValues);
        // A publication request always includes apply and commit.
        if (hasPush(values)) {
            values.put("commit", true);
            values.put("apply", true);
        } else if (bool(values, "commit")) {
            values.put("apply", true);
        }
        // A scan result is persisted in the workspace configuration so that a
        // continued scan can reproduce the original invocation.  It is not an
        // input to apply, however, and must not make applying that workspace
        // fail validation.  Keep an explicitly supplied --result visible so
        // that the command-specific validation can still reject it.
        if (command == CliCommand.APPLY && !cliValues.containsKey("result")) {
            values.remove("result");
        }
        // The scan snapshot may persist apply=true.  The apply command is
        // already an apply operation, so an inherited value must not be
        // rejected as if --apply had been supplied to a non-scan command.
        // Keep an explicitly supplied --apply visible for command validation.
        if (command == CliCommand.APPLY && !cliValues.containsKey("apply")) {
            values.remove("apply");
        }
        values.put("cve-override-update-level", resolvedCveOverrideUpdateLevel(values, cliValues));
        if (command == CliCommand.SCAN && mode == ScanMode.CONTINUE
                && string(values, "report-source") == null && bool(values, "reportAvailable")) {
            values.put("report-source", "file");
            values.put("report-input", Path.of(string(values, "workspace-root"), workspaceId, "report.json").toString());
        }
        if (help) return null;
        validate(command, mode, workspaceId, workspaceOptionSeen, values);
        return build(command, mode, workspaceId, configFile, values);
    }

    private CliConfiguration build(CliCommand command, ScanMode mode, String workspaceId,
                                   String configFile, Map<String, Object> v) {
        return new CliConfiguration(command, mode, workspaceId, string(v, "repository"), listOrEmpty(v.get("projects")),
                string(v, "report-source"), string(v, "report-input"), string(v, "report-output"),
                string(v, "plan"), enumValue(UpdateLevel.class, string(v, "update-level"), "update-level"),
                string(v, "ambiguous-strategy"), string(v, "version-info-ttl"), bool(v, "ignore-local-changes"),
                bool(v, "commit"), pushBranch(v), bool(v, "override-review"), configFile,
                Path.of(string(v, "workspace-root")), Path.of(string(v, "poms-root")), bool(v, "verbose"),
                string(v, "proxy-host"), integer(v, "proxy-port"), string(v, "proxy-username"),
                string(v, "proxy-password"), bool(v, "apply"), listOrEmpty(v.get("disable-strategy")), listOrEmpty(v.get("skip-libraries")),
                enumValue(UpdateLevel.class, string(v, "cve-override-update-level"), "cve-override-update-level"),
                string(v, "nvd-api-key"), string(v, "nvd-api-server-id"), string(v, "oss-index-server-id"),
                string(v, "dependency-check-version"), string(v, "report-format"),
                enumValue(ParentPropertyOverrideStrategy.class,
                        string(v, "parent-property-override-strategy"), "parent-property-override-strategy"),
                positiveInteger(v, "threads"), v.containsKey("result")
                        ? enumValue(CliResultMode.class, string(v, "result"), "result") : CliResultMode.SUCCESS,
                bool(v, "updateAll"), listOrEmpty(v.get("custom-update-level")),
                listOrEmpty(v.get("cve-override-custom-update-level")),
                listOrEmpty(v.get("version-pattern")),
                listOrEmpty(v.get("cve-override-version-pattern")),
                listOrEmpty(v.get("managed-external-projects")),
                enumValue(BuildPlatform.class, string(v, "platform"), "platform"),
                listOrEmpty(v.get("reject-pattern")), listOrEmpty(v.get("cve-override-reject-pattern")),
                string(v, "branch") == null ? pushBranch(v) : string(v, "branch"), pushMode(v),
                string(v, "commit-message-pattern"), bool(v, "repair"),
                enumValue(VersionMatch.class, string(v, "version-match"), "version-match"),
                enumValue(ValidateChange.class, string(v, "validate-change"), "validate-change"),
                listOrEmpty(v.get("skip-projects")), listOrEmpty(v.get("folders")), listOrEmpty(v.get("skip-folders")));
    }

    private void validate(CliCommand command, ScanMode mode, String workspaceId, boolean workspaceOptionSeen, Map<String, Object> v) {
        if (bool(v, "repair")) {
            if (command != CliCommand.SCAN) error("REPAIR_NOT_ALLOWED", "repair", "--repair is available only for scan");
            return;
        }
        if (command == CliCommand.APPLY && v.containsKey("result"))
            error("OPTION_NOT_APPLICABLE", "result", "--result is available only for scan and override-review");
        proxy(v);
        validatePush(v, command);
        try { CommitMessageRenderer.validate(string(v, "commit-message-pattern")); }
        catch (IllegalArgumentException exception) {
            error("INVALID_VALUE", "commit-message-pattern", exception.getMessage());
        }
        try { AmbiguousStrategy.parse(string(v, "ambiguous-strategy")); }
        catch (IllegalArgumentException exception) {
            error("INVALID_VALUE", "ambiguous-strategy", "Supported values: ALL, SKIP, COMMON_SOURCE");
        }
        try { enumValue(VersionMatch.class, string(v, "version-match"), "version-match"); }
        catch (IllegalArgumentException exception) {
            error("INVALID_VALUE", "version-match", "Supported values: EXACT, IGNORE");
        }
        try { enumValue(ValidateChange.class, string(v, "validate-change"), "validate-change"); }
        catch (IllegalArgumentException exception) {
            error("INVALID_VALUE", "validate-change", "Supported values: ALWAYS, NEVER");
        }
        try { PlanSkipRule.parseAll(listOrEmpty(v.get("skip-libraries"))); }
        catch (IllegalArgumentException exception) { error("INVALID_VALUE", "skip-libraries", exception.getMessage()); }
        try {
            CustomUpdateLevelRules.parse(listOrEmpty(v.get("custom-update-level")));
            CustomUpdateLevelRules.parse(listOrEmpty(v.get("cve-override-custom-update-level")));
            UpdateLevelPatternRules.parse(listOrEmpty(v.get("version-pattern")));
            UpdateLevelPatternRules.parse(listOrEmpty(v.get("cve-override-version-pattern")));
            pl.sca.fix.core.plan.RejectPatternRules.parse(listOrEmpty(v.get("reject-pattern")));
            pl.sca.fix.core.plan.RejectPatternRules.parse(listOrEmpty(v.get("cve-override-reject-pattern")));
            ManagedExternalProjectRules.parse(listOrEmpty(v.get("managed-external-projects")));
        } catch (IllegalArgumentException exception) {
            error("INVALID_VALUE", "custom-update-level", exception.getMessage());
        }
        if (command != CliCommand.SCAN && bool(v, "apply"))
            error("APPLY_NOT_ALLOWED", "apply", "--apply is available only for scan");
        if (!listOrEmpty(v.get("disable-strategy")).isEmpty()
                && command != CliCommand.APPLY && !(command == CliCommand.SCAN && bool(v, "apply")))
            error("DISABLE_STRATEGY_NOT_ALLOWED", "disable-strategy", "--disable-strategy is available only for apply or scan --apply");
        if (command == CliCommand.SCAN && bool(v, "apply") && string(v, "plan") != null)
            error("PLAN_NOT_ALLOWED", "plan", "scan --apply uses the plan generated by the pipeline");
        if (command == CliCommand.SCAN && workspaceOptionSeen) {
            error("WORKSPACE_MODE_REQUIRED", "workspace", "Scan workspace requires --continue or --restart");
        }
        if ((mode != ScanMode.NEW) && (workspaceId == null || workspaceId.isBlank())) error("WORKSPACE_REQUIRED", "workspace", "Workspace ID is required");
        if (command == CliCommand.APPLY) {
            boolean hasPlan = v.containsKey("plan") && string(v, "plan") != null;
            boolean hasWorkspace = workspaceId != null;
            if (hasPlan == hasWorkspace) error("PLAN_SOURCE_CONFLICT", "plan", "Apply requires exactly one of --plan or --workspace");
            if (hasPush(v) && bool(v, "ignore-local-changes")) error("PUSH_WITH_IGNORED_CHANGES", "push", "Push is blocked with ignore-local-changes");
            return;
        }
        if (command == CliCommand.OVERRIDE_REVIEW) {
            if (v.get("report-input") != null || v.get("report-source") != null) error("REPORT_NOT_ALLOWED", "report-input", "OverrideReview does not accept a report");
            return;
        }
        boolean reportOptional = command == CliCommand.SCAN
                && (bool(v, "updateAll") || bool(v, "override-review"));
        if (!reportOptional) {
            String source = string(v, "report-source");
            if (source == null) error("REPORT_REQUIRED", "report-source", "Scan requires a report source");
            if (source.equals("file") && string(v, "report-input") == null) error("REPORT_INPUT_REQUIRED", "report-input", "File report source requires report input");
            if (!Set.of("file", "owasp").contains(source)) error("INVALID_REPORT_SOURCE", "report-source", "Unsupported report source: " + source);
        }
        if (hasPush(v) && bool(v, "ignore-local-changes")) error("PUSH_WITH_IGNORED_CHANGES", "push", "Push is blocked with ignore-local-changes");
        validatePush(v, command);
    }

    private Map<String, Object> defaults() {
        Map<String, Object> values = new HashMap<>();
        values.put("repository", ".");
        values.put("projects", List.of()); values.put("update-level", "MINOR");
        values.put("ambiguous-strategy", "ALL"); values.put("version-info-ttl", "R1d,S10m");
        values.put("ignore-local-changes", false); values.put("commit", false); values.put("override-review", false);
        values.put("repair", false);
        values.put("parent-property-override-strategy", "DEEPEST_PARENT");
        values.put("verbose", false); values.put("workspace-root", "target/scafix/workspaces"); values.put("poms-root", "target/scafix/poms");
        values.put("threads", 1);
        values.put("updateAll", false);
        values.put("platform", "MAVEN");
        values.put("version-match", "EXACT");
        values.put("validate-change", "NEVER");
        return values;
    }

    private void mergeWorkspace(Map<String, Object> values, String id, String workspaceRoot) {
        Path file = Path.of(workspaceRoot, id, "config.json");
        if (!Files.exists(file)) error("WORKSPACE_CONFIG_NOT_FOUND", "workspace", "Workspace config not found: " + file);
        mergeJson(values, file, "workspace");
    }

    private void mergeFile(Map<String, Object> values, Path file) {
        if (!Files.exists(file)) error("CONFIG_NOT_FOUND", "config", "Config file not found: " + file);
        mergeJson(values, file, "config");
    }

    private void mergeJson(Map<String, Object> values, Path file, String source) {
        try {
            JsonNode root = mapper.readTree(Files.readString(file));
            if (!root.isObject()) error("CONFIG_INVALID", "config", "Config must be a JSON object: " + file);
            root.fieldNames().forEachRemaining(name -> {
                String key = CONFIG_ALIASES.getOrDefault(name, name);
                if (!CONFIG_KEYS.contains(key)) error("UNKNOWN_CONFIG_KEY", name, "Unknown config key: " + name);
            });
            root.fields().forEachRemaining(entry -> {
                String key = CONFIG_ALIASES.getOrDefault(entry.getKey(), entry.getKey());
                if (!key.equals("schemaVersion")) {
                    Object value = jsonValue(entry.getValue());
                    mergeValue(values, key, value);
                    if (key.equals("cve-override-update-level")) values.put("__" + source + "-cve-override-update-level", value);
                    if (key.equals("update-level")) values.put("__" + source + "-update-level", value);
                }
            });
        } catch (IOException exception) { error("CONFIG_INVALID", "config", "Unable to read config: " + file); }
    }

    private static String resolvedCveOverrideUpdateLevel(Map<String, Object> values, Map<String, Object> cliValues) {
        Object explicitCve = cliValues.get("cve-override-update-level");
        if (explicitCve != null) return String.valueOf(explicitCve);
        Object configCve = values.get("__config-cve-override-update-level");
        if (configCve != null) return String.valueOf(configCve);
        Object workspaceCve = values.get("__workspace-cve-override-update-level");
        if (workspaceCve != null) return String.valueOf(workspaceCve);
        Object explicitUpdate = cliValues.get("update-level");
        if (explicitUpdate != null) return String.valueOf(explicitUpdate);
        Object configUpdate = values.get("__config-update-level");
        if (configUpdate != null) return String.valueOf(configUpdate);
        Object workspaceUpdate = values.get("__workspace-update-level");
        if (workspaceUpdate != null) return String.valueOf(workspaceUpdate);
        return "PATCH";
    }

    private Object jsonValue(JsonNode node) {
        if (node.isNull()) return null;
        if (node.isArray()) { List<String> result = new ArrayList<>(); node.forEach(item -> result.add(item.asText())); return result; }
        if (node.isBoolean()) return node.booleanValue();
        return node.asText();
    }

    private static CliCommand command(String value) { try { return CliCommand.valueOf(value.toUpperCase().replace('-', '_')); } catch (Exception e) { throw new CliConfigException("UNKNOWN_COMMAND", value, "Unknown command: " + value); } }
    private static String value(String token, String inline, List<String> args, int index) { if (inline != null) return inline; if (index >= args.size() || args.get(index).startsWith("--")) error("MISSING_VALUE", token, "Value is required for " + token); return args.get(index); }
    private static String string(Map<String, Object> v, String key) { Object value = v.get(key); return value == null ? null : String.valueOf(value); }
    private static String pushBranch(Map<String, Object> values) {
        String branch = string(values, "pushBranch");
        if (branch == null) {
            String push = string(values, "push");
            if (push != null && !List.of("no-force", "force", "force-with-lease", "true", "false").contains(push.toLowerCase()))
                branch = push;
        }
        return branch == null || branch.isBlank() || branch.equalsIgnoreCase("false") ? null : branch;
    }
    private static String pushMode(Map<String, Object> values) {
        String value = string(values, "push");
        if (value == null || value.isBlank() || value.equalsIgnoreCase("false")) return null;
        if (List.of("no-force", "force", "force-with-lease").contains(value.toLowerCase())) return value.toLowerCase();
        return "no-force";
    }
    private static Integer integer(Map<String, Object> v, String key) {
        String value = string(v, key);
        if (value == null || value.isBlank()) return null;
        try { return Integer.valueOf(value); }
        catch (NumberFormatException exception) { error("INVALID_VALUE", key, "Invalid integer: " + value); return null; }
    }
    private static int positiveInteger(Map<String, Object> v, String key) {
        Integer value = integer(v, key);
        if (value == null || value < 1) error("INVALID_VALUE", key, "Value must be a positive integer");
        return value;
    }
    private static void proxy(Map<String, Object> v) {
        String host = string(v, "proxy-host");
        Integer port = integer(v, "proxy-port");
        boolean any = host != null || port != null || string(v, "proxy-username") != null || string(v, "proxy-password") != null;
        if (!any) return;
        if (host == null || port == null) error("PROXY_CONFIGURATION_INVALID", "proxy", "Proxy requires both proxy-host and proxy-port");
        if (port < 1 || port > 65535) error("PROXY_CONFIGURATION_INVALID", "proxy-port", "Proxy port out of range");
        if (string(v, "proxy-password") != null && string(v, "proxy-username") == null)
            error("PROXY_CONFIGURATION_INVALID", "proxy-username", "Proxy password requires proxy username");
    }
    private static boolean hasPush(Map<String, Object> values) {
        String branch = string(values, "push");
        return branch != null && !branch.isBlank() && !branch.equalsIgnoreCase("false");
    }
    private static void validatePush(Map<String, Object> values, CliCommand command) {
        String push = string(values, "push");
        if (push == null || push.isBlank() || push.equalsIgnoreCase("false")) return;
        if (!List.of("no-force", "force", "force-with-lease").contains(push.toLowerCase())) {
            if (command == CliCommand.APPLY && "branch".equalsIgnoreCase(push))
                error("PUSH_REQUIRES_COMMIT", "push", "Push requires commit");
        }
    }
    private static boolean bool(Map<String, Object> v, String key) { return Boolean.parseBoolean(String.valueOf(v.getOrDefault(key, false))); }
    private static boolean booleanValue(String key, String value) { if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) error("INVALID_BOOLEAN", key, "Invalid boolean: " + value); return Boolean.parseBoolean(value); }
    private static void mergeValues(Map<String, Object> target, Map<String, Object> source) {
        source.forEach((key, value) -> mergeValue(target, key, value));
    }

    private static void mergeValue(Map<String, Object> target, String key, Object value) {
        if (!LIST_KEYS.contains(key)) {
            target.put(key, value);
            return;
        }
        List<String> incoming = listOrEmpty(value);
        if (incoming.isEmpty()) return;

        Object existingValue = target.get(key);
        List<String> existing = existingValue == null ? List.of() : listOrEmpty(existingValue);
        if (key.equals("projects") && existing.size() == 1 && existing.get(0).equals("*")) {
            target.put(key, incoming);
            return;
        }

        List<String> merged = new ArrayList<>(existing);
        for (String item : incoming) {
            if (!merged.contains(item)) merged.add(item);
        }
        target.put(key, List.copyOf(merged));
    }

    private static List<String> list(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).map(String::trim).filter(s -> !s.isBlank()).toList();
        }
        if (value == null) return List.of("*");
        return Arrays.stream(String.valueOf(value).split(","))
                .map(String::trim).filter(s -> !s.isBlank()).toList();
    }
    private static List<String> listOrEmpty(Object value) { if (value == null) return List.of(); return list(value); }
    private static <T extends Enum<T>> T enumValue(Class<T> type, String value, String parameter) { try { return Enum.valueOf(type, value == null ? "MINOR" : value.toUpperCase()); } catch (Exception e) { error("INVALID_VALUE", parameter, "Invalid value: " + value); return null; } }
    private static void error(String code, String parameter, String message) { throw new CliConfigException(code, parameter, message); }
}
