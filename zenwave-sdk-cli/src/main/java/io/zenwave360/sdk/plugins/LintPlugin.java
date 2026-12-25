package io.zenwave360.sdk.plugins;

import java.util.List;
import java.util.stream.Stream;

import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.doc.DocumentedPlugin;
import io.zenwave360.sdk.lint.LintProcessor;
import io.zenwave360.sdk.lint.LintReportWriter;
import io.zenwave360.sdk.lint.ZdlCallsLinter;
import io.zenwave360.sdk.lint.ZdlListenerLinter;
import io.zenwave360.sdk.lint.ZdlProblemsLinter;
import io.zenwave360.sdk.lint.ZdlReferencesLinter;
import io.zenwave360.sdk.lint.ZflModelCheckerLinter;
import io.zenwave360.sdk.lint.ZflProblemsLinter;
import io.zenwave360.sdk.lint.ZflSystemsLinter;
import io.zenwave360.sdk.parsers.ZDLParser;

/**
 * Lints a ZDL model ({@code zdlFile}) or a ZFL flow ({@code zflFile}) and writes one report (text, JSON or SARIF) to stdout or {@code output}.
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
        summary = "Lints a ZDL model or a ZFL flow and reports findings as text, JSON or SARIF",
        mainOptions = { "zdlFile", "zflFile", "linters", "format", "output", "strict", "root" })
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

    public LintPlugin() {
        withChain(ZDLParser.class, LintProcessor.class, LintReportWriter.class);
        withOption("continueOnZdlError", true);
        withOption("linters", Stream.concat(ZDL_LINTERS.stream(), ZFL_LINTERS.stream()).toList());
    }
}
