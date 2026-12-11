package io.zenwave360.sdk.templating.sets;

/**
 * Minimal semver range matcher: space or comma separated comparators ({@code >= > <= < =} or bare version),
 * all must hold. Qualifiers ({@code -SNAPSHOT}) are ignored; missing parts count as 0.
 */
final class VersionRange {

    private VersionRange() {
    }

    /** @throws IllegalArgumentException if range or version is malformed */
    static boolean matches(String range, String version) {
        int[] v = parse(version);
        String[] comparators = range.trim().split("[\\s,]+");
        for (int i = 0; i < comparators.length; i++) {
            String c = comparators[i];
            if (c.isEmpty()) {
                continue;
            }
            String op = "=";
            for (String candidate : new String[] {">=", "<=", ">", "<", "="}) {
                if (c.startsWith(candidate)) {
                    op = candidate;
                    c = c.substring(candidate.length());
                    break;
                }
            }
            if (c.isEmpty() && i + 1 < comparators.length) { // ">= 2.11"
                c = comparators[++i];
            }
            int cmp = compare(v, parse(c));
            boolean ok = switch (op) {
                case ">=" -> cmp >= 0;
                case ">" -> cmp > 0;
                case "<=" -> cmp <= 0;
                case "<" -> cmp < 0;
                default -> cmp == 0;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static int[] parse(String version) {
        String core = version.trim().split("[-+]")[0];
        if (core.isEmpty()) {
            throw new IllegalArgumentException("invalid version '" + version + "'");
        }
        String[] parts = core.split("\\.");
        int[] result = new int[3];
        for (int i = 0; i < parts.length; i++) {
            try {
                int n = Integer.parseInt(parts[i]);
                if (i < 3) {
                    result[i] = n;
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("invalid version '" + version + "'");
            }
        }
        return result;
    }

    private static int compare(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) {
                return Integer.compare(a[i], b[i]);
            }
        }
        return 0;
    }
}
