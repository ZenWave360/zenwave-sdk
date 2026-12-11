package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.options.ProgrammingStyle;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** spec:dsl-kotlin/command-outcomes#co-r15: the handler from each error exception to its status and body. */
public class OpenAPIControllersCommandOutcomesTest {

    static final String HANDLER = "src/main/java/io/zenwave360/example/payments/adapters/web/ErrorsExceptionHandler.java";

    @TempDir
    Path tempDir;

    private Path generate(String apiFile, String zdlFile, String basePackage, String name) throws Exception {
        Path target = tempDir.resolve(name);
        Plugin plugin = new OpenAPIControllersPlugin()
                .withApiFile(apiFile)
                .withOption("zdlFile", zdlFile)
                .withOption("basePackage", basePackage)
                .withOption("openApiApiPackage", basePackage + ".web.api")
                .withOption("openApiModelPackage", basePackage + ".web.api.model")
                .withOption("openApiModelNameSuffix", "DTO")
                .withOption("style", ProgrammingStyle.imperative)
                .withTargetFolder(target.toString());
        new MainGenerator().generate(plugin);
        return target;
    }

    @Test
    public void handlerMapsEachErrorToItsStatus() throws Exception {
        Path out = generate("classpath:io/zenwave360/sdk/resources/openapi/payments-command-outcomes-openapi.yml",
                "classpath:io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl", "io.zenwave360.example.payments", "payments");
        String handler = Files.readString(out.resolve(HANDLER)).replaceAll("\\s+", " ");
        Assertions.assertTrue(handler.contains("import io.zenwave360.example.payments.core.inbound.errors.*;"), handler);
        Assertions.assertTrue(handler.contains("@RestControllerAdvice(annotations = RestController.class) public class ErrorsExceptionHandler"), handler);
        Assertions.assertTrue(handler.contains("public ProblemDetail handleVoidFailedException(VoidFailedException e) {"), handler);
        Assertions.assertTrue(handler.contains("return problem(409, \"VoidFailed\", e.getMessage(), e.getError());"), handler);
        Assertions.assertTrue(handler.contains("return problem(404, \"PaymentNotFound\", e.getMessage(), null);"), handler);
        Assertions.assertTrue(handler.contains("return problem(422, \"NotCancellable\", e.getMessage(), null);"), handler);
    }

    @Test
    public void noHandlerWithoutErrors() throws Exception {
        Path out = generate("classpath:io/zenwave360/sdk/resources/openapi/customer-address-openapi.yml",
                "classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl", "io.zenwave360.example", "customer-address");
        try (var files = Files.walk(out)) {
            Assertions.assertTrue(files.noneMatch(p -> p.getFileName().toString().equals("ErrorsExceptionHandler.java")));
        }
    }
}
