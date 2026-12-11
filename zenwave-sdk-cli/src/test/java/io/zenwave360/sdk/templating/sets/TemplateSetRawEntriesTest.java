package io.zenwave360.sdk.templating.sets;

import com.sun.net.httpserver.HttpServer;
import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.TemplateSetCheckPlugin;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.CliOutput;
import io.zenwave360.sdk.writers.TemplateFileWriter;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Manifest entries with {@code raw: true}: copied verbatim (bytes), target/when still rendered, never formatted. */
class TemplateSetRawEntriesTest {

    static final String TEXT = "Hello {{name}} {{#if x}}\r\n{{{{js}}}}return 1;{{{{/js}}}}\n";
    static final byte[] BINARY = new byte[256];
    static {
        for (int i = 0; i < BINARY.length; i++) {
            BINARY[i] = (byte) i;
        }
    }

    static final String MANIFEST = """
            name: raw
            generators:
              g:
                templates:
                  - { slot: single, template: files/verbatim.txt, target: "out/{{name}}.txt", raw: true }
                  - { slot: single, template: files/logo.png, target: "assets/{{name}}.png", raw: true }
                  - { slot: single, template: files/Broken.hbs, target: Broken.hbs, raw: true }
                  - { slot: single, template: files/verbatim.txt, target: skipped.txt, when: "{{flag}}", raw: true }
                  - { slot: single, template: files/verbatim.txt, target: Keep.java, overwrite: false, raw: true }
            """;

    @TempDir
    Path tempDir;

    private Path folderSet() throws IOException {
        Path set = tempDir.resolve("raw-set");
        Files.createDirectories(set.resolve("files"));
        Files.writeString(set.resolve("zenwave-templates.yml"), MANIFEST);
        Files.write(set.resolve("files/verbatim.txt"), TEXT.getBytes(StandardCharsets.UTF_8));
        Files.write(set.resolve("files/logo.png"), BINARY);
        Files.writeString(set.resolve("files/Broken.hbs"), "{{#if}} never closed {{{{js}}}}");
        return set;
    }

    private static Map<String, TemplateOutput> render(TemplateSet set) {
        ProjectTemplates templates = set.getTemplates();
        HandlebarsEngine engine = new HandlebarsEngine();
        templates.getTemplateHelpers(null).forEach(engine::registerHelpers);
        Map<String, Object> model = new HashMap<>(Map.of("name", "n", "flag", false));
        Map<String, TemplateOutput> outputs = new LinkedHashMap<>();
        engine.processTemplates(model, templates.singleTemplates).forEach(o -> outputs.put(o.getTargetFile(), o));
        return outputs;
    }

    private static void assertRawOutputs(Map<String, TemplateOutput> outputs) {
        assertEquals(List.of("out/n.txt", "assets/n.png", "Broken.hbs", "Keep.java"), List.copyOf(outputs.keySet()), "target rendered, when=false skipped");
        outputs.values().forEach(o -> assertTrue(o.isRaw() && o.getMimeType() == null, o.getTargetFile() + " raw, no format"));
        assertArrayEquals(TEXT.getBytes(StandardCharsets.UTF_8), outputs.get("out/n.txt").getBytes(), "{{ copied verbatim, CRLF kept");
        assertEquals(TEXT, outputs.get("out/n.txt").getContent());
        assertArrayEquals(BINARY, outputs.get("assets/n.png").getBytes(), "binary bytes 0x00-0xFF identical");
    }

    @Test
    void folderSetCopiesBytesVerbatim() throws IOException {
        TemplateSet set = TemplateSetLoader.forSource(TemplateSetSource.folder(folderSet())).load();
        TemplateInput keep = set.getTemplates().singleTemplates.get(4);
        assertTrue(keep.isRaw() && keep.isSkipOverwrite());
        assertNull(keep.getMimeType(), "Keep.java not formatted");
        assertEquals("files/logo.png", set.getEntries().get(1).templateLocation(), "exact path, no .hbs");
        assertTrue(set.getEntries().get(1).raw());
        assertRawOutputs(render(set));
    }

