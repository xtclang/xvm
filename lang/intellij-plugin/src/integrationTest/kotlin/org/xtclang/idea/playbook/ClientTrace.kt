package org.xtclang.idea.playbook

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.LockSemantics
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.singleProject
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Read the installed client's verbose console. In particular, do not confuse an absent VFS
 * diagnostic with an empty server publication: LSP4IJ drops publications for nonexistent files.
 */
class ClientTrace(
    private val driver: Driver,
) {
    /** Preserve native requests and replies before failure cleanup disposes the IDE console. */
    fun capture(path: Path) =
        with(driver) {
            val printed =
                withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                    utility(TraceEditors::class).getInstance().getAllEditors().joinToString("\n") {
                        it.getDocument().getText()
                    }
                }
            val protocol = ClientProtocol(driver)
            val queued =
                // Failure cleanup may already have closed every document and stopped the server.
                // Read available traces immediately; waiting for startup hides the original error.
                service<LanguageClients>(singleProject())
                    .getStartedServers()
                    .flatMap { it.getTraces().toList() }
                    .joinToString("\n") { protocol.copy(it.message()).toString() }
            Files.writeString(path, "$printed\n$queued\n")
        }

    fun notifications(
        method: String,
        received: Boolean = true,
    ): List<JsonObject> = messages(method, received, request = false).map { it.second }

    fun requests(
        method: String,
        received: Boolean = false,
    ): List<JsonObject> = messages(method, received, request = true).map { it.second }

    /**
     * Each [method] request, as its id and params. The id tells a request from an earlier one with the same params,
     * where a count of requests cannot: the console keeps only its last MiB (IntelliJ's cycle buffer), so once it is
     * full, each entry it shows pushes the oldest out, and a count can stay where it was. A connection numbers its
     * requests anew, so the params tell a request from one of an earlier connection with the same id.
     */
    fun identifiedRequests(
        method: String,
        received: Boolean = false,
    ): List<Pair<String, JsonObject>> = messages(method, received, request = true).map { (id, params) -> checkNotNull(id) to params }

    /** Each [method] message's id, for a request, and params. */
    private fun messages(
        method: String,
        received: Boolean,
        request: Boolean,
    ): List<Pair<String?, JsonObject>> =
        with(driver) {
            val direction = if (received) "Received" else "Sending"
            val prefix = if (request) "$direction request '$method - (" else "$direction notification '$method'\n"
            val printed =
                withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                    utility(TraceEditors::class).getInstance().getAllEditors().flatMap { editor ->
                        editor.getDocument().getText().split("[Trace - ").mapNotNull { entry ->
                            if (!entry.contains(prefix)) return@mapNotNull null
                            val json = entry.substringAfter("\nParams: ").substringBefore("\n\n\n").trim()
                            try {
                                JsonParser
                                    .parseString(json)
                                    .takeIf { it.isJsonObject }
                                    ?.asJsonObject
                                    ?.let { params ->
                                        entry.substringAfter(prefix).substringBefore(")'").takeIf { request } to params
                                    }
                            } catch (_: JsonSyntaxException) {
                                // Console output can be sampled before the final chunk is flushed.
                                null
                            }
                        }
                    }
                }
            val protocol = ClientProtocol(driver)
            val queued =
                protocol
                    .server()
                    .getTraces()
                    .map { protocol.copy(it.message()).asJsonObject }
                    .filter { it["method"]?.asString == method && (it["id"] != null) == request }
                    .map { it["id"]?.asString to it["params"].asJsonObject }
            printed + queued
        }

    fun diagnostics(
        uri: String,
        matches: (List<JsonObject>) -> Boolean,
    ): List<JsonObject> =
        with(driver) {
            val protocol = ClientProtocol(driver)
            val pull = protocol.capabilities().asJsonObject.has("diagnosticProvider")
            awaitUi(
                message = "diagnostic report for $uri",
                timeout = HANG_LIMIT,
                getter = {
                    if (pull) {
                        // Closed/nonexistent files have no native editor diagnostic cache. Use
                        // the negotiated report on the installed connection, not a push log.
                        protocol
                            .query(
                                "textDocument/diagnostic",
                                mapOf("textDocument" to mapOf("uri" to uri)),
                            ).asJsonObject["items"]
                            ?.rows()
                    } else {
                        notifications("textDocument/publishDiagnostics")
                            .lastOrNull { sameUri(it.string("uri"), uri) }
                            ?.get("diagnostics")
                            ?.rows()
                    }
                },
                checker = { it != null && matches(it) },
            )!!
        }

    fun version(
        uri: String,
        text: String,
    ): Int =
        with(driver) {
            awaitUi(
                message = "client document version for $uri",
                errorMessage = {
                    val protocol = ClientProtocol(driver)
                    val dump =
                        withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                            utility(TraceEditors::class).getInstance().getAllEditors().joinToString(
                                "\n--- EDITOR ---\n",
                            ) {
                                it.getDocument().getText()
                            }
                        }
                    val path =
                        Path
                            .of(System.getProperty("xtc.playbook.reports"))
                            .resolve("trace-debug.txt")
                    Files.writeString(
                        path,
                        "level=${protocol.server().getServerTrace().name()}\nexpected=$text\n$dump\nqueued=" +
                            protocol.server().getTraces().map { protocol.copy(it.message()) },
                    )
                    "Missing current client version; trace capture: $path"
                },
                timeout = HANG_LIMIT,
                // the version LSP4IJ's synchronizer last sent, not the console's trace of it: library sources that
                // the server serves as workspace/textDocumentContent (UP25) can fill the console's buffer before
                // a version is read
                getter = { utility(DocumentVersionsProbe::class).version(singleProject(), uri, text).takeIf { it >= 0 } },
                checker = { it != null },
            )!!
        }

    private fun sameUri(
        left: String,
        right: String,
    ): Boolean = URI(left) == URI(right)
}

/** Reads the versions LSP4IJ's document synchronizers last sent, in the IDE. */
@Remote("org.xtclang.idea.playbook.probe.DocumentVersions", plugin = "org.xtclang.playbook.probe")
interface DocumentVersionsProbe {
    fun version(
        project: Project,
        uri: String,
        text: String,
    ): Int
}

/** Selects a native LSP4IJ trace level without duplicating its enum in the test classloader. */
@Remote("com.redhat.devtools.lsp4ij.settings.ServerTrace", plugin = "com.redhat.devtools.lsp4ij")
interface ClientTraceLevel {
    fun valueOf(name: String): ClientTraceLevel

    fun name(): String
}

/** Locates IDE editors so tests can inspect the native protocol trace output. */
@Remote("com.intellij.openapi.editor.EditorFactory")
interface TraceEditors {
    fun getInstance(): TraceEditors

    fun getAllEditors(): List<TraceEditor>
}

/** Exposes an editor's document for trace-content assertions. */
@Remote("com.intellij.openapi.editor.Editor")
interface TraceEditor {
    fun getDocument(): ParityDocument
}
