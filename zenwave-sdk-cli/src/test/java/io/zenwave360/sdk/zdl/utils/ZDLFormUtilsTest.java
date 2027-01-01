package io.zenwave360.sdk.zdl.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class ZDLFormUtilsTest {

    private static Map<String, Object> form(String type, String zdl) {
        return ZDLFormUtils.formModel(type, ZdlModels.parse(zdl), ZDLUiUtils::controlKind);
    }

    private static List<Map<String, Object>> list(Map<String, Object> of, String key) {
        return (List<Map<String, Object>>) of.get(key);
    }

    private static Map<String, Map<String, Object>> byName(Map<String, Object> of) {
        return list(of, "items").stream().collect(Collectors.toMap(i -> (String) i.get("name"), i -> i));
    }

    @Test
    void itemsOfAnEntity() {
        var form = form("Booking", """
                @aggregate
                @lifecycle(field: status, initial: HELD)
                entity Booking {
                    code String required maxlength(20)
                    status BookingStatus required
                    channel Channel
                    tags String[]
                    guest Guest
                    notes Note[]
                }
                enum BookingStatus { HELD, PAID }
                enum Channel { WEB, PHONE }
                entity Guest {
                    name String required
                    vip Boolean required
                    phone String
                }
                entity Note { text TextBlob required }
                @aggregate entity Customer { name String }
                entity Line { sku String required }
                entity Seat { row Integer }
                relationship ManyToOne { Booking{customer required} to Customer }
                relationship OneToMany { Booking{lines} to Line{booking} }
                relationship OneToOne { Booking{seat} to Seat }
                """);
        assertEquals("Booking", form.get("type"));
        assertEquals(List.of("code:field", "channel:field", "tags:values", "guest:object", "notes:rows", "customerId:ref", "lines:rows", "seat:object"),
                list(form, "items").stream().map(i -> i.get("name") + ":" + i.get("kind")).toList());
        var items = byName(form);

        assertEquals(true, items.get("code").get("required"));
        assertTrue(((Map<String, ?>) items.get("code").get("validations")).containsKey("maxlength"));
        assertEquals("text", items.get("code").get("control"));
        assertEquals("code", ((Map<String, ?>) items.get("code").get("field")).get("name"));
        assertEquals("select", items.get("channel").get("control"));
        assertEquals("text", items.get("tags").get("control"));

        assertEquals("Customer", items.get("customerId").get("type"));
        assertEquals("customer", items.get("customerId").get("relationship"));
        assertEquals(true, items.get("customerId").get("required"));

        // nothing is required in an optional object, requiredNames has what is when something of it is filled in
        var guest = items.get("guest");
        assertEquals("Guest", guest.get("type"));
        assertEquals(List.of("name"), guest.get("requiredNames"));
        assertTrue(list(guest, "items").stream().noneMatch(i -> (boolean) i.get("required")));
        assertFalse(((Map<String, ?>) ((Map<String, ?>) list(guest, "items").get(0).get("field")).get("validations")).containsKey("required"));

        assertEquals(true, list(items.get("notes"), "items").get(0).get("required"));
        assertEquals("Line", items.get("lines").get("type"));
        assertEquals(List.of("sku"), list(items.get("lines"), "items").stream().map(i -> i.get("name")).toList());
        assertEquals(List.of("Guest:true", "Note:false", "Line:false", "Seat:true"),
                list(form, "types").stream().map(t -> t.get("type") + ":" + t.get("optional")).toList());
    }

    @Test
    void aTypeIsOptionalOnlyWhenItIsSoEverywhere() {
        var form = form("Order", """
                input Order {
                    billing Address
                    shipping Address required
                }
                input Address { street String required }
                """);
        assertEquals(1, list(form, "types").size());
        assertEquals(false, list(form, "types").get(0).get("optional"));
        assertEquals(true, list(list(form, "types").get(0), "items").get(0).get("required"));
        assertEquals(false, list(byName(form).get("billing"), "items").get(0).get("required"));
        assertEquals(true, list(byName(form).get("shipping"), "items").get(0).get("required"));
    }

    @Test
    void relationshipToTheRootOfAnotherAggregateObject() {
        var form = form("Booking", """
                entity Booking { code String }
                entity Court { name String }
                aggregate BookingAggregate (Booking) {
                }
                aggregate CourtAggregate (Court) {
                }
                relationship ManyToOne { Booking{court} to Court }
                """);
        assertEquals("ref", byName(form).get("courtId").get("kind"));
    }

    @Test
    void theModelIsNotChanged() {
        var zdl = ZdlModels.parse("input A { b B }\ninput B { name String required }");
        String before = zdl.toString();
        ZDLFormUtils.formModel("A", zdl, ZDLUiUtils::controlKind);
        assertEquals(before, zdl.toString());
    }

    @Test
    void failures() {
        assertFails("form of Nope", "Nope", "input A { b String }");
        assertFails("B -> C -> B contains itself", "A", "input A { b B }\ninput B { c C }\ninput C { b B }");
        assertFails("A -> A contains itself", "A", "input A { a A }");
        assertFails("B.cs is a collection inside a nested type", "A", "input A { b B }\ninput B { cs C[] }\ninput C { d String }");
    }

    private static void assertFails(String expected, String type, String zdl) {
        var message = assertThrows(IllegalArgumentException.class, () -> form(type, zdl)).getMessage();
        assertTrue(message.contains(expected), message);
    }
}
