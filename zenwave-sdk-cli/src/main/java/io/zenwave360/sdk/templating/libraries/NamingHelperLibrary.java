package io.zenwave360.sdk.templating.libraries;

import static io.zenwave360.sdk.templating.libraries.HelperFunction.of;

import java.util.List;

import org.apache.commons.lang3.StringUtils;

import io.zenwave360.sdk.utils.NamingUtils;

/** {@code naming}: name conversions of {@code NamingUtils}. Null in, null out. */
public class NamingHelperLibrary implements HelperLibrary {

    private static final List<HelperFunction> FUNCTIONS = List.of(
            of("asInstanceName", "name", "String", "Instance (variable) name: camelCase with lowercase first letter, `<` `>` removed (`CustomerService` -> `customerService`).",
                    a -> NamingUtils.asInstanceName(a.string(0))),
            of("asJavaTypeName", "name", "String", "Type name: camelCase with uppercase first letter, leading digits removed.",
                    a -> NamingUtils.asJavaTypeName(a.string(0))),
            of("camelCase", "name", "String", "Tokens split on space, `-`, `.`; each capitalized and joined (`customer-order` -> `CustomerOrder`).",
                    a -> NamingUtils.camelCase(a.string(0))),
            of("kebabCase", "name", "String", "`CustomerOrder` -> `customer-order`.", a -> nullSafe(a.string(0), NamingUtils::kebabCase)),
            of("snakeCase", "name", "String", "`CustomerOrder` -> `customer_order`.", a -> nullSafe(a.string(0), NamingUtils::snakeCase)),
            of("humanReadable", "name", "String", "`CustomerOrder` -> `Customer Order`.", a -> nullSafe(a.string(0), NamingUtils::humanReadable)),
            of("words", "name", "List<String>", "Words as written, digits with their word: `paymentMethod` -> `payment`, `Method`; `URLShortener` -> `URL`, `Shortener`. Empty for null.",
                    a -> NamingUtils.words(a.string(0))),
            of("humanize", "name, case?", "String", "Text of the `humanize` helper: `paymentMethod` -> `Payment method`, `URLShortener` -> `URL shortener`; `case`: `sentence` (default), `lower` or `title`, another one fails.",
                    a -> NamingUtils.humanize(a.string(0), a.string(1))),
            of("capitalize", "text", "String", "First letter in upper case, the rest untouched: `uRL` -> `URL`.", a -> StringUtils.capitalize(a.string(0))),
            of("plural", "name", "String", "Naive plural (`name` + `s`), as the SDK generators use.", a -> nullSafe(a.string(0), NamingUtils::plural)),
            of("asPackageFolder", "packageName", "String", "`io.example.app` -> `io/example/app`.", a -> NamingUtils.asPackageFolder(a.string(0))));

    @Override
    public String id() {
        return "naming";
    }

    @Override
    public String description() {
        return "Name conversions (instance names, case conversions, plural, package folders)";
    }

    @Override
    public List<HelperFunction> functions() {
        return FUNCTIONS;
    }

    private static String nullSafe(String value, java.util.function.UnaryOperator<String> function) {
        return value == null ? null : function.apply(value);
    }
}
