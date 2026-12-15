package org.xvm.lsp.treesitter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.xvm.lsp.TreeSitter

/**
 * A lambda parses as one `lambda_expression` that spans the whole lambda, whatever its body (#978). The grammar used to
 * end an expression body at its first operand, so `x -> foo(x)` parsed as `(x -> foo)(x)` and `(a, b) -> a + b` as no
 * lambda at all. Its parameters are the `parameters` field: an identifier, a wildcard, or a `parameters` node whose
 * `parameter`s name them, typed or not.
 */
@TreeSitter
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class XtcLambdaParseTest {
    private var parser: XtcParser? = null

    @BeforeAll
    fun setUpParser() {
        parser = runCatching { XtcParser() }.getOrNull()
    }

    @BeforeEach
    fun assumeAvailable() {
        Assumptions.assumeTrue(parser != null, "Tree-sitter native library not available")
    }

    @AfterAll
    fun tearDown() {
        parser?.close()
    }

    @ParameterizedTest(name = "{displayName} [{index}] {0}")
    @MethodSource("lambdas")
    fun `a lambda spans its whole body`(
        lambda: String,
        parameters: List<String>,
    ) {
        val parsed = lambdasIn("val f = $lambda;")

        assertThat(parsed.map { it.text }).first().isEqualTo(lambda)
        assertThat(parsed.first().parameters).isEqualTo(parameters)
    }

    @Test
    fun `a lambda argument ends at its call's comma or closing parenthesis`() {
        val parsed = lambdasIn("val n = list.map(s -> s.size).filter(n -> n > 0).reduce(0, (a, b) -> a + b);")

        assertThat(parsed.map { it.text }).containsExactly("s -> s.size", "n -> n > 0", "(a, b) -> a + b")
    }

    @Test
    fun `a lambda that returns a lambda nests it in its body`() {
        val parsed = lambdasIn("val f = x -> y -> x + y;")

        assertThat(parsed.map { it.text }).containsExactly("x -> y -> x + y", "y -> x + y")
    }

    /** A parsed lambda's text, and the names of its parameters, `_` for a wildcard in a list. */
    private data class Lambda(
        val text: String,
        val parameters: List<String>,
    )

    /**
     * Every `lambda_expression` in a statement of a method body, outermost first, with no parse error; read before the
     * tree's native memory is freed.
     */
    private fun lambdasIn(statement: String): List<Lambda> =
        parser!!.parse("module m {\n    void run() {\n        $statement\n    }\n}\n").use { tree ->
            assertThat(tree.root.hasError).describedAs(statement).isFalse()

            fun collect(node: XtcNode): List<Lambda> =
                (if (node.type == "lambda_expression") listOf(Lambda(node.text, parameterNames(node))) else emptyList()) +
                    node.children.flatMap(::collect)
            collect(tree.root)
        }

    private fun parameterNames(lambda: XtcNode): List<String> {
        val parameters = lambda.childByFieldName("parameters") ?: return emptyList()
        return when (parameters.type) {
            "identifier" -> {
                listOf(parameters.text)
            }

            "parameters" -> {
                parameters.children.filter { it.type == "parameter" }.map { it.childByFieldName("name")?.text ?: "_" }
            }

            else -> {
                emptyList()
            }
        }
    }

    @Suppress("unused") // the source of the parameterized test above
    fun lambdas() =
        listOf(
            arrayOf("x -> foo(x)", listOf("x")),
            arrayOf("s -> s.size", listOf("s")),
            arrayOf("s -> s[0]", listOf("s")),
            arrayOf("x -> x + 1", listOf("x")),
            arrayOf("x -> x > 0 ? x : -x", listOf("x")),
            arrayOf("x -> x.empty ? Null : x", listOf("x")),
            arrayOf("(a, b) -> a + b", listOf("a", "b")),
            arrayOf("(Int a, Int b) -> a + b", listOf("a", "b")),
            arrayOf("() -> 42", listOf<String>()),
            arrayOf("_ -> bit()", listOf<String>()),
            arrayOf("(_, e) -> e.text", listOf("_", "e")),
            arrayOf("var -> var.name", listOf("var")),
            arrayOf("x -> {return foo(x);}", listOf("x")),
        )
}
