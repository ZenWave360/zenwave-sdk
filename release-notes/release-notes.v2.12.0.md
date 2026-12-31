## What's Changed in 2.12.0

Uses `dsl-kotlin` 1.14.0, `json-schema-ref-parser-kmp` 0.9.26, `asyncapi-parser-kmp` 0.6.0, `js-interpreter-kmp` 0.2.0 and `architecture-manifest` 0.9.6.

### AsyncAPI JSON Schema: incremental builds

- Set `minimalUpdate=true` to preserve unchanged generated files and avoid unnecessary recompilation. Changed and new files are updated; obsolete files are left untouched. By @notreal13 in #185.

### JSON Schema: nested `allOf`

- A property with a description and `allOf: [$ref]` keeps its type at any depth; from the second level on it was generated as `Object` (#186). Uses `json-schema-ref-parser-kmp` 0.9.26.

### Template sets

- A JS helper keeps the error of a call followed by a member access: `bad().x` fails with the error of `bad()`, not with `cannot read properties of null`. Uses `js-interpreter-kmp` 0.2.0.
- ZDL slots read the processed OpenAPI and AsyncAPI documents in `zdl.apis.<Api>.model`, with `x--schema-name` and `x--original-$ref`.

### Lint: event models

- `jbang zw -p Lint eventModelFile=<file>` checks an event model (Mermaid in Markdown, `.mmd`, `.mermaid`, or Emlang `.em.yaml`) against the ZDLs and ZFLs under the working directory, or the ones in `zdlFiles` and `zflFiles`.
- It also warns when a command goes to another screen in its ZDL than in the event model (`nav.destination-conflict`), with the edit that corrects the ZDL: in text, and as `eventModel`, `eventModels` and `fix` in JSON. Nothing is written.
- `zdlFiles` without any ZDL is a tool failure (exit code 2).
- `zflFile` also warns about the services, commands and events that the ZDL of a system lacks (`zfl.zdl.*`). With `strict=true` these warnings fail the run.

### `@skip` on inputs, outputs and events

- Nothing is generated for inputs, outputs and events with `@skip`, so they can be the base of others with `@copy`.
- Events with `@skip` are also left out of the event publishers, mappers, AsyncAPI and Markdown. If a method emits one in `withEvents` it is not emitted, with a warning.
- An input or output with `@skip` that a method uses keeps its schema in OpenAPI and AsyncAPI, and its class must exist.

### `@copy` and event publishers

- Chains of `@copy` (A copies B, B copies C) no longer depend on the order of the declarations.
- Methods of `EventPublisher`, `DefaultEventPublisher` and `InMemoryEventPublisher` now have a stable order that does not depend on the content of the events. In existing projects they are reordered once.

### Backend: creation from `@transition(to)`

- A service method with `@transition(to: X)` and no `from`, no id, returning the entity (singular, not Optional) is generated as a creation (Java and Kotlin): input mapped onto a new entity, lifecycle field set to `X`, `repository.save`, then events. With several `to` states a `TODO CUSTOM_REQUIRED` picks one. Optional returns are not creations and keep the previous body.

### Backend: generated code that did not compile

Java and Kotlin, except where noted:

- A command without parameters that emits an event: `EventsMapper` creates the event in a default method with a `TODO`, instead of a MapStruct method without arguments.
- `createXxxs(Input) Xxx[]` returns the list it creates, and its test calls that method (Java).
- `@delete` methods that return the entity load it, delete it and return it. With `@transition` they apply the transition and save, without deleting (Java; Kotlin already did).
- The `EventsMapper` of AsyncAPI listeners takes the date conversions only from `BaseMapper`: with both, MapStruct failed on events with dates.
- Listeners of another module no longer import the `domain.events` package of their own module, which does not exist when it has no events.

### Backend: Spring Modulith modules

- `moduleBasePackage` in the ZDL config is also the value of `layout.moduleBasePackage`. The module `package-info` (`ModuleMetadata.kt` in Kotlin) and `ArchitectureTest` are generated in the package of the module; they were generated in `basePackage`, where each module found the file of the previous one. Delete the old files from `basePackage`. The same applies to the other packages of the layout given as plain options, e.g. `commonPackage`.
- `allowedDependencies` has the modules referenced by `@calls` and `@listener` (`"bookings :: *"`), and the common module only when there is one. Set `layout.commonPackage "{{basePackage}}.common"` in modular projects: the shared `BaseMapper` is generated there, and without it Spring Modulith rejects the use of `BaseMapper` from the modules.
- A warning lists the `@listener` methods of the ZDL when `implementEventListeners` is off.

### Breaking changes

- `java-to-jdl`, `java-to-asyncapi`, `jdl-to-asyncapi`, `zdl-to-markdown` and `dsl-docs` are merged into one artifact: `io.zenwave360.sdk.plugins:legacy-plugins`. Plugin class names and packages are unchanged (`JavaToJDLGenerator`, `JavaToAsyncAPIGenerator`, `JDLToAsyncAPIPlugin`, `ZdlToMarkdownPlugin`, `DslDocsPlugin`); only Maven coordinates change. Update `zenwave-sdk-maven-plugin` dependencies and custom jbang catalogs. The `jbang zw` catalog (`release` and `snapshots` aliases) already uses `legacy-plugins`.
- `legacy-plugins` declares `jakarta.persistence-api` and `spring-data-mongodb` as optional dependencies (they were compile dependencies of `java-to-jdl` and `java-to-asyncapi`). When running `JavaToJDLGenerator` or `JavaToAsyncAPIGenerator`, they must be on the scanned application's classpath, which is normally already the case.
- Docs for these plugins: [legacy-plugins/README.md](../plugins/legacy-plugins/README.md).
