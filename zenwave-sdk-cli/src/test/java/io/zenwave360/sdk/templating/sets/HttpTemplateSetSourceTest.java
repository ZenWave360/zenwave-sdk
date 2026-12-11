package io.zenwave360.sdk.templating.sets;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.jsonrefparser.AuthenticationValue.AuthenticationType;
import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.templating.sets.MainGeneratorTemplateSetTest.SetTestGenerator;
import io.zenwave360.sdk.templating.sets.MainGeneratorTemplateSetTest.SetTestPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Remote template sets ({@link HttpTemplateSetSource}) against a localhost {@link HttpServer}. */
class HttpTemplateSetSourceTest {

    record Request(String method, String path, String query, String token, String other, String ifNoneMatch, int status) {}

    @TempDir
    Path cacheDir;

    HttpServer server;
    final Map<String, String> files = new ConcurrentHashMap<>();
    final List<Request> requests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void start() throws IOException {
        HttpTemplateSetSource.cacheDirOverride = cacheDir;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        HttpTemplateSetSource.cacheDirOverride = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String content = files.get(path);
        String etag = content == null ? null : "\"" + Integer.toHexString(content.hashCode()) + "\"";
        String ifNoneMatch = exchange.getRequestHeaders().getFirst("If-None-Match");
        int status = content == null ? 404 : etag.equals(ifNoneMatch) ? 304 : 200;
        requests.add(new Request(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("X-Token"), exchange.getRequestHeaders().getFirst("X-Other"), ifNoneMatch, status));
        if (etag != null) {
            exchange.getResponseHeaders().add("ETag", etag);
        }
        byte[] body = status == 200 ? content.getBytes(StandardCharsets.UTF_8) : new byte[0];
        exchange.sendResponseHeaders(status, status == 200 ? body.length : -1);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    HttpTemplateSetSource source(String url, Map<String, ?> options) {
        return source(url, List.of(), options);
    }

    HttpTemplateSetSource source(String url, List<AuthenticationValue> authentication, Map<String, ?> options) {
        var allOptions = new java.util.HashMap<String, Object>(options);
        allOptions.putIfAbsent(HttpTemplateSetSource.ALLOW_INSECURE_OPTION, true);
        return HttpTemplateSetSource.of(url, authentication, allOptions);
    }

    List<String> paths() {
        synchronized (requests) {
            return requests.stream().map(Request::path).toList();
        }
    }

    @Test
    void baseUrlFormsAndRelativeFiles() throws IOException {
        files.put("/sets/s1/zenwave-templates.yml", "name: s1");
        files.put("/sets/s1/templates/a.hbs", "A");
        files.put("/sets/s1/my-manifest.yml", "name: other");

        var byManifest = source(url("/sets/s1/zenwave-templates.yml"), Map.of());
        assertEquals("name: s1", byManifest.readManifest());
        assertEquals("A", byManifest.readString("templates/a.hbs"));
        assertEquals("A", byManifest.readString("./templates/x/../a.hbs"));

        var byDirectory = source(url("/sets/s1/"), Map.of());
        assertEquals(url("/sets/s1/zenwave-templates.yml"), byDirectory.getDescription());
        assertEquals("name: s1", byDirectory.readManifest());
        assertEquals("A", byDirectory.readString("templates/a.hbs"));

        assertEquals("name: other", source(url("/sets/s1/my-manifest.yml"), Map.of()).readManifest(), "any manifest URL");

        var referenced = TemplateSetReference.parse(url("/sets/s1/#my-section"), null).orElseThrow();
        assertEquals("my-section", referenced.section());
        try (var source = referenced.openSource(List.of(), Map.of(HttpTemplateSetSource.ALLOW_INSECURE_OPTION, "true"))) {
            assertEquals("name: s1", source.readManifest());
        }
        assertFalse(paths().stream().anyMatch(p -> p.contains("#") || p.contains("my-section")), "fragment never sent");
    }

    @Test
    void noListingNoImplicitOverride() {
        var source = source(url("/s/"), Map.of());
        assertFalse(source.supportsImplicitOverride());
        assertThrows(UnsupportedOperationException.class, () -> source.list(""));
    }

    @Test
    void escapingPathsRejectedWithoutRequests() {
        files.put("/secret.txt", "secret");
        var source = source(url("/sets/s1/"), Map.of());
        for (String path : List.of("../secret.txt", "a/../../secret.txt", "/secret.txt", "http://evil.example/x.hbs", "https:x.hbs", "C:/x.hbs", "")) {
            assertFalse(source.exists(path), path);
            assertThrows(IOException.class, () -> source.open(path), path);
        }
        assertTrue(requests.isEmpty(), "no request: " + requests);
    }

    @Test
    void notFoundIsAbsentAndNegativeCached() throws IOException {
        var source = source(url("/s/"), Map.of());
        assertFalse(source.exists("partials/missing.hbs"));
        assertFalse(source.exists("partials/missing.hbs"));
        var e = assertThrows(FileNotFoundException.class, () -> source.open("partials/missing.hbs"));
        assertTrue(e.getMessage().contains(url("/s/partials/missing.hbs")), e.getMessage());
        assertEquals(List.of("/s/partials/missing.hbs"), paths(), "one request for the run");
    }

    @Test
    void serverErrorsSurfaceOnOpenWithUrl() {
        server.removeContext("/");
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        var source = source(url("/s/"), Map.of());
        assertTrue(source.exists("a.hbs"), "not known to be absent");
        var e = assertThrows(IOException.class, () -> source.open("a.hbs"));
        assertTrue(e.getMessage().contains("500") && e.getMessage().contains(url("/s/a.hbs")), e.getMessage());
    }

    @Test
    void remoteIncludesUseThePluginAuthentication() throws IOException {
        files.put("/private/zenwave-templates.yml", "name: private");
        files.put("/private/hello.hbs", "hello");
        Path root = cacheDir.resolve("root");
        java.nio.file.Files.createDirectories(root);
        java.nio.file.Files.writeString(root.resolve("zenwave-templates.yml"), """
                name: main
                include: [ "%s" ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: hello, target: "out/hello.txt" }
                """.formatted(url("/private/")));
        var auth = List.of(new AuthenticationValue("X-Token", "secret", AuthenticationType.HEADER).withUrlPattern(".*/private/.*"));
        TemplateSet set = TemplateSetLoader.forSource(TemplateSetSource.folder(root))
                .authentication(auth)
                .options(Map.of(HttpTemplateSetSource.ALLOW_INSECURE_OPTION, true))
                .load();
        try {
            assertEquals("include", set.getEntries().get(0).origin());
            synchronized (requests) {
                assertFalse(requests.isEmpty());
                requests.forEach(r -> assertEquals("secret", r.token(), r.path()));
            }
        } finally {
            set.getSource().close();
        }
    }

    @Test
    void authenticationByUrlPatternHeaderAndQuery() throws IOException {
        files.put("/sets/s1/zenwave-templates.yml", "name: s1");
        files.put("/other/zenwave-templates.yml", "name: other");
        var auth = List.of(
                new AuthenticationValue("X-Token", "secret", AuthenticationType.HEADER).withUrlPattern(".*/sets/.*"),
                new AuthenticationValue("X-Other", "nope", AuthenticationType.HEADER).withUrlPattern(".*/nowhere/.*"),
                new AuthenticationValue("access_token", "q&s", AuthenticationType.QUERY).withUrlPattern(".*/sets/.*"));
        source(url("/sets/s1/"), auth, Map.of()).readManifest();
        source(url("/other/"), auth, Map.of()).readManifest();
        assertEquals("secret", requests.get(0).token());
        assertNull(requests.get(0).other());
        assertEquals("access_token=q%26s", requests.get(0).query());
        assertNull(requests.get(1).token(), "pattern does not match");
        assertNull(requests.get(1).query());
    }

    @Test
    void etagRevalidationOfflineAndRefresh() throws IOException {
        files.put("/s/zenwave-templates.yml", "name: s1");
        files.put("/s/a.hbs", "A");
        assertEquals("A", source(url("/s/"), Map.of()).readString("a.hbs"));
        assertEquals(200, requests.get(0).status());

        // next run revalidates: 304 reuses the cache
        assertEquals("A", source(url("/s/"), Map.of()).readString("a.hbs"));
        assertEquals(304, requests.get(1).status());
        assertTrue(requests.get(1).ifNoneMatch() != null);

        // content changed on the server (moved branch): 200 with new content
        files.put("/s/a.hbs", "A2");
        assertEquals("A2", source(url("/s/"), Map.of()).readString("a.hbs"));
        assertEquals(200, requests.get(2).status());

        // offline: cache only, no requests; uncached files are absent
        server.stop(0);
        requests.clear();
        var offline = source(url("/s/"), Map.of(HttpTemplateSetSource.OFFLINE_OPTION, "true"));
        assertEquals("A2", offline.readString("a.hbs"));
        assertFalse(offline.exists("b.hbs"));
        var e = assertThrows(FileNotFoundException.class, () -> offline.readManifest());
        assertTrue(e.getMessage().contains("templatesOffline"), e.getMessage());
        assertTrue(requests.isEmpty());
    }

    @Test
    void refreshIgnoresCache() throws IOException {
        files.put("/s/a.hbs", "A");
        source(url("/s/"), Map.of()).readString("a.hbs");
        source(url("/s/"), Map.of(HttpTemplateSetSource.REFRESH_OPTION, true)).readString("a.hbs");
        assertNull(requests.get(1).ifNoneMatch());
        assertEquals(200, requests.get(1).status());
    }

    @Test
    void cachePartitionedByAuthenticationWithoutSecretsOnDisk() throws IOException {
        files.put("/s/a.hbs", "A");
        var alice = List.of(new AuthenticationValue("X-Token", "alice-secret", AuthenticationType.HEADER));
        var bob = List.of(new AuthenticationValue("access_token", "bob-secret", AuthenticationType.QUERY));
        assertEquals("A", source(url("/s/"), alice, Map.of()).readString("a.hbs"));
        assertEquals("A", source(url("/s/"), alice, Map.of()).readString("a.hbs"));
        assertTrue(requests.get(1).ifNoneMatch() != null, "same identity revalidates its cache");

        assertEquals("A", source(url("/s/"), bob, Map.of()).readString("a.hbs"));
        assertNull(requests.get(2).ifNoneMatch(), "other identity does not reuse alice's cache");
        assertEquals("A", source(url("/s/"), Map.of()).readString("a.hbs"));
        assertNull(requests.get(3).ifNoneMatch(), "anonymous does not reuse it either");

        server.stop(0);
        var offlineCarol = source(url("/s/"), List.of(new AuthenticationValue("X-Token", "carol", AuthenticationType.HEADER)),
                Map.of(HttpTemplateSetSource.OFFLINE_OPTION, "true"));
        assertFalse(offlineCarol.exists("a.hbs"), "offline: only the identity's own cache");
        assertEquals("A", source(url("/s/"), alice, Map.of(HttpTemplateSetSource.OFFLINE_OPTION, "true")).readString("a.hbs"));

        try (var cached = java.nio.file.Files.walk(cacheDir)) {
            for (Path file : cached.toList()) {
                String text = file.toString() + (java.nio.file.Files.isRegularFile(file) ? java.nio.file.Files.readString(file) : "");
                assertFalse(text.contains("alice-secret") || text.contains("bob-secret") || text.contains("access_token"), file.toString());
            }
        }
    }

    @Test
    void userInfoRejectedWithoutEchoingIt() {
        var e = assertThrows(TemplateSetException.class, () -> HttpTemplateSetSource.of("https://user:p4ssw0rd@example.com/sets/", List.of(), Map.of()));
        assertTrue(e.getMessage().contains("credentials in the URL"), e.getMessage());
        assertFalse(e.getMessage().contains("p4ssw0rd"), e.getMessage());
    }

    private static void assertNoSecret(Throwable e, String... secrets) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            for (String secret : secrets) {
                assertFalse(String.valueOf(t.getMessage()).contains(secret) || t.toString().contains(secret), "secret in " + t);
            }
        }
    }

    @Test
    void failingRequestsNeverExposeCredentials() throws Exception {
        List<String> queries = Collections.synchronizedList(new ArrayList<>());
        server.removeContext("/");
        server.createContext("/", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        var auth = List.of(new AuthenticationValue("access_token", "s3cr3t/q", AuthenticationType.QUERY),
                new AuthenticationValue("X-Token", "h3ad3r", AuthenticationType.HEADER));
        var source = source(url("/s/"), auth, Map.of());
        var e = assertThrows(IOException.class, () -> source.open("a.hbs"));
        assertTrue(e.getMessage().contains("500"), e.getMessage());
        assertEquals("access_token=s3cr3t%2Fq", queries.get(0), "credentials sent");
        assertNoSecret(e, "s3cr3t", "h3ad3r");

        // spec loading: user-info and query credentials redacted from messages and cause chains
        var loader = new io.zenwave360.sdk.parsers.SpecResourceLoader().withAuthentication(auth);
        String withUserInfo = url("/missing.yml").replace("http://", "http://user:p4ssw0rd@");
        var remote = assertThrows(IOException.class, () -> loader.loadRemote(java.net.URI.create(withUserInfo), null, null));
        assertNoSecret(remote, "p4ssw0rd", "s3cr3t");
        var load = assertThrows(IOException.class, () -> loader.load(withUserInfo + "?access_token=s3cr3t/q"));
        assertTrue(load.getMessage() != null && load.getMessage().contains("***"), load.getMessage());
        assertNoSecret(load, "p4ssw0rd", "s3cr3t");

        // closed port: connection errors are sanitized too
        var closed = assertThrows(IOException.class, () -> loader.loadRemote(java.net.URI.create("http://user:p4ssw0rd@127.0.0.1:1/x.yml"), null, null));
        assertNoSecret(closed, "p4ssw0rd", "s3cr3t");
    }

    @Test
    void parallelPrefetch() {
        for (int i = 0; i < 20; i++) {
            files.put("/s/t" + i + ".hbs", "T" + i);
        }
        var source = source(url("/s/"), Map.of());
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            paths.add("t" + i + ".hbs");
        }
        source.prefetch(paths);
        assertEquals(21, requests.size());
        assertTrue(source.isFetched("t0.hbs") && source.isFetched("t19.hbs"));
        assertFalse(source.isFetched("t20.hbs"), "404");
        assertFalse(source.exists("t20.hbs"));
        assertEquals(21, requests.size(), "results reused");
    }

    @Test
    void insecureHttpRejectedUnlessAllowed() {
        var e = assertThrows(TemplateSetException.class, () -> HttpTemplateSetSource.of(url("/s/"), List.of(), Map.of()));
        assertTrue(e.getMessage().contains("allowInsecureTemplates=true"), e.getMessage());
        assertThrows(TemplateSetException.class, () -> HttpTemplateSetSource.of(url("/s/"), List.of(), Map.of("allowInsecureTemplates", "false")));
        HttpTemplateSetSource.of(url("/s/"), List.of(), Map.of("allowInsecureTemplates", "true"));
        HttpTemplateSetSource.of("https://example.com/sets/", List.of(), Map.of());
        assertThrows(TemplateSetException.class, () -> HttpTemplateSetSource.of("ftp://example.com/sets/", List.of(), Map.of()));
    }

    // ── end to end through MainGenerator ─────────────────────────────────────

    static final String E2E_MANIFEST = """
            name: remote-set
            generators:
              set-test:
                extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                templates:
                  - slot: single
                    template: templates/Readme.md.hbs
                    target: README.md
                  - slot: entity
                    template: src/main/java/EntityRepository.java.hbs
                    target: "src/main/java/pkg/{{entity.name}}Repository.java"
                  - slot: entity
                    template: template-sets/sample-base/src/main/java/Entity.java.hbs
                    target: "src/main/java/pkg/{{entity.name}}.java"
            """;

    void serveE2eSet() {
        files.put("/acme/v1/zenwave-templates.yml", E2E_MANIFEST);
        files.put("/acme/v1/templates/Readme.md.hbs", "remote {{> partials/p}} {{> template-sets/loader-base/partials/p}}");
        files.put("/acme/v1/partials/p.hbs", "remote-p");
        files.put("/acme/v1/src/main/java/EntityRepository.java.hbs", "remote-repo:{{entity.name}}");
        files.put("/acme/v1/template-sets/sample-base/src/main/java/Entity.java.hbs", "remote-entity:{{entity.name}}");
        // implicit overrides by path are not looked up in remote sets
        files.put("/acme/v1/src/main/java/mongodb/Mapper.java.hbs", "remote-mapper:{{entity.name}}");
        files.put("/acme/v1/template-sets/sample-base/src/main/java/mongodb/Mapper.java.hbs", "remote-mapper:{{entity.name}}");
        files.put("/acme/v1/src/main/resources/application.yml.hbs", "remote-app");
    }

    @Test
    void endToEndThroughMainGenerator() throws Exception {
        serveE2eSet();
        Plugin plugin = new SetTestPlugin()
                .withOption("templates", url("/acme/v1/zenwave-templates.yml#set-test"))
                .withOption("allowInsecureTemplates", "true")
                .withAuthentication(List.of(new AuthenticationValue("X-Token", "secret", AuthenticationType.HEADER).withUrlPattern(".*/acme/.*")));
        new MainGenerator().generate(plugin);

        assertEquals(Map.of(
                "README.md", "remote remote-p base-p",
                "src/main/resources/application.yml", "base-app",
                "src/main/java/pkg/Foo.java", "remote-entity:Foo",
                "src/main/java/pkg/FooRepository.java", "remote-repo:Foo",
                "src/main/java/pkg/FooMapper.java", "base-mapper:Foo"), SetTestGenerator.outputs);

        assertTrue(paths().stream().noneMatch(p -> p.contains("Mapper") || p.contains("application.yml")), "inherited templates not probed: " + paths());
        assertTrue(paths().contains("/acme/v1/template-sets/loader-base/partials/p.hbs"), "partial probed (404) then classpath fallback");
        assertEquals(1, paths().stream().filter("/acme/v1/template-sets/loader-base/partials/p.hbs"::equals).count(), "404 negative-cached");
        assertTrue(requests.stream().allMatch(r -> "secret".equals(r.token())), "auth header sent");
    }

    @Test
    void endToEndMissingEntryTemplateReportsUrl() {
        files.put("/acme/v2/zenwave-templates.yml", """
                name: remote-set
                generators:
                  set-test:
                    extends: io.zenwave360.sdk.templating.sets.SampleProjectTemplates
                    templates:
                      - slot: single
                        template: templates/Missing.md.hbs
                        target: README.md
                """);
        Plugin plugin = new SetTestPlugin().withOption("templates", url("/acme/v2/")).withOption("allowInsecureTemplates", true);
        var e = assertThrows(TemplateSetException.class, () -> new MainGenerator().generate(plugin));
        assertTrue(e.getMessage().contains(url("/acme/v2/zenwave-templates.yml")) && e.getMessage().contains("templates/Missing.md.hbs"), e.getMessage());
    }

    @Test
    void endToEndInsecureRejected() {
        serveE2eSet();
        Plugin plugin = new SetTestPlugin().withOption("templates", url("/acme/v1/"));
        var e = assertThrows(TemplateSetException.class, () -> new MainGenerator().generate(plugin));
        assertTrue(e.getMessage().contains("allowInsecureTemplates=true"), e.getMessage());
        assertTrue(requests.isEmpty());
    }
}
