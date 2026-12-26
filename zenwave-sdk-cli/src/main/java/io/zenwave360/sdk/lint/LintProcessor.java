package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.parsers.SpecResourceLoader;
import io.zenwave360.sdk.utils.ClassLoaderUtils;
import io.zenwave360.sdk.processors.Processor;
import io.zenwave360.sdk.utils.NamingUtils;

/**
 * Runs the configured {@link Linter}s, in order, over the parsed ZDL or ZFL model, or the event model, and stores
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

    @DocumentedOption(description = "With eventModelFile, ZDL files or folders to check it against (comma separated). "
            + "Defaults to every ZDL under the working directory, without hidden and generated folders")
    public List<String> zdlFiles;

    @DocumentedOption(description = "With eventModelFile, ZFL files or folders with the flows behind its steps (comma separated). "
            + "Defaults to every ZFL under the working directory, without hidden and generated folders")
    public List<String> zflFiles;

    public List<AuthenticationValue> authentication = List.of();

    @Override
    public Map<String, Object> process(Map<String, Object> contextModel) {
        Path lintRoot = Path.of(root != null ? root : "").toAbsolutePath().normalize();
        if (Stream.of(zdlFile, zflFile, eventModelFile).filter(Objects::nonNull).count() > 1) {
            throw new ZenWaveException("Lint checks one file per run: pass zdlFile, zflFile or eventModelFile. "
                    + "The ZDLs and ZFLs of an event model go in zdlFiles and zflFiles", ZenWaveException.EXIT_TOOL_FAILURE);
        }
        var context = zflFile != null ? zflContext(lintRoot)
                : eventModelFile != null ? eventModelContext(lintRoot)
                : new LintContext(displayPath(lintRoot, zdlFile), (Map<String, Object>) contextModel.get("zdl"));
        var toolFailures = new ArrayList<String>();
        boolean syntaxErrors = context.hasSyntaxErrors();

        for (String linterName : new LinkedHashSet<>(linters)) {
            try {
                Linter linter = instantiate(linterName);
                if (!linter.supports(context)) {
                    continue;
                }
                if (syntaxErrors && linter.requiresValidSyntax()) {
                    continue;
                }
                linter.lint(context);
            } catch (Exception | LinkageError e) {
                toolFailures.add("Linter '" + linterName + "' failed: " + rootMessage(e));
            }
        }

        var diagnostics = new ArrayList<>(context.diagnostics());
        diagnostics.sort(ORDER);
        contextModel.put(LintRun.MODEL_PROPERTY, new LintRun(lintRoot, 1, List.copyOf(diagnostics), List.copyOf(toolFailures),
                context.notes().stream().map(note -> context.file() + ": " + note).toList()));
        return contextModel;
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
            return new LintContext(displayPath(lintRoot, eventModelFile), eventModel);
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
