package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.ClassUtils;
import org.apache.commons.lang3.reflect.FieldUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.jknack.handlebars.Handlebars;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.templating.ForEach;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.OutputFormatType;
import io.zenwave360.sdk.templating.ScriptHelperEngine;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.libraries.HelperLibraries;
import io.zenwave360.sdk.templating.libraries.HelperLibrary;
import io.zenwave360.sdk.utils.ClassLoaderUtils;
import io.zenwave360.sdk.zdl.ProjectTemplates;

/**
 * Builds templates of a {@link TemplatesKind} (default {@link ProjectTemplates}) from a template set section: instantiates the {@code extends} base, applies
 * {@code remove}, replaces/adds manifest entries in the reflective slot catalog and resolves declared options.
 * All validation errors are collected into one {@link TemplateSetException}.
 *
 * <pre>
 * TemplateSet set = TemplateSetLoader.forSource(source).plugin(pluginClass).generator(generatorClass).options(options).load();
 * ProjectTemplates templates = set.getTemplates();
 * </pre>
 */
public final class TemplateSetLoader {

    /** Packages tried for simple {@code extends} class names. */
    static final List<String> EXTENDS_PACKAGES = List.of("io.zenwave360.sdk.plugins", "io.zenwave360.sdk.zdl");

    /**
     * Legacy {@link ProjectTemplates} lists that no {@code ProjectTemplates} generator renders (AsyncAPI generators use
     * their own {@code Templates} class): not slots, so entries there fail instead of being silently ignored.
     */
    static final Set<String> NOT_RENDERED_SLOTS = Set.of("externalEvents", "producer", "producerByService", "producerByOperation",
            "consumer", "consumerByService", "consumerByOperation");

