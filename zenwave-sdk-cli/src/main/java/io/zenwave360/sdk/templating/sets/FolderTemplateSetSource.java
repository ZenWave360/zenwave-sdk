package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

class FolderTemplateSetSource implements TemplateSetSource {

    private final Path root;

    FolderTemplateSetSource(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    Path root() {
        return root;
    }

    private Path resolve(String path) {
        String p = TemplateSetSource.normalize(path);
        return p == null ? null : root.resolve(p);
    }

    @Override
    public String getDescription() {
        return root.toString();
    }

    @Override
    public boolean exists(String path) {
        Path p = resolve(path);
        return p != null && Files.isRegularFile(p);
    }

    @Override
    public InputStream open(String path) throws IOException {
        Path p = resolve(path);
        if (p == null || !Files.isRegularFile(p)) {
            throw new IOException("File not found in template set " + getDescription() + ": " + path);
        }
        return Files.newInputStream(p);
    }

    @Override
    public List<String> list(String folder) throws IOException {
        Path dir = resolve(folder);
        if (dir == null || !Files.isDirectory(dir)) {
            return Collections.emptyList();
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(Files::isRegularFile)
                    .map(f -> root.relativize(f).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }
}
