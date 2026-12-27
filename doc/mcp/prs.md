# PRs waiting to be opened

Branches off master that are finished and held back, in the order in which they should merge. The links show each
branch's diff against master on GitHub, once the branch is pushed. Remove a row when its PR is open.

| # | Branch | What it does | Size | Pushed | Diff |
|---|---|---|---|---|---|
| 1 | `lagergren/link-library-modules` | Hover works on a library's declarations before any module that uses the library has compiled | 2 files, +13/−2 | yes | [diff](https://github.com/xtclang/xvm/compare/master...lagergren/link-library-modules) |
| 2 | `lagergren/mcp-read-tools` | The MCP protocol, `--mcp`, and the six tools that only read | 40 files, +3707/−29 | yes | [diff](https://github.com/xtclang/xvm/compare/master...lagergren/mcp-read-tools) |

The second needs the first: without it, `xtc_describe` fails on declarations such as `json:Schema`.
