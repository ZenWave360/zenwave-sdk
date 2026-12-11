package io.zenwave360.sdk.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.utils.CliOutput;

/** End to end: ZdlProjectPlugin with the example TypeScript-like set {@code template-sets/zdl-project}. */
class ZdlProjectExampleSetTest {

    static final String SET = "src/test/resources/template-sets/zdl-project";

    @TempDir
    Path out;

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private String read(String file) throws Exception {
        return Files.readString(out.resolve(file)).replace("\r\n", "\n");
    }

    @Test
    void generatesTypeScriptProject() throws Exception {
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(SET + "/tests/basic/model.zdl").withTargetFolder(out.toString())
                .withOption("templates", SET).withOption("packageName", "@acme/x"));
        String customer = read("src/domain/Customer.ts");
        assertTrue(customer.contains("username: string;"), customer);
        assertTrue(customer.contains("age?: number;"), customer);
        assertTrue(customer.contains("created?: Date;"), customer);
        assertTrue(customer.contains("status?: CustomerStatus;"), customer);
        assertTrue(read("src/dtos/CustomerInput.ts").contains("tags?: Array<string>;"));
        assertTrue(read("src/domain/CustomerStatus.ts").contains("ACTIVE = \"ACTIVE\""));
        assertTrue(read("src/services/CustomerService.ts").contains("getCustomer("));
        assertTrue(read("package.json").contains("\"@acme/x\""));
        assertTrue(read(".gitignore").contains("{{not.handlebars}}"), "raw file is not rendered");
        assertTrue(read("src/web/CustomerServiceRoutes.ts").contains("router.post(\"/customers\", createCustomer)"));
        assertTrue(Files.exists(out.resolve("src/web/schemas/Customer.ts")));
        assertFalse(Files.exists(out.resolve("src/web/schemas/Order.ts")), "schema without zdl type skipped by when");
        assertTrue(read("src/adapters/customerEvents/CreateCustomerChannelConsumerService.ts").contains("doCreateCustomer"));
    }

    @Test
    void templateSetCheckPasses() throws Exception {
        for (String test : new String[] {"false", "true"}) {
            var captured = new ByteArrayOutputStream();
            CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
            new MainGenerator().generate(new TemplateSetCheckPlugin().withOption("templates", SET).withOption("test", test).withOption("strict", test));
            String output = captured.toString(StandardCharsets.UTF_8);
            assertTrue(output.trim().endsWith("OK") || output.contains("OK"), output);
            assertFalse(output.contains("warnings:"), output);
        }
    }
}
