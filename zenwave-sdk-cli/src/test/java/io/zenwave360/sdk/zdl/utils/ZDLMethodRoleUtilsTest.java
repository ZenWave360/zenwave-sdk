package io.zenwave360.sdk.zdl.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ZDLMethodRoleUtilsTest {

    /** The role of {@code method}, as written in a service of Booking. */
    private static String role(String method) {
        var zdl = booking(method);
        return ZDLMethodRoleUtils.methodRole(only(zdl), ZdlModels.service(zdl, "BookingService"), zdl);
    }

    private static String action(String method) {
        var zdl = booking(method);
        return ZDLMethodRoleUtils.actionName(only(zdl), ZdlModels.service(zdl, "BookingService"), zdl);
    }

    private static Map<String, Object> only(Map<String, Object> zdl) {
        return ((Map<String, Map<String, Object>>) ZdlModels.service(zdl, "BookingService").get("methods")).values().iterator().next();
    }

    private static Map<String, Object> booking(String method) {
        return ZdlModels.parse("""
                @aggregate
                @lifecycle(field: status, initial: HELD)
                entity Booking {
                    @naturalId
                    code String required
                    status BookingStatus
                }
                enum BookingStatus { HELD, PAID, CANCELLED }
                input BookingInput { code String }
                output BookingStats { total Long }
                service BookingService for (Booking) {
                    %s
                }
                """.formatted(method));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "list   | @paginated listBookings() Booking[]",
            "list   | @paginated searchBookings(BookingInput) Booking[]",
            "list   | bookings() Booking[]",
            "create | createBooking(BookingInput) Booking",
            "create | @post createBooking(Booking) Booking",
            "get    | getBooking(id) Booking?",
            "get    | @get('/{id}') booking(id) Booking",
            "get    | booking(id) Booking?",
            "get    | showBooking(id) Booking",
            "get    | getBooking(@natural id) Booking?",
            "delete | deleteBooking(id)",
            "delete | @delete('/{id}') close(id)",
            "update | updateBooking(id, Booking) Booking",
            "update | @put('/{id}') save(id, Booking) Booking",
            "update | updateCode(id, BookingInput) Booking",
            "action | payBooking(id, BookingInput) Booking",
            "action | payBooking(id) Booking",
            "other  | @get countBookings() Long",
            "other  | expireBookings()" })
    void roles(String role, String method) {
        assertEquals(role, role(method.replace('\'', '"')));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "action | @transition(from: HELD, to: CANCELLED) cancelBooking(id) Booking",
            "action | removeSeat(id) Booking",
            "action | @delete('/{id}') @transition(from: HELD, to: CANCELLED) closeAccount(id)",
            "other  | getBookingStats(id) BookingStats",
            "other  | @get('/{id}/stats') stats(id) BookingStats",
            "action | @transition(from: HELD, to: HELD) updateCode(id, BookingInput) Booking",
            "list   | listBookingsOfCourt(id) Booking[]",
            "create | register(BookingInput)",
            "create | @post('/search') searchBookings(BookingInput) BookingStats",
            // an annotation that is not @get: neither a get nor a query
            "action | @post('/{id}/load') loadBooking(id) Booking",
            // the word is the first one of the name, not its first letters
            "action | readyBooking(id) Booking" })
    void doubtfulRoles(String role, String method) {
        assertEquals(role, role(method.replace('\'', '"')));
    }

    @Test
    void theAggregateIsTheRootOfAnAggregateObject() {
        var zdl = ZdlModels.parse("""
                entity Booking { code String }
                aggregate BookingAggregate (Booking) {
                }
                service BookingService for (BookingAggregate) {
                    getBooking(id) Booking
                    saveBooking(id, Booking) Booking
                    payBooking(id) Booking
                }
                """);
        var service = ZdlModels.service(zdl, "BookingService");
        assertEquals("Booking", ZDLMethodRoleUtils.aggregateName(service, zdl));
        assertEquals("get", ZDLMethodRoleUtils.methodRole(ZdlModels.method(zdl, "BookingService", "getBooking"), service, zdl));
        assertEquals("update", ZDLMethodRoleUtils.methodRole(ZdlModels.method(zdl, "BookingService", "saveBooking"), service, zdl));
        assertEquals("pay", ZDLMethodRoleUtils.actionName(ZdlModels.method(zdl, "BookingService", "payBooking"), service, zdl));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "void            | @post('/{id}/void') payBooking(id) Booking",
            "payments-refund | @post('/{id}/payments/refund') payBooking(id) Booking",
            "pay-later       | @post('/{id}/payLater') payBooking(id) Booking",
            "pay             | @post('/{id}') payBooking(id) Booking",
            "pay             | payBooking(id) Booking",
            "pay-by-card     | payBookingByCard(id) Booking",
            "expire          | expire(id) Booking",
            "booking         | booking(id) Booking" })
    void actionNames(String name, String method) {
        assertEquals(name, action(method.replace('\'', '"')));
    }

    @Test
    void transitionFromIsAlwaysAList() {
        assertEquals(List.of("HELD"), ZDLMethodRoleUtils.transitionFrom(only(booking("@transition(from: HELD, to: PAID) pay(id) Booking"))));
        assertEquals(List.of("HELD", "PAID"), ZDLMethodRoleUtils.transitionFrom(only(booking("@transition(from: [HELD, PAID], to: CANCELLED) cancel(id) Booking"))));
        assertEquals(List.of(), ZDLMethodRoleUtils.transitionFrom(only(booking("@transition(to: CANCELLED) cancel(id) Booking"))));
        assertEquals(List.of(), ZDLMethodRoleUtils.transitionFrom(only(booking("pay(id) Booking"))));
        assertEquals(List.of(), ZDLMethodRoleUtils.transitionFrom(null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "pay(id) Booking", "expireBookings()" })
    void neverFailWithoutAServiceOrAModel(String method) {
        var parsed = only(booking(method));
        ZDLMethodRoleUtils.methodRole(parsed, null, null);
        ZDLMethodRoleUtils.actionName(parsed, null, null);
        assertEquals("other", ZDLMethodRoleUtils.methodRole(null, null, null));
    }
}
