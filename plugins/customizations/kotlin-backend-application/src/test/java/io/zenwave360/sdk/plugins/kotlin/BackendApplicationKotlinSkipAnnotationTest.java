package io.zenwave360.sdk.plugins.kotlin;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** Nothing is generated for inputs, outputs and events with {@code @skip} (Kotlin). */
public class BackendApplicationKotlinSkipAnnotationTest {

    @TempDir
    Path tempDir;

    @Test
    public void nothingIsGeneratedForSkippedInputsOutputsAndEvents() throws Exception {
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:io/zenwave360/sdk/resources/zdl/skip-annotation.zdl")
                .withTargetFolder(tempDir.toString())
                .withOption("templates", "new " + BackendApplicationKotlinTemplates.class.getName())
                .withOption("skipFormatting", true)
                .withOption("haltOnFailFormatting", false));

        var names = new java.util.TreeSet<String>();
        try (Stream<Path> files = Files.walk(tempDir)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".kt")).toList()) {
                names.add(file.getFileName().toString());
                String source = Files.readString(file);
                for (String skipped : new String[] { "MemberData", "MemberSummary", "MemberDecision" }) {
                    Assertions.assertFalse(source.contains(skipped), skipped + " in " + file + ":\n" + source);
                }
            }
        }
        for (String generated : new String[] { "RegisterMember", "MemberDetails", "MemberApproved", "EventPublisher", "DefaultEventPublisher", "InMemoryEventPublisher" }) {
            Assertions.assertTrue(names.contains(generated + ".kt"), generated + " in " + names);
        }
        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/jpa-pom.xml", tempDir.toString()));
    }
}
