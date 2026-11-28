package org.xvm.lsp.run

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.xvm.lsp.adapter.xdk.ToolchainCompile
import org.xvm.lsp.adapter.xdk.ToolchainCompiled
import org.xvm.lsp.adapter.xdk.ToolchainDiagnostic
import java.io.File

/**
 * The messages of a compile with a project's own XDK in an execution worker started from it: the `compile` command that
 * [RunWorkerProcess.compile] sends, and the `compiled` event that the worker answers with ([RunWorker]).
 */
internal object ToolchainCompiles {
    /** The `compile` command of the compile [id] of [request]. */
    fun command(
        id: Long,
        request: ToolchainCompile,
    ) = JsonObject().apply {
        addProperty("command", "compile")
        addProperty("id", id)
        add("modules", JsonArray().apply { request.modules.forEach { add(module(it)) } })
        add("modulePath", JsonArray().apply { request.modulePath.forEach { add(it.path) } })
        addProperty("output", request.output.path)
    }

    /** One module of a `compile` command: its name, root, the texts of its source files by path, resource roots and dependencies. */
    private fun module(module: ToolchainCompile.Module) =
        JsonObject().apply {
            addProperty("name", module.name)
            addProperty("root", module.root.path)
            add("texts", JsonObject().apply { module.texts.forEach { (file, text) -> addProperty(file.path, text) } })
            module.resourceRoots?.let { roots -> add("resourceRoots", JsonArray().apply { roots.forEach { add(it.path) } }) }
            add("depends", JsonArray().apply { module.depends.forEach(::add) })
        }

    /** What each module of a compile came to, as a worker's `compiled` [event] says. */
    fun outcome(event: JsonObject): List<ToolchainCompiled> =
        event.getAsJsonArray("modules").map { it.asJsonObject }.map { module ->
            ToolchainCompiled(
                module["name"].asString,
                module["artifact"]?.asString?.let(::File),
                module["revision"]?.asString,
                module.getAsJsonArray("diagnostics").map { diagnostic(it.asJsonObject) },
                module["skipped"]?.asBoolean == true,
            )
        }

    private fun diagnostic(diagnostic: JsonObject) =
        ToolchainDiagnostic(
            diagnostic["file"]?.asString,
            diagnostic["startLine"].asInt,
            diagnostic["startColumn"].asInt,
            diagnostic["endLine"].asInt,
            diagnostic["endColumn"].asInt,
            diagnostic["severity"].asString,
            diagnostic["code"]?.asString,
            diagnostic["message"].asString,
        )
}
