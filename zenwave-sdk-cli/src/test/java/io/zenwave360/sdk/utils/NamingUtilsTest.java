package io.zenwave360.sdk.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NamingUtilsTest {

    @ParameterizedTest
    @CsvSource({ "paymentMethod, payment Method, Payment method, Payment Method", "URLShortener, URL Shortener, URL shortener, URL Shortener",
            "address2Line, address2 Line, Address2 line, Address2 Line", "HTTPStatus, HTTP Status, HTTP status, HTTP Status",
            "customerID, customer ID, Customer ID, Customer ID", "payment-method_id, payment method id, Payment method id, Payment Method Id" })
    void wordsAndHumanize(String name, String words, String sentence, String title) {
        assertEquals(List.of(words.split(" ")), NamingUtils.words(name));
        assertEquals(sentence, NamingUtils.humanize(name, null));
        assertEquals(title, NamingUtils.humanize(name, "title"));
    }

    @Test
    void nullAndUnknownCase() {
        assertEquals(List.of(), NamingUtils.words(null));
        assertNull(NamingUtils.humanize(null, null));
        assertEquals("customer ID", NamingUtils.humanize("CustomerID", "lower"));
        assertThrows(IllegalArgumentException.class, () -> NamingUtils.humanize("a", "upper"));
    }
}
