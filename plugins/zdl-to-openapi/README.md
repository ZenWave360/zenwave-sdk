# ZDL To OpenAPI Generator

Generate OpenAPI definition from ZDL Models:

- Component Schemas for entities, plain and paginated lists
- CRUD operations for entities

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZDLToOpenAPIPlugin \
    specFile=src/main/resources/model/orders-model.zdl \
    idType=integer \
    idTypeFormat=int64 \
    targetFile=src/main/resources/model/openapi.yml
```

## Options

| **Option**              | **Description**                                                                                                                                             | **Type**      | **Default**          | **Values**                                                                                                                                                 |
|-------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------|---------------|----------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `layout`                | Project organization and package structure [(docs)](https://github.com/zenwave360/zenwave-sdk/tree/main/plugins/backend-application-default#project-layout) | ProjectLayout | DefaultProjectLayout | DefaultProjectLayout, CleanHexagonalProjectLayout, LayeredProjectLayout, SimpleDomainProjectLayout, HexagonalProjectLayout, CleanArchitectureProjectLayout |
| `zdlFile`               | ZDL file to parse                                                                                                                                           | String        |                      |                                                                                                                                                            |
| `zdlFiles`              | DEPRECATED: ZDL files joined into one model (comma separated). Use zdlFile and reference other models with 'apis { zdl ... }'                               | List          |                      |                                                                                                                                                            |
| `apiFile`               | API Spec file to parse                                                                                                                                      | String        |                      |                                                                                                                                                            |
| `apiFiles`              | API Spec files to parse (comma separated)                                                                                                                   | List          |                      |                                                                                                                                                            |
| `authentication`        | Authentication configuration values for fetching remote resources.                                                                                          | List          | []                   |                                                                                                                                                            |
| `targetFolder`          | Target folder to generate code to. If left empty, it will print to stdout.                                                                                  | File          |                      |                                                                                                                                                            |
| `continueOnZdlError`    | Continue even when ZDL contains fatal errors                                                                                                                | boolean       | true                 |                                                                                                                                                            |
| `useJSpecify`           | Whether to add JSpecify nullability annotations to generated code                                                                                           | boolean       | false                |                                                                                                                                                            |
| `useJMolecules`         | Whether to add jMolecules DDD and architecture annotations to generated code                                                                                | boolean       | false                |                                                                                                                                                            |
| `idType`                | JsonSchema type for id fields and parameters.                                                                                                               | String        | string               |                                                                                                                                                            |
| `idTypeFormat`          | JsonSchema type format for id fields and parameters.                                                                                                        | String        |                      |                                                                                                                                                            |
| `title`                 | API Title                                                                                                                                                   | String        |                      |                                                                                                                                                            |
| `version`               | OpenAPI document version (info.version). Defaults to the ZDL config version, or 0.0.1                                                                       | String        |                      |                                                                                                                                                            |
| `dtoPatchSuffix`        | DTO Suffix used for schemas in PATCH operations                                                                                                             | String        | Patch                |                                                                                                                                                            |
| `targetFile`            | Target file                                                                                                                                                 | String        | openapi.yml          |                                                                                                                                                            |
| `operationIdsToInclude` | Operation IDs to include. If empty, all operations will be included. (Supports Ant-style wildcards)                                                         | List          |                      |                                                                                                                                                            |
| `operationIdsToExclude` | Operation IDs to exclude. If not empty it will be applied to the processed operationIds to include. (Supports Ant-style wildcards)                          | List          |                      |                                                                                                                                                            |
| `openapiMergeFile`      | OpenAPI file to be merged on top of the generated OpenAPI file                                                                                              | String        |                      |                                                                                                                                                            |
| `openapiOverlayFiles`   | Ordered list of overlay resources to apply on top of the generated OpenAPI file                                                                             | List          |                      |                                                                                                                                                            |



## Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.ZDLToOpenAPIPlugin --help
```

# OpenAPI To JDL

Generates JDL model from OpenAPI schemas

## Options

| **Option**         | **Description**                                                            | **Type** | **Default**             | **Values** |
|--------------------|----------------------------------------------------------------------------|----------|-------------------------|------------|
| `specFile`         | API Specification File                                                     | URI      |                         |            |
| `targetFolder`     | Target folder to generate code to. If left empty, it will print to stdout. | File     |                         |            |
| `entities`         | Entities to generate code for                                              | List     | []                      |            |
| `targetFile`       | Target file                                                                | String   | entities.jdl            |            |
| `useRelationships` | Whether to use JDL relationships or plain field                            | boolean  | true                    |            |
| `basePackage`      | Java Models package name                                                   | String   | io.example.domain.model |            |


## Getting Help

```shell
jbang zw -p io.zenwave360.sdk.plugins.OpenAPIToJDLPlugin --help
```
