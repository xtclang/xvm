package org.xvm.lsp.mcp

import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.EvaluateArgumentsContext
import org.eclipse.lsp4j.debug.StackFrame
import org.eclipse.lsp4j.debug.Variable

/**
 * `xtc_evaluate`: the values of expressions in a frame of a program that `xtc_debug` stopped ([DebuggedProgram]), or of the
 * frame's variables when the call gives none, each with its fields or elements. An expression is read without running
 * the program's code, as an editor's watch is, unless `run` lets it run, as a line of an editor's debug console does.
 */
internal fun evaluateTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_EVALUATE, "Ecstasy evaluate", DESCRIPTION, EvaluationArguments, ToolHints.RUNS_CODE) { call ->
        val program = workspace.debugged.find(call[debugId])
        ToolResult.text(workspace.debugged.use(program) { values(program, call, roots) })
    }

/**
 * The values that [call] asks for in a frame of [program], or all of the frame's variables, with where the frame is. A
 * value is asked for only where the answer has room for the longest, so that no expression runs whose value goes unsaid.
 */
private fun EvaluationArguments.values(
    program: DebuggedProgram,
    call: ToolCall,
    roots: Roots,
): String {
    val stop =
        program.halted() as? Halt.Stop
            ?: throw ToolError("`${program.module}` is not stopped: $XTC_DEBUG's `action` pause stops it at its next line.")
    val stack = program.stack(call[fiber] ?: stop.fiber)
    if (stack.isEmpty()) throw ToolError("That fiber has no stack, as it runs or has not started; $XTC_DEBUG's answer lists the others.")
    val frame = stack[call[frame, 1..stack.size] - 1]
    val run = call[run]
    val expressions = call[expressions]
    if (run && expressions.isEmpty()) throw ToolError("`run` runs `expressions`: give some.")
    val variables =
        program.variables(frame)
            ?: throw ToolError(
                "Nothing of that frame can be read, as it is not of the fiber that waits where the program stopped, but of one " +
                    "that called it, say.",
            )
    val values =
        if (expressions.isEmpty()) {
            variables.map { variable -> variable.name to { program.whole(variable) } }
        } else {
            expressions.map { expression -> expression to { program.value(frame, expression, run) } }
        }
    return buildString {
        append("In ${frame.shown(roots)}:\n")
        if (values.isEmpty()) append("The frame has no variables.\n")
        for ((index, value) in values.withIndex()) {
            if (length > TEXT_LIMIT - VALUE_LIMIT) {
                val left = values.drop(index).joinToString { (name, _) -> "`$name`" }
                append("\nNot read, as the answer is long: ${left.cut(DEBUG_LINE_LIMIT)}. Ask for them in another call.\n")
                break
            }
            append(value.second())
        }
    }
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
        "${expression.cut(NAME_LIMIT)}: no value: ${refused.message.cut(DEBUG_LINE_LIMIT)}" +
            (if (run) "" else " (`run` runs it as code)") + "\n"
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

/** The most characters of a value, with its fields or elements, or of why there is none. */
private const val VALUE_LIMIT = (CHILDREN + 2) * (DEBUG_LINE_LIMIT + 3)

private val DESCRIPTION =
    "Evaluates `expressions` in a program that $XTC_DEBUG has stopped, such as `point.x + 1` or `items[2]`, in the " +
        "`frame` of its stack where it stopped or another; with none, gives the frame's variables. Each value has its " +
        "type, and its fields or first $CHILDREN elements. Reading runs none of the program's code, so a method call has no " +
        "value unless `run` is true, which runs the expressions as code, for at most ${EVALUATION_LIMIT.inWholeSeconds} seconds each."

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
