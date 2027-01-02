package io.zenwave360.sdk.zdl.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.zenwave360.sdk.utils.JSONPath;

class ZDLUiUtilsTest {

    private static final String LIST_AND_GET = """
            @paginated listBookings() Booking[]
            getBooking(@natural id) Booking?
            """;

    private static Map<String, Object> model(String methods) {
        return ZdlModels.parse("""
                @aggregate
                entity Booking {
                    @naturalId
                    year Integer required
                    @naturalId
                    code String required
                    customerId String
                }
                input BookingInput { code String }
                output VoidFailed { reason String }
                @ui("/{clubSlug}/bookings")
                service BookingService for (Booking) {
                    %s
                }
                """.formatted(methods));
    }

    private static Map<String, Object> navigation(String ui, String method, String others, Map<String, Object> pages) {
        var zdl = model(others + "\n" + ui + " " + method);
        var name = method.substring(0, method.indexOf('('));
        return ZDLUiUtils.navigation(ZdlModels.method(zdl, "BookingService", name), ZdlModels.service(zdl, "BookingService"), zdl, pages);
    }

    private static Map<String, Object> navigation(String ui, String method) {
        return navigation(ui, method, LIST_AND_GET, null);
    }

    private static Map<String, Object> page(Object page, boolean redirect, boolean written) {
        var target = new HashMap<String, Object>(Map.of("redirect", redirect, "written", written, "parts", List.of()));
        target.put("page", page);
        return target;
    }

    private static void assertFails(String expected, String ui, String method, String others) {
        var message = assertThrows(IllegalArgumentException.class, () -> navigation(ui, method, others, null)).getMessage();
        assertTrue(message.contains(expected) && message.contains("BookingService." + method.substring(0, method.indexOf('('))), message);
    }

    @Test
    void servicesWithUi() {
        var zdl = ZdlModels.parse("""
                @aggregate entity A { a String }
                @aggregate entity B { a String }
                @aggregate entity C { a String }
                @ui("/c") service CService for (C) { create(C) C }
                service BService for (B) { create(B) B }
                @ui service AService for (A) { create(A) A }
                """);
        assertEquals(List.of("CService", "AService"), ZDLUiUtils.services(zdl).stream().map(s -> s.get("name")).toList());
        assertEquals(List.of(), ZDLUiUtils.services(Map.of()));
        assertEquals(List.of(), ZDLUiUtils.services(null));
    }

    @Test
    void byDefaultADeletedAggregateGoesToTheListAlsoWhenItIsReturned() {
        assertEquals(page("list", true, false), navigation("@delete(\"/{code}\")", "deleteBooking(@natural id) Booking").get("onSuccess"));
    }

    @Test
    void byDefaultToTheDetailsOfWhatItReturnsElseToTheList() {
        assertEquals(Map.of("onSuccess", page("details", true, false), "onFailure", List.of()), navigation("", "pay(id) Booking"));
        assertEquals(page("list", true, false), navigation("", "drop(id)").get("onSuccess"));
        assertEquals(page("list", true, false), navigation("", "pay(id) Booking", "@paginated listBookings() Booking[]", null).get("onSuccess"));
        assertEquals(page(null, false, false), navigation("", "pay(id) Booking", "", null).get("onSuccess"));
        // a list of something with id is not the list page
        assertEquals(page(null, false, false), navigation("", "drop(id)", "listOfCourt(id) Booking[]", null).get("onSuccess"));
    }

    @Test
    void pagesOfTheSetWin() {
        assertEquals(page("list", true, false), navigation("", "pay(id) Booking", LIST_AND_GET, Map.of("list", true, "details", false)).get("onSuccess"));
        assertEquals(page("details", true, true),
                navigation("@ui(onSuccess: \"redirect:bookingDetails\")", "pay(id) Booking", "", Map.of("details", Map.of("file", "x"))).get("onSuccess"));
    }

