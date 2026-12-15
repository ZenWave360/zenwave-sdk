package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.generators.Generator;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code templates} option selecting a template set, end to end through {@link MainGenerator}. */
class MainGeneratorTemplateSetTest {

    /** Relative to the working directory (module dir), like CLI file options. */
    static final String SET_FOLDER = "src/test/resources/template-sets/main-generator";

    @TempDir
    Path tempDir;

    /** Plugin id (section key): {@code set-test}. */
    public static class SetTestPlugin extends Plugin {
        public SetTestPlugin() {
            withChain(SetTestGenerator.class);
        }
    }

    public static class SetTestGenerator extends Generator {
        static ProjectTemplates lastTemplates;
        static Map<String, String> outputs;

        public ProjectTemplates templates = new SampleProjectTemplates();

        public String idType;

        @Override
        public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
            Map<String, Object> model = new HashMap<>(asConfigurationMap());
            model.putAll(templates.getDocumentedOptions());
            model.put("entity", Map.of("name", "Foo"));
            model.put("persistence", "mongodb");
            List<TemplateInput> inputs = new ArrayList<>(templates.singleTemplates);
            inputs.addAll(templates.entityTemplates);
            lastTemplates = templates;
            outputs = new LinkedHashMap<>();
            for (TemplateOutput output : getTemplateEngine().processTemplates(model, inputs)) {
                outputs.put(output.getTargetFile(), output.getContent());
            }
            return new GeneratedProjectFiles();
        }
    }

    @BeforeEach
    void reset() {
        SetTestGenerator.lastTemplates = null;
        SetTestGenerator.outputs = null;
    }

    private static Map<String, String> generate(Plugin plugin) throws Exception {
        new MainGenerator().generate(plugin);
        return SetTestGenerator.outputs;
    }

    private static Plugin plugin(String templates) {
        return new SetTestPlugin().withOption("templates", templates);
    }

    private static final Map<String, String> DEFAULT_SECTION = Map.of(
            "README-Long.md", "hello Long",
            "src/main/resources/application.yml", "base-app",
            "src/main/java/pkg/Foo.java", "base-entity:Foo",
            "src/main/java/pkg/FooRepository.java", "base-repo:Foo");

    @Test
    void folderRelativeToWorkingDirectory() throws Exception {
        var options = new HashMap<String, Object>(Map.of("templates", SET_FOLDER));
        var plugin = new SetTestPlugin().withOptions(options);
        assertEquals(DEFAULT_SECTION, generate(plugin), "section by plugin id; dynamic {{persistence}}/Mapper removed; set + base templates");
        assertInstanceOf(SampleProjectTemplates.class, SetTestGenerator.lastTemplates);
        assertEquals("main-generator", TemplateSet.of(SetTestGenerator.lastTemplates).orElseThrow().getManifest().name);
        assertEquals(SET_FOLDER, plugin.getOptions().get("templates"), "configuration options are not modified");
    }

    @Test
    void userOptionsWinOverSetDefaults() throws Exception {
        var plugin = plugin(Path.of(SET_FOLDER).toAbsolutePath().toString()).withOption("idType", "UUID").withOption("greeting", "hi");
        assertEquals("hi UUID", generate(plugin).get("README-UUID.md"));
    }

    @Test
    void sectionByNameAndJsonPointer() throws Exception {
        assertEquals(Map.of("src/main/resources/application.yml", "base-app", "OTHER.md", "other hello", "src/main/java/pkg/Foo.java", "base-entity:Foo",
                "src/main/java/pkg/FooRepository.java", "base-repo:Foo", "src/main/java/pkg/FooMapper.java", "base-mapper:Foo"),
                generate(plugin(SET_FOLDER + "#other-section")));
        assertEquals("other hello", generate(plugin(SET_FOLDER + "#/generators/other-section")).get("OTHER.md"));
    }

    @Test
    void zipSet() throws Exception {
        Path zip = tempDir.resolve("my-set.zip");
        zip(Path.of(SET_FOLDER), zip, "my-set/");
        assertEquals(DEFAULT_SECTION, generate(plugin(zip.toString())));
        assertEquals("other hello", generate(plugin(zip + "#other-section")).get("OTHER.md"));
        // @TempDir cleanup fails on Windows if the zip is left open
        Files.delete(zip);
    }

    @Test
    void classpathSetAsInZwScript() throws Exception {
        // .zw: BackendApplicationDefaultPlugin { templates "classpath:/template-sets/main-generator#/generators/other-section" }
        // (the .zw parser lives in zenwave-scripts and passes plugin block values as string options)
        assertEquals("other hello", generate(plugin("classpath:/template-sets/main-generator#/generators/other-section")).get("OTHER.md"));
        assertEquals("hello Long", generate(plugin("classpath:template-sets/main-generator")).get("README-Long.md"));
    }

    @Test
    void unknownSectionListsSections() {
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin(SET_FOLDER + "#missing")));
        assertTrue(e.getMessage().contains("section 'missing'") && e.getMessage().contains("available sections: set-test, other-section"), e.getMessage());
    }

    @Test
    void noSectionForPlugin() {
        var plugin = new Plugin().withChain(SetTestGenerator.class).withOption("templates", SET_FOLDER);
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin));
        assertTrue(e.getMessage().contains("has no section for plugin 'plugin' (sections: set-test, other-section)"), e.getMessage());
    }

    @Test
    void perGeneratorOptions() throws Exception {
        var plugin = new SetTestPlugin().withOption(SetTestGenerator.class.getSimpleName(), Map.of("templates", SET_FOLDER + "#other-section"));
        assertEquals("other hello", generate(plugin).get("OTHER.md"));
    }

    @Test
    void existingBehaviorUntouched() throws Exception {
        assertEquals(Map.of("src/main/resources/application.yml", "base-app", "src/main/java/pkg/Foo.java", "base-entity:Foo",
                "src/main/java/pkg/FooRepository.java", "base-repo:Foo", "src/main/java/pkg/FooMapper.java", "base-mapper:Foo"),
                generate(new SetTestPlugin()));
        var defaultTemplates = SetTestGenerator.lastTemplates;
        generate(plugin("new " + SampleProjectTemplates.class.getName()));
        assertInstanceOf(SampleProjectTemplates.class, SetTestGenerator.lastTemplates);
        assertNotSame(defaultTemplates, SetTestGenerator.lastTemplates);
        assertTrue(TemplateSet.of(SetTestGenerator.lastTemplates).isEmpty());
    }

    /** Plugin id {@code raw-model}: renders with the generator configuration map only (like generators not merging documented options). */
    public static class RawModelPlugin extends Plugin {
        public RawModelPlugin() {
            withChain(RawModelGenerator.class);
        }
    }

    public static class RawModelGenerator extends Generator {
        static Map<String, String> outputs;

        public ProjectTemplates templates = new ProjectTemplates();

        public int retries;

        @Override
        public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
            outputs = new LinkedHashMap<>();
            for (TemplateOutput output : getTemplateEngine().processTemplates(new HashMap<>(asConfigurationMap()), templates.singleTemplates)) {
                outputs.put(output.getTargetFile(), output.getContent());
            }
            return new GeneratedProjectFiles();
        }
    }

    private Path rawModelSet() throws IOException {
        Path set = tempDir.resolve("raw-set");
        Files.createDirectories(set.resolve("templates"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: raw
                options:
                  flag: { type: boolean, default: true }
                  ratio: { type: number }
                generators:
                  raw-model:
                    templates:
                      - { slot: single, template: templates/Out.txt.hbs, target: out.txt, when: "{{flag}}" }
                      - { slot: single, template: templates/Out.txt.hbs, target: always.txt }
                """);
        Files.writeString(set.resolve("templates/Out.txt.hbs"), "{{#if flag}}on{{else}}off{{/if}}-{{ratio}}");
        return set;
    }

    @Test
    void declaredOptionsBindCoercedUserValues() throws Exception {
        Path set = rawModelSet();
        new MainGenerator().generate(new RawModelPlugin().withOption("templates", set.toString()).withOption("flag", "false").withOption("ratio", "2.50"));
        assertEquals(Map.of("always.txt", "off-2.5"), RawModelGenerator.outputs, "'false' string is falsy (in templates and when), number coerced");

        new MainGenerator().generate(new RawModelPlugin().withOption("templates", set.toString())
                .withOption(RawModelGenerator.class.getSimpleName(), Map.of("flag", "true", "ratio", "3")));
        assertEquals(Map.of("out.txt", "on-3", "always.txt", "on-3"), RawModelGenerator.outputs, "per generator layer coerced too");

        new MainGenerator().generate(new RawModelPlugin().withOption("templates", set.toString()));
        assertEquals("on-", RawModelGenerator.outputs.get("always.txt"), "manifest default");
    }

    @Test
    void zipClosedWhenBindingFails() throws Exception {
        Path zip = tempDir.resolve("raw-set.zip");
        zip(rawModelSet(), zip, "");
        var plugin = new RawModelPlugin().withOption("templates", zip.toString()).withOption("retries", "not-a-number");
        assertThrows(Exception.class, () -> new MainGenerator().generate(plugin));
        Files.delete(zip); // fails on Windows if the zip is still open
    }

    static void zip(Path folder, Path zip, String prefix) throws IOException {
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zipOut = new ZipOutputStream(out); Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                zipOut.putNextEntry(new ZipEntry(prefix + folder.relativize(file).toString().replace('\\', '/')));
                zipOut.write(Files.readAllBytes(file));
                zipOut.closeEntry();
            }
        }
    }
}
