package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.utils.CliOutput;

class TemplateSetCheckPluginTest {

    static final String SET_FOLDER = "src/test/resources/template-sets/main-generator";

    @TempDir
    Path tempDir;

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private String run(Plugin plugin) throws Exception {
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(plugin);
        } finally {
            CliOutput.setStdout(null);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void shortNameResolvesPlugin() throws Exception {
        assertEquals(TemplateSetCheckPlugin.class, Plugin.of("TemplateSetCheck").getClass());
    }

    @Test
    void printsTableAndOptionsForSelectedSection() throws Exception {
        String output = run(new TemplateSetCheckPlugin().withOption("templates", SET_FOLDER + "#set-test"));
        assertTrue(output.contains("section 'set-test'"), output);
        assertTrue(output.contains("slot"), output);
        assertTrue(output.contains("templates/Readme.md") && output.contains("README-{{idType}}.md"), output);
        assertTrue(output.contains("idType (enumeration, default Long, values [Long, UUID])"), output);
        assertTrue(output.contains("greeting (string, default hello)"), output);
        assertTrue(output.trim().endsWith("OK"), output);
    }

    @Test
    void pluginOptionIsSectionAlias() throws Exception {
        String output = run(new TemplateSetCheckPlugin().withOption("templates", SET_FOLDER).withOption("plugin", "other-section"));
        assertTrue(output.contains("section 'other-section'") && output.contains("OTHER.md"), output);
        assertTrue(!output.contains("section 'set-test'"), output);
    }

    @Test
    void validationErrorsAreCollectedAndFail() throws Exception {
        Path set = tempDir.resolve("bad");
        Files.createDirectories(set);
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: bad
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    templates:
                      - slot: nope
                        template: templates/a.hbs
                        target: a.txt
                      - slot: single
                        template: templates/missing.hbs
                        target: b.txt
                """);
        var plugin = new TemplateSetCheckPlugin().withOption("templates", set + "#set-test");
        var ex = assertThrows(ZenWaveException.class, () -> run(plugin));
        assertEquals(ZenWaveException.EXIT_FINDINGS, ex.getExitCode());
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("FAILED: 3 problem(s)"), output);
        assertTrue(output.contains("unknown slot") || output.contains("nope"), output);
        assertTrue(output.contains("missing.hbs"), output);
    }

    @Test
    void helperLibrariesAndOverridesAreReportedAsWarnings() throws Exception {
        Path set = tempDir.resolve("libs");
        Files.createDirectories(set.resolve("helpers"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: libs
                helpers: [ naming, helpers/a.js ]
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    helpers: [ java ]
                """);
        Files.writeString(set.resolve("helpers/a.js"), "function upper(s) { return s; }\nhelpers.naming.plural = function (n) { return n + 'es'; };");
        String output = run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test"));
        assertTrue(output.contains("helper libraries: naming, java"), output);
        assertTrue(output.contains("warnings (helper overrides):"), output);
        assertTrue(output.contains("helpers/a.js: function 'upper' overrides the helper 'upper'"), output);
        assertTrue(output.contains("helpers/a.js: overrides library function naming.plural"), output);
        assertTrue(output.trim().endsWith("OK"), output);

        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: libs
                helpers: [ nope ]
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                """);
        assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test")));
        assertTrue(captured.toString(StandardCharsets.UTF_8).contains("unknown helper library 'nope'"));
    }

    @Test
    void tableShowsEffectiveEntriesWithMarkers() throws Exception {
        String output = run(new TemplateSetCheckPlugin().withOption("templates", SET_FOLDER + "#set-test"));
        assertTrue(output.contains("template-sets/sample-base/src/main/java/Entity.java") && output.contains("| inherited "), output);
        assertTrue(output.contains("inherited, removed if location = src/main/java/mongodb/Mapper.java"), output);
    }

    @Test
    void malformedTemplateBodiesAreReported() throws Exception {
        Path set = tempDir.resolve("malformed");
        Files.createDirectories(set.resolve("templates"));
        Files.createDirectories(set.resolve("partials"));
        Files.createDirectories(set.resolve("tests/basic/expected"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: malformed
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    templates:
                      - { slot: single, template: templates/Bad.md.hbs, target: bad.md }
                      - { slot: single, template: templates/Good.md.hbs, target: good.md }
                """);
        Files.writeString(set.resolve("templates/Bad.md.hbs"), "{{#if x}}never closed");
        Files.writeString(set.resolve("templates/Good.md.hbs"), "{{> partials/broken}}");
        Files.writeString(set.resolve("partials/broken.hbs"), "{{/each}}");
        Files.writeString(set.resolve("tests/basic/expected/Ignored.hbs"), "{{#if}}");
        var ex = assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test")));
        assertEquals(ZenWaveException.EXIT_FINDINGS, ex.getExitCode());
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("FAILED: 2 problem(s)"), output);
        assertTrue(output.contains("templates/Bad.md.hbs: invalid handlebars template"), output);
        assertTrue(output.contains("partials/broken.hbs: invalid handlebars template"), output);
    }

    @Test
    void sectionHelpersCheckTheirOwnTemplatesAndSharedPartials() throws Exception {
        Path set = tempDir.resolve("two-sections");
        Files.createDirectories(set.resolve("helpers"));
        Files.createDirectories(set.resolve("a"));
        Files.createDirectories(set.resolve("b"));
        Files.createDirectories(set.resolve("partials"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: two
                generators:
                  section-a:
                    plugin: %1$s
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    helpers: [ helpers/a.js ]
                    templates:
                      - { slot: single, template: a/A.md.hbs, target: a.md }
                  section-b:
                    plugin: %1$s
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    helpers: [ helpers/b.js ]
                    templates:
                      - { slot: single, template: b/B.md.hbs, target: b.md }
                """.formatted(MainGeneratorTemplateSetTest.SetTestPlugin.class.getName()));
        Files.writeString(set.resolve("helpers/a.js"), "function fnA(x) { return x; }");
        Files.writeString(set.resolve("helpers/b.js"), "function fnB(x) { return x; }");
        Files.writeString(set.resolve("a/A.md.hbs"), "{{fnA name}} {{> partials/onlyA}}");
        Files.writeString(set.resolve("b/B.md.hbs"), "{{fnB name}}");
        Files.writeString(set.resolve("partials/onlyA.hbs"), "{{fnA name}}");
        Files.writeString(set.resolve("partials/bad.hbs"), "{{nope name}}");
        var ex = assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set.toString())));
        assertEquals(ZenWaveException.EXIT_FINDINGS, ex.getExitCode());
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("FAILED: 1 problem(s)"), output);
        assertTrue(output.contains("partials/bad.hbs: invalid handlebars template") && output.contains("could not find helper: 'nope'"), output);

        Files.delete(set.resolve("partials/bad.hbs"));
        captured.reset();
        assertTrue(run(new TemplateSetCheckPlugin().withOption("templates", set.toString())).trim().endsWith("OK"));
        captured.reset();
        String selected = run(new TemplateSetCheckPlugin().withOption("templates", set + "#section-b"));
        assertTrue(selected.trim().endsWith("OK"), "partial of section-a checked with section-a too: " + selected);
        assertTrue(!selected.contains("section 'section-a'"), selected);
    }

    @Test
    void nothingCheckedFails() throws Exception {
        Path set = tempDir.resolve("unknown-plugin");
        Files.createDirectories(set);
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: unknown
                generators:
                  no-such-plugin: {}
                """);
        var ex = assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set.toString())));
        assertEquals(ZenWaveException.EXIT_FINDINGS, ex.getExitCode());
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("section 'no-such-plugin': skipped (no plugin for section 'no-such-plugin': declare plugin: <FQ class name>)"), output);
        assertTrue(output.contains("nothing was checked: no section matches an available plugin (sections: no-such-plugin)"), output);
    }

    @Test
    void sectionPluginTellsWhichGeneratorToCheck() throws Exception {
        Path set = tempDir.resolve("custom");
        Files.createDirectories(set);
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: custom
                generators:
                  custom-name:
                    plugin: %s
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                  no-plugin:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                """.formatted(MainGeneratorTemplateSetTest.SetTestPlugin.class.getName()));
        String output = run(new TemplateSetCheckPlugin().withOption("templates", set.toString()));
        assertTrue(output.contains("section 'custom-name' (plugin SetTestPlugin)"), output);
        assertTrue(output.contains("section 'no-plugin': skipped (no plugin for section 'no-plugin': declare plugin: <FQ class name>)"), output);
        assertTrue(output.trim().endsWith("OK"), output);
    }

    @Test
    void unknownKeysListedAsWarnings() throws Exception {
        Path set = tempDir.resolve("typo");
        Files.createDirectories(set);
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: typo
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    remvoe: [ x ]
                """);
        String output = run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test"));
        assertTrue(output.contains("warnings:") && output.contains("generators.set-test.remvoe: unknown key (ignored"), output);
        assertTrue(output.trim().endsWith("OK"), output);
    }

    @Test
    void staticCheckDoesNotRequireRequiredOptions() throws Exception {
        Path set = tempDir.resolve("required");
        Files.createDirectories(set);
        String manifest = """
                name: required
                options:
                  packageName: { type: string, required: true }
                  mode: { type: enum, values: [a, b], required: true%s }
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                """;
        Files.writeString(set.resolve("zenwave-templates.yml"), manifest.formatted(""));
        String output = run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test"));
        assertTrue(output.contains("packageName (string, required)") && output.trim().endsWith("OK"), output);

        // provided values and defaults are still validated
        captured.reset();
        assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test").withOption("mode", "c")));
        assertTrue(captured.toString(StandardCharsets.UTF_8).contains("options.mode: 'c' is not one of [a, b]"), captured.toString(StandardCharsets.UTF_8));

        Files.writeString(set.resolve("zenwave-templates.yml"), manifest.formatted(", default: c"));
        captured.reset();
        assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test")));
        assertTrue(captured.toString(StandardCharsets.UTF_8).contains("options.mode.default: 'c' is not one of [a, b]"), captured.toString(StandardCharsets.UTF_8));
    }

    @Test
    void notATemplateSetIsToolFailure() {
        var ex = assertThrows(ZenWaveException.class, () -> run(new TemplateSetCheckPlugin().withOption("templates", "NoSuchSet")));
        assertEquals(ZenWaveException.EXIT_TOOL_FAILURE, ex.getExitCode());
    }

    @Test
    void diffMarksChangedLines() {
        String diff = TemplateSetCheckProcessor.diff("a\nb\nc", "a\nB\nc");
        assertEquals("  ... 1 unchanged line(s)\n- b\n+ B\n", diff + "\n");
    }
}
