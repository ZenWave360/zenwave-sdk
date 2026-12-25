package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.zenwave360.language.eventmodeling.EventModeling;
import io.zenwave360.language.eventmodeling.lint.ZdlFile;
import io.zenwave360.language.eventmodeling.lint.ZflFile;
import io.zenwave360.language.eventmodeling.model.EventModelReading;
import io.zenwave360.sdk.ZenWaveException;

/**
 * The text of an event model, with the ZDLs and the ZFLs offered to check it. All paths are absolute, and each ZDL or ZFL
 * is read only if a check needs it. Everything about event models lives in dsl-kotlin.
 */
public final class EventModelSource {

    private static final Logger log = LoggerFactory.getLogger(EventModelSource.class);
    private static final EventModeling EVENT_MODELING = new EventModeling();

    private final String path;
    private final String text;
    private final Offer offer;
    private final List<Path> zdls;
    private final List<Path> zfls;
    private EventModelReading reading;

    private EventModelSource(String path, String text, Offer offer) throws IOException {
        this.path = path;
        this.text = text;
        this.offer = offer;
        this.zdls = offer.zdls(path);
        this.zfls = offer.zfls(path);
    }

    static EventModelSource load(String eventModelFile, Offer offer) throws IOException {
        Path file = offer.absolute(eventModelFile);
        return new EventModelSource(file.toString(), read(file), offer);
    }

    /**
     * The model and its findings, computed once. A ZDL or ZFL that cannot be read is left out, with a warning, and the
     * check starts again: with an empty text it would still be a module. One that the user named is a failure.
     */
    public EventModelReading check() {
        var unreadable = new HashSet<Path>();
        while (reading == null) {
            try {
                reading = check(unreadable);
            } catch (UnreadableFile e) {
                if (offer.names(e.file) || !unreadable.add(e.file)) {
                    throw e;
                }
                log.warn("{}. It is not used to check the event model", e.getMessage());
            }
        }
        return reading;
    }

    private EventModelReading check(Set<Path> unreadable) {
        return EVENT_MODELING.check(path, text,
                zdls.stream().filter(zdl -> !unreadable.contains(zdl)).map(zdl -> ZdlFile.lazily(zdl.toString(), () -> readLazily(zdl))).toList(),
                zfls.stream().filter(zfl -> !unreadable.contains(zfl)).map(zfl -> ZflFile.lazily(zfl.toString(), () -> readLazily(zfl))).toList());
    }

    /**
     * The files that the user names, or the ones under the working folder when that option is null.
     *
     * @param zdlFiles files or folders
     * @param zflFiles files or folders
     */
    record Offer(List<String> zdlFiles, List<String> zflFiles, Path workingFolder) {

        private static final Pattern NOT_LOCAL = Pattern.compile("(classpath|file):.*|[a-z][a-z0-9+.-]+:/.*", Pattern.CASE_INSENSITIVE);

        List<Path> zdls(String eventModel) throws IOException {
            return files(zdlFiles, ".zdl", eventModel);
        }

        List<Path> zfls(String eventModel) throws IOException {
            return files(zflFiles, ".zfl", eventModel);
        }

        /** Whether the user names that very file, not a folder that has it. */
        boolean names(Path file) {
            return Stream.of(zdlFiles, zflFiles).filter(Objects::nonNull).flatMap(List::stream).anyMatch(name -> absolute(name).equals(file));
        }

        Path absolute(String file) {
            if (NOT_LOCAL.matcher(file).matches()) {
                throw new ZenWaveException("Only local files are accepted to check an event model: " + file, ZenWaveException.EXIT_TOOL_FAILURE);
            }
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
                    if (child.toString().toLowerCase(Locale.ROOT).endsWith(extension) && offered.test(child.toString())) {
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
            throw new UnreadableFile(file, e);
        }
    }

    private static final class UnreadableFile extends RuntimeException {
        private final transient Path file;

        /** Without a cause, whose message may not have the path. */
        UnreadableFile(Path file, IOException error) {
            super("Unable to read " + file + " (" + error + ")");
            this.file = file;
        }
    }
}
