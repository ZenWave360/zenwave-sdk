package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.language.eventmodeling.lint.ZdlFile;
import io.zenwave360.language.eventmodeling.lint.ZflFile;
import io.zenwave360.language.eventmodeling.navigation.EventModelFile;
import io.zenwave360.language.eventmodeling.project.SpecFileKind;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.parsers.SpecResourceLoader;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.utils.ClassLoaderUtils;
import io.zenwave360.sdk.processors.Processor;
import io.zenwave360.sdk.utils.NamingUtils;

/**
 * Runs the configured {@link Linter}s, in order, over the parsed ZDL or ZFL model, the event model, or each file of a project, and stores
 * their findings for {@link LintReportWriter}. A linter that cannot be loaded or throws is recorded as a tool failure, and the
 * remaining linters still run.
 */
public class LintProcessor implements Processor {

    private static final String LINTERS_PACKAGE = LintProcessor.class.getPackageName();

    private static final Comparator<LintDiagnostic> ORDER = Comparator
            .comparing(LintDiagnostic::file)
            .thenComparingInt(LintDiagnostic::line)
            .thenComparingInt(LintDiagnostic::column)
            .thenComparing(LintDiagnostic::ruleId)
            .thenComparing(LintDiagnostic::message);

    @DocumentedOption(description = "Linters to run, in order (comma separated). Fully qualified class names, "
            + "or simple names of the built-in linters in io.zenwave360.sdk.lint (e.g. ZdlProblemsLinter)")
    public List<String> linters = List.of();

    @DocumentedOption(description = "Base directory for reported file paths. Defaults to the working directory")
    public String root;

    public String zdlFile;

    @DocumentedOption(description = "ZFL file to lint, instead of a ZDL file. The ZDLs of its systems are read from their @zdl")
    public String zflFile;

    @DocumentedOption(description = "Event model to check against the ZDLs and the ZFLs, instead of a ZDL file: "
            + "Markdown with Mermaid event models (.md), Mermaid (.mmd, .mermaid) or Emlang (.em.yaml, .em.yml)")
    public String eventModelFile;

    @DocumentedOption(description = "docs/project.md of a project, instead of a ZDL file: checks every ZDL, ZFL and event model that "
            + "its spec block names, and that its other files exist")
    public String projectFile;

    @DocumentedOption(description = "With eventModelFile or projectFile, ZDL files or folders to check it against (comma separated). "
            + "Defaults to those of the project or, for an eventModelFile, to every ZDL under the working directory, without hidden and generated folders")
    public List<String> zdlFiles;

    @DocumentedOption(description = "With eventModelFile or projectFile, ZFL files or folders with the flows behind its steps (comma separated). "
            + "Defaults to those of the project or, for an eventModelFile, to every ZFL under the working directory, without hidden and generated folders")
    public List<String> zflFiles;

    public List<AuthenticationValue> authentication = List.of();

    @Override
    public Map<String, Object> process(Map<String, Object> contextModel) {
        Path lintRoot = Path.of(root != null ? root : "").toAbsolutePath().normalize();
        if (Stream.of(zdlFile, zflFile, eventModelFile, projectFile).filter(Objects::nonNull).count() > 1) {
            throw new ZenWaveException("Lint checks one file per run: pass zdlFile, zflFile, eventModelFile or projectFile. "
                    + "The ZDLs and ZFLs of an event model go in zdlFiles and zflFiles", ZenWaveException.EXIT_TOOL_FAILURE);
        }
        var contexts = projectFile != null ? projectContexts(lintRoot)
                : List.of(zflFile != null ? zflContext(lintRoot)
                : eventModelFile != null ? eventModelContext(lintRoot)
                : new LintContext(displayPath(lintRoot, zdlFile), (Map<String, Object>) contextModel.get("zdl")));
        var toolFailures = new ArrayList<String>();

        for (String linterName : new LinkedHashSet<>(linters)) {
            Linter linter;
            try {
                linter = instantiate(linterName);
            } catch (Exception | LinkageError e) {
                toolFailures.add("Linter '" + linterName + "' failed: " + rootMessage(e));
                continue;
            }
            for (LintContext context : contexts) {
                try {
                    if (linter.supports(context) && !(linter.requiresValidSyntax() && context.hasSyntaxErrors())) {
                        linter.lint(context);
                    }
                } catch (Exception | LinkageError e) {
                    toolFailures.add("Linter '" + linterName + "' failed" + (contexts.size() > 1 ? " in " + context.file() : "") + ": " + rootMessage(e));
                }
            }
        }

        // several event models of a project report the same conflict in a ZDL
        var reported = new HashSet<List<Object>>();
        var diagnostics = new ArrayList<>(contexts.stream().flatMap(context -> context.diagnostics().stream())
                .filter(it -> contexts.size() == 1 || reported.add(List.of(it.file(), it.line(), it.column(), it.ruleId(), it.message()))).toList());
        diagnostics.sort(ORDER);
        contextModel.put(LintRun.MODEL_PROPERTY, new LintRun(lintRoot, contexts.size(), List.copyOf(diagnostics), List.copyOf(toolFailures),
                contexts.stream().flatMap(context -> context.notes().stream().map(note -> context.file() + ": " + note)).toList(),
                usedFiles(lintRoot, contexts.get(0))));
        return contextModel;
    }

    private static LintRun.Project usedFiles(Path lintRoot, LintContext context) {
        return context.project() == null ? null : new LintRun.Project(context.file(), context.project().files().stream()
                .map(file -> new LintRun.UsedFile(file.kind().getKey(), displayPath(lintRoot, file.path()), file.from())).toList());
    }

