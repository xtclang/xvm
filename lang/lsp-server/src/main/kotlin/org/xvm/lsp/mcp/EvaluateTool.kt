package org.xvm.lsp.mcp

import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.EvaluateArgumentsContext
import org.eclipse.lsp4j.debug.StackFrame
import org.eclipse.lsp4j.debug.Variable

/**
 * `xtc_evaluate`: the values of expressions in a frame of a program that `xtc_debug` stopped ([debugged]), or of the
 * frame's variables when the call gives none, each with its fields or elements. An expression is read without running
 * the program's code, as an editor's watch is, unless `run` lets it run, as a line of an editor's debug console does.
 */
internal fun evaluateTool(
    roots: Roots,
    debugged: Debugged,
): McpTool =
    workspaceTool(XTC_EVALUATE, "Ecstasy evaluate", DESCRIPTION, EvaluationArguments, ToolHints.RUNS_CODE) { call ->
        val program = debugged.find(call[debugId])
        ToolResult.text(debugged.use(program) { values(program, call, roots) })
    }

/** The values that [call] asks for in a frame of [program], or all of the frame's variables, with where the frame is. */
private fun EvaluationArguments.values(
    program: DebuggedProgram,
    call: ToolCall,
    roots: Roots,
): String {
    val stop =
        program.halted() as? Halt.Stop
            ?: throw ToolError("`${program.module}` is not stopped: $XTC_DEBUG's `action` pause stops it at its next line.")
    val stack = program.stack(call[fiber] ?: stop.fiber)
    if (stack.isEmpty()) throw ToolError("That fiber has no stack: $XTC_DEBUG's answer lists the fibers that have.")
    val frame = stack[call[frame, 1..stack.size] - 1]
    val run = call[run]
    val expressions = call[expressions]
    val values =
        if (expressions.isEmpty()) {
            program.variables(frame).asSequence().map { program.whole(it) }
        } else {
            expressions.asSequence().map { program.value(frame, it, run) }
        }
    val header = "In ${frame.shown(roots)}:\n"
    val shown = values.fitting(TEXT_LIMIT - header.length, first = true, length = String::length)
    val none = if (shown.isEmpty()) "The frame has no variables.\n" else ""
    return header + none + shown.joinToString("")
}

/** The value of [expression] in [frame], or why it has none. */
private fun DebuggedProgram.value(
    frame: StackFrame,
    expression: String,
    run: Boolean,
): String =
    try {
        val value =
            answer {
                evaluate(
                    EvaluateArguments().apply {
                        frameId = frame.id
                        this.expression = expression
                        context = if (run) EvaluateArgumentsContext.REPL else EvaluateArgumentsContext.WATCH
                    },
                )
            }
        whole(
            Variable().apply {
                name = expression
                this.value = value.result
                type = value.type
                variablesReference = value.variablesReference
                indexedVariables = value.indexedVariables
            },
        )
    } catch (refused: ToolError) {
        "$expression: no value: ${refused.message}" + (if (run) "" else " (`run` runs it as code)") + "\n"
    }

/** [variable], and its fields or first elements, each on a line. */
private fun DebuggedProgram.whole(variable: Variable): String {
    if (variable.variablesReference == 0) return "${variable.shown()}\n"
    val children = children(variable.variablesReference, CHILDREN.takeIf { (variable.indexedVariables ?: 0) > it })
    val left = maxOf(variable.indexedVariables ?: 0, children.size) - CHILDREN
    return "${variable.shown()}\n" +
        children.take(CHILDREN).joinToString("") { "  ${it.shown()}\n" } +
        if (left > 0) "  … $left more\n" else ""
}

/** The most fields or elements of a value that an answer shows. */
private const val CHILDREN = 30

private const val DESCRIPTION =
    "Evaluates `expressions` in a program that $XTC_DEBUG has stopped, such as `point.x + 1` or `items[2]`, in the " +
        "`frame` of its stack where it stopped or another; with none, gives the frame's variables. Each value has its " +
        "type, and its fields or first $CHILDREN elements. Reading runs none of the program's code, so a method call has no " +
        "value unless `run` is true, which runs the expressions as code, for at most 2 seconds each."

private object EvaluationArguments : ToolArguments() {
    val debugId by text("The stopped program, as $XTC_DEBUG said it.")
    val expressions by strings("The expressions to evaluate; when it is empty, the frame's variables.").default(emptyList())
    val frame by integer(
        1..Int.MAX_VALUE,
        "The frame, by its number in the stack that $XTC_DEBUG gave: 1 is where the program stopped.",
    ).default(1)
    val fiber by integer(0..Int.MAX_VALUE, "The fiber whose stack `frame` is of; without it, the one that stopped.").optional()
    val run by flag("Run the expressions as code, as a method call needs, which may change the program's state.").default(false)
}
