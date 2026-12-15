package io.zenwave360.sdk.generators;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.plugins.ZdlProjectPlugin;

class AsyncApiAdaptersGeneratorTest {

    static final String SET = "src/test/resources/template-sets/zdl-project-asyncapi";

    @TempDir
    Path out;

    private Plugin plugin() {
        return plugin(SET);
    }

    private Plugin plugin(String set) {
        return new ZdlProjectPlugin().withZdlFile(SET + "/model.zdl").withTargetFolder(out.toString()).withOption("templates", set);
    }

    private String read(String file) throws Exception {
        return Files.readString(out.resolve(file)).replace("\r\n", "\n").replaceAll("\n+", "\n"); // without blank lines
    }

    @Test
    void generatesAdaptersForReferencedAsyncApis() throws Exception {
        new MainGenerator().generate(plugin());

        // provider api: receive operation matched to one ZDL method, one message -> GENERATED (neutral schema names)
        assertEquals("""
                api CustomerAPI (customer)
                createCustomerInput: Customer -> CustomerInput
                """, read("adapters/customer/Mappings.txt"));
        assertEquals("""
                channel createCustomerChannel implements ICreateCustomerChannelConsumerService suffix=ConsumerService
                uses CustomerService customerService
                doCreateCustomer -> CustomerService.createCustomer GENERATED schema=Customer input=CustomerInput
                """, read("adapters/customer/CreateCustomerChannelConsumerService.txt"));

        // client api: default (neutral) classification has no MapStruct rules: one method + one message -> GENERATED
        assertEquals("""
                api CustomerEventsAPI (events)
                onCustomerEventInput: CustomerEvent -> CustomerInput
                """, read("adapters/events/Mappings.txt"));
        assertEquals("""
                channel customerEventChannel implements ICustomerEventChannelConsumerService suffix=ConsumerService
                uses CustomerService customerService
                onCreateCustomerCustomerEvent -> CustomerService.onCustomerEvent GENERATED schema=CustomerEvent input=CustomerInput
                """, read("adapters/events/CustomerEventChannelConsumerService.txt"));
    }

    @Test
    void namingOptions() throws Exception {
        new MainGenerator().generate(plugin()
                .withOption("consumerServiceSuffix", "Consumer")
                .withOption("modelNamePrefix", "Api")
                .withOption("modelNameSuffix", "Dto")
                // Java package options are not used by the generic generator
                .withOption("consumerApiPackage", "app.{{apiId}}.consumer")
                .withOption("modelPackage", "app.{{apiId}}.model"));

        assertEquals("""
                api CustomerAPI (customer)
                createCustomerInput: ApiCustomerDto -> CustomerInput
                """, read("adapters/customer/Mappings.txt"));
        assertEquals("""
                channel createCustomerChannel implements ICreateCustomerChannelConsumer suffix=Consumer
                uses CustomerService customerService
                doCreateCustomer -> CustomerService.createCustomer GENERATED schema=Customer input=CustomerInput
                """, read("adapters/customer/CreateCustomerChannelConsumer.txt"));
    }

    @Test
    void templatesSkippedByWhenProduceNoFile(@TempDir Path set) throws Exception {
        Files.createDirectories(set.resolve("templates"));
        Files.copy(Path.of(SET, "templates/api.txt.hbs"), set.resolve("templates/api.txt.hbs"));
        Files.copy(Path.of(SET, "templates/channel.txt.hbs"), set.resolve("templates/channel.txt.hbs"));
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: zdl-project-asyncapi-when
                generators:
                  zdl-project:
                    templates:
                      - { slot: asyncApiAdapterByApi, template: templates/api.txt, target: "adapters/{{apiId}}/Mappings.txt", when: "{{noSuchFlag}}" }
                      - { slot: asyncApiAdapterByChannel, template: templates/channel.txt, target: "adapters/{{apiId}}/{{consumerServiceName}}.txt", when: "{{noSuchFlag}}" }
                      - { slot: asyncApiAdapterByChannel, template: templates/channel.txt, target: "kept/{{apiId}}/{{consumerServiceName}}.txt" }
                """);
        new MainGenerator().generate(plugin(set.toString()));

        assertFalse(Files.exists(out.resolve("adapters")));
        assertTrue(Files.exists(out.resolve("kept/customer/CreateCustomerChannelConsumerService.txt")));
    }
}
