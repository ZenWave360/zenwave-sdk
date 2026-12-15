package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.utils.CliOutput;

/** TemplateSetCheck: whole case folder (relative api uri) and section selection for type warnings. */
class TemplateSetCheckCaseFolderTest {

    static final Path EXAMPLE = Path.of("src/test/resources/template-sets/zdl-project");

    @TempDir
    Path tmp;

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private Path set() throws IOException {
        Path set = tmp.resolve("set");
        Files.createDirectories(set.resolve("templates"));
        Files.createDirectories(set.resolve("tests/basic/expected"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: t
                generators:
                  zdl-project:
                    types:
                      String: string
                    templates:
                      - { slot: single, template: templates/x.hbs, target: x.txt }
                      - { slot: openApiByApi, template: templates/api.hbs, target: api.txt }
                """);
        Files.writeString(set.resolve("templates/x.hbs"), "x");
        Files.writeString(set.resolve("templates/api.hbs"), "{{openapi.info.title}}");
        Files.writeString(set.resolve("tests/basic/options.yml"), "plugin: zdl-project\n");
        Files.writeString(set.resolve("tests/basic/model.zdl"), """
                apis {
                    openapi(provider) CustomerOpenAPI {
                        uri "openapi.yml"
                    }
                }
                entity Customer {
                    name String
                    age Integer
                }
                """);
        Files.copy(Path.of("src/test/resources/template-sets/zdl-project-openapi/openapi.yml"), set.resolve("tests/basic/openapi.yml"));
        Files.writeString(set.resolve("tests/basic/expected/x.txt"), "x");
        return set;
    }

    private String check(String templates) {
        var captured = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", templates).withOption("test", "true"));
        } catch (Exception e) {
            captured.writeBytes(("EXCEPTION " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void relativeApiUriResolvesInFolderSet() throws Exception {
        String output = check(set().toString());
        assertTrue(output.contains("basic: PASS"), output);
    }

    @Test
    void relativeApiUriResolvesInZipSet() throws Exception {
        Path set = set();
        Path zip = tmp.resolve("set.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip)); var files = Files.walk(set)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(set.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                Files.copy(file, out);
                out.closeEntry();
            }
        }
        String output = check(zip.toString());
        assertTrue(output.contains("basic: PASS"), output);
    }

    @Test
    void relativeApiUriResolvesInClasspathSet() {
        String output = check("classpath:template-sets/zdl-project");
        assertTrue(output.contains("basic: PASS"), output);
    }

    @Test
    void typeWarningsWhenSectionSelectedByPluginId() throws Exception {
        String output = check(set().toString()); // no #section: chosen by plugin id from options.yml
        assertTrue(output.contains("type 'Integer' of Customer.age is not mapped"), output);
        assertFalse(output.contains("'String'"), output);
    }

    @Test
    void typeWarningsWhenSectionSelectedByJsonPointer() throws Exception {
        String output = check(set() + "#/generators/zdl-project");
        assertTrue(output.contains("type 'Integer' of Customer.age is not mapped"), output);
    }
}