    @Test
    void writtenPages() {
        assertEquals(page("list", false, true), navigation("@ui(onSuccess: \"bookingsList\")", "pay(id) Booking").get("onSuccess"));
        assertEquals(page("details", true, true), navigation("@ui(onSuccess: \"redirect:bookingDetails\")", "create(BookingInput) Booking").get("onSuccess"));
    }

    @Test
    void errorsInTheirOrderWithTheirException() {
        var onFailure = (List<Map<String, Object>>) navigation(
                "@ui(onFailure: { Late: \"bookingDetails\", VoidFailed: \"redirect:/help/{code}\" })", "pay(@natural id) Booking | VoidFailed | Late | Other").get("onFailure");
        var late = page("details", false, true);
        late.putAll(Map.of("error", "Late", "exceptionName", "LateException"));
        var voidFailed = page("path", true, true);
        voidFailed.putAll(Map.of("error", "VoidFailed", "exceptionName", "VoidFailedException", "parts",
                List.of(Map.of("text", "/help/"), Map.of("param", "code", "from", "key"))));
        assertEquals(List.of(late, voidFailed), onFailure);
    }

    @Test
    void parametersOfAPath() {
        var ui = "@ui(onSuccess: \"redirect:/{clubSlug}/customers/{customerId}/{id}/end\")";
        var expected = List.of(Map.of("text", "/"), Map.of("param", "clubSlug", "from", "base"), Map.of("text", "/customers/"),
                Map.of("param", "customerId", "from", "result"), Map.of("text", "/"), Map.of("param", "id", "from", "key"), Map.of("text", "/end"));
        assertEquals(expected, parts(navigation(ui, "pay(id) Booking")));
        // the key of a natural id are its fields: id is then one more field of the result
        assertEquals(List.of(Map.of("text", "/"), Map.of("param", "year", "from", "key"), Map.of("text", "/"), Map.of("param", "code", "from", "key"),
                Map.of("text", "/"), Map.of("param", "id", "from", "result")),
                parts(navigation("@ui(onSuccess: \"redirect:/{year}/{code}/{id}\")", "pay(@natural id) Booking")));
    }

    private static Object parts(Map<String, Object> navigation) {
        return ((Map<String, Object>) navigation.get("onSuccess")).get("parts");
    }

