## What's Changed in 2.12.1

### Lint: all the files of a project

- `jbang zw -p Lint projectFile=docs/project.md` checks every ZDL, ZFL and event model that the `spec` block of the project names, in one run and one report. The files may be in the repository, in a folder next to it or at an address.
- New rules: `spec.invalid`, `spec.file-missing` and `spec.format-unknown`, at the line of the block.
- The report has the files that were used: at the end of the text, in `project` in JSON and in `artifacts` in SARIF.
- SARIF: a finding in a file read from an address has no `uriBaseId`.
