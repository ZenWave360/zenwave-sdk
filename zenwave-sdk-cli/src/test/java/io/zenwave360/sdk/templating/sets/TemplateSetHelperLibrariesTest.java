package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ZDLProcessor;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.ScriptHelperEngine;
import io.zenwave360.sdk.templating.libraries.HelperLibraries;
import io.zenwave360.sdk.templating.libraries.HelperLibrary;
import io.zenwave360.sdk.templating.libraries.JavaHelperLibrary;
import io.zenwave360.sdk.templating.libraries.NamingHelperLibrary;
import io.zenwave360.sdk.templating.libraries.ZdlHelperLibrary;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.NamingUtils;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import io.zenwave360.sdk.zdl.utils.ZDLJavaSignatureUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Helper libraries ({@code helpers:} ids) and the mixed {@code helpers:} list (top-level + section, later wins). */
class TemplateSetHelperLibrariesTest {

    @TempDir
    Path tmp;

    private void write(String file, String content) throws IOException {
        Path path = tmp.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private TemplateSet load(String section) {
        return TemplateSetLoader.forSource(TemplateSetSource.folder(tmp.resolve("set"))).section(section).load();
    }

    private static HandlebarsEngine engine(TemplateSet set) {
        HandlebarsEngine engine = new HandlebarsEngine();
        set.getTemplates().getTemplateHelpers(null).forEach(engine::registerHelpers);
        return engine;
    }

    private static String render(TemplateSet set, String target, Map<String, Object> model) {
        var input = set.getTemplates().singleTemplates.stream().filter(t -> t.getTargetFile().equals(target)).findFirst().orElseThrow();
        return engine(set).processTemplate(new HashMap<>(model), input).getContent();
    }

    static final Map<String, Object> MODEL = Map.of("name", "CustomerOrder", "field", Map.of("name", "notes", "type", "TextBlob"));

    private void writeMixedSet() throws IOException {
        write("set/helpers/top.js", """
                function upper(s) { return 'top:' + s; }
                function layer() { return 'top'; }
                function viaJs(field) { return helpers.java.javaType(field); }
                function instance(n) { return helpers.naming.asInstanceName(n); }
                """);
        write("set/helpers/section.js", """
                function layer() { return 'section'; }
                function upper(s) { return 'section:' + s; }
                helpers.java.javaType = function (field) { return 'Js' + field.type + (this && this.name ? '@' + this.name : ''); };
                """);
        write("set/a.hbs", """
                {{upper "x"}} {{layer}} {{java.javaType field}} {{viaJs field}} {{naming.asInstanceName name}} {{instance name}} {{java.fieldType field "P" "S"}}""");
        write("set/inline.hbs", """
                {{{{js}}}}
                function layer() { return 'inline'; }
                {{{{/js}}}}
                {{layer}} {{upper "y"}}""");
        write("set/b.hbs", "{{layer}} {{naming.kebabCase name}} {{upper \"z\"}}");
        write("set/zenwave-templates.yml", """
                name: mixed
                helpers: [ naming, helpers/top.js ]
                generators:
                  g1:
                    helpers: [ java, helpers/section.js ]
                    templates:
                      - { slot: single, template: a, target: a.txt }
                      - { slot: single, template: inline, target: inline.txt }
                  g2:
                    templates:
                      - { slot: single, template: b, target: b.txt }
                """);
    }

    @Test
    void mixedListTopLevelThenSectionLaterWins() throws IOException {
        writeMixedSet();
        TemplateSet g1 = load("g1");
        assertEquals(List.of("naming", "java"), g1.getHelperLibraries().stream().map(HelperLibrary::id).toList());
        assertEquals(List.of("helpers/top.js", "helpers/section.js"), g1.getHelperScripts().stream().map(ScriptHelperEngine.Script::name).toList());
        // built-in upper < top.js < section.js; java.javaType overridden by section.js, seen from the template and from top.js (call time)
        assertEquals("section:x section JsTextBlob@CustomerOrder JsTextBlob customerOrder customerOrder PStringS", render(g1, "a.txt", MODEL));
        assertEquals("inline section:y", render(g1, "inline.txt", MODEL), "inline block wins over set helpers");
        List<String> overrides = g1.getHelperOverrides();
        assertTrue(overrides.contains("helpers/section.js: function 'upper' overrides the helper 'upper'"), overrides.toString());
        assertTrue(overrides.contains("helpers/section.js: function 'layer' overrides the one in helpers/top.js"), overrides.toString());
        assertTrue(overrides.contains("helpers/section.js: function 'upper' overrides the one in helpers/top.js"), overrides.toString());
        assertTrue(overrides.contains("helpers/section.js: overrides library function java.javaType"), overrides.toString());
        assertTrue(overrides.contains("inline.hbs: {{{{js}}}} function 'layer' overrides the helper 'layer' in this template"), overrides.toString());
        g1.getSource().close();

        TemplateSet g2 = load("g2");
        assertEquals(List.of("naming"), g2.getHelperLibraries().stream().map(HelperLibrary::id).toList());
        assertEquals("top customer-order top:z", render(g2, "b.txt", MODEL), "section helpers apply to their section only");
        g2.getSource().close();
    }

    @Test
    void libraryNotRegisteredWhenNotListed() throws IOException {
        writeMixedSet();
        TemplateSet g2 = load("g2");
        HandlebarsEngine engine = engine(g2);
        assertNull(engine.getHandlebars().helper("java.javaType"));
        assertNotNull(engine.getHandlebars().helper("naming.asInstanceName"));
        assertNull(engine.getHandlebars().helper("java_javaType"), "dotted names only");
        g2.getSource().close();

        var js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", "function has() { return typeof helpers.java + '/' + typeof helpers.naming; }")),
                List.of(new NamingHelperLibrary()));
        HandlebarsEngine plain = new HandlebarsEngine();
        plain.getHandlebars().registerHelper("has", js.helper("has"));
        assertEquals("undefined/object", plain.processInline("{{has}}", new HashMap<>()));
    }

