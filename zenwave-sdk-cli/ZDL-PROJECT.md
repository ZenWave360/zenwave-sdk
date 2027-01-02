# ZdlProjectPlugin: generate any project from a ZDL model

`ZdlProjectPlugin` (plugin id `zdl-project`) is a language-neutral generator: it parses a ZDL model and renders the entries of a [template set](../plugins/backend-application-default/TEMPLATE-SETS.md). It has no built-in templates, no Java/Spring options and no formatters unless the set declares them (JAVA/KOTLIN only). Use it for TypeScript, Python, Go, docs, config files... anything you can template.

Worked example (TypeScript-like): [`src/test/resources/template-sets/zdl-project/`](src/test/resources/template-sets/zdl-project/).

## Usage

A template set is **required** (`templates=<folder|zip|classpath:|https://>[#section]`); without it the plugin fails with `ZdlProjectPlugin requires a template set`. Java templates classes (`new X`) are rejected.

CLI:
```bash
jbang zw -p ZdlProject zdlFile=model.zdl templates=./my-set targetFolder=target/out
```

Maven (`zenwave-sdk-maven-plugin`):
```xml
<configOptions>
    <zdlFile>model.zdl</zdlFile>
    <templates>../my-set</templates>
</configOptions>
```

`.zw` script:
```
ZdlProjectPlugin {
    zdlFile "model.zdl"
    templates "./my-set"
    targetFolder "target/out"
}
```

The manifest section is the one keyed `zdl-project` (or any name selected with `#section`). A section starts from an empty base (no `extends` needed): only the entries and options of the set are generated. Set options (`options:`) are available in templates as `{{name}}`.

`templates` may also be scoped (`ZDLProjectGenerator.templates`): `ZdlProjectPlugin` propagates it to every generator of the chain (adapters included). A per-generator value (e.g. `AsyncApiAdaptersGenerator.templates`) still wins for that generator.

Chain: ZDLParser, ZDLProcessor, ReferencedApisProcessor (documents of `apis {}`), ZDLProjectGenerator (ZDL slots), AsyncApiAdaptersGenerator, OpenApiAdaptersGenerator, TemplateFileWriter.

## Slots

Entry `slot:` values. ZDL model keys are the same as in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#slots); every slot model also has `generator`, plugin/set options, `context` and `zdl`.

ZDL slots (`ZDLProjectGenerator`):

| Slot | Applied | Model keys |
|---|---|---|
| `single` | once | none |
| `aggregate` | each `aggregate X (Root)` declaration | `aggregate` |
| `entity` | each entity | `entity` |
| `enum` | each enum (not input/event) | `enum`, `aggregates` |
| `inputEnum`, `eventEnum` | enums with `options.input` / `options.event` | `enum`, `aggregates` |
| `input`, `output` | each input / output DTO | `entity` |
| `service` | each service | `service`, `entities` |
| `domainEvents` | each domain event | `event` |
| `allEntities`, `allEnums`, `allInputs`, `allOutputs`, `allServices`, `allDomainEvents`, `allExternalEvents` | once, if any | `entities`, `enums`, `inputs`, `outputs`, `services`, `events` |
| `listenersByApi` | each `@listener` group: one per referenced `zdl` api (cross-module), one per owning service (same module) | `listenerGroup`, `apiId`, `layout` (api-scoped, cross-module groups only) |
| `listener` | each `@listener` binding (one per consumed event and service method) | `listener`, `listenerGroup`, `apiId`, `layout` (as above) |

Listeners: ZDL service methods annotated `@listener({event: OrderCreated})` (same module) or `@listener({zdl: PaymentsApi, event: PaymentAuthorized})` (event of another module, declared in `apis { zdl PaymentsApi { uri "..." } }`). Events consumed from AsyncAPI are the AsyncAPI adapter slots below, not listeners.

