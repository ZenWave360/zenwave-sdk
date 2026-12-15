package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.generators.ZDLProjectGenerator;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.OutputFormatType;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateSetLoaderTest {

    static final String BASE = "template-sets/sample-base";
    static final String SAMPLE = SampleProjectTemplates.class.getName();

    @TempDir
    Path set;

    static class BackendApplicationDefaultPlugin {}
    static class OpenAPIControllersPlugin {}
    static class AsyncAPIGeneratorPlugin {}
    static class ZDLToOpenAPIPlugin {}

    static class SampleGenerator {
        public String basePackage = "io.example";
        public int retries = 1;
    }

    private void write(String path, String content) throws IOException {
        Path file = set.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private TemplateSet load(String manifest) throws IOException {
        return load(manifest, Map.of());
    }

    private TemplateSet load(String manifest, Map<String, ?> options) throws IOException {
        write("zenwave-templates.yml", manifest);
        return TemplateSetLoader.forSource(TemplateSetSource.folder(set)).options(options).load();
    }

    private TemplateSetException loadFails(String manifest) throws IOException {
        write("zenwave-templates.yml", manifest);
        return assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(set)).generator(SampleGenerator.class).load());
    }

    private static List<String> locations(List<TemplateInput> templates) {
        return templates.stream().map(TemplateInput::getTemplateLocation).toList();
    }

    /** Engine configured like MainGenerator does: template helpers registered on the generator engine. */
    private static HandlebarsEngine engine(ProjectTemplates templates) {
        var engine = new HandlebarsEngine();
        templates.getTemplateHelpers(null).forEach(engine::registerHelpers);
        return engine;
    }

    private static Map<String, String> render(HandlebarsEngine engine, List<TemplateInput> templates, Map<String, Object> model) {
        return engine.processTemplates(new HashMap<>(model), templates).stream()
                .collect(Collectors.toMap(TemplateOutput::getTargetFile, TemplateOutput::getContent, (a, b) -> a, java.util.LinkedHashMap::new));
    }

    @Test
    void pluginId() {
        assertEquals("backend-application-default", TemplateSetLoader.pluginId(BackendApplicationDefaultPlugin.class));
        assertEquals("openapi-controllers", TemplateSetLoader.pluginId(OpenAPIControllersPlugin.class));
        assertEquals("asyncapi-generator", TemplateSetLoader.pluginId(AsyncAPIGeneratorPlugin.class));
        assertEquals("zdl-to-openapi", TemplateSetLoader.pluginId(ZDLToOpenAPIPlugin.class));
    }

    @Test
    void sectionSelection() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                generators:
                  backend-application-default: { extends: %s }
                  TemplateSetLoaderTest$OpenAPIControllersPlugin: {}
                  other: {}
                """.formatted(SAMPLE));
        var source = TemplateSetSource.folder(set);
        assertEquals("backend-application-default", TemplateSetLoader.forSource(source).plugin(BackendApplicationDefaultPlugin.class).load().getSection().key);
        assertEquals("other", TemplateSetLoader.forSource(source).section("other").plugin(BackendApplicationDefaultPlugin.class).load().getSection().key);
        assertEquals("other", TemplateSetLoader.forSource(source).section("/generators/other").load().getSection().key);
        var noSection = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).plugin(AsyncAPIGeneratorPlugin.class).load());
        assertTrue(noSection.getMessage().contains("has no section for plugin 'asyncapi-generator' (sections: backend-application-default, "), noSection.getMessage());
        assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).load(), "several sections, none selected");
        assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).section("missing").load());
    }

    static final String CHECK_PLUGIN = "io.zenwave360.sdk.plugins.TemplateSetCheckPlugin";

    @Test
    void sectionPluginIsNotUsedForSelection() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                generators:
                  backend-typescript: { plugin: %s }
                  other: {}
                """.formatted(CHECK_PLUGIN));
        var source = TemplateSetSource.folder(set);
        var none = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).plugin(io.zenwave360.sdk.plugins.TemplateSetCheckPlugin.class).load());
        assertTrue(none.getMessage().contains("has no section for plugin 'template-set-check' (sections: backend-typescript, other)"), none.getMessage());
        assertEquals("backend-typescript", TemplateSetLoader.forSource(source).section("backend-typescript").plugin(io.zenwave360.sdk.plugins.TemplateSetCheckPlugin.class)
                .load().getSection().key);
        assertEquals("other", TemplateSetLoader.forSource(source).section("other").plugin(BackendApplicationDefaultPlugin.class).load().getSection().key);
    }

    @Test
    void selectedSectionForAnotherPluginFails() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                generators:
                  backend-application-default: { plugin: %s }
                """.formatted(CHECK_PLUGIN));
        var source = TemplateSetSource.folder(set);
        String expected = "generators.backend-application-default.plugin: section 'backend-application-default' is for plugin " + CHECK_PLUGIN + ", not "
                + BackendApplicationDefaultPlugin.class.getName();
        var keyed = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).plugin(BackendApplicationDefaultPlugin.class).load());
        assertTrue(keyed.getMessage().contains(expected), keyed.getMessage());
        var explicit = assertThrows(TemplateSetException.class,
                () -> TemplateSetLoader.forSource(source).section("backend-application-default").plugin(BackendApplicationDefaultPlugin.class).load());
        assertTrue(explicit.getMessage().contains(expected), explicit.getMessage());
    }

    @Test
    void sectionPluginMustBeFqPluginClass() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                generators:
                  a: { plugin: backend-application-default }
                """);
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(set)).section("a").load());
        assertTrue(e.getMessage().contains("generators.a.plugin: plugin must be a fully qualified class name (got 'backend-application-default'"), e.getMessage());
    }

    @Test
    void onlyTheSelectedSectionPluginMustBeAvailable() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                generators:
                  b: { plugin: io.zenwave360.sdk.plugins.NoSuchPlugin }
                  c: { plugin: java.lang.String }
                  d: {}
                """);
        var source = TemplateSetSource.folder(set);
        assertEquals("d", TemplateSetLoader.forSource(source).section("d").load().getSection().key, "other sections' plugins not needed");
        var b = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).section("b").load());
        assertTrue(b.getMessage().contains("generators.b.plugin: plugin class 'io.zenwave360.sdk.plugins.NoSuchPlugin' not found"), b.getMessage());
        var c = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).section("c").load());
        assertTrue(c.getMessage().contains("generators.c.plugin: 'java.lang.String' is not a io.zenwave360.sdk.Plugin"), c.getMessage());
    }

    @Test
    void staticCheckSkipsRequiredButValidatesValues() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                options:
                  needed: { type: string, required: true }
                  mode: { type: enum, values: [a, b], required: true }
                generators:
                  g: {}
                """);
        var source = TemplateSetSource.folder(set);
        var loaded = TemplateSetLoader.forSource(source).skipRequiredOptions().load();
        assertTrue(loaded.getOptionValues().isEmpty(), loaded.getOptionValues().toString());
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).skipRequiredOptions().options(Map.of("mode", "c")).load());
        assertEquals(1, e.getErrors().size(), e.getMessage());
        assertTrue(e.getMessage().contains("options.mode: 'c' is not one of [a, b]"), e.getMessage());
        var required = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(source).load());
        assertEquals(2, required.getErrors().size(), required.getMessage());
    }

    @Test
    void noExtendsAddsEntriesToPlainProjectTemplates() throws IOException {
        write("templates/Readme.md.hbs", "readme {{name}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    templates:
                      - slot: single
                        template: templates/Readme.md.hbs
                        target: "docs/{{name}}.md"
                      - slot: entity
                        template: templates/Readme.md
                        target: "x.txt"
                        overwrite: false
                        format: json
                """);
        ProjectTemplates templates = templateSet.getTemplates();
        assertSame(ProjectTemplates.class, templates.getClass());
        assertSame(templateSet, TemplateSet.of(templates).orElseThrow());
        TemplateInput single = templates.singleTemplates.get(0);
        assertEquals("templates/Readme.md", single.getTemplateLocation());
        assertEquals("docs/{{name}}.md", single.getTargetFile());
        assertEquals("MARKDOWN", single.getMimeType());
        assertFalse(single.isSkipOverwrite());
        assertNull(single.getSkip());
        TemplateInput entity = templates.entityTemplates.get(0);
        assertEquals("JSON", entity.getMimeType());
        assertTrue(entity.isSkipOverwrite());

        assertEquals(Map.of("docs/n.md", "readme n"), render(engine(templates), templates.singleTemplates, Map.of("name", "n")));
        assertEquals("set", templateSet.getEntries().get(0).origin());
    }

    @Test
    void extendsRemoveReplaceAdd() throws IOException {
        write("src/main/java/Entity.java.hbs", "set-entity:{{entity.name}}");
        write("custom/Extra.java.hbs", "extra:{{entity.name}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    remove: [ "src/main/resources/application.yml.hbs" ]
                    templates:
                      - slot: entity
                        template: src/main/java/Entity.java.hbs
                        target: "custom/{{entity.name}}.java"
                      - slot: entity
                        template: template-sets/sample-base/src/main/java/EntityRepository.java
                        target: "repo/{{entity.name}}Repository.java"
                      - slot: entity
                        template: custom/Extra.java.hbs
                        target: "{{entity.name}}Extra.java"
                        when: "{{not (skipEntityRepository)}}"
                      - slot: entity
                        template: src/main/java/Dto.java.hbs
                        target: "{{entity.name}}Dto.java"
                        when: "{{skipJpa}}"
                """.formatted(SAMPLE));
        ProjectTemplates templates = templateSet.getTemplates();
        assertInstanceOf(SampleProjectTemplates.class, templates);
        assertTrue(templates.singleTemplates.isEmpty(), "removed");
        assertEquals(List.of(
                "src/main/java/Entity.java",
                BASE + "/src/main/java/EntityRepository.java",
                BASE + "/src/main/java/{{persistence}}/Mapper.java",
                "custom/Extra.java",
                BASE + "/src/main/java/Dto.java"), locations(templates.entityTemplates));
        assertEquals(List.of("override", "override", "set", "base"), templateSet.getEntries().stream().map(TemplateSet.ResolvedEntry::origin).toList());

        // replaced entry keeps the java skip when 'when' is absent
        assertEquals("custom/{{entity.name}}.java", templates.entityTemplates.get(0).getTargetFile());
        assertNull(templates.entityTemplates.get(0).getSkip());
        assertTrue(templates.entityTemplates.get(1).getSkip().apply(Map.of("skipRepo", true)));

        var engine = engine(templates);
        Map<String, Object> model = Map.of("entity", Map.of("name", "Foo"), "persistence", "mongodb");
        assertEquals(Map.of(
                "custom/Foo.java", "set-entity:Foo",
                "repo/FooRepository.java", "base-repo:Foo",
                "src/main/java/pkg/FooMapper.java", "base-mapper:Foo",
                "FooExtra.java", "extra:Foo",
                "FooDto.java", "base-dto:Foo"), render(engine, templates.entityTemplates, model));

        Map<String, Object> skipRepo = Map.of("entity", Map.of("name", "Foo"), "persistence", "mongodb", "skipRepo", true);
        var rendered = render(engine, templates.entityTemplates, skipRepo);
        assertFalse(rendered.containsKey("repo/FooRepository.java"), "inherited java skip");
        assertFalse(rendered.containsKey("FooExtra.java"), "when calling inherited skip helper");
    }

    @Test
    void replaceWithWhenAndImplicitOverride() throws IOException {
        write("src/main/java/mongodb/Mapper.java.hbs", "set-mapper:{{entity.name}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    templates:
                      - slot: entity
                        template: "src/main/java/{{persistence}}/Mapper.java.hbs"
                        target: "m/{{entity.name}}.java"
                        when: "{{eq entity.name 'Foo'}}"
                """.formatted(SAMPLE));
        ProjectTemplates templates = templateSet.getTemplates();
        TemplateInput mapper = templates.entityTemplates.get(2);
        assertEquals(BASE + "/src/main/java/{{persistence}}/Mapper.java", mapper.getTemplateLocation(), "inherited (dynamic) location kept");
        assertInstanceOf(HandlebarsEngine.EngineAwareSkip.class, mapper.getSkip());
        var engine = engine(templates);
        var foo = render(engine, List.of(mapper), Map.of("entity", Map.of("name", "Foo"), "persistence", "mongodb"));
        assertEquals(Map.of("m/Foo.java", "set-mapper:Foo"), foo, "implicit override by relative path");
        assertTrue(render(engine, List.of(mapper), Map.of("entity", Map.of("name", "Bar"), "persistence", "mongodb")).isEmpty());
        // evaluated without a generator engine (fallback engine)
        assertFalse(mapper.getSkip().apply(Map.of("entity", Map.of("name", "Foo"))));
        assertTrue(mapper.getSkip().apply(Map.of("entity", Map.of("name", "Bar"))));
    }

    private static Map<String, Object> entityModel(String persistence) {
        return Map.of("entity", Map.of("name", "Foo"), "persistence", persistence);
    }

    @Test
    void removeMatchesDynamicInheritedPathsWhereTheyRenderToThePath() throws IOException {
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    remove: [ "src/main/java/jpa/Mapper.java.hbs" ]
                """.formatted(SAMPLE));
        var templates = templateSet.getTemplates();
        assertEquals(List.of(BASE + "/src/main/java/Entity.java", BASE + "/src/main/java/EntityRepository.java", BASE + "/src/main/java/{{persistence}}/Mapper.java"),
                locations(templates.entityTemplates), "kept: removed only where it renders to the path");
        var engine = engine(templates);
        assertFalse(render(engine, templates.entityTemplates, entityModel("jpa")).containsKey("src/main/java/pkg/FooMapper.java"), "jpa project: removed");
        assertEquals("base-mapper:Foo", render(engine, templates.entityTemplates, entityModel("mongodb")).get("src/main/java/pkg/FooMapper.java"),
                "mongodb project: inherited kept");
        assertTrue(templateSet.getEffectiveEntries().stream().anyMatch(e -> e.origin().equals("inherited, removed if location = src/main/java/jpa/Mapper.java")),
                templateSet.getEffectiveEntries().toString());
    }

    @Test
    void replaceMatchesDynamicInheritedPathsWhereTheyRenderToThePath() throws IOException {
        write("src/main/java/jpa/Mapper.java.hbs", "jpa-mapper:{{entity.name}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    templates:
                      - slot: entity
                        template: src/main/java/jpa/Mapper.java.hbs
                        target: "jpa/{{entity.name}}Mapper.java"
                """.formatted(SAMPLE));
        var templates = templateSet.getTemplates();
        assertEquals(List.of(BASE + "/src/main/java/Entity.java", BASE + "/src/main/java/EntityRepository.java", BASE + "/src/main/java/{{persistence}}/Mapper.java",
                "src/main/java/jpa/Mapper.java"), locations(templates.entityTemplates), "inherited kept, replacement added after it");
        assertEquals("override if location = src/main/java/jpa/Mapper.java", templateSet.getEntries().get(0).origin());

        var engine = engine(templates);
        var jpa = render(engine, templates.entityTemplates, entityModel("jpa"));
        assertEquals("jpa-mapper:Foo", jpa.get("jpa/FooMapper.java"), "jpa project: replacement");
        assertFalse(jpa.containsKey("src/main/java/pkg/FooMapper.java"), "jpa project: inherited skipped");
        var mongodb = render(engine, templates.entityTemplates, entityModel("mongodb"));
        assertEquals("base-mapper:Foo", mongodb.get("src/main/java/pkg/FooMapper.java"), "mongodb project: inherited kept");
        assertFalse(mongodb.containsKey("jpa/FooMapper.java"), "mongodb project: no replacement");
        // without a generator engine (fallback engine)
        assertTrue(templates.entityTemplates.get(3).getSkip().apply(entityModel("mongodb")));
        assertFalse(templates.entityTemplates.get(3).getSkip().apply(entityModel("jpa")));
    }

    @Test
    void effectiveEntriesShowInheritedRemovedAndReplaced() throws IOException {
        write("src/main/java/Entity.java.hbs", "set-entity");
        write("templates/Extra.hbs", "extra");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    remove: [ "src/main/resources/application.yml.hbs" ]
                    templates:
                      - { slot: entity, template: src/main/java/Entity.java.hbs, target: "E.java" }
                      - { slot: entity, template: templates/Extra.hbs, target: "X.java", when: "{{skipJpa}}" }
                """.formatted(SAMPLE));
        var rows = templateSet.getEffectiveEntries().stream().map(e -> e.slot() + "|" + e.templateLocation() + "|" + e.origin() + "|" + e.target() + "|" + e.when()).toList();
        assertEquals(List.of(
                "entity|" + BASE + "/src/main/java/Entity.java|inherited, replaced|src/main/java/pkg/{{entity.name}}.java|null",
                "entity|" + BASE + "/src/main/java/EntityRepository.java|inherited|src/main/java/pkg/{{entity.name}}Repository.java|null",
                "entity|" + BASE + "/src/main/java/{{persistence}}/Mapper.java|inherited|src/main/java/pkg/{{entity.name}}Mapper.java|null",
                "entity|src/main/java/Entity.java|override|E.java|null",
                "entity|templates/Extra|set|X.java|{{skipJpa}}",
                "single|" + BASE + "/src/main/resources/application.yml|inherited, removed|src/main/resources/application.yml|null"), rows);
    }

    /** Base with both a static and a dynamic path matching {@code src/main/java/mongodb/Mapper.java}. */
    public static class MixedTemplates extends SampleProjectTemplates {
        public MixedTemplates() {
            addTemplate(entityTemplates, "src/main/java", "mongodb/Mapper.java", "pkg", "{{entity.name}}StaticMapper.java", OutputFormatType.JAVA, null, false);
        }
    }

    @Test
    void exactMatchWinsOverDynamicMatch() throws IOException {
        var removed = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    remove: [ src/main/java/mongodb/Mapper.java.hbs ]
                """.formatted(MixedTemplates.class.getName())).getTemplates();
        assertEquals(List.of(BASE + "/src/main/java/Entity.java", BASE + "/src/main/java/EntityRepository.java", BASE + "/src/main/java/{{persistence}}/Mapper.java"),
                locations(removed.entityTemplates));

        var replaced = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    templates:
                      - { slot: entity, template: src/main/java/mongodb/Mapper.java.hbs, target: "replaced.java" }
                """.formatted(MixedTemplates.class.getName())).getTemplates();
        assertEquals(List.of("src/main/java/pkg/{{entity.name}}.java", "src/main/java/pkg/{{entity.name}}Repository.java",
                "src/main/java/pkg/{{entity.name}}Mapper.java", "replaced.java"), replaced.entityTemplates.stream().map(TemplateInput::getTargetFile).toList());
    }

    @Test
    void matchesDynamic() {
        assertTrue(TemplateSetLoader.matchesDynamic("core/domain/{{persistence}}/Entity.java", "core/domain/jpa/Entity.java"));
        assertTrue(TemplateSetLoader.matchesDynamic("a/{{x}}-{{{y}}}.java", "a/b-c.java"));
        assertTrue(TemplateSetLoader.matchesDynamic("a/{{x}}.java", "a/.java"));
        assertFalse(TemplateSetLoader.matchesDynamic("a/{{x}}/E.java", "a/b/c/E.java"), "one path segment only");
        assertFalse(TemplateSetLoader.matchesDynamic("a/{{x}}/E.java", "a/b/F.java"));
        assertFalse(TemplateSetLoader.matchesDynamic("a/b/E.java", "a/b/E.java"), "static paths: exact match only");
        assertFalse(TemplateSetLoader.matchesDynamic("a.b/{{x}}", "a-b/c"), "literal parts are quoted");
    }

    @Test
    void partialsInWhenAndTarget() throws IOException {
        write("templates/Root.hbs", "root:{{entity.name}}");
        write("templates/partials/aggregate-root.hbs", "{{#if entity.options.aggregate}}true{{else if entity.options.lifecycle}}true{{/if}}");
        write("templates/partials/folder.hbs", "{{#if entity.options.aggregate}}aggregates{{else}}other{{/if}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    templates:
                      - slot: entity
                        template: templates/Root.hbs
                        target: "{{> templates/partials/folder.hbs}}/{{entity.name}}.java"
                        when: "{{> templates/partials/aggregate-root.hbs}}"
                      - slot: entity
                        template: templates/Root.hbs
                        target: "b/{{entity.name}}.java"
                        when: "{{> (partial 'templates/partials/aggregate-root')}}"
                """);
        ProjectTemplates templates = templateSet.getTemplates();
        var engine = engine(templates);
        var aggregate = Map.<String, Object>of("entity", Map.of("name", "Foo", "options", Map.of("aggregate", true)));
        var lifecycle = Map.<String, Object>of("entity", Map.of("name", "Bar", "options", Map.of("lifecycle", true)));
        var plain = Map.<String, Object>of("entity", Map.of("name", "Baz", "options", Map.of()));
        assertEquals(Map.of("aggregates/Foo.java", "root:Foo", "b/Foo.java", "root:Foo"), render(engine, templates.entityTemplates, aggregate));
        assertEquals(Map.of("other/Bar.java", "root:Bar", "b/Bar.java", "root:Bar"), render(engine, templates.entityTemplates, lifecycle));
        assertTrue(render(engine, templates.entityTemplates, plain).isEmpty());
        // fallback engine (no generator engine)
        assertFalse(templates.entityTemplates.get(0).getSkip().apply(aggregate));
        assertTrue(templates.entityTemplates.get(0).getSkip().apply(plain));
    }

    @Test
    void whenTruthiness() {
        assertFalse(TemplateSet.isTruthy(null));
        assertFalse(TemplateSet.isTruthy("  "));
        assertFalse(TemplateSet.isTruthy(" false\n"));
        assertTrue(TemplateSet.isTruthy("true"));
        assertTrue(TemplateSet.isTruthy("x"));
        assertTrue(TemplateSet.isTruthy("False"), "only lowercase 'false' is falsy");
        assertFalse(TemplateSet.isTruthy(" []"), "empty list rendered as is ({{jsonPath ...}} without match)");
        assertFalse(TemplateSet.isTruthy("{}"), "empty map rendered as is");
        assertTrue(TemplateSet.isTruthy("[a]"));
    }

    @Test
    void notRenderedLegacySlotsRejected() throws IOException {
        var catalog = TemplateSetLoader.slots(new ProjectTemplates()).keySet();
        assertTrue(catalog.containsAll(List.of("single", "entity", "allExternalEvents", "asyncApiAdapterByChannel")), catalog.toString());
        TemplateSetLoader.NOT_RENDERED_SLOTS.forEach(slot -> assertFalse(catalog.contains(slot), slot));

        var e = loadFails("""
                name: s
                generators:
                  g:
                    extends: %s
                    templates:
                      - slot: producerByService
                        template: src/main/java/Entity.java.hbs
                        target: "x.java"
                      - slot: externalEvents
                        template: src/main/java/Entity.java.hbs
                        target: "y.java"
                """.formatted(SAMPLE));
        List<String> errors = e.getErrors();
        assertEquals(2, errors.size(), String.join("\n", errors));
        assertTrue(errors.get(0).contains("templates[0].slot: slot 'producerByService' is not rendered by ProjectTemplates generators (valid: aggregate,"), errors.get(0));
        assertTrue(errors.get(1).contains("templates[1].slot: slot 'externalEvents' is not rendered"), errors.get(1));
        assertFalse(errors.get(1).contains("consumer"), errors.get(1));
    }

    @Test
    void validationErrorsAreCollected() throws IOException {
        var e = loadFails("""
                name: s
                generators:
                  g:
                    extends: %s
                    remove: [ "does/not/Exist.java.hbs", "src/main/java/Entity.java" ]
                    templates:
                      - slot: nope
                        template: src/main/java/Entity.java.hbs
                        target: "x.java"
                      - slot: entity
                        template: missing/Foo.java.hbs
                        target: "x.java"
                      - slot: entity
                        template: ../outside.hbs
                        target: "x.java"
                      - slot: single
                        template: src/main/resources/application.yml.hbs
                        target: "x.yml"
                        format: XML
                """.formatted(SAMPLE));
        List<String> errors = e.getErrors();
        assertEquals(5, errors.size(), String.join("\n", errors));
        assertTrue(errors.stream().allMatch(m -> m.startsWith("template set 's' (")), String.join("\n", errors));
        assertTrue(errors.get(0).contains("generators.g.remove[0]: unknown template path 'does/not/Exist.java.hbs'"), errors.get(0));
        assertTrue(errors.get(1).contains("generators.g.templates[0].slot: unknown slot 'nope' (valid: aggregate, allDomainEvents,"), errors.get(1));
        assertFalse(errors.get(1).contains("notASlot"), errors.get(1));
        assertTrue(errors.get(2).contains("generators.g.templates[1].template: template not found: 'missing/Foo.java.hbs' (looked in set, base templates folder '" + BASE + "', classpath)"), errors.get(2));
        assertTrue(errors.get(3).contains("generators.g.templates[2].template: invalid path '../outside.hbs'"), errors.get(3));
        assertTrue(errors.stream().anyMatch(m -> m.contains("templates[3].format: unknown format 'XML'")), String.join("\n", errors));
        // invalid target syntax also reported for the same entry
        var withTarget = loadFails("""
                name: s
                generators:
                  g:
                    templates:
                      - { slot: single, template: t.hbs, target: "{{#if x}}" }
                """);
        assertTrue(withTarget.getErrors().stream().anyMatch(m -> m.contains("templates[0].target: invalid handlebars expression")), withTarget.getMessage());
    }

    @Test
    void extendsErrors() throws IOException {
        var unresolved = loadFails("""
                name: s
                generators:
                  g:
                    extends: NoSuchTemplates
                    remove: [ "x" ]
                """);
        assertEquals(1, unresolved.getErrors().size(), "remove not checked without base: " + unresolved.getMessage());
        assertTrue(unresolved.getMessage().contains("generators.g.extends: cannot resolve class 'NoSuchTemplates' (tried: io.zenwave360.sdk.plugins.NoSuchTemplates, io.zenwave360.sdk.zdl.NoSuchTemplates, NoSuchTemplates)"), unresolved.getMessage());

        var notTemplates = loadFails("""
                name: s
                generators:
                  g: { extends: java.lang.String }
                """);
        assertTrue(notTemplates.getMessage().contains("class 'java.lang.String' is not a io.zenwave360.sdk.zdl.ProjectTemplates"), notTemplates.getMessage());

        // simple name resolved against known packages
        assertSame(ProjectTemplates.class, load("""
                name: s
                generators:
                  g: { extends: ProjectTemplates }
                """).getTemplates().getClass());
    }

    @Test
    void options() throws IOException {
        var templateSet = load("""
                name: s
                options:
                  idType: { type: enum, values: [Long, UUID], default: Long, description: "id type" }
                  retries: { type: number, default: 3 }
                  persistence: { type: enum, values: [mongodb, jpa], default: jpa }
                generators:
                  g:
                    extends: %s
                    options:
                      idType: { type: enum, values: [Long, UUID, String], default: String }
                      useFoo: { type: boolean, default: true }
                      flag: { type: boolean }
                """.formatted(SAMPLE), Map.of("retries", "5", "flag", "true"));
        var templates = (SampleProjectTemplates) templateSet.getTemplates();
        assertEquals(Map.of("idType", "String", "retries", 5L, "persistence", "jpa", "useFoo", true, "flag", true), templateSet.getOptionValues());
        assertEquals("String", templateSet.getOptions().get("idType").getDefaultValue(), "section overrides shared");
        assertEquals(SampleProjectTemplates.Persistence.jpa, templates.persistence, "manifest default replaces the java default");
        assertTrue(templates.useFoo);
        Map<String, Object> documented = templates.getDocumentedOptions();
        assertEquals(true, documented.get("useFoo"));
        assertEquals("String", documented.get("idType"));
        assertEquals(5L, documented.get("retries"));
        assertFalse(documented.containsKey("persistence"), "existing field, not added as extra documented option");
        // java skips see the new field value
        var skipJpa = TemplateSetLoader.skipFunctions(templates).get("skipJpa");
        assertFalse(skipJpa.apply(Map.of()));
    }

    @Test
    void optionErrors() throws IOException {
        var e = loadFails("""
                name: s
                options:
                  style: { type: boolean }
                  persistence: { type: enum, values: [mongodb, cassandra] }
                  basePackage: { type: number }
                  retries: { type: string }
                  needed: { type: string, required: true }
                generators:
                  g: { extends: %s }
                """.formatted(SAMPLE));
        List<String> errors = e.getErrors();
        assertEquals(5, errors.size(), e.getMessage());
        assertTrue(e.getMessage().contains("options.needed: required option has no value"), e.getMessage());
        assertTrue(e.getMessage().contains("options.style: type 'boolean' clashes with existing field 'style' of type String in SampleProjectTemplates"), e.getMessage());
        assertTrue(e.getMessage().contains("options.persistence: values [cassandra] are not constants of Persistence"), e.getMessage());
        assertTrue(e.getMessage().contains("options.basePackage: type 'number' clashes with existing field 'basePackage' of type String in SampleGenerator"), e.getMessage());
        assertTrue(e.getMessage().contains("options.retries: type 'string' clashes with existing field 'retries' of type int in SampleGenerator"), e.getMessage());
    }

    @Test
    void generatorFieldOptionsAreOnlyReturned() throws IOException {
        write("zenwave-templates.yml", """
                name: s
                options:
                  basePackage: { default: "com.acme" }
                generators:
                  g: {}
                """);
        var templateSet = TemplateSetLoader.forSource(TemplateSetSource.folder(set)).generator(SampleGenerator.class).load();
        assertEquals(Map.of("basePackage", "com.acme"), templateSet.getOptionValues());
        assertFalse(templateSet.getTemplates().getDocumentedOptions().containsKey("basePackage"));
    }

    @Test
    void helpersFolderIsRejected() throws IOException {
        write("helpers/readme.txt", "none");
        var e = assertThrows(TemplateSetException.class, () -> load("""
                name: s
                helpers: helpers/
                generators:
                  g: {}
                """));
        assertTrue(e.getMessage().contains("helpers: 'helpers/' is a folder: folders are not supported, list the .js files"), e.getMessage());
    }

    @Test
    void customizeIsIdempotentAndSkipHelpersWin() throws IOException {
        var templateSet = load("""
                name: s
                generators:
                  g: { extends: %s }
                """.formatted(SAMPLE));
        var engine = new HandlebarsEngine();
        engine.getHandlebars().registerHelper("skipJpa", (context, options) -> "java-helper");
        engine.registerHelpers(templateSet);
        engine.registerHelpers(templateSet);
        assertEquals("true", engine.processInline("{{skipJpa}}", Map.of()), "skip helper replaces existing helper");
        assertEquals("false", engine.processInline("{{skipEntityRepository}}", Map.of()));
        assertEquals("true", engine.processInline("{{#each items}}{{skipEntityRepository}}{{/each}}", Map.of("skipRepo", true, "items", List.of(1))), "root model");
    }

    @Test
    void registeredOnGeneratorEngineByApplyConfiguration() throws Exception {
        write("templates/A.hbs", "a:{{name}}");
        var templateSet = load("""
                name: s
                generators:
                  g:
                    extends: %s
                    templates:
                      - { slot: single, template: templates/A.hbs, target: a.txt, when: "{{not (skipJpa)}}" }
                """.formatted(SAMPLE));
        var generator = new ZDLProjectGenerator();
        generator.templates = templateSet.getTemplates();
        MainGenerator.applyConfiguration(0, generator, new Plugin());
        var templates = generator.templates.singleTemplates;
        var engine = (HandlebarsEngine) generator.getTemplateEngine();
        assertEquals(Map.of("src/main/resources/application.yml", "base-app"), render(engine, templates, Map.of("name", "x")));
        ((SampleProjectTemplates) generator.templates).persistence = SampleProjectTemplates.Persistence.jpa;
        assertEquals("a:x", render(engine, templates, Map.of("name", "x")).get("a.txt"));
    }

    @Test
    void formatFromTargetExtension() {
        assertEquals(OutputFormatType.JAVA, TemplateSetLoader.formatOf("{{a}}/B.java"));
        assertEquals(OutputFormatType.KOTLIN, TemplateSetLoader.formatOf("B.kt"));
        assertEquals(OutputFormatType.YAML, TemplateSetLoader.formatOf("a.yaml"));
        assertEquals(OutputFormatType.YAML, TemplateSetLoader.formatOf("a.yml"));
        assertEquals(OutputFormatType.JSON, TemplateSetLoader.formatOf("a.json"));
        assertEquals(OutputFormatType.SQL, TemplateSetLoader.formatOf("a.sql"));
        assertEquals(OutputFormatType.GHERKIN, TemplateSetLoader.formatOf("a.feature"));
        assertEquals(OutputFormatType.MARKDOWN, TemplateSetLoader.formatOf("a.md"));
        assertEquals(OutputFormatType.JDL, TemplateSetLoader.formatOf("a.zdl"));
        assertNull(TemplateSetLoader.formatOf("a.txt"));
    }
}
