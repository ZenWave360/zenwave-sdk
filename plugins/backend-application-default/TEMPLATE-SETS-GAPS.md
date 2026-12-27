# Template sets: gaps found building a TypeScript set

Found while extracting the `nodejs-rest-api` template set (ZenWave360/zenwave-sdk-template-examples) with the local `2.11.0-SNAPSHOT`, branch `feature/template-set-manifest`. The SDK was not modified. Paths like `zenwave-templates/` refer to that set, now `nodejs-rest-api/template-set/`. Each entry: what is missing, why the TypeScript set needs it, the workaround in this repo, and a suggested SDK change.

## 1. No formatter for TypeScript output

- Missing: `format` only knows JAVA, KOTLIN, YAML, JSON, SQL, GHERKIN, MARKDOWN, JDL. Nothing formats `.ts`, `.js`, or `.prisma`.
- Why: the generated project runs `prettier --check .` in `npm run lint`. Prettier decides line breaks from line length, so the right layout depends on the names in the model.
- Workaround: the templates are written so the output for this ZDL is already Prettier-clean (verified by `npm run lint` in `build/generated`). Another model with longer names can produce lines Prettier would wrap. `prisma/schema.prisma` is valid but not column-aligned; `npx prisma format` aligns it.
- Suggestion: a post-generation command per section (for example `postGenerate: ["npx prettier --write {files}"]`), or a pluggable formatter keyed by extension.

NOT PLANNED
- WON'T DO: no post-generate commands (remote sets would run them); format in build (`npx prettier --write`), documented in TEMPLATE-SETS.md.

## 2. Standalone block lines are not removed

- Missing: Handlebars.java does not strip lines that hold only a block tag (`{{#each}}`, `{{/if}}`), so every such line leaves a blank line. The Mustache "standalone" rule is off.
- Why: blank lines break Prettier and make the output noisy.
- Workaround: one convention in every template: block tags on their own line use left strip only (`{{~#if x}}`, `{{~else}}`, `{{~/each}}`). The newline after the tag ends the previous line.
- Suggestion: enable standalone-line stripping for template sets (an option in the manifest, or `Handlebars.prettyPrint(true)`).

