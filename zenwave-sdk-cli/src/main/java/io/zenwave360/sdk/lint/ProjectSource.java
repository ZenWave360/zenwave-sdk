package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.language.eventmodeling.project.ProjectSpec;
import io.zenwave360.language.eventmodeling.project.ProjectSpecProblem;
import io.zenwave360.language.eventmodeling.project.SpecEntry;
import io.zenwave360.language.eventmodeling.project.SpecFile;
import io.zenwave360.language.eventmodeling.project.SpecFileKind;
import io.zenwave360.language.zdl.ZdlParser;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.parsers.SpecResourceLoader;

/**
 * The files that the {@code spec} block of a {@code docs/project.md} names, each from the first of its places that has it: a
 * folder, from the root of the repository, or an address (spec:flows/project-spec#ps-r2, spec:flows/project-spec#ps-r3).
 */
public final class ProjectSource {

    /**
     * A file of the block.
     *
     * @param path absolute path, or the address when it was read from one
     * @param from the place that has it, as it is written, or null for the repository itself
     * @param line the line of the block that names it, from 1
     */
    public record ProjectFile(SpecFileKind kind, String path, String from, int line, String text) {}

    /** A path of the block that no place has, and why. */
    record MissingFile(SpecFile file, String reason) {}

    private static final Pattern ADDRESS = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]+:.*");

    private final String text;
    private final List<ProjectSpecProblem> problems;
    private final List<ProjectFile> files = new ArrayList<>();
    private final List<MissingFile> missing = new ArrayList<>();

    private ProjectSource(String text, List<ProjectSpecProblem> problems) {
        this.text = text;
        this.problems = problems;
    }

    static ProjectSource load(String projectFile, SpecResourceLoader loader) throws IOException {
        if (isAddress(projectFile)) {
            throw new ZenWaveException("projectFile is a local file: " + projectFile, ZenWaveException.EXIT_TOOL_FAILURE);
        }
        Path file = Path.of(projectFile).toAbsolutePath().normalize();
        String text = EventModelSource.read(file);
        ProjectSpec spec = ProjectSpec.read(text);
        if (spec == null) {
            // with nothing to check, a wrong file would pass for a good project
            throw new ZenWaveException("There is no spec block at the top of " + projectFile, ZenWaveException.EXIT_TOOL_FAILURE);
        }
        var source = new ProjectSource(text, spec.getProblems());
        Path folder = file.getParent();
        boolean isInDocs = folder.getFileName() != null && "docs".equals(folder.getFileName().toString()) && folder.getParent() != null;
        source.find(spec.getEntries(), isInDocs ? folder.getParent() : folder, loader);
        return source;
    }

    /** The files that were found, in the order of the block, each one once. */
    public List<ProjectFile> files() {
        return files;
    }

    public List<ProjectFile> files(SpecFileKind kind) {
        return files.stream().filter(file -> file.kind() == kind).toList();
    }

    List<ProjectSpecProblem> problems() {
        return problems;
    }

    List<MissingFile> missing() {
        return missing;
    }

    /** Whether every ZDL and ZFL is known: without one, checks against them would report false findings. */
    boolean isComplete() {
        return problems.isEmpty() && missing.stream().noneMatch(it -> it.file().getKind() == SpecFileKind.ZDL || it.file().getKind() == SpecFileKind.ZFL);
    }

    /**
     * The ZDL of the block that goes instead of {@code other}, another copy of the same module (spec:flows/project-spec#ps-r5), or
     * null. When two of the block have that id, which one is meant is not known.
     */
    ProjectFile zdlInsteadOf(String other, String otherText) {
        var zdls = files(SpecFileKind.ZDL);
        String id = new ZdlParser().readId(otherText);
        if (id == null || id.isBlank() || zdls.stream().anyMatch(zdl -> zdl.path().equalsIgnoreCase(other))) {
            return null;
        }
        var same = zdls.stream().filter(zdl -> id.equals(new ZdlParser().readId(zdl.text()))).toList();
        return same.size() == 1 ? same.get(0) : null;
    }

    /** The parser location of {@code written} in a line, or of the whole line. */
    int[] location(int line, String written) {
        var lines = text.lines().toList();
        String content = line <= lines.size() ? lines.get(line - 1) : "";
        int at = written != null ? content.indexOf(written) : -1;
        int start = at >= 0 ? at : content.length() - content.stripLeading().length();
        int end = at >= 0 ? at + written.length() : content.stripTrailing().length();
        return new int[] {0, 0, line, start, line, Math.max(start, end)};
    }

    private void find(List<SpecEntry> entries, Path repository, SpecResourceLoader loader) {
        var found = new LinkedHashMap<String, ProjectFile>();
        for (SpecEntry entry : entries) {
            List<String> places = entry.getFrom().isEmpty() ? List.of(".") : entry.getFrom();
            for (SpecFile file : entry.getFiles()) {
                var reasons = new ArrayList<String>();
                List<ProjectFile> here = List.of();
                for (String place : places) {
                    here = isAddress(place) ? atAddress(place, file, loader, reasons) : inFolder(repository, place, file, reasons);
                    if (!here.isEmpty()) {
                        break;
                    }
                }
                if (here.isEmpty() && !file.isDefault()) {
                    missing.add(new MissingFile(file, String.join(", and ", reasons)));
                }
                here.forEach(it -> found.putIfAbsent(it.kind() + " " + it.path().toLowerCase(Locale.ROOT), it));
            }
        }
        files.addAll(found.values());
    }

    private static List<ProjectFile> atAddress(String place, SpecFile file, SpecResourceLoader loader, List<String> reasons) {
        String address = place + "/" + encoded(String.join("/", file.getSegments()));
        try {
            return List.of(new ProjectFile(file.getKind(), address, place, file.getLine(), loader.load(URI.create(address))));
        } catch (IOException | IllegalArgumentException e) {
            reasons.add(address + " cannot be read: " + (e.getClass() == IOException.class ? e.getMessage() : e));
            return List.of();
        }
    }

    private static List<ProjectFile> inFolder(Path repository, String place, SpecFile file, List<String> reasons) {
        String from = ".".equals(place) ? null : place;
        try {
            var files = new ArrayList<ProjectFile>();
            for (Path path : paths(repository.resolve(place).normalize(), file)) {
                files.add(new ProjectFile(file.getKind(), path.toString(), from, file.getLine(), EventModelSource.read(path)));
            }
            if (files.isEmpty()) {
                reasons.add("there is no " + file.getPath() + (from != null ? " in " + from : ""));
            }
            return files;
        } catch (InvalidPathException e) { // Windows has no such names, as <context>.zdl in a template that is not filled in
            reasons.add("there is no " + file.getPath() + (from != null ? " in " + from : ""));
            return List.of();
        } catch (IOException e) {
            reasons.add(file.getPath() + (from != null ? " of " + from : "") + " cannot be read: " + e);
            return List.of();
        }
    }

    /** Only the folders of a path with a {@code *} are listed, and for a {@code **} those below too. */
    private static List<Path> paths(Path place, SpecFile file) throws IOException {
        List<Path> paths = List.of(place);
        for (int i = 0; i < file.getSegments().size(); i++) {
            int index = i;
            String segment = file.getSegments().get(index);
            var next = new ArrayList<Path>();
            for (Path folder : paths) {
                if (file.isAnyFolders(index)) {
                    next.addAll(foldersIn(folder, name -> file.matches(index, name)));
                } else if (!segment.contains("*")) {
                    next.add(folder.resolve(segment));
                } else if (Files.isDirectory(folder)) {
                    try (Stream<Path> children = Files.list(folder)) {
                        children.filter(child -> file.matches(index, child.getFileName().toString())).sorted().forEach(next::add);
                    }
                }
            }
            paths = next;
        }
        var files = new ArrayList<Path>();
        // two ** in a path reach the same folder in several ways
        for (Path path : new TreeSet<>(paths)) {
            if (Files.isRegularFile(path)) {
                files.add(EventModelSource.asOnDisk(path));
            }
        }
        return files;
    }

    /** The folder itself and those below it, without what is in a folder that is not wanted. */
    private static List<Path> foldersIn(Path root, Predicate<String> isWanted) throws IOException {
        var folders = new ArrayList<Path>();
        if (Files.isDirectory(root)) {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                    if (!folder.equals(root) && !isWanted.test(folder.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    folders.add(folder);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return folders;
    }

    private static boolean isAddress(String place) {
        return ADDRESS.matcher(place).matches();
    }

    private static String encoded(String path) {
        try {
            return new URI(null, null, "/" + path, null).toASCIIString().substring(1);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** Reads each address once, with a time limit, and says the status of the ones it cannot read. */
    static final class Loader extends SpecResourceLoader {

        private final Map<URI, String> texts = new HashMap<>();
        private final Map<URI, IOException> failures = new HashMap<>();

        Loader(List<AuthenticationValue> authentication) {
            withAuthentication(authentication);
        }

        @Override
        public String load(URI resource) throws IOException {
            if (!"http".equalsIgnoreCase(resource.getScheme()) && !"https".equalsIgnoreCase(resource.getScheme())) {
                return super.load(resource);
            }
            if (failures.containsKey(resource)) {
                throw failures.get(resource);
            }
            if (!texts.containsKey(resource)) {
                try {
                    var remote = loadRemote(resource, null, null);
                    if (remote.status() != 200) {
                        throw new IOException("HTTP " + remote.status());
                    }
                    texts.put(resource, new String(remote.body(), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    failures.put(resource, e);
                    throw e;
                }
            }
            return texts.get(resource);
        }
    }
}
