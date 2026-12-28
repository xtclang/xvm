# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

1. `lagergren/formatter-clauses`, local only: the formatter keeps the continuation indent of `implements` and `extends`
   lines and of lines that start with an operator (#1233), and *Remove unused import* takes its line along (#1234).
   Both came up in the trial of the edit tools, and `xtc_format` and `xtc_fix` need them.
2. `lagergren/mcp-edit-tools`, local only: `xtc_rename`, `xtc_fix` and `xtc_format`. Tried with Claude Code and Codex.
   It has fixes that the edit tools of this branch don't have yet: what an edit applies to is looked up under the
   lock, a cancelled call writes nothing, a failure after a write says what was written, and diffs too long to show
   are told by their changed lines. This branch takes them once that PR is merged.

# Merged

- [#1218](https://github.com/xtclang/xvm/pull/1218), on 2026-12-28: the MCP protocol, `--mcp`, and the six tools that
  only read.
