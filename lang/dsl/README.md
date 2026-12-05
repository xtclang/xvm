# Ecstasy Language Tooling - Reflective Kotlin DSL for IDE Support

## The Core Concept

Define the language model once, and generate each editor's support files from it.

Instead of writing syntax highlighting and language configuration by hand for each editor, the language structure
is defined once in `XtcLanguage.kt`, and the editor-specific files are generated from it.

---

## Ground Truth: XtcLanguage.kt

`XtcLanguage.kt` is the single source of truth for the Ecstasy language.

Everything about the language is defined here:
- **All keywords** (reserved and context-sensitive) with semantic categories
- **All operators** with precedence and associativity
- **All built-in types** (Int, String, Boolean, Array, Map, etc.)
- **All punctuation** and delimiters
- **All AST concepts** and their structure (96 node types)
- **Token patterns** for lexical analysis

All generators read from this model. To modify the language:
1. Edit `XtcLanguage.kt`
2. Run `./gradlew :lang:dsl:generateEditorSupport`
3. The generated files are written to `lang/dsl/build/generated/`

---

## The Three-Layer Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                        XtcLanguage.kt                           │
│  "I am the Ecstasy language definition"                         │
│                                                                 │
│  val xtcLanguage = language("Ecstasy", ...) {                   │
│      keywords(KeywordCategory.CONTROL, "if", "else", ...)       │
│      operator("&&", precedence=4, LEFT, LOGICAL)                │
│      builtinTypes("Int", "String", ...)                         │
│      concept("IfStatement") { child("condition", "Expression") }│
│  }                                                              │
└─────────────────────────────────────────────────────────────────┘
                              │
                              │ builds
                              ▼
┌─────────────────────────────────────────────────────────────────┐
│                      LanguageModel.kt                           │
│  "I am the data model and DSL builders"                         │
│                                                                 │
│  - data class LanguageModel(keywords, operators, concepts, ...) │
│  - data class OperatorDefinition(symbol, precedence, assoc)     │
│  - class LanguageModelBuilder { fun keywords(), operator() }    │
│  - fun language(): LanguageModel                                │
└─────────────────────────────────────────────────────────────────┘
                              │
                              │ consumed by
                              ▼
