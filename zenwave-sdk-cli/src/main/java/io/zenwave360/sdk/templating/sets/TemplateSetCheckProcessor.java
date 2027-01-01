package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.commons.lang3.reflect.FieldUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.github.jknack.handlebars.HandlebarsException;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.plugins.ConfigurationProvider;
import io.zenwave360.sdk.processors.Processor;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.CliOutput;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.zdl.ProjectTemplates;

/**
 * Backs {@code TemplateSetCheckPlugin}: loads and validates the selected section(s) of a template set, prints the entries
 * table and documented options, and with {@code test}/{@code update} runs the {@code tests/<case>} snapshot cases
 * ({@code model.zdl}, {@code options.yml} with the target plugin id or section name as {@code plugin:}, {@code expected/**}).
 *
 * <p>Plugin of a section: its {@code plugin:} (FQ class name); else its key as plugin id; else (explicitly selected section)
 * {@code plugin=} or a test case {@code options.yml} {@code plugin:} naming a plugin. Sections without plugin are skipped
 * unless explicitly selected (then checked without generator specific checks).
 *
 * <p>By default only files present in {@code expected/} are compared (extra generated files are ignored, so snapshots do
 * not break on unrelated base template changes); a case without expected files fails. {@code strict=true} compares the
 * complete trees. {@code update=true} rewrites the existing expected files; {@code update=all} writes the whole generated
 * tree into {@code expected/} (creating snapshots, removing files no longer generated).
 */
public class TemplateSetCheckProcessor implements Processor, ConfigurationProvider {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final int MAX_DIFF_LINES = 200;

    private enum UpdateMode { NONE, CHANGED, ALL }

    @DocumentedOption(description = "Template set: directory, .zip, classpath: or https:// location, optionally followed by #section (name or JSON pointer)")
    public String templates;

    @DocumentedOption(description = "Section name to check (alias of #section), or the plugin id of test cases without plugin:; default: every section with a plugin")
    public String plugin;

    @DocumentedOption(description = "Run the tests/<case> snapshot tests", defaultValue = "false")
    public boolean test;

    @DocumentedOption(description = "Snapshot tests compare the complete generated tree with tests/<case>/expected (extra and missing files fail)", defaultValue = "false")
    public boolean strict;

    @DocumentedOption(description = "true: rewrite the files present in tests/<case>/expected from the current output; all: write the whole generated tree to expected/ (folder sets only)", defaultValue = "false")
    public String update;

    private Plugin configuration;

    @Override
    public void updateConfiguration(Plugin configuration, Map<String, Object> model) {
        this.configuration = configuration;
    }

    @Override
    public Map<String, Object> process(Map<String, Object> contextModel) {
        PrintStream out = CliOutput.stdout();
        if (templates == null || templates.isBlank()) {
            throw new ZenWaveException("templates option is required: the template set to check", ZenWaveException.EXIT_TOOL_FAILURE);
        }
        TemplateSetReference reference = TemplateSetReference.parse(templates, null).orElseThrow(() -> new ZenWaveException(
                "templates '" + templates + "': not a template set (expected a directory, a .zip file, classpath: or https:// location)",
                ZenWaveException.EXIT_TOOL_FAILURE));
        UpdateMode updateMode = updateMode();
        List<String> errors = new ArrayList<>();
        check(reference, out, errors);
        if (test || updateMode != UpdateMode.NONE) {
            runTests(reference, updateMode, out, errors);
        }
        if (!errors.isEmpty()) {
            out.println();
            out.println("FAILED: " + errors.size() + " problem(s)");
            errors.forEach(error -> out.println("  - " + error));
            throw new ZenWaveException(errors.size() + " problem(s) found in template set '" + templates + "'", ZenWaveException.EXIT_FINDINGS);
        }
        out.println();
        out.println("OK");
        return contextModel;
    }

    // ---- check

