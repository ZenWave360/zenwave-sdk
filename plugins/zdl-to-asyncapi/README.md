# ZDL To AsyncAPI Generator

Generate AsyncAPI definition from ZDL Services and Events:

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZDLToAsyncAPIPlugin \
    specFile=src/main/resources/model/orders-model.zdl \
    idType=integer \
    idTypeFormat=int64 \
    targetFile=src/main/resources/model/asyncapi.yml
```

For instance the following ZDL model will generate:

```zdl
service OrdersService for (CustomerOrder) {
    // only emited events will be included in the asyncapi definition
    updateOrder(id, CustomerOrderInput) CustomerOrder withEvents OrderStatusUpdated
}

@asyncapi({channel: "OrderUpdatesChannel", topic: "orders.order_updates"})
event OrderStatusUpdated {
    id String
    dateTime Instant required
    status OrderStatus required
    previousStatus OrderStatus
}
```
- An `schema` named `OrderStatusUpdated` with a `payload` containing the `id`, `dateTime`, `status` and `previousStatus` fields.
- A `message` named `OrderStatusUpdatedMessage` pointing to `OrderStatusUpdated` schema.
- An a `Channel` named `OrderUpdatesChannel` containing a reference to the `OrderStatusUpdatedMessage` message.
- It also will generate an `Operation` named `onOrderStatusUpdated` with and action `send`to the `OrderUpdatesChannel` channel.

This is as a compact format as it can get! Saving you a lot of typing and giving you very concise representation of your events.

## Kafka keys and event headers

Use `key` to name a scalar payload field. Repeat `@header` for optional headers with ZDL scalar types.

```zdl
@asyncapi({channel: "stock-unavailable", topic: "orders.stock-unavailable", key: orderId})
@header({name: "customer-id", type: String, runtimeExpression: "$message.payload#{#this.customerId}"})
@header({name: "trace-id", type: String})
event StockUnavailable {
    orderId String
    customerId String
}
```

The generated message uses `bindings.kafka.key` with a SpEL expression for `orderId`. It omits `kafka_messageKey` from the message headers even with `includeKafkaCommonHeaders` enabled. The generated producer fills `customer-id` at send time. Callers can supply `trace-id`.

## Options

| **Option**                  | **Description**                                                                                                                                             | **Type**            | **Default**             | **Values**                                                                                                                                                 |
|-----------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------|---------------------|-------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `layout`                    | Project organization and package structure [(docs)](https://github.com/zenwave360/zenwave-sdk/tree/main/plugins/backend-application-default#project-layout) | ProjectLayout       | DefaultProjectLayout    | DefaultProjectLayout, CleanHexagonalProjectLayout, LayeredProjectLayout, SimpleDomainProjectLayout, HexagonalProjectLayout, CleanArchitectureProjectLayout |
| `zdlFile`                   | ZDL file to parse                                                                                                                                           | String              |                         |                                                                                                                                                            |
| `zdlFiles`                  | DEPRECATED: ZDL files joined into one model (comma separated). Use zdlFile and reference other models with 'apis { zdl ... }'                               | List                |                         |                                                                                                                                                            |
| `apiFile`                   | API Spec file to parse                                                                                                                                      | String              |                         |                                                                                                                                                            |
| `apiFiles`                  | API Spec files to parse (comma separated)                                                                                                                   | List                |                         |                                                                                                                                                            |
| `authentication`            | Authentication configuration values for fetching remote resources.                                                                                          | List                | []                      |                                                                                                                                                            |
| `targetFolder`              | Target folder to generate code to. If left empty, it will print to stdout.                                                                                  | File                |                         |                                                                                                                                                            |
| `continueOnZdlError`        | Continue even when ZDL contains fatal errors                                                                                                                | boolean             | true                    |                                                                                                                                                            |
| `useJSpecify`               | Whether to add JSpecify nullability annotations to generated code                                                                                           | boolean             | false                   |                                                                                                                                                            |
| `useJMolecules`             | Whether to add jMolecules DDD and architecture annotations to generated code                                                                                | boolean             | false                   |                                                                                                                                                            |
| `asyncapiVersion`           | Target AsyncAPI version.                                                                                                                                    | AsyncapiVersionType | v3                      | v2, v3                                                                                                                                                     |
| `targetFile`                | Target file                                                                                                                                                 | String              |                         |                                                                                                                                                            |
| `version`                   | AsyncAPI document version (info.version). Defaults to the ZDL config version, or 0.0.1                                                                      | String              |                         |                                                                                                                                                            |
| `schemaFormat`              | Schema format for messages' payload                                                                                                                         | SchemaFormat        | schema                  | schema, avro                                                                                                                                               |
| `idType`                    | JsonSchema type for id fields and parameters.                                                                                                               | String              | string                  |                                                                                                                                                            |
| `idTypeFormat`              | JsonSchema type format for id fields and parameters.                                                                                                        | String              |                         |                                                                                                                                                            |
| `avroPackage`               | Package name for generated Avro Schemas (.avsc)                                                                                                             | String              | io.example.domain.model |                                                                                                                                                            |
| `includeKafkaCommonHeaders` | Include Kafka common headers (kafka_messageKey)                                                                                                             | boolean             | false                   |                                                                                                                                                            |
| `includeCloudEventsHeaders` | Include CloudEvents headers (ce-*)                                                                                                                          | boolean             | false                   |                                                                                                                                                            |
| `basePackage`               | Java Models package name                                                                                                                                    | String              | io.example.domain.model |                                                                                                                                                            |
| `asyncapiMergeFile`         | AsyncAPI file to be merged on top of the generated AsyncAPI file                                                                                            | String              |                         |                                                                                                                                                            |
| `asyncapiOverlayFiles`      | Ordered list of overlay resources to apply on top of the generated AsyncAPI file                                                                            | List                |                         |                                                                                                                                                            |



## Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZDLToAsyncAPIPlugin --help
```
