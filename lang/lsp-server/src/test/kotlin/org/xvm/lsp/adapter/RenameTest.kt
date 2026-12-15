package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.xvm.lsp.adapter.treesitter.TreeSitterAdapter

/**
 * Rename tests for [TreeSitterAdapter].
 *
 * Exercises prepare-rename and rename-all-occurrences via AST-based identifier matching.
 *
 * All tests are skipped (not failed) when the tree-sitter native library is unavailable.
 */
@DisplayName("TreeSitterAdapter - Rename")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenameTest : TreeSitterTestBase() {
    // ========================================================================
    // rename()
    // ========================================================================

    @Nested
    @DisplayName("rename()")
    inner class RenameTests {
        /**
         * `prepareRename` finds the identifier AST node at the cursor and returns its text as the
         * placeholder. Cursor on "Person" should yield exactly that.
         */
        @Test
        @DisplayName("should prepare rename for identifier")
        fun shouldPrepareRename() {
            val uri = freshUri()
            val source =
                """
                module myapp {
                    class Person {
                    }
                }
                """.trimIndent()

            ts.compile(uri, source)
            val result = ts.prepareRename(uri, 1, 10)

            assertThat(result).isNotNull
            assertThat(result!!.placeholder).isEqualTo("Person")
        }

        /**
         * Renaming "Person" to "Human" should produce edits for every identifier node with text
         * "Person" in the file -- at least the declaration and usage sites.
         */
        @Test
        @DisplayName("should rename all occurrences")
        fun shouldRenameAllOccurrences() {
            val uri = freshUri()
            val source =
                """
                module myapp {
                    class Person {
                        Person create() {
                            return new Person();
                        }
                    }
                }
                """.trimIndent()

            ts.compile(uri, source)
            val edit = ts.rename(uri, 1, 10, "Human")

            assertThat(edit).isNotNull
            val edits = edit!!.changes[uri]
            assertThat(edits).isNotNull
            assertThat(edits!!).hasSizeGreaterThanOrEqualTo(2)
            assertThat(edits).allMatch { it.newText == "Human" }
        }

        /** Past-EOF has no identifier to rename, so prepareRename must return null. */
        @Test
        @DisplayName("should return null for unknown position")
        fun shouldReturnNullForUnknownPosition() {
            val uri = freshUri()
            ts.compile(uri, "module myapp {}")

            assertThat(ts.prepareRename(uri, 100, 0)).isNull()
        }

        /**
         * Issue #459: renaming a local variable renamed ALL same-named variables and properties in
         * the file. Rename must be scope-aware: only occurrences that resolve to the same
         * declaration as the cursor's identifier get edited. Here `count` exists as a module
         * property, as a local in run(), and as a local in other() -- renaming the local in run()
         * must leave the property and other()'s local untouched.
         */
        @Test
        @DisplayName("should rename only the scoped local variable")
        fun shouldRenameOnlyScopedLocalVariable() {
            val uri = freshUri()
            val source =
                """
                module myapp {
                    Int count = 0;
                    void run() {
                        Int count = 1;
                        count = count + 1;
                    }
                    void other() {
                        Int count = 2;
                        count = 3;
                    }
                }
                """.trimIndent()

            ts.compile(uri, source)
            // cursor on `count` usage inside run() -- line 4, col 8
            val edit = ts.rename(uri, 4, 8, "total")

            assertThat(edit).isNotNull
            val edits = edit!!.changes[uri]
            assertThat(edits).isNotNull
            // declaration on line 3 + two usages on line 4; NOT the module property
            // (line 1) and NOT other()'s local (lines 7-8)
            assertThat(edits!!).hasSize(3)
            assertThat(edits.map { it.range.start.line }).containsExactlyInAnyOrder(3, 4, 4)
        }

        /**
         * Renaming an outer variable must not touch an inner declaration that shadows it (nor the
         * shadowed uses, which resolve to the inner one).
         */
        @Test
        @DisplayName("should not rename a shadowing inner declaration")
        fun shouldNotRenameShadowingInnerDeclaration() {
            val uri = freshUri()
            val source =
                """
                module myapp {
                    void run() {
                        Int value = 1;
                        value = 2;
                        if (value > 0) {
                            Int value = 10;
                            value = 20;
                        }
                    }
                }
                """.trimIndent()

            ts.compile(uri, source)
            // cursor on the outer `value` declaration -- line 2, col 12
            val edit = ts.rename(uri, 2, 12, "amount")

            assertThat(edit).isNotNull
            val edits = edit!!.changes[uri]
            assertThat(edits).isNotNull
            // outer declaration (line 2), outer use (line 3), condition use (line 4);
            // NOT the inner shadowing declaration (line 5) or its use (line 6)
            assertThat(edits!!.map { it.range.start.line }).containsExactlyInAnyOrder(2, 3, 4)
        }

        /**
         * Issue #459: with the whole identifier selected, the caret sits at the exclusive end of
         * the word. prepareRename must still find the identifier.
         */
        @Test
        @DisplayName("should prepare rename when caret is at the end of the word")
        fun shouldPrepareRenameAtWordEnd() {
            val uri = freshUri()
            val source =
                """
                module myapp {
                    class Person {
                    }
                }
                """.trimIndent()

            ts.compile(uri, source)
            // `Person` spans cols 10..16 on line 1; col 16 is the exclusive end
            val result = ts.prepareRename(uri, 1, 16)

            assertThat(result).isNotNull
            assertThat(result!!.placeholder).isEqualTo("Person")
        }
    }

    // ========================================================================
    // locals that the grammar binds without a `name` field (#580)
    // ========================================================================

    /**
     * #580: renaming the local `hasher` that HashMap.x's first constructor declares in an
     * `assert ... :=` renamed the second constructor's local and the third one's parameter too,
     * as the rename found no declaration in scope and fell back to every identifier of that name.
     */
    @Test
    fun `a local declared in an assert renames only in its own constructor`() {
        val uri = freshUri()
        val source =
            """
            class HashMap<Key extends Hashable, Value>
                    extends HasherMap<Key, Value> {
                construct(Int initCapacity = 0) {
                    assert Hasher<Key> hasher := Key.hashed();
                    construct HashMap(hasher, initCapacity);
                }

                construct(Map<Key, Value> that) {
                    assert Hasher<Key> hasher := Key.hashed();
                    construct HasherMap(hasher, that);
                }

                construct(Hasher<Key> hasher, Int initCapacity = 0) {
                    super(hasher, initCapacity);
                }
            }
            """.trimIndent()

        ts.compile(uri, source)
        val declaration = ts.rename(uri, 3, 27, "hasher2")
        val use = ts.rename(uri, 4, 26, "hasher2")

        assertThat(declaration?.changes?.get(uri)?.map { it.range.start.line }).containsExactlyInAnyOrder(3, 4)
        assertThat(use?.changes?.get(uri)?.map { it.range.start.line }).containsExactlyInAnyOrder(3, 4)
    }

    /**
     * Each form that binds a local without a `name` field renames that local alone, from its
     * declaration and from its last use: not the module's property of the same name, nor the
     * method parameter, nor the local that the method declares after it.
     */
    @ParameterizedTest(name = "{displayName} [{index}] {0}")
    @MethodSource("bindingForms")
    fun `a local bound without a name field renames only within its scope`(
        form: String,
        statement: String,
    ) {
        val uri = freshUri()
        val source = MODULE.replace("STATEMENT", statement.replace("\n", "\n            "))
        val occurrences =
            source
                .lines()
                .withIndex()
                .flatMap { (line, text) -> Regex("""\bx\b""").findAll(text).map { line to it.range.first } }
                .filter { (line, _) -> line in 7..<source.lines().indexOfFirst { "Int x = 5;" in it } }

        ts.compile(uri, source)
        for ((line, column) in listOf(occurrences.first(), occurrences.last())) {
            val edits = ts.rename(uri, line, column, "renamed")?.changes?.get(uri)
            assertThat(edits?.map { it.range.start.line to it.range.start.column })
                .describedAs("$form, renamed at ${line + 1}:${column + 1}")
                .containsExactlyInAnyOrderElementsOf(occurrences)
        }
    }

    /**
     * A `for (x : ...)` without a type assigns a variable that already exists, as SkiplistMap.x's
     * `for (level : 0 ..< fromHeight)` assigns its `Int level`: renaming it renames that variable,
     * in the loop and after it.
     */
    @Test
    fun `an untyped for each variable renames the variable it assigns`() {
        val uri = freshUri()
        val source =
            """
            module m {
                void run(Int level) {
                    for (level : 0 ..< 2) {
                        foo(level);
                    }
                    foo(level);
                }
            }
            """.trimIndent()

        ts.compile(uri, source)
        val declaration = ts.rename(uri, 1, 17, "depth")
        val loop = ts.rename(uri, 2, 13, "depth")

        assertThat(declaration?.changes?.get(uri)?.map { it.range.start.line }).containsExactlyInAnyOrder(1, 2, 3, 5)
        assertThat(loop?.changes?.get(uri)?.map { it.range.start.line }).containsExactlyInAnyOrder(1, 2, 3, 5)
    }

    /** Completion walks the same scopes: a local that an `if` binds is offered inside it. */
    @Test
    fun `completion offers the local that an if binds`() {
        val uri = freshUri()
        val source =
            """
            module myapp {
                conditional String name() = (True, "x");
                void run() {
                    if (String greeting := name()) {
                        gr
                    }
                }
            }
            """.trimIndent()

        ts.compile(uri, source)

        assertThat(ts.getCompletions(uri, 4, 14)).anyMatch { it.label == "greeting" }
    }

    @Suppress("unused") // the source of the parameterized test above
    fun bindingForms() =
        listOf(
            arrayOf("assert", "assert Int x := bar();\nfoo(x);"),
            arrayOf("assert, then a condition on it", "assert Int x := bar(), x > 0;"),
            arrayOf("assert with a tuple", "assert (Int x, Int w) := baz();\nfoo(x);"),
            arrayOf("if", "if (Int x := bar()) {\n    foo(x);\n}"),
            arrayOf("if with val", "if (val x := bar()) {\n    foo(x);\n}"),
            arrayOf("while", "while (Int x := bar()) {\n    foo(x);\n}"),
            arrayOf("do while", "do {\n    foo(1);\n} while (Int x := bar(), x > 0);"),
            arrayOf("for each", "for (Int x : [1, 2]) {\n    foo(x);\n}"),
            arrayOf("for each over tuples", "for ((Int x, Int w) : pairs) {\n    foo(x);\n}"),
            arrayOf("for loop", "for (Int x = 0; x < 2; x++) {\n    foo(x);\n}"),
            arrayOf("for loop over a tuple", "for ((Int x, Int w) = (0, 2); x < w; x++) {\n    foo(x);\n}"),
            arrayOf("try with a resource", "try (val x = bar()) {\n    foo(x);\n}"),
            arrayOf("using", "using (val x = bar()) {\n    foo(x);\n}"),
            arrayOf("switch", "switch (Int x = 1) {\ncase 1:\n    foo(x);\n    break;\n}"),
            arrayOf("catch", "try {\n    foo(1);\n} catch (Exception x) {\n    foo(x.text.size);\n}"),
            arrayOf("lambda", "function void(Int) f = x -> {\n    foo(x);\n};"),
            arrayOf("lambda with a typed parameter", "function void(Int) f = (Int x) -> {\n    foo(x);\n};"),
        )

    private companion object {
        /** A module whose property, method parameter and later local share the name of the local in STATEMENT. */
        val MODULE =
            """
            module m {
                Int x = 0;
                void foo(Int x) {}
                conditional Int bar() = True;
                conditional (Int, Int) baz() = (True, 1, 2);
                (Int, Int)[] pairs = [];
                void run() {
                    {
                        STATEMENT
                    }
                    Int x = 5;
                    foo(x);
                }
            }
            """.trimIndent()
    }
}
