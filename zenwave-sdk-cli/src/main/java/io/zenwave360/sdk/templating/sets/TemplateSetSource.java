package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import io.zenwave360.jsonrefparser.AuthenticationValue;

/**
 * Read-only view of a template set root (folder, zip, classpath dir, HTTP).
 * All paths are set-relative, use '/' and must not escape the root.
 */
public interface TemplateSetSource extends AutoCloseable {

    String MANIFEST_FILE = "zenwave-templates.yml";
    String TESTS_FOLDER = "tests";

    /** Human readable description for error messages (path, zip file, classpath dir). */
    String getDescription();

    /** True if the set-relative file exists. Invalid (escaping) paths do not exist. */
    boolean exists(String path);

    /** Opens a set-relative file; caller closes the stream. */
    InputStream open(String path) throws IOException;

    /**
     * Set-relative paths of all files (recursive, sorted) under {@code folder}; empty if the folder does not exist.
     * Sources that cannot list (HTTP) throw {@link UnsupportedOperationException}.
     */
    List<String> list(String folder) throws IOException;

    /**
     * True if templates inherited from the base templatesFolder may be overridden implicitly by relative path.
     * Sources that cannot list/probe cheaply (HTTP) return false: inherited locations are not looked up in the set.
     */
    default boolean supportsImplicitOverride() {
        return true;
    }

    /**
     * True if the file was already fetched and found (remote sources); lets explicit manifest entries be served from a
     * source without implicit override even when their path is under the base templatesFolder.
     */
    default boolean isFetched(String path) {
        return false;
    }

    /** Hint: these set-relative files will be read (remote sources fetch them in parallel). */
    default void prefetch(Collection<String> paths) {}

    /** Files under {@code tests/}. */
    default List<String> listTests() throws IOException {
        return list(TESTS_FOLDER);
    }

    /** Raw manifest text (UTF-8). */
    default String readManifest() throws IOException {
        return readString(MANIFEST_FILE);
    }

    default String readString(String path) throws IOException {
        try (InputStream in = open(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Override
    default void close() {}

    static TemplateSetSource folder(Path dir) {
        return new FolderTemplateSetSource(dir);
    }

    /** Zip file; a single top-level directory is stripped if the manifest is not at the zip root. */
    static TemplateSetSource zip(Path zipFile) {
        try {
            return new ZipTemplateSetSource(zipFile);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot open template set zip " + zipFile, e);
        }
    }

    /** Classpath directory (optional {@code classpath:} prefix and leading '/'), resolved with the project class loader. */
    static TemplateSetSource classpath(String dir) {
        return new ClasspathTemplateSetSource(dir);
    }

    /**
     * Remote set: {@code url} is the manifest URL (or a directory URL ending in '/'); https only unless
     * {@code allowInsecureTemplates=true}. {@code options}: {@code templatesOffline}, {@code templatesRefresh}, {@code allowInsecureTemplates}.
     */
    static TemplateSetSource http(String url, List<AuthenticationValue> authentication, Map<String, ?> options) {
        return HttpTemplateSetSource.of(url, authentication, options);
    }

    /** Normalizes a set-relative path; null if it is absolute or escapes the root. */
    static String normalize(String path) {
        if (path == null) {
            return null;
        }
        String p = path.replace('\\', '/');
        if (p.startsWith("/") || p.matches("^[A-Za-z]:.*")) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String s : p.split("/")) {
            if (s.isEmpty() || s.equals(".")) {
                continue;
            }
            if (s.equals("..")) {
                if (parts.isEmpty()) {
                    return null;
                }
                parts.remove(parts.size() - 1);
            } else {
                parts.add(s);
            }
        }
        return String.join("/", parts);
    }
}
