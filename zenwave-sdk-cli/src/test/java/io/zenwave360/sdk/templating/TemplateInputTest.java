package io.zenwave360.sdk.templating;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class TemplateInputTest {

    @Test
    void copy_constructor_copies_skipOverwrite() {
        var source = new TemplateInput("templates/a.hbs", "target/a.txt").withSkipOverwrite(true);

        var copy = new TemplateInput(source);

        Assertions.assertTrue(copy.isSkipOverwrite());
        Assertions.assertEquals("templates/a.hbs", copy.getTemplateLocation());
        Assertions.assertEquals("target/a.txt", copy.getTargetFile());
    }

    @Test
    void copy_constructor_keeps_default_skipOverwrite_false() {
        var copy = new TemplateInput(new TemplateInput("templates/a.hbs", "target/a.txt"));

        Assertions.assertFalse(copy.isSkipOverwrite());
    }
}
