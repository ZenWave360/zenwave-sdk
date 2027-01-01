package io.zenwave360.sdk.lint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import io.zenwave360.sdk.Main;
import io.zenwave360.sdk.utils.CliOutput;
import picocli.CommandLine;

/** spec:flows/project-spec#ps-r2, ps-r3, ps-r5, ps-r7: the project is in {@code service}, and its spec in {@code api}. */
class LintProjectTest {

    private static final String ZDL = """
            config { id "urn:com.acme:shop:orders" }
            @aggregate
            @lifecycle(field: status, initial: PLACED)
            entity Order { status OrderStatus required }
            enum OrderStatus { PLACED, PAID }
            input OrderInput { id String }
            service OrderService for (Order) {
                listOrders() Order[]
                @transition(to: PLACED)
                placeOrder(OrderInput) Order withEvents OrderPlaced
                @transition(from: PLACED, to: PAID)
                payOrder(OrderInput) Order withEvents OrderPaid
            }
            event OrderPlaced { id String }
            event OrderPaid { id String }
            """;

    private static final String ZFL = """
            systems {
                @zdl("../orders.zdl")
                Orders {
                    service OrderService {
                        commands: placeOrder, payOrder
                    }
                }
            }
            flow PlaceOrderFlow {
                @actor(Customer)
                start OrderRequested { id String }
                when OrderRequested do placeOrder { service Orders.OrderService emits OrderPlaced }
                when OrderPlaced do payOrder { service Orders.OrderService emits OrderPaid }
                end { completed: OrderPaid }
            }
            """;

    private static final String EVENT_MODEL = """
            # Buy

            ```mermaid
            eventmodeling

            tf 01 rmo Orders.listOrders
            tf 02 ui Customer.Shop
            tf 03 cmd Orders.placeOrder
            tf 04 evt Orders.OrderPlaced
            tf 05 rmo Orders.listOrders
            ```
            """;

    @TempDir
    Path tempDir;

    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private String address;

    @BeforeEach
    void serveTheApi() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        address = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            Path file = tempDir.resolve("remote").resolve(exchange.getRequestURI().getPath().substring(1));
            byte[] body = Files.isRegularFile(file) ? Files.readAllBytes(file) : new byte[0];
            exchange.sendResponseHeaders(Files.isRegularFile(file) ? 200 : 404, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        CliOutput.setStdout(null);
    }

    private void writeApi(String folder) throws Exception {
        write(folder + "/orders.zdl", ZDL);
        write(folder + "/flows/place-order.zfl", ZFL);
        write(folder + "/em/buy.md", EVENT_MODEL);
        write(folder + "/openapi.yml", "openapi: 3.0.0\n");
    }

    private void writeProject(String from, String... more) throws Exception {
        write("service/docs/project.md", """
                ---
                spec:
                  - from: [%s]
                    zfl: flows/place-order.zfl
                    eventModels: [em/buy.md]
                    zdl: orders.zdl
                    openapi: openapi.yml
                %s---

                # Shop
                """.formatted(from, more.length == 0 ? "" : String.join("\n", more) + "\n"));
    }

    @Test
    void everyFileOfTheBlockIsCheckedAndNamed() throws Exception {
        writeApi("api");
        writeProject("../api, " + address);

        Execution execution = lint("format=json", "strict=true");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals(4, report.path("summary").path("files").asInt());
        assertEquals("service/docs/project.md", report.path("project").path("file").asText());
        assertEquals(List.of("zfl api/flows/place-order.zfl ../api", "eventModels api/em/buy.md ../api", "zdl api/orders.zdl ../api", "openapi api/openapi.yml ../api"),
                used(report));

        assertEquals("""
                service/docs/project.md: 4 files
                    zfl: api/flows/place-order.zfl
                    eventModels: api/em/buy.md
                    zdl: api/orders.zdl
                    openapi: api/openapi.yml
                """, lint().stdout());
    }

