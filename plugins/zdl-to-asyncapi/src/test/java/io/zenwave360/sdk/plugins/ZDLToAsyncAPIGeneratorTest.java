package io.zenwave360.sdk.plugins;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.options.asyncapi.AsyncapiVersionType;
import io.zenwave360.sdk.parsers.DefaultYamlParser;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ZDLProcessor;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;

public class ZDLToAsyncAPIGeneratorTest {

    ObjectMapper mapper = new ObjectMapper(new YAMLFactory());

    @ParameterizedTest
    @EnumSource(value = AsyncapiVersionType.class, names = {"v2", "v3"})
    void generatesKafkaKeyAndRepeatedEventHeaders(AsyncapiVersionType version) throws Exception {
        String zdl = """
                @asyncapi({channel: "stock-unavailable", topic: "orders.stock-unavailable", key: orderId})
                @header({name: "customer-id", type: String, runtimeExpression: "$message.payload#{#this.customerId}"})
                @header({name: "attempt", type: Integer})
                event StockUnavailable {
                    orderId String
                    customerId String
                }
                """;
        var model = new ZDLProcessor().process(new ZDLParser().withContent(zdl).parse());
        var generator = new ZDLToAsyncAPIGenerator();
        generator.asyncapiVersion = version;
        generator.includeKafkaCommonHeaders = true;
        generator.includeCloudEventsHeaders = true;

        var document = mapper.readValue(generator.generate(model).getAllTemplateOutputs().get(0).getContent(), Map.class);
        var path = "$.components.messages.StockUnavailable" + (version == AsyncapiVersionType.v3 ? "Event" : "Message");
        Map<?, ?> message = JSONPath.get(document, path);
        Assertions.assertEquals("string", JSONPath.get(message, "$.bindings.kafka.key.type"));
        Assertions.assertEquals("$message.payload#{#this.orderId}", JSONPath.get(message, "$.bindings.kafka.key.x-runtime-expression"));
        Assertions.assertEquals("$message.payload#{#this.customerId}", JSONPath.get(message, "$.headers.properties.customer-id.x-runtime-expression"));
        Assertions.assertEquals("int32", JSONPath.get(message, "$.headers.properties.attempt.format"));
        Assertions.assertNull(JSONPath.get(message, "$.headers.properties.kafka_messageKey"));
        Assertions.assertNull(message.get("traits"));
        Assertions.assertEquals("string", JSONPath.get(message, "$.headers.properties.ce-time.type"));
        Assertions.assertEquals("Event type", JSONPath.get(message, "$.headers.properties.ce-type.description"));
    }

    @ParameterizedTest
    @CsvSource({"OrdersService, Orders", "OrdersUseCases, Orders", "OrdersUseCase, OrdersUseCase", "Ordersservice, Ordersservice"})
    void preservesCloudEventsTraitTextAndSource(String serviceName, String source) throws Exception {
        String zdl = """
                entity Order { orderId String }
                service %s for (Order) {
                    updateOrder(Order) Order withEvents StockUnavailable
                }
                event StockUnavailable { orderId String }
                """.formatted(serviceName);
        var model = new ZDLProcessor().process(new ZDLParser().withContent(zdl).parse());
        var generator = new ZDLToAsyncAPIGenerator();
        generator.includeCloudEventsHeaders = true;

        String yaml = generator.generate(model).getAllTemplateOutputs().get(0).getContent();
        Assertions.assertTrue(yaml.contains("          # CloudEvents Attributes"));
        Assertions.assertTrue(yaml.contains("            description: Event type"));
        Assertions.assertTrue(yaml.contains("x-runtime-expression: $message.payload#{\"" + source + "\"}"));
    }

    private Map<String, Object> loadZDLModelFromResource(String resource) throws Exception {
        Map<String, Object> model = new ZDLParser().withZdlFile(resource).parse();
        return new ZDLProcessor().process(model);
    }

    @Test
    public void test_order_asyncapi_root_elements_places_servers_after_info() {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("asyncapi", "3.1.0");
        document.put("info", Map.of("title", "Catalog Inventory"));
        document.put("channels", Map.of());
        document.put("components", Map.of());
        document.put("servers", Map.of("develop", Map.of("host", "localhost:9092")));

        Map<String, Object> ordered = AsyncAPIOverlayProcessor.orderAsyncAPIRootElements(document);

        Assertions.assertEquals(
            List.of("asyncapi", "info", "servers", "channels", "components"),
            new ArrayList<>(ordered.keySet())
        );
    }

