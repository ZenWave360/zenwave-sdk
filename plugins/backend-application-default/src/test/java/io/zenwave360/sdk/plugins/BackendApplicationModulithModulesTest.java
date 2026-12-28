package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** Modules of one application: a shared {@code basePackage} and the {@code moduleBasePackage} of each ZDL. */
public class BackendApplicationModulithModulesTest {

    private static final String BASE = "src/main/java/io/zenwave360/example/";

    @TempDir
    Path tempDir;

    private Plugin plugin(String module, boolean implementEventListeners) {
        return new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:zdl/library-" + module + ".zdl")
                .withTargetFolder(tempDir.toString())
                .withOption("basePackage", "io.zenwave360.example")
                .withOption("useSpringModulith", true)
                .withOption("implementEventListeners", implementEventListeners)
                .withOption("haltOnFailFormatting", false);
    }

    private String source(String file) throws Exception {
        return Files.readString(tempDir.resolve(BASE + file)).replaceAll("\\s+", " ");
    }

    @Test
    public void eachModuleIsDeclaredInItsPackageWithTheDependenciesOfTheModel() throws Exception {
        new MainGenerator().generate(plugin("books", true).withOption("layout.commonPackage", "{{basePackage}}.common"));
        new MainGenerator().generate(plugin("loans", true).withOption("layout.commonPackage", "{{basePackage}}.common"));

        Assertions.assertFalse(Files.exists(tempDir.resolve(BASE + "package-info.java")), "the root package is not a module");
        Assertions.assertTrue(source("common/package-info.java").contains("type = OPEN"));
        String books = source("books/package-info.java");
        Assertions.assertTrue(books.contains("displayName = \"Books\""), books);
        Assertions.assertTrue(books.contains("allowedDependencies = {\"common\"}"), books);
        String loans = source("loans/package-info.java");
        Assertions.assertTrue(loans.contains("displayName = \"Loans\""), loans);
        Assertions.assertTrue(loans.contains("allowedDependencies = {\"common\", \"books :: *\"}"), loans);

        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/jpa-pom.xml", tempDir.toString()));
    }

    /** Spring Modulith rejects a dependency on a module that does not exist. */
    @Test
    public void withoutCommonPackageThereIsNoCommonModule() throws Exception {
        new MainGenerator().generate(plugin("loans", true));

        Assertions.assertFalse(Files.exists(tempDir.resolve(BASE + "package-info.java")));
        String loans = source("loans/package-info.java");
        Assertions.assertTrue(loans.contains("allowedDependencies = {\"books :: *\"}"), loans);
    }
}
