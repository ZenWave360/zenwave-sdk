package io.zenwave360.sdk.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;

/** ZdlProjectPlugin listener slots: {@code listenersByApi} (per group) and {@code listener} (per @listener binding). */
class ZdlProjectListenersTest {

    @TempDir
    Path tmp;

    @Test
    void listenerSlots() throws Exception {
        Path set = tmp.resolve("set");
        Files.createDirectories(set.resolve("templates"));
        Files.writeString(set.resolve("templates/group.hbs"),
                "{{listenerGroup.type}}|{{listenerGroup.groupName}}|{{#each listenerGroup.bindings}}{{methodName}}:{{eventName}}:{{mode}};{{/each}}");
        Files.writeString(set.resolve("templates/listener.hbs"),
                "{{listener.serviceName}}.{{listener.methodName}}({{listener.eventName}}) mode={{listener.mode}} input={{listener.inputType}} group={{listenerGroup.groupName}}");
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: listeners
                generators:
                  zdl-project:
                    templates:
                      - { slot: listenersByApi, template: templates/group.hbs, target: "groups/{{listenerGroup.groupName}}.txt" }
                      - { slot: listener, template: templates/listener.hbs, target: "handlers/{{listener.eventName}}-{{listener.methodName}}.txt" }
                """);
        Path zdl = tmp.resolve("model.zdl");
        Files.writeString(zdl, """
                @aggregate
                entity Order {
                    orderNumber String required
                }
                input OrderCreatedInput {
                    orderNumber String required
                }
                service OrdersService for (Order) {
                    createOrder(Order) Order withEvents OrderCreated

                    @listener({event: OrderCreated})
                    handleOrderCreated(OrderCreatedInput)

                    @listener({event: OrderCreated})
                    auditOrderCreated()
                }
                event OrderCreated {
                    orderNumber String required
                }
                """);
        Path out = tmp.resolve("out");
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(zdl.toString()).withTargetFolder(out.toString())
                .withOption("templates", set.toString()));
        assertEquals("local|OrdersService|handleOrderCreated:OrderCreated:MAPPER;auditOrderCreated:OrderCreated:CUSTOM_REQUIRED;",
                Files.readString(out.resolve("groups/OrdersService.txt")));
        assertEquals("OrdersService.handleOrderCreated(OrderCreated) mode=MAPPER input=OrderCreatedInput group=OrdersService",
                Files.readString(out.resolve("handlers/OrderCreated-handleOrderCreated.txt")));
        assertEquals("OrdersService.auditOrderCreated(OrderCreated) mode=CUSTOM_REQUIRED input= group=OrdersService",
                Files.readString(out.resolve("handlers/OrderCreated-auditOrderCreated.txt")));
        assertFalse(Files.exists(out.resolve("handlers/OrderCreated-createOrder.txt")));
    }
}
