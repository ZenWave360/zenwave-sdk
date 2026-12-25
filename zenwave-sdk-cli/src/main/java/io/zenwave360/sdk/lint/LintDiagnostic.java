package io.zenwave360.sdk.lint;

import java.util.List;

/**
 * A source-normalized lint finding. Lines and columns are one-based.
 *
 * @param trace the steps that lead to the finding, empty when it has none
 * @param mermaid the same steps as a Mermaid sequence diagram, or null
 * @param format the id of the format of an event model, or null
 */
public record LintDiagnostic(
        String file,
        int line,
        int column,
        int endLine,
        int endColumn,
        Severity severity,
        String ruleId,
        String message,
        String modelPath,
        List<String> trace,
        String mermaid,
        String format) {

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, List.of(), null);
    }

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath, List<String> trace, String mermaid) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, trace, mermaid, null);
    }

    /** A finding in an event model. */
    static LintDiagnostic ofFormat(String format, String file, int line, int column, int endColumn, Severity severity, String ruleId, String message) {
        return new LintDiagnostic(file, line, column, line, endColumn, severity, ruleId, message, null, List.of(), null, format);
    }

    public enum Severity {
        error, warning, note
    }
}
