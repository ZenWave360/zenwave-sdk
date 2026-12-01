## What's Changed in 2.10.0

### Kafka record keys and event headers

- `zdl-to-asyncapi` generates Kafka message key bindings from `@asyncapi({key: orderId, ...})` and optional message headers from repeatable `@header` annotations.
- `asyncapi-generator` evaluates Kafka binding key expressions for direct and Modulith sends. Caller values take precedence, including explicit nulls for unkeyed records. Legacy `kafka_messageKey` expressions remain supported.
- Header suppliers now fill missing headers and preserve values supplied by the caller, including explicit nulls.

### API generation

- `zdl-to-asyncapi` and `zdl-to-openapi` use the ZDL config version by default. `zdl-to-openapi` generates valid documents for services without REST operations.
- Self-consumed AsyncAPI channels reuse the event messages and generate `do<Event>` receive operations. `zdl-to-asyncapi-client` generates a channel and operation for each repeated `@asyncapi` annotation.
- Event Catalog uses the manifest version for ZDL-only services.

### Fixes

- Modulith outbox producers handle omitted headers.
