package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.templating.sets.TemplateSetReference.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateSetReferenceTest {

    @TempDir
    Path baseDir;

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            # value                                              | kind      | location                              | section
            classpath:/my/sets/quarkus                            | CLASSPATH | classpath:/my/sets/quarkus            | null
            classpath:/my/sets/quarkus#backend-quarkus            | CLASSPATH | classpath:/my/sets/quarkus            | backend-quarkus
            classpath:my/sets#/generators/backend-quarkus         | CLASSPATH | classpath:my/sets                     | /generators/backend-quarkus
            https://example.com/sets/zenwave-templates.yml        | REMOTE    | https://example.com/sets/zenwave-templates.yml | null
            https://example.com/sets/#/generators/a~1b            | REMOTE    | https://example.com/sets/             | /generators/a~1b
            http://localhost:8080/set/#backend                    | REMOTE    | http://localhost:8080/set/            | backend
            'classpath:/a#b#c'                                    | CLASSPATH | 'classpath:/a#b'                      | c
            'classpath:/a#'                                       | CLASSPATH | classpath:/a                          | null
            """)
    void nonFileKinds(String value, Kind kind, String location, String section) {
        var reference = TemplateSetReference.parse(value, baseDir).orElseThrow();
        assertEquals(new TemplateSetReference(kind, location, section), reference);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            # value                     | kind   | relative location | section
            sets/my.zip                 | ZIP    | sets/my.zip       | null
            sets/MY.ZIP#backend-quarkus | ZIP    | sets/MY.ZIP       | backend-quarkus
            missing.zip#/generators/x   | ZIP    | missing.zip       | /generators/x
            my-set                      | FOLDER | my-set            | null
            ./my-set#backend-spring     | FOLDER | my-set            | backend-spring
            my-set#/generators/backend  | FOLDER | my-set            | /generators/backend
            """)
    void fileKindsResolvedAgainstBaseDir(String value, Kind kind, String location, String section) throws IOException {
        Files.createDirectories(baseDir.resolve("my-set"));
        var reference = TemplateSetReference.parse(value, baseDir).orElseThrow();
        assertEquals(new TemplateSetReference(kind, baseDir.resolve(location).toString(), section), reference);
        assertEquals(reference.location() + (section == null ? "" : "#" + section), reference.toOptionValue());
    }

    @Test
    void absolutePathsAndCurrentDirectory() throws IOException {
        Path folder = Files.createDirectories(baseDir.resolve("abs"));
        assertEquals(new TemplateSetReference(Kind.FOLDER, folder.toString(), "s"), TemplateSetReference.parse(folder + "#s", Path.of("other")).orElseThrow());
        // null baseDir: working directory (module dir in tests)
        var cwd = TemplateSetReference.parse("src/test/resources/template-sets/main-generator", null).orElseThrow();
        assertEquals(Kind.FOLDER, cwd.kind());
        assertTrue(cwd.openSource().exists(TemplateSetSource.MANIFEST_FILE));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            new io.zenwave360.sdk.templating.sets.SampleProjectTemplates
            new io.zenwave360.sdk.templating.sets.SampleProjectTemplates()
            io.zenwave360.sdk.templating.sets.SampleProjectTemplates
            SpringCloudStream
            not-existing-folder
            ''
            null
            """)
    void notATemplateSet(String value) {
        assertFalse(TemplateSetReference.parse(value, baseDir).isPresent());
    }

    @Test
    void fragmentOnSomethingElseFails() {
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetReference.parse("not-existing-folder#backend", baseDir));
        assertTrue(e.getMessage().contains("not a template set"), e.getMessage());
    }

    @Test
    void remoteOpensHttpSourceHttpsOnlyByDefault() {
        var reference = TemplateSetReference.parse("https://example.com/set/#backend", null).orElseThrow();
        try (var source = reference.openSource()) { // no request until a file is read
            assertEquals("https://example.com/set/zenwave-templates.yml", source.getDescription());
        }
        var insecure = TemplateSetReference.parse("http://example.com/set/", null).orElseThrow();
        var e = assertThrows(TemplateSetException.class, insecure::openSource);
        assertTrue(e.getMessage().contains("allowInsecureTemplates=true"), e.getMessage());
    }
}
