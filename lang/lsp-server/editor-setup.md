# Testing the Ecstasy Language Server with External Editors

This guide explains how to build the Ecstasy language server jar and connect it to
text editors like Neovim, Emacs, or VS Code -- without using the IntelliJ plugin.

## Prerequisites

- **Java 25+** is required to build and run the server, whichever adapter it uses: the build
  compiles for Java 25, and the optional tree-sitter adapter also uses the Foreign Function &
  Memory API. Verify with `java -version`.

> **Note:** All `./gradlew :lang:*` commands below assume `-PincludeBuildLang=true -PincludeBuildAttachLang=true` are passed when running from the project root. See [Composite build semantics](../../AGENTS.md#composite-build-semantics) in the project AGENTS.md for details.

## Step 1: Build the Fat JAR

The fat JAR bundles all dependencies into a single self-contained jar.

The `lang` composite build is disabled by default, so you must enable it with
Gradle properties:

```bash
./gradlew :lang:lsp-server:fatJar
```

The output jar is:

```
lang/lsp-server/build/libs/lsp-server-<version>-all.jar
```

where `<version>` is `xdk.version` in `version.properties`. The commands below use the same placeholder.
Instead of building it, you can download `lsp-server-<version>-all.jar` and its `.sha256` from a
[release](https://github.com/xtclang/xvm/releases) after 0.5.0, or master's from the
[language server snapshot release](https://github.com/xtclang/xvm/releases/tag/lsp-server-snapshots).
Both also have it as `lsp-server-all.jar`, whose URL doesn't change with the version, for a setup that downloads it:
<https://github.com/xtclang/xvm/releases/latest/download/lsp-server-all.jar> for the latest release, and
<https://github.com/xtclang/xvm/releases/download/lsp-server-snapshots/lsp-server-all.jar> for master.

### Using the mock adapter

To build with the mock adapter instead of the default compiler adapter:

```bash
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=mock
```

The mock adapter uses regex-based parsing and has no native dependencies. It
provides basic symbol detection but not full syntax-aware features.

## Step 2: Verify the Server Starts

Run a quick smoke test by sending a raw LSP `initialize` request via stdin:

```bash
echo -ne 'Content-Length: 73\r\n\r\n{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"capabilities":{}}}' \
  | java -jar lang/lsp-server/build/libs/lsp-server-<version>-all.jar
```

You should see a JSON-RPC response containing the server's capabilities. The
server also writes logs to `~/.xtc/logs/lsp/server-*/server.log`.

## Step 3: Connect to Your Editor

The LSP server communicates over **stdio** using the standard JSON-RPC protocol.
Any editor with LSP support can use it by launching:

```bash
java -jar /absolute/path/to/lsp-server-<version>-all.jar
```

Replace the jar path with the actual absolute path on your system.

---

### Neovim (built-in LSP, no plugins needed)

Neovim has native LSP support since v0.5. Add the following to
`~/.config/nvim/init.lua`:

```lua
-- Register .x files as the 'xtc' filetype
vim.filetype.add({
  extension = {
    x = 'xtc',
  },
})

-- Start the Ecstasy language server when opening .x files
vim.api.nvim_create_autocmd('FileType', {
  pattern = 'xtc',
  callback = function()
    vim.lsp.start({
      name = 'xtc-lsp',
      cmd = {
        'java',
        '-jar',
        -- UPDATE THIS PATH to match your build output:
        '/absolute/path/to/lang/lsp-server/build/libs/lsp-server-<version>-all.jar',
      },
      root_dir = vim.fs.dirname(
        vim.fs.find({ '.git', 'build.gradle.kts' }, { upward = true })[1]
      ),
    })
  end,
})
```

Then open any `.x` file in Neovim. The LSP server will start automatically.

**Verify it's running:** Use `:LspInfo` to confirm the server is attached, or
`:lua vim.print(vim.lsp.get_clients())` to see client details.

---

### Emacs with eglot (built into Emacs 29+)

Add the following to your Emacs configuration (`~/.emacs.d/init.el` or
`~/.emacs`):

```elisp
;; Associate .x files with a major mode
(add-to-list 'auto-mode-alist '("\\.x\\'" . prog-mode))

;; Register the Ecstasy language server with eglot
(with-eval-after-load 'eglot
  (add-to-list 'eglot-server-programs
               '(prog-mode . ("java"
                               "-jar"
                               ;; UPDATE THIS PATH to match your build output:
                               "/absolute/path/to/lang/lsp-server/build/libs/lsp-server-<version>-all.jar"))))
```

Then open a `.x` file and run `M-x eglot` to start the language server.

**With lsp-mode** (alternative to eglot):

```elisp
(require 'lsp-mode)

(add-to-list 'auto-mode-alist '("\\.x\\'" . prog-mode))

(lsp-register-client
 (make-lsp-client
  :new-connection (lsp-stdio-connection
                   '("java"
                     "-jar"
                     ;; UPDATE THIS PATH:
                     "/absolute/path/to/lang/lsp-server/build/libs/lsp-server-<version>-all.jar"))
  :major-modes '(prog-mode)
  :server-id 'xtc-lsp))

(add-hook 'prog-mode-hook #'lsp)
```

---

### VS Code (extension already exists in-tree)

The repository includes a VS Code extension. The quickest way to test:

```bash
./gradlew :lang:vscode-extension:runCode
```

This launches a VS Code instance with the Ecstasy extension pre-installed.

To build and install the extension manually:

```bash
./gradlew :lang:vscode-extension:build
```

Then install the `.vsix` from `lang/vscode-extension/build/distributions/`.

---

### Sublime Text with LSP package

1. Install the [LSP](https://packagecontrol.io/packages/LSP) package via Package Control.
2. Open **Preferences > Package Settings > LSP > Settings** and add:

```json
{
  "clients": {
    "xtc-lsp": {
      "enabled": true,
      "command": [
        "java",
        "-jar",
        "/absolute/path/to/lang/lsp-server/build/libs/lsp-server-<version>-all.jar"
      ],
      "selector": "source.x"
    }
  }
}
```

3. Open a `.x` file. The server should start automatically.

---

## Headless Testing with Neovim

You can verify the LSP server works end-to-end without opening a GUI by running
Neovim in headless mode. These commands exercise the actual LSP protocol and
confirm the server responds correctly.

All examples use `Boolean.x` from the standard library. Adjust the path for
your own `.x` files.

### Verify the server attaches

Confirms the LSP client connects and the filetype is detected:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua print('filetype=' .. vim.bo.filetype)" \
  -c "lua print('clients=' .. #vim.lsp.get_clients())" \
  -c "qa" 2>&1
```

Expected output:

```
filetype=xtc
clients=1
```

### Check server capabilities

Queries the capabilities the server advertised during initialization:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua local c = vim.lsp.get_clients()[1].server_capabilities; \
       print('hover=' .. tostring(c.hoverProvider)); \
       print('completion=' .. tostring(c.completionProvider ~= nil)); \
       print('definition=' .. tostring(c.definitionProvider)); \
       print('documentSymbol=' .. tostring(c.documentSymbolProvider)); \
       print('references=' .. tostring(c.referencesProvider)); \
       print('rename=' .. tostring(c.renameProvider ~= nil)); \
       print('foldingRange=' .. tostring(c.foldingRangeProvider)); \
       print('documentHighlight=' .. tostring(c.documentHighlightProvider)); \
       print('selectionRange=' .. tostring(c.selectionRangeProvider)); \
       print('documentLink=' .. tostring(c.documentLinkProvider ~= nil)); \
       print('signatureHelp=' .. tostring(c.signatureHelpProvider ~= nil)); \
       print('codeAction=' .. tostring(c.codeActionProvider)); \
       print('formatting=' .. tostring(c.documentFormattingProvider)); \
       print('rangeFormatting=' .. tostring(c.documentRangeFormattingProvider)); \
       print('inlayHint=' .. tostring(c.inlayHintProvider))" \
  -c "qa" 2>&1
```

Expected output:

```
hover=true
completion=true
definition=true
documentSymbol=true
references=true
rename=true
foldingRange=true
documentHighlight=true
selectionRange=true
documentLink=true
signatureHelp=true
codeAction=true
formatting=true
rangeFormatting=true
inlayHint=true
```

### Request document symbols

Sends `textDocument/documentSymbol` and prints the symbols found:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua local params = { textDocument = vim.lsp.util.make_text_document_params() }; \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/documentSymbol', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           print('Document symbols: ' .. #res.result); \
           for i, sym in ipairs(res.result) do \
             if i <= 10 then \
               print('  ' .. sym.name .. ' [' .. (vim.lsp.protocol.SymbolKind[sym.kind] or sym.kind) .. ']') \
             end \
           end \
         end \
       end" \
  -c "qa" 2>&1
```

Expected output (first 10 of 31 symbols):

```
Document symbols: 31
  Boolean [Enum]
  and [Method]
  or [Method]
  xor [Method]
  not [Method]
  toBit [Method]
  toByte [Method]
  and [Method]
  or [Method]
  xor [Method]
```

### Request hover information

Sends `textDocument/hover` for line 1, column 0 (the `enum Boolean` declaration):

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua vim.api.nvim_win_set_cursor(0, {1, 0}); \
       local params = vim.lsp.util.make_position_params(); \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/hover', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result and res.result.contents then \
           local c = res.result.contents; \
           print('Hover: ' .. (type(c) == 'table' and c.value or tostring(c))) \
         end \
       end" \
  -c "qa" 2>&1
```

Expected output:

```
Hover: ```xtc
enum Boolean
```​
```

### Request folding ranges

Sends `textDocument/foldingRange` and prints the ranges found:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua local params = { textDocument = vim.lsp.util.make_text_document_params() }; \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/foldingRange', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           print('Folding ranges: ' .. #res.result); \
           for i, r in ipairs(res.result) do \
             if i <= 5 then \
               print('  lines ' .. r.startLine .. '-' .. r.endLine .. \
                     (r.kind and (' [' .. r.kind .. ']') or '')) \
             end \
           end \
         end \
       end" \
  -c "qa" 2>&1
```

### Request document highlights

Sends `textDocument/documentHighlight` at a symbol position:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua vim.api.nvim_win_set_cursor(0, {1, 5}); \
       local params = vim.lsp.util.make_position_params(); \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/documentHighlight', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           print('Highlights: ' .. #res.result) \
         end \
       end" \
  -c "qa" 2>&1
```

### Request prepare rename

Sends `textDocument/prepareRename` to verify identifier detection:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua vim.api.nvim_win_set_cursor(0, {1, 5}); \
       local params = vim.lsp.util.make_position_params(); \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/prepareRename', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           local r = res.result; \
           print('PrepareRename: ' .. (r.placeholder or vim.inspect(r))) \
         end \
       end" \
  -c "qa" 2>&1
```

### Request document links

Sends `textDocument/documentLink` on a file with imports:

```bash
nvim --headless \
  -c "edit manualTests/src/main/x/TestSimple.x" \
  -c "sleep 5" \
  -c "lua local params = { textDocument = vim.lsp.util.make_text_document_params() }; \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/documentLink', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           print('Document links: ' .. #res.result); \
           for i, l in ipairs(res.result) do \
             if i <= 5 then \
               print('  ' .. (l.tooltip or '(no tooltip)')) \
             end \
           end \
         end \
       end" \
  -c "qa" 2>&1
```

### Request formatting

Sends `textDocument/formatting` and checks for edits:

```bash
nvim --headless \
  -c "edit lib_ecstasy/src/main/x/ecstasy/Boolean.x" \
  -c "sleep 5" \
  -c "lua local params = { \
         textDocument = vim.lsp.util.make_text_document_params(), \
         options = { tabSize = 4, insertSpaces = true } \
       }; \
       local results = vim.lsp.buf_request_sync(0, 'textDocument/formatting', params, 5000); \
       for _, res in pairs(results or {}) do \
         if res.result then \
           print('Formatting edits: ' .. #res.result) \
         end \
       end" \
  -c "qa" 2>&1
```

### Check the log file after tests

After running any of the above, verify the server logged the requests:

```bash
tail -20 ~/.xtc/logs/lsp/server-*/server.log
```

You should see entries like:

```
XtcLanguageServerLauncherKt - Ecstasy Language Server v0.4.4-SNAPSHOT
XtcLanguageServerLauncherKt - backend: Ecstasy Compiler
XtcTextDocumentService - textDocument/didOpen: file:///.../Boolean.x version=0
```

---

## Troubleshooting

### Check the log file

The LSP server writes detailed logs to:

```
~/.xtc/logs/lsp/server-*/server.log
```

Tail the log while testing to see server activity in real time:

```bash
tail -f ~/.xtc/logs/lsp/server-*/server.log
```

### "UnsatisfiedLinkError" or tree-sitter failures

This means the tree-sitter native library could not be loaded, for a server that uses the
Tree-sitter adapter (`-Plsp.adapter=treesitter` or `-Dxtc.lsp.adapter=treesitter`). The server then
falls back to the mock adapter and logs why. Either:

- Make sure you're running Java 25+ (`java -version`)
- Or build the native library: `./gradlew :lang:tree-sitter:buildAllNativeLibrariesOnDemand`
- Or use the default compiler adapter, which needs no native library

### Server starts but editor shows no features

- Confirm the editor is sending `initialize` and receiving a response (check
  the log file).
- Make sure the file extension is `.x` and mapped to the correct filetype/mode.
- In Neovim, check `:LspLog` for errors.
- In Emacs eglot, check `*EGLOT (...) events*` buffer.

### Wrong Java version on PATH

If your default `java` is older than 25, point to the correct binary explicitly:

```bash
/path/to/java-25/bin/java -jar lsp-server-<version>-all.jar
```

Update the editor configuration to use the full path to the Java 25+ binary
instead of just `java`.
