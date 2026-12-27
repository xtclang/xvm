# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

| # | Branch | What it does | Size | Pushed | Diff |
|---|---|---|---|---|---|
| 1 | `lagergren/library-implementations` | The implementations and subtypes of a library's declaration, in both editors | 8 files, +182/−14 | no | |

It needs nothing else, but it and #1218 each add a function `librarySource` to `XdkWorkspaceNavigation`, so the one that
merges second needs a small rebase.

# Open

- [#1218](https://github.com/xtclang/xvm/pull/1218), a draft: the MCP protocol, `--mcp`, and the six tools that only read
