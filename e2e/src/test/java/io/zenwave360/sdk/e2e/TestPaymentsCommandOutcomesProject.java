package io.zenwave360.sdk.e2e;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.options.DatabaseType;
import io.zenwave360.sdk.options.PersistenceType;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin;
import io.zenwave360.sdk.plugins.OpenAPIControllersPlugin;
import io.zenwave360.sdk.plugins.ZDLToAsyncAPIPlugin;
import io.zenwave360.sdk.plugins.ZDLToOpenAPIPlugin;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Command outcomes end to end: OpenAPI, AsyncAPI, backend and controllers from a ZDL with errors, {@code @commitOn}
 * and a primitive return, compiled. spec:dsl-kotlin/command-outcomes#co-r12, #co-r13, #co-r15
 */
public class TestPaymentsCommandOutcomesProject {

    private static final String BASE_PACKAGE = "io.zenwave360.example.payments";

    @Test
    public void testPaymentsCommandOutcomesJava() throws Exception {
        String targetFolder = generate("payments-command-outcomes-java", "src/main/resources/apis", false);
        String base = targetFolder + "/src/main/java/io/zenwave360/example/payments/";
        assertGenerated(base, "java", "noRollbackFor = {VoidFailedException.class}");
        Assertions.assertEquals(0, MavenCompiler.compile(new File(targetFolder)));
    }

    @Test
    public void testPaymentsCommandOutcomesKotlin() throws Exception {
        String targetFolder = generate("payments-command-outcomes-kotlin", "src/main/resources/public/apis", true);
        String base = targetFolder + "/src/main/kotlin/io/zenwave360/example/payments/";
        assertGenerated(base, "kt", "noRollbackFor = [VoidFailedException::class]");
        Assertions.assertEquals(0, MavenCompiler.compile(new File(targetFolder)));
    }

    private String generate(String project, String apisFolder, boolean kotlin) throws Exception {
        String sourceFolder = "src/test/resources/projects/" + project;
        String targetFolder = "target/projects/" + project;
        String zdlFile = targetFolder + "/payments-command-outcomes.zdl";
        FileUtils.deleteDirectory(new File(targetFolder));
        FileUtils.forceMkdir(new File(targetFolder));
        FileUtils.copyDirectory(new File(sourceFolder), new File(targetFolder));

        new MainGenerator().generate(new ZDLToOpenAPIPlugin()
                .withZdlFile(zdlFile)
                .withOption("idType", "integer")
                .withOption("idTypeFormat", "int64")
                .withOption("targetFile", "/" + apisFolder + "/openapi.yml")
                .withTargetFolder(targetFolder));

        new MainGenerator().generate(new ZDLToAsyncAPIPlugin()
                .withZdlFile(zdlFile)
                .withOption("asyncapiVersion", "v3")
                .withOption("idType", "integer")
                .withOption("idTypeFormat", "int64")
                .withOption("targetFile", "/" + apisFolder + "/asyncapi.yml")
                .withTargetFolder(targetFolder));

        Plugin backend = new BackendApplicationDefaultPlugin()
                .withZdlFile(zdlFile)
                .withTargetFolder(targetFolder)
                .withOption("basePackage", BASE_PACKAGE)
                .withOption("persistence", PersistenceType.jpa)
                .withOption("databaseType", DatabaseType.postgresql)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("includeEmitEventsImplementation", true)
                .withOption("forceOverwrite", true)
                .withOption("haltOnFailFormatting", false);
        if (kotlin) {
            backend.withOption("templates", "new io.zenwave360.sdk.plugins.kotlin.BackendApplicationKotlinTemplates");
        }
        new MainGenerator().generate(backend);

        Plugin controllers = new OpenAPIControllersPlugin()
                .withApiFile(targetFolder + "/" + apisFolder + "/openapi.yml")
                .withTargetFolder(targetFolder)
                .withOption("zdlFile", zdlFile)
                .withOption("basePackage", BASE_PACKAGE)
                .withOption("openApiModelNameSuffix", "DTO")
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("haltOnFailFormatting", false);
        if (kotlin) {
            controllers.withOption("openApiApiPackage", "{{basePackage}}.web")
                    .withOption("openApiModelPackage", "{{basePackage}}.web.model")
                    .withOption("templates", "new io.zenwave360.sdk.plugins.kotlin.OpenAPIControllersKotlinTemplates");
        } else {
            controllers.withOption("openApiApiPackage", "{{basePackage}}.adapters.web")
                    .withOption("openApiModelPackage", "{{basePackage}}.adapters.web.dtos");
        }
        new MainGenerator().generate(controllers);
        return targetFolder;
    }

    private void assertGenerated(String base, String ext, String noRollbackFor) throws Exception {
        Assertions.assertTrue(new File(base + "core/inbound/errors/VoidFailedException." + ext).exists());
        Assertions.assertTrue(new File(base + "core/inbound/errors/PaymentNotFoundException." + ext).exists());
        Assertions.assertTrue(new File(base + "core/inbound/errors/NotCancellableException." + ext).exists());
        String handler = Files.readString(Path.of(base + "adapters/web/ErrorsExceptionHandler." + ext));
        Assertions.assertTrue(handler.contains("problem(409, \"VoidFailed\", e.message") || handler.contains("problem(409, \"VoidFailed\", e.getMessage(), e.getError())"), handler);
        Assertions.assertTrue(handler.contains("problem(404, \"PaymentNotFound\""), handler);
        Assertions.assertTrue(handler.contains("problem(422, \"NotCancellable\""), handler);
        String impl = Files.readString(Path.of(base + "core/application/PaymentServiceImpl." + ext));
        Assertions.assertTrue(impl.contains(noRollbackFor), impl);
    }
}
