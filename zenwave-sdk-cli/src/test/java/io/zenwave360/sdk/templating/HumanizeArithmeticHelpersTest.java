package io.zenwave360.sdk.templating;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HumanizeArithmeticHelpersTest {

    private final Map<String, Object> model = new HashMap<>(Map.of(
            "list", List.of("a", "b", "c"),
            "criteria", Map.of("fields", List.of(1, 2)),
            "dec", 2.5,
            "str", "7"));

    private String render(String template) throws IOException {
        return new HandlebarsEngine().processInline(template, model);
    }

    private String errorOf(String template) {
        Throwable t = assertThrows(Exception.class, () -> render(template));
        StringBuilder messages = new StringBuilder();
        for (; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append(" | ");
        }
        return messages.toString();
    }

    @Test
    void humanize() throws IOException {
        assertEquals("Payment methods", render("{{humanize \"paymentMethods\"}}"));
        assertEquals("Payment methods", render("{{humanize \"PaymentMethods\"}}"));
        assertEquals("Payment methods", render("{{humanize \"payment-methods\"}}"));
        assertEquals("Payment methods", render("{{humanize \"payment_methods\"}}"));
        assertEquals("payment methods", render("{{humanize \"paymentMethods\" case=\"lower\"}}"));
        assertEquals("Payment Methods", render("{{humanize \"paymentMethods\" case=\"title\"}}"));
        assertEquals("HTTP status", render("{{humanize \"HTTPStatus\"}}"));
        assertEquals("http status", render("{{humanize \"httpStatus\" case=\"lower\"}}"));
        assertEquals("Customer ID", render("{{humanize \"customerID\"}}"));
        assertEquals("Address2 line", render("{{humanize \"address2Line\"}}"));
        assertEquals("Name", render("{{humanize \"name\"}}"));
        assertEquals("", render("{{humanize missing}}"));
        assertTrue(errorOf("{{humanize \"x\" case=\"upper\"}}").contains("unknown case 'upper'"));
    }

    @Test
    void arithmeticIntegers() throws IOException {
        assertEquals("3", render("{{add 1 2}}"));
        assertEquals("6", render("{{add 1 2 3}}"));
        assertEquals("-1", render("{{subtract 1 2}}"));
        assertEquals("12", render("{{multiply 3 4}}"));
        assertEquals("3", render("{{divide 6 2}}"));
        assertEquals("3.5", render("{{divide 7 2}}"));
        assertEquals("0.3333333333333333", render("{{divide 1 3}}"));
        assertEquals("14", render("{{add str str}}"));
    }

    @Test
    void arithmeticDecimals() throws IOException {
        assertEquals("5", render("{{multiply dec 2}}"));
        assertEquals("3.5", render("{{add dec 1}}"));
        assertEquals("0.3", render("{{add 0.1 0.2}}"));
    }

    @Test
    void subexpressionsAndLength() throws IOException {
        assertEquals("4", render("{{add (size list) 1}}"));
        assertEquals("3", render("{{add (size criteria.fields) 1}}"));
        assertEquals("true", render("{{#if (eq (add 1 1) 2)}}true{{/if}}"));
    }

    @Test
    void lengthOnListWorksInJknack() throws IOException {
        assertEquals("[2]", render("[{{criteria.fields.length}}]"));
        assertEquals("3", render("{{add criteria.fields.length 1}}"));
        assertEquals("3", render("{{add (add criteria.fields.length 0) 1}}"));
    }

    @Test
    void arithmeticErrors() {
        assertTrue(errorOf("{{add missing 1}}").contains("add: argument 1 is null"));
        assertTrue(errorOf("{{add 1 \"abc\"}}").contains("add: argument 2 is not a number: 'abc'"));
        assertTrue(errorOf("{{divide 1 0}}").contains("division by zero"));
        assertTrue(errorOf("{{add 1}}").contains("expected at least 2 arguments"));
    }

    @Test
    void closingBraceAfterMustacheNeedsStripFlag() throws IOException {
        model.put("field", Map.of("name", "email"));
        model.put("name", "Foo");
        assertThrows(Exception.class, () -> render("{form.{{field.name}}}"));
        assertEquals("{form.email}", render("{form.{{field.name~}} }"));
        assertEquals("{@code Foo}", render("{@code {{name~}} }"));
        assertEquals("${ Foo}", render("${ {{name~}} }"));
    }
}
