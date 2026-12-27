# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

| # | Branch | What it does | Size | Pushed | Diff |
|---|---|---|---|---|---|
| 1 | `lagergren/mcp-read-tools` | The MCP protocol, `--mcp`, and the six tools that only read | 40 files, +3707/−29 | yes | [diff](https://github.com/xtclang/xvm/compare/master...lagergren/mcp-read-tools) |

What it needed, #1204, is on master. Before its PR is opened, rebase it onto today's master, which it is behind, and take
in what this branch has changed in the six tools since.
