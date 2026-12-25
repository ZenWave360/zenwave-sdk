package io.zenwave360.sdk.lint;

/** Reports the findings of the event model checks of dsl-kotlin, as they come: rule, severity, message, format and place. */
public class EventModelLinter implements Linter {

    @Override
    public boolean supports(LintContext context) {
        return context.eventModel() != null;
    }

    @Override
    public void lint(LintContext context) {
        var reading = context.eventModel().check();
        for (var finding : reading.getFindings()) {
            var place = finding.getSourceRef();
            context.report(LintDiagnostic.ofFormat(finding.getFormat(), context.file(), place.getLine(), place.getColumn(), finding.getEndColumn(),
                    LintContext.severity(finding.getSeverity()), finding.getRuleId(), finding.getMessage()));
        }
        if (reading.getModel() == null && reading.getFindings().isEmpty()) {
            context.note("no event model in this file");
        }
    }
}
