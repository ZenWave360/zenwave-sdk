# Creating template sets: agent guide

Use this guide when creating or porting a text-based template set. The manifest and helper reference is [TEMPLATE-SETS.md](../plugins/backend-application-default/TEMPLATE-SETS.md); slot models for generic projects are in [ZDL-PROJECT.md](../zenwave-sdk-cli/ZDL-PROJECT.md). Check the current implementation and examples when behavior is unclear; do not invent model keys or helper signatures.

## Start with the generated result

1. Identify the generator, inputs, target language, expected files, options, and which existing output must remain compatible. Inspect representative models and existing generated output.
2. Choose the plugin and section. Use `ZdlProjectPlugin` for a new project set; use an existing compatible plugin and `extends` when customizing its templates and behavior. Inspect its slot model and helper registrations: similar slot names across generators do not guarantee identical models or helpers.
3. Inventory the templates to add, replace, remove, or copy raw. Map each output to a slot, target path, condition, and model keys. Check which Java helpers and generator options existing templates use before porting them.
4. Build a small vertical slice first: one input, one entry, one generated file, and one expected output. Expand by feature, including cases with absent, empty, and multiple values.

Use the [ZDL project example](../zenwave-sdk-cli/src/test/resources/template-sets/zdl-project/) as a minimal starting point. The sibling `zenwave-sdk-template-examples` workspace contains larger Node, Spring and Quarkus examples when available; verify their status and SDK version before copying patterns.

## Manifest and template decisions

- Declare the section's plugin and select custom section names explicitly with `#section` when invoking the generator. Check the selection rules in the reference.
- Declare options and defaults; test user-provided values as well as defaults. Read generator fields and accessors to understand existing options and how the template model is populated.
- Use explicit manifest entries for files and replacements, especially for sets that may be served remotely. Local, zip, and classpath sets can implicitly override inherited templates by relative path; HTTP sets cannot. A local success alone does not establish remote equivalence.
- Use `raw: true` for files that must be copied byte for byte, including binary assets or files containing runtime `{{...}}` syntax. Use partials and includes for shared rendered content; check lookup order and relative paths.
- Treat target paths, `when` expressions, escaping, whitespace, and formatter choice as part of the output contract. Use triple braces only where raw output is intended. Inspect generated source, not just successful rendering.

## Choose and trace helpers

Use an existing SDK or plugin helper when it has the required semantics. Opt into the relevant `helpers:` libraries, then use a JS file for reusable set logic and an inline JS block for logic local to one template. Keep cross-file dependencies explicit and top-level JS code limited to declarations; files are also validated independently.

Before adding or changing a helper, trace its name and scope:

1. Built-in and generator helpers, including inherited skip helpers and `mapType`.
2. Top-level `helpers:` entries, in order.
3. Section `helpers:` entries, in order.
4. Inline JS functions, local to the template or partial containing the block.

Later definitions win. Library objects can also have individual functions replaced by JS. Overrides are supported; use distinctive names unless replacement is intentional, and inspect override warnings. Inline helpers can call set helpers, but set helpers cannot call inline helpers. A partial has its own inline scope.

JS helpers receive the current context as `this`, written arguments, and an options object with `hash` and `data.root`; use ordinary functions when accessing `this`. Model maps and lists are read-only. Check the current [JS helper calling rules](../plugins/backend-application-default/TEMPLATE-SETS.md#js-helpers), including object-context argument limitations, before porting Java helpers. Pass required outer-scope values explicitly where needed. JS runs in a sandbox: do not rely on modules, I/O, Java access, or unsupported language features.

## Validate behavior

- Run `TemplateSetCheck` for each relevant section, then run its snapshot cases (`test=true`). Inspect the effective entries, warnings, and output. Static checking is not a substitute for rendering, particularly for dynamic paths, remote sources, and plugin-specific helpers.
- Include representative inputs for each slot and important option combination. For a port, compare generated paths and contents against the existing plugin for equivalent inputs; explain intentional differences. Include a case for helper overrides and nested contexts where used.
- Snapshots compare a subset by default; use `strict=true` when the entire generated tree is the contract. Review snapshot updates before accepting them. Compile or run the generated project where feasible: valid Handlebars output may still be invalid target-language code.
- If publishing remotely, exercise the remote form too, especially inherited replacements and includes. Do not assume filesystem discovery works over HTTP.
- Record missing model data, helper differences, unsupported cases, and workarounds in the set's documentation rather than silently changing the generated behavior.
