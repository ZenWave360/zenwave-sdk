package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** Commands without parameters, creations that return a list and deletions that return the entity. */
public class BackendApplicationMethodBodiesTest {

    private static final String BASE = "src/main/java/io/zenwave360/example/";

    @TempDir
    Path tempDir;

    private String source(String file) throws Exception {
        return Files.readString(tempDir.resolve(BASE + file)).replaceAll("\\s+", " ");
    }

    @Test
    public void methodsWithoutInputListCreationsAndDeletionsWithReturnCompile() throws Exception {
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:zdl/library-books.zdl")
                .withTargetFolder(tempDir.toString())
                .withOption("haltOnFailFormatting", false));

        String events = source("books/core/application/mappers/EventsMapper.java");
        Assertions.assertTrue(events.contains("default io.zenwave360.example.books.core.domain.events.OverdueCheckRequested asOverdueCheckRequested() {"), events);

        String books = source("books/core/application/BooksServiceImpl.java");
        Assertions.assertTrue(books.contains("var books = List.of(book); return books;"), books);
        Assertions.assertTrue(books.contains("ensureCanRetireBook(existingBook); existingBook.setStatus(BookStatus.RETIRED);"), books);
        Assertions.assertFalse(books.contains("deleteById"), books);

        String shelves = source("books/core/application/ShelvesServiceImpl.java");
        Assertions.assertTrue(shelves.contains("shelfRepository.findById(id).orElseThrow(); shelfRepository.delete(shelf);"), shelves);
        Assertions.assertTrue(shelves.contains("shelf.ifPresent(shelfRepository::delete);"), shelves);
        Assertions.assertTrue(shelves.contains("return shelvesServiceMapper.asShelfSummary(shelf);"), shelves);
        Assertions.assertTrue(shelves.contains("shelfRepository.deleteById(id); }"), shelves);

        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/jpa-pom.xml", tempDir.toString()));
    }
}