    private void check(TemplateSetReference reference, PrintStream out, List<String> errors) {
        String selector = reference.section() != null ? reference.section() : blankToNull(plugin);
        List<TemplateSetManifest.Section> sections = new ArrayList<>();
        List<TemplateSetManifest.Section> otherSections = new ArrayList<>();
        List<String> casePlugins = new ArrayList<>();
        try (TemplateSetSource source = openSource(reference)) {
            TemplateSetManifest manifest = TemplateSetManifestParser.parse(source.readManifest(), source.getDescription(), TemplateSetLoader.runningSdkVersion());
            if (selector != null) {
                sections.add(TemplateSetSections.resolve(manifest, source.getDescription(), selector));
                manifest.generators.values().stream().filter(s -> !s.key.equals(sections.get(0).key)).forEach(otherSections::add);
            } else {
                sections.addAll(manifest.generators.values());
            }
            if (selector != null) {
                casePlugins.addAll(casePlugins(source));
            }
        } catch (TemplateSetException e) {
            errors.addAll(e.getErrors());
            return;
        } catch (IOException e) {
            errors.add("cannot read " + TemplateSetSource.MANIFEST_FILE + ": " + e.getMessage());
            return;
        }
        int checked = 0;
        SharedTemplates shared = new SharedTemplates();
        for (TemplateSetManifest.Section section : sections) {
            String pluginName = sectionPlugin(section);
            if (pluginName == null && selector != null) { // explicitly selected: plugin= or a test case plugin:
                pluginName = TemplateSetLoader.resolvePlugin(plugin) != null ? plugin.trim() : casePlugins.stream().findFirst().orElse(null);
            }
            Class<? extends Plugin> pluginClass = TemplateSetLoader.resolvePlugin(pluginName);
            if (pluginClass == null && selector == null && section.plugin != null) {
                out.println("section '" + section.key + "': skipped (plugin " + section.plugin + " not on the classpath)");
                continue;
            }
            if (pluginClass == null && selector == null) {
                out.println("section '" + section.key + "': skipped (no plugin for section '" + section.key + "': declare plugin: <FQ class name>)");
                continue;
            }
            checkSection(reference, section.key, pluginClass, shared, out, errors);
            checked++;
        }
        // one section selected: shared partials are also compiled with the other sections' engines (plugin available),
        // silently, so a partial of another section is not reported for helpers only that section has
        for (TemplateSetManifest.Section other : otherSections) {
            Class<? extends Plugin> otherPlugin = TemplateSetLoader.resolvePlugin(sectionPlugin(other));
            if (otherPlugin != null) {
                checkSection(reference, other.key, otherPlugin, shared, new PrintStream(java.io.OutputStream.nullOutputStream()), new ArrayList<>());
            }
        }
        errors.addAll(shared.errors());
        if (checked == 0 && !sections.isEmpty()) {
            errors.add("nothing was checked: no section matches an available plugin (sections: " + String.join(", ", sections.stream().map(s -> s.key).toList())
                    + "); declare plugin: <FQ class name> in the sections, or use templates=<location>#<section>");
        }
    }

    private void checkSection(TemplateSetReference reference, String section, Class<? extends Plugin> pluginClass, SharedTemplates shared, PrintStream out,
            List<String> errors) {
        out.println("section '" + section + "'" + (pluginClass != null ? " (plugin " + pluginClass.getSimpleName() + ")" : ""));
        try (TemplateSetSource source = openSource(reference)) {
            TemplateSet set = TemplateSetLoader.forSource(source)
                    .authentication(configuration != null ? configuration.authentication : List.of())
                    .section(section)
                    .plugin(pluginClass)
                    .generator(pluginClass != null ? generatorClass(pluginClass) : null)
                    .kind(pluginClass != null ? templatesKind(generatorClass(pluginClass)) : null)
                    .options(configuration != null ? configuration.getOptions() : Map.of())
                    .sdkVersion(TemplateSetLoader.runningSdkVersion())
                    .skipRequiredOptions() // nothing is rendered: required values come from the test cases
                    .load();
            printEntries(set, out);
            printOptions(set, out);
            if (!set.getManifest().warnings.isEmpty()) {
                out.println("  warnings:");
                set.getManifest().warnings.forEach(warning -> out.println("    " + warning));
            }
            try {
                compileTemplates(set, pluginClass != null ? generatorClass(pluginClass) : null, shared, errors);
                if (!set.getHelperLibraries().isEmpty()) {
                    out.println("  helper libraries: " + String.join(", ", set.getHelperLibraries().stream().map(l -> l.id()).toList()));
                }
                List<String> overrides = set.getHelperOverrides();
                if (!overrides.isEmpty()) { // allowed (later wins), reported so unintended name clashes are visible
                    out.println("  warnings (helper overrides):");
                    overrides.forEach(warning -> out.println("    " + warning));
                }
            } finally {
                set.getSource().close(); // included sets (zip)
            }
        } catch (TemplateSetException e) {
            errors.addAll(e.getErrors());
        }
    }

