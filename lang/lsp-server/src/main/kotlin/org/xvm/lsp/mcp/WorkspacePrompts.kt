package org.xvm.lsp.mcp

/**
 * What a user can ask for by name, as with a host's slash command: to write Ecstasy, to fix what the compiler finds, and
 * to test a declaration. Each says in which order to use the tools that are always on, and leaves the language itself to
 * [XTC_DOCS], so that the docs say it in one place.
 */
internal fun workspacePrompts(): List<McpPrompt> =
    listOf(
        prompt(
            "write",
            "Write Ecstasy code, checked by the compiler",
            mapOf("task" to "What the code is to do"),
            { "Write this in Ecstasy: ${it.getValue("task")}" },
            "Call $XTC_STATUS for the workspace's modules, and see with $XTC_OUTLINE where the code belongs.",
            "Read $XTC_DOCS's topic `notes` before you write: Ecstasy is not Java. Look up with its `query` each construct " +
                "that you are not sure of.",
            "Find what exists already, in the workspace and in the XDK's libraries, with $XTC_SEARCH and $XTC_DESCRIBE, and " +
                "use it. Do not guess a name or a signature.",
            "Write the code in the style of the code around it.",
            "Call $XTC_DIAGNOSTICS, and correct the code until it has no errors and no new warnings. Then run the tests of " +
                "its module with $XTC_TEST, if it has any.",
        ),
        prompt(
            "fix",
            "Fix the compiler's errors and warnings in the workspace",
            emptyMap(),
            {
                "Fix the errors in the workspace's Ecstasy code, and then the warnings. Keep what the code is meant to do: do " +
                    "not remove code, a check or a test to silence a problem. If you cannot tell what is meant, ask."
            },
            "Call $XTC_DIAGNOSTICS. Begin with the first error of each file, as later ones often follow from it.",
            "Read what a code means with $XTC_DOCS's `code`, and the declarations that a message names with $XTC_DESCRIBE.",
            "See what $XTC_FIX offers at the place, and apply it where it does what is meant. Otherwise, edit the code.",
            "Call $XTC_DIAGNOSTICS again after each edit, until nothing is left. Then run the tests of the modules that you " +
                "changed with $XTC_TEST.",
        ),
        prompt(
            "test",
            "Add tests for a declaration",
            mapOf("declaration" to "The class or method to test, such as Shop.total"),
            {
                "Add tests for this declaration: ${it.getValue("declaration")}. If a test shows a bug in it, leave the test as " +
                    "it is, and say what is wrong before you change the declaration."
            },
            "Find it with $XTC_SEARCH, read it with $XTC_DESCRIBE, and see with $XTC_REFERENCES how it is used.",
            "Look at the tests that the workspace has, and put the new ones where they are, in their style. If it has none, " +
                "find out with $XTC_DOCS, query `xunit test`, how a test is written.",
            "Test what the declaration promises: the usual case, the limits of its arguments, and how it fails.",
            "Call $XTC_DIAGNOSTICS, then run the tests with $XTC_TEST.",
        ),
    )

/** A prompt of one message: what [ask] makes of its [arguments], then the numbered [steps]. */
private fun prompt(
    name: String,
    description: String,
    arguments: Map<String, String>,
    ask: (Map<String, String>) -> String,
    vararg steps: String,
) = McpPrompt(name, description, arguments) { given ->
    val numbered = steps.withIndex().joinToString("\n") { (index, step) -> "${index + 1}. $step" }
    listOf(Content.Text("${ask(given)}\n\n$numbered"))
}
