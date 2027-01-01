package io.zenwave360.sdk.templating.sets;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parsed {@code zenwave-templates.yml}. Plain value model; see {@link TemplateSetManifestParser}.
 */
public class TemplateSetManifest {

    public static final String MANIFEST_FILE = "zenwave-templates.yml";

    public static class Entry {
        /** {@code single} when the entry has {@code forEach} and no slot. */
        public String slot;
        /** One {@code {{...}}} expression whose value is a list: one file per element, named {@link #as} in the model. */
        public String forEach;
        public String as;
        public String template;
        public String target;
        public String when;
        public boolean overwrite = true;
        /** OutputFormatType name or null (derive from target extension). */
        public String format;
        /** Copy the template file verbatim (exact path, bytes preserved): not rendered, not formatted. */
        public boolean raw;
    }

    public static class Section {
        public String key;
        /** FQ class name of the plugin this section is for (metadata for TemplateSetCheck, not used for selection); null = the key names the plugin. */
        public String plugin;
        public String extendsClass;
        public Map<String, TemplateSetOption> options = new LinkedHashMap<>();
        public List<String> remove = new ArrayList<>();
        /** ZDL type -> target type (plus special keys array/optional) for the {@code mapType} helper; null if not declared. */
        public Map<String, String> types;
        /** Output format (JAVA, KOTLIN) -> existing SDK formatter id; empty if none declared (see {@code TemplateSetFormatters}). */
        public Map<String, String> formatters = new LinkedHashMap<>();
        /** Section JS helper files and helper library ids, added after the top-level {@code helpers} (this section only). */
        public List<String> helpers = new ArrayList<>();
        public List<Entry> templates = new ArrayList<>();
    }

    public String name;
    public String description;
    public Map<String, String> requires = new LinkedHashMap<>();
    public String partials;
    /**
     * JS helper files ({@code .js}, looked up in the set then its includes) and helper library ids (any other entry, see
     * {@code HelperLibrary}), for every section; section {@code helpers} add up after these.
     */
    public List<String> helpers = new ArrayList<>();
    /** References to other template sets used as extra lookup roots for templates and partials (see {@link TemplateSetIncludes}). */
    public List<String> include = new ArrayList<>();
    public Map<String, TemplateSetOption> options = new LinkedHashMap<>();
    public Map<String, Section> generators = new LinkedHashMap<>();
    /** Non fatal problems found while parsing (unknown keys, unchecked {@code requires}); also logged as WARN. */
    public List<String> warnings = new ArrayList<>();

    /** Shared options overridden by the section's own options of the same name. */
    public Map<String, TemplateSetOption> effectiveOptions(Section section) {
        Map<String, TemplateSetOption> result = new LinkedHashMap<>(options);
        result.putAll(section.options);
        return result;
    }
}