    /**
     * Compiles the manifest entry templates and every {@code .hbs} file of the set outside {@code tests/} (partials
     * included) with an engine configured like a generator's: reports handlebars syntax errors (generation compiles lazily).
     * Raw entries (copied verbatim) are not compiled. The section's entries are reported directly; other files (partials,
     * shared templates) go to {@code shared}: reported only if they fail with every checked section's engine. Entry
     * templates of other sections are left to their section.
     */
    private static void compileTemplates(TemplateSet set, Class<?> generatorClass, SharedTemplates shared, List<String> errors) {
        String prefix = "template set '" + set.getManifest().name + "' (" + set.getSource().getDescription() + "): ";
        HandlebarsEngine engine = generatorEngine(set, generatorClass, prefix, errors);
        Set<String> entries = new LinkedHashSet<>();
        Set<String> locations = new LinkedHashSet<>();
        Set<String> rawFiles = new LinkedHashSet<>();
        set.getEntries().stream().filter(TemplateSet.ResolvedEntry::raw).map(TemplateSet.ResolvedEntry::templateLocation).forEach(rawFiles::add);
        set.getEntries().stream().filter(e -> !e.raw()).map(TemplateSet.ResolvedEntry::templateLocation).filter(l -> !l.contains("{{")).forEach(entries::add);
        List<String> otherSectionEntries = set.getManifest().generators.values().stream()
                .filter(s -> !s.key.equals(set.getSection().key))
                .flatMap(s -> s.templates.stream()).map(e -> e.template).filter(t -> t != null && !t.contains("{{"))
                .map(t -> t.endsWith(".hbs") ? t.substring(0, t.length() - ".hbs".length()) : t)
                .toList();
        try {
            set.getSource().list("").stream()
                    .filter(f -> f.endsWith(".hbs") && !f.startsWith(TemplateSetSource.TESTS_FOLDER + "/") && !rawFiles.contains(f))
                    .forEach(f -> locations.add(f.substring(0, f.length() - ".hbs".length())));
        } catch (UnsupportedOperationException | IOException e) {
            // remote sets cannot list: only the manifest entries are compiled
        }
        for (TemplateSetSource include : set.getIncludes()) { // included sets: their templates and partials are used by this set
            try {
                include.list("").stream()
                        .filter(f -> f.endsWith(".hbs") && !f.startsWith(TemplateSetSource.TESTS_FOLDER + "/"))
                        .forEach(f -> locations.add(f.substring(0, f.length() - ".hbs".length())));
            } catch (UnsupportedOperationException | IOException e) {
                // remote includes cannot list
            }
        }
        for (String location : entries) {
            String error = compile(engine, location);
            if (error != null) {
                errors.add(prefix + error);
            }
        }
        for (String location : locations) {
            if (entries.contains(location) || otherSectionEntries.stream().anyMatch(t -> location.equals(t) || location.endsWith("/" + t))) {
                continue;
            }
            String error = compile(engine, location);
            shared.compiled(location, error != null ? prefix + error : null);
        }
    }

    /** Error text of compiling {@code location}, null if it compiles. */
    private static String compile(HandlebarsEngine engine, String location) {
        try {
            engine.getHandlebars().compile(location);
            return null;
        } catch (HandlebarsException e) {
            return location + ".hbs: invalid handlebars template: " + e.getMessage();
        } catch (IOException e) {
            return location + ".hbs: cannot read: " + e.getMessage();
        }
    }

