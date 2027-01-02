package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.jknack.handlebars.Context;
import com.github.jknack.handlebars.Helper;
import io.zenwave360.sdk.templating.ForEach;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.ScriptHelperEngine;
import io.zenwave360.sdk.templating.libraries.HelperLibrary;
import io.zenwave360.sdk.zdl.ProjectTemplates;

/**
 * A loaded template set section: the templates built from it (the {@code extends} base instance of its {@link TemplatesKind},
 * e.g. {@link ProjectTemplates}, with its slot lists mutated) plus the manifest metadata. Registered on the templates as a generic template helper, so each
 * generator's {@link HandlebarsEngine} gets the set source and the base {@code skip*} helpers when templates helpers are
 * registered (see {@code MainGenerator.applyConfiguration}).
 */
public class TemplateSet implements HandlebarsEngine.Customizer {

    private static final Logger log = LoggerFactory.getLogger(TemplateSet.class);

    /**
     * A manifest entry as resolved at load. {@code origin}: set, base (base templates folder), classpath, override (replaced an
     * inherited entry). {@code raw}: copied verbatim, {@code templateLocation} is the exact file path. {@code forEach}: null if none.
     */
    public record ResolvedEntry(String slot, String templateLocation, String origin, String target, String when, boolean raw, ForEach forEach) {
        public ResolvedEntry(String slot, String templateLocation, String origin, String target, String when, boolean raw) {
            this(slot, templateLocation, origin, target, when, raw, null);
        }

        public ResolvedEntry(String slot, String templateLocation, String origin, String target, String when) {
            this(slot, templateLocation, origin, target, when, false);
        }
    }

    private final TemplateSetManifest manifest;
    private final TemplateSetManifest.Section section;
    private final TemplateSetSource source;
    private final TemplateSetSource rootSource;
    private final List<TemplateSetSource> includes;
    private final Object templates;
    private final TemplatesKind<?> kind;
    private final String templatesFolder;
    private final Map<String, TemplateSetOption> options;
    private final Map<String, Object> optionValues;
    private final Map<String, Function<Map<String, Object>, Boolean>> skipFunctions;
    private final List<ResolvedEntry> entries;
    private final List<ResolvedEntry> effectiveEntries;
    private final List<ScriptHelperEngine.Script> helperScripts;
    private final List<HelperLibrary> helperLibraries;
    /** Helper overrides found at load and when registering on engines (later wins); TemplateSetCheck warnings. */
    private final Set<String> helperOverrides = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Set<HandlebarsEngine> customizedEngines = Collections.newSetFromMap(new WeakHashMap<>());
    private HandlebarsEngine fallbackEngine;

    <T> TemplateSet(TemplateSetManifest manifest, TemplateSetManifest.Section section, TemplateSetSource source, List<TemplateSetSource> includes,
            TemplatesKind<T> kind, T templates, Map<String, TemplateSetOption> options, Map<String, Object> optionValues,
            Map<String, Function<Map<String, Object>, Boolean>> skipFunctions, List<ResolvedEntry> entries, List<ResolvedEntry> effectiveEntries,
            List<ScriptHelperEngine.Script> helperScripts, List<HelperLibrary> helperLibraries, List<String> helperOverrides) {
        this.manifest = manifest;
        this.section = section;
        this.rootSource = source;
        this.includes = List.copyOf(includes);
        this.source = includes.isEmpty() ? source : new ClosingSource(source, this.includes);
        this.templates = templates;
        this.kind = kind;
        this.templatesFolder = kind.templatesFolder(templates);
        this.options = Collections.unmodifiableMap(options);
        this.optionValues = Collections.unmodifiableMap(optionValues);
        this.skipFunctions = skipFunctions;
        this.entries = List.copyOf(entries);
        this.effectiveEntries = List.copyOf(effectiveEntries);
        this.helperScripts = List.copyOf(helperScripts);
        this.helperLibraries = List.copyOf(helperLibraries);
        this.helperOverrides.addAll(helperOverrides);
    }

    /** The template set a {@link ProjectTemplates} was built from, if any. */
    public static Optional<TemplateSet> of(ProjectTemplates templates) {
        return templates.getTemplateHelpers(null).stream()
                .filter(TemplateSet.class::isInstance).map(TemplateSet.class::cast).findFirst();
    }

    public TemplateSetManifest getManifest() {
        return manifest;
    }

    public TemplateSetManifest.Section getSection() {
        return section;
    }

    /** The set source; with includes, closing it also closes the included sources. */
    public TemplateSetSource getSource() {
        return source;
    }

    /** Included sets (manifest {@code include}, transitive), in lookup order. */
    public List<TemplateSetSource> getIncludes() {
        return includes;
    }