    /** spec:dsl-kotlin/command-outcomes#co-r13: errors, @commitOn and a primitive return do not break the AsyncAPI generators. */
    @Test
    public void test_zdl_to_asyncapi_command_outcomes() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl");
        for (AsyncapiVersionType version : AsyncapiVersionType.values()) {
            ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
            generator.asyncapiVersion = version;
            List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
            Assertions.assertEquals(1, outputTemplates.size());
            Map<String, Object> asyncapi = mapper.readValue(outputTemplates.get(0).getContent(), Map.class);
            Assertions.assertNotNull(JSONPath.get(asyncapi, "$.components.schemas.PaymentVoided"), version.toString());
            Assertions.assertNotNull(JSONPath.get(asyncapi, "$.components.schemas.PaymentVoidFailed"), version.toString());
        }
    }

    @Test
    public void test_zdl_to_asyncapi_v2() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl");
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.asyncapiVersion = AsyncapiVersionType.v2;
        generator.idType = "integer";
        generator.idTypeFormat = "int64";

        List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
        Assertions.assertEquals(1, outputTemplates.size());

//        System.out.println(outputTemplates.get(0).getContent());

        var tmpFile = new File("target/customer-address.yml");
        FileUtils.writeStringToFile(tmpFile, outputTemplates.get(0).getContent(), "UTF-8");
        var api = new DefaultYamlParser().withApiFile(tmpFile.toURI()).parse();

        Map<String, Object> oasSchema = mapper.readValue(outputTemplates.get(0).getContent(), Map.class);
        Assertions.assertTrue(((List) JSONPath.get(oasSchema, "$.components.schemas.Customer.required")).contains("username"));
        Assertions.assertNotNull(JSONPath.get(oasSchema, "$.components.messages.CustomerInputMessage"));
        Assertions.assertNotNull(JSONPath.get(oasSchema, "$.components.messages.CustomerCreatedMessage"));
    }


    @Test
    public void test_zdl_to_asyncapi_v3() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl");
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.idType = "integer";
        generator.idTypeFormat = "int64";

        List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
        Assertions.assertEquals(1, outputTemplates.size());

//        System.out.println(outputTemplates.get(0).getContent());

        var tmpFile = new File("target/customer-address.yml");
        FileUtils.writeStringToFile(tmpFile, outputTemplates.get(0).getContent(), "UTF-8");
        var api = new DefaultYamlParser().withApiFile(tmpFile.toURI()).parse();

        Map<String, Object> oasSchema = mapper.readValue(outputTemplates.get(0).getContent(), Map.class);
        Assertions.assertTrue(((List) JSONPath.get(oasSchema, "$.components.schemas.Customer.required")).contains("username"));

        Map<String, Object> commandMessages = JSONPath.get(oasSchema, "$.channels.customerCommandsChannel.messages");
        Assertions.assertEquals(List.of("CustomerInputCommand"), new ArrayList<>(commandMessages.keySet()));
        Assertions.assertEquals("#/components/messages/CustomerInputCommand",
                JSONPath.get(commandMessages, "$.CustomerInputCommand['$ref']"));

        Map<String, Object> eventMessages = JSONPath.get(oasSchema, "$.channels.customerEventsChannel.messages");
        Assertions.assertTrue(eventMessages.containsKey("CustomerEventResponse"));
        Assertions.assertTrue(eventMessages.containsKey("CustomerCreatedResponse"));
        Assertions.assertTrue(eventMessages.containsKey("CustomerCreatedFailedResponse"));
        Assertions.assertTrue(eventMessages.containsKey("CustomerUpdatedEvent"));
        Assertions.assertTrue(eventMessages.containsKey("CustomerDeletedEvent"));

        Map<String, Object> componentMessages = JSONPath.get(oasSchema, "$.components.messages");
        Assertions.assertTrue(componentMessages.containsKey("CustomerInputCommand"));
        Assertions.assertTrue(componentMessages.containsKey("CustomerEventResponse"));
        Assertions.assertTrue(componentMessages.containsKey("CustomerCreatedResponse"));
        Assertions.assertTrue(componentMessages.containsKey("CustomerCreatedFailedResponse"));
        Assertions.assertTrue(componentMessages.containsKey("CustomerUpdatedEvent"));
        Assertions.assertTrue(componentMessages.containsKey("CustomerDeletedEvent"));
        Assertions.assertTrue(componentMessages.keySet().stream().noneMatch(name -> name.endsWith("Message")));

        Map<String, Object> channels = JSONPath.get(oasSchema, "$.channels");
        for (Object channelValue : channels.values()) {
            Map<String, Object> messages = JSONPath.get(channelValue, "$.messages", Map.of());
            for (Object messageValue : messages.values()) {
                String ref = JSONPath.get(messageValue, "$['$ref']");
                String componentName = ref.substring("#/components/messages/".length());
                Assertions.assertTrue(componentMessages.containsKey(componentName), "Missing component for " + ref);
            }
        }
    }

    @Test
    public void test_zdl_to_asyncapi_relational_v3() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/customer-address-relational.zdl");
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.idType = "integer";
        generator.idTypeFormat = "int64";

        List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
        Assertions.assertEquals(1, outputTemplates.size());