    /** The {@code project.md} first, then each ZDL, ZFL and event model that its block names. */
    private List<LintContext> projectContexts(Path lintRoot) {
        try {
            var loader = new ProjectSource.Loader(authentication);
            var project = ProjectSource.load(projectFile, loader);
            var contexts = new ArrayList<>(List.of(new LintContext(displayPath(lintRoot, projectFile), project)));

            var zdls = new ArrayList<ZdlFile>();
            for (var zdl : project.files(SpecFileKind.ZDL)) {
                zdls.add(new ZdlFile(zdl.path(), zdl.text(), true));
                var model = new ZDLParser().withZdlFile(zdl.path()).withAuthentication(authentication).parse();
                contexts.add(new LintContext(displayPath(lintRoot, zdl.path()), (Map<String, Object>) model.get("zdl")));
            }

            var zfls = new ArrayList<ZflFile>();
            boolean isComplete = project.isComplete();
            for (var zfl : project.files(SpecFileKind.ZFL)) {
                zfls.add(new ZflFile(zfl.path(), zfl.text()));
                var source = ZflSource.load(zfl.path(), loader, file -> displayPath(lintRoot, file), project);
                contexts.add(new LintContext(displayPath(lintRoot, zfl.path()), source));
                isComplete &= source.unusableZdls().stream().allMatch(ZflSource.UnusableZdl::found);
                // the ZDLs that only a flow names are of other systems
                for (String path : source.zdlPaths()) {
                    if (zdls.stream().noneMatch(zdl -> zdl.getPath().equalsIgnoreCase(path))) {
                        zdls.add(new ZdlFile(path, loader.load(path)));
                    }
                }
            }

            var eventModels = project.files(SpecFileKind.EVENT_MODELS).stream().filter(ProjectSpecLinter::isEventModel).toList();
            var ofProject = new EventModelSource.OfProject(eventModels.stream().map(file -> new EventModelFile(file.path(), file.text())).toList(),
                    zdls, zfls, isComplete);
            var offer = new EventModelSource.Offer(zdlFiles, zflFiles, Path.of(""));
            for (var file : eventModels) {
                var eventModel = EventModelSource.ofProject(file, ofProject, offer, path -> displayPath(lintRoot, path));
                contexts.add(new LintContext(eventModel.file(), eventModel));
            }
            return contexts;
        } catch (NoSuchFileException e) {
            throw new ZenWaveException("File not found: " + e.getFile(), ZenWaveException.EXIT_TOOL_FAILURE, e);
        } catch (IOException e) {
            throw new ZenWaveException("Unable to read the files of " + projectFile + ": " + rootMessage(e), ZenWaveException.EXIT_TOOL_FAILURE, e);
        }
    }

    private LintContext zflContext(Path lintRoot) {
        try {
            var loader = new SpecResourceLoader().withAuthentication(authentication);
            return new LintContext(displayPath(lintRoot, zflFile), ZflSource.load(zflFile, loader, file -> displayPath(lintRoot, file)));
        } catch (IOException e) {
            throw new ZenWaveException("Unable to read " + zflFile + ": " + rootMessage(e), ZenWaveException.EXIT_TOOL_FAILURE, e);
        }
    }

    private LintContext eventModelContext(Path lintRoot) {
        try {
            var offer = new EventModelSource.Offer(zdlFiles, zflFiles, Path.of(""));
            var eventModel = EventModelSource.load(eventModelFile, offer, file -> displayPath(lintRoot, file));
            return new LintContext(eventModel.file(), eventModel);
        } catch (NoSuchFileException e) {
            throw new ZenWaveException("File not found: " + e.getFile(), ZenWaveException.EXIT_TOOL_FAILURE, e);
        } catch (IOException e) {
            throw new ZenWaveException("Unable to read " + eventModelFile + ": " + rootMessage(e), ZenWaveException.EXIT_TOOL_FAILURE, e);
        }
    }

    private Linter instantiate(String name) throws ReflectiveOperationException {
        Class<?> linterClass = loadLinterClass(name.trim());
        if (!Linter.class.isAssignableFrom(linterClass)) {
            throw new IllegalArgumentException(linterClass.getName() + " does not implement " + Linter.class.getName());
        }
        return (Linter) linterClass.getDeclaredConstructor().newInstance();
    }

    private Class<?> loadLinterClass(String name) throws ClassNotFoundException {
        var candidates = new ArrayList<String>();
        if (name.contains(".")) {
            candidates.add(name);
        } else {
            String typeName = NamingUtils.asJavaTypeName(name);
            for (String simpleName : List.of(name, typeName)) {
                candidates.add(LINTERS_PACKAGE + "." + simpleName);
                candidates.add(LINTERS_PACKAGE + "." + simpleName + "Linter");
            }
        }
        ClassLoader classLoader = ClassLoaderUtils.getClassLoader();
        for (String candidate : candidates) {
            try {
                return Class.forName(candidate, true, classLoader);
            } catch (ClassNotFoundException ignored) {
                // try next candidate
            }
        }
        throw new ClassNotFoundException("linter class not found: " + name);
    }

    private static String displayPath(Path root, String file) {
        if (file == null) {
            return "-";
        }
        if (file.startsWith("classpath:") || file.contains("://")) {
            return file;
        }
        Path normalized = Path.of(file).toAbsolutePath().normalize();
        String value;
        try {
            value = root.relativize(normalized).toString();
        } catch (IllegalArgumentException e) {
            value = normalized.toString();
        }
        return value.replace('\\', '/');
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() != null ? current.getMessage() : current.getClass().getSimpleName();
    }
}