    @Test
    void unknownLibraryAndFunctionNamedLikeLibraryAreErrors() throws IOException {
        write("set/helpers/a.js", "function java() { return 1; }");
        write("set/b.hbs", "{{{{js}}}}\nfunction naming() { return 1; }\n{{{{/js}}}}");
        write("set/zenwave-templates.yml", """
                name: s
                helpers: [ java, naming, nope, helpers/a.js ]
                generators:
                  g:
                    helpers: zdl2
                    templates:
                      - { slot: single, template: b, target: b.txt }
                """);
        var e = assertThrows(TemplateSetException.class, () -> load("g"));
        String message = e.getMessage();
        assertTrue(message.contains("helpers[2]: unknown helper library 'nope' (available: "), message);
        assertTrue(message.contains("generators.g.helpers: unknown helper library 'zdl2'"), message);
        assertTrue(message.contains("helpers/a.js: function 'java' is named like the helper library 'java': rename it"), message);
        assertTrue(message.contains("b.hbs: {{{{js}}}} block: b.hbs: function 'naming' is named like the helper library 'naming'"), message);
    }

    @Test
    void thirdPartyLibraryFromServiceLoader() throws IOException {
        assertTrue(HelperLibraries.available().keySet().containsAll(List.of("zdl", "naming", "java", "quarkusTest")), HelperLibraries.available().keySet().toString());
        write("set/t.hbs", "{{quarkusTest.restPath \"/orders\"}} {{q \"/x\"}}");
        write("set/helpers/q.js", "function q(p) { return helpers.quarkusTest.restPath(p); }");
        write("set/zenwave-templates.yml", """
                name: s
                generators:
                  g:
                    helpers: [ quarkusTest, helpers/q.js ]
                    templates:
                      - { slot: single, template: t, target: t.txt }
                """);
        TemplateSet set = load("g");
        assertEquals("/api/orders /api/x", render(set, "t.txt", Map.of()));
        set.getSource().close();
    }

