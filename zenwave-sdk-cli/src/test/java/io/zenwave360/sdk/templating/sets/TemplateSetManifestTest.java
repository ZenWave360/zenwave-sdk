package io.zenwave360.sdk.templating.sets;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateSetManifestTest {

    static final String VALID = """
            name: quarkus
            description: Quarkus flavor
            requires: { zenwave-sdk: ">=2.11" }
            partials: partials/
            options:
              idType: { type: enum, values: [Long, UUID], default: Long, description: "id" }
              retries: { type: number, default: 3 }
            generators:
              backend-application-default:
                extends: BackendApplicationProjectTemplates
                options:
                  flag: { type: boolean, default: true }
                remove: [ "a/b.hbs" ]
                templates:
                  - slot: entity
                    template: t/Entity.java.hbs
                    target: "{{x}}.java"
                    when: "{{y}}"
                    overwrite: false
                    format: JAVA
              backend-spring:
                templates: []
            """;

    private static TemplateSetException fail(String yaml) {
        return assertThrows(TemplateSetException.class, () -> TemplateSetManifestParser.parse(yaml, "src", "2.12.0-SNAPSHOT"));
    }

    @Test
    void parsesValidManifest() {
        var m = TemplateSetManifestParser.parse(VALID, "src", "2.12.0-SNAPSHOT");
        assertEquals("quarkus", m.name);
        assertEquals("partials/", m.partials);
        assertEquals(2, m.generators.size());
        var s = m.generators.get("backend-application-default");
        assertEquals("BackendApplicationProjectTemplates", s.extendsClass);
        assertEquals(List.of("a/b.hbs"), s.remove);
        var e = s.templates.get(0);
        assertEquals("entity", e.slot);
        assertFalse(e.overwrite);
        assertEquals("JAVA", e.format);
        assertEquals("Long", m.options.get("idType").getDefaultValue());
        assertEquals(3L, m.options.get("retries").getDefaultValue());
        assertTrue(m.effectiveOptions(s).containsKey("flag"));
        assertTrue(m.effectiveOptions(s).containsKey("idType"));
    }

    @Test
    void collectsAllErrors() {
        var ex = fail("""
                description: x
                requires: { zenwave-sdk: ">=9.0" }
                options:
                  a: { type: enum }
                  b: { type: weird }
                  c: { type: number, default: abc }
                generators:
                  g:
                    templates:
                      - { template: t.hbs }
                """);
        String msg = ex.getMessage();
        assertTrue(ex.getErrors().size() >= 7, msg);
        assertTrue(msg.contains("template set '?' (src): name: required field is missing"), msg);
        assertTrue(msg.contains("requires.zenwave-sdk"), msg);
        assertTrue(msg.contains("options.a.values: required for enum options"), msg);
        assertTrue(msg.contains("options.b.type: unknown type 'weird'"), msg);
        assertTrue(msg.contains("options.c.default: 'abc' is not a number"), msg);
        assertTrue(msg.contains("generators.g.templates[0].slot: required field is missing"), msg);
        assertTrue(msg.contains("generators.g.templates[0].target: required field is missing"), msg);
    }

    @Test
    void generatorsRequired() {
        assertTrue(fail("name: x").getMessage().contains("template set 'x' (src): generators: required field is missing"));
        assertTrue(fail("name: x\ngenerators: {}").getMessage().contains("generators: must be a mapping with at least one section"));
    }

    @Test
    void invalidYaml() {
        assertTrue(fail("name: [").getMessage().contains("cannot parse YAML"));
    }

    @Test
    void requiresRanges() {
        assertTrue(VersionRange.matches(">=2.11", "2.11.0"));
        assertTrue(VersionRange.matches(">=2.11", "2.12.0-SNAPSHOT"));
        assertFalse(VersionRange.matches(">=2.11", "2.10.9"));
        assertTrue(VersionRange.matches(">=2.11 <3", "2.99.0"));
        assertFalse(VersionRange.matches(">=2.11, <3", "3.0.0"));
        assertTrue(VersionRange.matches(">= 2.11", "2.11"));
        assertTrue(VersionRange.matches("2.11.0", "2.11"));
        assertThrows(IllegalArgumentException.class, () -> VersionRange.matches(">=x", "2.0"));
    }

    @Test
    void requiresNotCheckedWithoutSdkVersionWarns() {
        var m = TemplateSetManifestParser.parse(VALID.replace(">=2.11", ">=99"), "src", null);
        assertEquals(List.of("template set 'quarkus' (src): requires.zenwave-sdk: running zenwave-sdk version is unknown: requirement '>=99' was not checked"),
                m.warnings);
        assertTrue(TemplateSetManifestParser.parse(VALID, "src", "2.11.0").warnings.isEmpty());
    }

    @Test
    void malformedRequiresIsAnErrorEvenWithoutSdkVersion() {
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetManifestParser.parse(VALID.replace(">=2.11", ">=two"), "src", null));
        assertTrue(e.getMessage().contains("requires.zenwave-sdk: invalid version 'two'"), e.getMessage());
    }

    @Test
    void runningSdkVersionKnownInClassDirectoryRuns() {
        String version = TemplateSetLoader.runningSdkVersion();
        assertTrue(version != null && version.matches("\\d+\\.\\d+\\.\\d+.*"), "filtered zenwave-sdk-version.properties: " + version);
    }

    @Test
    void unknownKeysWarn() {
        var m = TemplateSetManifestParser.parse("""
                name: n
                descripton: typo
                options:
                  a: { type: string, defualt: x }
                generators:
                  g:
                    extend: X
                    templates:
                      - { slot: single, template: t.hbs, target: t.txt, overwrites: false }
                """, "src", null);
        assertEquals(4, m.warnings.size(), String.join("\n", m.warnings));
        assertTrue(m.warnings.get(0).startsWith("template set 'n' (src): descripton: unknown key (ignored; valid: name, description,"), m.warnings.get(0));
        assertTrue(m.warnings.get(1).contains("options.a.defualt: unknown key"), m.warnings.get(1));
        assertTrue(m.warnings.get(2).contains("generators.g.extend: unknown key"), m.warnings.get(2));
        assertTrue(m.warnings.get(3).contains("generators.g.templates[0].overwrites: unknown key"), m.warnings.get(3));
    }

    @Test
    void optionCoercionAndDefaults() {
        var m = TemplateSetManifestParser.parse(VALID, "src", null);
        var declared = m.options;
        List<String> errors = new ArrayList<>();
        var ok = TemplateSetOption.resolveValues(declared, Map.of("retries", "5"), "p: ", errors);
        assertTrue(errors.isEmpty());
        assertEquals("Long", ok.get("idType"));
        assertEquals(5L, ok.get("retries"));

        TemplateSetOption.resolveValues(declared, Map.of("idType", "Foo", "retries", "x"), "p: ", errors);
        assertEquals(2, errors.size());
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("p: options.idType: 'Foo' is not one of [Long, UUID]")), errors.toString());
    }

    @Test
    void booleanAndRequiredOptions() {
        var m = TemplateSetManifestParser.parse("""
                name: n
                options:
                  b: { type: boolean }
                  r: { required: true }
                generators: { g: {} }
                """, "src", null);
        List<String> errors = new ArrayList<>();
        var values = TemplateSetOption.resolveValues(m.options, Map.of("b", "true"), "", errors);
        assertEquals(true, values.get("b"));
        assertEquals(List.of("options.r: required option has no value"), errors);
        errors.clear();
        TemplateSetOption.resolveValues(m.options, Map.of("b", "maybe", "r", "v"), "", errors);
        assertEquals(List.of("options.b: 'maybe' is not a boolean"), errors);
    }

    @Test
    void sectionByNameAndPointer() {
        var m = TemplateSetManifestParser.parse("""
                name: n
                generators:
                  a: {}
                  "x/y~z": {}
                """, "src", null);
        assertEquals("a", TemplateSetSections.resolve(m, "src", "a").key);
        assertEquals("a", TemplateSetSections.resolve(m, "src", "/generators/a").key);
        assertEquals("x/y~z", TemplateSetSections.resolve(m, "src", "/generators/x~1y~0z").key);
    }

    @Test
    void sectionNotFoundListsAvailable() {
        var m = TemplateSetManifestParser.parse("name: n\ngenerators: { a: {}, b: {} }", "src", null);
        for (String sel : new String[] {"c", "/generators/c", "/other/a", "/generators/a/templates", "/generators/"}) {
            var ex = assertThrows(TemplateSetException.class, () -> TemplateSetSections.resolve(m, "src", sel));
            assertTrue(ex.getMessage().contains("template set 'n' (src): section '" + sel + "'"), ex.getMessage());
            assertTrue(ex.getMessage().contains("available sections: a, b"), ex.getMessage());
        }
    }
}
