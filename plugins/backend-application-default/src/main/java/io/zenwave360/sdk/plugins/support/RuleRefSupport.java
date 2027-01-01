package io.zenwave360.sdk.plugins.support;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;

/**
 * References from generated code to a rule of the ZDL: {@code docs/models/bookings.zdl#rules.Booking.oneSlotPerBooking}.
 * The anchor is the path of the rule in the parsed model: {@code rules}, then its key, {@code <Aggregate>.<name>},
 * or only the name when its block has no aggregate.
 */
public class RuleRefSupport {

    private RuleRefSupport() {}

    public static String ruleKey(Map<?, ?> rule) {
        var aggregate = rule.get("aggregate");
        return aggregate == null || aggregate.toString().isBlank() ? String.valueOf(rule.get("name")) : aggregate + "." + rule.get("name");
    }

    public static String ruleRef(String zdlFile, String targetFolder, Map<?, ?> rule) {
        return displayPath(zdlFile, targetFolder) + "#rules." + ruleKey(rule);
    }

    /** The ZDL as seen from the generated project, never an absolute path of this machine nor the query of a URL. */
    static String displayPath(String zdlFile, String targetFolder) {
        if (zdlFile == null || zdlFile.isBlank()) {
            return "";
        }
        if (zdlFile.startsWith("classpath:")) {
            return zdlFile.substring("classpath:".length()).replaceFirst("^/+", "");
        }
        if (zdlFile.matches("^[a-zA-Z][a-zA-Z0-9+.-]+://.*") && !zdlFile.startsWith("file:")) {
            return zdlFile.replaceFirst("[?#].*$", "").replaceFirst("://[^/@]*@", "://");
        }
        var file = zdlFile.replaceFirst("^file:/*(?=[a-zA-Z]:)", "").replaceFirst("^file:/*", "/").replace('\\', '/');
        try {
            var project = Path.of(targetFolder == null || targetFolder.isBlank() ? "." : targetFolder).toAbsolutePath().normalize();
            return project.relativize(Path.of(file).toAbsolutePath().normalize()).toString().replace('\\', '/');
        } catch (InvalidPathException e) {
            return file.substring(file.lastIndexOf('/') + 1);
        } catch (IllegalArgumentException e) { // another drive
            return file.substring(file.lastIndexOf('/') + 1);
        }
    }
}
