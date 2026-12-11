package io.zenwave360.sdk.processors;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.Option;

import io.zenwave360.sdk.parsers.DefaultYamlParser;
import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.utils.JSONPath;

public class OpenApiProcessorTest {

    Configuration config = Configuration.builder().options(Option.DEFAULT_PATH_LEAF_TO_NULL).build();

    private Map<String, Object> loadOpenAPIModelFromResource(String resource) throws Exception {
        return new DefaultYamlParser().withApiFile(URI.create(resource)).parse();
    }

    @Test
    public void testProcessOpenAPI() throws Exception {
        Map<String, Object> model = loadOpenAPIModelFromResource("classpath:io/zenwave360/sdk/resources/openapi/openapi-petstore.yml");
        OpenApiProcessor processor = new OpenApiProcessor();;
        Model processed = (Model) processor.process(model).get("api");
        List httpVerbs = JSONPath.get(processed, "$.paths..x--httpVerb");
        Assertions.assertFalse(httpVerbs.isEmpty());

        List<Map<String, Object>> pathItems = JSONPath.get(processed, "$.paths[*][*]");
        for (Map<String, Object> pathItem : pathItems) {
            Assertions.assertTrue(pathItem.containsKey("x--httpVerb"));
            Assertions.assertTrue(pathItem.containsKey("x--path"));
        }
    }

    @Test
    public void pathLevelSummaryDescriptionAndParametersAreNotOperations(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("openapi.yml");
        java.nio.file.Files.writeString(file, """
                openapi: 3.0.1
                info: { title: t, version: 1 }
                paths:
                  /items/{id}:
                    summary: item
                    description: one item
                    parameters:
                      - { name: id, in: path, required: true, schema: { type: string } }
                    get:
                      operationId: getItem
                      parameters:
                        - { name: q, in: query, schema: { type: string } }
                      responses: { "200": { description: ok } }
                    delete:
                      operationId: deleteItem
                      responses: { "204": { description: ok } }
                """);
        Map<String, Object> model = new DefaultYamlParser().withApiFile(file.toUri()).parse();
        Model processed = (Model) new OpenApiProcessor().process(model).get("api");

        Map<String, Object> pathItem = JSONPath.get(processed, "$.paths['/items/{id}']");
        Assertions.assertEquals("item", pathItem.get("summary"));
        Assertions.assertFalse(pathItem.containsKey("parameters"));
        Assertions.assertEquals(List.of("q", "id"), JSONPath.get(pathItem, "$.get.parameters[*].name"));
        Assertions.assertEquals(List.of("id"), JSONPath.get(pathItem, "$.delete.parameters[*].name"));
        Assertions.assertEquals("/items/{id}", JSONPath.get(pathItem, "$.get.x--path"));
        Assertions.assertEquals("delete", JSONPath.get(pathItem, "$.delete.x--httpVerb"));
    }

}
