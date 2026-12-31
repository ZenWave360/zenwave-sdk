package io.zenwave360.sdk.lint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.zenwave360.language.zfl.semantic.ZflSemanticDiagnostic;
import io.zenwave360.sdk.lint.LintDiagnostic.Severity;
import io.zenwave360.sdk.utils.JSONPath;

/** What a {@link Linter} sees: the parsed ZDL or ZFL model, the event model, or the spec block of a project, of one file, and where to report findings. */
public final class LintContext {

    private final String file;
    private final Map<String, Object> zdlModel;
    private final ZflSource zfl;
    private final EventModelSource eventModel;
    private final ProjectSource project;
    private final List<String> notes = new ArrayList<>();
    private final List<LintDiagnostic> diagnostics = new ArrayList<>();

    public LintContext(String file, Map<String, Object> zdlModel) {
        this(file, zdlModel, null, null, null);
    }

    public LintContext(String file, ZflSource zfl) {
        this(file, null, zfl, null, null);
    }

    public LintContext(String file, EventModelSource eventModel) {
        this(file, null, null, eventModel, null);
    }

    public LintContext(String file, ProjectSource project) {
        this(file, null, null, null, project);
    }

    private LintContext(String file, Map<String, Object> zdlModel, ZflSource zfl, EventModelSource eventModel, ProjectSource project) {
        this.file = file;
        this.zdlModel = zdlModel;
        this.zfl = zfl;
        this.eventModel = eventModel;
        this.project = project;
    }

    /** Linted file, relative to the lint root, with forward slashes. */
    public String file() {
        return file;
    }

    /** Raw parser model of the linted ZDL file, or null when another kind of file is linted. */
    public Map<String, Object> zdlModel() {
        return zdlModel;
    }

    /** The linted ZFL file, or null when another kind of file is linted. */
    public ZflSource zfl() {
        return zfl;
    }

    /** The linted event model, or null when another kind of file is linted. */
    public EventModelSource eventModel() {
        return eventModel;
    }

    /** The linted {@code project.md}, with the files it names, or null when another kind of file is linted. */
    public ProjectSource project() {
        return project;
    }

    public boolean hasSyntaxErrors() {
        return eventModel == null && project == null && hasSyntaxErrors(zfl != null ? zfl.model() : zdlModel);
    }

    static boolean hasSyntaxErrors(Map<String, Object> model) {
        List<Map<String, Object>> problems = JSONPath.get(model, "$.problems[*]", List.of());
        return problems.stream().anyMatch(problem -> {
            Object path = problem.get("path");
            return "syntax".equals(path) || "parser".equals(path);
        });
    }

    /**
     * Reports a finding at the source location of {@code modelPath}, or of its closest located parent.
     *
     * @param ruleId stable, namespaced rule id, e.g. {@code zdl.unknown-type} or {@code acme.naming}
     * @param modelPath dotted path of the model element, e.g. {@code entities.Customer.fields.name}; also used to
     *        fingerprint the finding across commits, so it should identify it uniquely within its rule
     */
    public void report(Severity severity, String ruleId, String message, String modelPath) {
        report(severity, ruleId, message, modelPath, findLocation(modelPath));
    }

    /**
     * Reports a finding at an explicit parser location: {@code [startOffset, endOffset, line, column, endLine,
     * endColumn]} with 1-based lines and 0-based columns, as the ZDL parser produces them.
     */
    public void report(Severity severity, String ruleId, String message, String modelPath, int[] location) {
        int line = location != null && location.length > 2 ? Math.max(1, location[2]) : 1;
        int column = location != null && location.length > 3 ? Math.max(1, location[3] + 1) : 1;
        int endLine = location != null && location.length > 4 ? Math.max(line, location[4]) : line;
        int endColumn = location != null && location.length > 5 ? Math.max(column, location[5] + 1) : column;
        diagnostics.add(new LintDiagnostic(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath));
    }

    /** Reports a finding already located, such as one in a ZDL file that the linted ZFL file reads. */
    public void report(LintDiagnostic diagnostic) {
        diagnostics.add(diagnostic);
    }

    /** Reports a finding of the ZFL checks of dsl-kotlin with its own severity and place. */
    void report(String ruleId, ZflSemanticDiagnostic finding) {
        Severity severity = severity(finding.getSeverity());
        int[] location = null;
        if (finding.getSourceRef() != null) {
            int line = finding.getSourceRef().getLine();
            int column = finding.getSourceRef().getColumn() - 1;
            location = new int[] {0, 0, line, column, line, column};
        } else {
            // a finding about a whole system: at its name
            for (String system : zfl.lint().getModel().getSystems().keySet()) {
                if (finding.getMessage().startsWith("System '" + system + "'")) {
                    location = zfl.systemLocation(system);
                }
            }
        }
        report(severity, ruleId, finding.getMessage(), null, location);
    }

    static Severity severity(io.zenwave360.language.zfl.semantic.Severity severity) {
        return switch (severity) {
            case ERROR -> Severity.error;
            case WARNING -> Severity.warning;
            case INFO -> Severity.note;
        };
    }

    /** Something to say of the file that is not a finding. Only the text report has it. */
    void note(String note) {
        notes.add(note);
    }

    List<String> notes() {
        return notes;
    }

    List<LintDiagnostic> diagnostics() {
        return diagnostics;
    }

    private int[] findLocation(String path) {
        if (path == null || eventModel != null || project != null) return null;
        Map<String, Object> locations = JSONPath.get(zfl != null ? zfl.model() : zdlModel, "$.locations", Map.of());
        if (locations.get(path) instanceof int[] exact) return exact;
        String candidate = path;
        while (candidate.contains(".")) {
            candidate = candidate.substring(0, candidate.lastIndexOf('.'));
            if (locations.get(candidate) instanceof int[] parent) return parent;
        }
        return locations.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith(path + ".") && entry.getValue() instanceof int[])
                .map(entry -> (int[]) entry.getValue())
                .findFirst().orElse(null);
    }
}
