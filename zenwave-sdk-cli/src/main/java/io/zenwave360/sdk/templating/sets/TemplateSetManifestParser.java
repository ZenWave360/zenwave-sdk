package io.zenwave360.sdk.templating.sets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Parses and validates {@code zenwave-templates.yml}, collecting all errors into one {@link TemplateSetException}.
 * Checks that need the filesystem/classpath (templates found, extends, slots, remove) are done by later stages.
 */
public final class TemplateSetManifestParser {

    private static final Logger log = LoggerFactory.getLogger(TemplateSetManifestParser.class);
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Set<String> TOP_KEYS = keys("name", "description", "requires", "partials", "helpers", "include", "options", "generators");
    private static final Set<String> OPTION_KEYS = keys("type", "default", "required", "description", "values");
    private static final Set<String> SECTION_KEYS = keys("plugin", "extends", "options", "remove", "types", "formatters", "helpers", "templates");
    private static final Set<String> ENTRY_KEYS = keys("slot", "forEach", "as", "template", "target", "when", "format", "overwrite", "raw");

    private static Set<String> keys(String... keys) {
        return new LinkedHashSet<>(List.of(keys));
    }

    private TemplateSetManifestParser() {
    }

    /**
     * @param yaml       manifest content
     * @param source     human readable source (path/url), used in error messages
     * @param sdkVersion running SDK version, checked against {@code requires.zenwave-sdk}; null (unknown) only checks the
     *                   range syntax and warns that the requirement was not checked
     */
    public static TemplateSetManifest parse(String yaml, String source, String sdkVersion) {
        JsonNode root;
        try {
            root = YAML.readTree(yaml);
        } catch (Exception e) {
            throw new TemplateSetException("template set '?' (" + source + "): manifest: cannot parse YAML: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw new TemplateSetException("template set '?' (" + source + "): manifest: must be a YAML mapping");
        }
        return new Parser(source, sdkVersion).parse(root);
    }

    /** {@code include} value: a list of non-blank strings (a single string is accepted). */
    static List<String> includeRefs(JsonNode node, java.util.function.BiConsumer<String, String> errors) {
        List<String> refs = new ArrayList<>();
        if (node == null || node.isNull()) {
            return refs;
        }
        if (node.isTextual()) {
            node = YAML.createArrayNode().add(node.asText());
        }
        if (!node.isArray()) {
            errors.accept("include", "must be a list of template set references");
            return refs;
        }
        for (int i = 0; i < node.size(); i++) {
            JsonNode item = node.get(i);
            if (!item.isTextual() || item.asText().isBlank()) {
                errors.accept("include[" + i + "]", "must be a non-blank string");
            } else {
                refs.add(item.asText().trim());
            }
        }
        return refs;
    }

    /** Top-level {@code include} of a manifest text, without validating anything else (included manifests are optional and only used for this). */
    static List<String> readIncludes(String yaml, String source) {
        JsonNode root;
        try {
            root = YAML.readTree(yaml);
        } catch (Exception e) {
            throw new TemplateSetException("included template set (" + source + "): manifest: cannot parse YAML: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            return new ArrayList<>();
        }
        List<String> problems = new ArrayList<>();
        List<String> refs = includeRefs(root.get("include"), (path, problem) -> problems.add("included template set (" + source + "): " + path + ": " + problem));
        if (!problems.isEmpty()) {
            throw new TemplateSetException(problems);
        }
        return refs;
    }

    private static final class Parser {
        final String source;
        final String sdkVersion;
        final List<String> errors = new ArrayList<>();
        String name = "?";
        final TemplateSetManifest manifest = new TemplateSetManifest();

        Parser(String source, String sdkVersion) {
            this.source = source;
            this.sdkVersion = sdkVersion;
        }

        void error(String path, String problem) {
            errors.add("template set '" + name + "' (" + source + "): " + path + ": " + problem);
        }

        TemplateSetManifest parse(JsonNode root) {
            TemplateSetManifest m = manifest;
            m.name = text(root, "name", "name", true);
            if (m.name != null) {
                name = m.name;
            }
            unknownKeys(root, "", TOP_KEYS);
            m.description = text(root, "description", "description", false);
            m.partials = text(root, "partials", "partials", false);
            m.helpers = parseHelpers(root.get("helpers"), "helpers");
            m.include = parseInclude(root.get("include"));
            parseRequires(root.get("requires"), m);
            m.options = parseOptions(root.get("options"), "options");

            JsonNode generators = root.get("generators");
            if (generators == null || generators.isNull()) {
                error("generators", "required field is missing");
            } else if (!generators.isObject() || generators.isEmpty()) {
                error("generators", "must be a mapping with at least one section");
            } else {
                generators.fields().forEachRemaining(e -> m.generators.put(e.getKey(), parseSection(e.getKey(), e.getValue())));
            }
            if (!errors.isEmpty()) {
                throw new TemplateSetException(errors);
            }
            return m;
        }

        /** {@code helpers}: one entry or a list of entries ({@code .js} files of the set or helper library ids). */
        List<String> parseHelpers(JsonNode node, String path) {
            List<String> paths = new ArrayList<>();
            if (node == null || node.isNull()) {
                return paths;
            }
            if (node.isTextual() && !node.asText().isBlank()) {
                paths.add(node.asText().trim());
            } else if (node.isArray()) {
                for (int i = 0; i < node.size(); i++) {
                    JsonNode item = node.get(i);
                    if (!item.isTextual() || item.asText().isBlank()) {
                        error(path + "[" + i + "]", "must be a non-blank string");
                    } else {
                        paths.add(item.asText().trim());
                    }
                }
            } else {
                error(path, "must be a list of .js files and helper library ids");
            }
            return paths;
        }

        List<String> parseInclude(JsonNode node) {
            return includeRefs(node, (path, problem) -> error(path, problem));
        }

        void parseRequires(JsonNode node, TemplateSetManifest m) {
            if (node == null || node.isNull()) {
                return;
            }
            if (!node.isObject()) {
                error("requires", "must be a mapping");
                return;
            }
            node.fields().forEachRemaining(e -> m.requires.put(e.getKey(), e.getValue().asText()));
            String range = m.requires.get("zenwave-sdk");
            if (range == null) {
                return;
            }
            try {
                if (sdkVersion == null) {
                    VersionRange.matches(range, "0.0.0"); // range syntax is always checked
                    warn("requires.zenwave-sdk", "running zenwave-sdk version is unknown: requirement '" + range + "' was not checked");
                } else if (!VersionRange.matches(range, sdkVersion)) {
                    error("requires.zenwave-sdk", "requires zenwave-sdk '" + range + "' but running version is " + sdkVersion);
                }
            } catch (IllegalArgumentException ex) {
                error("requires.zenwave-sdk", ex.getMessage());
            }
        }

        void warn(String path, String problem) {
            String warning = "template set '" + name + "' (" + source + "): " + path + ": " + problem;
            log.warn(warning);
            manifest.warnings.add(warning);
        }

        /** Unknown keys are ignored with a warning (typos would otherwise be silent). */
        void unknownKeys(JsonNode node, String path, Set<String> known) {
            if (node == null || !node.isObject()) {
                return;
            }
            node.fieldNames().forEachRemaining(key -> {
                if (!known.contains(key)) {
                    warn(path.isEmpty() ? key : path + "." + key, "unknown key (ignored; valid: " + String.join(", ", known) + ")");
                }
            });
        }

        Map<String, TemplateSetOption> parseOptions(JsonNode node, String path) {
            Map<String, TemplateSetOption> result = new LinkedHashMap<>();
            if (node == null || node.isNull()) {
                return result;
            }
            if (!node.isObject()) {
                error(path, "must be a mapping");
                return result;
            }
            node.fields().forEachRemaining(e -> {
                TemplateSetOption option = parseOption(e.getKey(), e.getValue(), path + "." + e.getKey());
                if (option != null) {
                    result.put(e.getKey(), option);
                }
            });
            return result;
        }

        TemplateSetOption parseOption(String optionName, JsonNode node, String path) {
            if (!node.isObject()) {
                error(path, "must be a mapping");
                return null;
            }
            unknownKeys(node, path, OPTION_KEYS);
            String typeName = text(node, "type", path + ".type", false);
            TemplateSetOption.Type type = TemplateSetOption.Type.string;
            if (typeName != null) {
                type = TemplateSetOption.Type.parse(typeName);
                if (type == null) {
                    error(path + ".type", "unknown type '" + typeName + "' (valid: string, boolean, number, enum)");
                    return null;
                }
            }
            List<String> values = new ArrayList<>();
            JsonNode valuesNode = node.get("values");
            if (valuesNode != null && valuesNode.isArray()) {
                valuesNode.forEach(v -> values.add(v.asText()));
            } else if (valuesNode != null && !valuesNode.isNull()) {
                error(path + ".values", "must be a list");
            }
            if (type == TemplateSetOption.Type.enumeration && values.isEmpty()) {
                error(path + ".values", "required for enum options");
            }
            boolean required = false;
            JsonNode requiredNode = node.get("required");
            if (requiredNode != null && !requiredNode.isNull()) {
                if (requiredNode.isBoolean()) {
                    required = requiredNode.booleanValue();
                } else {
                    error(path + ".required", "must be a boolean");
                }
            }
            String description = text(node, "description", path + ".description", false);
            TemplateSetOption untyped = new TemplateSetOption(optionName, type, null, required, description, values);
            Object defaultValue = null;
            JsonNode defaultNode = node.get("default");
            if (defaultNode != null && !defaultNode.isNull()) {
                try {
                    defaultValue = untyped.coerce(defaultNode.isValueNode() ? defaultNode.asText() : defaultNode.toString());
                } catch (IllegalArgumentException ex) {
                    error(path + ".default", ex.getMessage());
                }
            }
            return new TemplateSetOption(optionName, type, defaultValue, required, description, values);
        }

        /**
         * Section {@code plugin:}: a fully qualified class name. Whether the class is available is checked only for the
         * selected section (by the loader), so a set loads without the plugins of its other sections.
         */
        void validatePlugin(String plugin, String path) {
            if (!plugin.contains(".")) {
                error(path, "plugin must be a fully qualified class name (got '" + plugin + "', e.g. io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin)");
            }
        }

        TemplateSetManifest.Section parseSection(String key, JsonNode node) {
            String path = "generators." + key;
            TemplateSetManifest.Section section = new TemplateSetManifest.Section();
            section.key = key;
            if (node == null || node.isNull()) {
                return section;
            }
            if (!node.isObject()) {
                error(path, "must be a mapping");
                return section;
            }
            unknownKeys(node, path, SECTION_KEYS);
            section.plugin = text(node, "plugin", path + ".plugin", false);
            if (section.plugin != null) {
                section.plugin = section.plugin.trim();
                validatePlugin(section.plugin, path + ".plugin");
            }
            section.extendsClass = text(node, "extends", path + ".extends", false);
            section.options = parseOptions(node.get("options"), path + ".options");
            JsonNode remove = node.get("remove");
            if (remove != null && !remove.isNull()) {
                if (remove.isArray()) {
                    remove.forEach(r -> section.remove.add(r.asText()));
                } else {
                    error(path + ".remove", "must be a list");
                }
            }
            section.types = parseTypes(node.get("types"), path + ".types");
            section.formatters = parseFormatters(node.get("formatters"), path + ".formatters");
            section.helpers = parseHelpers(node.get("helpers"), path + ".helpers");
            JsonNode templates = node.get("templates");
            if (templates != null && !templates.isNull()) {
                if (!templates.isArray()) {
                    error(path + ".templates", "must be a list");
                } else {
                    int i = 0;
                    for (JsonNode t : templates) {
                        section.templates.add(parseEntry(t, path + ".templates[" + i++ + "]"));
                    }
                }
            }
            return section;
        }

        Map<String, String> parseFormatters(JsonNode node, String path) {
            Map<String, String> formatters = new LinkedHashMap<>();
            if (node == null || node.isNull()) {
                return formatters;
            }
            if (!node.isObject()) {
                error(path, "must be a mapping (JAVA: palantir|spring|google, KOTLIN: ktfmt)");
                return formatters;
            }
            node.fields().forEachRemaining(e -> {
                String formatterPath = path + "." + e.getKey();
                List<String> valid = TemplateSetFormatters.FORMATTERS.get(e.getKey());
                if (valid == null) {
                    error(formatterPath, "unsupported format (valid: " + String.join(", ", TemplateSetFormatters.FORMATTERS.keySet()) + ")");
                } else if (!e.getValue().isTextual() || !valid.contains(e.getValue().asText())) {
                    error(formatterPath, "unknown formatter '" + e.getValue().asText() + "' for " + e.getKey() + " (valid: " + String.join(", ", valid) + ")");
                } else {
                    formatters.put(e.getKey(), e.getValue().asText());
                }
            });
            return formatters;
        }

        Map<String, String> parseTypes(JsonNode node, String path) {
            if (node == null || node.isNull()) {
                return null;
            }
            if (!node.isObject()) {
                error(path, "must be a mapping");
                return null;
            }
            Map<String, String> types = new LinkedHashMap<>();
            node.fields().forEachRemaining(e -> {
                String typePath = path + "." + e.getKey();
                if (!e.getValue().isTextual()) {
                    error(typePath, "must be a string");
                    return;
                }
                String value = e.getValue().asText();
                switch (e.getKey()) {
                case TypeMapping.ARRAY, TypeMapping.OPTIONAL -> {
                    if (!value.contains("{{type}}")) {
                        error(typePath, "pattern must contain {{type}}");
                    }
                }
                case "map" -> error(typePath, "not supported: ZDL has no map syntax, map the ZDL type 'Map' instead (Map: \"Record<string, unknown>\")");
                default -> {
                }
                }
                types.put(e.getKey(), value);
            });
            return types;
        }

        TemplateSetManifest.Entry parseEntry(JsonNode node, String path) {
            TemplateSetManifest.Entry entry = new TemplateSetManifest.Entry();
            if (!node.isObject()) {
                error(path, "must be a mapping");
                return entry;
            }
            unknownKeys(node, path, ENTRY_KEYS);
            entry.forEach = text(node, "forEach", path + ".forEach", false);
            entry.as = text(node, "as", path + ".as", entry.forEach != null);
            if (entry.as != null && entry.forEach == null && !node.has("forEach")) {
                error(path + ".forEach", "required with 'as'");
            }
            entry.slot = text(node, "slot", path + ".slot", entry.forEach == null);
            if (entry.slot == null && entry.forEach != null) {
                entry.slot = "single"; // evaluated once
            }
            entry.template = text(node, "template", path + ".template", true);
            entry.target = text(node, "target", path + ".target", true);
            entry.when = text(node, "when", path + ".when", false);
            entry.format = text(node, "format", path + ".format", false);
            JsonNode overwrite = node.get("overwrite");
            if (overwrite != null && !overwrite.isNull()) {
                if (overwrite.isBoolean()) {
                    entry.overwrite = overwrite.booleanValue();
                } else {
                    error(path + ".overwrite", "must be a boolean");
                }
            }
            JsonNode raw = node.get("raw");
            if (raw != null && !raw.isNull()) {
                if (raw.isBoolean()) {
                    entry.raw = raw.booleanValue();
                } else {
                    error(path + ".raw", "must be a boolean");
                }
            }
            if (entry.raw && entry.format != null) {
                error(path + ".format", "not allowed with raw: true (raw files are copied verbatim, never formatted)");
            }
            return entry;
        }

        String text(JsonNode parent, String field, String path, boolean required) {
            JsonNode n = parent.get(field);
            if (n == null || n.isNull()) {
                if (required) {
                    error(path, "required field is missing");
                }
                return null;
            }
            if (!n.isValueNode()) {
                error(path, "must be a scalar");
                return null;
            }
            return n.asText();
        }
    }
}
