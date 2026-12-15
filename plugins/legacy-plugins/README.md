# Legacy Plugins

> Plugins kept for backward compatibility, packaged in one artifact: `io.zenwave360.sdk.plugins:legacy-plugins`.

- [Zdl To Markdown](#zdl-to-markdown)
- [DslDocs](#dsldocs)
- [JDL To AsyncAPI Generator](#jdl-to-asyncapi-generator)
- [Java 2 JDL Reverse Engineering](#java-2-jdl-reverse-engineering)
- [Java 2 AsyncAPI Reverse Engineering](#java-2-asyncapi-reverse-engineering)

---

## Zdl To Markdown

Generates Markdown glossary from Zdl Models

For multi-page module documentation with Mermaid diagrams from ZDL, ZFL, OpenAPI and AsyncAPI, use the SDK CLI's
`DslDocs` plugin instead.

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZdlToMarkdownPlugin \
    specFile=src/main/resources/model/customer-address.zdl \
    targetFile=src/main/resources/model/customer-address.md
```

### Options

| **Option**           | **Description**                              | **Type**     | **Default**     | **Values**                     |
|----------------------|----------------------------------------------|--------------|-----------------|--------------------------------|
| `zdlFile`            | ZDL file to parse                            | String       |                 |                                |
| `zdlFiles`           | ZDL files to parse (comma separated)         | List         |                 |                                |
| `outputFormat`       | Template type                                | OutputFormat | glossary        | glossary, aggregate, plantuml  |
| `aggregateName`      | Aggregate name                               | String       |                 |                                |
| `targetFile`         | Target file                                  | String       | zdl-glossary.md |                                |
| `continueOnZdlError` | Continue even when ZDL contains fatal errors | boolean      | true            |                                |



### Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZdlToMarkdownPlugin --help
```

---

## DslDocs

Generates multi-page Markdown documentation with Mermaid diagrams from ZDL, ZFL, OpenAPI and AsyncAPI files.

```shell
jbang zw -p DslDocs \
    zdlFiles=orders.zdl,payments.zdl \
    zflFiles=place-order.zfl \
    apiFiles=openapi.yml,asyncapi.yml \
    targetFolder=docs
```

Use `check=true` in CI to compare the generated output without writing it. It exits with code `1` when documentation
is out of date, an input is invalid, or a generated page would overwrite hand-written Markdown.

---

## JDL To AsyncAPI Generator
> ZenWave360 👉 Create Software Easy to Understand

> **Note**: This plugin has been superseded by [ZDL To AsyncAPI](../zdl-to-asyncapi/).

Generates a full AsyncAPI definitions for CRUD operations from JDL models

- One channel for each entity update events
- Messages and payloads for each entity:
    - Supported Schema Formats: AVRO and AsyncAPI schema
    - Supported Payload Styles: Entity and State Transfer (for Create/Update/Delete events)

JDL Example:

```jdl
@aggregate
entity Customer {
  username String required minlength(3) maxlength(250)
  password String required minlength(3) maxlength(250)
  email String required minlength(3) maxlength(250)
  firstName String required minlength(3) maxlength(250)
  lastName String required minlength(3) maxlength(250)
}
```

Then run:

```shell
jbang zw -p io.zenwave360.sdk.plugins.JDLToAsyncAPIPlugin \
    includeCommands=true \
    specFile=src/main/resources/model/orders-model.jdl \
    idType=integer \
    idTypeFormat=int64 \
    annotations=aggregate \
    payloadStyle=event \
    targetFile=src/main/resources/model/asyncapi.yml
```


### Options

| **Option**           | **Description**                                                    | **Type**            | **Default**             | **Values**    |
|----------------------|--------------------------------------------------------------------|---------------------|-------------------------|---------------|
| `zdlFile`            | ZDL file to parse                                                  | String              |                         |               |
| `zdlFiles`           | ZDL files to parse (comma separated)                               | List                |                         |               |
| `basePackage`        | Java Models package name                                           | String              | io.example.domain.model |               |
| `avroPackage`        | Package name for generated Avro Schemas (.avsc)                    | String              | io.example.domain.model |               |
| `schemaFormat`       | Schema format for messages' payload                                | SchemaFormat        | schema                  | schema, avro  |
| `includeEvents`      | Include channels and messages to publish domain events             | boolean             | true                    |               |
| `includeCommands`    | Include channels and messages to listen for async command requests | boolean             | false                   |               |
| `idType`             | JsonSchema type for id fields and parameters.                      | String              | string                  |               |
| `idTypeFormat`       | JsonSchema type format for id fields and parameters.               | String              |                         |               |
| `payloadStyle`       | Payload Style for messages' payload                                | PayloadStyle        | entity                  | entity, event |
| `asyncapiVersion`    | Target AsyncAPI version.                                           | AsyncapiVersionType | v2                      | v2, v3        |
| `targetFile`         | Target file                                                        | String              | asyncapi.yml            |               |
| `targetFolder`       | Target folder for generated output                                 | String              |                         |               |
| `continueOnZdlError` | Continue even when ZDL contains fatal errors                       | boolean             | true                    |               |
| `entities`           | Entities to generate code for                                      | List                | []                      |               |
| `skipEntities`       | Entities to skip code generation for                               | List                | []                      |               |
| `annotations`        | Annotations to generate code for (ex. aggregate)                   | List                | []                      |               |
| `skipForAnnotations` | Skip generating operations for entities annotated with these       | List                | [vo, embedded, skip]    |               |

### Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.JDLToAsyncAPIPlugin --help
```


---

## Java 2 JDL Reverse Engineering

If starting with legacy project, you can reverse engineer JDL from Java entity classes. JPA and MongoDB are supported.

Inspecting your java classes requires access to your project classpath. Add this dependency to your pom.xml:

> **Note**: Starting with version 2.0.0, the Maven `groupId` has changed to `io.zenwave360`. The code remains fully compatible.

```xml
<dependency>
    <groupId>io.zenwave360.sdk.plugins</groupId>
    <artifactId>legacy-plugins</artifactId>
    <version>${zenwave.version}</version>
</dependency>
```

And then just paste the following code snippets on any test class or main method:


```java
String jdl = new JavaToJDLGenerator()
    .withPackageName("io.zenwave360.sdk.jpa2jdl")
    .withPersistenceType(JavaToJDLGenerator.PersistenceType.JPA)
    .generate();
System.out.println(jdl);
```

```java
String jdl = new JavaToJDLGenerator()
    .withPackageName("io.zenwave360.sdk.mongodb2jdl")
    .withPersistenceType(JavaToJDLGenerator.PersistenceType.MONGODB)
    .generate();
System.out.println(jdl);
```

---

## Java 2 AsyncAPI Reverse Engineering

If you are using Spring Modulith Events and want to generate an AsyncAPI definition from your event producer class, you can use this plugin.

Then you can use [AsyncAPI and Spring Cloud Stream 3](../asyncapi-spring-cloud-streams3/) to generate all boilerplate code for publishing events using Spring Cloud Stream, including support for a [built-in Transactional Outbox pattern](https://www.zenwave360.io/posts/TransactionalOutBoxWithAsyncAPIAndSpringModulith/).

Inspecting your Java classes requires access to your project classpath. Add this dependency to your pom.xml:

> **Note**: Starting with version 2.0.0, the Maven `groupId` has changed to `io.zenwave360`. The code remains fully compatible.

```xml
<dependency>
    <groupId>io.zenwave360.sdk.plugins</groupId>
    <artifactId>legacy-plugins</artifactId>
    <version>${zenwave.version}</version>
    <scope>test</scope>
</dependency>
```

And then just paste the following code snippets on any test class or main method:


```java
public class JavaEventsToAsyncAPI {

    public static void main(String[] args) throws IOException {
        String asyncapi = new JavaToAsyncAPIGenerator()
                .withEventProducerClass(EventPublisher.class) // <-- your event publisher class
                .withAsyncapiVersion(AsyncapiVersionType.v3)
                .withTargetFile("target/asyncapi.yml")
                .generate();
        System.out.println(asyncapi); // printing for debug purposes
    }

}
```

```java
public class JavaEventsToAsyncAPI {

    public static void main(String[] args) throws IOException {
        String asyncapi = new JavaToAsyncAPIGenerator()
                .withEventProducerClass(EventPublisher.class) // <-- your event publisher class
                .withTargetFile("target/asyncapi-avro.yml")
                .withSchemaFormat(JavaToAsyncAPIGenerator.SchemaFormat.avro)
                .generate();
        System.out.println(asyncapi); // printing for debug purposes
    }

}
```