    /**
     * Engine configured as when generating, on a new generator instance: for a {@link TemplateSetAware} generator its
     * helpers and the set handed over; for a {@link ProjectTemplates} generator the templates helpers for that generator
     * (set customizers last, as {@code MainGenerator}); then the set registered (template source, skip*, libraries, JS
     * helpers). A generator that cannot be configured is reported; a plain engine with the set is used then.
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static HandlebarsEngine generatorEngine(TemplateSet set, Class<?> generatorClass, String prefix, List<String> errors) {
        HandlebarsEngine engine = null;
        if (generatorClass != null && io.zenwave360.sdk.generators.Generator.class.isAssignableFrom(generatorClass)) {
            try {
                var generator = (io.zenwave360.sdk.generators.Generator) generatorClass.getDeclaredConstructor().newInstance();
                if (generator.getTemplateEngine() instanceof HandlebarsEngine generatorEngine) {
                    if (generator instanceof TemplateSetAware aware) {
                        aware.useTemplateSet(set, set.getTemplatesInstance());
                    } else if (set.getTemplatesInstance() instanceof ProjectTemplates projectTemplates) {
                        projectTemplates.getTemplateHelpers(generator).stream()
                                .sorted(Comparator.comparing(helper -> helper instanceof HandlebarsEngine.Customizer))
                                .forEach(generatorEngine::registerHelpers);
                    }
                    engine = generatorEngine;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : e;
                errors.add(prefix + "cannot configure " + generatorClass.getSimpleName() + " to check the templates (helpers of the generator are missing): " + cause);
            }
        }
        if (engine == null) {
            engine = new HandlebarsEngine();
            if (set.getTemplatesInstance() instanceof ProjectTemplates projectTemplates) {
                final HandlebarsEngine projectEngine = engine;
                projectTemplates.getTemplateHelpers(null).forEach(projectEngine::registerHelpers);
            }
        }
        engine.registerHelpers(set);
        return engine;
    }

    /**
     * Files compiled by more than one section (partials, shared templates): a missing helper may only exist in another
     * section's engine, so a file is a problem only if it failed with every section that compiled it (first error kept).
     */
    private static final class SharedTemplates {
        private final Map<String, String> failures = new LinkedHashMap<>();
        private final Set<String> compiledOk = new LinkedHashSet<>();

        void compiled(String location, String error) {
            if (error == null) {
                compiledOk.add(location);
            } else {
                failures.putIfAbsent(location, error);
            }
        }

        List<String> errors() {
            return failures.entrySet().stream().filter(e -> !compiledOk.contains(e.getKey())).map(Map.Entry::getValue).toList();
        }
    }

