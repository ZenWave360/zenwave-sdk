package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.jsonrefparser.AuthenticationValue.AuthenticationType;
import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.options.PersistenceType;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin;

/**
 * The sample template set served over http by a local {@link HttpServer} requiring an auth header: remote sets have no
 * implicit overrides, so the served manifest overrides the inherited dtos package-info with an explicit entry.
 * (In this package to isolate the cache dir via {@link HttpTemplateSetSource#cacheDirOverride}.)
 */
class BackendApplicationRemoteTemplateSetTest {

    static final Path SET_FOLDER = Path.of("src/test/resources/template-sets/sample");
    static final String BASE = "src/main/java/io/zenwave360/example/core/";
    static final String TOKEN = "Bearer s3cr3t";
    static final String OVERRIDE_ENTRY = """
                  - slot: single
                    template: src/main/java/core/inbound/dtos/package-info.java.hbs
                    target: "src/main/java/{{asPackageFolder layout.inboundDtosPackage}}/package-info.java"
            """;

    @TempDir
    Path tempDir;

    HttpServer server;
    String manifest;
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void start() throws IOException {
        HttpTemplateSetSource.cacheDirOverride = tempDir.resolve("cache");
        manifest = Files.readString(SET_FOLDER.resolve("zenwave-templates.yml")).replace("\r\n", "\n");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sets/sample/", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        HttpTemplateSetSource.cacheDirOverride = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath().substring("/sets/sample/".length());
        boolean authorized = TOKEN.equals(exchange.getRequestHeaders().getFirst("Authorization"));
        requests.add((authorized ? "" : "401 ") + path);
        byte[] body = null;
        int status = 401;
        if (authorized) {
            Path file = SET_FOLDER.resolve(path).normalize();
            if (path.equals(TemplateSetSource.MANIFEST_FILE)) {
                body = manifest.getBytes(StandardCharsets.UTF_8);
            } else if (file.startsWith(SET_FOLDER) && Files.isRegularFile(file)) {
                body = Files.readAllBytes(file);
            }
            status = body != null ? 200 : 404;
        }
        exchange.sendResponseHeaders(status, body != null ? body.length : -1);
        try (OutputStream out = exchange.getResponseBody()) {
            if (body != null) {
                out.write(body);
            }
        }
    }

    private Plugin plugin(Path target, List<AuthenticationValue> authentication) {
        return new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl")
                .withTargetFolder(target.toString())
                .withOption("basePackage", "io.zenwave360.example")
                .withOption("persistence", PersistenceType.jpa)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("includeEmitEventsImplementation", false)
                .withOption("haltOnFailFormatting", false)
                .withOption("templates", "http://127.0.0.1:" + server.getAddress().getPort() + "/sets/sample/zenwave-templates.yml")
                .withOption("allowInsecureTemplates", true)
                .withAuthentication(authentication);
    }

    private static List<AuthenticationValue> auth() {
        return List.of(new AuthenticationValue("Authorization", TOKEN, AuthenticationType.HEADER).withUrlPattern(".*/sets/sample/.*"));
    }

    private static String read(Path target, String file) throws IOException {
        return Files.readString(target.resolve(file)).replace("\r\n", "\n");
    }

    @Test
    void remoteSetWithExplicitOverrideAndAuthHeader() throws Exception {
        manifest = manifest.stripTrailing() + "\n" + OVERRIDE_ENTRY;
        Path out = tempDir.resolve("out");
        new MainGenerator().generate(plugin(out, auth()));

        // explicit override entry: remote package-info template replaces the inherited one
        String packageInfo = read(out, BASE + "inbound/dtos/package-info.java");
        Assertions.assertTrue(packageInfo.contains("/** Generated by sample set. Inbound DTOs. */"), packageInfo);
        Assertions.assertTrue(packageInfo.contains("package io.zenwave360.example.core.inbound.dtos;"), packageInfo);
        // added entry with when = not skipEntityRepository, set + section options
        String doc = read(out, "docs/Customer.md");
        Assertions.assertTrue(doc.contains("owner: team-a") && doc.contains("Generated by sample set"), doc);
        Assertions.assertFalse(Files.exists(out.resolve("docs/Address.md")));
        // removed entry, inherited templates
        Assertions.assertFalse(Files.exists(out.resolve("src/test/resources/data.sql")));
        Assertions.assertTrue(Files.exists(out.resolve(BASE + "domain/Customer.java")));
        Assertions.assertTrue(read(out, BASE + "application/CustomerServiceImpl.java").contains("this.customerRepository = customerRepository;"));

        Assertions.assertTrue(requests.stream().noneMatch(r -> r.startsWith("401")), requests.toString());
        Assertions.assertTrue(requests.containsAll(List.of("zenwave-templates.yml", "templates/EntityDoc.md.hbs",
                "src/main/java/core/inbound/dtos/package-info.java.hbs")), requests.toString());
    }

    @Test
    void remoteSetWithoutExplicitOverrideKeepsInheritedTemplate() throws Exception {
        Path out = tempDir.resolve("no-override");
        new MainGenerator().generate(plugin(out, auth()));

        Assertions.assertFalse(read(out, BASE + "inbound/dtos/package-info.java").contains("Generated by sample set"), "no implicit override for remote sets");
        Assertions.assertTrue(read(out, "docs/Customer.md").contains("owner: team-a"));
        Assertions.assertFalse(requests.contains("src/main/java/core/inbound/dtos/package-info.java.hbs"), requests.toString());
    }

    @Test
    void remoteSetRejectedWithoutAuthHeader() {
        var e = Assertions.assertThrows(Exception.class, () -> new MainGenerator().generate(plugin(tempDir.resolve("unauthorized"), List.of())));
        Assertions.assertEquals(List.of("401 zenwave-templates.yml"), requests, String.valueOf(e));
        Assertions.assertFalse(Files.exists(tempDir.resolve("unauthorized/docs/Customer.md")));
    }
}