| Key | Content |
|---|---|
| `listenerGroup.type` | `local` (same module) or `zdl` (referenced api) |
| `listenerGroup.name`, `groupName`, `className` | service name or api name; group name (api name without `Api` suffix); `<groupName>EventsListener` |
| `listenerGroup.apiId` | referenced api id (cross-module) or this module's id |
| `listenerGroup.services` | target services (`name`, `instanceName`, ...) |
| `listenerGroup.bindings`, `mapperBindings` | all bindings; bindings with `mode` `MAPPER` |
| `listener.serviceName`, `serviceInstanceName`, `method`, `methodName` | ZDL service and method called |
| `listener.eventName`, `eventClassName`, `eventType` | consumed event; `eventType` is the class name (same module) or the Java FQN from the referenced module layout (cross-module) |
| `listener.listenerMethodName` | `on<Event>` (cross-module) or the method name, de-duplicated within the group |
| `listener.mode` | `MAPPER` (method has an input parameter: `inputType`, `mapperMethodName`), `ID_ONLY` (only an id: `idParamName`, `idJavaType`), `CUSTOM_REQUIRED` (anything else) |

`BackendApplicationDefault` renders `listenersByApi` only with `implementEventListeners`; `ZdlProjectPlugin` always renders both slots when the set declares them.

AsyncAPI adapter slots (`AsyncApiAdaptersGenerator`, apis referenced from ZDL `apis { asyncapi ... }`):

| Slot | Applied | Model keys |
|---|---|---|
| `asyncApiAdapterByApi` | each AsyncAPI with generated mappings | `asyncapi`, `apiId`, `apiName`, `asyncapiAdaptersModulePrefix`, `generatedMappings` |
| `asyncApiAdapterByChannel` | each consumed channel | `asyncapi`, `apiId`, `apiName`, `asyncapiAdaptersModulePrefix`, `channelName`, `consumerServiceName`, `consumerServiceInterfaceName`, `operations`, `serviceDependencies`, `hasServiceDependencies`, ... |

`AsyncApiAdaptersGenerator` is generic (language neutral): it exposes schema names (`x--adapterSchemaName` per message, `adapterPlan.messageSchemaName`, `adapterPlan.sourceType` with `modelNamePrefix`/`Suffix`), payload schemas (`x--adapterPayloadSchema`, `adapterPlan.payloadSchema`) and the matched ZDL method (`adapterPlan.zdlMethod`, `inputName`, `input`, `outputName`); language specific type names are the template's job. Each operation `adapterPlan.classification` is `GENERATED` when exactly one ZDL method matches and the operation has exactly one message, else `CUSTOM_REQUIRED` (`adapterPlan.reason`). `BackendApplicationDefault` uses a subclass adding Java packages (`consumerApiPackage`, `modelPackage`), `x--javaType` types and MapStruct rules.

OpenAPI slots (`OpenApiAdaptersGenerator`, only ZDL apis `openapi(provider)`; `client` apis are ignored). OpenAPI is primary, ZDL secondary: operations are matched to ZDL service methods by `operationId`, schemas to ZDL entities/inputs/outputs/enums by name (after stripping `openApiModelNamePrefix`/`Suffix`).

| Slot | Applied | Model keys |
|---|---|---|
| `openApiByApi` | each OpenAPI document | `api` (ZDL api), `openapi` (parsed document), `operations` |
| `openApiByService` | each ZDL service with matched operations (`groupKind` "service"); unmatched operations are grouped by first tag or "Default" (`groupKind` "tag", `service`/`serviceName` null). Use `groupName` (service or tag name) in targets; two renders writing the same file fail | `api`, `openapi`, `groupKind`, `groupName`, `service`, `serviceName`, `operations` |
| `openApiByOperation` | each operation | `api`, `openapi`, `operation`, `method` (ZDL method or null), `service` (ZDL service or null) |
| `openApiBySchema` | each `components.schemas` entry | `api`, `openapi`, `schemaName`, `schema`, `zdlType` (ZDL type or null) |

Each `operations` item is the OpenAPI operation plus `path`, `httpMethod`, `matched` (boolean), `zdlMethod`, `zdlService`. Always write `{{this.path}}` inside `{{#each operations}}`: a bare `{{path}}` resolves to the registered `path` helper (joins path segments), not the operation path. Use `when: "{{zdlType}}"` to skip schemas with no ZDL counterpart.

