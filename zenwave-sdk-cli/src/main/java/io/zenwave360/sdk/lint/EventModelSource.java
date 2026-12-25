package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Predicate;

import io.zenwave360.language.eventmodeling.EventModeling;
import io.zenwave360.language.eventmodeling.lint.ZdlFile;
import io.zenwave360.language.eventmodeling.lint.ZflFile;
import io.zenwave360.language.eventmodeling.model.EventModelReading;

/**
 * The text of an event model, with the ZDLs and the ZFLs offered to check it. All paths are absolute, and each ZDL or ZFL
 * is read only if a check needs it. Everything about event models lives in dsl-kotlin.
 */
public final class EventModelSource {

    private static final EventModeling EVENT_MODELING = new EventModeling();

    private final String path;
    private final String text;
    private final List<ZdlFile> zdls;
    private final List<ZflFile> zfls;
    private EventModelReading reading;

    private EventModelSource(String path, String text, List<ZdlFile> zdls, List<ZflFile> zfls) {
        this.path = path;
        this.text = text;
        this.zdls = zdls;
        this.zfls = zfls;
    }

    static EventModelSource load(String eventModelFile, Offer offer) throws IOException {
        Path file = offer.absolute(eventModelFile);
        String path = file.toString();
        return new EventModelSource(path, read(file),
                offer.zdls(path).stream().map(zdl -> ZdlFile.lazily(zdl.toString(), () -> readLazily(zdl))).toList(),
                offer.zfls(path).stream().map(zfl -> ZflFile.lazily(zfl.toString(), () -> readLazily(zfl))).toList());
    }

    /** The model and its findings, computed once. */
    public EventModelReading check() {
        if (reading == null) {
            reading = EVENT_MODELING.check(path, text, zdls, zfls);
        }
        return reading;
    }

    /**
     * The files that the user names, or the ones under the working folder when that option is null.
     *
     * @param zdlFiles files or folders
     * @param zflFiles files or folders
     */
    record Offer(List<String> zdlFiles, List<String> zflFiles, Path workingFolder) {

        List<Path> zdls(String eventModel) throws IOException {
            return files(zdlFiles, ".zdl", eventModel);
        }

        List<Path> zfls(String eventModel) throws IOException {
            return files(zflFiles, ".zfl", eventModel);
        }

        Path absolute(String file) {
            return workingFolder.toAbsolutePath().resolve(file).normalize();
        }

        private List<Path> files(List<String> named, String extension, String eventModel) throws IOException {
            var files = new TreeSet<Path>();
            if (named == null) {
                walk(absolute(""), extension, path -> EVENT_MODELING.isOffered(path, eventModel), files);
            } else {
                for (String name : named) {
                    Path path = absolute(name);
                    if (Files.isDirectory(path)) {
                        // a folder that the user names is offered whatever its name: only what it has inside is looked at
                        String inside = path.resolve("_").toString();
                        walk(path, extension, child -> EVENT_MODELING.isOffered(child, eventModel) || EVENT_MODELING.isOffered(child, inside), files);
                    } else if (Files.exists(path)) {
                        files.add(path);
                    } else {
                        throw new NoSuchFileException(path.toString());
                    }
                }
            }
            return List.copyOf(files);
        }

        private static void walk(Path folder, String extension, Predicate<String> offered, TreeSet<Path> files) throws IOException {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path child, BasicFileAttributes attributes) {
                    return child.equals(folder) || offered.test(child.toString()) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
                }

                @Override
                public FileVisitResult visitFile(Path child, BasicFileAttributes attributes) {
                    if (child.toString().endsWith(extension) && offered.test(child.toString())) {
                        files.add(child);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path child, IOException error) {
                    return FileVisitResult.CONTINUE; // a folder that cannot be opened has nothing to offer
                }
            });
        }
    }

    /** Bytes that are not UTF-8 are replaced: one odd file among all the offered ones is no reason to stop. */
    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    private static String readLazily(Path file) {
        try {
            return read(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + file, e);
        }
    }
}
