package io.zenwave360.sdk.plugins.kotlin;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** Modules of one application (Kotlin): a shared {@code basePackage} and the {@code moduleBasePackage} of each ZDL. */
class BackendApplicationKotlinModulithModulesTest {

    private static final String BASE = "src/main/kotlin/io/zenwave360/example/";

    @TempDir
    Path tempDir;

    private void generate(String module) throws Exception {
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:zdl/library-" + module + ".zdl")
                .withTargetFolder(tempDir.toString())
                .withOption("templates", "new " + BackendApplicationKotlinTemplates.class.getName())
                .withOption("basePackage", "io.zenwave360.example")
                .withOption("layout.commonPackage", "{{basePackage}}.common")
                .withOption("useSpringModulith", true)
                .withOption("implementEventListeners", true)
                .withOption("skipFormatting", true)
                .withOption("haltOnFailFormatting", false));
    }

    private String source(String file) throws Exception {
        return Files.readString(tempDir.resolve(BASE + file)).replaceAll("\\s+", " ");
    }

    @Test
    void eachModuleIsDeclaredInItsPackageWithTheDependenciesOfTheModel() throws Exception {
        generate("books");
        generate("loans");

        Assertions.assertFalse(Files.exists(tempDir.resolve(BASE + "ModuleMetadata.kt")), "the root package is not a module");
        String loans = source("loans/ModuleMetadata.kt");
        Assertions.assertTrue(loans.contains("allowedDependencies = [\"common\", \"books :: *\"]"), loans);
    }
}