OpenAPI slots are only valid in `ZdlProjectPlugin` sections (`TemplateSetCheck` reports them as errors under other plugins).

### One file per element of any list

`forEach` and `as` make one file for each element of a list that a helper returns, or of a path of the model; `slot` is then optional:

```yaml
- forEach: '{{zdl.allErrors zdl}}'      # needs helpers: [ zdl ]
  as: error
  template: templates/error.ts.hbs
  target: 'src/errors/{{error.exceptionName}}.ts'
```

See [forEach](../plugins/backend-application-default/TEMPLATE-SETS.md#foreach).

### OpenAPI generated from the ZDL

OpenAPI slots only see apis declared in ZDL `apis { openapi(provider) X { uri "..." } }` whose document exists when `ZdlProjectPlugin` runs. A ZDL without `apis` renders nothing in OpenAPI slots. When the contract is itself generated from the ZDL (`ZDLToOpenAPIPlugin`), run that plugin first, then `ZdlProjectPlugin`, and point the ZDL `apis` entry at the generated file (`uri` is relative to the ZDL file). The ZDL parses fine before the file exists: the document is read by `OpenApiAdaptersGenerator`, not by the parser.

```
config { basePackage "io.example" }
apis {
    openapi(provider) CustomersApi { uri "openapi.yml" }
}
```

One `.zw` with both plugins, in this order (each plugin block runs after the previous one finished writing):
```
ZDLToOpenAPIPlugin {
    zdlFile "model.zdl"
    targetFolder "."
    targetFile "openapi.yml"
}
ZdlProjectPlugin {
    zdlFile "model.zdl"
    templates "./my-set"
    targetFolder "target/out"
}
```

With Maven, two executions of `zenwave-sdk-maven-plugin` in the same phase run in declaration order. Verified by `ZDLToOpenAPIThenZdlProjectTest` (plugins/zdl-to-openapi): the second run matches the generated operations to the ZDL methods by `operationId`.

## Model reference

Keys verified by parsing a real ZDL. Dump anything else with `{{json entity}}`-style helpers or generate a file from the slot model.

JS helpers (manifest `helpers:` files or inline `{{{{js}}}}` blocks) get these keys as live read-only maps and lists, e.g. `function fieldNames(entity) { return Object.values(entity.fields).map(f => f.name); }`. See "JS helpers" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#js-helpers).

Opt-in helper libraries add SDK model logic without Java: list their ids in `helpers:` (e.g. `helpers: [ zdl, naming, java, helpers/my.js ]`) and call `{{java.fieldType field}}`, `{{zdl.naturalIdFields entity}}`, or `java.methodParametersSignature(idJavaType, method, zdl)` from JS. Nothing is registered for sets that do not list them, so Node/Python sets see no `java.*`. Generator state the Java helpers read (`idJavaType`, `persistence`, ...) is declared as set options. See "Helper libraries" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#helper-libraries).

Entity / input / output (`entity`, items of `entities`, `inputs`, `outputs`): `name`, `className`, `classNamePlural`, `instanceName`, `instanceNamePlural`, `tableName`, `kebabCase`, `kebabCasePlural`, `javadoc`, `options` (map of `@annotations`), `fields` (map by name), `type` (`entities`/`inputs`/`outputs`).

Field (`{{#each entity.fields}}`):

| Key | Meaning |
|---|---|
| `name`, `type` | field name, ZDL type name (`String`, `Customer`, `Map`...) |
| `isArray` | `String[]` |
| `isEntity`, `isEnum`, `isComplexType` | type is an entity / an enum / either |
| `validations` | map keyed by validation name: `validations.required`, `validations.minlength.value`, `min`, `max`, `pattern`... Absent keys are falsy: `{{#unless validations.required}}?{{/unless}}` |
| `options` | map of field `@annotations` (`options.Id`), also `optionsList` ([{name, value}]) when present |
| `initialValue`, `javadoc`, `comment` | initial value, doc comments (null when absent) |

There is no `isOptional`/`isMap` key: optionality is the absence of `validations.required`; maps are plain types named `Map`.

Enum: `name`, `values` (items with `name`, ...).

Service (`service`): `name`, `className`, `javadoc`, `aggregates` (list of names), `methods` (map by name).

Method (`{{#each service.methods}}`):

| Key | Meaning |
|---|---|
| `name`, `serviceName` | method and service names |
| `paramId`, `paramIdIsOptional` | id parameter (`getCustomer(id)`), null if none |
| `parameter`, `parameterIsOptional` | input type name, null if none |
| `returnType`, `returnTypeIsArray`, `returnTypeIsOptional` | return type name, `Customer[]`, `Customer?` |
| `withEvents` | list of event names |
| `naturalId`, `transition`, `rules`, `javadoc` | other modifiers (null/empty if absent) |

Referenced documents (`zdl.apis.<Api>`): `name`, `type`, `role`, `uri` and `model`, in every slot (ZDL slots included) and for any role. `model` is the parsed OpenAPI / AsyncAPI document with its `$ref` resolved, absent when it could not be loaded; for `zdl` apis it is the raw ZDL model. Added keys: a schema of `components.schemas` has its name in `x--schema-name`, also where it is referenced (a body, a payload); an object that comes from a `$ref` has it in `x--original-$ref`. From a JS helper:

```js
function bodySchemaName(zdl) {
  const post = zdl.apis.CustomersApi.model.paths['/customers'].post;
  return post.requestBody.content['application/json'].schema['x--schema-name'];
}
```

## Type mapping

Section `types:` maps ZDL types to the target language, applied by the `mapType` helper:

```yaml
types:
  String: string
  Long: number
  Instant: Date
  array: "Array<{{type}}>"      # default "{{type}}[]"
  optional: "{{type}} | null"
```
```handlebars
{{name}}: {{mapType this}};     {{!-- parsed ZDL field: type, isArray, validations.required --}}
{{mapType "String"}}            {{!-- type name --}}
```

`optional` applies to fields without `validations.required`; `array` to `isArray` fields. ZDL has no map syntax (`Map` is a plain type name: map it with `Map: "Record<string, unknown>"`); a `map` key is an error. Unmapped types (entities, enums...) render as-is. Details: [Type mapping](../plugins/backend-application-default/TEMPLATE-SETS.md#type-mapping).

## Raw files and partials

`raw: true` entries are copied verbatim (no handlebars), e.g. `.gitignore`, `tsconfig.json`, binaries. Partials (`{{> partials/field}}`) resolve from the set root, see [Template resolution](../plugins/backend-application-default/TEMPLATE-SETS.md#template-resolution).

Sets can share templates and partials with the manifest `include:` list (another folder, `classpath:`, `.zip` or `https://` set used as extra lookup root after the set itself), e.g. `include: [ ../nodejs-rest-api ]`. Entries are still declared in your manifest. See [Sharing templates](../plugins/backend-application-default/TEMPLATE-SETS.md#sharing-templates).

## Formatting

By default the SDK formats nothing. A section can opt in to the SDK formatters for Java and Kotlin outputs: `formatters: { JAVA: palantir|spring|google, KOTLIN: ktfmt }` (see [Formatters](../plugins/backend-application-default/TEMPLATE-SETS.md#formatters); options `formatter`, `skipFormatting`, `haltOnFailFormatting`). Other formats: format the output with your own tools (prettier, gofmt, ...) after generation. Use `~` strip flags (`{{~#each x}}`) to keep generated whitespace tidy, see [Whitespace](../plugins/backend-application-default/TEMPLATE-SETS.md#whitespace).

## Testing the set

```bash
jbang zw -p TemplateSetCheck templates=./my-set test=true
```

`tests/<case>/{model.zdl, options.yml, expected/}`, with `plugin: zdl-project` in `options.yml`. The whole case folder (minus `expected/`) is copied to a temp folder preserving relative paths, so a sibling `openapi.yml` can be referenced with a relative `uri "openapi.yml"` (works for folder, zip and classpath sets; remote sets do not support tests). See [TemplateSetCheck](../plugins/backend-application-default/TEMPLATE-SETS.md#templatesetcheck).