┌─────────────────────────────────────────────────────────────────┐
│                         Generators                              │
│  "We read the model and generate editor files"                  │
│                                                                 │
│  VimGenerator(model).generate()         → xtc.vim               │
│  EmacsGenerator(model).generate()       → xtc-mode.el           │
│  TextMateGenerator(model).generate()    → xtc.tmLanguage.json   │
│  TreeSitterGenerator(model, v).generateGrammar() → grammar.js   │
└─────────────────────────────────────────────────────────────────┘
```

### Layer Responsibilities

| Layer             | File               | Role                                                             |
|-------------------|--------------------|------------------------------------------------------------------|
| **Language Spec** | `XtcLanguage.kt`   | Defines all keywords, operators, types, precedence using the DSL |
| **Data Model**    | `LanguageModel.kt` | Data classes + DSL builders that XtcLanguage.kt uses             |
| **Generators**    | `*Generator.kt`    | Transform LanguageModel → editor-specific files                  |

### Dependency Direction

```
LanguageModel.kt  ←─uses─  XtcLanguage.kt  ←─uses─  LanguageModelCli.kt  ─passes xtcLanguage─▶  Generators
   (schema)                (ground truth)           (the generate tasks' main)                  (consumers)
```

- **LanguageModel.kt** is language-agnostic - it defines `data class OperatorDefinition`, `fun language()`, etc.
- **XtcLanguage.kt** imports LanguageModel.kt and calls its DSL to create `val xtcLanguage: LanguageModel`
- **Generators** take a `LanguageModel`; `LanguageModelCli.kt`, which the Gradle `generate*` tasks run, passes them
  `xtcLanguage` and writes their output

LanguageModel.kt knows nothing about Ecstasy - it could be used to define any language. XtcLanguage.kt is where the actual
language knowledge lives.

### How Data Flows

```kotlin
// 1. XtcLanguage.kt uses the DSL to define the language
val xtcLanguage = language("Ecstasy", listOf("x", "xtc"), "source.xtc") {
    keywords(KeywordCategory.CONTROL, "if", "else", "for", "while")
    operator("+", precedence = 12, LEFT, ARITHMETIC)
    builtinTypes("Int", "String", "Boolean")
}

// 2. Generators query the model
val controlKeywords = model.keywordsByCategory(KeywordCategory.CONTROL)
val operators = model.operators.filter { it.precedence == 12 }

// 3. Generators produce output
VimGenerator(xtcLanguage).generate()  // → "syn keyword xtcControl if else for while"
```

---

## Files in This Directory

| File                                   | Purpose                                                      |
|----------------------------------------|--------------------------------------------------------------|
| `XtcLanguage.kt`                       | **The source of truth** - Complete language model definition |
| `model/LanguageModel.kt`               | Data classes and DSL builders for language model             |
| `generators/TextMateGenerator.kt`      | Generates TextMate grammar (VS Code, Sublime, etc.)          |
| `generators/TreeSitterGenerator.kt`    | Generates Tree-sitter grammar (Zed, Neovim, GitHub)          |
| `generators/VimGenerator.kt`           | Generates Vim syntax file                                    |
| `generators/EmacsGenerator.kt`         | Generates Emacs major mode                                   |
| `generators/SublimeSyntaxGenerator.kt` | Generates Sublime Text syntax                                |
| `generators/VSCodeConfigGenerator.kt`  | Generates VS Code language configuration                     |
| `scanner/ScannerSpec.kt`               | Tree-sitter external scanner token definitions               |
| `scanner/ScannerCGeneratorDsl.kt`      | DSL-based scanner.c generator                                |

### Pre-Generated Files

The generators write to `lang/dsl/build/generated/`, and `./gradlew :lang:updateGeneratedExamples` copies these
files to `lang/generated-examples/`:

| File                          | Format              | Used By                       |
|-------------------------------|---------------------|-------------------------------|
| `xtc.tmLanguage.json`         | TextMate Grammar    | VS Code, Cursor, Sublime Text |
| `highlights.scm`              | Tree-sitter Queries | Zed, Neovim, Helix, GitHub    |
| `grammar.js`                  | Tree-sitter Grammar | Tree-sitter parsers           |
| `xtc.vim`                     | Vim Syntax          | Vim, Neovim                   |
| `xtc-mode.el`                 | Emacs Lisp          | Emacs                         |
| `xtc.sublime-syntax`          | Sublime Syntax      | Sublime Text                  |
| `language-configuration.json` | VS Code Config      | VS Code, Cursor               |

---

## The Language Model (XtcLanguage.kt)

The language model captures everything about Ecstasy's syntax:

```code
val xtcLanguage = language(
    name = "Ecstasy",
    fileExtensions = listOf("x", "xtc"),
    scopeName = "source.xtc"
) {
    // Scopes - Map language elements to editor-specific styling
    scope("keyword") {
        textMate = "keyword.control.xtc"
        intellij = "KEYWORD"
        eclipse = "keyword"
        semanticToken = "keyword"
    }

    // Keywords
    keywords(
        "module", "package", "class", "interface", "mixin", "service",
        "const", "enum", "typedef", "if", "else", "for", "while", ...
    )

    // Operators with precedence
    operator("==", 8, Associativity.LEFT, OperatorCategory.COMPARISON)
    operator("+", 12, Associativity.LEFT, OperatorCategory.ARITHMETIC)

    // Token rules (regex patterns)
    token("IDENTIFIER", "[a-zA-Z_][a-zA-Z0-9_]*", "variable.other.xtc")
    token("STRING", "\"(?:[^\"\\\\]|\\\\.)*\"", "string.quoted.double.xtc")

    // AST concepts
    concept("ClassDeclaration") {
        extends("TypeDeclaration")
        property("isAbstract", "Boolean", default = "false")
        children("members", "ClassMember")
    }
}
```

---

## Usage

### Generating the editor files

```bash
./gradlew :lang:dsl:generateEditorSupport -PincludeBuildLang=true -PincludeBuildAttachLang=true
```
