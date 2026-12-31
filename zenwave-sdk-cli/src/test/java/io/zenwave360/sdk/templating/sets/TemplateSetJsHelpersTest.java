package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.ScriptHelperEngine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JS helpers: manifest {@code helpers} files (set and includes) and inline {@code {{{{js}}}}} blocks. */
class TemplateSetJsHelpersTest {

    @TempDir
    Path tmp;

    static final String NAMING_JS = """
            // TS-style helpers
            function _cap(s) { return s.charAt(0).toUpperCase() + s.slice(1); }
            function label(name) { return name.split(/(?=[A-Z])/).map(_cap).join(' '); }
            function npmPackageName(basePackage, options) {
              const scope = options.hash.scope || 'acme';
              return '@' + scope + '/' + basePackage.split('.').slice(-1)[0];
            }
            function serviceName(entity, options) { return entity.name + (options.hash.suffix || 'Service'); }
            function isMongo(options) { return options.data.root.persistence === 'mongodb'; }
            function fieldNames(entity) { return entity.fields.map(f => f.name); }
            function fieldCount(entity) { return entity.fields.length; }
            function currentName() { return this.name; }
            """;

    private void write(String file, String content) throws IOException {
        Path path = tmp.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private TemplateSet load(String folder) {
        return TemplateSetLoader.forSource(TemplateSetSource.folder(tmp.resolve(folder))).load();
    }

    private TemplateSetException loadFails(String folder) {
        return assertThrows(TemplateSetException.class, () -> load(folder));
    }

    private static Map<String, String> render(TemplateSet set, Map<String, Object> model) {
        HandlebarsEngine engine = new HandlebarsEngine();
        set.getTemplates().getTemplateHelpers(null).forEach(engine::registerHelpers);
        Map<String, String> outputs = new LinkedHashMap<>();
        engine.processTemplates(new HashMap<>(model), set.getTemplates().singleTemplates)
                .forEach(o -> outputs.put(o.getTargetFile(), o.getContent()));
        return outputs;
    }

    static Map<String, Object> model() {
        Map<String, Object> entity = Map.of("name", "Order", "fields", List.of(Map.of("name", "id"), Map.of("name", "customerName")));
        return Map.of("entity", entity, "persistence", "mongodb", "basePackage", "io.example.orders", "names", List.of("orderItem", "customerAddress"));
    }

    @Test
    void setHelpersWithArgsHashListsWhenAndSubexpressions() throws IOException {
        write("set/helpers/naming.js", NAMING_JS);
        write("set/templates/Entity.hbs", """
                {{serviceName entity}} {{serviceName entity suffix="Repository"}}
                {{label "customerName"}} {{npmPackageName basePackage}} {{npmPackageName basePackage scope="zenwave"}}
                {{#if (isMongo)}}mongo{{/if}} {{#each (fieldNames entity)}}[{{label this}}]{{/each}} {{fieldCount entity}}
                {{#each names}}{{label .}} {{/each}}{{#with entity}}{{currentName}}{{/with}} {{upper (label "fooBar")}}""");
        write("set/zenwave-templates.yml", """
                name: js
                helpers: helpers/naming.js
                generators:
                  g:
                    templates:
                      - { slot: single, template: templates/Entity, target: "{{serviceName entity}}.txt" }
                      - { slot: single, template: templates/Entity, target: "skipped.txt", when: "{{isMongo}}" }
                      - { slot: single, template: templates/Entity, target: "skipped2.txt", when: "{{#if (isMongo)}}false{{else}}true{{/if}}" }
                """);
        TemplateSet set = load("set");
        assertEquals(List.of("helpers/naming.js"), set.getHelperScripts().stream().map(ScriptHelperEngine.Script::name).toList());
        Map<String, String> outputs = render(set, model());
        assertEquals(List.of("OrderService.txt", "skipped.txt"), List.copyOf(outputs.keySet()));
        assertEquals("""
                OrderService OrderRepository
                Customer Name @acme/orders @zenwave/orders
                mongo [Id][Customer Name] 2
                Order Item Customer Address Order FOO BAR""", outputs.get("OrderService.txt"));
        set.getSource().close();
    }

    @Test
    void errorOfACallFollowedByAMemberAccessIsKept() throws IOException {
        ScriptHelperEngine js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function _bad() { throw new Error('the real message'); }
                function member() { return _bad().x; }
                """)));
        var engine = new HandlebarsEngine();
        engine.getHandlebars().registerHelper("member", js.helper("member"));
        Throwable error = assertThrows(Exception.class, () -> engine.processInline("{{member}}", new HashMap<>(model())));
        StringBuilder messages = new StringBuilder();
        for (Throwable t = error; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        assertTrue(messages.toString().contains("the real message"), messages.toString());
    }

    @Test
    void thisIsCurrentContextAndParamsAreOnlyThoseWritten() throws IOException {
        var engine = new HandlebarsEngine();
        ScriptHelperEngine js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function argc() { return arguments.length; }
                function who() { return this.name; }
                function same(x) { return x === this ? 'same' : 'other'; }
                function entries() { return [{ n: 1 }, { n: 2 }]; }
                function names() { return this.fields.map(f => f.name); }
                """)));
        js.helperNames().keySet().forEach(n -> engine.getHandlebars().registerHelper(n, js.helper(n)));
        Map<String, Object> model = new HashMap<>(model());
        assertEquals("Order", engine.processInline("{{#with entity}}{{who}}{{/with}}", model));
        assertEquals("idcustomerName", engine.processInline("{{#each entity.fields}}{{who}}{{/each}}", model));
        assertEquals("1", engine.processInline("{{argc}}", model), "options only");
        assertEquals("2", engine.processInline("{{argc entity}}", model));
        assertEquals("other", engine.processInline("{{same names}}", model), "param is not this");
        assertEquals("[id][customerName]", engine.processInline("{{#with entity}}{{#each (names)}}[{{this}}]{{/each}}{{/with}}", model));
        assertEquals("12", engine.processInline("{{#each (entries)}}{{n}}{{/each}}", model));
    }

    @Test
    void writtenParamEqualToContextIsKept() throws IOException {
        var engine = new HandlebarsEngine();
        ScriptHelperEngine js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function argc() { return arguments.length; }
                function nameOf(x, options) { return x && x.hash ? 'options' : x.name; }
                function upper(s) { return typeof s === 'string' ? s.toUpperCase() : 'none'; }
                """)));
        js.helperNames().keySet().forEach(n -> engine.getHandlebars().registerHelper(n, js.helper(n)));
        Map<String, Object> model = new HashMap<>(model());
        model.put("tags", List.of("a", "b"));
        // object: param is the current context
        assertEquals("Order", engine.processInline("{{#with entity}}{{nameOf this}}{{/with}}", model));
        assertEquals("idcustomerName", engine.processInline("{{#each entity.fields as |field|}}{{nameOf field}}{{/each}}", model));
        assertEquals("2", engine.processInline("{{#with entity}}{{argc this}}{{/with}}", model));
        assertEquals("Order", engine.processInline("{{#with entity}}{{#if (nameOf this)}}{{nameOf this}}{{/if}}{{/with}}", model), "subexpression");
        assertEquals("2", engine.processInline("{{argc (argc)}}", model), "zero-param subexpression as first param");
        assertEquals("2", engine.processInline("{{#with (argc (argc))}}{{this}}{{/with}}", model), "nested subexpressions");
        // primitive
        assertEquals("AB", engine.processInline("{{#each tags}}{{upper this}}{{/each}}", model));
        assertEquals("AB", engine.processInline("{{#each tags as |tag|}}{{upper tag}}{{/each}}", model));
        // zero params: options only, also with an object or primitive context
        assertEquals("1", engine.processInline("{{#with entity}}{{argc}}{{/with}}", model));
        assertEquals("11", engine.processInline("{{#each tags}}{{argc}}{{/each}}", model));
        assertEquals("options", engine.processInline("{{#with entity}}{{nameOf}}{{/with}}", model), "options only, not the context");
    }

    @Test
    void helpersFromIncludedSetAndListedFiles() throws IOException {
        write("shared/helpers/naming.js", NAMING_JS);
        write("shared/helpers/extra.js", "function shout(s) { return s.toUpperCase() + '!'; }");
        write("main/js/own.js", "function own(s) { return 'own ' + _cap(s); }");
        write("main/hello.hbs", "{{own (label \"helloWorld\")}} {{shout \"hi\"}}");
        write("main/zenwave-templates.yml", """
                name: main
                include: [ ../shared ]
                helpers: [ helpers/naming.js, helpers/extra.js, js/own.js ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: out.txt }
                """);
        TemplateSet set = load("main");
        assertEquals(List.of("helpers/naming.js", "helpers/extra.js", "js/own.js"),
                set.getHelperScripts().stream().map(ScriptHelperEngine.Script::name).toList());
        assertEquals("own Hello World HI!", render(set, Map.of()).get("out.txt"), "one global scope: own.js calls _cap of naming.js");
        set.getSource().close();
    }

    @Test
    void inlineBlockHelpersAreLocalToTheTemplateAndWin() throws IOException {
        write("set/a.hbs", """
                {{{{js}}}}
                function upper(s) { return 'local:' + s; }
                function twice(s, options) { return s + (options.hash.sep || '') + s; }
                {{{{/js}}}}
                {{upper "x"}} {{twice "ab" sep="-"}} {{> partials/p}}""");
        write("set/partials/p.hbs", "{{upper \"y\"}}");
        write("set/zenwave-templates.yml", """
                name: inline
                generators:
                  g:
                    templates:
                      - { slot: single, template: a, target: a.txt }
                """);
        TemplateSet set = load("set");
        assertEquals("local:x ab-ab Y", render(set, Map.of()).get("a.txt"), "block and its line removed; partial uses the built-in upper");
        set.getSource().close();
    }

    @Test
    void inlineBlocksOfTwoTemplatesDoNotClashAndSeeSetHelpers() throws IOException {
        write("set/helpers/naming.js", "function setCap(s) { return s.toUpperCase(); }\nconst shared = 'S';");
        write("set/a.hbs", """
                {{{{js}}}}
                const _p = 'A';
                function who() { return _p + '/' + setCap('a'); }
                {{{{/js}}}}
                {{who}}""");
        write("set/b.hbs", """
                {{{{js}}}}
                const _p = 'B';
                function who() { return _p + '/' + setCap('b'); }
                {{{{/js}}}}
                {{{{js}}}}
                function other() { return who() + '!'; }
                {{{{/js}}}}
                {{who}} {{other}}""");
        write("set/zenwave-templates.yml", """
                name: inline
                helpers: helpers/naming.js
                generators:
                  g:
                    templates:
                      - { slot: single, template: a, target: a.txt }
                      - { slot: single, template: b, target: b.txt }
                """);
        TemplateSet set = load("set");
        var out = render(set, Map.of());
        assertEquals("A/A", out.get("a.txt"));
        assertEquals("B/B B/B!", out.get("b.txt"), "blocks of one template share a scope; setCap comes from the set helpers");
        set.getSource().close();
    }

    @Test
    void inlineBlockErrorsReportTemplateLines() {
        var engine = new HandlebarsEngine();
        var e = assertThrows(RuntimeException.class, () -> engine.processInline("line1\n{{{{js}}}}\nfunction f( { \n{{{{/js}}}}\n{{f}}", Map.of()));
        assertTrue(e.getMessage().contains(":3:"), e.getMessage());
        var runtime = assertThrows(RuntimeException.class, () -> engine.processInline("{{{{js}}}}\nfunction boom() {\n  return null.x;\n}\n{{{{/js}}}}{{boom 1}}", Map.of()));
        assertTrue(messages(runtime).contains("JS helper 'boom'"), messages(runtime));
        assertTrue(messages(runtime).contains(":3:"), messages(runtime));
    }

    @Test
    void syntaxErrorsFailValidation() throws IOException {
        write("set/helpers/broken.js", "function ok() { return 1; }\nfunction broken( {\n");
        write("set/helpers/a.js", "function a() { return 1; }");
        write("set/templates/Inline.hbs", "{{{{js}}}}\n\nfunction x( {{{{/js}}}}");
        write("set/templates/Open.hbs", "{{{{js}}}} function y() {}");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: [ helpers/broken.js, helpers/a.js, missing.js ]
                generators:
                  g: { extends: %s }
                """.formatted(SampleProjectTemplates.class.getName()));
        var e = loadFails("set");
        String message = e.getMessage();
        assertTrue(message.contains("helpers[2]: JS helper file 'missing.js' not found in the set or its includes"), message);
        assertTrue(message.contains("helpers: helpers/broken.js:2:"), message);
        assertTrue(message.contains("SyntaxError"), message);
        assertTrue(message.contains("templates/Inline.hbs: {{{{js}}}} block: templates/Inline.hbs:3:"), message);
        assertTrue(message.contains("templates/Open.hbs: {{{{js}}}} block is not closed with {{{{/js}}}}"), message);
    }

    @Test
    void foldersAreRejected() throws IOException {
        write("set/helpers/a.js", "function a() { return 1; }");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: [ helpers/, helpers ]
                generators:
                  g: {}
                """);
        String message = loadFails("set").getMessage();
        assertTrue(message.contains("helpers[0]: 'helpers/' is a folder: folders are not supported, list the .js files"), message);
        assertTrue(message.contains("helpers[1]: 'helpers' is a folder"), message);
    }

    @Test
    void laterWinsOverridesAreAllowedAndReported() throws IOException {
        write("set/helpers/a.js", "function dup() { return 'a'; }\nfunction upper(s) { return 'js:' + s; }\nfunction skipEntityRepository() { return true; }\nfunction mapType() { return 'js'; }");
        write("set/helpers/b.js", "function dup() { return 'b'; }");
        write("set/t.hbs", "{{dup}} {{upper \"x\"}} {{mapType \"String\"}}");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: [ helpers/a.js, helpers/b.js ]
                generators:
                  g:
                    extends: %s
                    templates:
                      - { slot: single, template: t, target: t.txt }
                """.formatted(SampleProjectTemplates.class.getName()));
        TemplateSet set = load("set");
        List<String> overrides = set.getHelperOverrides();
        assertTrue(overrides.contains("helpers/b.js: function 'dup' overrides the one in helpers/a.js"), overrides.toString());
        assertTrue(overrides.contains("helpers/a.js: function 'upper' overrides the helper 'upper'"), overrides.toString());
        assertTrue(overrides.contains("helpers/a.js: function 'skipEntityRepository' overrides the helper 'skipEntityRepository'"), overrides.toString());
        assertTrue(overrides.contains("helpers/a.js: function 'mapType' overrides the helper 'mapType'"), overrides.toString());
        HandlebarsEngine engine = new HandlebarsEngine();
        engine.registerHelpers(set);
        assertEquals("b js:x js", engine.processInline("{{dup}} {{upper \"x\"}} {{mapType \"String\"}}", new HashMap<>()));
        set.getSource().close();
    }

    @Test
    void overrideOfGeneratorHelperWinsAtRegistration() throws IOException {
        write("set/helpers/a.js", "function generatorHelper() { return 'js'; }");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: helpers/a.js
                generators:
                  g: {}
                """);
        TemplateSet set = load("set");
        assertTrue(set.getHelperOverrides().isEmpty(), "generator helpers are unknown at load");
        HandlebarsEngine engine = new HandlebarsEngine();
        engine.getHandlebars().registerHelper("generatorHelper", (context, options) -> "java");
        engine.registerHelpers(set);
        assertEquals("js", engine.processInline("{{generatorHelper}}", new HashMap<>()));
        assertEquals(List.of("helpers/a.js: function 'generatorHelper' overrides the helper 'generatorHelper'"), set.getHelperOverrides());
    }

    @Test
    void sandboxLimitsFailCleanly() throws IOException {
        write("set/helpers/loop.js", """
                function spin() { while (true) {} }
                function deep(n) { return deep(n + 1); }
                function io() { return require('fs'); }
                function ok() { return 'ok'; }
                function mapNames(fields) { return Object.values(fields).map(f => f.name).join(','); }
                function write(model) { model.name = 'x'; return 'written'; }
                """);
        write("set/zenwave-templates.yml", """
                name: s
                helpers: helpers/loop.js
                generators:
                  g: {}
                """);
        TemplateSet set = load("set");
        HandlebarsEngine engine = new HandlebarsEngine();
        engine.registerHelpers(set);
        String spin = messages(assertThrows(RuntimeException.class, () -> engine.processInline("{{spin}}", Map.of())));
        assertTrue(spin.contains("JS helper 'spin' (helpers/loop.js): helpers/loop.js:1:") && spin.contains("sandbox limit"), spin);
        String deep = messages(assertThrows(RuntimeException.class, () -> engine.processInline("{{deep 1}}", Map.of())));
        assertTrue(deep.contains("RangeError"), deep);
        String io = messages(assertThrows(RuntimeException.class, () -> engine.processInline("{{io}}", Map.of())));
        assertTrue(io.contains("ReferenceError"), io);
        assertEquals("ok", engine.processInline("{{ok}}", Map.of()), "engine usable after failures");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("id", Map.of("name", "id"));
        fields.put("total", Map.of("name", "total"));
        assertEquals("id,total", engine.processInline("{{mapNames fields}}", new HashMap<>(Map.of("fields", fields))));
        String write = messages(assertThrows(RuntimeException.class, () -> engine.processInline("{{write fields}}", new HashMap<>(Map.of("fields", fields)))));
        assertTrue(write.contains("TypeError"), write);
    }

    @Test
    void checkReportsJsErrors() throws IOException {
        write("set/helpers/broken.js", "function broken( {");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: helpers/broken.js
                generators:
                  g: {}
                """);
        var errors = ScriptHelperEngine.check(List.of(new ScriptHelperEngine.Script("helpers/broken.js", "function broken( {")));
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).startsWith("helpers/broken.js:1:"), errors.toString());
        assertTrue(loadFails("set").getMessage().contains("helpers/broken.js:1:"));
    }

    private static String messages(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append(" | ");
        }
        return text.toString();
    }
}
