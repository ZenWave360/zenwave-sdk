package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.plugins.ZdlProjectPlugin;
import io.zenwave360.sdk.utils.CliOutput;

/** {@code forEach} and {@code as} in the manifest (spec:flows/template-sets#ts-r1 to ts-r6). */
class TemplateSetForEachTest {

    private static final String OPENAPI_SET = "src/test/resources/template-sets/zdl-project-openapi";

    @TempDir
    Path tmp;

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private void write(String file, String content) throws IOException {
        Path path = tmp.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    /** A set with the entries of a {@code zdl-project} section, and its model. */
    private void set(String entries) throws IOException {
        write("set/zenwave-templates.yml", """
                name: pages
                helpers: [ zdl, naming, helpers/pages.js ]
                options:
                  color: { type: string, default: red }
                generators:
                  zdl-project:
                    templates:
                """ + entries.indent(6));
        write("set/helpers/pages.js", """
                let calls = 0;
                function pages(kind, zdl) { return Object.values(zdl.services).map(service => ({ kind, file: service.name + kind, service, calls: ++calls })); }
                function forms(service, zdl) { return Object.values(service.methods).map(method => ({ file: service.name + '.' + method.name })); }
                function nothing() { return null; }
                function none() { return []; }
                function text() { return 'abc'; }
                function number() { return 3; }
                function broken() { throw new Error('no pages today'); }
                """);
        write("set/page.hbs", "{{page.file}} of {{page.service.name}}, {{color}}, {{zdl.services.BService.name}}");
        write("set/el.hbs", "{{el.name}}{{el.file}}");
        write("app/model.zdl", """
                @aggregate entity A { code String }
                @aggregate entity B { code String }
                service AService for (A) {
                    createA(A) A | Late | Full
                    dropA(id)
                }
                service BService for (B) { createB(B) B | Late }
                """);
    }

    private void generate() throws Exception {
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(tmp.resolve("app/model.zdl").toString()).withTargetFolder(tmp.resolve("out").toString())
                .withOption("templates", tmp.resolve("set").toString()));
    }

    private List<String> files() throws IOException {
        if (!Files.exists(tmp.resolve("out"))) {
            return List.of();
        }
        try (var files = Files.walk(tmp.resolve("out"))) {
            return files.filter(Files::isRegularFile).map(f -> tmp.resolve("out").relativize(f).toString().replace('\\', '/')).sorted().toList();
        }
    }

    private String read(String file) throws IOException {
        return Files.readString(tmp.resolve("out").resolve(file));
    }

