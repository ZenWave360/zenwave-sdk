package io.zenwave360.sdk.templating.sets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.CliOutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Manifest {@code include}: other template sets as extra lookup roots for entry templates and partials. */
class TemplateSetIncludeTest {

    @TempDir
    Path tmp;

    private Path write(String file, String content) throws IOException {
        Path path = tmp.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
        return path;
    }

    private static List<TemplateOutput> render(TemplateSet set) {
        HandlebarsEngine engine = new HandlebarsEngine();
        set.getTemplates().getTemplateHelpers(null).forEach(engine::registerHelpers);
        return engine.processTemplates(new HashMap<>(Map.of("name", "n")), set.getTemplates().singleTemplates);
    }

    private TemplateSet load(String folder) {
        return TemplateSetLoader.forSource(TemplateSetSource.folder(tmp.resolve(folder))).load();
    }

    private String loadError(String folder) {
        return assertThrows(TemplateSetException.class, () -> load(folder)).getMessage();
    }

    @Test
    void folderSetIncludesSiblingFolderTemplateAndPartial() throws IOException {
        write("shared/hello.hbs", "Hello {{name}} {{> partials/greet}}");
        write("shared/partials/greet.hbs", "(shared greet)");
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../shared ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                """);
        TemplateSet set = load("main");
        assertEquals("include", set.getEntries().get(0).origin());
        assertEquals("Hello n (shared greet)", render(set).get(0).getContent());
        set.getSource().close();
    }

    @Test
    void ownSetWinsOverIncludedAndIncludesAreOrdered() throws IOException {
        write("first/hello.hbs", "first");
        write("second/hello.hbs", "second");
        write("second/only-second.hbs", "only-second");
        write("shared/partials/greet.hbs", "shared-greet");
        write("first/partials/greet.hbs", "first-greet");
        write("main/hello.hbs", "own {{> partials/greet}}");
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../first, ../second, ../shared ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                      - { slot: single, template: only-second, target: "out/second.txt" }
                """);
        TemplateSet set = load("main");
        assertEquals("set", set.getEntries().get(0).origin());
        assertEquals("include", set.getEntries().get(1).origin());
        List<TemplateOutput> outputs = render(set);
        assertEquals("own first-greet", outputs.get(0).getContent(), "partial: first include before shared");
        assertEquals("only-second", outputs.get(1).getContent());
    }

    @Test
    void transitiveIncludesAndOptionalManifest() throws IOException {
        write("c/deep.hbs", "deep {{name}}");
        write("b/zenwave-templates.yml", """
                requires: { zenwave-sdk: ">=999" }
                include: [ ../c ]
                """);
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../b ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: deep, target: "out/deep.txt" }
                """);
        TemplateSet set = load("main");
        assertEquals(2, set.getIncludes().size());
        assertEquals("deep n", render(set).get(0).getContent());
    }

    @Test
    void classpathIncludeAndRelativeClasspathInclude() throws IOException {
        write("main/zenwave-templates.yml", """
                name: main
                include: [ "classpath:/template-sets/shared-templates" ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                """);
        assertEquals("Shared hello n / greet-from-shared n", render(load("main")).get(0).getContent());
        try (TemplateSetSource source = TemplateSetSource.classpath("classpath:/template-sets/include-cp")) {
            assertEquals("Shared hello n / greet-from-shared n", render(TemplateSetLoader.forSource(source).load()).get(0).getContent());
        }
    }

    @Test
    void cycleIsAnErrorNamingTheCycle() throws IOException {
        write("a/zenwave-templates.yml", """
                name: a
                include: [ ../b ]
                generators:
                  g: { templates: [] }
                """);
        write("b/zenwave-templates.yml", "include: [ ../a ]\n");
        String error = loadError("a");
        assertTrue(error.contains("include cycle: "), error);
        assertTrue(error.contains("a -> ") && error.contains("b -> ") && error.endsWith("a"), error);
    }

    @Test
    void missingIncludeAndMissingTemplateAreErrors() throws IOException {
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../nope ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                """);
        String error = loadError("main");
        assertTrue(error.contains("include[0]: '../nope': not a template set"), error);
        assertTrue(error.contains("templates[0].template: template not found: 'hello'"), error);
    }

    @Test
    void invalidIncludeValues() throws IOException {
        write("main/zenwave-templates.yml", """
                name: main
                include: [ "", 3 ]
                generators:
                  g: { templates: [] }
                """);
        String error = loadError("main");
        assertTrue(error.contains("include[0]: must be a non-blank string") && error.contains("include[1]: must be a non-blank string"), error);
    }

    @Test
    void remoteSetCanOnlyIncludeHttpsOrClasspath() {
        for (String local : List.of("../shared", "/abs/shared", "shared.zip", "C:/shared")) {
            var e = assertThrows(TemplateSetException.class, () -> TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.REMOTE, null, local));
            assertTrue(e.getMessage().contains("a remote template set can only include https:// or classpath: sets"), e.getMessage());
        }
        assertEquals(TemplateSetReference.Kind.REMOTE,
                TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.REMOTE, null, "https://example.com/set/").kind());
        assertEquals(TemplateSetReference.Kind.CLASSPATH,
                TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.REMOTE, null, "classpath:/x").kind());
    }

    @Test
    void referenceResolution() throws IOException {
        Files.createDirectories(tmp.resolve("shared"));
        Files.createDirectories(tmp.resolve("main"));
        var ref = TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.LOCAL, tmp.resolve("main").toString(), "../shared");
        assertEquals(TemplateSetReference.Kind.FOLDER, ref.kind());
        assertEquals(tmp.resolve("shared").toAbsolutePath().normalize().toString(), ref.location());
        var cp = TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.CLASSPATH, "a/b", "../shared");
        assertEquals("classpath:a/shared", cp.location());
        assertThrows(TemplateSetException.class, () -> TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.CLASSPATH, "a", "../../x"));
        assertThrows(TemplateSetException.class, () -> TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.CLASSPATH, "a", "x.zip"));
        assertThrows(TemplateSetException.class, () -> TemplateSetIncludes.resolveReference(TemplateSetIncludes.From.LOCAL, null, "../x#section"));
    }

    @Test
    void templateSetCheckPassesAndValidatesIncludes() throws Exception {
        write("shared/hello.hbs", "Hello {{name}} {{> partials/greet}}");
        write("shared/partials/greet.hbs", "(shared greet)");
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../shared ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                """);
        String output = check(tmp.resolve("main") + "#g");
        assertTrue(output.contains("include") && output.trim().endsWith("OK"), output);

        write("shared/broken.hbs", "{{#if}} never closed");
        output = check(tmp.resolve("main") + "#g");
        assertTrue(output.contains("broken.hbs: invalid handlebars template"), "included templates are compiled: " + output);

        write("bad/zenwave-templates.yml", """
                name: bad
                include: [ ../missing ]
                generators:
                  g: { templates: [] }
                """);
        output = check(tmp.resolve("bad") + "#g");
        assertTrue(output.contains("include[0]: '../missing': not a template set"), output);
    }

    private String check(String templates) throws Exception {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", templates));
        } catch (Exception e) {
            captured.writeBytes(("EXCEPTION " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
        } finally {
            CliOutput.setStdout(null);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }
}
