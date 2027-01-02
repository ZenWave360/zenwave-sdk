package io.zenwave360.sdk.templating;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CustomHandlebarsHelpersExtraTest {

    private String render(String template, Map<String, Object> model) throws IOException {
        return new HandlebarsEngine().processInline(template, model);
    }

    private Map<String, Object> model() {
        var m = new HashMap<String, Object>();
        m.put("strings", List.of("a", "b"));
        m.put("maps", List.of(Map.of("n", "x"), Map.of("n", "y")));
        return m;
    }

    @Test
    void assignRoot_visible_after_nested_each_over_strings_and_maps() throws IOException {
        var out = render("{{#each strings}}{{#each ../maps}}{{assignRoot \"last\" n}}{{/each}}{{assignRoot \"s\" this}}{{/each}}[{{last}}|{{s}}]", model());
        assertEquals("[y|b]", out);
    }

    @Test
    void assignRoot_block_form() throws IOException {
        var out = render("{{#each strings}}{{#assignRoot \"blk\"}} {{this}}! {{/assignRoot}}{{/each}}[{{blk}}]", model());
        assertEquals("[b!]", out);
    }

    @Test
    void assign_behavior_unchanged() throws IOException {
        var out = render("{{assign \"top\" \"T\"}}{{#each strings}}{{assign \"fromString\" this}}{{/each}}[{{top}}|{{fromString}}]", model());
        assertEquals("[T|b]", out);
    }

    /** A null is not written: the previous value stays. */
    @Test
    void assign_and_assignRoot_skip_null() throws IOException {
        assertEquals("[T|R]", render("{{assign \"a\" \"T\"}}{{assign \"a\" missing}}{{assignRoot \"r\" \"R\"}}{{assignRoot \"r\" missing}}[{{a}}|{{r}}]", model()));
    }

    @Test
    void includes() throws IOException {
        var m = model();
        m.put("arr", new String[] {"p", "q"});
        m.put("map", Map.of("k", 1));
        assertEquals("true,false", render("{{includes strings \"a\"}},{{includes strings \"z\"}}", m));
        assertEquals("true,false", render("{{includes arr \"q\"}},{{includes arr \"z\"}}", m));
        assertEquals("true,false", render("{{includes map \"k\"}},{{includes map \"v\"}}", m));
        assertEquals("true,false", render("{{includes \"hello\" \"ell\"}},{{includes \"hello\" \"x\"}}", m));
        assertEquals("false", render("{{includes missing \"x\"}}", m));
    }

    @Test
    void uniq() throws IOException {
        var m = new HashMap<String, Object>();
        m.put("l", List.of("b", "a", "b", "c", "a"));
        m.put("objs", List.of(Map.of("name", "x", "v", 1), Map.of("name", "y", "v", 2), Map.of("name", "x", "v", 3)));
        assertEquals("b,a,c,", render("{{#each (uniq l)}}{{this}},{{/each}}", m));
        assertEquals("1,2,", render("{{#each (uniq objs \"name\")}}{{v}},{{/each}}", m));
    }

    @Test
    void split() throws IOException {
        var m = Map.<String, Object>of("s", "a.b.c");
        assertEquals("a|b|c|", render("{{#each (split s \".\")}}{{this}}|{{/each}}", m));
    }

    @Test
    void regexReplace() throws IOException {
        var m = Map.<String, Object>of("s", "a1b22c");
        assertEquals("a-b-c", render("{{regexReplace s \"[0-9]+\" \"-\"}}", m));
    }

    @Test
    void npm_package_name_from_base_package() throws IOException {
        var m = Map.<String, Object>of("config", Map.of("basePackage", "com.acme.payments.processing"));
        var t = "{{regexReplace (regexReplace config.basePackage \"^[^.]+[.]([^.]+)[.](.+)$\" \"@$1/$2\") \"[.]\" \"-\"}}";
        assertEquals("@acme/payments-processing", render(t, m));
    }
}
