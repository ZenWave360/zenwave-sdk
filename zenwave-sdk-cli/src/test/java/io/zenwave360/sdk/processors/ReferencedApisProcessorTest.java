package io.zenwave360.sdk.processors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.plugins.ZdlProjectPlugin;
import io.zenwave360.sdk.utils.JSONPath;

class ReferencedApisProcessorTest {

    static final String OPENAPI_SET = "src/test/resources/template-sets/zdl-project-openapi";

    @TempDir
    Path dir;

    private Map<String, Object> parse(String zdl) throws Exception {
        Files.writeString(dir.resolve("model.zdl"), zdl);
        return new ZDLParser().withZdlFile(dir.resolve("model.zdl").toString()).parse();
    }

    @Test
    void zdlSlotsReadSchemaNamesOfTheContract() throws Exception {
        Files.copy(Path.of(OPENAPI_SET, "openapi.yml"), dir.resolve("openapi.yml"));
        // client: no OpenAPI slot processes this document
        Files.writeString(dir.resolve("model.zdl"),
                Files.readString(Path.of(OPENAPI_SET, "model.zdl")).replace("openapi(provider)", "openapi(client)"));
        Files.writeString(dir.resolve("zenwave-templates.yml"), """
                name: contract-in-zdl-slots
                description: test
                generators:
                  zdl-project:
                    helpers: [ helpers.js ]
                    templates:
                      - { slot: single, template: body.txt, target: "body.txt" }
                """);
        Files.writeString(dir.resolve("helpers.js"), """
                function body(zdl) {
                  const s = zdl.apis.DefaultOpenAPI.model.paths['/customers'].post.requestBody.content['application/json'].schema;
                  return s['x--schema-name'] + ' ' + s['x--original-$ref'];
                }
                """);
        Files.writeString(dir.resolve("body.txt.hbs"), "{{{body zdl}}}");
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(dir.resolve("model.zdl").toString())
                .withTargetFolder(dir.resolve("out").toString()).withOption("templates", dir.toString()));
        assertEquals("CustomerInput #/components/schemas/CustomerInput", Files.readString(dir.resolve("out/body.txt")));
    }

    @Test
    void processingTwiceIsIdempotent() throws Exception {
        Files.writeString(dir.resolve("asyncapi.yml"), """
                asyncapi: 3.0.0
                info: { title: orders, version: 0.0.1 }
                channels:
                  orders:
                    address: orders
                    messages:
                      OrderPlaced: { $ref: '#/components/messages/OrderPlaced' }
                operations:
                  onOrderPlaced:
                    action: send
                    channel: { $ref: '#/channels/orders' }
                    traits:
                      - description: from trait
                components:
                  messages:
                    OrderPlaced:
                      traits:
                        - headers: { type: object, properties: { id: { type: string } } }
                      payload: { $ref: '#/components/schemas/Order' }
                  schemas:
                    Order: { type: object, properties: { id: { type: string } } }
                """);
        Files.writeString(dir.resolve("openapi.yml"), Files.readString(Path.of(OPENAPI_SET, "openapi.yml")).replace("\r\n", "\n")
                .replace("  /orders:\n", "  /orders:\n    parameters:\n      - { name: tenant, in: header, schema: { type: string } }\n"));
        var model = parse("""
                config {}
                apis {
                    asyncapi(provider) Events { uri "asyncapi.yml" }
                    openapi(provider) Rest { uri "openapi.yml" }
                }
                """);
        var processor = new ReferencedApisProcessor();
        processor.process(model);
        String events = ZDLParser.getReferencedApiModel(JSONPath.get(model, "$.zdl.apis.Events")).model().toString();
        String rest = ZDLParser.getReferencedApiModel(JSONPath.get(model, "$.zdl.apis.Rest")).model().toString();
        assertEquals("Order", JSONPath.get(model, "$.zdl.apis.Events.model.components.messages.OrderPlaced.payload.x--schema-name"));

        processor.process(model);
        assertEquals(events, ZDLParser.getReferencedApiModel(JSONPath.get(model, "$.zdl.apis.Events")).model().toString());
        assertEquals(rest, ZDLParser.getReferencedApiModel(JSONPath.get(model, "$.zdl.apis.Rest")).model().toString());
    }

    @Test
    void documentThatCannotBeProcessedIsNotFatal() throws Exception {
        Files.writeString(dir.resolve("openapi.yml"), """
                openapi: 3.0.1
                info: { title: broken, version: 0.0.1 }
                paths:
                  /a:
                    get: { operationId: a, responses: {} }
                """);
        var model = parse("""
                config {}
                apis { openapi(client) Broken { uri "openapi.yml" } }
                """);
        assertDoesNotThrow(() -> new ReferencedApisProcessor().process(model));
    }
}
