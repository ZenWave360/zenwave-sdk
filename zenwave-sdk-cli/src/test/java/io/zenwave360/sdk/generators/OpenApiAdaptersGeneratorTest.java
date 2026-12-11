package io.zenwave360.sdk.generators;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.plugins.ZdlProjectPlugin;

class OpenApiAdaptersGeneratorTest {

    static final String SET = "src/test/resources/template-sets/zdl-project-openapi";

    @TempDir
    Path out;

    private Plugin plugin(String zdlFile) {
        return new ZdlProjectPlugin().withZdlFile(zdlFile).withTargetFolder(out.toString()).withOption("templates", SET);
    }

    private String read(String file) throws Exception {
        return Files.readString(out.resolve(file));
    }

    @Test
    void byApi() throws Exception {
        new MainGenerator().generate(plugin(SET + "/model.zdl"));
        assertEquals("customers createCustomer:true:CustomerService getCustomer:true:CustomerService"
                + " listOrders:false: placeOrder:false: health:false:", read("api/DefaultOpenAPI.txt"));
    }

    @Test
    void byServiceGroupsMatchedByServiceAndUnmatchedByTag() throws Exception {
        new MainGenerator().generate(plugin(SET + "/model.zdl"));
        assertEquals("service=CustomerService name=CustomerService group=service:CustomerService api=DefaultOpenAPI ops=createCustomer,getCustomer,", read("services/CustomerService.txt"));
        assertEquals("service= name= group=tag:Orders api=DefaultOpenAPI ops=listOrders,placeOrder,", read("services/Orders.txt"));
        assertEquals("service= name= group=tag:Default api=DefaultOpenAPI ops=health,", read("services/Default.txt"));
    }

    @Test
    void serviceGroupAndTagGroupWithTheSameNameFailAsDuplicateOutput(@TempDir Path model) throws Exception {
        Files.copy(Path.of(SET, "openapi.yml"), model.resolve("openapi.yml"));
        // ZDL service "Orders" matches listOrders; placeOrder stays unmatched under tag "Orders"
        String zdl = Files.readString(Path.of(SET, "model.zdl")) + """

                service Orders for (Customer) {
                    listOrders() Customer[]
                }
                """;
        Files.writeString(model.resolve("model.zdl"), zdl);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new MainGenerator().generate(plugin(model.resolve("model.zdl").toString())));
        assertTrue(error.getMessage().contains("services/Orders.txt"), error.getMessage());
        assertTrue(error.getMessage().contains("service group 'Orders'"), error.getMessage());
        assertTrue(error.getMessage().contains("tag group 'Orders'"), error.getMessage());
    }

    @Test
    void pathLevelSummaryDescriptionAndParametersAreNotOperations(@TempDir Path model) throws Exception {
        String openapi = Files.readString(Path.of(SET, "openapi.yml")).replace("\r\n", "\n").replace("""
                  /customers/{id}:
                    get:
                """, """
                  /customers/{id}:
                    summary: one customer
                    description: customer by id
                    parameters:
                      - { name: tenant, in: header, schema: { type: string } }
                    get:
                """);
        Files.writeString(model.resolve("openapi.yml"), openapi);
        Files.copy(Path.of(SET, "model.zdl"), model.resolve("model.zdl"));
        new MainGenerator().generate(plugin(model.resolve("model.zdl").toString()));
        assertEquals("customers createCustomer:true:CustomerService getCustomer:true:CustomerService"
                + " listOrders:false: placeOrder:false: health:false:", read("api/DefaultOpenAPI.txt"));
        assertEquals("get /customers/{id} method=getCustomer service=CustomerService matched=true zdlMethod=getCustomer gen=zdl", read("ops/getCustomer.txt"));
    }

    @Test
    void byOperation() throws Exception {
        new MainGenerator().generate(plugin(SET + "/model.zdl"));
        assertEquals("post /customers method=createCustomer service=CustomerService matched=true zdlMethod=createCustomer gen=zdl", read("ops/createCustomer.txt"));
        assertEquals("get /customers/{id} method=getCustomer service=CustomerService matched=true zdlMethod=getCustomer gen=zdl", read("ops/getCustomer.txt"));
        assertEquals("get /orders method= service= matched=false zdlMethod= gen=zdl", read("ops/listOrders.txt"));
    }

    @Test
    void bySchema() throws Exception {
        new MainGenerator().generate(plugin(SET + "/model.zdl"));
        assertEquals("Customer zdlType=Customer type=object", read("schemas/Customer.txt"));
        assertEquals("CustomerInput zdlType=CustomerInput type=object", read("schemas/CustomerInput.txt"));
        assertEquals("CustomerStatus zdlType=CustomerStatus type=string", read("schemas/CustomerStatus.txt"));
        assertEquals("CustomerSummaryDto zdlType= type=object", read("schemas/CustomerSummaryDto.txt"));
        assertEquals("Order zdlType= type=object", read("schemas/Order.txt"));
    }

    @Test
    void bySchemaStripsModelNameSuffix() throws Exception {
        new MainGenerator().generate(plugin(SET + "/model.zdl").withOption("openApiModelNameSuffix", "Dto"));
        assertEquals("CustomerSummaryDto zdlType=CustomerSummary type=object", read("schemas/CustomerSummaryDto.txt"));
        assertEquals("Customer zdlType=Customer type=object", read("schemas/Customer.txt"));
    }

    @Test
    void noGenerationWithoutReferencedOpenApi() throws Exception {
        new MainGenerator().generate(plugin("src/test/resources/template-sets/zdl-project-min/model.zdl"));
        assertFalse(Files.exists(out.resolve("api")));
        try (Stream<Path> files = Files.walk(out)) {
            assertTrue(files.noneMatch(Files::isRegularFile));
        }
    }

    @Test
    void noGenerationForClientOpenApi(@TempDir Path model) throws Exception {
        Files.copy(Path.of(SET, "openapi.yml"), model.resolve("openapi.yml"));
        String zdl = Files.readString(Path.of(SET, "model.zdl")).replace("openapi(provider)", "openapi(client)");
        Files.writeString(model.resolve("model.zdl"), zdl);
        new MainGenerator().generate(plugin(model.resolve("model.zdl").toString()));
        try (Stream<Path> files = Files.walk(out)) {
            assertTrue(files.noneMatch(Files::isRegularFile));
        }
    }
}
