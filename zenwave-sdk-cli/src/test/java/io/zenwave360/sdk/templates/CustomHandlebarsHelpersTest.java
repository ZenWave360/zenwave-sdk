package io.zenwave360.sdk.templates;

import com.github.jknack.handlebars.Options;
import io.zenwave360.sdk.TestUtils;
import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.templating.CustomHandlebarsHelpers;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.utils.JSONPath;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CustomHandlebarsHelpersTest {

    @Test
    void notUsesTheSameTruthinessAsIsFalsy() throws Exception {
        var engine = new HandlebarsEngine();
        var model = new java.util.HashMap<String, Object>();
        model.put("present", "Customer");
        model.put("empty", "  ");
        model.put("trueBoolean", true);
        model.put("falseBoolean", false);
        model.put("trueString", "true");
        model.put("falseString", "false");
        model.put("number", 42);
        for (var entry : Map.of("present", false, "empty", true, "missing", true,
                "trueBoolean", false, "falseBoolean", true, "trueString", false,
                "falseString", true, "number", false).entrySet()) {
            assertEquals(entry.getValue().toString(), engine.processInline("{{not " + entry.getKey() + "}}", model), entry.getKey());
            assertEquals(engine.processInline("{{isFalsy " + entry.getKey() + "}}", model),
                    engine.processInline("{{not " + entry.getKey() + "}}", model), entry.getKey());
        }
    }

    @Test
    void populatePropertyTest() throws Exception {
        Model model = TestUtils.loadYmlModelFromResource("classpath:io/zenwave360/sdk/resources/openapi/openapi-petstore.yml");
        var schemas = JSONPath.get(model, "components.schemas.[*].properties", List.<Map<String, Map>>of());
        for (var properties : schemas) {
            for (var entry : properties.entrySet()) {
                Options options = new Options.Builder(null, null, null, null, null)
                        .setHash(Map.of("openApiModelNameSuffix", "")).build();
                var propertyInitialized = CustomHandlebarsHelpers.populateProperty(entry.getValue(), options);
                System.out.println(entry.getKey() + " = " + propertyInitialized + "; // " + JSONPath.get(entry.getValue(), "$.['type', 'format']"));
            }
        }
    }
}
