## What's Changed in 2.11.0

### Template sets: custom templates without Java

- `templates` now accepts a template set: a folder, `.zip`, `classpath:` folder or `https://` URL with a `zenwave-templates.yml` manifest. No Java class or `mvn install` of templates is needed. `new X` and class names keep working as before.
- The manifest `extends` a Java templates class (e.g. `BackendApplicationProjectTemplates`) and adds, replaces or removes entries per slot, with `target`, `when`, `overwrite`, `format` and `raw: true` (files copied byte for byte, binary safe).
- Inherited templates and partials are overridden by placing a file at the same relative path in the set.
- Options are declared in the manifest (string, boolean, number, enum), with defaults, coercion and validation, and documented like other plugin options.
- A manifest can hold several sections. Select one with `templates=<set>#<section>` or a JSON pointer `#/generators/<section>`; without it, the section whose key is the plugin id. Section `plugin:` (FQ class name, e.g. `io.zenwave360.sdk.plugins.BackendApplicationDefaultPlugin`) tells `TemplateSetCheck` which generator runs a custom-named section. This also works from Maven and `.zw` scripts.
- Remote sets: https only (http with `allowInsecureTemplates=true`), `authentication` headers or query params, ETag cache partitioned by credentials, `templatesOffline` and `templatesRefresh`. Credentials are redacted from errors.
- New `TemplateSetCheck` plugin (`jbang zw -p TemplateSetCheck templates=./my-set`): validates the set and compiles every template, prints the effective entry table, runs snapshot tests from `tests/<case>/` (`test=true`, `strict=true`) and updates them (`update=true|all`).
- `AsyncAPIGeneratorPlugin` accepts template sets in `templates` (`SpringCloudStream`/`SpringKafka` built-ins always win over a same-named folder): slots `common`, `producer*`, `consumer*`, optional `extends: SpringKafkaTemplates|SpringCloudStreamTemplates`, `formatters:`, `style` via `when`. `TemplateSetCheck` supports it, with `tests/<case>/` using `options.yml` + `apiFile` instead of `model.zdl`. Plugin ids such as `asyncapi-generator` now resolve in `TemplateSetCheck`. See the "AsyncAPI generator" section of [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md).
- Reference: [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md).

### ZdlProjectPlugin: generic ZDL project generator

- Template set section `formatters:` (`JAVA: palantir|spring|google`, `KOTLIN: ktfmt`): selects the SDK's own formatters by name (no new formats, no commands). `zdl-project` formats only what is declared; plugins that already format (backend, AsyncAPI) take `JAVA` as the default of their `formatter` option (an explicit option wins). Other keys/values are validation errors.
- New `ZdlProjectPlugin` (`jbang zw -p ZdlProject`, id `zdl-project`): language-neutral generator driven only by a template set (required): no inherited Java/Spring templates, options or formatters. Slots: all ZDL slots, `asyncApiAdapterByApi`/`asyncApiAdapterByChannel` and new OpenAPI slots `openApiByApi`, `openApiByService`, `openApiByOperation`, `openApiBySchema` (provider apis only, operations matched to ZDL methods by `operationId`).
- Section `types:` and `mapType` helper map ZDL types to the target language; `TemplateSetCheck test=true` warns about unmapped field types.
- `AsyncApiAdaptersGenerator` is now generic (language neutral) in `zenwave-sdk-cli`; the backend adapters generator is a thin subclass, output unchanged.
- New slot `listener`: one render per ZDL `@listener` binding (model `listener`, `listenerGroup`), next to `listenersByApi` (one per group). Listener model keys documented in ZDL-PROJECT.md.
- Docs: OpenAPI slots need the contract in ZDL `apis`; when it is generated from the ZDL, run `ZDLToOpenAPIPlugin` first, then `ZdlProjectPlugin` (two plugin blocks in one `.zw`, in that order).
- Reference: [ZDL-PROJECT.md](../zenwave-sdk-cli/ZDL-PROJECT.md).

### Template model and helpers

- Every slot model has a `generator` key: a read-only view of the generator's public fields and getters (e.g. `{{generator.idJavaType}}`).
- Enum slot models (`enum`, `inputEnum`, `eventEnum`) have `aggregates`: the entities that use the enum and the aggregate roots that reach them.
- New Handlebars helpers: `assignRoot`, `includes`, `uniq`, `split`, `regexReplace`, `humanize` (`paymentMethods` to `Payment methods`, `case="lower"|"title"`) and `add`, `subtract`, `multiply`, `divide` (integer or decimal, usable as subexpressions).
- Template sets: manifest `include:` lists other template sets (folder, `classpath:`, `.zip`, `https://`) as extra lookup roots for templates and partials, with transitive includes and cycle detection. A remote set may only include `https://` or `classpath:` sets. `TemplateSetCheck` validates and compiles included templates. See "Sharing templates" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md).
- Docs: `}` right after a mustache (JSX, Javadoc, Thymeleaf) needs the strip flag `{{name~}} }`.
- New comparison helpers `gt`, `gte`, `lt`, `lte`: numbers and numeric strings compare numerically, otherwise string order, `null` is false. `eq`/`neq` unchanged.
- Template sets: partials resolve in manifest `when:` and `target:` (`when: '{{> templates/partials/aggregate-root.hbs}}'`); partial names may keep the `.hbs` suffix, as entry `template:` paths.
- Template sets: option defaults are applied before layout placeholders, so `layout.outboundRepositoryPackage` (`{{persistence}}`) sees the set default when neither the user nor the ZDL `config` sets it.
- Template sets: JS helpers, run by the sandboxed js-interpreter-kmp (no I/O, step/time budget per call). Manifest `helpers:` (top level and per section) lists `.js` files (also from `include`d sets) and helper library ids; folders are not allowed. Inline `{{{{js}}}}` blocks define helpers local to one `.hbs`. Top-level functions become helpers called with `this` = current context, template args, hash, `options.data.root`, and return strings, booleans, numbers, lists or maps. Later wins: built-in/generator helpers < top-level `helpers:` < section `helpers:` < inline blocks; overrides are logged at INFO and listed as `TemplateSetCheck` warnings. Syntax errors (file:line) fail validation and `TemplateSetCheck`. See "JS helpers" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#js-helpers).