    @Test
    void failures() {
        assertFails("unknown page \"nowhere\", expected bookingsList, bookingDetails or redirect:/path", "@ui(onSuccess: \"nowhere\")", "pay(id) Booking", LIST_AND_GET);
        assertFails("has no page bookingsList", "@ui(onSuccess: \"bookingsList\")", "pay(id) Booking", "");
        assertFails("has no page bookingDetails", "@ui(onSuccess: \"bookingDetails\")", "pay(id) Booking", "");
        assertFails("needs an id", "@ui(onSuccess: \"bookingDetails\")", "register(BookingInput)", LIST_AND_GET);
        // the failure of a create has no aggregate to show
        assertFails("needs an id", "@ui(onFailure: { Late: \"bookingDetails\" })", "create(BookingInput) Booking | Late", LIST_AND_GET);
        assertFails("Early is not an error of the method (Late)", "@ui(onFailure: { Early: \"bookingsList\" })", "pay(id) Booking | Late", LIST_AND_GET);
        assertFails("must be a page for each error", "@ui(onFailure: \"bookingsList\")", "pay(id) Booking | Late", LIST_AND_GET);
        assertFails("unknown parameter {nope}", "@ui(onSuccess: \"redirect:/{nope}\")", "pay(id) Booking", LIST_AND_GET);
        assertFails("unknown parameter {customerId}", "@ui(onSuccess: \"redirect:/{customerId}\")", "drop(id)", LIST_AND_GET);
        assertFails("unknown parameter {customerId}", "@ui(onFailure: { Late: \"redirect:/{customerId}\" })", "pay(id) Booking | Late", LIST_AND_GET);
        assertFails("is a path, valid only with redirect:", "@ui(onSuccess: \"/customers\")", "pay(id) Booking", LIST_AND_GET);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "rating | @widget('rating') f Integer", "select | f Status", "checkbox | f Boolean", "number | f Integer", "number | f Long",
            "decimal | f BigDecimal", "decimal | f Float", "decimal | f Double", "date | f LocalDate", "datetime-local | f LocalDateTime", "datetime-local | f Instant",
            "time | f LocalTime", "textarea | f TextBlob", "textarea | f String maxlength(256)", "text | f String maxlength(255)", "text | f String", "file | f Blob",
            "file | f AnyBlob", "file | f ImageBlob", "text | f UUID" })
    void controls(String control, String field) {
        var zdl = ZdlModels.parse("enum Status { A, B }\ninput I {\n" + field.replace('\'', '"') + "\n}");
        assertEquals(control, ZDLUiUtils.controlKind(JSONPath.get(zdl, "$.inputs.I.fields.f")));
    }

    /** spec:flows/template-sets#ts-r17 */
    @Test
    void aggregateNameStatusAndKeyOfAService() {
        var zdl = ZdlModels.parse("""
                aggregate Order (OrderRoot) { }
                @lifecycle(field: state, initial: OPEN)
                entity OrderRoot { state OrderState required }
                enum OrderState { OPEN, CLOSED }
                @aggregate
                entity Booking {
                    @naturalId
                    year Integer required
                    @naturalId
                    code String required
                }
                service DeskService for (Order) { closeOrder(id) OrderRoot  readOrder(@natural id) OrderRoot  countOrders() Long }
                service Service for (Booking) { getBooking(@natural id) Booking? }
                service BookingService for (Booking) { countBookings() Long }
                @aggregate entity CustomerOrder { code String }
                service OrderService for (CustomerOrder) { countAll() Long }
                """);
        var desk = ZdlModels.service(zdl, "DeskService");
        var bookings = ZdlModels.service(zdl, "Service");
        assertEquals(List.of("OrderRoot", "Booking"), List.of(ZDLUiUtils.aggregate(desk, zdl).get("name"), ZDLUiUtils.aggregate(bookings, zdl).get("name")));
        assertEquals(List.of("Desk", "Service"), List.of(ZDLUiUtils.serviceName(desk), ZDLUiUtils.serviceName(bookings)));
        assertEquals(List.of("Desk", "Bookings", "Customer orders"),
                List.of("DeskService", "BookingService", "OrderService").stream().map(s -> ZDLUiUtils.serviceTitle(ZdlModels.service(zdl, s), zdl)).toList());
        assertEquals("order root", ZDLUiUtils.aggregateLabel(desk, zdl));
        assertEquals("state", ZDLUiUtils.statusField(desk, zdl));
        assertNull(ZDLUiUtils.statusField(bookings, zdl));

        var id = ZDLUiUtils.key(ZdlModels.method(zdl, "DeskService", "closeOrder"), desk, zdl);
        assertEquals("id", id.get(0).get("name"));
        assertNull(id.get(0).get("type"));
        assertEquals(List.of(Map.of("name", "year", "type", "Integer"), Map.of("name", "code", "type", "String")),
                ZDLUiUtils.key(ZdlModels.method(zdl, "Service", "getBooking"), bookings, zdl));
        assertEquals(List.of(), ZDLUiUtils.key(ZdlModels.method(zdl, "DeskService", "countOrders"), desk, zdl));
        var readOrder = ZdlModels.method(zdl, "DeskService", "readOrder");
        var message = assertThrows(IllegalArgumentException.class, () -> ZDLUiUtils.key(readOrder, desk, zdl)).getMessage();
        assertEquals("@ui of DeskService.readOrder(@natural id): OrderRoot has no @naturalId field", message);
    }
}
