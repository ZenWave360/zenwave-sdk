package io.zenwave360.sdk.lint;

import java.util.List;
import java.util.function.UnaryOperator;

import io.zenwave360.language.eventmodeling.navigation.DestinationConflict;
import io.zenwave360.language.eventmodeling.navigation.NavigationFix;
import io.zenwave360.language.eventmodeling.navigation.NavigationPlace;

/**
 * A source-normalized lint finding. Lines and columns are one-based.
 *
 * @param trace the steps that lead to the finding, empty when it has none
 * @param mermaid the same steps as a Mermaid sequence diagram, or null
 * @param format the id of the format of an event model, or null
 * @param eventModel where the event model says otherwise, for a finding in a ZDL, or null
 * @param fix the edits that correct it, which nothing applies, or null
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
        String format,
        NavigationPlace eventModel,
        NavigationFix fix) {

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, List.of(), null);
    }

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath, List<String> trace, String mermaid) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, trace, mermaid, null, null, null);
    }

    /** A finding in an event model. */
    static LintDiagnostic ofFormat(String format, String file, int line, int column, int endColumn, Severity severity, String ruleId, String message) {
        return new LintDiagnostic(file, line, column, line, endColumn, severity, ruleId, message, null, List.of(), null, format, null, null);
    }

    static LintDiagnostic ofConflict(DestinationConflict conflict, UnaryOperator<String> displayPath) {
        NavigationPlace zdl = conflict.getPlace();
        NavigationPlace model = conflict.getEventModel();
        NavigationFix fix = conflict.getFix();
        return new LintDiagnostic(displayPath.apply(zdl.getFile()), zdl.getLine(), zdl.getColumn(), zdl.getLine(), zdl.getEndColumn(),
                LintContext.severity(conflict.getSeverity()), conflict.getRuleId(), conflict.getMessage(), null, List.of(), null, null,
                new NavigationPlace(displayPath.apply(model.getFile()), model.getLine(), model.getColumn(), model.getEndColumn()),
                fix == null ? null : new NavigationFix(fix.getTitle(), displayPath.apply(fix.getFile()), fix.getEdits()));
    }

    public enum Severity {
        error, warning, note
    }
}
