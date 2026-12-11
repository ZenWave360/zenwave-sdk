package io.zenwave360.sdk.templating.libraries;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A helper library: a named set of pure functions a template set opts into by listing its id in {@code helpers:}.
 * Registered as Handlebars helpers {@code <id>.<function>} ({@code {{java.fieldType field}}}) and, in the JS helpers
 * engine, as a global mutable object {@code <id>} whose members are the functions ({@code java.fieldType(field)}).
 * Nothing is registered unless a set lists the id.
 *
 * <p>Discovered with {@link java.util.ServiceLoader} ({@code META-INF/services/io.zenwave360.sdk.templating.libraries.HelperLibrary}),
 * so libraries can ship in any jar on the classpath. Functions take explicit params only (no Handlebars options, no
 * generator) and return only String, Boolean, Number, List or Map values (no internal types), so Handlebars and JS see the same
 * values.
 */
public interface HelperLibrary {

    /** Valid ids: a JS identifier made of letters, digits and {@code _}, starting with a lowercase letter. */
    Pattern ID = Pattern.compile("[a-z][A-Za-z0-9_]*");

    /** Library id, as listed in {@code helpers:} and used as Handlebars prefix and JS global name. */
    String id();

    /** One line description (TemplateSetCheck, docs). */
    default String description() {
        return "";
    }

    /** The functions, in documentation order; names are unique within the library. */
    List<HelperFunction> functions();
}