    private static final String HBS = ".hbs";
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /** Model keys of every slot, which the element of a {@code forEach} cannot hide. */
    private static final Set<String> MODEL_KEYS = Set.of("zdl", "context", "generator", "layout");
    private static final Pattern JS_BLOCK = Pattern.compile("\\{\\{\\{\\{\\s*js[\\s}]");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Syntax only: helpers are generator specific, so missing helpers are not reported. */
    private static final Handlebars SYNTAX_CHECKER = new Handlebars().registerHelperMissing((context, options) -> null);
    private static volatile Set<String> builtInHelperNames;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TemplateSetLoader.class);

    /** Resolved {@code helpers}: JS files and libraries in load order, overrides found (notes). */
    record JsHelpers(List<ScriptHelperEngine.Script> scripts, List<HelperLibrary> libraries, List<String> overrides) {}

    /** Helpers of a plain {@link HandlebarsEngine} (handlebars.java built-ins and SDK helpers). */
    static Set<String> builtInHelperNames() {
        if (builtInHelperNames == null) {
            Set<String> names = new TreeSet<>();
            new HandlebarsEngine().getHandlebars().helpers().forEach(entry -> names.add(entry.getKey()));
            builtInHelperNames = names;
        }
        return builtInHelperNames;
    }

    private final TemplateSetSource source;
    private String sectionSelector;
    private Class<?> pluginClass;
    private Class<?> generatorClass;
    private Map<String, ?> userOptions = Map.of();
    private List<io.zenwave360.jsonrefparser.AuthenticationValue> authentication = List.of();
    private String sdkVersion;
    private boolean checkRequiredOptions = true;
    private TemplatesKind<?> kind = TemplatesKind.PROJECT_TEMPLATES;
    private Object generatorInstance;
    private Consumer<Map<String, Object>> optionValuesBinder;

    private TemplateSetLoader(TemplateSetSource source) {
        this.source = source;
    }

    public static TemplateSetLoader forSource(TemplateSetSource source) {
        return new TemplateSetLoader(source);
    }

    /** Explicit section: key or JSON pointer {@code /generators/<key>}. Wins over {@link #plugin(Class)}. */
    public TemplateSetLoader section(String sectionSelector) {
        this.sectionSelector = sectionSelector;
        return this;
    }

    /**
     * Running plugin class: selects the section keyed by its id, simple or FQ class name when no explicit section is given;
     * a selected section declaring another {@code plugin:} is an error.
     */
    public TemplateSetLoader plugin(Class<?> pluginClass) {
        this.pluginClass = pluginClass;
        return this;
    }

    /** Generator class, used to check declared options against existing generator fields. */
    public TemplateSetLoader generator(Class<?> generatorClass) {
        this.generatorClass = generatorClass;
        return this;
    }

    /** Kind of templates to build (default {@link TemplatesKind#PROJECT_TEMPLATES}). */
    public TemplateSetLoader kind(TemplatesKind<?> kind) {
        this.kind = kind == null ? TemplatesKind.PROJECT_TEMPLATES : kind;
        return this;
    }

    /**
     * Running generator, passed to {@code extends} constructors taking it (e.g. {@code SpringKafkaTemplates(AsyncAPIGenerator)}).
     * Without it such constructors get a new instance of the {@link #generator(Class) generator class}, if any.
     */
    public TemplateSetLoader generatorInstance(Object generator) {
        this.generatorInstance = generator;
        if (generator != null && generatorClass == null) {
            this.generatorClass = generator.getClass();
        }
        return this;
    }

    /**
     * Called with the resolved option values before the {@code extends} base is instantiated (only if no error was found
     * so far), e.g. to bind them to the generator instance a base constructor reads.
     */
    public TemplateSetLoader beforeBase(Consumer<Map<String, Object>> optionValuesBinder) {
        this.optionValuesBinder = optionValuesBinder;
        return this;
    }

    /** User supplied option values (e.g. plugin options), used to resolve declared options. */
    public TemplateSetLoader options(Map<String, ?> userOptions) {
        this.userOptions = userOptions == null ? Map.of() : userOptions;
        return this;
    }

    /**
     * Plugin {@code authentication} for remote {@code include}s (each value is sent only to the URLs it matches), as for
     * the set itself.
     */
    public TemplateSetLoader authentication(List<io.zenwave360.jsonrefparser.AuthenticationValue> authentication) {
        this.authentication = authentication == null ? List.of() : authentication;
        return this;
    }

    /** Running SDK version, checked against {@code requires.zenwave-sdk}; null skips the check. */
    public TemplateSetLoader sdkVersion(String sdkVersion) {
        this.sdkVersion = sdkVersion;
        return this;
    }

    /** Static check (nothing rendered): {@code required} options without value are not errors; types/enums still checked. */
    TemplateSetLoader skipRequiredOptions() {
        this.checkRequiredOptions = false;
        return this;
    }

    private static final String[] VERSION_RESOURCES = {"io/zenwave360/sdk/zenwave-sdk-version.properties",
            "META-INF/maven/io.zenwave360.sdk/zenwave-sdk-cli/pom.properties"};
    private static volatile String runningSdkVersion;

    /**
     * Running SDK version: jar manifest {@code Implementation-Version}, else the Maven filtered
     * {@code zenwave-sdk-version.properties} or {@code pom.properties} (class directory / IDE runs); null if unknown.
     */
    public static String runningSdkVersion() {
        if (runningSdkVersion == null) {
            String version = TemplateSetLoader.class.getPackage().getImplementationVersion();
            for (int i = 0; version == null && i < VERSION_RESOURCES.length; i++) {
                version = versionFrom(VERSION_RESOURCES[i]);
            }
            runningSdkVersion = version != null ? version : "";
        }
        return runningSdkVersion.isEmpty() ? null : runningSdkVersion;
    }

    private static String versionFrom(String resource) {
        try (var in = TemplateSetLoader.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            var properties = new java.util.Properties();
            properties.load(in);
            String version = properties.getProperty("version");
            return version == null || version.isBlank() || version.contains("${") ? null : version.trim();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Section key of a plugin: kebab-case of the simple class name without {@code Plugin}; acronyms stay glued to the
     * previous word ({@code OpenAPIControllersPlugin} -> {@code openapi-controllers}).
     */
    public static String pluginId(Class<?> pluginClass) {
        String name = pluginClass.getSimpleName();
        if (name.endsWith("Plugin") && name.length() > "Plugin".length()) {
            name = name.substring(0, name.length() - "Plugin".length());
        }
        StringBuilder id = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean nextLower = i + 1 < name.length() && Character.isLowerCase(name.charAt(i + 1));
            if (i > 0 && Character.isUpperCase(c) && nextLower) {
                id.append('-');
            }
            id.append(Character.toLowerCase(c));
        }
        return id.toString();
    }

    static List<String> pluginNames(Class<?> pluginClass) {
        return List.of(pluginId(pluginClass), pluginClass.getSimpleName(), pluginClass.getName());
    }

    /** Class named by a section {@code plugin:}, or null if not on the classpath (not initialized). */
    static Class<?> loadPluginClass(String name) {
        for (ClassLoader loader : new ClassLoader[] { Thread.currentThread().getContextClassLoader(), TemplateSetLoader.class.getClassLoader() }) {
            if (loader == null) {
                continue;
            }
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                // try next
            }
        }
        return null;
    }

    /** Plugin class for a plugin id, simple or FQ class name ({@link Plugin#of(String)}), null if unknown. */
    static Class<? extends Plugin> resolvePlugin(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        try {
            return Plugin.of(name.trim()).getClass();
        } catch (Exception | LinkageError e) {
            return pluginById(name.trim());
        }
    }

    private static volatile java.util.Map<String, Class<? extends Plugin>> pluginsById;

    /** Plugin whose {@link #pluginId} is {@code id} (e.g. {@code asyncapi-generator}, not resolvable as a class name); null if none. */
    private static Class<? extends Plugin> pluginById(String id) {
        var plugins = pluginsById;
        if (plugins == null) {
            plugins = new java.util.HashMap<>();
            try {
                for (Class<? extends Plugin> type : new org.reflections.Reflections("io.zenwave360").getSubTypesOf(Plugin.class)) {
                    if (!java.lang.reflect.Modifier.isAbstract(type.getModifiers())) {
                        plugins.putIfAbsent(pluginId(type), type);
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                // no plugin by id
            }
            pluginsById = plugins;
        }
        return plugins.get(id);
    }

    public TemplateSet load() {
        String description = source.getDescription();
        String yaml;
        try {
            yaml = source.readManifest();
        } catch (IOException e) {
            throw new TemplateSetException("template set '?' (" + description + "): manifest: cannot read " + TemplateSetSource.MANIFEST_FILE + ": " + e.getMessage());
        }
        TemplateSetManifest manifest = TemplateSetManifestParser.parse(yaml, description, sdkVersion);
        TemplateSetManifest.Section section = selectSection(manifest, description);
        return new Build(manifest, section, description).run();
    }

    /** Explicit section ({@code #name} / JSON pointer) wins; else the section keyed by the running plugin id, simple or FQ class name. */
    private TemplateSetManifest.Section selectSection(TemplateSetManifest manifest, String description) {
        if (sectionSelector != null) {
            return TemplateSetSections.resolve(manifest, description, sectionSelector);
        }
        String sections = String.join(", ", manifest.generators.keySet());
        if (pluginClass != null) {
            for (String key : pluginNames(pluginClass)) {
                TemplateSetManifest.Section keyed = manifest.generators.get(key);
                if (keyed != null) {
                    return keyed;
                }
            }
            throw new TemplateSetException("template set '" + manifest.name + "' (" + description + "): generators: template set '" + manifest.name
                    + "' has no section for plugin '" + pluginId(pluginClass) + "' (sections: " + sections + ")");
        }
        if (manifest.generators.size() == 1) {
            return manifest.generators.values().iterator().next();
        }
        throw new TemplateSetException("template set '" + manifest.name + "' (" + description + "): generators: no section selected (sections: " + sections + ")");
    }

    /** One load: collects errors while building. */
    private final class Build {
        final TemplateSetManifest manifest;
        final TemplateSetManifest.Section section;
        final String prefix;
        final String path;
        final List<String> errors = new ArrayList<>();

        Build(TemplateSetManifest manifest, TemplateSetManifest.Section section, String description) {
            this.manifest = manifest;
            this.section = section;
            this.prefix = "template set '" + manifest.name + "' (" + description + "): ";
            this.path = "generators." + section.key;
        }

        void error(String field, String problem) {
            errors.add(prefix + field + ": " + problem);
        }

        /** Sets from the manifest {@code include}, in lookup order after the set itself. */
        List<TemplateSetSource> includes = new ArrayList<>();

        TemplateSet run() {
            includes = TemplateSetIncludes.resolve(source, manifest.include, authentication, userOptions, prefix, errors);
            try {
                return build();
            } catch (RuntimeException | Error e) {
                includes.forEach(TemplateSetSource::close);
                throw e;
            }
        }

        boolean isIncluded(String file) {
            return includes.stream().anyMatch(include -> include.exists(file));
        }

        TemplateSet build() {
            return build(kind);
        }

        <T> TemplateSet build(TemplatesKind<T> kind) {
            if (section.plugin != null && pluginClass != null && !section.plugin.equals(pluginClass.getName())) {
                error(path + ".plugin", "section '" + section.key + "' is for plugin " + section.plugin + ", not " + pluginClass.getName());
            } else if (section.plugin != null && pluginClass == null && section.plugin.contains(".")) { // only the selected section
                Class<?> declared = loadPluginClass(section.plugin);
                if (declared == null) {
                    error(path + ".plugin", "plugin class '" + section.plugin + "' not found");
                } else if (!Plugin.class.isAssignableFrom(declared)) {
                    error(path + ".plugin", "'" + section.plugin + "' is not a " + Plugin.class.getName());
                }
            }
            // resolved before the base, whose constructor may read generator fields bound from them; errors reported below, in order
            Map<String, TemplateSetOption> options = manifest.effectiveOptions(section);
            List<String> optionErrors = new ArrayList<>();
            Map<String, Object> optionValues = TemplateSetOption.resolveValues(options, userOptions, prefix, optionErrors, checkRequiredOptions);
            if (optionValuesBinder != null && errors.isEmpty() && optionErrors.isEmpty()) {
                optionValuesBinder.accept(optionValues);
            }
            T base = instantiateBase(kind);
            boolean baseOk = base != null;
            if (!baseOk) {
                base = kind.fallbackBase(pluginClass); // keep validating slots/entries
            }
            String baseFolder = baseFolder(kind.templatesFolder(base));
            Map<String, List<TemplateInput>> slots = kind.slots(base, pluginClass);
            Map<String, Function<Map<String, Object>, Boolean>> skipFunctions = skipFunctions(base);
            Map<String, List<TemplateInput>> original = new LinkedHashMap<>();
            slots.forEach((name, slot) -> original.put(name, new ArrayList<>(slot)));

            AtomicReference<TemplateSet> templateSet = new AtomicReference<>();
            Supplier<HandlebarsEngine> fallbackEngine = () -> templateSet.get().fallbackEngine();
            if (baseOk) {
                applyRemove(slots, baseFolder, fallbackEngine);
            }

            Set<String> setTemplateFiles = new LinkedHashSet<>();
            List<TemplateSet.ResolvedEntry> resolved = new ArrayList<>();
            Set<TemplateInput> inherited = Collections.newSetFromMap(new IdentityHashMap<>());
            slots.values().forEach(inherited::addAll);

            List<String> entryFiles = new ArrayList<>();
            for (TemplateSetManifest.Entry entry : section.templates) {
                String file = TemplateSetSource.normalize(entry.template);
                if (file != null && !file.isEmpty()) {
                    entryFiles.add(entry.raw || file.endsWith(HBS) ? file : file + HBS);
                }
            }
            source.prefetch(entryFiles);
            for (int i = 0; i < section.templates.size(); i++) {
                applyEntry(kind, section.templates.get(i), path + ".templates[" + i + "]", slots, baseOk ? inherited : Set.of(), baseFolder,
                        fallbackEngine, setTemplateFiles, resolved);
            }

            Set<String> setHelperNames = new LinkedHashSet<>(skipFunctions.keySet());
            setHelperNames.add("mapType");
            JsHelpers jsHelpers = checkJavaScript(setTemplateFiles, rawFiles, setHelperNames);
            jsHelpers.overrides().forEach(note -> log.info("template set '{}': helpers: {}", manifest.name, note));
            errors.addAll(optionErrors);
            Map<String, Field> templatesFields = checkOptionFields(options, base);

            if (!errors.isEmpty()) {
                throw new TemplateSetException(errors);
            }
            applyOptionValues(kind, base, optionValues, templatesFields);
            TemplateSet set = new TemplateSet(manifest, section, source, includes, kind, base, options, optionValues, skipFunctions, resolved,
                    effectiveEntries(original, resolved), jsHelpers.scripts(), jsHelpers.libraries(), jsHelpers.overrides());
            templateSet.set(set);
            kind.attach(base, set);
            return set;
        }

        <T> T instantiateBase(TemplatesKind<T> kind) {
            String name = section.extendsClass;
            if (name == null || name.isBlank()) {
                return kind.emptyBase(pluginClass);
            }
            List<String> candidates = new ArrayList<>();
            if (!name.contains(".")) {
                kind.extendsPackages().forEach(p -> candidates.add(p + "." + name));
            }
            candidates.add(name);
            Class<?> type = null;
            for (String candidate : candidates) {
                try {
                    type = ClassLoaderUtils.loadClass(candidate);
                    break;
                } catch (ClassNotFoundException | LinkageError e) {
                    // try next
                }
            }
            if (type == null) {
                error(path + ".extends", "cannot resolve class '" + name + "' (tried: " + String.join(", ", candidates) + ")");
                return null;
            }
            if (!kind.baseType().isAssignableFrom(type)) {
                error(path + ".extends", "class '" + type.getName() + "' is not a " + kind.baseType().getName());
                return null;
            }
            try {
                return kind.instantiate(type.asSubclass(kind.baseType()), this::generatorForBase);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                error(path + ".extends", "cannot instantiate '" + type.getName() + "': " + cause);
                return null;
            }
        }

        /** The running generator, else a new instance of the generator class (e.g. static checks), else null. */
        Object generatorForBase() {
            if (generatorInstance == null && generatorClass != null) {
                try {
                    generatorInstance = generatorClass.getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    return null;
                }
            }
            return generatorInstance;
        }

        /** Set files of raw entries: copied verbatim, so not checked as templates. */
        final Set<String> rawFiles = new LinkedHashSet<>();

        /** Markers of inherited entries changed by remove/replace, for {@link TemplateSet#getEffectiveEntries()}. */
        final Map<TemplateInput, String> markers = new IdentityHashMap<>();

        void mark(TemplateInput input, String marker) {
            markers.merge(input, "inherited, " + marker, (a, b) -> a + "; " + marker);
        }

        void applyRemove(Map<String, List<TemplateInput>> slots, String baseFolder, Supplier<HandlebarsEngine> fallbackEngine) {
            for (int i = 0; i < section.remove.size(); i++) {
                String remove = section.remove.get(i);
                String key = templateKey(remove, baseFolder);
                boolean removed = false;
                for (List<TemplateInput> slot : slots.values()) {
                    for (TemplateInput t : List.copyOf(slot)) {
                        if (key.equals(templateKey(t.getTemplateLocation(), baseFolder))) {
                            slot.remove(t);
                            mark(t, "removed");
                            removed = true;
                        }
                    }
                }
                if (!removed) { // no exact match: '{{...}}' parts of inherited paths match any segment; skipped where the location renders to the path
                    for (List<TemplateInput> slot : slots.values()) {
                        for (TemplateInput t : slot) {
                            if (matchesDynamic(templateKey(t.getTemplateLocation(), baseFolder), key)) {
                                t.withSkip(new TemplateSet.LocationSkip(t.getSkip(), fallbackEngine, t.getTemplateLocation(), baseFolder, key, true));
                                mark(t, "removed if location = " + key);
                                removed = true;
                            }
                        }
                    }
                }
                if (!removed) {
                    error(path + ".remove[" + i + "]", "unknown template path '" + remove + "'");
                }
            }
        }

        void applyEntry(TemplatesKind<?> kind, TemplateSetManifest.Entry entry, String entryPath, Map<String, List<TemplateInput>> slots, Set<TemplateInput> inherited,
                String baseFolder, Supplier<HandlebarsEngine> fallbackEngine, Set<String> setTemplateFiles, List<TemplateSet.ResolvedEntry> resolved) {
            int errorCount = errors.size();
            if (entry.forEach != null && !kind.supportsForEach()) {
                error(entryPath + ".forEach", "only in sections that read a ZDL" + (section.plugin != null ? ", not of " + section.plugin : ""));
                return;
            }
            List<TemplateInput> slot = slots.get(entry.slot);
            if (slot == null) {
                String problem = kind.unknownSlotProblem(entry.slot, pluginClass);
                error(entryPath + ".slot", problem + " (valid: " + String.join(", ", new TreeSet<>(slots.keySet())) + ")");
            }
            OutputFormatType format = format(entry, entryPath);
            checkSyntax(entry.target, entryPath + ".target");
            checkSyntax(entry.when, entryPath + ".when");
            ForEach forEach = checkForEach(kind, entry, entryPath);

            String file = TemplateSetSource.normalize(entry.template);
            if (file == null || file.isEmpty()) {
                error(entryPath + ".template", "invalid path '" + entry.template + "' (must be relative to the set root)");
                return;
            }
            file = entry.raw || file.endsWith(HBS) ? file : file + HBS; // raw: exact file name
            String key = templateKey(file, baseFolder);
            String rawRelative = baseFolder != null && file.startsWith(baseFolder + "/") ? file.substring(baseFolder.length() + 1) : file;
            List<Integer> matches = new ArrayList<>();
            boolean dynamic = false;
            if (slot != null) {
                for (int j = 0; j < slot.size(); j++) {
                    if (inherited.contains(slot.get(j)) && key.equals(templateKey(slot.get(j).getTemplateLocation(), baseFolder))) {
                        matches.add(j);
                    }
                }
                boolean exact = !matches.isEmpty();
                for (int j = 0; j < slot.size() && !exact; j++) { // no exact match: dynamic inherited paths, replaced where they render to the path
                    if (inherited.contains(slot.get(j)) && matchesDynamic(templateKey(slot.get(j).getTemplateLocation(), baseFolder), key)) {
                        matches.add(j);
                        dynamic = true;
                    }
                }
            }

            String location; // null: keep each replaced entry's location
            String origin;
            if (source.exists(file)) {
                location = entry.raw ? file : stripHbs(file);
                origin = matches.isEmpty() ? "set" : "override";
                (entry.raw ? rawFiles : setTemplateFiles).add(file);
            } else if (isIncluded(file)) { // included sets: after the set itself, before base and classpath
                location = entry.raw ? file : stripHbs(file);
                origin = matches.isEmpty() ? "include" : "override";
            } else if (!matches.isEmpty() && !entry.raw) { // raw: an inherited template is not a verbatim file
                location = null;
                origin = "override";
            } else if (entry.raw && baseFolder != null && classpathExists(baseFolder + "/" + rawRelative)) {
                location = baseFolder + "/" + rawRelative;
                origin = matches.isEmpty() ? "base" : "override";
            } else if (!entry.raw && baseFolder != null && classpathExists(baseFolder + "/" + key + HBS)) {
                location = baseFolder + "/" + key;
                origin = "base";
            } else if (classpathExists(file)) {
                location = entry.raw ? file : stripHbs(file);
                origin = matches.isEmpty() ? "classpath" : "override";
            } else if (file.contains("{{")) {
                location = entry.raw ? file : stripHbs(file); // dynamic path: resolved at render time
                origin = "set";
            } else {
                error(entryPath + ".template", (entry.raw ? "raw " : "") + "template not found: '" + entry.template + "' (looked in set" + (includes.isEmpty() ? "" : ", included sets")
                        + (baseFolder != null ? ", base templates folder '" + baseFolder + "'" : "") + ", classpath)");
                return;
            }
            if (errors.size() > errorCount || slot == null) {
                return;
            }

            Function<Map<String, Object>, Boolean> whenSkip = entry.when != null ? new TemplateSet.WhenSkip(fallbackEngine, entry.when) : null;
            if (matches.isEmpty()) {
                slot.add(templateInput(entry, location, format, whenSkip, forEach));
                resolved.add(new TemplateSet.ResolvedEntry(entry.slot, location, origin, entry.target, entry.when, entry.raw, forEach));
            } else if (!dynamic) {
                for (int j : matches) {
                    TemplateInput replaced = slot.get(j);
                    String replacementLocation = location != null ? location : replaced.getTemplateLocation();
                    slot.set(j, templateInput(entry, replacementLocation, format, whenSkip != null ? whenSkip : replaced.getSkip(), forEach));
                    mark(replaced, "replaced");
                    resolved.add(new TemplateSet.ResolvedEntry(entry.slot, replacementLocation, origin, entry.target, entry.when, entry.raw, forEach));
                }
            } else {
                // the inherited entry stays for other rendered locations; the replacement renders only where it renders to the path
                List<TemplateSet.ResolvedEntry> added = new ArrayList<>();
                for (int m = matches.size() - 1; m >= 0; m--) {
                    int j = matches.get(m);
                    TemplateInput replaced = slot.get(j);
                    String inheritedLocation = replaced.getTemplateLocation();
                    String replacementLocation = location != null ? location : inheritedLocation;
                    Function<Map<String, Object>, Boolean> replacementSkip = new TemplateSet.LocationSkip(whenSkip != null ? whenSkip : replaced.getSkip(),
                            fallbackEngine, inheritedLocation, baseFolder, key, false);
                    replaced.withSkip(new TemplateSet.LocationSkip(replaced.getSkip(), fallbackEngine, inheritedLocation, baseFolder, key, true));
                    mark(replaced, "replaced if location = " + key);
                    slot.add(j + 1, templateInput(entry, replacementLocation, format, replacementSkip, forEach));
                    added.add(0, new TemplateSet.ResolvedEntry(entry.slot, replacementLocation, origin + " if location = " + key, entry.target, entry.when, entry.raw, forEach));
                }
                resolved.addAll(added);
            }
        }

        List<TemplateSet.ResolvedEntry> effectiveEntries(Map<String, List<TemplateInput>> original, List<TemplateSet.ResolvedEntry> resolved) {
            List<TemplateSet.ResolvedEntry> rows = new ArrayList<>();
            original.forEach((slot, inputs) -> {
                for (TemplateInput t : inputs) {
                    rows.add(new TemplateSet.ResolvedEntry(slot, t.getTemplateLocation(), markers.getOrDefault(t, "inherited"), t.getTargetFile(), null, t.isRaw()));
                }
                resolved.stream().filter(r -> slot.equals(r.slot())).forEach(rows::add);
            });
            return rows;
        }

        TemplateInput templateInput(TemplateSetManifest.Entry entry, String location, OutputFormatType format, Function<Map<String, Object>, Boolean> skip,
                ForEach forEach) {
            return new TemplateInput()
                    .withTemplateLocation(location)
                    .withTargetFile(entry.target)
                    .withMimeType(entry.raw ? null : format)
                    .withSkipOverwrite(!entry.overwrite)
                    .withRaw(entry.raw)
                    .withForEach(forEach)
                    .withSkip(skip);
        }

        OutputFormatType format(TemplateSetManifest.Entry entry, String entryPath) {
            if (entry.format != null) {
                try {
                    return OutputFormatType.valueOf(entry.format.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    error(entryPath + ".format", "unknown format '" + entry.format + "' (valid: " + Arrays.toString(OutputFormatType.values()) + ")");
                    return null;
                }
            }
            return formatOf(entry.target);
        }

        /** The {@code forEach} of the entry, its problems reported (spec:flows/template-sets#ts-r5); null if none. */
        ForEach checkForEach(TemplatesKind<?> kind, TemplateSetManifest.Entry entry, String entryPath) {
            if (entry.forEach == null) {
                return null;
            }
            if (!ForEach.isExpression(entry.forEach)) {
                error(entryPath + ".forEach", "must be exactly one {{...}} expression whose value is a list (got '" + entry.forEach + "')");
            } else {
                checkSyntax(entry.forEach, entryPath + ".forEach");
            }
            if (!NAME.matcher(entry.as).matches()) {
                error(entryPath + ".as", "'" + entry.as + "' is not a name (letters, digits and _, not starting with a digit)");
            } else if (MODEL_KEYS.contains(entry.as)) {
                error(entryPath + ".as", "'" + entry.as + "' hides the key '" + entry.as + "' of every template");
            } else if (kind.slotKeys(entry.slot).contains(entry.as)) {
                error(entryPath + ".as", "'" + entry.as + "' hides the key '" + entry.as + "' of slot '" + entry.slot + "'");
            } else if (manifest.effectiveOptions(section).containsKey(entry.as)) {
                error(entryPath + ".as", "'" + entry.as + "' hides the option '" + entry.as + "' of the set");
            }
            return new ForEach(entry.forEach, entry.as, prefix + entryPath);
        }

        void checkSyntax(String template, String field) {
            if (template == null) {
                return;
            }
            try {
                SYNTAX_CHECKER.compileInline(template);
            } catch (Exception e) {
                error(field, "invalid handlebars expression: " + e.getMessage());
            }
        }

        /**
         * Resolves and checks the {@code helpers} entries (top-level then section, in order): {@code .js} files (in the set,
         * then its includes) and helper library ids; and the inline {@code {{{{js}}}}} blocks of the set {@code .hbs} files.
         * Overrides of existing helpers (later wins) are collected as notes.
         */
        JsHelpers checkJavaScript(Set<String> setTemplateFiles, Set<String> rawFiles, Set<String> setHelperNames) {
            List<ScriptHelperEngine.Script> scripts = new ArrayList<>();
            List<HelperLibrary> libraries = new ArrayList<>();
            List<String> overrides = new ArrayList<>();
            Map<String, HelperLibrary> available = HelperLibraries.available();
            Map<String, String> entries = new LinkedHashMap<>(); // field -> entry
            for (int i = 0; i < manifest.helpers.size(); i++) {
                entries.put(manifest.helpers.size() == 1 ? "helpers" : "helpers[" + i + "]", manifest.helpers.get(i));
            }
            for (int i = 0; i < section.helpers.size(); i++) {
                entries.put(path + (section.helpers.size() == 1 ? ".helpers" : ".helpers[" + i + "]"), section.helpers.get(i));
            }
            entries.forEach((field, declared) -> {
                if (!declared.endsWith(".js")) {
                    HelperLibrary library = available.get(declared);
                    if (library != null) {
                        if (!libraries.contains(library)) {
                            libraries.add(library);
                        }
                    } else if (isFolder(declared)) {
                        error(field, "'" + declared + "' is a folder: folders are not supported, list the .js files");
                    } else {
                        error(field, "unknown helper library '" + declared + "' (available: " + String.join(", ", available.keySet())
                                + "; JS helper files must end with .js)");
                    }
                    return;
                }
                String file = TemplateSetSource.normalize(declared);
                if (file == null) {
                    error(field, "invalid path '" + declared + "' (must be relative and stay in the set)");
                    return;
                }
                String text = readFromLookup(file);
                if (text == null) {
                    error(field, "JS helper file '" + file + "' not found in the set or its includes");
                } else if (scripts.stream().noneMatch(s -> s.name().equals(file))) {
                    scripts.add(new ScriptHelperEngine.Script(file, text));
                }
            });
            List<String> scriptProblems = new ArrayList<>();
            ScriptHelperEngine engine = ScriptHelperEngine.load(scripts, libraries, scriptProblems);
            scriptProblems.forEach(problem -> error("helpers", problem));
            engine.helperNames().forEach((name, file) -> {
                if (setHelperNames.contains(name) || builtInHelperNames().contains(name)) {
                    overrides.add(file + ": function '" + name + "' overrides the helper '" + name + "'");
                }
            });
            overrides.addAll(engine.overrides());
            Set<String> globalNames = new LinkedHashSet<>(setHelperNames);
            globalNames.addAll(builtInHelperNames());
            globalNames.addAll(engine.helperNames().keySet());

            Set<String> files = new TreeSet<>(setTemplateFiles);
            try {
                source.list("").stream()
                        .filter(f -> f.endsWith(HBS) && !f.startsWith(TemplateSetSource.TESTS_FOLDER + "/") && !rawFiles.contains(f))
                        .forEach(files::add);
            } catch (UnsupportedOperationException | IOException e) {
                // only the manifest entries can be checked
            }
            for (String file : files) {
                try {
                    String text = source.exists(file) ? source.readString(file) : null;
                    if (text != null && JS_BLOCK.matcher(text).find()) {
                        var inline = ScriptHelperEngine.extractInline(file, text);
                        List<String> inlineProblems = new ArrayList<>();
                        var inlineEngine = ScriptHelperEngine.load(inline.scripts(), libraries, inlineProblems);
                        inlineProblems.forEach(problem -> error(file, "{{{{js}}}} block: " + problem));
                        inlineEngine.helperNames().keySet().stream().filter(globalNames::contains).distinct()
                                .forEach(name -> overrides.add(file + ": {{{{js}}}} function '" + name + "' overrides the helper '" + name + "' in this template"));
                    }
                } catch (ScriptHelperEngine.ScriptHelperException e) {
                    error(file, e.getMessage().replaceFirst("^" + Pattern.quote(file) + ": ", ""));
                } catch (IOException e) {
                    error(file, "cannot read: " + e.getMessage());
                }
            }
            return new JsHelpers(scripts, libraries, overrides);
        }

        /** True if {@code entry} names a folder of the set or its includes (has entries, or contains a {@code /}). */
        boolean isFolder(String entry) {
            if (entry.contains("/") || entry.contains("\\")) {
                return true;
            }
            for (TemplateSetSource lookup : lookupSources()) {
                try {
                    if (!lookup.list(entry).isEmpty()) {
                        return true;
                    }
                } catch (IOException | RuntimeException e) {
                    // cannot tell
                }
            }
            return false;
        }

        /** The set, then its includes. */
        List<TemplateSetSource> lookupSources() {
            List<TemplateSetSource> sources = new ArrayList<>();
            sources.add(source);
            sources.addAll(includes);
            return sources;
        }

        /** Text of the first set (the set, then its includes) having {@code file}; null if none. */
        String readFromLookup(String file) {
            for (TemplateSetSource lookup : lookupSources()) {
                try {
                    if (lookup.exists(file)) {
                        return lookup.readString(file);
                    }
                } catch (IOException e) {
                    error("helpers", "cannot read '" + file + "' from " + lookup.getDescription() + ": " + e.getMessage());
                    return null;
                }
            }
            return null;
        }

        /** Checks declared options against existing generator/templates fields; returns templates fields by option name. */
        Map<String, Field> checkOptionFields(Map<String, TemplateSetOption> options, Object base) {
            Map<String, Field> templatesFields = new LinkedHashMap<>();
            for (TemplateSetOption option : options.values()) {
                String field = (section.options.containsKey(option.getName()) ? path + "." : "") + "options." + option.getName();
                Field generatorField = generatorClass != null ? instanceField(generatorClass, option.getName()) : null;
                Field templatesField = instanceField(base.getClass(), option.getName());
                for (Field f : new Field[] {generatorField, templatesField}) {
                    String problem = f != null ? typeClash(option, f) : null;
                    if (problem != null) {
                        error(field, problem);
                    }
                }
                if (templatesField != null) {
                    templatesFields.put(option.getName(), templatesField);
                } else if (generatorField != null) {
                    templatesFields.put(option.getName(), null);
                }
            }
            return templatesFields;
        }

        <T> void applyOptionValues(TemplatesKind<T> kind, T base, Map<String, Object> optionValues, Map<String, Field> fields) {
            optionValues.forEach((name, value) -> {
                if (!fields.containsKey(name)) {
                    kind.addOption(base, name, value);
                    return;
                }
                Field field = fields.get(name);
                if (field != null) { // templates field: the manifest default replaces the Java default
                    try {
                        FieldUtils.writeField(field, base, MAPPER.convertValue(value, field.getType()), true);
                    } catch (IllegalAccessException | IllegalArgumentException e) {
                        throw new TemplateSetException(prefix + "options." + name + ": cannot set field '" + field.getName() + "': " + e.getMessage());
                    }
                }
                // generator-only fields: bound by the caller from TemplateSet.getOptionValues()
            });
        }
    }

    static Field instanceField(Class<?> type, String name) {
        Field field = FieldUtils.getField(type, name, true);
        return field != null && !Modifier.isStatic(field.getModifiers()) ? field : null;
    }

    /** Null if a value of the option type can be bound to the field, else the problem. */
    static String typeClash(TemplateSetOption option, Field field) {
        Class<?> type = ClassUtils.primitiveToWrapper(field.getType());
        boolean compatible = switch (option.getType()) {
            case string -> type == Object.class || CharSequence.class.isAssignableFrom(type);
            case bool -> type == Object.class || type == Boolean.class;
            case number -> type == Object.class || Number.class.isAssignableFrom(type);
            case enumeration -> type == Object.class || type == String.class || type.isEnum();
        };
        String declared = switch (option.getType()) {
            case bool -> "boolean";
            case enumeration -> "enum";
            default -> option.getType().name();
        };
        if (!compatible) {
            return "type '" + declared + "' clashes with existing field '" + field.getName() + "' of type " + field.getType().getSimpleName()
                    + " in " + field.getDeclaringClass().getSimpleName();
        }
        if (option.getType() == TemplateSetOption.Type.enumeration && type.isEnum()) {
            Set<String> constants = new LinkedHashSet<>();
            for (Object constant : type.getEnumConstants()) {
                constants.add(((Enum<?>) constant).name());
            }
            List<String> unknown = option.getValues().stream().filter(v -> !constants.contains(v)).toList();
            if (!unknown.isEmpty()) {
                return "values " + unknown + " are not constants of " + type.getSimpleName() + " " + constants + " (existing field '" + field.getName() + "')";
            }
        }
        return null;
    }

    static String baseFolder(String folder) {
        if (folder == null) {
            return null;
        }
        String normalized = TemplateSetSource.normalize(folder.replace('\\', '/').replaceAll("^/+", ""));
        return normalized == null || normalized.isEmpty() ? null : normalized;
    }

    /** Comparable template path: no leading '/', no {@code .hbs}, relative to the base templates folder when under it. */
    static String templateKey(String location, String baseFolder) {
        String key = location.replace('\\', '/').replaceAll("^/+", "");
        String normalized = TemplateSetSource.normalize(key);
        key = stripHbs(normalized != null ? normalized : key);
        if (baseFolder != null && key.startsWith(baseFolder + "/")) {
            key = key.substring(baseFolder.length() + 1);
        }
        return key;
    }

    private static final Pattern HANDLEBARS_EXPRESSION = Pattern.compile("\\{\\{[^}]*}}}?");

    /**
     * True if {@code key} matches a dynamic inherited template key, where each {@code {{...}}} part matches
     * {@code [^/]*} (e.g. {@code core/domain/jpa/Entity.java} matches {@code core/domain/{{persistence}}/Entity.java}).
     */
    static boolean matchesDynamic(String inheritedKey, String key) {
        if (!inheritedKey.contains("{{")) {
            return false;
        }
        StringBuilder regex = new StringBuilder();
        Matcher m = HANDLEBARS_EXPRESSION.matcher(inheritedKey);
        int last = 0;
        while (m.find()) {
            regex.append(Pattern.quote(inheritedKey.substring(last, m.start()))).append("[^/]*");
            last = m.end();
        }
        regex.append(Pattern.quote(inheritedKey.substring(last)));
        return key.matches(regex.toString());
    }

    static String stripHbs(String path) {
        return path.endsWith(HBS) ? path.substring(0, path.length() - HBS.length()) : path;
    }

    static boolean classpathExists(String path) {
        return ClassLoaderUtils.getClassLoader().getResource(path) != null;
    }

    /** Output format from the target file extension, null if unknown. */
    static OutputFormatType formatOf(String target) {
        if (target == null) {
            return null;
        }
        String t = target.toLowerCase(Locale.ROOT);
        if (t.endsWith(".java")) return OutputFormatType.JAVA;
        if (t.endsWith(".kt")) return OutputFormatType.KOTLIN;
        if (t.endsWith(".yml") || t.endsWith(".yaml")) return OutputFormatType.YAML;
        if (t.endsWith(".json")) return OutputFormatType.JSON;
        if (t.endsWith(".sql")) return OutputFormatType.SQL;
        if (t.endsWith(".feature")) return OutputFormatType.GHERKIN;
        if (t.endsWith(".md")) return OutputFormatType.MARKDOWN;
        if (t.endsWith(".jdl") || t.endsWith(".zdl")) return OutputFormatType.JDL;
        return null;
    }

    /**
     * Slot catalog: every public {@code List<TemplateInput> xxxTemplates} field is slot {@code xxx}, except the
     * {@link #NOT_RENDERED_SLOTS} declared by {@link ProjectTemplates} itself.
     */
    static Map<String, List<TemplateInput>> slots(ProjectTemplates templates) {
        return TemplatesKind.PROJECT_TEMPLATES.slots(templates, null);
    }

    /** Every non-static {@code Function} field of the base (any visibility; e.g. protected {@code skipEntityRepository}). */
    static Map<String, Function<Map<String, Object>, Boolean>> skipFunctions(Object templates) {
        Map<String, Function<Map<String, Object>, Boolean>> functions = new LinkedHashMap<>();
        for (Field field : FieldUtils.getAllFields(templates.getClass())) {
            if (Modifier.isStatic(field.getModifiers()) || !Function.class.isAssignableFrom(field.getType())) {
                continue;
            }
            if (field.getGenericType() instanceof ParameterizedType p && p.getActualTypeArguments().length == 2
                    && p.getActualTypeArguments()[1] != Boolean.class) {
                continue;
            }
            try {
                Object value = FieldUtils.readField(field, templates, true);
                if (value instanceof Function<?, ?> function) {
                    functions.putIfAbsent(field.getName(), (Function<Map<String, Object>, Boolean>) function);
                }
            } catch (IllegalAccessException | RuntimeException e) {
                // not readable
            }
        }
        return functions;
    }
}