    private String check(Path set) throws Exception {
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", set.toString()));
        } finally {
            CliOutput.setStdout(null);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private String failedCheck(Path set) {
        assertThrows(ZenWaveException.class, () -> check(set));
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static String messages(Throwable e) {
        return Stream.iterate(e, t -> t != null, Throwable::getCause).map(String::valueOf).collect(Collectors.joining("\n"));
    }

    @Test
    void oneFileForEachElementOfAJsHelper() throws Exception {
        set("""
                - forEach: '{{pages "List" zdl}}'
                  as: page
                  template: page
                  target: 'pages/{{page.file}}.{{page.calls}}.txt'
                """);
        generate();
        // calls: the helper ran once, in the names phase and in the render phase alike
        assertEquals(List.of("pages/AServiceList.1.txt", "pages/BServiceList.2.txt"), files());
        assertEquals("AServiceList of AService, red, BService", read("pages/AServiceList.1.txt"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{{zdl.allErrors zdl}}         | Full.txt Late.txt",
            "{{zdl.entities}}              | A.txt B.txt",
            "{{ zdl.services.AService.methods }} | createA.txt dropA.txt",
            "{{pages \"x\" zdl}}           | AServicex.txt BServicex.txt",
            "{{nothing}}                   | ''",
            "{{none}}                      | ''",
            "{{zdl.nope}}                  | ''",
            "{{zdl.nope.more}}             | ''" })
    void lists(String forEach, String expected) throws Exception {
        set("- { forEach: '" + forEach + "', as: el, template: el, target: '{{el.name}}{{el.file}}.txt' }");
        generate();
        assertEquals(expected, String.join(" ", files()));
    }

    @Test
    void withSlotTheListIsOfEachThingOfTheSlot() throws Exception {
        set("- { slot: service, forEach: '{{forms service zdl}}', as: el, template: el, target: '{{service.name}}/{{el.file}}.txt' }");
        generate();
        assertEquals(List.of("AService/AService.createA.txt", "AService/AService.dropA.txt", "BService/BService.createB.txt"), files());
    }

    @Test
    void whenOverwriteAndRaw() throws Exception {
        set("""
                - { forEach: '{{zdl.entities}}', as: el, template: el, target: 'when/{{el.name}}.txt', when: '{{eq el.name "B"}}' }
                - { forEach: '{{zdl.entities}}', as: el, template: el, target: 'once/{{el.name}}.txt', overwrite: false }
                - { forEach: '{{zdl.entities}}', as: el, template: logo.txt, target: 'raw/{{el.name}}.txt', raw: true }
                """);
        write("set/logo.txt", "{{el.name}} as is");
        write("out/once/A.txt", "mine");
        generate();
        assertEquals(List.of("once/A.txt", "once/B.txt", "raw/A.txt", "raw/B.txt", "when/B.txt"), files());
        assertEquals("mine", read("once/A.txt"));
        assertEquals("B", read("once/B.txt"));
        assertEquals("{{el.name}} as is", read("raw/A.txt"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "{{text}} | forEach must return a list, it returned a string", "{{number}} | forEach must return a list, it returned a number",
            "{{broken}} | no pages today", "{{nohelper zdl}} | nohelper" })
    void valuesThatAreNotAList(String forEach, String problem) throws Exception {
        set("- { forEach: '" + forEach + "', as: el, template: el, target: '{{el}}.txt' }");
        var message = messages(assertThrows(Exception.class, this::generate));
        assertTrue(message.contains(problem) && message.contains("generators.zdl-project.templates[0].forEach"), message);
    }

    @Test
    void twoElementsWithTheSameFile() throws Exception {
        set("- { forEach: '{{zdl.entities}}', as: el, template: el, target: 'same.txt' }");
        var message = messages(assertThrows(Exception.class, this::generate));
        assertTrue(message.contains("generators.zdl-project.templates[0].target: two elements write the same file 'same.txt'"), message);
        assertEquals(List.of(), files());

        // also when the list is asked for each thing of a slot, or by two entries
        set("- { slot: service, forEach: '{{zdl.entities}}', as: el, template: el, target: '{{el.name}}.txt' }");
        message = messages(assertThrows(Exception.class, this::generate));
        assertTrue(message.contains("two elements write the same file 'A.txt'"), message);
        set("""
                - { forEach: '{{zdl.entities}}', as: el, template: el, target: '{{el.name}}.txt' }
                - { forEach: '{{zdl.entities}}', as: x, template: page, target: '{{x.name}}.txt' }
                """);
        message = messages(assertThrows(Exception.class, this::generate));
        assertTrue(message.contains("templates[1].target: two elements write the same file 'A.txt', the other one is of"), message);
    }

    @Test
    void openApiSlots() throws Exception {
        write("set/zenwave-templates.yml", """
                name: openapi
                generators:
                  zdl-project:
                    templates:
                      - { slot: openApiByService, forEach: '{{operations}}', as: el, template: el, target: '{{groupName}}/{{el.operationId}}.txt' }
                """);
        write("set/el.hbs", "{{el.operationId}}");
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(OPENAPI_SET + "/model.zdl").withTargetFolder(tmp.resolve("out").toString())
                .withOption("templates", tmp.resolve("set").toString()));
        assertTrue(files().containsAll(List.of("CustomerService/createCustomer.txt", "CustomerService/getCustomer.txt")), files().toString());
        assertEquals("getCustomer", read("CustomerService/getCustomer.txt"));
    }

    @Test
    void checkShowsTheExpression() throws Exception {
        set("""
                - { forEach: '{{broken}}', as: page, template: page, target: '{{page.file}}.txt' }
                - { slot: service, template: page, target: '{{service.name}}.txt' }
                """);
        var output = check(tmp.resolve("set"));
        assertTrue(output.contains("{{broken}} as page") && output.contains("| forEach") && output.trim().endsWith("OK"), output);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "forEach: '{{zdl.entities}}'                          | templates[0].as",
            "slot: single, as: el                                 | templates[0].forEach: required with 'as'",
            "forEach: '{{zdl.entities}}', as: my-el               | 'my-el' is not a name",
            "forEach: '{{zdl.entities}}', as: 2el                 | '2el' is not a name",
            "forEach: '{{zdl.entities}}', as: zdl                 | 'zdl' hides the key",
            "forEach: '{{zdl.entities}}', as: layout              | 'layout' hides the key",
            "slot: service, forEach: '{{zdl.entities}}', as: service | 'service' hides the key 'service' of slot 'service'",
            "forEach: '{{zdl.entities}}', as: color               | 'color' hides the option",
            "forEach: 'zdl.entities', as: el                      | must be exactly one {{...}} expression",
            "forEach: '{{a}}{{b}}', as: el                        | must be exactly one {{...}} expression",
            "forEach: 'x {{a}}', as: el                           | must be exactly one {{...}} expression",
            "forEach: '{{#if a}}b{{/if}}', as: el                 | must be exactly one {{...}} expression",
            "forEach: '{{pages \"x}}', as: el                     | templates[0].forEach",
            "forEach: '{{pages (x}}', as: el                      | templates[0].forEach",
            "template: el                                         | templates[0].slot" })
    void invalidEntries(String keys, String problem) throws Exception {
        set("- { " + keys + (keys.contains("template:") ? "" : ", template: el") + ", target: 'a.txt' }");
        var output = failedCheck(tmp.resolve("set"));
        assertTrue(output.contains(problem), output);
        // and before generating
        var message = messages(assertThrows(Exception.class, this::generate));
        assertTrue(message.contains(problem), message);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "slot: common, " })
    void notInASectionOfAsyncapi(String slot) throws Exception {
        write("set/zenwave-templates.yml", """
                name: asyncapi
                generators:
                  asyncapi-set-test:
                    templates:
                      - { %sforEach: '{{zdl.entities}}', as: el, template: el, target: '{{el.name}}.txt' }
                """.formatted(slot));
        write("set/el.hbs", "x");
        var loader = TemplateSetLoader.forSource(TemplateSetSource.folder(tmp.resolve("set"))).section("asyncapi-set-test")
                .kind(new AsyncapiTemplatesKind(AsyncapiTemplateSetTest.BASE_FOLDER));
        var message = assertThrows(TemplateSetException.class, loader::load).getMessage();
        assertTrue(message.contains("templates[0].forEach: only in sections that read a ZDL"), message);
        assertFalse(message.contains("unknown slot"), message);
    }
}
