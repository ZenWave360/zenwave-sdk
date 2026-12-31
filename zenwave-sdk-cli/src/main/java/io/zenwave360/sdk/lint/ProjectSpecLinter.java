package io.zenwave360.sdk.lint;

import io.zenwave360.language.eventmodeling.EventModeling;
import io.zenwave360.language.eventmodeling.project.SpecFileKind;
import io.zenwave360.sdk.lint.LintDiagnostic.Severity;

/**
 * Reports what is wrong in the {@code spec} block of a {@code project.md}, at its line, with the rules of the editor: the block
 * itself, a file that no place has, and an event model of no known format (spec:flows/project-spec#ps-r3).
 */
public class ProjectSpecLinter implements Linter {

    static final EventModeling EVENT_MODELING = new EventModeling();

    @Override
    public boolean supports(LintContext context) {
        return context.project() != null;
    }

    @Override
    public void lint(LintContext context) {
        ProjectSource project = context.project();
        for (var problem : project.problems()) {
            context.report(Severity.error, "spec.invalid", problem.getMessage(), null, project.location(problem.getLine(), null));
        }
        for (var missing : project.missing()) {
            String reason = missing.reason();
            context.report(Severity.error, "spec.file-missing", Character.toUpperCase(reason.charAt(0)) + reason.substring(1), null,
                    project.location(missing.file().getLine(), missing.file().getPath()));
        }
        for (var file : project.files(SpecFileKind.EVENT_MODELS)) {
            if (!isEventModel(file)) {
                String name = file.path().substring(Math.max(file.path().lastIndexOf('/'), file.path().lastIndexOf('\\')) + 1);
                context.report(Severity.error, "spec.format-unknown", name + " is not an event model of a known format", null,
                        project.location(file.line(), name));
            }
        }
    }

    static boolean isEventModel(ProjectSource.ProjectFile file) {
        return EVENT_MODELING.isEventModel(file.path(), file.text());
    }
}
