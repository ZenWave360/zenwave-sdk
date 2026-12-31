package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.zenwave360.language.eventmodeling.EventModeling;
import io.zenwave360.language.eventmodeling.lint.ZdlFile;
import io.zenwave360.language.eventmodeling.lint.ZflFile;
import io.zenwave360.language.eventmodeling.model.EventModelReading;
import io.zenwave360.language.eventmodeling.navigation.DestinationConflict;
import io.zenwave360.language.eventmodeling.navigation.EventModelFile;
import io.zenwave360.language.eventmodeling.navigation.NavigationMaps;
import io.zenwave360.language.eventmodeling.navigation.NavigationPlace;
import io.zenwave360.sdk.ZenWaveException;

/**
 * The text of an event model, with the ZDLs and the ZFLs offered to check it. All paths are absolute, and each ZDL or ZFL
 * is read only if a check needs it. Everything about event models lives in dsl-kotlin.
 */
public final class EventModelSource {

    private static final Logger log = LoggerFactory.getLogger(EventModelSource.class);
    private static final EventModeling EVENT_MODELING = new EventModeling();
    private static final NavigationMaps NAVIGATION_MAPS = new NavigationMaps(EVENT_MODELING);

    private final String path;
    private final String text;
    private final Offer offer;
    private final UnaryOperator<String> displayPath;
    private final List<ZdlFile> zdls;
    private final List<ZflFile> zfls;
    private EventModelReading reading;

    private EventModelSource(String path, String text, Offer offer, UnaryOperator<String> displayPath) throws IOException {
        this.path = path;
        this.text = text;
        this.offer = offer;
        this.displayPath = displayPath;
        this.zdls = new ArrayList<>(offer.zdls(path).stream().map(zdl -> ZdlFile.lazily(zdl.toString(), () -> readLazily(zdl))).toList());
        this.zfls = new ArrayList<>(offer.zfls(path).stream().map(zfl -> ZflFile.lazily(zfl.toString(), () -> readLazily(zfl))).toList());
        failWithoutTheNamedZdls();
    }

    static EventModelSource load(String eventModelFile, Offer offer) throws IOException {
        return load(eventModelFile, offer, UnaryOperator.identity());
    }

    static EventModelSource load(String eventModelFile, Offer offer, UnaryOperator<String> displayPath) throws IOException {
        Path file = asOnDisk(offer.absolute(eventModelFile));
        return new EventModelSource(file.toString(), read(file), offer, displayPath);
    }

    /**
     * With the name that the folder gives, as some file systems ignore the case. The library compares paths as texts, and
     * reads the format and a module without id from the name. The folders stay as the user writes them.
     */
    private static Path asOnDisk(Path file) throws IOException {
        return file.resolveSibling(file.toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName());
    }

    /** The event model, as the report writes its path. */
    String file() {
        return displayPath(path);
    }

    /** How the report writes the path of a file. */
    String displayPath(String file) {
        return displayPath.apply(file);
    }

    /** The model and its findings, computed once. */
    public EventModelReading check() {
        if (reading == null) {
            reading = withReadableFiles(() -> EVENT_MODELING.check(path, text, zdls, zfls));
        }
        return reading;
    }

    /**
     * The commands of this event model that go to another screen in their ZDL. The map is of all the event models of the
     * folder, because the screens of one may be in another.
     */
    List<DestinationConflict> destinationConflicts() throws IOException {
        var eventModels = eventModelsOfTheFolder();
        return withReadableFiles(() -> NAVIGATION_MAPS.destinationConflicts(eventModels, zdls, zfls)).stream()
                .filter(conflict -> conflict.getEventModels().stream().anyMatch(this::isHere)).toList();
    }

    /** Whether a place is in this event model, and not in another of the folder. */
    boolean isHere(NavigationPlace place) {
        return place.getFile().equals(path);
    }

    private List<EventModelFile> eventModelsOfTheFolder() throws IOException {
        var eventModels = new ArrayList<>(List.of(new EventModelFile(path, text)));
        try (Stream<Path> files = Files.list(Path.of(path).getParent())) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                if (!isThisOne(file) && NAVIGATION_MAPS.isInMap(file.toString(), path)) {
                    try {
                        eventModels.add(new EventModelFile(file.toString(), read(file)));
                    } catch (IOException e) {
                        warn(new UnreadableFile(file, e));
                    }
                }
            }
        }
        return eventModels;
    }

    /** The library takes two names that differ only in the case for one file, so the one that is asked for has to be it. */
    private boolean isThisOne(Path file) throws IOException {
        return file.toString().equalsIgnoreCase(path) || Files.isSameFile(file, Path.of(path));
    }

    /**
     * A ZDL or ZFL that cannot be read is left out, with a warning, and the check starts again: with an empty text it
     * would still be a module. One that the user named is a failure.
     */
    private <T> T withReadableFiles(Supplier<T> check) {
        while (true) {
            try {
                return check.get();
            } catch (UnreadableFile e) {
                String unreadable = e.file.toString();
                boolean wasOffered = zdls.removeIf(zdl -> zdl.getPath().equals(unreadable)) | zfls.removeIf(zfl -> zfl.getPath().equals(unreadable));
                if (offer.names(e.file) || !wasOffered) {
                    throw e;
                }
                warn(e);
                failWithoutTheNamedZdls();
            }
        }
    }

    private static void warn(UnreadableFile e) {
        log.warn("{}. It is not used to check the event model", e.getMessage());
    }

    /** Without ZDLs a missing module is not an error, so a wrong path would pass for a good event model. */
    private void failWithoutTheNamedZdls() {
        if (offer.zdlFiles != null && zdls.isEmpty()) {
            throw new ZenWaveException("There is no ZDL in zdlFiles: " + String.join(", ", offer.zdlFiles), ZenWaveException.EXIT_TOOL_FAILURE);
        }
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
            return Stream.of(zdlFiles, zflFiles).filter(Objects::nonNull).flatMap(List::stream).anyMatch(name -> absolute(name).toString().equalsIgnoreCase(file.toString()));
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
                for (String name : named.stream().filter(name -> !name.isBlank()).toList()) {
                    Path path = absolute(name);
                    if (Files.isDirectory(path)) {
                        // a folder that the user names is offered whatever its name: only what it has inside is looked at
                        String inside = path.resolve("_").toString();
                        walk(path, extension, child -> EVENT_MODELING.isOffered(child, eventModel) || EVENT_MODELING.isOffered(child, inside), files);
                    } else if (Files.exists(path)) {
                        files.add(asOnDisk(path));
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
