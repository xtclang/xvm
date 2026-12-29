# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

None at the moment.

# Open

- [#1257](https://github.com/xtclang/xvm/pull/1257), on 2026-12-29: step 2, `xtc_docs`, always on, and the group
  `project`, on by default: `xtc_check_snippet`, `xtc_new_project` and `xtc_disassemble`. Its `ci-changes.py` puts the
  documents that `xtc_docs` serves in the mcp group. This branch has its versions since its rebase onto it
  (`remaining.md`, step 2), with the resources, prompts and editors' settings on top.
- [#1252](https://github.com/xtclang/xvm/pull/1252), on 2026-12-29: step 1 of the eight tools, the group `explore`,
  on by default, and `--tools` naming the groups that are on. This branch has its versions since its rebase onto it
  (`remaining.md`, step 1).
- [#1253](https://github.com/xtclang/xvm/pull/1253), on 2026-12-29, which replaced #1245: the MCP server's CI job runs
  only the packaged server's tests that start the MCP mode, those that the test sources' `McpMode` tags. This branch's
  own tests of the packaged server, `PackagedToolsTest` and `AgentPluginTest`, have the tag.
- [#1241](https://github.com/xtclang/xvm/pull/1241), on 2026-12-29: MCP over HTTP, in both protocol eras, and a log
  line for each tool call. This branch has it too, with resources and prompts, and for the server that an editor hosts.
  The pull request also had the user guide's page on coding agents, for what master has, and the configuration
  reference's table of every limit in the MCP server; this branch adds to both what only it has.
- [#1240](https://github.com/xtclang/xvm/pull/1240), on 2026-12-28: `xtc_debug` and `xtc_evaluate`, off until
  `--tools=debug`. This branch has its version of the tools; its `--tools` names the groups that are on, of three.
- [#1237](https://github.com/xtclang/xvm/pull/1237), on 2026-12-28: `xtc_build`, `xtc_test` and `xtc_run`. This branch
  has its version, and on top of it what debugging and an editor's workspace need: `Programs` keeps the runs and the
  debugged programs alike, and a run reports to the tools' own client, also in an editor's language server.
- [#1238](https://github.com/xtclang/xvm/pull/1238), on 2026-12-28: the MCP server's tests in a CI job of their own,
  `mcp-tests`, which runs when the MCP server changes; `nightly.yml` runs them with every other test.
- [#1236](https://github.com/xtclang/xvm/pull/1236), on 2026-12-28: `xtc_rename`, `xtc_fix` and `xtc_format`. This
  branch has its version, and on top of it what an editor's workspace needs: unsaved text stops an edit, a document
  that the editor has open serves, and an action's edit may come from a resolve request.
- [#1235](https://github.com/xtclang/xvm/pull/1235), on 2026-12-28: the formatter keeps the continuation indent of
  `implements` and `extends` lines and of lines that start with an operator (#1233), and *Remove unused import* takes
  its line along (#1234).
- [#1218](https://github.com/xtclang/xvm/pull/1218), on 2026-12-28: the MCP protocol, `--mcp`, and the six tools that
  only read.
