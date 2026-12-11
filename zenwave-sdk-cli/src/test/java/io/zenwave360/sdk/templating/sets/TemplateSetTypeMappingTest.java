package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.utils.CliOutput;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.templating.HandlebarsEngine;

class TemplateSetTypeMappingTest {

    static final String TYPES = """
            types:
              String: string
              Long: number
              Instant: Date
              array: "Array<{{type}}>"
              Map: "Record<string, unknown>"
              optional: "{{type}} | null"
            """;

    @TempDir
    Path set;

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private static String manifest(String types) {
        return "name: t\ngenerators:\n  s:\n" + types.indent(4) + "    templates: []\n";
    }

    private static TemplateSetException fail(String types) {
        return assertThrows(TemplateSetException.class, () -> TemplateSetManifestParser.parse(manifest(types), "src", "2.12.0"));
    }

    private String render(String types, String template, Map<String, Object> model) throws Exception {
        Files.writeString(set.resolve("zenwave-templates.yml"), manifest(types));
        TemplateSet templateSet = TemplateSetLoader.forSource(TemplateSetSource.folder(set)).load();
        var engine = new HandlebarsEngine();
        engine.registerHelpers(templateSet);
        return engine.processInline(template, new HashMap<>(model));
    }

    @Test
    void parsesTypes() {
        var section = TemplateSetManifestParser.parse(manifest(TYPES), "src", "2.12.0").generators.get("s");
        assertEquals("string", section.types.get("String"));
        assertEquals("Array<{{type}}>", section.types.get("array"));
        assertEquals(6, section.types.size());
        assertEquals(null, TemplateSetManifestParser.parse("name: t\ngenerators:\n  s: {}\n", "src", "2.12.0").generators.get("s").types);
    }

    @Test
    void validation() {
        assertTrue(fail("types:\n  String: [a]\n").getMessage().contains("generators.s.types.String: must be a string"));
        assertTrue(fail("types:\n  array: \"{{x}}[]\"\n").getMessage().contains("types.array: pattern must contain {{type}}"));
        assertTrue(fail("types:\n  optional: \"Maybe\"\n").getMessage().contains("types.optional: pattern must contain {{type}}"));
        assertTrue(fail("types:\n  map: \"Map<{{key}}>\"\n").getMessage().contains("types.map: not supported"));
        assertTrue(fail("types: [a]\n").getMessage().contains("types: must be a mapping"));
    }

    @Test
    void nonStringScalarsRejected() {
        assertTrue(fail("types:\n  String: false\n").getMessage().contains("generators.s.types.String: must be a string"));
        assertTrue(fail("types:\n  Integer: 42\n").getMessage().contains("generators.s.types.Integer: must be a string"));
        assertTrue(fail("types:\n  Long: 1.5\n").getMessage().contains("generators.s.types.Long: must be a string"));
        assertTrue(fail("types:\n  Long: null\n").getMessage().contains("generators.s.types.Long: must be a string"));
        TemplateSetManifestParser.parse(manifest("types:\n  String: \"false\"\n"), "src", "2.12.0"); // quoted is fine
    }

    static final String ZDL = """
            enum Kind { A }
            input CustomerInput {
                name String required
                tags String[]
            }
            entity Address { street String }
            entity Customer {
                username String required
                age Long
                created Instant
                tags String[]
                extra Map
                kind Kind
                address Address
            }
            """;

    /** Fields of a real parsed ZDL model, keyed {@code Owner.field}. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parsedModel() throws Exception {
        Path zdl = Files.writeString(set.resolve("model.zdl"), ZDL);
        Map<String, Object> parsed = (Map<String, Object>) new io.zenwave360.sdk.parsers.ZDLParser().withZdlFile(zdl.toString()).parse().get("zdl");
        Map<String, Object> model = new HashMap<>();
        for (String kind : List.of("entities", "inputs")) {
            ((Map<String, Map<String, Object>>) parsed.get(kind)).forEach((owner, value) ->
                    ((Map<String, Object>) value.get("fields")).forEach((name, field) -> model.put(owner + "_" + name, field)));
        }
        return model;
    }

    @Test
    void helperOnRealParsedFields() throws Exception {
        var model = parsedModel();
        assertEquals("string|number | null|Array<string> | null|Record<string, unknown> | null|Kind | null|Address | null|Date | null",
                render(TYPES, "{{mapType Customer_username}}|{{mapType Customer_age}}|{{mapType Customer_tags}}|{{mapType Customer_extra}}"
                        + "|{{mapType Customer_kind}}|{{mapType Customer_address}}|{{mapType Customer_created}}", model));
    }

    @Test
    void requiredFieldsAreNotOptionalAndArraysAreMapped() throws Exception {
        var model = parsedModel();
        // required: no optional pattern; String[] not required: array then optional
        assertEquals("string|string|Array<string> | null", render(TYPES, "{{mapType Customer_username}}|{{mapType CustomerInput_name}}|{{mapType CustomerInput_tags}}", model));
        // without an optional pattern only arrays change
        assertEquals("number|Array<string>", render("types:\n  Long: number\n  String: string\n  array: \"Array<{{type}}>\"\n", "{{mapType Customer_age}}|{{mapType Customer_tags}}", model));
    }

    @Test
    void bareTypeNamesAndHandBuiltMapsAreNotOptional() throws Exception {
        assertEquals("number|string|Date", render(TYPES, "{{mapType \"Long\"}}|{{mapType f}}|{{mapType \"Instant\"}}", Map.of("f", Map.of("type", "String", "isArray", false))));
    }

    @Test
    void defaultArrayPatternWhenTypesDeclared() throws Exception {
        assertEquals("string[]", render("types:\n  String: string\n", "{{mapType f}}", Map.of("f", Map.of("type", "String", "isArray", true))));
    }

    @Test
    void noTypesReturnsTypeUnchanged() throws Exception {
        assertEquals("String|String", render("", "{{mapType f}}|{{mapType \"String\"}}", Map.of("f", Map.of("type", "String", "isArray", true))));
    }

    @Test
    void checkWarnsAboutUnmappedFieldTypes() throws Exception {
        Files.createDirectories(set.resolve("templates"));
        Files.createDirectories(set.resolve("tests/basic/expected"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: types
                generators:
                  set-test:
                    plugin: io.zenwave360.sdk.templating.sets.MainGeneratorTemplateSetTest$SetTestPlugin
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    types:
                      String: string
                    templates:
                      - { slot: single, template: templates/X.md.hbs, target: x.md }
                """);
        Files.writeString(set.resolve("templates/X.md.hbs"), "x");
        Files.writeString(set.resolve("tests/basic/expected/x.md"), "x");
        Files.writeString(set.resolve("tests/basic/model.zdl"), """
                entity Customer {
                  name String
                  age Integer
                  address Address
                }
                entity Address {
                  street String
                }
                enum Kind { A }
                """);
        var captured = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", set + "#set-test").withOption("test", "true"));
        } catch (RuntimeException e) {
            // the test generator writes no files, so the case fails with "missing generated file": warnings are still printed
        }
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("warnings:"), output);
        assertTrue(output.contains("type 'Integer' of Customer.age is not mapped"), output);
        assertFalse(output.contains("'Address'"), output);
        assertFalse(output.contains("'String'"), output);
    }
}
