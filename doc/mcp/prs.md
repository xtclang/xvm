# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

None at the moment.

# Open

- [#1238](https://github.com/xtclang/xvm/pull/1238): the MCP server's tests in a CI job of their own, `mcp-tests`,
  which runs when the MCP server changes; `nightly.yml` runs them with every other test.
- [#1237](https://github.com/xtclang/xvm/pull/1237): `xtc_build`, `xtc_test` and `xtc_run`. It has fixes that this
  branch's version of the three doesn't have yet, from the review plugin's reading of it: a module that doesn't
  compile is named rather than taken for one without tests, a test run that breaks off says so, and a cancelled call
  ends its program even when its answer was made. This branch takes them once it is merged.

# Merged

- [#1236](https://github.com/xtclang/xvm/pull/1236), on 2026-12-28: `xtc_rename`, `xtc_fix` and `xtc_format`. This
  branch has its version, and on top of it what an editor's workspace needs: unsaved text stops an edit, a document
  that the editor has open serves, and an action's edit may come from a resolve request.
- [#1235](https://github.com/xtclang/xvm/pull/1235), on 2026-12-28: the formatter keeps the continuation indent of
  `implements` and `extends` lines and of lines that start with an operator (#1233), and *Remove unused import* takes
  its line along (#1234).
- [#1218](https://github.com/xtclang/xvm/pull/1218), on 2026-12-28: the MCP protocol, `--mcp`, and the six tools that
  only read.