    /** The built {@link ProjectTemplates}; {@link IllegalStateException} for other kinds (see {@link #getTemplatesInstance()}). */
    public ProjectTemplates getTemplates() {
        if (templates instanceof ProjectTemplates projectTemplates) {
            return projectTemplates;
        }
        throw new IllegalStateException("template set '" + manifest.name + "': templates are a " + templates.getClass().getName() + ", not ProjectTemplates");
    }

    /** The built templates instance, of {@link #getKind()}'s base type. */
    public Object getTemplatesInstance() {
        return templates;
    }

    public TemplatesKind<?> getKind() {
        return kind;
    }

    /** Effective declared options (shared overridden by section ones). */
    public Map<String, TemplateSetOption> getOptions() {
        return options;
    }

    /**
     * Resolved option values (user value coerced, else default). Callers binding plugin options should add these
     * (e.g. as defaults) so options named like generator fields reach them.
     */
    public Map<String, Object> getOptionValues() {
        return optionValues;
    }

    /** Manifest entries as resolved at load. */
    public List<ResolvedEntry> getEntries() {
        return entries;
    }

    /**
     * Effective slot contents by slot: inherited entries (origin {@code inherited}, {@code inherited, removed},
     * {@code inherited, replaced} or conditional {@code ... if location = <path>}) followed by the manifest entries.
     */
    public List<ResolvedEntry> getEffectiveEntries() {
        return effectiveEntries;
    }

    /** Registers the set as template source and the base {@code skip*} functions as helpers. Idempotent per engine. */
    @Override
    public synchronized void customize(HandlebarsEngine engine) {
        if (!customizedEngines.add(engine)) {
            return;
        }
        engine.addTemplateSource(rootSource, templatesFolder);
        includes.forEach(include -> engine.addTemplateSource(include, templatesFolder)); // after the set itself
        engine.getHandlebars().registerHelper("mapType", (Helper<Object>) (context, options) -> new com.github.jknack.handlebars.Handlebars.SafeString(TypeMapping.map(section.types, context))); // generics: no HTML escaping
        skipFunctions.forEach((name, function) -> {
            Helper<Object> previous = engine.getHandlebars().helper(name);
            if (previous != null) {
                log.warn("template set '{}': helper '{}' replaced by the base templates skip function of the same name", manifest.name, name);
            }
            engine.getHandlebars().registerHelper(name, skipHelper(function, previous));
        });
        registerScriptHelpers(engine);
    }

    /** JS helper files (manifest {@code helpers}, top-level then section), as loaded. */
    public List<ScriptHelperEngine.Script> getHelperScripts() {
        return helperScripts;
    }

    /** Helper libraries listed in {@code helpers} (top-level then section), in load order. */
    public List<HelperLibrary> getHelperLibraries() {
        return helperLibraries;
    }

    /**
     * Helpers replaced by a later definition (JS function over a built-in, generator, {@code skip*} or {@code mapType} helper,
     * a later file over an earlier one, {@code lib.fn = ...} over a library function, a {@code {{{{js}}}}} function over a
     * helper): found at load and when registering on generator engines. Allowed (later wins), logged at INFO.
     */
    public List<String> getHelperOverrides() {
        synchronized (helperOverrides) {
            return List.copyOf(helperOverrides);
        }
    }

    /**
     * Libraries then JS helpers last, one script engine per Handlebars engine. Later wins: a JS function named like an
     * already registered helper (built-in, generator, skip*, mapType) replaces it (logged at INFO).
     */
    private void registerScriptHelpers(HandlebarsEngine engine) {
        if (helperScripts.isEmpty() && helperLibraries.isEmpty()) {
            return;
        }
        String prefix = "template set '" + manifest.name + "' (" + rootSource.getDescription() + "): helpers: ";
        ScriptHelperEngine scripts;
        try {
            scripts = ScriptHelperEngine.load(helperScripts, helperLibraries);
        } catch (ScriptHelperEngine.ScriptHelperException e) {
            throw new TemplateSetException(prefix + e.getMessage());
        }
        engine.setScriptHelpers(scripts);
        for (HelperLibrary library : helperLibraries) {
            library.functions().forEach(function -> engine.getHandlebars().registerHelper(library.id() + "." + function.name(),
                    scripts.libraryHelper(library.id(), function.name())));
        }
        scripts.helperNames().forEach((name, file) -> {
            if (engine.getHandlebars().helper(name) != null) {
                String note = file + ": function '" + name + "' overrides the helper '" + name + "'";
                if (helperOverrides.add(note)) {
                    log.info("template set '{}': helpers: {}", manifest.name, note);
                }
            }
            engine.getHandlebars().registerHelper(name, scripts.helper(name));
        });
    }

    /** Root source whose {@code close} also closes the included sources. */
    private record ClosingSource(TemplateSetSource root, List<TemplateSetSource> includes) implements TemplateSetSource {
        @Override
        public String getDescription() {
            return root.getDescription();
        }

