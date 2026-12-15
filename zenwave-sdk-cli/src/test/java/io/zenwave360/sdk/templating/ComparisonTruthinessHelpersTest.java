package io.zenwave360.sdk.templating;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** gt/gte/lt/lte (numeric, numeric strings, else string order) and isTruthy on empty collections/maps/arrays. */
class ComparisonTruthinessHelpersTest {

    private final Map<String, Object> model = new HashMap<>(Map.of(
            "list", List.of("a", "b", "c"),
            "empty", List.of(),
            "emptyMap", Map.of(),
            "map", Map.of("k", "v"),
            "emptyArray", new String[0],
            "array", new String[] {"x"},
            "maxlength", "300",
            "dec", 2.5));

    private String render(String template) throws IOException {
        return new HandlebarsEngine().processInline(template, model);
    }

    @Test
    void comparisons() throws IOException {
        assertEquals("true", render("{{gt 3 2}}"));
        assertEquals("false", render("{{gt 2 3}}"));
        assertEquals("false", render("{{gt 2 2}}"));
        assertEquals("true", render("{{gte 2 2}}"));
        assertEquals("true", render("{{lt 2 3}}"));
        assertEquals("true", render("{{lte 3 3}}"));
        assertEquals("false", render("{{lte 4 3}}"));
        // numeric strings are compared as numbers ("10" > "9", not string order)
        assertEquals("true", render("{{gt \"10\" \"9\"}}"));
        assertEquals("true", render("{{gt maxlength 255}}"));
        assertEquals("true", render("{{lt dec 3}}"));
        assertEquals("true", render("{{gte 2.0 2}}"));
        assertEquals("yes", render("{{#if (gt (add (size list) 1) 3)}}yes{{/if}}"));
        // non numeric: string order; null never compares
        assertEquals("true", render("{{lt \"a\" \"b\"}}"));
        assertEquals("false", render("{{gt missing 1}}"));
        assertEquals("false", render("{{lt missing 1}}"));
        assertEquals("false", render("{{lte missing missing}}"));
    }

    @Test
    void eqNeqUnchanged() throws IOException {
        assertEquals("true", render("{{eq 1 \"1\"}}"));
        assertEquals("false", render("{{eq 1.0 1}}"));
        assertEquals("true", render("{{neq \"a\" \"b\"}}"));
    }

    @Test
    void emptyCollectionsAreFalsy() throws IOException {
        assertEquals("false", render("{{isTruthy empty}}"));
        assertEquals("false", render("{{isTruthy emptyMap}}"));
        assertEquals("false", render("{{isTruthy emptyArray}}"));
        assertEquals("true", render("{{isTruthy list}}"));
        assertEquals("true", render("{{isTruthy map}}"));
        assertEquals("true", render("{{isTruthy array}}"));
        assertEquals("true", render("{{isFalsy empty}}"));
        assertEquals("true", render("{{not empty}}"));
        assertEquals("false", render("{{or empty emptyMap}}"));
        assertEquals("true", render("{{or empty list}}"));
        assertEquals("false", render("{{and list empty}}"));
        assertEquals("b", render("{{ifTruthy empty 'a' 'b'}}"));
        assertEquals("false", render("{{or (jsonPath map '$.missing[*]') false}}"));
        // unchanged: strings, booleans
        assertEquals("false", render("{{isTruthy 'false'}}"));
        assertEquals("true", render("{{isTruthy 'x'}}"));
        assertEquals("false", render("{{isTruthy ''}}"));
    }
}
