package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class TemplateSetCheckGeneratedDateTest {

    @Test
    void generatedDateIsIgnored() {
        String a = "@jakarta.annotation.Generated(value = \"x.Plugin\", date = \"2026-12-10T10:00:00\")\nclass A {}";
        String b = "@jakarta.annotation.Generated(value = \"x.Plugin\",  date = \"2027-01-01T00:00:00\")\nclass A {}";
        assertEquals(TemplateSetCheckProcessor.ignoringGeneratedDate(a).replace(",  date", ", date"),
                TemplateSetCheckProcessor.ignoringGeneratedDate(b).replace(",  date", ", date"));
    }

    @Test
    void generatedDateWrappedByFormatterIsIgnored() {
        String a = "@jakarta.annotation.Generated(\n\t\tvalue = \"x.Plugin\",\n\t\tdate = \"2026-12-10T10:00:00\")\nclass A {}";
        String b = "@jakarta.annotation.Generated(\n\t\tvalue = \"x.Plugin\",\n\t\tdate = \"2027-01-01T00:00:00\")\nclass A {}";
        assertEquals(TemplateSetCheckProcessor.ignoringGeneratedDate(a), TemplateSetCheckProcessor.ignoringGeneratedDate(b));
    }

    @Test
    void otherDatesAndContentStillCompared() {
        String a = "String date = \"2026-12-10\";";
        assertEquals(a, TemplateSetCheckProcessor.ignoringGeneratedDate(a));
        assertNotEquals(TemplateSetCheckProcessor.ignoringGeneratedDate("@Generated(date = \"1\")\nclass A {}"),
                TemplateSetCheckProcessor.ignoringGeneratedDate("@Generated(date = \"1\")\nclass B {}"));
    }
}