        @Override
        public boolean exists(String path) {
            return root.exists(path);
        }

        @Override
        public java.io.InputStream open(String path) throws IOException {
            return root.open(path);
        }

        @Override
        public List<String> list(String folder) throws IOException {
            return root.list(folder);
        }

        @Override
        public boolean supportsImplicitOverride() {
            return root.supportsImplicitOverride();
        }

        @Override
        public boolean isFetched(String path) {
            return root.isFetched(path);
        }

        @Override
        public void prefetch(java.util.Collection<String> paths) {
            root.prefetch(paths);
        }

        @Override
        public void close() {
            root.close();
            includes.forEach(TemplateSetSource::close);
        }
    }

    private static Helper<Object> skipHelper(Function<Map<String, Object>, Boolean> function, Helper<Object> previous) {
        return (context, options) -> {
            Context root = options.context;
            while (root.parent() != null) {
                root = root.parent();
            }
            if (previous != null && context != root.model()) {
                // called with an explicit/nested context (e.g. {{#unless (skipEntityRepository this)}} inside #each):
                // keep the generator's own helper, the base function only understands the slot model
                return previous.apply(context, options);
            }
            Object model = root.model();
            return Boolean.TRUE.equals(function.apply(model instanceof Map ? (Map<String, Object>) model : Map.of()));
        };
    }

    /** Engine used to evaluate {@code when} conditions outside of a generator's engine. */
    synchronized HandlebarsEngine fallbackEngine() {
        if (fallbackEngine == null) {
            fallbackEngine = new HandlebarsEngine();
            customize(fallbackEngine);
        }
        return fallbackEngine;
    }

    /** {@code when} skip: skips unless the condition renders truthy (trimmed, non-empty, not {@code "false"}, {@code "[]"} or {@code "{}"}). */
    static final class WhenSkip implements HandlebarsEngine.EngineAwareSkip {
        private final Supplier<HandlebarsEngine> fallbackEngine;
        private final String when;

        WhenSkip(Supplier<HandlebarsEngine> fallbackEngine, String when) {
            this.fallbackEngine = fallbackEngine;
            this.when = when;
        }

        @Override
        public Boolean apply(Map<String, Object> model) {
            return apply(fallbackEngine.get(), model);
        }

        @Override
        public Boolean apply(HandlebarsEngine engine, Map<String, Object> model) {
            try {
                return !isTruthy(engine.processInline(when, model));
            } catch (IOException e) {
                throw new RuntimeException("Error evaluating when '" + when + "'", e);
            }
        }

        String getWhen() {
            return when;
        }
    }

    /**
     * Skip of an entry matched by a concrete manifest path against a dynamic inherited location: renders
     * {@code location} with the slot model and compares it to {@code key}; skips if it matches
     * ({@code skipIfMatches}, the inherited entry) or if it does not (the replacement). {@code inner} skips first.
     */
    static final class LocationSkip implements HandlebarsEngine.EngineAwareSkip {
        private final Function<Map<String, Object>, Boolean> inner;
        private final Supplier<HandlebarsEngine> fallbackEngine;
        private final String location;
        private final String baseFolder;
        private final String key;
        private final boolean skipIfMatches;

        LocationSkip(Function<Map<String, Object>, Boolean> inner, Supplier<HandlebarsEngine> fallbackEngine, String location, String baseFolder,
                String key, boolean skipIfMatches) {
            this.inner = inner;
            this.fallbackEngine = fallbackEngine;
            this.location = location;
            this.baseFolder = baseFolder;
            this.key = key;
            this.skipIfMatches = skipIfMatches;
        }

        @Override
        public Boolean apply(Map<String, Object> model) {
            return apply(fallbackEngine.get(), model);
        }

        @Override
        public Boolean apply(HandlebarsEngine engine, Map<String, Object> model) {
            boolean innerSkip = inner != null && Boolean.TRUE.equals(inner instanceof HandlebarsEngine.EngineAwareSkip aware
                    ? aware.apply(engine, model) : inner.apply(model));
            if (innerSkip) {
                return true;
            }
            try {
                boolean matches = key.equals(TemplateSetLoader.templateKey(engine.processInline(location, model), baseFolder));
                return skipIfMatches == matches;
            } catch (IOException e) {
                throw new RuntimeException("Error rendering template location '" + location + "'", e);
            }
        }
    }

    static boolean isTruthy(String rendered) {
        String value = rendered == null ? "" : rendered.trim();
        // "[]"/"{}": an empty list or map rendered as is (e.g. {{jsonPath ...}} with no match), falsy like in #if
        return !value.isEmpty() && !"false".equals(value) && !"[]".equals(value) && !"{}".equals(value);
    }
}