//        System.out.println(outputTemplates.get(0).getContent());

        var tmpFile = new File("target/customer-address.yml");
        FileUtils.writeStringToFile(tmpFile, outputTemplates.get(0).getContent(), "UTF-8");
        var api = new DefaultYamlParser().withApiFile(tmpFile.toURI()).parse();

        Map<String, Object> oasSchema = mapper.readValue(outputTemplates.get(0).getContent(), Map.class);
        Assertions.assertTrue(((List) JSONPath.get(oasSchema, "$.components.schemas.Customer.required")).contains("username"));
    }

    @Test
    public void test_merge_customer_address_zdl_to_asyncapi() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/customer-address-relational.zdl");
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.idType = "integer";
        generator.idTypeFormat = "int64";

        var generatedProjectFiles = generator.generate(model);
        AsyncAPIOverlayProcessor processor = new AsyncAPIOverlayProcessor();
        processor.asyncapiMergeFile = "classpath:/io/zenwave360/sdk/resources/asyncapi/asyncapi-merger.yml";
        processor.asyncapiOverlayFiles = List.of("classpath:/io/zenwave360/sdk/resources/asyncapi/asyncapi-overlay.yml");
        processor.process(generatedProjectFiles);

        List<TemplateOutput> outputTemplates = generatedProjectFiles.getAllTemplateOutputs();
        Assertions.assertEquals(1, outputTemplates.size());

        System.out.println(outputTemplates.get(0).getContent());
    }

    @Test
    public void test_remote_overlay_is_loaded_with_authentication() throws Exception {
        String overlay = """
                overlay: 1.1.0
                info:
                  title: Remote overlay
                  version: 1.0.0
                actions:
                  - target: $.info.title
                    update: Remote Overlay Applied
                """;
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/asyncapi-overlay.yml", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = overlay.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        try {
            GeneratedProjectFiles generatedProjectFiles = new GeneratedProjectFiles();
            generatedProjectFiles.singleFiles.add(new TemplateOutput(
                    "asyncapi.yml",
                    """
                    asyncapi: 3.0.0
                    info:
                      title: Base API
                      version: 1.0.0
                    channels: {}
                    """,
                    "YAML"));

            ZDLToAsyncAPIPlugin configuration = new ZDLToAsyncAPIPlugin();
            configuration.withOption("asyncapiOverlayFiles",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/asyncapi-overlay.yml");
            configuration.withAuthentication(List.of(new AuthenticationValue(
                    "Authorization",
                    "Bearer test-token",
                    AuthenticationValue.AuthenticationType.HEADER,
                    ignored -> true)));

            AsyncAPIOverlayProcessor processor = new AsyncAPIOverlayProcessor();
            MainGenerator.applyConfiguration(3, processor, configuration);

            processor.process(generatedProjectFiles);

            Map<String, Object> result = mapper.readValue(
                    generatedProjectFiles.singleFiles.get(0).getContent(), Map.class);
            Assertions.assertEquals("Remote Overlay Applied", JSONPath.get(result, "$.info.title"));
            Assertions.assertEquals("Bearer test-token", authorization.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void test_pass_through_additional_properties_are_forwarded_to_templates() throws Exception {
        // options that don't map to any declared field of the generator (as would be set inline on the CLI);
        // dotted keys build an object value for the x-server-id extension
        ZDLToAsyncAPIPlugin config = new ZDLToAsyncAPIPlugin();
        config.withOption("id", "urn:com.arcadiaeditions:orders:checkout:asyncapi");
        config.withOption("x-server-id.host", "localhost");
        config.withOption("x-server-id.port", "9092");

        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        MainGenerator.applyConfiguration(0, generator, config);

        // captured as pass-through additional properties (no field on the generator)
        Assertions.assertEquals("urn:com.arcadiaeditions:orders:checkout:asyncapi", generator.additionalProperties.get("id"));

        // flattened into the template model, including the object-valued x- extension
        Map<String, Object> model = generator.asConfigurationMap();
        Assertions.assertEquals("urn:com.arcadiaeditions:orders:checkout:asyncapi", model.get("id"));
        Map<String, Object> xServerId = (Map<String, Object>) model.get("x-server-id");
        Assertions.assertEquals("localhost", xServerId.get("host"));
        Assertions.assertEquals("9092", xServerId.get("port"));
    }

    @Test
    public void test_merge_customer_address_zdl_to_asyncapi_avro() throws Exception {
        Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/customer-address-relational.zdl");
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.idType = "integer";
        generator.idTypeFormat = "int64";
        generator.targetFile = "target/out/customer-address.avro.yml";
        generator.schemaFormat = ZDLToAsyncAPIGenerator.SchemaFormat.avro;

        List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
        Assertions.assertEquals(11, outputTemplates.size());

        System.out.println(outputTemplates.get(0).getContent());
    }

    private static final String SELF_CONSUMED_ZDL = """
            config { basePackage "io.example.payments" }
            apis {
                asyncapi client OrdersApi "classpath:does-not-exist/orders-asyncapi.yml"
            }
            @aggregate
            entity Payment { orderId String attemptCount Integer }
            input RetryPaymentInput { orderId String attemptCount Integer }
            input ReauthorizePaymentInput { orderId String attemptCount Integer }
            input VoidPaymentInput { orderId String reason String }
            input StartPaymentInput { orderId String }
            service PaymentsService for (Payment) {
                @asyncapi(channel: "payment-retried-event-v1")
                reauthorizePayment(ReauthorizePaymentInput) Payment? withEvents [PaymentAuthorized | PaymentFailed]
                @asyncapi(channel: "payment-failed-event-v1")
                retryPayment(RetryPaymentInput) Payment? withEvents [PaymentRetried | PaymentRetryExhausted]
                // the self-consumed occurrence is not the last one: every occurrence is a binding
                @asyncapi(channel: "payment-failed-event-v1")
                @asyncapi(api: OrdersApi, channel: "order-cancelled-event-v1")
                voidPayment(VoidPaymentInput) Payment? withEvents PaymentVoided
                @asyncapi(channel: "start-payment-command-v1", topic: "payments.start-payment.command.v1")
                startPayment(StartPaymentInput) Payment withEvents PaymentAuthorized
            }
            @asyncapi({ channel: "payment-authorized-event-v1", topic: "payments.payment-authorized.event.v1" })
            event PaymentAuthorized { orderId String }
            @asyncapi({ channel: "payment-failed-event-v1", topic: "payments.payment-failed.event.v1" })
            event PaymentFailed { orderId String attemptCount Integer }
            /** Two events on the same channel: a self-consumer receives both. */
            @asyncapi({ channel: "payment-retried-event-v1", topic: "payments.payment-retried.event.v1" })
            event PaymentRetried { orderId String attemptCount Integer }
            @asyncapi({ channel: "payment-retried-event-v1", topic: "payments.payment-retried.event.v1" })
            event PaymentRetryExhausted { orderId String attemptCount Integer }
            @asyncapi({ channel: "payment-voided-event-v1", topic: "payments.payment-voided.event.v1" })
            event PaymentVoided { orderId String }
            """;

    @Test
    public void test_self_consumed_event_channel_reuses_event_messages() throws Exception {
        Map<String, Object> model = new ZDLProcessor().process(new ZDLParser().withContent(SELF_CONSUMED_ZDL).parse());
        ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
        generator.targetFile = "target/out/self-consumed/asyncapi.yml";
        generator.schemaFormat = ZDLToAsyncAPIGenerator.SchemaFormat.avro;

        List<TemplateOutput> outputTemplates = generator.generate(model).getAllTemplateOutputs();
        String content = outputTemplates.stream().filter(t -> t.getTargetFile().endsWith("asyncapi.yml")).findFirst().orElseThrow().getContent();
        Map<String, Object> asyncapi = mapper.readValue(content, Map.class);

        // event channels keep only their event messages: no <Input>Command next to the event
        Assertions.assertEquals(java.util.Set.of("PaymentRetriedResponse", "PaymentRetryExhaustedResponse"),
                new java.util.HashSet<>(((Map) JSONPath.get(asyncapi, "$.channels['payment-retried-event-v1'].messages")).keySet()));
        Assertions.assertEquals(List.of("PaymentFailedResponse"),
                new ArrayList<>(((Map) JSONPath.get(asyncapi, "$.channels['payment-failed-event-v1'].messages")).keySet()));
        Assertions.assertEquals("payments.payment-retried.event.v1", JSONPath.get(asyncapi, "$.channels['payment-retried-event-v1'].address"));

        // receive operations on the own event channel, named do<Event> after the channel's first event
        // (operation naming rule EDA-OPR-001); a second method on the same channel falls back to do<Method>
        Assertions.assertEquals("receive", JSONPath.get(asyncapi, "$.operations.doPaymentRetried.action"));
        Assertions.assertEquals("#/channels/payment-retried-event-v1", JSONPath.get(asyncapi, "$.operations.doPaymentRetried.channel['$ref']"));
        Assertions.assertEquals("#/channels/payment-failed-event-v1", JSONPath.get(asyncapi, "$.operations.doPaymentFailed.channel['$ref']"));
        Assertions.assertEquals("#/channels/payment-failed-event-v1", JSONPath.get(asyncapi, "$.operations.doVoidPayment.channel['$ref']"));
        Assertions.assertNull(JSONPath.get(asyncapi, "$.operations.doReauthorizePayment"));
        Assertions.assertEquals("send", JSONPath.get(asyncapi, "$.operations.onPaymentRetried.action"));
        // client api occurrence is not a provider operation
        Assertions.assertNull(JSONPath.get(asyncapi, "$.channels['order-cancelled-event-v1']"));

        // no command message/schema for self-consumed inputs; real commands unchanged
        Map<String, Object> componentMessages = JSONPath.get(asyncapi, "$.components.messages");
        Assertions.assertFalse(componentMessages.containsKey("ReauthorizePaymentInputCommand"));
        Assertions.assertFalse(componentMessages.containsKey("RetryPaymentInputCommand"));
        Assertions.assertFalse(componentMessages.containsKey("VoidPaymentInputCommand"));
        Assertions.assertEquals(List.of("StartPaymentInputCommand"),
                new ArrayList<>(((Map) JSONPath.get(asyncapi, "$.channels['start-payment-command-v1'].messages")).keySet()));
        Assertions.assertEquals("receive", JSONPath.get(asyncapi, "$.operations.doStartPayment.action"));
        List<String> avroFiles = outputTemplates.stream().map(TemplateOutput::getTargetFile).filter(f -> f.endsWith(".avsc")).toList();
        Assertions.assertTrue(avroFiles.stream().anyMatch(f -> f.endsWith("/StartPaymentInput.avsc")));
        Assertions.assertTrue(avroFiles.stream().noneMatch(f -> f.endsWith("/ReauthorizePaymentInput.avsc")), avroFiles.toString());

        // one payload schema per topic (Schema Registry TopicNameStrategy): every channel message has a distinct payload per address
        Map<String, Object> channels = JSONPath.get(asyncapi, "$.channels");
        for (Map.Entry<String, Object> channel : channels.entrySet()) {
            Map<String, Object> messages = JSONPath.get(channel.getValue(), "$.messages", Map.of());
            for (Object message : messages.values()) {
                String name = ((String) JSONPath.get(message, "$['$ref']")).substring("#/components/messages/".length());
                Assertions.assertTrue(componentMessages.containsKey(name), "Missing component for " + name);
                Assertions.assertFalse(name.endsWith("Command") && JSONPath.get(asyncapi, "$.operations[?(@.action == 'send' && @.channel['$ref'] == '#/channels/" + channel.getKey() + "')]", List.of()).size() > 0,
                        "command message on an event channel: " + channel.getKey());
            }
        }
    }

    /** Events with @skip have no message, channel, operation nor schema. */
    @Test
    public void test_zdl_to_asyncapi_skipped_events() throws Exception {
        for (AsyncapiVersionType version : AsyncapiVersionType.values()) {
            Map<String, Object> model = loadZDLModelFromResource("classpath:io/zenwave360/sdk/resources/zdl/skip-annotation.zdl");
            ZDLToAsyncAPIGenerator generator = new ZDLToAsyncAPIGenerator();
            generator.asyncapiVersion = version;
            String asyncapi = generator.generate(model).getAllTemplateOutputs().get(0).getContent();
            Assertions.assertFalse(asyncapi.contains("MemberDecision"), asyncapi);
            Assertions.assertNotNull(JSONPath.get(mapper.readValue(asyncapi, Map.class), "$.components.schemas.MemberApproved.properties.memberId"), asyncapi);
        }
    }
}