- Template sets: opt-in helper libraries `zdl` (ZDL model queries, HTTP, listeners, `jsonPath`), `naming` (`asInstanceName`, case conversions) and `java` (Java types and signatures from `ZDLJavaSignatureUtils`), listed by id in `helpers:`. Handlebars `{{java.fieldType field}}`, JS `helpers.java.fieldType(field)` (libraries live under the reserved global `helpers`, so a `zdl` param does not hide them); a JS file can override one function (`helpers.java.fieldType = function (field) {...}`). Not registered unless listed; unknown ids are validation errors. Third-party libraries ship as `io.zenwave360.sdk.templating.libraries.HelperLibrary` services on the classpath. See "Helper libraries" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#helper-libraries).

### Command results: errors, `@commitOn`, primitive and Blob returns

- ZDL methods declare their errors in the return union: `voidPayment(id, VoidPaymentInput) Payment | VoidFailed | PaymentNotFound`. An error with an `output` of the same name carries that data; otherwise only a message. `@commitOn(VoidFailed)` commits the transaction when that error is thrown; every other error rolls back.
- Methods can return standard field types (`count() Long`, `Boolean`, `String`, `BigDecimal`...) with no mapper call, and Blobs (`byte[]`, `ByteArray` in Kotlin).
- Model: `method.errors` (`[{name, output}]`), `method.commitOn`, `method.outcomes` (`@success`/`@failure`, for checks and diagrams only: generators do not read it, so outcomes never change generated files).
- backend-application-default (Java and Kotlin): one `<Error>Exception` per distinct error (with the output as payload, or a message), in the new layout package `inboundErrorsPackage` (`core.inbound.errors` by default; one per layout). Service methods declare `@throws` and `noRollbackFor` for `@commitOn` errors. New slot `error` for template sets.
- zdl-to-openapi: one response per error, status from `@post(errors: { VoidFailed: 409 })` (default 422), Problem Details body with the error output in `data`; primitive return schemas; Blob returns as binary.
- openapi-controllers (Java and Kotlin): `ErrorsExceptionHandler` maps the error exceptions to `ProblemDetail` with the configured status (only for `@RestController`); primitive and Blob responses.
- Handlebars helpers: `methodErrors`, `exceptionClassName`, `commitOnExceptions`, `serviceHasErrors`, `isPrimitiveReturnType`. `zdl` library (JS `helpers.zdl.*`): `methodErrors`, `allErrors`, `exceptionClassName`, `commitOnExceptions`, `isPrimitiveReturnType`, `isBlobReturnType`, `errorHttpStatus`, `errorHandlers`. An output named `*Error` gets the `*ErrorException` class, not the DTO name.
- Reference: "Command results" in [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md#command-results).

### Breaking changes

- The Handlebars `not` helper now uses truthiness (`!isTruthy(value)`). Strings other than `"false"` and the number `0` are truthy, so `not` of them is false; empty collections are falsy. Before, `not` returned true for any string other than `"true"`. Custom templates that call `not` on non-boolean values need review; the output of the built-in templates is unchanged.

- `isTruthy` (and `not`, `isFalsy`, `or`, `and`, `ifTruthy`) treats empty lists, maps and arrays as false, as `{{#if}}` does; manifest `when:` treats a rendered `[]`/`{}` as false. Output of the backend-application-default and kotlin templates for the SDK test ZDLs is unchanged.

- `BackendApplicationAsyncApiAdaptersGenerator.MappingClassification` moved to `io.zenwave360.sdk.generators.AsyncApiAdaptersGenerator.MappingClassification` (zenwave-sdk-cli), with the generic adapters logic. Java extensions referencing the old nested enum must update the import; compiled extensions fail with `NoClassDefFoundError`. The model value (`classification: GENERATED | CUSTOM_REQUIRED`) and the class `BackendApplicationAsyncApiAdaptersGenerator` (fields, subclassing) are unchanged.

### Fixes

- `TemplateInput` copies keep `skipOverwrite`.
- Layouts: an empty placeholder no longer leaves an empty package segment (`outbound//`).
