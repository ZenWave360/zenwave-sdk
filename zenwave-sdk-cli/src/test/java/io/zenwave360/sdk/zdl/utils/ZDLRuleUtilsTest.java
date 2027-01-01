package io.zenwave360.sdk.zdl.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ZDLRuleUtilsTest {

    @Test
    void anchorIsThePathOfTheRuleInTheModel() {
        assertEquals("#rules.Booking.oneSlot", ZDLRuleUtils.ruleRef(Map.of("name", "oneSlot", "aggregate", "Booking"), null, null));
        assertEquals("#rules.audited", ZDLRuleUtils.ruleRef(Map.of("name", "audited"), null, null));
    }

    @Test
    void pathIsRelativeToTheProject() {
        assertEquals("docs/a.zdl", ZDLRuleUtils.displayPath("docs/a.zdl", null));
        assertEquals("docs/a.zdl", ZDLRuleUtils.displayPath(Path.of("docs/a.zdl").toAbsolutePath().toString(), "."));
        assertEquals("docs/a.zdl", ZDLRuleUtils.displayPath(Path.of("app/docs/a.zdl").toUri().toString(), "app"));
        assertEquals("../orders-api/a.zdl", ZDLRuleUtils.displayPath("../orders-api/a.zdl", "."));
        assertEquals("models/a.zdl", ZDLRuleUtils.displayPath("classpath:models/a.zdl", "app"));
    }

    @Test
    void urlKeepsNoCredentials() {
        assertEquals("https://host/a.zdl", ZDLRuleUtils.displayPath("https://user:pw@host/a.zdl?token=x", "app"));
    }

    @Test
    void rulesOfAMethodInTheOrderItNamesThem() {
        Map<String, Object> method = Map.of("optionsList", List.of(
                Map.of("name", "policy", "value", "audited"),
                Map.of("name", "rules", "value", List.of("oneSlot", "Booking.oneSlot", "unknown"))));
        var oneSlot = Map.of("name", "oneSlot", "aggregate", "Booking", "value", "One slot");
        var audited = Map.of("name", "audited", "value", "Audited");
        Map<String, Object> zdl = Map.of("rules", Map.of("Booking.oneSlot", oneSlot, "audited", audited));
        assertEquals(List.of(oneSlot, audited), ZDLRuleUtils.methodRules(method, zdl));
        assertEquals(List.of(), ZDLRuleUtils.methodRules(Map.of("name", "list"), zdl));
        assertEquals(List.of(), ZDLRuleUtils.methodRules(method, Map.of()));
    }

    @Test
    void rulesOfATypeThenThoseThatItAndItsFieldsName() {
        var zdl = ZdlModels.parse("""
                @aggregate
                @rules(audited, oneSlot)
                entity Booking {
                    @rules(codeFormat)
                    code String
                    notes String
                }
                input BookingInput {
                    @rules(codeFormat)
                    code String
                }
                rules (Booking) { oneSlot "One slot" }
                rules { codeFormat "Two letters" audited "Audited" unused "x" }
                """);
        assertEquals(List.of("oneSlot", "audited", "codeFormat"), ZDLRuleUtils.typeRules("Booking", zdl).stream().map(r -> r.get("name")).toList());
        assertEquals(List.of("codeFormat"), ZDLRuleUtils.typeRules("BookingInput", zdl).stream().map(r -> r.get("name")).toList());
        assertEquals(List.of(), ZDLRuleUtils.typeRules("Nope", zdl));
        assertEquals(List.of(), ZDLRuleUtils.typeRules(null, null));
    }

    @Test
    void textIsOneLine() {
        assertEquals("A \"long\" text", ZDLRuleUtils.ruleText(Map.of("value", "A \"long\"\n    text")));
    }
}
