package io.zenwave360.sdk.plugins;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;

/**
 * OpenAPI slots of ZdlProjectPlugin read the openapi documents declared in ZDL {@code apis}. When that document is generated
 * from the same ZDL, run ZDLToOpenAPIPlugin first, then ZdlProjectPlugin (as two plugins in one .zw, in this order).
 */
class ZDLToOpenAPIThenZdlProjectTest {

    @TempDir
    Path dir;

    @Test
    void generatedOpenApiFeedsZdlProjectOpenApiSlots() throws Exception {
        Path set = dir.resolve("set");
        Files.createDirectories(set.resolve("templates"));
        Files.writeString(set.resolve("templates/op.hbs"), "{{operation.operationId}}|{{operation.httpMethod}}|{{operation.path}}|{{method.name}}|{{service.name}}");
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: chain
                generators:
                  zdl-project:
                    templates:
                      - { slot: openApiByOperation, template: templates/op.hbs, target: "ops/{{operation.operationId}}.txt" }
                """);
        Path zdl = dir.resolve("model.zdl");
        Files.writeString(zdl, """
                config { basePackage "io.example" }
                apis {
                    openapi(provider) CustomersApi {
                        uri "openapi.yml"
                    }
                }
                entity Customer {
                    name String required
                }
                @rest("/customers")
                service CustomerService for (Customer) {
                    @post
                    createCustomer(Customer) Customer
                    @get("/{id}")
                    getCustomer(id) Customer?
                }
                """);
        // 1. contract from the ZDL (the openapi.yml next to the ZDL, as referenced in apis)
        new MainGenerator().generate(new ZDLToOpenAPIPlugin().withZdlFile(zdl.toString()).withTargetFolder(dir.toString())
                .withOption("targetFile", "openapi.yml"));
        Assertions.assertTrue(Files.exists(dir.resolve("openapi.yml")));
        // 2. project from the ZDL + generated contract
        Path out = dir.resolve("out");
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(zdl.toString()).withTargetFolder(out.toString())
                .withOption("templates", set.toString()));
        Assertions.assertEquals("createCustomer|post|/customers|createCustomer|CustomerService", Files.readString(out.resolve("ops/createCustomer.txt")));
        Assertions.assertEquals("getCustomer|get|/customers/{id}|getCustomer|CustomerService", Files.readString(out.resolve("ops/getCustomer.txt")));
    }
}
