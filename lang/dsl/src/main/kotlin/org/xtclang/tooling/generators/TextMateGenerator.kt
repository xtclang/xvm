package org.xtclang.tooling.generators

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.xtclang.tooling.model.KeywordCategory
import org.xtclang.tooling.model.LanguageModel
import org.xtclang.tooling.model.OperatorCategory

/**
 * Generates TextMate grammar files (.tmLanguage.json)
 *
 * TextMate grammars are supported by:
 * - VS Code (primary syntax highlighting)
 * - Zed
 * - Cursor
 * - Sublime Text
 * - Atom (legacy)
 * - TextMate
 * - Many other editors via plugins
 */
class TextMateGenerator(
    private val model: LanguageModel,
) {
    companion object {
        private val json = Json { prettyPrint = true }

        /**
         * A line that continues a multiline string: one that starts with `|` after whitespace, as the compiler's
         * lexer finds it, which also passes over blank lines.
         */
        private const val MULTILINE_CONTINUED = "^\\s*(?:\\||$)"
    }

    fun generate(): String {
        val grammar =
            buildJsonObject {
                put("name", model.name)
                put("scopeName", model.scopeName)
                putJsonArray("fileTypes") {
                    model.fileExtensions.forEach { addString(it) }
                }

                putJsonObject("repository") {
                    // Comments
                    putJsonObject("comments") {
                        putJsonArray("patterns") {
                            // Doc comments
                            addJsonObject {
                                put("name", "comment.block.documentation.xtc")
                                put("begin", "/\\*\\*")
                                put("end", "\\*/")
                                putJsonArray("patterns") {
                                    addJsonObject {
                                        put("name", "keyword.other.documentation.xtc")
                                        put("match", "@[a-zA-Z]+")
                                    }
                                }
                            }
                            // Block comments
                            addJsonObject {
                                put("name", "comment.block.xtc")
                                put("begin", "/\\*")
                                put("end", "\\*/")
                            }
                            // Line comments
                            addJsonObject {
                                put("name", "comment.line.double-slash.xtc")
                                put("match", "//.*$")
                            }
                        }
                    }

                    // Keywords - must be array of patterns
                    putJsonObject("keywords") {
                        putJsonArray("patterns") {
                            // Control flow keywords
                            addJsonObject {
                                put("name", "keyword.control.xtc")
                                put("match", "\\b(${controlFlowKeywords().joinToString("|")})\\b")
                            }
                            // Declaration keywords
                            addJsonObject {
                                put("name", "keyword.declaration.xtc")
                                put("match", "\\b(${declarationKeywords().joinToString("|")})\\b")
                            }
                            // Modifier keywords
                            addJsonObject {
                                put("name", "storage.modifier.xtc")
                                put("match", "\\b(${modifierKeywords().joinToString("|")})\\b")
                            }
                        }
                    }

                    // Strings
                    putJsonObject("strings") {
                        putJsonArray("patterns") {
                            // Template strings
                            addJsonObject {
                                put("name", "string.interpolated.xtc")
                                put("begin", "\\$\"")
                                put("end", "\"")
                                putJsonArray("patterns") {
                                    addJsonObject {
                                        put("name", "constant.character.escape.xtc")
                                        put("match", "\\\\.")
                                    }
                                    addJsonObject {
                                        put("name", "variable.other.interpolated.xtc")
                                        put("begin", "\\{")
                                        put("end", "\\}")
                                        putJsonArray("patterns") {
                                            addJsonObject { put("include", "#expression") }
                                        }
                                    }
                                }
                            }
                            // Multiline template strings: from $| to the end of the line, and on each next line
                            // that continues them with |; a quote in them is text, and \" is an escape
                            addJsonObject {
                                put("name", "string.interpolated.xtc")
                                put("begin", "\\$\\|")
                                put("while", MULTILINE_CONTINUED)
                                putJsonArray("patterns") {
                                    addJsonObject {
                                        put("name", "constant.character.escape.xtc")
                                        put("match", "\\\\.")
                                    }
                                    addJsonObject {
                                        put("name", "variable.other.interpolated.xtc")
                                        put("begin", "\\{")
                                        put("end", "\\}")
                                        putJsonArray("patterns") {
                                            addJsonObject { put("include", "#expression") }
                                        }
                                    }
                                }
                            }
                            // Multiline strings: from \| on the same lines, with neither escapes nor expressions
                            addJsonObject {
                                put("name", "string.unquoted.xtc")
                                put("begin", "\\\\\\|")
                                put("while", MULTILINE_CONTINUED)
                            }
                            // Regular strings
                            addJsonObject {
                                put("name", "string.quoted.double.xtc")
                                put("begin", "\"")
                                put("end", "\"")
                                putJsonArray("patterns") {
                                    addJsonObject {
                                        put("name", "constant.character.escape.xtc")
                                        put("match", "\\\\.")
                                    }
                                }
                            }
                            // Character literals
                            addJsonObject {
                                put("name", "string.quoted.single.xtc")
                                put("begin", "'")
                                put("end", "'")
                                putJsonArray("patterns") {
                                    addJsonObject {
                                        put("name", "constant.character.escape.xtc")
                                        put("match", "\\\\.")
                                    }
                                }
                            }
                        }
                    }

                    // Numbers
                    putJsonObject("numbers") {
                        putJsonArray("patterns") {
                            // Hex
                            addJsonObject {
                                put("name", "constant.numeric.hex.xtc")
                                put("match", "\\b0[xX][0-9a-fA-F][0-9a-fA-F_]*\\b")
                            }
                            // Binary
                            addJsonObject {
                                put("name", "constant.numeric.binary.xtc")
                                put("match", "\\b0[bB][01][01_]*\\b")
                            }
                            // Float
                            addJsonObject {
                                put("name", "constant.numeric.float.xtc")
                                put("match", "\\b[0-9][0-9_]*\\.[0-9][0-9_]*([eE][+-]?[0-9]+)?\\b")
                            }
                            // Integer
                            addJsonObject {
                                put("name", "constant.numeric.integer.xtc")
                                put("match", "\\b[0-9][0-9_]*\\b")
                            }
                        }
                    }

                    // Types
                    putJsonObject("types") {
                        putJsonArray("patterns") {
                            // Built-in types
                            addJsonObject {
                                put("name", "support.type.builtin.xtc")
                                put("match", "\\b(${builtinTypes().joinToString("|")})\\b")
                            }
                            // Type names (PascalCase)
                            addJsonObject {
                                put("name", "entity.name.type.xtc")
                                put("match", "\\b[A-Z][a-zA-Z0-9_]*\\b")
                            }
                        }
                    }

                    // Annotations
                    putJsonObject("annotations") {
                        put("name", "storage.type.annotation.xtc")
                        put("match", "@[a-zA-Z_][a-zA-Z0-9_]*")
                    }

                    // Constants - from model
                    putJsonObject("constants") {
                        putJsonArray("patterns") {
                            // Boolean constants from model
                            val booleans = model.booleanLiterals
                            if (booleans.isNotEmpty()) {
                                addJsonObject {
                                    put("name", "constant.language.boolean.xtc")
                                    put("match", "\\b(${booleans.joinToString("|")})\\b")
                                }
                            }
                            // Null constant from model
                            val nullLit = model.nullLiteral
                            if (nullLit != null) {
                                addJsonObject {
                                    put("name", "constant.language.null.xtc")
                                    put("match", "\\b$nullLit\\b")
                                }
                            }
                        }
                    }

                    // Operators - generated from model
                    putJsonObject("operators") {
                        putJsonArray("patterns") {
                            // each category's operators from the model, longest first, as one pattern named for the category
                            listOf(
                                OperatorCategory.ASSIGNMENT to "assignment",
                                OperatorCategory.COMPARISON to "comparison",
                                OperatorCategory.LOGICAL to "logical",
                                OperatorCategory.BITWISE to "bitwise",
                                OperatorCategory.ARITHMETIC to "arithmetic",
                                OperatorCategory.MEMBER_ACCESS to "access",
                                OperatorCategory.OTHER to "other",
                            ).forEach { (category, scope) ->
                                val ops = operatorsByCategory(category)
                                if (ops.isNotEmpty()) {
                                    addJsonObject {
                                        put("name", "keyword.operator.$scope.xtc")
                                        put("match", ops.sortedByDescending { it.length }.joinToString("|"))
                                    }
                                }
                            }
                        }
                    }

                    // Function calls
                    putJsonObject("function-call") {
                        put("name", "meta.function-call.xtc")
                        put("match", "\\b([a-z_][a-zA-Z0-9_]*)\\s*(?=\\()")
                        putJsonObject("captures") {
                            putJsonObject("1") {
                                put("name", "entity.name.function.xtc")
                            }
                        }
                    }

                    // Class declarations
                    putJsonObject("class-declaration") {
                        put("name", "meta.class.xtc")
                        put(
                            "begin",
                            "\\b(class|interface|mixin|service|const|enum)\\s+([A-Z][a-zA-Z0-9_]*)",
                        )
                        put("end", "(?=\\{|$)")
                        putJsonObject("beginCaptures") {
                            putJsonObject("1") {
                                put("name", "keyword.declaration.xtc")
                            }
                            putJsonObject("2") {
                                put("name", "entity.name.type.class.xtc")
                            }
                        }
                        putJsonArray("patterns") {
                            addJsonObject { put("include", "#type-parameters") }
                            addJsonObject { put("include", "#inheritance") }
                        }
                    }

                    // Module declaration
                    putJsonObject("module-declaration") {
                        put("name", "meta.module.xtc")
                        put("match", "\\b(module)\\s+([a-zA-Z_][a-zA-Z0-9_.]*)")
                        putJsonObject("captures") {
                            putJsonObject("1") {
                                put("name", "keyword.declaration.module.xtc")
                            }
                            putJsonObject("2") {
                                put("name", "entity.name.type.module.xtc")
                            }
                        }
                    }

                    // Property declaration
                    putJsonObject("property-declaration") {
                        put("name", "meta.property.xtc")
                        put(
                            "match",
                            "\\b([A-Z][a-zA-Z0-9_<>?,\\s]*)\\s+([a-z_][a-zA-Z0-9_]*)\\s*(?=[=;])",
                        )
                        putJsonObject("captures") {
                            putJsonObject("1") {
                                put("name", "support.type.property.xtc")
                            }
                            putJsonObject("2") {
                                put("name", "variable.other.member.xtc")
                            }
                        }
                    }

                    // Parameters
                    putJsonObject("parameter-declaration") {
                        put("name", "meta.parameter.xtc")
                        put("match", "\\b([A-Z][a-zA-Z0-9_<>?,\\s]*)\\s+([a-z_][a-zA-Z0-9_]*)\\b")
                        putJsonObject("captures") {
                            putJsonObject("1") {
                                put("name", "support.type.parameter.xtc")
                            }
                            putJsonObject("2") {
                                put("name", "variable.parameter.xtc")
                            }
                        }
                    }

                    putJsonObject("parameters") {
                        put("name", "meta.parameters.xtc")
                        put("begin", "\\(")
                        put("end", "\\)")
                        putJsonObject("beginCaptures") {
                            putJsonObject("0") {
                                put("name", "punctuation.section.parens.begin.xtc")
                            }
                        }
                        putJsonObject("endCaptures") {
                            putJsonObject("0") {
                                put("name", "punctuation.section.parens.end.xtc")
                            }
                        }
                        putJsonArray("patterns") {
                            addJsonObject { put("include", "#parameter-declaration") }
                            addJsonObject { put("include", "#types") }
                            addJsonObject { put("include", "#constants") }
                            addJsonObject { put("include", "#operators") }
                            addJsonObject { put("include", "#strings") }
                            addJsonObject { put("include", "#numbers") }
                        }
                    }

                    // Method declaration
                    putJsonObject("method-declaration") {
                        put("name", "meta.method.xtc")
                        put(
                            "begin",
                            "\\b((?:(?:public|private|protected|static|abstract|final|native|lazy|atomic|inject|delegate|override)\\s+)*)" +
                                "(<[^>]+>\\s+)?" +
                                "([A-Z][a-zA-Z0-9_<>?,\\s]*)\\s+" +
                                "([a-z_][a-zA-Z0-9_]*)\\s*(?=\\()",
                        )
                        // An expression body starts at =; leaving it in the header can strand
                        // a template closing quote and miscolor following declarations.
                        put("end", "(?=\\{|;|=)")
                        putJsonObject("beginCaptures") {
                            putJsonObject("1") {
                                put("name", "storage.modifier.xtc")
                            }
                            putJsonObject("2") {
                                put("name", "entity.name.type.type-parameter.xtc")
                            }
                            putJsonObject("3") {
                                put("name", "storage.type.return.xtc")
                            }
                            putJsonObject("4") {
                                put("name", "entity.name.function.xtc")
                            }
                        }
                        putJsonArray("patterns") {
                            addJsonObject { put("include", "#parameters") }
                        }
                    }

                    // Brackets of the code, each a token of its own: IntelliJ's TextMate support takes a token for a
                    // bracket by its first or last character, and can match a brace only where one is its own token
                    putJsonObject("punctuation") {
                        putJsonArray("patterns") {
                            listOf("block" to "{}", "parens" to "()", "brackets" to "[]").forEach { (kind, pair) ->
                                addJsonObject {
                                    put("name", "punctuation.section.$kind.begin.xtc")
                                    put("match", escapeRegex(pair.take(1)))
                                }
                                addJsonObject {
                                    put("name", "punctuation.section.$kind.end.xtc")
                                    put("match", escapeRegex(pair.takeLast(1)))
                                }
                            }
                        }
                    }

                    // Expression (placeholder for complex expressions)
                    putJsonObject("expression") {
                        putJsonArray("patterns") {
                            includeAll("strings", "numbers", "constants", "operators", "function-call")
                        }
                    }
                }

                // Main patterns
                putJsonArray("patterns") {
                    includeAll(
                        "comments",
                        "annotations",
                        "module-declaration",
                        "class-declaration",
                        "property-declaration",
                        "method-declaration",
                        "keywords",
                        "types",
                        "strings",
                        "numbers",
                        "constants",
                        "operators",
                        "function-call",
                        "punctuation",
                    )
                }
            }

        return json.encodeToString(JsonObject.serializer(), grammar)
    }

    private fun controlFlowKeywords(): List<String> {
        val control = model.keywordsByCategory(KeywordCategory.CONTROL)
        val exception =
            model.keywordsByCategory(KeywordCategory.EXCEPTION).filter { !it.contains(":") }
        return control + exception
    }

    private fun declarationKeywords() = model.keywordsByCategory(KeywordCategory.DECLARATION)

    private fun modifierKeywords(): List<String> {
        val modifiers = model.keywordsByCategory(KeywordCategory.MODIFIER)
        val typeRelations = model.keywordsByCategory(KeywordCategory.TYPE_RELATION)
        return modifiers + typeRelations
    }

    private fun builtinTypes() = model.builtinTypes

    private fun operatorsByCategory(category: OperatorCategory) =
        model.operators.filter { it.category == category }.map { escapeRegex(it.symbol) }
}
