## What's Changed in 2.12.0

### Breaking changes

- `java-to-jdl`, `java-to-asyncapi`, `jdl-to-asyncapi`, `zdl-to-markdown` and `dsl-docs` are merged into one artifact: `io.zenwave360.sdk.plugins:legacy-plugins`. Plugin class names and packages are unchanged (`JavaToJDLGenerator`, `JavaToAsyncAPIGenerator`, `JDLToAsyncAPIPlugin`, `ZdlToMarkdownPlugin`, `DslDocsPlugin`); only Maven coordinates change. Update `zenwave-sdk-maven-plugin` dependencies and custom jbang catalogs. The `jbang zw` catalog (`release` and `snapshots` aliases) already uses `legacy-plugins`.
- `legacy-plugins` declares `jakarta.persistence-api` and `spring-data-mongodb` as optional dependencies (they were compile dependencies of `java-to-jdl` and `java-to-asyncapi`). When running `JavaToJDLGenerator` or `JavaToAsyncAPIGenerator`, they must be on the scanned application's classpath, which is normally already the case.
- Docs for these plugins: [legacy-plugins/README.md](../plugins/legacy-plugins/README.md).