    private static void printEntries(TemplateSet set, PrintStream out) {
        List<String[]> rows = new ArrayList<>();
        boolean hasForEach = set.getEffectiveEntries().stream().anyMatch(entry -> entry.forEach() != null);
        rows.add(row(hasForEach, "slot", "forEach", "template", "origin", "target", "when"));
        for (TemplateSet.ResolvedEntry entry : set.getEffectiveEntries()) {
            var forEach = entry.forEach();
            rows.add(row(hasForEach, s(entry.slot()), forEach == null ? "" : forEach.expression() + " as " + forEach.as(), s(entry.templateLocation()),
                    s(entry.origin()) + (entry.raw() ? ", raw" : ""), s(entry.target()), s(entry.when())));
        }
        int[] widths = new int[rows.get(0).length];
        rows.forEach(row -> {
            for (int i = 0; i < row.length; i++) {
                widths[i] = Math.max(widths[i], row[i].length());
            }
        });
        for (String[] row : rows) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < row.length; i++) {
                line.append(i == row.length - 1 ? row[i] : String.format("%-" + widths[i] + "s | ", row[i]));
            }
            out.println("  " + line);
        }
    }

    /** The cells of a row, without the {@code forEach} one when no entry has it. */
    private static String[] row(boolean hasForEach, String slot, String forEach, String... cells) {
        List<String> row = new ArrayList<>(hasForEach ? List.of(slot, forEach) : List.of(slot));
        row.addAll(List.of(cells));
        return row.toArray(new String[0]);
    }

    private static void printOptions(TemplateSet set, PrintStream out) {
        if (set.getOptions().isEmpty()) {
            return;
        }
        out.println("  options:");
        set.getOptions().values().forEach(option -> out.println("    " + option.getName() + " (" + option.getType() + (option.isRequired() ? ", required" : "")
                + (option.getDefaultValue() != null ? ", default " + option.getDefaultValue() : "")
                + (option.getValues().isEmpty() ? "" : ", values " + option.getValues()) + ")"
                + (option.getDescription() != null ? ": " + option.getDescription() : "")));
    }

    // ---- snapshot tests

    private UpdateMode updateMode() {
        String value = update == null ? "" : update.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (value) {
            case "", "false" -> UpdateMode.NONE;
            case "true" -> UpdateMode.CHANGED;
            case "all" -> UpdateMode.ALL;
            default -> throw new ZenWaveException("update '" + update + "': expected true, all or false", ZenWaveException.EXIT_TOOL_FAILURE);
        };
    }

    private void runTests(TemplateSetReference reference, UpdateMode updateMode, PrintStream out, List<String> errors) {
        if (updateMode != UpdateMode.NONE && reference.kind() != TemplateSetReference.Kind.FOLDER) {
            errors.add("update=" + update.trim() + " needs a folder template set (got " + reference.kind().name().toLowerCase() + ")");
            return;
        }
        if (reference.kind() == TemplateSetReference.Kind.REMOTE) {
            errors.add("tests are not supported on remote template sets: run TemplateSetCheck on the local checkout");
            return;
        }
        try (TemplateSetSource source = openSource(reference)) {
            Set<String> cases = new LinkedHashSet<>();
            for (String file : source.listTests()) {
                String[] parts = file.split("/");
                if (parts.length > 2 && parts[0].equals(TemplateSetSource.TESTS_FOLDER)) {
                    cases.add(parts[1]);
                }
            }
            out.println();
            out.println(cases.isEmpty() ? "no tests found under tests/" : "tests: " + cases.size() + " case(s)");
            TemplateSetManifest manifest = cases.isEmpty() ? null : parseQuietly(source);
            for (String testCase : cases) {
                runCase(reference, source, manifest, testCase, updateMode, out, errors);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void runCase(TemplateSetReference reference, TemplateSetSource source, TemplateSetManifest manifest, String testCase, UpdateMode updateMode,
            PrintStream out, List<String> errors) {
        String root = TemplateSetSource.TESTS_FOLDER + "/" + testCase + "/";
        List<String> problems = new ArrayList<>();
        int checked = 0;
        int updated = 0;
        int removed = 0;
        List<String> warnings = new ArrayList<>();
        Path temp = null;
        try {
            temp = Files.createTempDirectory("zw-template-set-check");
            Map<String, Object> caseOptions = source.exists(root + "options.yml")
                    ? YAML.readValue(source.readString(root + "options.yml"), LinkedHashMap.class) : new LinkedHashMap<String, Object>();
            // whole case folder (minus expected/) so relative references (api uri, includes) resolve
            Path caseDir = temp.resolve("case");
            for (String file : source.list(TemplateSetSource.TESTS_FOLDER + "/" + testCase)) {
                String relative = file.substring(root.length());
                if (relative.startsWith("expected/")) {
                    continue;
                }
                Path target = caseDir.resolve(relative);
                Files.createDirectories(target.getParent());
                try (var in = source.open(file)) {
                    Files.copy(in, target);
                }
            }
            Path generated = temp.resolve("generated");

            Object casePlugin = caseOptions.remove("plugin");
            String caseName = casePlugin != null ? casePlugin.toString().trim() : blankToNull(plugin);
            String section = reference.section();
            // case plugin: a plugin id/class name, else a section name (that section and its plugin)
            String casePluginName = null;
            if (caseName != null) {
                if (TemplateSetLoader.resolvePlugin(caseName) != null) {
                    casePluginName = caseName;
                } else if (manifest != null && manifest.generators.containsKey(caseName)) {
                    section = caseName;
                } else {
                    throw new IllegalStateException("plugin '" + caseName + "' in " + root + "options.yml is neither an available plugin nor a section");
                }
            }
            if (section == null && casePluginName == null && manifest != null && manifest.generators.size() == 1) {
                section = manifest.generators.keySet().iterator().next();
            }
            TemplateSetManifest.Section targetSection = effectiveSection(manifest, section, casePluginName, reference.location());
            String pluginName = targetSection != null ? sectionPlugin(targetSection) : null;
            if (pluginName == null) {
                pluginName = casePluginName;
            }
            if (pluginName == null) {
                throw new IllegalStateException(targetSection != null
                        ? "no plugin for section '" + targetSection.key + "': declare plugin: <FQ class name> or add 'plugin: <id>' to " + root + "options.yml"
                        : "no plugin: add 'plugin: <id or section>' to " + root + "options.yml or select a section with templates=<location>#<section>");
            }
            Class<? extends Plugin> pluginClass = TemplateSetLoader.resolvePlugin(pluginName);
            Plugin generator = pluginClass != null ? pluginClass.getDeclaredConstructor().newInstance() : Plugin.of(pluginName);
            Class<?> generatorClass = generatorClass(pluginClass);
            boolean templateSetAware = generatorClass != null && TemplateSetAware.class.isAssignableFrom(generatorClass);
            if (templateSetAware) { // AsyncAPI generators: apiFile (relative to the case folder) instead of model.zdl
                Object apiFile = caseOptions.get("apiFile");
                if (apiFile == null && Files.isRegularFile(caseDir.resolve("asyncapi.yml"))) {
                    apiFile = "asyncapi.yml";
                }
                if (apiFile == null) {
                    throw new IllegalStateException("missing apiFile: add 'apiFile: <file relative to the case folder>' to " + root + "options.yml");
                }
                String api = apiFile.toString();
                if (!api.contains(":") && !Path.of(api).isAbsolute()) {
                    caseOptions.put("apiFile", caseDir.resolve(api).toUri().toString());
                }
            } else {
                if (!source.exists(root + "model.zdl")) {
                    throw new IllegalStateException("missing " + root + "model.zdl");
                }
                Path model = caseDir.resolve("model.zdl");
                if (targetSection != null && targetSection.types != null) {
                    warnings.addAll(unmappedTypes(model, targetSection.types));
                }
                generator.withOption("zdlFile", model.toString());
            }
            generator.withOptions(caseOptions);
            generator.withOption("targetFolder", generated.toString());
            generator.withOption("templates", section == null ? reference.location() : reference.location() + "#" + section);
            new MainGenerator().generate(generator);

            String expectedRoot = root + "expected/";
            List<String> expectedFiles = source.list(root + "expected").stream().map(file -> file.substring(expectedRoot.length())).toList();
            Set<String> generatedFiles = relativeFiles(generated);
            if (updateMode == UpdateMode.ALL) { // expected/ becomes the generated tree
                Path expectedDir = Path.of(reference.location()).resolve(expectedRoot);
                for (String relative : generatedFiles) {
                    checked++;
                    byte[] actual = Files.readAllBytes(generated.resolve(relative));
                    if (!expectedFiles.contains(relative) || !sameContent(readBytes(source, expectedRoot + relative), actual)) {
                        Path target = expectedDir.resolve(relative);
                        Files.createDirectories(target.getParent());
                        writeSnapshot(target, actual);
                        updated++;
                    }
                }
                for (String relative : expectedFiles) {
                    if (!generatedFiles.contains(relative)) {
                        Files.delete(expectedDir.resolve(relative));
                        removed++;
                    }
                }
            } else if (expectedFiles.isEmpty()) {
                problems.add("no expected files: add files under " + expectedRoot + " or run with update=all to create them");
            } else {
                for (String relative : expectedFiles) {
                    checked++;
                    Path actualFile = generated.resolve(relative);
                    if (!Files.isRegularFile(actualFile)) {
                        problems.add("missing generated file: " + relative);
                        continue;
                    }
                    byte[] expected = readBytes(source, expectedRoot + relative);
                    byte[] actual = Files.readAllBytes(actualFile);
                    if (sameContent(expected, actual)) {
                        continue;
                    }
                    if (updateMode == UpdateMode.CHANGED) {
                        writeSnapshot(Path.of(reference.location()).resolve(expectedRoot + relative), actual);
                        updated++;
                    } else if (isText(expected) && isText(actual)) {
                        problems.add("different: " + relative + "\n" + diff(text(expected), text(actual)));
                    } else {
                        problems.add("different: " + relative + " (binary: expected " + expected.length + " bytes, actual " + actual.length + " bytes)");
                    }
                }
                if (strict) {
                    generatedFiles.stream().filter(relative -> !expectedFiles.contains(relative))
                            .forEach(relative -> problems.add("unexpected generated file: " + relative + " (strict=true)"));
                }
            }
        } catch (Exception e) {
            problems.add("cannot run case: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
        } finally {
            deleteQuietly(temp);
        }
        String status = !problems.isEmpty() ? "FAIL"
                : updateMode == UpdateMode.ALL ? "UPDATED " + updated + " of " + checked + " file(s)" + (removed > 0 ? ", removed " + removed : "")
                : updateMode == UpdateMode.CHANGED ? "UPDATED " + updated + " of " + checked + " file(s)"
                : "PASS (" + checked + " file(s))";
        out.println("  " + testCase + ": " + status);
        if (!warnings.isEmpty()) {
            out.println("    warnings:");
            warnings.forEach(warning -> out.println("      " + warning));
        }
        for (String problem : problems) {
            out.println("    " + problem.replace("\n", "\n    "));
            errors.add("test '" + testCase + "': " + problem.lines().findFirst().orElse(problem));
        }
    }

    // ---- helpers

    /** Same selection as generation: explicit section (name or JSON pointer), else the section keyed by the plugin id. */
    private static TemplateSetManifest.Section effectiveSection(TemplateSetManifest manifest, String section, String pluginName, String description) {
        if (manifest == null) {
            return null;
        }
        try {
            if (section != null) {
                return TemplateSetSections.resolve(manifest, description, section);
            }
            Class<?> pluginClass = pluginName != null ? TemplateSetLoader.resolvePlugin(pluginName) : null;
            if (pluginClass != null) {
                for (String key : TemplateSetLoader.pluginNames(pluginClass)) {
                    if (manifest.generators.containsKey(key)) {
                        return manifest.generators.get(key);
                    }
                }
            }
        } catch (TemplateSetException e) {
            // generation reports it
        }
        return null;
    }

    /** Field types of the case model that are neither mapped by {@code types:} nor ZDL entity/enum/input/output/event names. */
    @SuppressWarnings("unchecked")
    private static List<String> unmappedTypes(Path model, Map<String, String> types) {
        List<String> warnings = new ArrayList<>();
        try {
            Map<String, Object> zdl = (Map<String, Object>) new ZDLParser().withZdlFile(model.toString()).parse().get("zdl");
            if (zdl == null) {
                return warnings;
            }
            Set<String> known = new LinkedHashSet<>(types.keySet());
            for (String kind : List.of("entities", "enums", "inputs", "outputs", "events")) {
                Object group = zdl.get(kind);
                if (group instanceof Map<?, ?> map) {
                    map.keySet().forEach(name -> known.add(String.valueOf(name)));
                }
            }
            Set<String> reported = new LinkedHashSet<>();
            for (String kind : List.of("entities", "inputs", "outputs", "events")) {
                if (!(zdl.get(kind) instanceof Map<?, ?> group)) {
                    continue;
                }
                for (Map.Entry<?, ?> owner : group.entrySet()) {
                    if (!(owner.getValue() instanceof Map<?, ?> ownerMap) || !(ownerMap.get("fields") instanceof Map<?, ?> fields)) {
                        continue;
                    }
                    for (Map.Entry<?, ?> field : fields.entrySet()) {
                        Object type = field.getValue() instanceof Map<?, ?> fieldMap ? fieldMap.get("type") : null;
                        if (type != null && !known.contains(type.toString())
                                && reported.add(type + "|" + owner.getKey() + "." + field.getKey())) {
                            warnings.add("type '" + type + "' of " + owner.getKey() + "." + field.getKey() + " is not mapped in types: (rendered as-is)");
                        }
                    }
                }
            }
        } catch (Exception e) {
            warnings.add("cannot check mapped types: " + e.getMessage());
        }
        return warnings;
    }

    private TemplateSetSource openSource(TemplateSetReference reference) {
        return reference.openSource(configuration != null ? configuration.authentication : List.of(),
                configuration != null ? configuration.getOptions() : Map.of());
    }

    /** Plugin of a section: its {@code plugin:} (FQ class name), else its key when it names a plugin; null if none. */
    private static String sectionPlugin(TemplateSetManifest.Section section) {
        if (section.plugin != null) {
            return section.plugin;
        }
        return TemplateSetLoader.resolvePlugin(section.key) != null ? section.key : null;
    }

    /** {@code plugin:} values of the test cases {@code options.yml} that name an available plugin. */
    private static List<String> casePlugins(TemplateSetSource source) {
        List<String> plugins = new ArrayList<>();
        try {
            for (String file : source.listTests()) {
                String[] parts = file.split("/");
                if (parts.length == 3 && parts[0].equals(TemplateSetSource.TESTS_FOLDER) && parts[2].equals("options.yml")) {
                    Object value = YAML.readValue(source.readString(file), LinkedHashMap.class).get("plugin");
                    if (value != null && TemplateSetLoader.resolvePlugin(value.toString()) != null && !plugins.contains(value.toString().trim())) {
                        plugins.add(value.toString().trim());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // remote sets / unreadable cases: no case plugins
        }
        return plugins;
    }

    /** Manifest for the test cases; null if it cannot be read or parsed (already reported by the check). */
    private static TemplateSetManifest parseQuietly(TemplateSetSource source) {
        try {
            return TemplateSetManifestParser.parse(source.readManifest(), source.getDescription(), TemplateSetLoader.runningSdkVersion());
        } catch (TemplateSetException | IOException e) {
            return null;
        }
    }

    /** Templates kind of a {@link TemplateSetAware} generator class; null (default kind) for others. */
    private static TemplatesKind<?> templatesKind(Class<?> generatorClass) {
        if (generatorClass != null && TemplateSetAware.class.isAssignableFrom(generatorClass)) {
            try {
                return ((TemplateSetAware<?>) generatorClass.getDeclaredConstructor().newInstance()).templatesKind();
            } catch (ReflectiveOperationException e) {
                // default kind
            }
        }
        return null;
    }

    /**
     * Generator of a plugin: the chain class with a {@code templates} field of type {@link ProjectTemplates}, or implementing
     * {@link TemplateSetAware} (AsyncAPI generators).
     */
    private static Class<?> generatorClass(Class<? extends Plugin> pluginClass) {
        if (pluginClass == null) {
            return null;
        }
        try {
            for (Class<?> chainClass : pluginClass.getDeclaredConstructor().newInstance().getChain()) {
                if (TemplateSetAware.class.isAssignableFrom(chainClass)) {
                    return chainClass;
                }
                var field = FieldUtils.getField(chainClass, "templates");
                if (field != null && ProjectTemplates.class.isAssignableFrom(field.getType())) {
                    return chainClass;
                }
            }
        } catch (ReflectiveOperationException e) {
            // no generator class: skips the option clash check
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String s(String value) {
        return value == null ? "" : value;
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n");
    }

    private static byte[] readBytes(TemplateSetSource source, String path) throws IOException {
        try (var in = source.open(path)) {
            return in.readAllBytes();
        }
    }

    private static boolean isText(byte[] bytes) {
        return TemplateOutput.isText(bytes);
    }

    private static String text(byte[] bytes) {
        return normalize(new String(bytes, StandardCharsets.UTF_8));
    }

    /** Text files compare with normalized line endings; binary files (raw outputs) byte for byte. */
    private static boolean sameContent(byte[] expected, byte[] actual) {
        if (java.util.Arrays.equals(expected, actual)) {
            return true;
        }
        return isText(expected) && isText(actual) && ignoringGeneratedDate(text(expected)).equals(ignoringGeneratedDate(text(actual)));
    }

    /** {@code @Generated(... date = "...")} changes on every run: its date is not compared (also when wrapped by a formatter). */
    private static final java.util.regex.Pattern GENERATED_DATE = java.util.regex.Pattern.compile("(Generated\\([^)]*?date\\s*=\\s*)\"[^\"]*\"");

    static String ignoringGeneratedDate(String text) {
        return GENERATED_DATE.matcher(text).replaceAll("$1\"\"");
    }

    /** Text snapshots are written with normalized line endings, binary ones verbatim. */
    private static void writeSnapshot(Path target, byte[] actual) throws IOException {
        if (isText(actual)) {
            Files.writeString(target, text(actual), StandardCharsets.UTF_8);
        } else {
            Files.write(target, actual);
        }
    }

    /** Files under {@code dir} as sorted '/' relative paths; empty if it does not exist. */
    private static Set<String> relativeFiles(Path dir) throws IOException {
        Set<String> files = new java.util.TreeSet<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile).forEach(file -> files.add(dir.relativize(file).toString().replace('\\', '/')));
            }
        }
        return files;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            // best effort
        }
    }

    /** Line diff ({@code -} expected, {@code +} actual), unchanged runs collapsed, capped. */
    static String diff(String expected, String actual) {
        String[] a = expected.split("\n", -1);
        String[] b = actual.split("\n", -1);
        int[][] lcs = new int[a.length + 1][b.length + 1];
        for (int i = a.length - 1; i >= 0; i--) {
            for (int j = b.length - 1; j >= 0; j--) {
                lcs[i][j] = a[i].equals(b[j]) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        List<String> lines = new ArrayList<>();
        int i = 0, j = 0, unchanged = 0;
        while (i < a.length || j < b.length) {
            if (i < a.length && j < b.length && a[i].equals(b[j])) {
                unchanged++;
                i++;
                j++;
                continue;
            }
            if (unchanged > 0) {
                lines.add("  ... " + unchanged + " unchanged line(s)");
                unchanged = 0;
            }
            if (j >= b.length || (i < a.length && lcs[i + 1][j] >= lcs[i][j + 1])) {
                lines.add("- " + a[i++]);
            } else {
                lines.add("+ " + b[j++]);
            }
        }
        if (lines.size() > MAX_DIFF_LINES) {
            int total = lines.size();
            lines = new ArrayList<>(lines.subList(0, MAX_DIFF_LINES));
            lines.add("  ... diff truncated (" + total + " lines)");
        }
        return String.join("\n", lines);
    }
}
