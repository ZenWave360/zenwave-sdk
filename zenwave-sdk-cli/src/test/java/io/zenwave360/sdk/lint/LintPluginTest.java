package io.zenwave360.sdk.lint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.zenwave360.sdk.Main;
import io.zenwave360.sdk.utils.CliOutput;
import picocli.CommandLine;

class LintPluginTest {

    public static class AcmeLinter implements Linter {
        @Override
        public void lint(LintContext context) {
            context.report(LintDiagnostic.Severity.warning, "acme.custom", "Custom finding", null);
        }
    }

    @TempDir
    Path tempDir;

    private final ObjectMapper json = new ObjectMapper();

    @AfterEach
    void resetStdout() {
        CliOutput.setStdout(null);
    }

    @Test
    void jsonReportHasStableEnvelopeAndOneBasedSemanticLocation() throws Exception {
        Path model = write("broken.zdl", """
                entity Customer {
                    name Strin
                }
                """);

        Execution execution = lint(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals("1", report.path("schemaVersion").asText());
        assertEquals("zenwave-lint", report.path("tool").path("name").asText());
        assertEquals(1, report.path("summary").path("files").asInt());
        assertEquals(1, report.path("summary").path("errors").asInt());
        JsonNode diagnostic = report.path("diagnostics").get(0);
        assertEquals("broken.zdl", diagnostic.path("file").asText());
        assertEquals(2, diagnostic.path("line").asInt());
        assertEquals(10, diagnostic.path("column").asInt());
        assertEquals("zdl.unknown-type", diagnostic.path("ruleId").asText());
        assertEquals("entities.Customer.fields.name.type", diagnostic.path("modelPath").asText());
    }

    @Test
    void syntaxErrorsDoNotCascade() throws Exception {
        Path model = write("syntax.zdl", "entity Broken { value ??? }");

        Execution execution = lint(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode diagnostics = json.readTree(execution.stdout()).path("diagnostics");
        assertEquals(1, diagnostics.size());
        assertEquals("zdl.syntax", diagnostics.get(0).path("ruleId").asText());
        assertTrue(diagnostics.get(0).path("column").asInt() >= 1);
    }

    @Test
    void cleanSarifHasEmptyResultsAndSourceRoot() throws Exception {
        Path model = write("valid.zdl", "entity Customer { name String }");

        Execution execution = lint(model, "format=sarif");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals("2.1.0", report.path("version").asText());
        JsonNode run = report.path("runs").get(0);
        assertTrue(run.path("results").isArray());
        assertEquals(0, run.path("results").size());
        assertTrue(run.path("originalUriBaseIds").has("%SRCROOT%"));
        assertTrue(run.path("invocations").get(0).path("executionSuccessful").asBoolean());
    }

    @Test
    void cleanJsonHasEmptyDiagnosticsArray() throws Exception {
        Path model = write("valid.zdl", "entity Customer { name String }");

        Execution execution = lint(model, "format=json");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode report = json.readTree(execution.stdout());
        assertEquals("1", report.path("schemaVersion").asText());
        assertTrue(report.path("diagnostics").isArray());
        assertEquals(0, report.path("diagnostics").size());
        assertEquals(0, report.path("summary").path("errors").asInt());
        assertFalse(report.has("toolFailures"));
    }

    @Test
    void outputIsUtf8AndLeavesStdoutEmpty() throws Exception {
        Path model = write("cliente-ñ.zdl", "entity Cliente { nombre TipoInvalido }");
        Path output = tempDir.resolve("report.json");

        Execution execution = lint(model, "format=json", "output=" + path(output));

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        assertEquals("", execution.stdout());
        byte[] bytes = Files.readAllBytes(output);
        assertFalse(bytes.length >= 2 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe);
        JsonNode report = json.readTree(bytes);
        assertTrue(new String(bytes, StandardCharsets.UTF_8).contains("cliente-ñ.zdl"), new String(bytes, StandardCharsets.UTF_8));
        assertEquals("zdl.unknown-type", report.path("diagnostics").get(0).path("ruleId").asText());
    }

    @Test
    void whatTheParserCallsAWarningIsOne() throws Exception {
        Path model = write("rules.zdl", """
                policies (Lost) {
                    some "text"
                }
                """);

        Execution normal = lint(model, "format=json");
        JsonNode diagnostics = json.readTree(normal.stdout()).path("diagnostics");
        assertEquals(0, normal.exitCode(), normal.stdout());
        assertEquals(List.of("warning", "warning"), diagnostics.findValuesAsText("severity"), normal.stdout());
        assertEquals(1, lint(model, "strict=true").exitCode());
    }

    @Test
    void strictTurnsWarningsIntoFailingFindings() throws Exception {
        Path model = write("warning.zdl", """
                @asyncapi({channel: "payment-authorized"})
                event PaymentAuthorized { paymentId String }

                input ConfirmPayment { orderId String required }

                service PaymentService for (Payment) {
                    @listener({event: PaymentAuthorized})
                    confirmPayment(ConfirmPayment)
                }

                @aggregate entity Payment { paymentId String }
                """);

        Execution normal = lint(model, "format=json");
        Execution strict = lint(model, "format=json", "strict=true");

        assertEquals(0, normal.exitCode(), normal.stderr() + normal.stdout());
        assertEquals(1, strict.exitCode(), strict.stderr() + strict.stdout());
        JsonNode diagnostics = json.readTree(normal.stdout()).path("diagnostics");
        assertTrue(diagnostics.findValuesAsText("ruleId").contains("zdl.mixed-event-binding"));
        assertTrue(diagnostics.findValuesAsText("ruleId").contains("zdl.data-lineage"));
    }

    @Test
    void unresolvedZdlClientIsAnError() throws Exception {
        Path model = write("client.zdl", "apis { zdl client MissingApi \"missing.zdl\" }");

        Execution execution = lint(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode diagnostic = json.readTree(execution.stdout()).path("diagnostics").get(0);
        assertEquals("zdl.reference-unresolved", diagnostic.path("ruleId").asText());
    }

    @Test
    void invalidTransitionStateUsesDedicatedRule() throws Exception {
        Path model = write("transition.zdl", """
                @aggregate
                @lifecycle(field: status, initial: DRAFT)
                entity Order { status OrderStatus required }
                enum OrderStatus { DRAFT, PLACED }
                input PlaceOrder { id String }
                event OrderPlaced { id String }
                aggregate OrderAggregate (Order) {
                    @transition(from: DRAFT, to: MISSING)
                    place(PlaceOrder) withEvents OrderPlaced
                }
                """);

        Execution execution = lint(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode transition = null;
        for (JsonNode diagnostic : json.readTree(execution.stdout()).path("diagnostics")) {
            if ("zdl.transition-state".equals(diagnostic.path("ruleId").asText())) transition = diagnostic;
        }
        assertTrue(transition != null, execution.stdout());
        // the parser gives this problem no location; it is located through its model path, not reported at 1:1
        assertTrue(transition.path("line").asInt() >= 8, transition.toString());
    }

    @Test
    void missingReferencedListenerEventAndCallTargetAreErrors() throws Exception {
        write("inventory.zdl", """
                @aggregate entity Inventory { id String }
                input ReserveStock { id String }
                service InventoryService for (Inventory) { reserve(ReserveStock) }
                event StockReserved { id String }
                """);
        Path model = write("orders.zdl", """
                apis { zdl client InventoryApi "inventory.zdl" }
                @aggregate entity Order { id String }
                input PlaceOrder { id String }
                service OrderService for (Order) {
                    @listener(zdl: InventoryApi, event: MissingEvent)
                    @calls(zdl: InventoryApi, command: InventoryService.missing)
                    place(PlaceOrder)
                }
                """);

        Execution execution = lint(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        var rules = json.readTree(execution.stdout()).path("diagnostics").findValuesAsText("ruleId");
        assertTrue(rules.contains("zdl.listener-event"), rules.toString());
        assertTrue(rules.contains("zdl.calls-command"), rules.toString());
    }

    @Test
    void customLinterIsLoadedByClassName() throws Exception {
        Path model = write("valid.zdl", "entity Customer { name String }");

        Execution execution = lint(model, "format=json", "linters=" + AcmeLinter.class.getName());

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode diagnostics = json.readTree(execution.stdout()).path("diagnostics");
        assertEquals(1, diagnostics.size());
        assertEquals("acme.custom", diagnostics.get(0).path("ruleId").asText());
        assertEquals("warning", diagnostics.get(0).path("severity").asText());
    }

    @Test
    void builtInLinterResolvesByShortName() throws Exception {
        Path model = write("broken.zdl", """
                entity Customer {
                    name Strin
                }
                """);

        Execution execution = lint(model, "format=json", "linters=ZdlProblems");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode diagnostics = json.readTree(execution.stdout()).path("diagnostics");
        assertEquals("zdl.unknown-type", diagnostics.get(0).path("ruleId").asText());
    }

    @Test
    void unknownLinterIsToolFailureInJson() throws Exception {
        Path model = write("valid.zdl", "entity Customer { name String }");

        Execution execution = lint(model, "format=json", "linters=com.acme.DoesNotExist");

        assertEquals(2, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode failures = json.readTree(execution.stdout()).path("toolFailures");
        assertTrue(failures.isArray());
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).asText().contains("com.acme.DoesNotExist"));
    }

    @Test
    void unknownLinterIsUnsuccessfulSarifInvocation() throws Exception {
        Path model = write("valid.zdl", "entity Customer { name String }");

        Execution execution = lint(model, "format=sarif", "linters=com.acme.DoesNotExist");

        assertEquals(2, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode invocation = json.readTree(execution.stdout()).path("runs").get(0).path("invocations").get(0);
        assertFalse(invocation.path("executionSuccessful").asBoolean());
        assertEquals(2, invocation.path("exitCode").asInt());
    }

    @Test
    void textReportUsesColonSeparatedFields() throws Exception {
        Path model = write("broken.zdl", """
                entity Customer {
                    name Strin
                }
                """);

        Execution execution = lint(model);

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        assertTrue(execution.stdout().contains("broken.zdl:2:10: error zdl.unknown-type "), execution.stdout());
        assertTrue(execution.stdout().contains("Strin is not a valid type"), execution.stdout());
    }

    @Test
    void missingZdlFileIsToolFailure() {
        Execution execution = lint(tempDir.resolve("missing.zdl"), "format=json");

        assertEquals(2, execution.exitCode(), execution.stderr() + execution.stdout());
    }

    private static final String ORDERS_ZDL = """
            @aggregate
            @lifecycle(field: status, initial: PLACED)
            entity Order { status OrderStatus required }
            enum OrderStatus { PLACED, PAID }
            input OrderInput { id String }
            service OrderService for (Order) {
                @transition(to: PLACED)
                placeOrder(OrderInput) withEvents OrderPlaced
                @transition(from: PLACED, to: PAID)
                payOrder(OrderInput) withEvents OrderPaid
            }
            event OrderPlaced { id String }
            event OrderPaid { id String }
            """;

    private static String flow(String policies) {
        return """
                systems {
                    @zdl("models/orders.zdl")
                    Orders {
                        service OrderService {
                            commands: placeOrder, payOrder
                        }
                    }
                }
                flow PlaceOrderFlow {
                    @actor(Customer)
                    start OrderRequested { id String }
                """ + policies + "}\n";
    }

    private static final String PLACE = "    when OrderRequested do placeOrder { service Orders.OrderService emits OrderPlaced }\n";
    private static final String PAY = "    when OrderPlaced do payOrder { service Orders.OrderService emits OrderPaid }\n";

    @Test
    void zflFlowThatCompletesIsClean() throws Exception {
        Files.createDirectory(tempDir.resolve("models"));
        write("models/orders.zdl", ORDERS_ZDL);
        Path model = write("flow.zfl", flow(PLACE + PAY + "    end { completed: OrderPaid }\n"));

        Execution execution = lintZfl(model, "format=json", "strict=true");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
        assertEquals(0, json.readTree(execution.stdout()).path("diagnostics").size(), execution.stdout());
    }

    @Test
    void modelCheckerFindingsAreWarningsWithTraceAndMermaid() throws Exception {
        Files.createDirectory(tempDir.resolve("models"));
        write("models/orders.zdl", ORDERS_ZDL);
        // nothing pays the order, so the flow stops with no end reached and PAID is never reached
        Path model = write("flow.zfl", flow(PLACE + "    end { completed: OrderPaid }\n"));

        Execution normal = lintZfl(model, "format=json", "linters=ZflModelChecker");
        Execution strict = lintZfl(model, "format=json", "linters=ZflModelChecker", "strict=true");
        Execution text = lintZfl(model, "linters=ZflModelChecker");

        assertEquals(0, normal.exitCode(), normal.stderr() + normal.stdout());
        assertEquals(1, strict.exitCode(), strict.stderr() + strict.stdout());
        JsonNode stuck = null;
        JsonNode unreached = null;
        for (JsonNode diagnostic : json.readTree(normal.stdout()).path("diagnostics")) {
            assertEquals("warning", diagnostic.path("severity").asText());
            if ("zfl.explore.E1".equals(diagnostic.path("ruleId").asText())) stuck = diagnostic;
            if (diagnostic.path("message").asText().contains("PAID")) unreached = diagnostic;
        }
        assertTrue(stuck != null, normal.stdout());
        assertEquals("flow.zfl", stuck.path("file").asText());
        assertTrue(stuck.path("trace").toString().contains("placeOrder"), stuck.toString());
        assertTrue(stuck.path("mermaid").asText().startsWith("sequenceDiagram"), stuck.toString());
        assertTrue(unreached != null, normal.stdout());
        // a finding about a ZDL element is reported in its ZDL file
        assertEquals("models/orders.zdl", unreached.path("file").asText());
        assertTrue(text.stdout().contains("    1. OrderRequested"), text.stdout());
    }

    @Test
    void zflSyntaxErrorIsAnErrorAndSkipsTheOtherLinters() throws Exception {
        Path model = write("flow.zfl", "flow Broken { when ??? }");

        Execution execution = lintZfl(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        var rules = json.readTree(execution.stdout()).path("diagnostics").findValuesAsText("ruleId");
        assertEquals(List.of("zfl.syntax"), rules);
    }

    @Test
    void missingZdlOfAZflSystemIsTheOnlyError() throws Exception {
        Path model = write("flow.zfl", flow(PLACE + "    end { completed: OrderPlaced }\n"));

        Execution execution = lintZfl(model, "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        JsonNode diagnostics = json.readTree(execution.stdout()).path("diagnostics");
        assertEquals(1, diagnostics.size(), execution.stdout());
        assertEquals("zfl.zdl-not-found", diagnostics.get(0).path("ruleId").asText());
        assertEquals(3, diagnostics.get(0).path("line").asInt());
    }

    @Test
    void qualifiedCallsAreRead() throws Exception {
        Files.createDirectory(tempDir.resolve("models"));
        write("models/orders.zdl", ORDERS_ZDL);
        String place = "    when OrderRequested do placeOrder { service Orders.OrderService call Orders.OrderService.payOrder emits OrderPlaced }\n";
        Path model = write("flow.zfl", flow(place + "    end { completed: OrderPlaced }\n"));

        Execution execution = lintZfl(model, "format=json");

        assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
    }

    @Test
    void missingZflFileAndBothFilesAreToolFailures() throws Exception {
        assertEquals(2, lintZfl(tempDir.resolve("missing.zfl"), "format=json").exitCode());
        Path zdl = write("valid.zdl", "entity Customer { name String }");
        Path zfl = write("flow.zfl", "flow Empty { }");
        assertEquals(2, lint(zdl, "zflFile=" + path(zfl)).exitCode());
    }

    @Test
    void whatAFlowUsesAndItsZdlLacksIsReportedWithItsOwnRule() throws Exception {
        Files.createDirectory(tempDir.resolve("models"));
        write("models/orders.zdl", ORDERS_ZDL);
        Path model = write("flow.zfl", flow(PLACE + "    when OrderPlaced do packOrder { service Orders.OrderService emits OrderPaid }\n    end { completed: OrderPaid }\n"));

        Execution normal = lintZfl(model, "format=json", "linters=ZflSystems");
        Execution strict = lintZfl(model, "format=json", "linters=ZflSystems", "strict=true");

        assertEquals(0, normal.exitCode(), normal.stderr() + normal.stdout());
        assertEquals(1, strict.exitCode(), strict.stderr() + strict.stdout());
        JsonNode missing = finding(normal, "zfl.zdl.command-missing");
        assertEquals("warning", missing.path("severity").asText());
        assertEquals("flow.zfl", missing.path("file").asText());
        assertEquals(13, missing.path("line").asInt(), missing.toString());
        assertTrue(missing.path("message").asText().contains("packOrder"), missing.toString());
        assertFalse(missing.has("format"), missing.toString());
    }

    private static final String SHOP_ZDL = """
            config { id "urn:com.acme:shop:orders" }
            @aggregate
            entity Order { name String required }
            input OrderInput { name String required  notes String }
            service OrderService for (Order) {
                listOrders() Order[]
                placeOrder(OrderInput) Order withEvents OrderPlaced
            }
            event OrderPlaced { name String }
            """;

    private static String diagram(String event) {
        return """
                eventmodeling

                tf 01 rmo Orders.listOrders
                tf 02 ui Customer.Shop
                tf 03 cmd Orders.placeOrder
                tf 04 evt Orders.%s
                tf 05 rmo Orders.listOrders
                """.formatted(event);
    }

    private static String fenced(String diagram) {
        return "# Buy\n\n```mermaid\n" + diagram + "```\n";
    }

    @Test
    void eventModelThatAgreesWithItsZdlIsClean() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        for (Path model : List.of(write("buy.mmd", diagram("OrderPlaced")), write("buy.md", fenced(diagram("OrderPlaced"))))) {
            Execution execution = lintEventModel(model, "zdlFiles=" + path(tempDir), "strict=true");

            assertEquals(0, execution.exitCode(), execution.stderr() + execution.stdout());
            assertEquals("", execution.stdout());
        }
    }

    @Test
    void eventModelFindingsHaveTheirFormatAndThePlaceInTheMarkdown() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        Path model = write("buy.md", fenced(diagram("OrderPlacedd")));

        Execution execution = lintEventModel(model, "zdlFiles=" + path(tempDir.resolve("orders.zdl")), "format=json");
        Execution text = lintEventModel(model, "zdlFiles=" + path(tempDir.resolve("orders.zdl")));
        Execution sarif = lintEventModel(model, "zdlFiles=" + path(tempDir.resolve("orders.zdl")), "format=sarif");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        assertEquals(1, json.readTree(execution.stdout()).path("diagnostics").size(), execution.stdout());
        JsonNode missing = finding(execution, "em.event-missing");
        assertEquals("error", missing.path("severity").asText());
        assertEquals("mermaid", missing.path("format").asText());
        assertEquals("buy.md", missing.path("file").asText());
        assertEquals(9, missing.path("line").asInt());
        String line = "tf 04 evt Orders.OrderPlacedd";
        assertEquals("Orders.OrderPlacedd", line.substring(missing.path("column").asInt() - 1, missing.path("endColumn").asInt() - 1), missing.toString());
        assertTrue(text.stdout().startsWith("buy.md:9:"), text.stdout());
        assertEquals("mermaid", json.readTree(sarif.stdout()).path("runs").get(0).path("results").get(0).path("properties").path("format").asText(), sarif.stdout());
    }

    @Test
    void eventModelWarningsFailOnlyWithStrict() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        Path model = write("buy.em.yaml", """
                slices:
                  Buy:
                    - t: Customer/Shop
                    - c: Orders/OrderService.placeOrder
                    - e: Orders/OrderPlaced
                """);

        Execution normal = lintEventModel(model, "zdlFiles=" + path(tempDir), "format=json");
        Execution strict = lintEventModel(model, "zdlFiles=" + path(tempDir), "format=json", "strict=true");

        assertEquals(0, normal.exitCode(), normal.stderr() + normal.stdout());
        assertEquals(1, strict.exitCode(), strict.stderr() + strict.stdout());
        JsonNode shown = finding(normal, "em.input-not-shown");
        assertEquals("warning", shown.path("severity").asText());
        assertEquals("emlang", shown.path("format").asText());
        assertEquals(1, json.readTree(normal.stdout()).path("summary").path("warnings").asInt());
    }

    @Test
    void aFileWithoutAnEventModelHasNoFindingsAndTheTextSaysSo() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        for (Path model : List.of(write("notes.md", "# Notes\n\n```mermaid\nflowchart LR\n a-->b\n```\n"), write("other.mmd", "flowchart LR\n a-->b\n"))) {
            Execution text = lintEventModel(model, "zdlFiles=" + path(tempDir), "strict=true");
            Execution report = lintEventModel(model, "zdlFiles=" + path(tempDir), "format=json");

            assertEquals(0, text.exitCode(), text.stderr() + text.stdout());
            assertEquals(model.getFileName() + ": no event model in this file\n", text.stdout());
            assertEquals(0, report.exitCode(), report.stderr() + report.stdout());
            assertEquals(0, json.readTree(report.stdout()).path("diagnostics").size(), report.stdout());
        }
    }

    @Test
    void aFileThatHasToBeAnEventModelAndIsNotIsAnError() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        Execution execution = lintEventModel(write("odd.em.yaml", "a: 1\n"), "zdlFiles=" + path(tempDir), "format=json");

        assertEquals(1, execution.exitCode(), execution.stderr() + execution.stdout());
        assertEquals("unknown", finding(execution, "em.format-unknown").path("format").asText());
    }

    @Test
    void theFlowsOfTheZflFilesJoinACommandToALaterEvent() throws Exception {
        Files.createDirectory(tempDir.resolve("models"));
        write("models/orders.zdl", "config { id \"urn:com.acme:orders\" }\n" + ORDERS_ZDL);
        write("place.zfl", flow(PLACE + PAY + "    end { completed: OrderPaid }\n"));
        Path model = write("buy.mmd", "eventmodeling\ntf 01 ui Customer.Shop\ntf 02 cmd Orders.placeOrder\ntf 03 evt Orders.OrderPaid\n");
        String zdls = "zdlFiles=" + path(tempDir.resolve("models"));

        Execution without = lintEventModel(model, zdls, "zflFiles=" + path(tempDir.resolve("models")), "format=json");
        Execution with = lintEventModel(model, zdls, "zflFiles=" + path(tempDir), "format=json");

        finding(without, "em.event-not-emitted");
        assertEquals(1, without.exitCode(), without.stdout());
        assertEquals(0, with.exitCode(), with.stderr() + with.stdout());
    }

    @Test
    void theFilesUnderTheWorkingFolderAreOfferedWithoutTheHiddenAndGeneratedOnes() throws Exception {
        for (String folder : List.of("models", ".claude/copy", "target", "web/node_modules/x")) {
            Files.createDirectories(tempDir.resolve(folder));
            write(folder + "/orders.zdl", SHOP_ZDL);
            write(folder + "/buy.zfl", "flow Buy { }");
        }
        var options = new EventModelSource.Offer(null, null, tempDir);
        Path model = write("buy.mmd", diagram("OrderPlaced"));
        Path copy = write(".claude/copy/buy.mmd", diagram("OrderPlaced"));

        assertEquals(List.of("models/orders.zdl"), relative(options.zdls(path(model))));
        assertEquals(List.of("models/buy.zfl"), relative(options.zfls(path(model))));
        // the event model is inside that hidden folder
        assertEquals(List.of(".claude/copy/orders.zdl", "models/orders.zdl"), relative(options.zdls(path(copy))));
    }

    @Test
    void whatTheUserNamesIsAlwaysOffered() throws Exception {
        for (String folder : List.of("target/models", "target/models/build")) {
            Files.createDirectories(tempDir.resolve(folder));
            write(folder + "/orders.zdl", SHOP_ZDL);
        }
        String model = path(write("buy.mmd", diagram("OrderPlaced")));

        assertEquals(List.of("target/models/orders.zdl"), relative(new EventModelSource.Offer(List.of(path(tempDir.resolve("target/models"))), null, tempDir).zdls(model)));
        assertEquals(List.of("target/models/build/orders.zdl"),
                relative(new EventModelSource.Offer(List.of(path(tempDir.resolve("target/models/build/orders.zdl"))), null, tempDir).zdls(model)));
        // a file named twice, on its own and by its folder, is one
        assertEquals(1, new EventModelSource.Offer(List.of("target/models", "target/models/orders.zdl"), null, tempDir).zdls(model).size());
    }

    private List<String> relative(List<Path> files) {
        assertTrue(files.stream().allMatch(Path::isAbsolute), files.toString());
        return files.stream().map(file -> path(tempDir.toAbsolutePath().relativize(file))).toList();
    }

    @Test
    void wrongFilesForAnEventModelAreToolFailures() throws Exception {
        Path model = write("buy.mmd", diagram("OrderPlaced"));
        Path zdl = write("orders.zdl", SHOP_ZDL);

        assertEquals(2, lintEventModel(tempDir.resolve("missing.mmd")).exitCode());
        assertEquals(2, lintEventModel(model, "zdlFiles=" + path(tempDir.resolve("missing"))).exitCode());
        Execution both = lintEventModel(model, "zdlFile=" + path(zdl));
        assertEquals(2, both.exitCode());
        assertTrue(both.stderr().contains("zdlFiles"), both.stderr());
    }

    @Test
    void theCaseOfTheExtensionDoesNotCountInAFolder() throws Exception {
        write("Upper.ZDL", SHOP_ZDL);
        write("Flow.Zfl", "");
        String model = path(tempDir.resolve("buy.mmd"));

        for (List<String> named : Arrays.asList(null, List.of(path(tempDir)))) {
            var offer = new EventModelSource.Offer(named, named, tempDir);
            assertEquals(List.of("Upper.ZDL"), relative(offer.zdls(model)));
            assertEquals(List.of("Flow.Zfl"), relative(offer.zfls(model)));
        }
    }

    @Test
    void anEventModelAndItsFilesAreLocal() throws Exception {
        Path model = write("buy.mmd", diagram("OrderPlaced"));

        for (String remote : List.of("https://example.com/buy.mmd", "classpath:buy.mmd", "file:/buy.mmd")) {
            for (Execution execution : List.of(run("eventModelFile=" + remote), lintEventModel(model, "zdlFiles=" + remote), lintEventModel(model, "zflFiles=" + remote))) {
                assertEquals(2, execution.exitCode());
                assertTrue(execution.stderr().contains("Only local files are accepted") && execution.stderr().contains(remote), execution.stderr());
            }
        }
    }

    @Test
    void aFileFoundInAFolderThatCannotBeReadIsSkippedWithAWarning() throws Exception {
        write("orders.zdl", SHOP_ZDL);
        Path unreadable = write("other.zdl", SHOP_ZDL.replace("shop:orders", "shop:other"));
        String model = path(write("buy.mmd", diagram("OrderPlaced")));
        // files are read when a check needs them, so one that goes away after the search cannot be read
        var found = EventModelSource.load(model, new EventModelSource.Offer(List.of(path(tempDir)), List.of(), tempDir));
        var named = EventModelSource.load(model, new EventModelSource.Offer(List.of(path(tempDir), "other.zdl"), List.of(), tempDir));
        Files.delete(unreadable);

        PrintStream previous = System.out;
        var logs = new ByteArrayOutputStream(); // the CLI sends them to stderr
        System.setOut(new PrintStream(logs, true, StandardCharsets.UTF_8));
        try {
            assertEquals(List.of(), found.check().getFindings());
        } finally {
            System.setOut(previous);
        }
        String log = logs.toString(StandardCharsets.UTF_8);
        assertEquals(1, log.lines().filter(line -> line.contains("WARN") && line.contains("other.zdl")).count(), log);
        var failure = assertThrows(RuntimeException.class, named::check);
        assertTrue(failure.getMessage().contains("other.zdl"), failure.getMessage());
    }

    /** The detail of an order is where `placeOrder` goes in this ZDL, and in {@link #orders} it goes back to the list. */
    private static final String PAGES_ZDL = """
            config { id "urn:com.acme:shop" }
            @aggregate
            entity Order { name String required }
            input OrderInput { name String required }
            @ui("/orders")
            service OrderService for (Order) {
                @get listOrders() Order[]
                @get("/{id}") getOrder(id) Order
                @post placeOrder(OrderInput) Order withEvents OrderPlaced
                @ui(onSuccess: "redirect:orderDetails") @post repeatOrder(OrderInput) Order withEvents OrderPlaced
            }
            event OrderPlaced { name String }
            """;

    private static String orders(String command) {
        return """
                eventmodeling

                tf 01 rmo Shop.listOrders
                tf 02 ui Client.Orders
                rf 03 rmo Shop.getOrder
                tf 04 ui Client.Order
                tf 05 cmd Shop.%s
                tf 06 evt Shop.OrderPlaced
                tf 07 rmo Shop.listOrders
                tf 08 ui Client.Orders
                """.formatted(command);
    }

    private static List<JsonNode> conflicts(JsonNode report) {
        var conflicts = new ArrayList<JsonNode>();
        report.path("diagnostics").forEach(diagnostic -> {
            if ("nav.destination-conflict".equals(diagnostic.path("ruleId").asText())) conflicts.add(diagnostic);
        });
        return conflicts;
    }

    @Test
    void aCommandThatGoesToAnotherScreenInTheZdlIsReportedThereWithItsFix() throws Exception {
        Files.createDirectories(tempDir.resolve("models"));
        Path zdl = write("models/shop.zdl", PAGES_ZDL);
        Path model = write("buy.md", fenced(orders("placeOrder")));
        String zdls = "zdlFiles=" + path(zdl);

        Execution text = lintEventModel(model, zdls);
        Execution execution = lintEventModel(model, zdls, "format=json");

        assertEquals(0, text.exitCode(), text.stderr() + text.stdout());
        assertEquals(1, lintEventModel(model, zdls, "strict=true").exitCode());
        JsonNode conflict = conflicts(json.readTree(execution.stdout())).get(0);
        assertEquals("warning", conflict.path("severity").asText());
        assertEquals("models/shop.zdl", conflict.path("file").asText());
        assertEquals(9, conflict.path("line").asInt());
        assertEquals("placeOrder", PAGES_ZDL.lines().toList().get(8).substring(conflict.path("column").asInt() - 1, conflict.path("endColumn").asInt() - 1));
        assertEquals("buy.md", conflict.path("eventModel").path("file").asText());
        assertEquals(10, conflict.path("eventModel").path("line").asInt());
        assertEquals("models/shop.zdl", conflict.path("fix").path("file").asText());
        assertFalse(conflict.path("fix").path("title").asText().isBlank());
        assertEquals(1, conflict.path("fix").path("edits").size());
        assertTrue(text.stdout().contains("models/shop.zdl:9:" + conflict.path("column").asInt() + ": warning nav.destination-conflict "), text.stdout());
        assertTrue(text.stdout().contains("\n    event model: buy.md:10:"), text.stdout());
        assertTrue(text.stdout().contains("\n    fix: "), text.stdout());
        assertTrue(text.stdout().contains("\n        line 9, column 5, insert a line: @ui(onSuccess: \"redirect:ordersList\")\n"), text.stdout());
        assertEquals(PAGES_ZDL, Files.readString(zdl), "nothing is written");

        Files.writeString(zdl, applied(conflict.path("fix"), PAGES_ZDL));
        assertEquals("", lintEventModel(model, zdls).stdout());
    }

    @Test
    void aFixThatTakesTextOutSaysWhatItReplaces() throws Exception {
        Path zdl = write("shop.zdl", PAGES_ZDL);
        Path model = write("buy.mmd", orders("repeatOrder"));

        Execution text = lintEventModel(model, "zdlFiles=" + path(zdl));

        assertTrue(text.stdout().contains("\n        line 10, columns 20 to 42, write: \"redirect:ordersList\"\n"), text.stdout());
    }

    @Test
    void theMapIsOfTheFolderAndTheConflictsAreThoseOfTheFile() throws Exception {
        String zdls = "zdlFiles=" + path(write("shop.zdl", PAGES_ZDL));
        Path place = write("place.mmd", orders("placeOrder"));
        // only the other file has the detail as a screen, and without it there is nothing to compare
        Path repeat = write("repeat.mmd", orders("repeatOrder").replace("rf 03 rmo Shop.getOrder\ntf 04 ui Client.Order\n", ""));
        // a copy in a subfolder takes no part
        Files.createDirectories(tempDir.resolve("copies"));
        write("copies/place.mmd", orders("placeOrder"));

        JsonNode first = json.readTree(lintEventModel(place, zdls, "format=json").stdout());
        JsonNode second = json.readTree(lintEventModel(repeat, zdls, "format=json").stdout());

        assertEquals(List.of("place.mmd"), conflicts(first).stream().map(conflict -> conflict.path("eventModel").path("file").asText()).toList());
        assertEquals(List.of("repeat.mmd"), conflicts(second).stream().map(conflict -> conflict.path("eventModel").path("file").asText()).toList());
    }

    @Test
    void aConflictOfSeveralEventModelsIsReportedInEachOne() throws Exception {
        String zdls = "zdlFiles=" + path(write("shop.zdl", PAGES_ZDL));
        Path agent = write("agent.mmd", orders("placeOrder").replace("Client", "Agent"));
        Path clerk = write("clerk.mmd", orders("placeOrder").replace("Client", "Clerk"));
        Path other = write("other.mmd", orders("listOrders").replace("tf 05 cmd Shop.listOrders\ntf 06 evt Shop.OrderPlaced\n", ""));

        for (List<Path> files : List.of(List.of(agent, clerk), List.of(clerk, agent))) {
            String asked = files.get(0).getFileName().toString();
            String second = files.get(1).getFileName().toString();
            Execution text = lintEventModel(files.get(0), zdls);
            List<JsonNode> conflicts = conflicts(json.readTree(lintEventModel(files.get(0), zdls, "format=json").stdout()));

            assertEquals(1, lintEventModel(files.get(0), zdls, "strict=true").exitCode(), asked);
            assertTrue(text.stdout().contains("\n    event model: " + asked + ":7:11\n    event model: " + second + ":7:11\n    fix: "), text.stdout());
            assertEquals(1, conflicts.size());
            assertEquals(asked, conflicts.get(0).path("eventModel").path("file").asText());
            assertEquals(conflicts.get(0).path("eventModel"), conflicts.get(0).path("eventModels").get(0));
            assertEquals(List.of(asked, second), conflicts.get(0).path("eventModels").findValuesAsText("file"));
        }
        assertFalse(lintEventModel(other, zdls).stdout().contains("nav.destination-conflict"));
    }

    @Test
    void aFileNamedInAnotherCaseIsTheOneOnDisk() throws Exception {
        write("Shop-domain-model.zdl", PAGES_ZDL.replaceFirst("config .*", ""));
        write("Buy.mmd", orders("placeOrder"));
        assumeTrue(Files.exists(tempDir.resolve("buy.MMD")), "only where the file system ignores the case");

        String zdls = "zdlFiles=" + path(tempDir.resolve("SHOP-DOMAIN-MODEL.ZDL"));
        Execution execution = lintEventModel(tempDir.resolve("buy.MMD"), zdls, "format=json");

        assertEquals(1, lintEventModel(tempDir.resolve("buy.MMD"), zdls, "strict=true").exitCode());
        List<JsonNode> conflicts = conflicts(json.readTree(execution.stdout()));
        assertEquals(1, conflicts.size(), execution.stdout() + execution.stderr());
        assertEquals("Shop-domain-model.zdl", conflicts.get(0).path("file").asText());
        assertEquals(List.of("Buy.mmd"), conflicts.get(0).path("eventModels").findValuesAsText("file"));

        write("Flow.zfl", "");
        var offer = new EventModelSource.Offer(List.of("shop-domain-model.zdl", "."), List.of("FLOW.ZFL", "."), tempDir);
        assertEquals(List.of("Shop-domain-model.zdl"), relative(offer.zdls(path(tempDir.resolve("Buy.mmd")))));
        assertEquals(List.of("Flow.zfl"), relative(offer.zfls(path(tempDir.resolve("Buy.mmd")))));
    }

    @Test
    void aZdlFilesWithoutAnyZdlIsAToolFailure() throws Exception {
        Path model = write("buy.mmd", diagram("OrderPlaced"));
        Path empty = Files.createDirectories(tempDir.resolve("models"));

        for (String zdls : List.of(path(empty), "")) {
            Execution execution = lintEventModel(model, "zdlFiles=" + zdls);
            assertEquals(2, execution.exitCode(), execution.stdout());
            assertTrue(execution.stderr().contains("There is no ZDL in zdlFiles"), execution.stderr());
        }
    }

    @Test
    void aZdlFilesWhoseOnlyZdlCannotBeReadIsAFailureToo() throws Exception {
        Path zdl = write("orders.zdl", SHOP_ZDL);
        String model = path(write("buy.mmd", diagram("OrderPlaced")));
        var source = EventModelSource.load(model, new EventModelSource.Offer(List.of(path(tempDir)), null, tempDir));
        Files.delete(zdl);

        assertTrue(assertThrows(RuntimeException.class, source::check).getMessage().contains("There is no ZDL in zdlFiles"));
    }

    @Test
    void withoutZdlsAMissingModuleIsANote() throws Exception {
        String model = path(write("buy.mmd", diagram("OrderPlaced")));

        var findings = EventModelSource.load(model, new EventModelSource.Offer(null, null, tempDir)).check().getFindings();

        assertEquals(List.of("em.module-missing"), findings.stream().map(finding -> finding.getRuleId()).toList());
        assertEquals(LintDiagnostic.Severity.note, LintContext.severity(findings.get(0).getSeverity()));
    }

    private static String applied(JsonNode fix, String text) {
        assertEquals(1, fix.path("edits").size());
        JsonNode edit = fix.path("edits").get(0);
        var lines = text.split("\n", -1);
        int start = 0;
        for (int line = 1; line < edit.path("line").asInt(); line++) start += lines[line - 1].length() + 1;
        int end = 0;
        for (int line = 1; line < edit.path("endLine").asInt(); line++) end += lines[line - 1].length() + 1;
        return text.substring(0, start + edit.path("column").asInt() - 1) + edit.path("newText").asText() + text.substring(end + edit.path("endColumn").asInt() - 1);
    }

    private JsonNode finding(Execution execution, String ruleId) throws Exception {
        for (JsonNode diagnostic : json.readTree(execution.stdout()).path("diagnostics")) {
            if (ruleId.equals(diagnostic.path("ruleId").asText())) return diagnostic;
        }
        throw new AssertionError("no " + ruleId + " in " + execution.stdout() + execution.stderr());
    }

    private Path write(String name, String content) throws Exception {
        return Files.writeString(tempDir.resolve(name), content, StandardCharsets.UTF_8);
    }

    private static String path(Path path) {
        return path.toString().replace('\\', '/');
    }

    private Execution lint(Path zdlFile, String... options) {
        return run("zdlFile=" + path(zdlFile), options);
    }

    private Execution lintZfl(Path zflFile, String... options) {
        return run("zflFile=" + path(zflFile), options);
    }

    private Execution lintEventModel(Path eventModelFile, String... options) {
        return run("eventModelFile=" + path(eventModelFile), options);
    }

    private Execution run(String file, String... options) {
        var args = new ArrayList<>(List.of("-p", "Lint", file, "root=" + path(tempDir)));
        args.addAll(List.of(options));
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        CliOutput.setStdout(new PrintStream(stdout, true, StandardCharsets.UTF_8));
        CommandLine command = Main.createCommandLine(new Main());
        command.setErr(new PrintWriter(stderr, true, StandardCharsets.UTF_8));
        int exitCode = command.execute(args.toArray(String[]::new));
        return new Execution(exitCode, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private record Execution(int exitCode, String stdout, String stderr) {
    }
}
