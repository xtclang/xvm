package org.xvm.lsp

import org.junit.jupiter.api.Tag

/**
 * A test that starts real processes: execution workers, `xtc` commands, or a program under the debugger. The suite's
 * default run leaves it out; `-PlspTests=all` runs it with the rest, and `-PlspTests=slow` runs only such tests.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Tag("slow")
annotation class Slow

/**
 * A long repetition workload, such as the extended retention workload. The suite's default run leaves it out;
 * `-PlspTests=all` runs it with the rest, and `-PlspTests=heavy` runs only such tests.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Tag("heavy")
annotation class Heavy

/**
 * A test of the packaged server that starts its MCP mode, `--mcp`. The MCP server's CI job runs only these of
 * compilerStdioTest's tests (`-PlspStdioTests=mcp`), as the others test the language server, which the lang job tests;
 * every other run of compilerStdioTest runs them all.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@Tag("mcp")
annotation class McpMode

/**
 * A test of the Tree-sitter adapter itself, a selectable syntax-only adapter beside the default compiler adapter. The
 * suite leaves it out unless `-PlspTreeSitterTests=true`, as CI's dispatch with tree-sitter-tests sets; on a base
 * class, it marks every subclass too.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@java.lang.annotation.Inherited
@Tag("tree-sitter")
annotation class TreeSitter
