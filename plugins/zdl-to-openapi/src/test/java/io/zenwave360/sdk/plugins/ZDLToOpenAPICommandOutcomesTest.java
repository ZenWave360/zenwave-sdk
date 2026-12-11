package io.zenwave360.sdk.plugins;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ZDLProcessor;
import io.zenwave360.sdk.utils.JSONPath;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** spec:dsl-kotlin/command-outcomes#co-r15, #co-r13, #co-r8 */
public class ZDLToOpenAPICommandOutcomesTest {

    static final String ZDL = "io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl";

    ObjectMapper mapper = new ObjectMapper(new YAMLFactory());

    private String openApi(String zdl) throws Exception {
        Map<String, Object> model = new ZDLParser().withContent(zdl).parse();
        model = new ZDLProcessor().process(model);
        model = new PathsProcessor().process(model);
        return new ZDLToOpenAPIGenerator().generate(model).getAllTemplateOutputs().get(0).getContent();
    }

    private static String fixture() throws Exception {
        try (InputStream in = ZDLToOpenAPICommandOutcomesTest.class.getClassLoader().getResourceAsStream(ZDL)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void oneResponsePerErrorWithStatusFromHttpAnnotationOr422() throws Exception {
        Map<String, Object> oas = mapper.readValue(openApi(fixture()), Map.class);

        var voidResponses = JSONPath.get(oas, "$.paths['/payments/{paymentId}/void'].post.responses", Map.<String, Object>of());
        Assertions.assertEquals(List.of("201", "404", "409"), List.copyOf(voidResponses.keySet()));
        Assertions.assertEquals("#/components/schemas/VoidFailedProblem", JSONPath.get(voidResponses, "$['409'].content['application/problem+json'].schema.$ref"));
        Assertions.assertEquals("#/components/schemas/ProblemDetails", JSONPath.get(voidResponses, "$['404'].content['application/problem+json'].schema.$ref"));
        // <Output>Problem: Problem Details with the output in `data`
        Assertions.assertEquals("#/components/schemas/ProblemDetails", JSONPath.get(oas, "$.components.schemas.VoidFailedProblem.allOf[0].$ref"));
        Assertions.assertEquals("#/components/schemas/VoidFailed", JSONPath.get(oas, "$.components.schemas.VoidFailedProblem.allOf[1].properties.data.$ref"));

        // no errors: entry on the annotation -> 422
        Assertions.assertEquals("#/components/schemas/ProblemDetails",
                JSONPath.get(oas, "$.paths['/payments/{paymentId}'].delete.responses['422'].content['application/problem+json'].schema.$ref"));

        // primitive return: inline schema
        Assertions.assertEquals("integer", JSONPath.get(oas, "$.paths['/payments/count'].get.responses['200'].content['application/json'].schema.type"));
        Assertions.assertEquals("int64", JSONPath.get(oas, "$.paths['/payments/count'].get.responses['200'].content['application/json'].schema.format"));

        Assertions.assertNotNull(JSONPath.get(oas, "$.components.schemas.VoidFailed.properties.retryable"));
        Assertions.assertEquals(List.of("type", "title", "status", "detail", "instance", "error"),
                List.copyOf(JSONPath.get(oas, "$.components.schemas.ProblemDetails.properties", Map.of()).keySet()));
        Assertions.assertNull(JSONPath.get(oas, "$.components.schemas.Long"));
    }

    @Test
    public void errorsWithTheSameStatusShareOneResponseWithOneOf() throws Exception {
        String zdl = """
                @aggregate
                entity Payment { amount BigDecimal }
                output VoidFailed { reason String }
                output Declined { code String }

                @rest("/payments")
                service PaymentService for (Payment) {
                  @post("/{paymentId}/void")
                  voidPayment(id) Payment | VoidFailed | Declined | NotFound | Locked

                  @get("/exists/{paymentId}")
                  exists(id) Boolean[]
                }
                """;
        Map<String, Object> oas = mapper.readValue(openApi(zdl), Map.class);
        var responses = JSONPath.get(oas, "$.paths['/payments/{paymentId}/void'].post.responses", Map.<String, Object>of());
        Assertions.assertEquals(List.of("201", "422"), List.copyOf(responses.keySet()));
        Assertions.assertEquals(List.of(
                Map.of("$ref", "#/components/schemas/VoidFailedProblem"),
                Map.of("$ref", "#/components/schemas/DeclinedProblem"),
                Map.of("$ref", "#/components/schemas/ProblemDetails")),
                JSONPath.get(responses, "$['422'].content['application/problem+json'].schema.oneOf"));
        Assertions.assertEquals("VoidFailed | Declined | NotFound | Locked", JSONPath.get(responses, "$['422'].description"));
        Assertions.assertEquals("array", JSONPath.get(oas, "$.paths['/payments/exists/{paymentId}'].get.responses['200'].content['application/json'].schema.type"));
        Assertions.assertEquals("boolean", JSONPath.get(oas, "$.paths['/payments/exists/{paymentId}'].get.responses['200'].content['application/json'].schema.items.type"));
    }

    @Test
    public void outcomesChangeNothing() throws Exception {
        String zdl = fixture();
        String stripped = zdl.replaceAll("(?m)^\\s*@(success|failure)\\(.*\\)\\s*$\\R", "");
        Assertions.assertNotEquals(zdl, stripped);
        Assertions.assertEquals(openApi(zdl), openApi(stripped));
    }
}
