package io.zenwave360.sdk.plugins.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;

class RuleRefSupportTest {

    @Test
    void anchorIsThePathOfTheRuleInTheModel() {
        assertEquals("#rules.Booking.oneSlot", RuleRefSupport.ruleRef(null, null, Map.of("name", "oneSlot", "aggregate", "Booking")));
        assertEquals("#rules.audited", RuleRefSupport.ruleRef(null, null, Map.of("name", "audited")));
    }

    @Test
    void pathIsRelativeToTheProject() {
        assertEquals("docs/a.zdl", RuleRefSupport.displayPath("docs/a.zdl", null));
        assertEquals("docs/a.zdl", RuleRefSupport.displayPath(Path.of("docs/a.zdl").toAbsolutePath().toString(), "."));
        assertEquals("docs/a.zdl", RuleRefSupport.displayPath(Path.of("app/docs/a.zdl").toUri().toString(), "app"));
        assertEquals("../orders-api/a.zdl", RuleRefSupport.displayPath("../orders-api/a.zdl", "."));
        assertEquals("models/a.zdl", RuleRefSupport.displayPath("classpath:models/a.zdl", "app"));
    }

    @Test
    void urlKeepsNoCredentials() {
        assertEquals("https://host/a.zdl", RuleRefSupport.displayPath("https://user:pw@host/a.zdl?token=x", "app"));
    }
}