    @Test
    void wrongArgumentCountIsAClearError() throws IOException {
        var js = ScriptHelperEngine.load(List.of(), List.of(new JavaHelperLibrary()));
        HandlebarsEngine engine = new HandlebarsEngine();
        engine.getHandlebars().registerHelper("java.fieldType", js.libraryHelper("java", "fieldType"));
        var e = assertThrows(RuntimeException.class, () -> engine.processInline("{{java.fieldType}}", new HashMap<>()));
        String text = e.getMessage() + (e.getCause() != null ? e.getCause().getMessage() : "");
        assertTrue(text.contains("java.fieldType(field, prefix?, suffix?): expected 1..3 arguments, got 0"), text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> zdl(String resource) throws IOException {
        Map<String, Object> model = new ZDLParser().withZdlFile(resource).parse();
        return (Map<String, Object>) new ZDLProcessor().process(model).get("zdl");
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void curatedFunctionsMatchTheUtils() throws IOException {
        var zdl = zdl("classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl");
        var naturalIds = zdl("classpath:io/zenwave360/sdk/resources/zdl/natural-ids.zdl");
        var js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function signature(method) { return helpers.java.methodParametersSignature('String', method, this.zdl); }
                function repo(entity) { return helpers.java.naturalIdsRepoMethodSignature(entity); }
                function idNames(entity) { return helpers.zdl.naturalIdFields(entity).map(f => f.name).join(','); }
                function path(entity) { return helpers.zdl.jsonPath(entity, '$.name'); }
                """)), List.of(new ZdlHelperLibrary(), new NamingHelperLibrary(), new JavaHelperLibrary()));
        HandlebarsEngine engine = new HandlebarsEngine();
        js.libraries().forEach(library -> library.functions().forEach(f -> engine.getHandlebars().registerHelper(library.id() + "." + f.name(),
                js.libraryHelper(library.id(), f.name()))));
        js.helperNames().keySet().forEach(name -> engine.getHandlebars().registerHelper(name, js.helper(name)));

        Map method = JSONPath.get(zdl, "$.services.CustomerService.methods.updateCustomer");
        Map customer = JSONPath.get(naturalIds, "$.entities.Customer");
        Map field = JSONPath.get(zdl, "$.entities.Customer.fields.addresses");
        Map<String, Object> model = new HashMap<>(Map.of("zdl", zdl, "method", method, "customer", customer, "field", field));

        assertEquals(ZDLJavaSignatureUtils.methodParametersSignature("String", method, zdl), engine.processInline("{{{java.methodParametersSignature 'String' method zdl}}}", model));
        assertEquals("String id, CustomerInput input", engine.processInline("{{{signature method}}}", model));
        assertEquals(ZDLJavaSignatureUtils.methodReturnType(method), engine.processInline("{{{java.methodReturnType method}}}", model));
        assertEquals(ZDLJavaSignatureUtils.fieldType(field, "", "Dto"), engine.processInline("{{{java.fieldType field '' 'Dto'}}}", model));
        assertEquals(ZDLJavaSignatureUtils.naturalIdsRepoMethodSignature(customer), engine.processInline("{{{repo customer}}}", model));
        assertEquals(String.join(",", ((List<Map>) ZDLFindUtils.naturalIdFields(customer)).stream().map(f -> (String) f.get("name")).toList()),
                engine.processInline("{{idNames customer}}", model));
        assertEquals("customerId,anotherId", engine.processInline("{{idNames customer}}", model));
        assertEquals("Customer", engine.processInline("{{path customer}} ", model).trim());
        assertEquals(NamingUtils.asInstanceName("CustomerAddress"), engine.processInline("{{naming.asInstanceName 'CustomerAddress'}}", model));
        assertEquals(String.valueOf(ZDLFindUtils.isAggregateRoot(zdl, "Customer")), engine.processInline("{{zdl.isAggregateRoot 'Customer' zdl}}", model));
        assertEquals(ZDLFindUtils.methodEventsFlatList(method).toString(), engine.processInline("{{zdl.methodEvents method}}", model));
    }

    @Test
    void librariesLiveUnderHelpersNotAsGlobals() throws IOException {
        // a parameter named like a library (zdl, the model) does not hide it
        var js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function title(zdl) { return helpers.zdl.jsonPath(zdl, '$.title') + '/' + typeof helpers.naming + '/' + typeof naming; }
                """)), List.of(new ZdlHelperLibrary(), new NamingHelperLibrary()));
        HandlebarsEngine engine = new HandlebarsEngine();
        engine.getHandlebars().registerHelper("title", js.helper("title"));
        assertEquals("Shop/object/undefined", engine.processInline("{{title zdl}}", Map.of("zdl", Map.of("title", "Shop"))));
    }