    @Test
    void fileWriterWritesBytesAndHonorsOverwrite() throws IOException {
        TemplateSet set = TemplateSetLoader.forSource(TemplateSetSource.folder(folderSet())).load();
        Path target = tempDir.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("Keep.java"), "existing");
        new TemplateFileWriter().withTargetFolder(target.toFile()).write(List.copyOf(render(set).values()));
        assertArrayEquals(TEXT.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(target.resolve("out/n.txt")));
        assertArrayEquals(BINARY, Files.readAllBytes(target.resolve("assets/n.png")));
        assertEquals("existing", Files.readString(target.resolve("Keep.java")), "overwrite: false keeps existing file");
        assertFalse(Files.exists(target.resolve("skipped.txt")));
    }

    @Test
    void zipSet() throws IOException {
        Path zip = tempDir.resolve("raw.zip");
        MainGeneratorTemplateSetTest.zip(folderSet(), zip, "raw/");
        try (TemplateSetSource source = TemplateSetSource.zip(zip)) {
            assertRawOutputs(render(TemplateSetLoader.forSource(source).load()));
        }
    }

    @Test
    void classpathSet() throws IOException {
        TemplateSet set = TemplateSetLoader.forSource(TemplateSetSource.classpath("classpath:/template-sets/raw")).load();
        Map<String, TemplateOutput> outputs = render(set);
        assertArrayEquals(BINARY, outputs.get("assets/n.png").getBytes());
        assertEquals("verbatim {{name}}\n", outputs.get("out/n.txt").getContent().replace("\r\n", "\n"));
    }

    @Test
    void remoteSetFetchesBytes() throws IOException {
        Map<String, byte[]> files = new ConcurrentHashMap<>();
        Path set = folderSet();
        for (String file : List.of("zenwave-templates.yml", "files/verbatim.txt", "files/logo.png", "files/Broken.hbs")) {
            files.put("/set/" + file, Files.readAllBytes(set.resolve(file)));
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = files.get(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                if (body != null) {
                    out.write(body);
                }
            }
        });
        server.start();
        HttpTemplateSetSource.cacheDirOverride = tempDir.resolve("cache");
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/set/";
            TemplateSetSource source = TemplateSetSource.http(url, List.of(), Map.of(HttpTemplateSetSource.ALLOW_INSECURE_OPTION, "true"));
            assertRawOutputs(render(TemplateSetLoader.forSource(source).load()));
        } finally {
            HttpTemplateSetSource.cacheDirOverride = null;
            server.stop(0);
        }
    }

    @Test
    void validation() throws IOException {
        Path set = folderSet();
        Files.delete(set.resolve("files/Broken.hbs")); // not a raw entry here: would be JS checked
        Files.writeString(set.resolve("files/only-hbs.txt.hbs"), "x");
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: raw
                generators:
                  g:
                    templates:
                      - { slot: single, template: files/missing.bin, target: a, raw: true }
                      - { slot: single, template: files/only-hbs.txt, target: b, raw: true }
                """);
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(set)).load());
        assertEquals(2, e.getErrors().size(), e.getMessage());
        assertTrue(e.getErrors().get(0).contains("templates[0].template: raw template not found: 'files/missing.bin'"), e.getMessage());
        assertTrue(e.getErrors().get(1).contains("raw template not found: 'files/only-hbs.txt'"), "no .hbs appended: " + e.getMessage());

        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: raw
                generators:
                  g:
                    templates:
                      - { slot: single, template: files/verbatim.txt, target: a.java, raw: true, format: java }
                      - { slot: single, template: files/verbatim.txt, target: b, raw: "yes" }
                """);
        var parse = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(set)).load());
        assertTrue(parse.getMessage().contains("templates[0].format: not allowed with raw: true"), parse.getMessage());
        assertTrue(parse.getMessage().contains("templates[1].raw: must be a boolean"), parse.getMessage());
    }

    @Test
    void templateSetCheckSkipsRawFiles() throws Exception {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", folderSet() + "#g"));
        } finally {
            CliOutput.setStdout(null);
        }
        String output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("files/Broken.hbs") && output.contains("set, raw"), output);
        assertTrue(output.trim().endsWith("OK"), "raw Broken.hbs neither compiled nor JS checked: " + output);
    }
}