IMPORTANTE: evaluar que va a pasar con todas las plantillas actuales si se activa Handlebars.prettyPrint(true)
- DONE: documented (TEMPLATE-SETS.md Whitespace); prettyPrint not enabled (would change existing templates' whitespace).

## 3. Comments cannot strip whitespace

- Missing: `{{~!-- ... --}}` and `{{!-- ... --~}}` are parse errors.
- Workaround: template header comments are at the end of each file, with no trailing newline.
- Suggestion: accept strip flags on comments, as Handlebars.js does.
- DONE: documented (TEMPLATE-SETS.md Whitespace: comment at end, no trailing newline); strip flags on comments still a parse error.

## 4. `not` is true for any non-boolean string

- Missing: `not` returns `!Boolean.valueOf(String.valueOf(value))`, so `(not "Customer")` is `true`. `(not method.parameter)` therefore never detects a missing parameter.
- Workaround: `isFalsy` for strings and lists; `not` only for booleans.
- Suggestion: implement `not` as `!isTruthy(value)`.
- DONE: `not` = `!isTruthy` (commit f0bece78); `isFalsy` kept. Documented in TEMPLATE-SETS.md.

## 5. `assign` inside nested `#each` is lost

- Missing: `assign` walks up the context chain only while the parent model is a `Map`. Inside `{{#each svc.aggregates}}` (a list of strings) the value lands in a map that the outer template cannot read.
- Why: flags such as "this aggregate has a paginated method" or "this service emits event X" are computed once per file.
- Workaround: flags are assigned only from loops over maps (`{{#if (eq svc.aggregates.[0] entity.name)}}` instead of looping over `svc.aggregates`). Per-event membership uses a JsonPath filter: `(jsonPath service "$.methods.*[?(@.withEvents anyof ['" event.name "'])]")`.
- Suggestion: `assign` should write to the root model, or add a scoped `let`/`set` helper.

NOTA: assign es un helper que yo he creado? es posible que tenga una implementacion no optima, pero tenemos que mantener la compatibilidad de todo lo existente
- DONE: `assignRoot` added (writes to root model).

## 6. ZDL `pattern` loses its last character

- Missing: `ZdlListenerImpl.processFieldValidations` (dsl-kotlin, `ZdlListenerImpl.kt:378`) takes `s.substring(1, s.length - 2)` of `/.../`. `pattern(/^[^@]+@[^\\s@]+\\.[^\\s@]+$/)` becomes `^[^@]+@[^\\s@]+\\.[^\\s@]+`: the `$` anchor is gone. The OpenAPI document of the Java example still has the `$`.
- Why: the domain check of `email` is generated from this value.
- Workaround: none in the templates (guessing the lost character would be wrong for other patterns). The generated domain regex is not anchored at the end. HTTP requests are still validated with the full OpenAPI pattern. The golden sample keeps the `$`; this is the only line where generated `src/` differs from the golden sample.
- Suggestion: strip only the `/` delimiters (`s.length - 1`), after checking what text the grammar passes. Fix tracked in dsl-kotlin.

SE ARREGLA en el DSL

- Still open in 2.11.0-SNAPSHOT of 2026-12-09: node-ssr-htmx `customer-form.ts` and `customer.ts` differ from the reference only by the `$`.
- DONE: fixed in dsl-kotlin develop (`s.length - 1`), SDK uses dsl 1.11.1-SNAPSHOT.

## 7. No raw (verbatim) entries

- Missing: every entry is rendered by Handlebars. A runtime file that contains `{{` cannot be emitted, and verbatim files must be copied into the set by hand.
- Workaround: the runtime files are copied from the golden sample by `scripts/sync-runtime-templates.mjs`, which fails if a file contains `{{`. `--check` reports stale copies.
- Suggestion: a `raw: true` entry flag (copy without rendering), or a `copy` slot for whole folders.
- DONE: `raw: true` entries (byte copy, binary-safe).

## 8. No list helpers

- Missing: no `includes`, `uniq`, or `filter` helper. JS helpers are not available yet.
- Why: "enums used by this aggregate", "events emitted by this service", and "inputs used by paginated methods" need membership tests or de-duplication.
- Workaround: JsonPath filters through `jsonPath` (see 5), and loops over the fields that use an enum. Two fields with the same enum in one aggregate would import it twice; this ZDL has one.
- Suggestion: `includes`, `uniq`, and `where` helpers, or the planned JS helpers.
- DONE: `includes` and `uniq` added; no `where`, use jsonPath filters.

## 9. Enum slot has no owning module

- Missing: the `enum` slot model has `enum` only. Nothing says which aggregate or module uses it.
- Workaround: the target concatenates the names of the `@aggregate` entities, which is the single module `customer` for this ZDL.
- Suggestion: add the owning aggregate(s) to the enum model, or a helper that finds them.

ADD to model
- DONE: enum slots get `aggregates` (owning entities).

## 10. `aggregate` and `domainEvents` slots do not cover `@aggregate` entities

- Missing: `aggregate` iterates ZDL `aggregate X (Root)` declarations, and `domainEvents` iterates aggregate command events. This ZDL uses `@aggregate` entities and `withEvents` on service methods, so both slots render nothing.
- Workaround: `entity` slot with `when: "{{entity.options.aggregate}}"`; events read from `zdl.events`.
- Suggestion: document this in `TEMPLATE-SETS.md`, or add an `aggregateRoot` slot that covers both styles.

NOT SURE, maybe just document 
- DONE: documented in TEMPLATE-SETS.md (aggregate/domainEvents, @aggregate workaround).

## 11. TemplateSetCheck and required options

- Missing: the static check fails with `options.packageName: required option has no value` unless the value is passed on the command line, although the check renders nothing.
- Workaround: pass `packageName=x` to `TemplateSetCheck`.
- Suggestion: skip `required` in check mode, or read values from the test cases.
- DONE: static check skips `required` (types/enums/defaults still checked); `test=true` cases still require values.

## 12. Section names and test cases

- Missing: without `#backend-typescript`, `TemplateSetCheck` skips the section ("no plugin 'backend-typescript'"). In a case `options.yml`, `plugin:` must be the plugin id (`backend-application-default`), not the section name; `plugin: backend-typescript` fails with "Plugin not found". `TEMPLATE-SETS.md` says custom-named sections need `plugin:` in each case, which reads as the section name.
- Workaround: `templates=./zenwave-templates#backend-typescript` on every command, `plugin: backend-application-default` in the case.
- Suggestion: clarify the docs, or let the manifest section declare its plugin (`plugin: backend-application-default`).
- DONE: section `plugin:` key selects the section without `#` (ambiguity = error); TemplateSetCheck uses it; case `plugin:` may be a section name.

## 13. Handlebars and JavaScript template literals

- Not a defect, but friction: `${{{name}}}` parses as a triple-stash, so `${name}` next to a mustache needs `{{{concat "${" name "}"}}}`. `{{ }}` HTML-escapes `'` and `=`, so patterns and topics use `{{{ }}}`.
- Suggestion: document the `concat` idiom for JS/TS sets.

document
- DONE: documented in TEMPLATE-SETS.md (JS/TS templates, concat).

## 14. No string split or regex helper

- Missing: no helper splits a string or replaces by regex (`CustomHandlebarsHelpers` has `concat`, `path`, case helpers; jknack `StringHelpers` has only literal `replace`, `substring` by index).
- Why: the npm package name should derive from ZDL `config.basePackage`: drop the TLD, first remaining segment is the scope, the rest joined with `-` (`com.arcadiaeditions.payments.processing` -> `@arcadiaeditions/payments-processing`).
- Workaround: `packageName` stays a required set option.
- Suggestion: `split`/`regexReplace` helpers, or a small `npmPackageName basePackage` helper; JS helpers would also cover it.

both helpers
- DONE: `split` and `regexReplace` added.

## 15. Handlebars and `}` after a mustache (JSX, Javadoc, Thymeleaf)

- Not a defect, but friction: `{form.{{field.name}}}` (JSX), `{@code {{name}}}` (Javadoc) and `${ {{form}} }`/`*{ {{name}} }` (Thymeleaf) end in `}}}`, which Handlebars reads as a triple-stash close and fails to parse ("found: '}}}', expected: '}}'"). `{ {{name}}...}` keeps a stray space.
- Workaround: `{form.{{field.name~}} }` and `{ {{~row}}.id}`: the strip flag eats the space.
- Suggestion: document it next to the `concat` idiom (gap 13).
- DONE: documented in TEMPLATE-SETS.md (JS/TS templates, `{{name~}} }`), workaround verified by a test render.

## 16. Labels and plural phrases need a helper chain

- Missing: a field name to a UI label (`paymentMethods` -> `Payment methods`) takes `capitalizeFirst (lower (regexReplace name "([a-z0-9])([A-Z])" "$1 $2"))`, repeated for lower-case phrases (`New payment method`). No arithmetic helper either (`criteria.fields.length + 1` grid columns).
- Workaround: a `partials/label.hbs` partial; layout changed to `md:grid-flow-col md:auto-cols-fr` (node-ssr-htmx).
- Suggestion: JS helpers (`label`, `phrase`), when they land.
- DONE: `humanize` (`case="lower"|"title"`, acronyms kept) and `add`/`subtract`/`multiply`/`divide` helpers; `list.length` already works in Handlebars.java.
- Applied in node-ssr-htmx and springmvc (labels, `md:grid-cols-{{add (size ...) 1}}`). Still open: no numeric comparison. TEMPLATE-SETS.md shows `{{#if (gt (add a 1) b)}}` but `gt` is not registered (`could not find helper: 'gt'`; `ConditionalHelpers` is imported, not registered). springmvc keeps a regex for `maxlength > 255`.
- DONE: `gt`, `gte`, `lt`, `lte` registered (numbers and numeric strings numerically, else string order, `null` false). `ConditionalHelpers` stays unregistered: its `eq`/`neq`/`and`/`or`/`not` would replace ours. `eq`/`neq` unchanged.

## 17. ZdlProjectPlugin sets cannot share templates

- Missing: a set can only read its own folder, so `node-ssr-htmx` copies 17 domain/application/persistence/messaging templates from `nodejs-rest-api` and checks them with a script (`scripts/check-shared-templates.mjs`).
- Suggestion: a manifest `include:`/`from:` (another set's folder, or a shared partials folder), once the sets stabilize.
- DONE: manifest `include:` (templates and partials looked up in included sets after the set itself; transitive, cycle check, remote sets only include https/classpath).
- Applied: node-ssr-htmx includes `../../nodejs-rest-api/template-set`; copies and check script removed.

## 18. Partials do not resolve in manifest `when:`

- Missing: `when: '{{> templates/partials/aggregate-root.hbs}}'` fails with `Can't resolve: 'templates/partials/aggregate-root.hbs'` (the inline template has no set root). Quarkus repeats a three-branch condition (aggregate, lifecycle, root of an `aggregate` declaration) in several entries.
- Suggestion: resolve partials in `when:` and `target:` like in entry templates.
- DONE: inline `when:`/`target:` already used the set loader; the failure was the `.hbs` suffix (`x.hbs` looked up as `x.hbs.hbs`). Partial names may now keep `.hbs` (set-relative, as entry `template:` paths), in entry templates too. `{{> (partial 'templates/partials/x')}}` in `when:` is relative to the set root.

## 19. `or`, `and`, `isTruthy` treat an empty list as true

- Missing: `isTruthy` checks `toString()`, so `[]` (a `jsonPath` with no match) is true, while `#if` treats it as false. `when: '{{jsonPath zdl "$.entities[*].options.auditing"}}'` is always true; `(or a (jsonPath ...))` too.
- Workaround: `{{#if (jsonPath ...)}}true{{/if}}`, `#if`/`else if` chains instead of `or` (quarkus).
- Suggestion: empty collections and maps falsy in `isTruthy` (same as Handlebars `#if`).
- DONE: empty lists, maps and arrays falsy in `isTruthy` (`not`, `isFalsy`, `or`, `and`, `ifTruthy`); `when:` also treats a rendered `[]`/`{}` as false. Backend and kotlin output for all SDK test ZDLs (4 and 3 option combos) identical before/after.

## 20. Set option defaults do not reach the layout

- Missing: with `options: { persistence: { default: jpa } }` and no `persistence` in the ZDL `config`, `layout.outboundRepositoryPackage` renders `core.outbound.` (the `{{persistence}}` placeholder is interpolated before set defaults apply).
- Workaround: pass `persistence` explicitly (quarkus test cases).
- Suggestion: apply set option defaults before layout interpolation.
- DONE: layout placeholders are processed with the bound options (user/ZDL value, else set default). User and ZDL values still win.

## 21. No JS helpers

- Missing: `ScriptHelperEngine` is a placeholder; a `helpers:` key, a `.js` file or a `{{{{js}}}}` block fails validation. Quarkus templates call about 60 Java helpers of `BackendApplicationDefaultHelpers`, `OpenAPIControllersHelpers`, `AsyncAPIHandlebarsHelpers` and its own `*Helpers` (`fieldType`, `populateField`, `serviceCall`, `mapperInputCallSignature`, `transitionTargets`...) that `ZdlProjectPlugin` does not register. Entities, services, mappers, repositories and controllers wait for them (`quarkus/docs/template-set-plan.md`).
- Status: known, in progress on `js-interpreter-kmp`.

## 22. No `ZdlProjectPlugin` slot for internal event listeners

- Missing: `BackendApplicationDefault` renders `listenersByApi` (`listenerGroup`, `mapperBindings`) for `@listener` bindings with `implementEventListeners`. `ZdlProjectPlugin` has no such slot, so Quarkus `EventListeners` / `EventListenersMapper` have nowhere to go.
- Suggestion: a `listenersByApi` slot (same model) in `ZDLProjectGenerator`.
- DONE: `listenersByApi` was already a `ProjectTemplates` slot rendered by `ZDLProjectGenerator` (so by `ZdlProjectPlugin` too), only undocumented there. Added `listener` (one render per `@listener` binding: `listener`, `listenerGroup`). Model keys in ZDL-PROJECT.md.

## 23. OpenAPI slots need the contract declared in ZDL `apis`

- Missing: `openApiByApi` / `openApiByService` / `openApiByOperation` / `openApiBySchema` only see `apis { openapi(provider) ... }`. Projects that generate `openapi.yml` from the ZDL (`ZDLToOpenAPIPlugin`, as the Quarkus e2e projects) declare no `apis`, so the slots render nothing. The model also differs from `OpenAPIControllersGenerator` (`serviceOperations`, request/response DTO names): controller templates need rewriting, not only moving.
- Suggestion: document the chain (`ZDLToOpenAPIPlugin` first, then `ZdlProjectPlugin` with `apis` pointing to the generated file), or an option to feed the generated contract to the OpenAPI slots without editing the ZDL.
- DONE (docs): chain documented in ZDL-PROJECT.md (one `.zw`, two plugin blocks in order; the ZDL parses before the file exists). Verified by `ZDLToOpenAPIThenZdlProjectTest`. Model differences with `OpenAPIControllersGenerator` remain.

## 24. `@Generated` date ignored only when on one line

- Missing: `TemplateSetCheckProcessor.GENERATED_DATE` is `Generated\([^)\n]*date...`: it does not cross a newline. The `spring` formatter (AsyncAPI plugin default) wraps `@jakarta.annotation.Generated(value = "...",\n\t\tdate = "...")`, so every AsyncAPI snapshot with that annotation differs on each run (quarkus `asyncapi-quarkus` cases: consumers, producers, in-memory producers).
- Suggestion: allow newlines inside the annotation (`[^)]*`).
- Status: fixed (pattern crosses newlines).

## 25. JS helpers lose a written param equal to the current context

- Missing: `ScriptHelperEngine.params` drops the first written param when it is the same object as the current context (`context == options.context.model()`), so `{{#each methods as |method|}}{{methodPolicies method}}` calls `methodPolicies(options)`: arguments shift and `options` lands in the first param. Java helpers receive the context in that case.
- Workaround: quarkus `helpers/backend.js` checks "only options received" and uses `this` as the first param.
- Suggestion: Java helper semantics (always pass `context` first, `{{fn}}` included), or count the written params from the tag instead of comparing identities.
- Status: fixed (written param count from handlebars.java `Context.PARAM_SIZE`; the quarkus `_onlyOptions` workaround still works, no longer needed).

## 26. TemplateSetCheck reports JS and plugin helpers as missing

- Missing: the static template check (`invalid handlebars template: ... could not find helper`) flags helpers defined in the set `helpers:` JS files (`hasLifecycle`, `abstractClass`...) and helpers the plugin registers (AsyncAPI section: `producerInterfaceName`, `operationMessages`). The cases render fine; only the check fails (quarkus: 29 problems).
- Suggestion: validate with the same helper registry as generation (JS functions, library `<id>.<fn>`, plugin helpers).
- Status: fixed. Cause: every `.hbs` of the set was compiled with each section's engine (backend templates with the AsyncAPI engine). Now a section compiles its own entries (reported directly) and the other files (partials) are a problem only if they fail with every checked section; entries of other sections are skipped. The engine is the generator's (new instance, its helpers, set registered); a generator that cannot be configured is reported.

## 27. JS helpers cannot read outer scope variables

- Missing: Java helpers use `options.get("method")` to read a variable of an enclosing scope; JS helpers only see `this` and `options.data.root`. `wrapWithMapper` needs the current `method` from a partial's parent.
- Workaround: templates pass it as hash (`{{wrapWithMapper _entity method=method}}`).
- Suggestion: `options.lookup(name)` resolving through the context stack, as `Options.get`.

## 28. AsyncAPI adapter slots have no Java flavour in `ZdlProjectPlugin`

- Missing: `ZdlProjectPlugin` renders the language-neutral `AsyncApiAdaptersGenerator` model (simple type names, default classification). The Java flavour (`consumerApiPackage`/`modelPackage` per api, `x--adapterJavaType`, `x--adapterHeadersType`, qualified `consumerServiceInterfaceType`/`serviceType`, MapStruct classification) lives only in `BackendApplicationAsyncApiAdaptersGenerator`, used by `BackendApplicationDefaultPlugin`.
- Workaround: quarkus `helpers/asyncapi-adapters.js` re-derives it (`adapterJavaType`, `adapterHeadersType`, `adapterCustomReason`...). `hasGeneratedMappings`/`generatedMappings` still follow the neutral classification.
- Suggestion: a `ZdlProjectPlugin` option to pick the adapter flavour (`asyncApiAdapters: java`), or the Java keys always present in the model.

## 29. `@listener` on a `zdl` api fails without the referenced model, even when no listener entry renders

- Missing: with `listenersByApi`/`listener` entries in the manifest, `ZdlProjectPlugin` loads the referenced ZDL (`zdl client X "payments-processing.zdl"`) and fails if it is missing, although the entries' `when:` (`implementEventListeners` false) would skip them. `BackendApplicationDefaultPlugin` only needs it with `implementEventListeners`.
- Workaround: the quarkus test case ships the referenced ZDL.
- Suggestion: resolve listener groups lazily, or warn instead of failing.

## 30. `runtimeHeadersMap` emits `Map.entry(...)` but one template still wraps it in `Map.of(...)`

- Missing: since b0a4740e4 `AsyncAPIHandlebarsHelpers.runtimeHeadersMap` returns `java.util.Map.entry("k", "v"), ...`. `asyncapi-generator` `shared/common/Headers.hbs` uses `Map.ofEntries(...)` (compiles); `asyncapi-spring-cloud-streams3` `SpringCloudStream3Generator/common/Headers.hbs` still uses `java.util.Map.of(...)`, which does not compile with entries. The quarkus SmallRye producer had the same bug (fixed there: `Map.ofEntries`).
- Suggestion: `Map.ofEntries` in `SpringCloudStream3Generator/common/Headers.hbs`; a test compiling a producer with runtime headers.

## 31. No `backend` helper library: each Java backend set ports `BackendApplicationDefaultHelpers` to JS

- Missing: the libraries `zdl`, `naming`, `java` cover model lookups and Java types, not the backend plugin logic the official templates rely on: service/entity/event pairs for mappers (`serviceParameterEntityPairs`, `serviceEntityReturnTypePairs`, `listOfPairEventEntity`), event publication planning (`serviceMethodEventPublications`), lifecycle and policies (`methodPolicies`, transitions), validation annotations, CRUD method detection, JPA relationship helpers. A set that reuses the official backend templates must port them: quarkus `helpers/backend.js`, ~59 helpers, ~480 lines, including a `HashMap` iteration order emulation to match the jar output.
- Suggestion: a `backend` library (ServiceLoader SPI, like `java`) exposing those `BackendApplicationDefaultHelpers` functions with explicit params (`zdl` last), so `helpers: [zdl, naming, java, backend]` gives a set the same model the official templates get.

## 32. A `type: string` option with commas reaches templates as a list

- Missing: `Plugin`/`Main` split every comma separated option value into a `List`, also when the manifest declares the option `type: string`. In JS it arrives as a list view whose `String()` is `[a, b, c]`: splitting on commas leaves `[a` and `c]` (quarkus `businessFlowOperationIds` silently dropped the first and last operation).
- Suggestion: honour the declared type (no split for `string`), or a `type: list` that always gives a list; document it.

## 33. A list view from Java returned inside a JS object resolves to null; the template silently reads the parent context

- Missing: a helper that receives a list from a subexpression (a read-only view of a Java list) and returns it as a property of a new object (`return { operations: list }`) gives a property Handlebars cannot resolve; Handlebars.java then walks up and `{{#each operations}}` iterates the root `operations`. No error. `Array.from(list)` fixes it.
- Suggestion: convert views back to their Java values when a JS result is converted; at least fail instead of resolving to null.

## 34. No `method` slot: one render per service method

- Missing: an action page belongs to a method, not to its input. Route, verb, `@transition(from)`, redirect target and aggregate come from the method; the input gives only the fields, and one input can serve several methods (create and update). Today a UI set renders action pages from the `input` slot, which gives only the input. Workaround (springmvc `helpers/ui.js`): search `zdl.services` for the methods that take the input and guess which action the page is for.
- Suggestion: a `method` slot rendered once per service method, with `method`, `service`, `aggregate`, `input`, `output` and `transition` in context, filterable by condition (e.g. `isCommand`, see 35). It also serves one `CommandHandler`/use case per file (Clean Architecture) and one test per method. The `input` slot keeps what belongs to the input (form class, mapper).

## 35. No query/command distinction in the model

- Missing: a UI or REST set must decide whether a method is a query (GET) or a command (POST). Without an HTTP annotation, "no input and a return" is not enough: `resumeSubscription(id) Subscription` with `@transition` is a command. Workaround (springmvc and node-ssr-htmx helpers): a method with `@transition`, an input, or no return is a command.
- Suggestion: a computed `method.isCommand`/`isQuery` (with the `@transition` rule), or a `@query` annotation.

## 36. No exception contract for rejected transitions and missing ids

- Missing: the official backend throws `IllegalStateException` on a rejected transition and `NoSuchElementException` from `orElseThrow()` on a missing id; neither is documented. A UI set catches `IllegalStateException` to show an error flash and has to guess the rest.
- Suggestion: a typed exception per case (e.g. `InvalidTransitionException`), documented in TEMPLATE-SETS.md.

## 37. Enum values without an explicit value have no ordinal

- Missing: enum members declared without a value have `value: null` and no position. A set that stores enums as numbers uses `@index` inside `{{#each}}`, which breaks when values are filtered or sorted.
- Suggestion: expose `ordinal` on each enum value.

## 38. Transition and lifecycle shapes are not documented

- Missing: `method.transition.from` is always a list, `method.options.transition.from` is a scalar when there is one state; `entity.lifecycle` is only `{field, initial}` (the enum type comes from `entity.fields[field].type`). Sets found this by dumping the model.
- Suggestion: document both in TEMPLATE-SETS.md (and which to use), and a `json` helper to dump a model node while writing templates.
- PARTIAL: the method result shape (`returnType`, `errors`, `commitOn`, `outcomes`, primitive returns) is documented in TEMPLATE-SETS.md, Command results (spec dsl-kotlin/command-outcomes). Transition and lifecycle shapes still open.

## 39. `assign` variables leak across templates

- Missing: a variable set with `assign` in one template is still set in the next one rendered. node-ssr-htmx resets its variables at the top of each web template.
- Suggestion: scope `assign` to one template render.

## 40. The `withEvents anyof` JsonPath filter fails on alternative events

- Missing: with alternatives (`withEvents [PaymentVoided | PaymentVoidFailed]`), `withEvents` holds a nested list, and the filter of gap 5, `(jsonPath service "$.methods.*[?(@.withEvents anyof ['X'])]")`, fails the render with `JsonPathException: Could not determine value type`. Found in `nodejs-rest-api` with `payments-command-outcomes` (examples repo, 2026-12-16).
- Workaround: a JS helper over `method.withEvents` that keeps the strings (the events always emitted) and lists the nested alternatives apart (`methodEvents`, `methodEventAlternatives` in `nodejs-rest-api/helpers/model.js`). `zdl.methodEvents` flattens the alternatives, so it cannot tell them apart.
- Suggestion: a library function that returns `withEvents` as `{ always: [...], alternatives: [[...]] }`, and the gap 5 text pointing to it instead of the filter.

## 41. A JS helper loses the error of a call followed by a member access

- Missing: with `function bad() { throw new Error('the real message'); }`, `bad().x` does not propagate the error: it continues with `null` and fails with `cannot read properties of null (reading 'x')`. `const z = bad(); z.x` gives the right message. Found in `blood-rest-api` (examples repo, SDK 2.12.0-SNAPSHOT of 2026-12-25), whose helpers throw to refuse a model that is not supported.
- Workaround: a `const` for the result of every function that can throw.
- Suggestion: propagate the error of the call before the member access is evaluated (`js-interpreter-kmp`).
- DONE: fixed in js-interpreter-kmp develop (Q554), SDK uses 0.2.0-SNAPSHOT.

## 42. The contract in `zdl.apis` has no schema names in the ZDL slots

- Missing: the ZDL slots can read the OpenAPI document (`zdl.apis.<Api>.model`, with the `$ref` resolved), which is useful in the templates of the domain, for example for the sample data of a command test. But `x--schema-name` and `x--original-$ref` are added later, for the OpenAPI slots, so the schema of a body has no name.
- Workaround: `blood-rest-api/helpers/model.js` looks for the same object (`===`) in `components.schemas`.
- Suggestion: process the documents before the ZDL slots are rendered, and document `zdl.apis.<Api>.model` in ZDL-PROJECT.md.
- DONE: `ReferencedApisProcessor` runs before the ZDL slots (`ZdlProjectPlugin`, `BackendApplicationDefaultPlugin`; any role); documented in ZDL-PROJECT.md.
