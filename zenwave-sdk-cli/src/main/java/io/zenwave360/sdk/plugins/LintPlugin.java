package io.zenwave360.sdk.plugins;

import java.util.List;
import java.util.stream.Stream;

import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.doc.DocumentedPlugin;
import io.zenwave360.sdk.lint.EventModelLinter;
import io.zenwave360.sdk.lint.LintProcessor;
import io.zenwave360.sdk.lint.LintReportWriter;
import io.zenwave360.sdk.lint.ProjectSpecLinter;
import io.zenwave360.sdk.lint.ZdlCallsLinter;
import io.zenwave360.sdk.lint.ZdlListenerLinter;
import io.zenwave360.sdk.lint.ZdlProblemsLinter;
import io.zenwave360.sdk.lint.ZdlReferencesLinter;
import io.zenwave360.sdk.lint.ZflModelCheckerLinter;
import io.zenwave360.sdk.lint.ZflProblemsLinter;
import io.zenwave360.sdk.lint.ZflSystemsLinter;
import io.zenwave360.sdk.parsers.ZDLParser;

/**
 * Lints a ZDL model ({@code zdlFile}), a ZFL flow ({@code zflFile}), an event model ({@code eventModelFile}) or all the
 * files of a project ({@code projectFile}) and writes one report (text, JSON or SARIF) to stdout or {@code output}.
 *
 * <p>Exit codes: {@code 0} no failing findings, {@code 1} errors found (or warnings with {@code strict}),
 * {@code 2} the tool failed.
 *
 * <p>The {@code linters} option selects the checks; this plugin's default is the full built-in set, and
 * only those for the kind of file given run. Presets are
 * plugins too: extend this class and set a different default {@code linters} list in the constructor. Custom
 * linters implement {@link io.zenwave360.sdk.lint.Linter} and are added with {@code --deps}.
 */
@DocumentedPlugin(
        summary = "Lints a ZDL model, a ZFL flow, an event model or all those of a project and reports findings as text, JSON or SARIF",
        mainOptions = { "zdlFile", "zflFile", "eventModelFile", "projectFile", "zdlFiles", "zflFiles", "linters", "format", "output", "strict", "root" })
public class LintPlugin extends Plugin {

    public static final List<String> ZDL_LINTERS = List.of(
            ZdlProblemsLinter.class.getName(),
            ZdlReferencesLinter.class.getName(),
            ZdlCallsLinter.class.getName(),
            ZdlListenerLinter.class.getName());

    public static final List<String> ZFL_LINTERS = List.of(
            ZflProblemsLinter.class.getName(),
            ZflSystemsLinter.class.getName(),
            ZflModelCheckerLinter.class.getName());

    public static final List<String> EVENT_MODEL_LINTERS = List.of(EventModelLinter.class.getName());

    public static final List<String> PROJECT_LINTERS = List.of(ProjectSpecLinter.class.getName());

    public LintPlugin() {
        withChain(ZDLParser.class, LintProcessor.class, LintReportWriter.class);
        withOption("continueOnZdlError", true);
        withOption("linters", Stream.of(PROJECT_LINTERS, ZDL_LINTERS, ZFL_LINTERS, EVENT_MODEL_LINTERS).flatMap(List::stream).toList());
    }

    @Override
    public <T extends Plugin> T processOptions() {
        if (getOptions().get("eventModelFile") != null || getOptions().get("projectFile") != null) {
            // its zdlFiles are what an event model is checked against, not a model to parse
            removeFromChain(ZDLParser.class);
        }
        return super.processOptions();
    }
}