    @Test
    void helpersIsReserved() {
        var libraries = List.<HelperLibrary>of(new NamingHelperLibrary());
        var function = ScriptHelperEngine.check(List.of(new ScriptHelperEngine.Script("a.js", "function helpers() { return 1; }")), libraries);
        assertTrue(function.toString().contains("a.js: function 'helpers' uses the reserved name 'helpers'"), function.toString());
        var global = ScriptHelperEngine.check(List.of(new ScriptHelperEngine.Script("b.js", "helpers = {};")), libraries);
        assertTrue(global.toString().contains("b.js: replaces the reserved global 'helpers'"), global.toString());
        var js = ScriptHelperEngine.load(List.of(), libraries);
        var e = assertThrows(ScriptHelperEngine.ScriptHelperException.class,
                () -> js.inlineHelpers(new ScriptHelperEngine.Script("c.hbs", "function helpers() { return 1; }")));
        assertTrue(e.getMessage().contains("c.hbs: function 'helpers' uses the reserved name 'helpers'"), e.getMessage());
    }

    @Test
    void bareLibraryGlobalGetsAHint() {
        var problems = ScriptHelperEngine.check(List.of(new ScriptHelperEngine.Script("a.js", "var n = naming.plural('order');")),
                List.of(new NamingHelperLibrary()));
        assertTrue(problems.toString().contains("naming is not defined (helper libraries are not globals: use helpers.naming.<function>"),
                problems.toString());
        var other = ScriptHelperEngine.check(List.of(new ScriptHelperEngine.Script("b.js", "var n = nope.plural('order');")), List.of());
        assertTrue(other.toString().contains("nope is not defined") && !other.toString().contains("helper libraries"), other.toString());
    }

    @Test
    void zdlCommandResultFunctions() throws IOException {
        var zdl = zdl("classpath:io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl");
        var js = ScriptHelperEngine.load(List.of(new ScriptHelperEngine.Script("t.js", """
                function handlerNames(zdl) { return helpers.zdl.errorHandlers(zdl).map(e => e.name + ':' + e.status).join(','); }
                """)), List.of(new ZdlHelperLibrary()));
        HandlebarsEngine engine = new HandlebarsEngine();
        js.libraries().forEach(library -> library.functions().forEach(f -> engine.getHandlebars().registerHelper(library.id() + "." + f.name(),
                js.libraryHelper(library.id(), f.name()))));
        engine.getHandlebars().registerHelper("handlerNames", js.helper("handlerNames"));
        Map<String, Object> model = new HashMap<>(Map.of("zdl", zdl, "method", JSONPath.get(zdl, "$.services.PaymentService.methods.voidPayment")));
        assertEquals("VoidFailed:409,PaymentNotFound:404,NotCancellable:422", engine.processInline("{{handlerNames zdl}}", model));
        assertEquals("yes", engine.processInline("{{#if (zdl.errorHandlers zdl)}}yes{{/if}}", model));
        assertEquals("409 false", engine.processInline("{{zdl.errorHttpStatus method 'VoidFailed'}} {{zdl.isBlobReturnType method}}", model));
    }
}
