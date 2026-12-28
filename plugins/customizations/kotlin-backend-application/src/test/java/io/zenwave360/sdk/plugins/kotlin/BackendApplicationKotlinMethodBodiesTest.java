package io.zenwave360.sdk.plugins.kotlin;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** Commands without parameters, creations that return a list and deletions that return the entity (Kotlin). */
class BackendApplicationKotlinMethodBodiesTest {

    private static final String BASE = "src/main/kotlin/io/zenwave360/example/";

    @TempDir
    Path tempDir;

    private String source(String file) throws Exception {
        return Files.readString(tempDir.resolve(BASE + file)).replaceAll("\\s+", " ");
    }

    @Test
    void methodsWithoutInputListCreationsAndDeletionsWithReturnCompile() throws Exception {
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:zdl/library-books.zdl")
                .withTargetFolder(tempDir.toString())
                .withOption("templates", "new " + BackendApplicationKotlinTemplates.class.getName())
                .withOption("skipFormatting", true)
                .withOption("haltOnFailFormatting", false));

        String events = source("books/core/application/mappers/EventsMapper.kt");
        Assertions.assertTrue(events.contains("return io.zenwave360.example.books.core.domain.events.OverdueCheckRequested()"), events);
        String books = source("books/core/application/BooksServiceImpl.kt");
        Assertions.assertTrue(books.contains("existingBook.status = BookStatus.RETIRED"), books);
        String shelves = source("books/core/application/ShelvesServiceImpl.kt");
        Assertions.assertTrue(shelves.contains("shelfRepository.delete(shelf)"), shelves);
        Assertions.assertTrue(shelves.contains("return shelvesServiceMapper.asShelfSummary(shelf)"), shelves);

        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/jpa-pom.xml", tempDir.toString()));
    }
}
