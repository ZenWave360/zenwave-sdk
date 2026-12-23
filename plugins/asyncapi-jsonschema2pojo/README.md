# AsyncAPI and JsonSchema2Pojo (with maven plugin)

[![Maven Central](https://img.shields.io/maven-central/v/io.zenwave360.sdk/zenwave-sdk.svg?label=Maven%20Central&logo=apachemaven)](https://search.maven.org/artifact/io.zenwave360.sdk/zenwave-sdk)
[![GitHub](https://img.shields.io/github/license/ZenWave360/zenwave-sdk)](https://github.com/ZenWave360/zenwave-sdk/blob/main/LICENSE)

Generate Plain Old Java Objects from OpenAPI/AsyncAPI schemas or full JSON-Schema files using https://www.jsonschema2pojo.org/ library.

For selected AsyncAPI messages, jsonschema2pojo generates payload models by default. Additional object schemas declared on those messages are opt-in and off by default, so upgrading does not generate new classes unless you enable them:
- `generateMessageKeys=true` &mdash; message binding keys, e.g. Kafka `bindings.kafka.key`.
- `generateMessageHeaders=true` &mdash; application headers declared on messages or inherited from message traits.
- `generateBindingHeaders=true` &mdash; protocol binding header schemas (HTTP/JMS/MQTT).

```shell
jbang zw -p io.zenwave360.sdk.plugins.AsyncApiJsonSchema2PojoPlugin \
    apiFile=src/main/resources/model/asyncapi.yml \
    apiOverlayFiles=src/main/resources/model/asyncapi-overlay.yml \
    modelPackage=io.zenwave360.example.core.domain.events \
    jsonschema2pojo.includeTypeInfo=true \
    targetFolder=.
```

## Incremental builds

Set `minimalUpdate=true` to preserve the modification time of byte-identical files across runs.
The plugin generates both native AsyncAPI models and external JSON Schema models in a temporary directory next to the source directory.
It then moves only new or changed files into place. Files no longer generated remain on disk.
Enable DEBUG logging for `AsyncApiJsonSchema2PojoGenerator` to see which files were skipped.
The parent directory must be writable. The plugin attempts an atomic move for each file.
If the filesystem does not support atomic moves, the plugin retries with a regular move that can replace an existing file.
Other move errors and failed retries stop the build. Earlier updates remain in place.
Replacing a changed file can change its permissions or ACL; a symbolic link at that file path is replaced rather than followed.

A clean build removes obsolete models only if the build cleans the generated source directory.
With `targetFolder=.` and the default `sourceFolder=src/main/java`, remove obsolete generated files individually.
The plugin rejects `minimalUpdate=true` together with `jsonschema2pojo.removeOldOutput=true`.

## Overlays

Use `apiOverlayFiles` to patch the AsyncAPI source before dereferencing and `allOf` merge.

```shell
jbang zw -p io.zenwave360.sdk.plugins.AsyncApiJsonSchema2PojoPlugin \
    apiFile=src/main/resources/model/asyncapi.yml \
    apiOverlayFiles=src/main/resources/model/asyncapi-overlay.yml \
    modelPackage=io.zenwave360.example.core.domain.events \
    targetFolder=.
```

Overlay files are applied in order. This is intended for local files and file-backed `classpath:` resources.

## Options

| **Option**                 | **Description**                                                                                                                                                       | **Type**                    | **Default** | **Values** |
|----------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------|-----------------------------|-------------|------------|
| `apiFile`                  | API Specification File                                                                                                                                                | URI                         |             |            |
| `apiFiles`                 | API Spec files to parse (comma separated)                                                                                                                             | List                        |             |            |
| `apiOverlayFiles`          | Ordered list of API overlay YAML files applied before dereferencing and `allOf` merge.                                                                               | List                        | []          |            |
| `targetFolder`             | Target folder to generate code to.                                                                                                                                    | File                        |             |            |
| `modelPackage`             | Java Models package name                                                                                                                                              | String                      |             |            |
| `generatedAnnotationClass` | Annotation class to mark generated code (e.g. `org.springframework.aot.generate.Generated`). When retained at runtime, this prevents code coverage tools like Jacoco from including generated classes in coverage reports. | Class<? extends Annotation> |             |            |
| `minimalUpdate`            | Write only new or changed files.                                                                                                                                       | Boolean                     | false       |            |
| `generateMessageKeys`      | Generate POJOs for message binding keys (e.g. Kafka `bindings.kafka.key`) declared in selected messages.                                                             | Boolean                     | false       |            |
| `generateMessageHeaders`   | Generate POJOs for application headers declared on selected messages or inherited from message traits.                                                               | Boolean                     | false       |            |
| `generateBindingHeaders`   | Generate POJOs for protocol binding header schemas (HTTP/JMS/MQTT) declared in selected messages.                                                                    | Boolean                     | false       |            |
| `jsonschema2pojo`          | JsonSchema2Pojo settings                                                                                                                                              | Map                         | {}          |            |
| `modelNamePrefix`          | Sets the prefix for model classes and enums                                                                                                                           | String                      |             |            |
| `modelNameSuffix`          | Sets the suffix for model classes and enums                                                                                                                           | String                      |             |            |
| `messageNames`             | Message names to include in code generation (combined with operationIds). Generates code for ALL if left empty                                                        | List                        | []          |            |
| `bindingTypes`             | Binding names to include in code generation. Generates code for ALL bindings if left empty                                                                            | List                        |             |            |
| `operationIds`             | Operation ids to include in code generation. Generates code for ALL if left empty                                                                                     | List                        | []          |            |
| `excludeOperationIds`      | Operation ids to exclude in code generation. Skips code generation if is not included or is excluded.                                                                 | List                        | []          |            |


## Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.AsyncApiJsonSchema2PojoPlugin --help
```

## Maven Plugin Configuration (API-First)

You can use ZenWave Maven Plugin to generate code as part of your build process:

- Adding this generator jar as dependency to zenwave maven plugin.
- Passing any configuration as `<configOptions>`.

Use jsonschema2pojo prefix to pass any option to https://www.jsonschema2pojo.org/ underlying library.

```xml
<plugin>
    <groupId>io.zenwave360.sdk</groupId>
    <artifactId>zenwave-sdk-maven-plugin</artifactId>
    <version>${zenwave.version}</version>
    <executions>
        <execution>
            <id>generate-asyncapi-producer</id>
            <phase>generate-sources</phase>
            <goals>
                <goal>generate</goal>
            </goals>
            <configuration>
                <generatorName>jsonschema2pojo</generatorName>
                <inputSpec>${pom.basedir}/src/main/resources/model/asyncapi.yml</inputSpec>
                <configOptions>
                    <modelPackage>io.zenwave360.example.adapters.events.model</modelPackage>
                    <apiOverlayFiles>${pom.basedir}/src/main/resources/model/asyncapi-overlay.yml</apiOverlayFiles>
                    <!-- use jsonschema2pojo prefix to pass any option to jsonschema2pojo underlying library -->
                    <jsonschema2pojo.includeTypeInfo>true</jsonschema2pojo.includeTypeInfo>
                </configOptions>
            </configuration>
        </execution>
    </executions>
    <dependencies>
        <dependency>
            <groupId>io.zenwave360.sdk.plugins</groupId>
            <artifactId>asyncapi-jsonschema2pojo</artifactId>
            <version>${zenwave.version}</version>
        </dependency>
    </dependencies>
</plugin>
```