    @Test
    void withoutTheFolderTheFilesAreThoseOfTheAddress() throws Exception {
        writeApi("remote");
        write("remote/orders.zdl", ZDL.replace("id String }\nservice", "id Strin }\nservice"));
        writeProject("../api, " + address);

        Execution execution = lint("format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals("eventModels " + address + "/em/buy.md " + address, used(report).get(1));
        assertEquals(List.of(address + "/orders.zdl:6 zdl.unknown-type"), findings(report));

        JsonNode run = json.readTree(lint("format=sarif").stdout()).path("runs").get(0);
        JsonNode location = run.path("results").get(0).path("locations").get(0).path("physicalLocation").path("artifactLocation");
        assertEquals(address + "/orders.zdl", location.path("uri").asText());
        assertFalse(location.has("uriBaseId"), location.toString());
        assertEquals(4, run.path("artifacts").size());
    }

    @Test
    void eachFileIsOfTheFirstPlaceThatHasIt() throws Exception {
        writeApi("api");
        writeApi("remote");
        Files.delete(tempDir.resolve("api/openapi.yml"));
        writeProject("../api, " + address);

        Execution execution = lint("format=json");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        var used = used(json.readTree(execution.stdout()));
        assertEquals("zdl api/orders.zdl ../api", used.get(2));
        assertEquals("openapi " + address + "/openapi.yml " + address, used.get(3));
    }

    @Test
    void theFindingsOfEveryKindAreInOneReport() throws Exception {
        writeApi("api");
        write("api/orders.zdl", ZDL.replace("entity Order {", "entity Order { other Nope "));
        write("api/flows/place-order.zfl", ZFL.replace("completed: OrderPaid", "completed: OrderSent"));
        write("api/em/buy.md", EVENT_MODEL.replace("Orders.OrderPlaced", "Orders.OrderLost"));
        writeProject("../api");

        Execution execution = lint("format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        var files = StreamSupport.stream(json.readTree(execution.stdout()).path("diagnostics").spliterator(), false).map(it -> it.path("file").asText()).distinct().toList();
        assertEquals(List.of("api/em/buy.md", "api/flows/place-order.zfl", "api/orders.zdl"), files, execution.stdout());
    }

    @Test
    void whatIsWrongInTheBlockIsAtItsLineAndTheRestIsChecked() throws Exception {
        writeApi("api");
        write("service/docs/notes.md", "# Notes\n");
        writeProject("../api, " + address, "  - zdl: docs/lost.zdl", "    models: x.zdl", "    eventModels: docs/notes.md", "    useCases: docs/use-cases/*.md");

        Execution execution = lint("format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals(List.of("service/docs/project.md:8 spec.file-missing", "service/docs/project.md:9 spec.invalid",
                "service/docs/project.md:10 spec.format-unknown", "service/docs/project.md:11 spec.file-missing"), findings(report));
        JsonNode missing = report.path("diagnostics").get(0);
        assertEquals("There is no docs/lost.zdl", missing.path("message").asText());
        assertEquals(10, missing.path("column").asInt());
        assertEquals(23, missing.path("endColumn").asInt());
    }

    @Test
    void aFileThatNoPlaceHasSaysThePlacesTried() throws Exception {
        writeApi("api");
        Files.delete(tempDir.resolve("api/openapi.yml"));
        writeProject("../api, " + address);

        JsonNode missing = json.readTree(lint("format=json").stdout()).path("diagnostics").get(0);

        assertEquals("There is no openapi.yml in ../api, and " + address + "/openapi.yml cannot be read: HTTP 404", missing.path("message").asText());
    }

    @Test
    void twoStarsAreAnyFoldersButNotThoseWithCopies() throws Exception {
        write("service/docs/use-cases/a.md", "# A\n");
        write("service/docs/use-cases/desk/b.md", "# B\n");
        write("service/docs/use-cases/desk/night/c.md", "# C\n");
        write("service/docs/use-cases/build/a.md", "# A\n");
        write("service/docs/use-cases/.old/a.md", "# A\n");
        write("service/docs/project.md", "---\nspec:\n  - useCases: docs/use-cases/**/*.md\n  - zdl: docs/models/**/*.zdl\n---\n");

        JsonNode report = json.readTree(lint("format=json").stdout());

        assertEquals(List.of("service/docs/use-cases/a.md", "service/docs/use-cases/desk/b.md", "service/docs/use-cases/desk/night/c.md"),
                used(report).stream().map(it -> it.split(" ")[1]).sorted().toList());
        assertEquals(List.of("service/docs/project.md:4 spec.file-missing"), findings(report));
    }

    /** spec:flows/project-spec#ps-r13, ps-r14, ps-r16 */
    @Test
    void iterationsGlossaryAndAdrsAreMissingOnlyWhenTheBlockWritesThem() throws Exception {
        write("service/docs/iterations/01/iteration.md", "# One\n");
        write("service/docs/words.md", "# Words\n");
        write("service/docs/project.md", """
                ---
                spec:
                  - iterations:
                      files: [docs/iterations/*/iteration.md, docs/releases/*.md]
                      board: docs/board.md
                    glossary: docs/words.md
                    adrs: docs/decisions/*.md
                ---
                """);

        JsonNode report = json.readTree(lint("format=json").stdout());

        assertEquals(List.of("iterations service/docs/iterations/01/iteration.md", "glossary service/docs/words.md"), used(report).stream().map(String::strip).toList());
        assertEquals(List.of("service/docs/project.md:4 spec.file-missing", "service/docs/project.md:7 spec.file-missing"), findings(report));

        write("service/docs/project.md", "---\nspec:\n  - iterations: {contract: contract.md}\n---\n");
        Files.delete(tempDir.resolve("service/docs/iterations/01/iteration.md"));
        Execution byConvention = lint("format=json", "strict=true");
        assertEquals(0, byConvention.exitCode(), byConvention.stderr() + byConvention.stdout());
    }

    @Test
    void aPlaceholderIsAMissingFileAlsoOnWindows() throws Exception {
        writeProject("../<models>", "  - zdl: docs/<context>.zdl");

        Execution execution = lint("format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        var messages = json.readTree(execution.stdout()).path("diagnostics").findValuesAsText("message");
        assertTrue(messages.contains("There is no docs/<context>.zdl"), messages.toString());
        assertTrue(messages.contains("There is no openapi.yml in ../<models>"), messages.toString());
    }

    @Test
    void aMissingZdlIsTheOnlyErrorAndNotItsModuleToo() throws Exception {
        writeApi("api");
        Files.move(tempDir.resolve("api/orders.zdl"), tempDir.resolve("api/other.zdl"));
        write("api/other.zdl", ZDL.replace("shop:orders", "shop:other").replace("Order", "Thing"));
        writeProject("../api", "  - {from: ../api, zdl: other.zdl}");

        Execution execution = lint("format=json");

        assertEquals(List.of("api/flows/place-order.zfl:3 zfl.zdl-not-found", "service/docs/project.md:6 spec.file-missing"),
                findings(json.readTree(execution.stdout())), execution.stdout());
    }

    @Test
    void theZdlOfTheBlockGoesInsteadOfAnotherCopyOfItsModule() throws Exception {
        writeApi("api");
        // the copy next to the flow lacks a command that both the flow and the event model use
        write("api/orders.zdl", ZDL.replace("placeOrder(", "buyOrder("));
        write("service/docs/models/orders.zdl", ZDL);
        write("service/docs/project.md", """
                ---
                spec:
                  - {from: ../api, zfl: flows/*.zfl, eventModels: em/buy.md}
                  - zdl: docs/models/*.zdl
                ---
                """);

        Execution own = lint("format=json", "strict=true");
        assertEquals(0, own.exitCode(), own.stderr() + own.stdout());

        // the files that the user names win for the event models
        Execution named = lint("format=json", "linters=EventModel", "zdlFiles=" + path("api/orders.zdl"));
        assertTrue(findings(json.readTree(named.stdout())).stream().anyMatch(it -> it.startsWith("api/em/buy.md:8 ")), named.stdout());
    }

    @Test
    void aZdlThatOnlyAFlowNamesIsOfAnotherSystem() throws Exception {
        writeApi("api");
        write("service/docs/project.md", "---\nspec:\n  - {from: ../api, zfl: flows/place-order.zfl, eventModels: em/buy.md}\n---\n");

        Execution execution = lint("format=json", "strict=true");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        assertEquals(3, json.readTree(execution.stdout()).path("summary").path("files").asInt());
    }

    @Test
    void aProjectWithoutABlockOrAnotherFileTooAreToolFailures() throws Exception {
        write("service/docs/project.md", "# Shop\n");
        Execution noBlock = lint();
        assertEquals(2, noBlock.exitCode(), noBlock.stdout());
        assertTrue(noBlock.stderr().contains("There is no spec block"), noBlock.stderr());

        Execution two = lint("zdlFile=" + path("orders.zdl"));
        assertEquals(2, two.exitCode(), two.stdout());

        Files.delete(tempDir.resolve("service/docs/project.md"));
        Execution missing = lint();
        assertEquals(2, missing.exitCode(), missing.stdout());
        assertTrue(missing.stderr().contains("File not found"), missing.stderr());
    }

    private static List<String> used(JsonNode report) {
        return StreamSupport.stream(report.path("project").path("files").spliterator(), false)
                .map(it -> it.path("kind").asText() + " " + it.path("file").asText() + " " + it.path("from").asText()).toList();
    }

    private static List<String> findings(JsonNode report) {
        return StreamSupport.stream(report.path("diagnostics").spliterator(), false)
                .map(it -> it.path("file").asText() + ":" + it.path("line").asInt() + " " + it.path("ruleId").asText()).toList();
    }

    private void write(String name, String content) throws Exception {
        Path file = tempDir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private String path(String name) {
        return tempDir.resolve(name).toString().replace('\\', '/');
    }

    private Execution lint(String... options) {
        var args = new ArrayList<>(List.of("-p", "Lint", "projectFile=" + path("service/docs/project.md"), "root=" + path("")));
        args.addAll(List.of(options));
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(stdout, true, StandardCharsets.UTF_8));
        CommandLine command = Main.createCommandLine(new Main());
        command.setErr(new PrintWriter(stderr, true, StandardCharsets.UTF_8));
        int exitCode = command.execute(args.toArray(String[]::new));
        return new Execution(exitCode, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private record Execution(int exitCode, String stdout, String stderr) {}
}
