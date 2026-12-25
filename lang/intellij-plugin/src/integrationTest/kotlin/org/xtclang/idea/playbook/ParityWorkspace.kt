package org.xtclang.idea.playbook

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.LockSemantics
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.FileEditorManager
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.getToolWindow
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.ideFrame
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** Per-scenario native files/buffers and the same module boundaries as the VS Code playbook. */
class ParityWorkspace(
    val driver: Driver,
    val id: String,
    private val fixtures: Map<String, String>,
    private val shared: SharedScenarios,
) : AutoCloseable {
    val protocol = ClientProtocol(driver)
    val trace = ClientTrace(driver)

    val common =
        JsonParser
            .parseString(
                Files.readString(Path.of(System.getProperty("xtc.playbook.scenarios"))),
            ).asJsonObject["common"]
            .asJsonObject

    /** The project directory; most cases write only under [directory]. */
    val projectRoot: Path = with(driver) { Path.of(singleProject().getBasePath()) }
    val directory: Path = projectRoot.resolve("parity/$id")

    /** Whether [discover] made [directory] the language server's workspace folder, which [close] gives back. */
    private var discovering = false

    init {
        Files.createDirectories(directory)
        // Existing cases use the common workspace. Close its tabs before same-named per-case files
        // are opened; otherwise editor lookup by tab name can bind to a different source buffer.
        with(driver) {
            dismissPopups()
            closeAllEditors()
            // The common-workspace cases also leave closed dirty buffers. Retire them
            // before this independent case, just as close() retires our own buffers;
            // otherwise a later native Save All formats every preceding fixture first.
            reloadUnsaved(projectRoot)
        }
        configure(emptyList())
        with(driver) {
            withContext(OnDispatcher.EDT) {
                // Instantiate LSP4IJ's trace console, which ClientTrace reads: a hidden, never created tool window
                // retains no console document to inspect. Since 0.30.2 LSP4IJ traces a server's messages from its start,
                // also before the console has a node for it (UP98).
                getToolWindow("Language Servers").show()
                getToolWindow("Language Servers").hide()
            }
        }
    }

    /** Couples a fixture's path and text with its playbook workspace identity. */
    inner class Document(
        val file: String,
        private val source: VirtualFile,
    ) {
        private val buffer =
            with(driver) {
                withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                    requireNotNull(service<ParityDocuments>().getDocument(source))
                }
            }
        val text: String
            get() =
                with(driver) {
                    withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                        buffer.getText()
                    }
                }

        /** The file's URI, or, for a library view that LSP4IJ opened from `workspace/textDocumentContent`, its path. */
        val uri: String
            get() = source.getPath().let { path -> if (URI_PATH.containsMatchIn(path)) path else Path.of(path).toUri().toString() }

        val writable: Boolean
            get() =
                with(driver) {
                    withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                        buffer.isWritable()
                    }
                }

        val editor: JEditorUiComponent
            get() =
                with(driver) {
                    withContext(OnDispatcher.EDT) {
                        val manager = service<FileEditorManager>(singleProject())
                        if (
                            manager.getSelectedTextEditor()?.getVirtualFile()?.getPath() !=
                            source.getPath()
                        ) {
                            manager.openFile(source, false, false)
                        }
                    }
                    ideFrame().codeEditorForFile(Path.of(file).fileName.toString())
                }

        fun at(
            anchor: String,
            offset: Int = 0,
            last: Boolean = false,
        ): Int =
            (if (last) text.lastIndexOf(anchor) else text.indexOf(anchor)).also {
                check(it >= 0) { "Missing '$anchor' in $file" }
            } + offset

        fun params(at: Int? = null): Map<String, Any> =
            mapOf("textDocument" to mapOf("uri" to uri)) +
                if (at == null) emptyMap() else mapOf("position" to position(text, at))
    }

    fun fixture(file: String): String = fixtures.getValue(file)

    fun uri(file: String): String = directory.resolve(file).toUri().toString()

    fun write(
        file: String,
        text: String = fixture(file),
    ) {
        val path = directory.resolve(file)
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
        changed(path)
    }

    fun delete(file: String) = changeOnDisk(directory.resolve(file), Files::delete)

    /**
     * Changes [path] on disk with [change], outside IntelliJ, and waits until the server has heard of it, from a
     * watched-file notification that names it or a directory above it. Until then the server has nothing to do, and a
     * wait for the diagnostics that the change brings would find their report final.
     */
    fun changeOnDisk(
        path: Path,
        change: (Path) -> Unit,
    ) {
        // the server runs on this machine, so its clock is this one
        val time = System.currentTimeMillis()
        change(path)
        changed(path)
        with(driver) {
            awaitUi("the server hears of the change to $path", HANG_LIMIT) { heard(path, time) }
        }
    }

    /**
     * Whether the server has received a watched-file event since [time] that names [path] or a directory above it, as its
     * status tells. The server's own record, not LSP4IJ's trace console, whose bounded buffer drops older messages in a
     * long run, so that a count of the notifications in it need not grow when a new one comes.
     */
    private fun heard(
        path: Path,
        time: Long,
    ): Boolean {
        val target = path.toFile().canonicalFile.toPath()
        val received =
            protocol
                .status()["watchedFileChanges"]
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject ?: return false
        return received.entrySet().any { (uri, at) ->
            at.asLong >= time &&
                runCatching { target.startsWith(File(URI(uri)).canonicalFile.toPath()) }.getOrDefault(false)
        }
    }

    /**
     * Finds the file at [path], refreshing only a path that IntelliJ does not have yet. A file it has is read as it
     * knows it: refreshing one the IDE has just written itself, as a move does, would count as a change outside the
     * IDE, which ends the project's Undo of it.
     */
    fun refresh(path: Path): VirtualFile? =
        with(driver) {
            utility(ParityFiles::class).getInstance().refreshAndFindFileByPath(path.toString())
        }

    /**
     * The text of IntelliJ's document of the file at [path], or null while it has none: while it moves a file, it can find
     * one already on disk whose document it cannot give yet. The files are ones the IDE moved itself, so they are looked
     * up as it knows them, without a refresh: one while it moves them ran alongside its own changes of their records, and
     * left a deleted record in its folder's children that no later lookup got past (#1135).
     */
    fun documentText(path: Path): String? =
        with(driver) { utility(ParityFiles::class).getInstance().findFileByPath(path.toString()) }?.let { source ->
            with(driver) {
                withContext(OnDispatcher.EDT, semantics = LockSemantics.READ_ACTION) {
                    service<ParityDocuments>().getDocument(source)?.getText()
                }
            }
        }

    /** Tells IntelliJ of [path] as it is on disk now, after this case changed it there, whether it had the file or not. */
    internal fun changed(path: Path): VirtualFile? =
        with(driver) {
            utility(DiskChangesProbe::class).refresh(path.toString())
        }

    fun open(
        file: String,
        text: String? = null,
    ): Document {
        if (text != null || !Files.exists(directory.resolve(file))) {
            write(file, text ?: fixture(file))
        }
        return open(directory.resolve(file), file)
    }

    /** The document of the selected editor, such as a library view that navigation opened, as [file] names it in messages. */
    fun selected(file: String): Document =
        with(driver) {
            Document(
                file,
                withContext(OnDispatcher.EDT) {
                    requireNotNull(service<FileEditorManager>(singleProject()).getSelectedTextEditor()) { "No editor shows $file" }
                        .getVirtualFile()
                },
            )
        }

    /**
     * Opens the file at [path], which may be outside [directory], in an editor, as [file] names it in messages. A file
     * that IntelliJ has is opened as it knows it, and only a path that it doesn't have is refreshed: one that the IDE
     * has just moved itself, by Move, Undo or Redo, is in its VFS, while a refresh of its path, alongside the move's
     * own changes of its records, can find nothing (X219, as #1135 in [documentText]).
     */
    fun open(
        path: Path,
        file: String,
    ): Document =
        with(driver) {
            val known = utility(ParityFiles::class).getInstance().findFileByPath(path.toString())
            val target = requireNotNull(known ?: refresh(path))
            withContext(OnDispatcher.EDT) {
                service<FileEditorManager>(singleProject()).openFile(target, false, false)
            }
            val document = Document(file, target)
            awaitUi("LSP4IJ opens $id/$file", HANG_LIMIT) {
                clientDocument(document)?.getSynchronizer()?.getDidOpenFuture()?.let {
                    it.isDone() && !it.isCompletedExceptionally()
                } == true
            }
            settle(document)
            document
        }

    private fun clientDocument(document: Document): ClientDocument? =
        protocol.server().getOpenedDocuments().singleOrNull {
            it.getFile().getPath() == Path.of(URI(document.uri)).toString()
        }

    fun replace(
        document: Document,
        text: String,
        settle: Boolean = true,
    ) {
        document.editor.text = text
        if (settle) settle(document)
    }

    fun settle(document: Document) {
        flush(document)
        // File notifications can retire the first analysis even after didOpen has been sent.
        // Retry only this read-only readiness probe; feature assertions and edits stay single-shot.
        awaitUi("current analysis for $id/${document.file}", HANG_LIMIT) {
            try {
                query("textDocument/documentSymbol", document)
                true
            } catch (failure: ClientRequestFailure) {
                if (failure.code != ResponseErrorCode.ContentModified.value) throw failure
                false
            }
        }
    }

    /** Wait for transport delivery without waiting for the compiler query that tests may cancel. */
    fun flush(document: Document) {
        val pending =
            requireNotNull(clientDocument(document)?.getSynchronizer()) {
                "Document synchronizer is not ready for $id/${document.file}"
            }.flushPendingChanges()
        with(driver) {
            awaitUi("client sends current $id/${document.file}", HANG_LIMIT) { pending.isDone() }
        }
        check(!pending.isCompletedExceptionally()) { "Document synchronization failed" }
    }

    fun query(
        method: String,
        document: Document,
        at: Int? = null,
        extra: Map<String, Any> = emptyMap(),
    ): JsonElement = protocol.query(method, document.params(at) + extra)

    fun version(document: Document): Int {
        settle(document)
        return trace.version(document.uri, document.text)
    }

    fun published(
        file: String,
        matches: (List<JsonObject>) -> Boolean,
    ): List<JsonObject> = trace.diagnostics(uri(file), matches)

    fun targets(
        document: Document,
        kind: String,
        at: Int,
        native: Boolean = true,
    ): List<JsonObject> =
        query("textDocument/$kind", document, at).rows().also {
            if (native) with(driver) { nativeLocations(document, at, kind, it) }
        }

    fun names(locations: List<JsonObject>): List<String> =
        targetNames(locations) { uri ->
            protocol
                .server()
                .getOpenedDocuments()
                .firstOrNull { it.getFile().getPath() == editorPath(uri) }
                ?.getSynchronizer()
                ?.getDocument()
                ?.getText()
                // LSP4IJ connects a library view only after navigation opens it; the server serves its text before
                ?: uri.takeUnless { it.startsWith("file:") }?.let {
                    protocol.query("workspace/textDocumentContent", mapOf("uri" to it)).asJsonObject.string("text")
                }
        }

    fun hierarchy(
        document: Document,
        at: Int,
    ): JsonObject = query("textDocument/prepareTypeHierarchy", document, at).rows().single()

    fun edges(
        item: JsonObject,
        direction: String,
    ): List<JsonObject> = protocol.query("typeHierarchy/$direction", mapOf("item" to item)).rows()

    fun clean(document: Document) = diagnostics(document) { it.isEmpty() }

    fun errors(document: Document) = diagnostics(document) { it.isNotEmpty() }

    /**
     * Waits until the diagnostics of [document] satisfy [matches]: only the server's report for the document as it is
     * now counts, not one from before an edit (see [currentDiagnostics]).
     */
    fun diagnostics(
        document: Document,
        matches: (List<ReceivedDiagnostic>) -> Boolean,
    ): List<ReceivedDiagnostic> {
        val report = FinalReport(driver, document.editor, "Diagnostics of $id/${document.file}")
        return with(driver) {
            awaitUi(
                message = "current diagnostics for $id/${document.file}",
                timeout = HANG_LIMIT,
                errorMessage = { shown ->
                    "Diagnostics of $id/${document.file}: " +
                        (shown?.toString() ?: "no report for its current text; received ${receivedDiagnostics(document.editor)}")
                },
                getter = { currentDiagnostics(document.editor) },
                checker = { shown ->
                    val done = shown != null && matches(shown)
                    report.check(shown, done)
                    done
                },
            )!!
        }
    }

    fun project(): Document {
        val setup = common["project"].asJsonObject
        write(setup.string("member"))
        return open(setup.string("root")).also(::clean)
    }

    /**
     * Makes [directory] the language server's only workspace folder, with no configured modules, so that the server
     * discovers the case's graph there, as VS Code's playbook does for its discovered cases; [close] makes the project
     * the workspace folder again.
     */
    fun discover() {
        with(driver) {
            // a case run alone can be the first to need the server: the project's own copy of the common
            // graph's consumer starts it, so that this case's folder is neither written nor opened
            if (service<LanguageClients>(singleProject()).getStartedServers().isEmpty()) {
                open(projectRoot.resolve(shared.dependencyNavigation.file), shared.dependencyNavigation.file)
                closeAllEditors()
            }
            changeWorkspaceFolders(projectRoot, directory)
            configure("""{"xtc":{"compiler":{"sourceModules":null}}}""")
        }
        discovering = true
    }

    /** Gives the language server [modules] as the workspace's, with [project]'s trace of it verbose. */
    fun configure(
        modules: List<SharedScenarios.SourceModule>?,
        project: Project = with(driver) { singleProject() },
    ) = driver.configure(Gson().toJson(mapOf("xtc" to mapOf("compiler" to mapOf("sourceModules" to modules)))), project)

    fun dependencies(): Document {
        shared.common.sourceModules.forEach { write(it.uri) }
        configure(shared.common.sourceModules.map { it.copy(uri = uri(it.uri)) })
        return open(shared.dependencyNavigation.file).also(::clean)
    }

    /** Writes [file] with [source] as the module [module], configured as the workspace's, with no errors. */
    fun openModule(
        file: String,
        module: String,
        source: String,
    ): Document =
        open(file, source).also {
            configure(listOf(SharedScenarios.SourceModule(module, uri(file), emptyList())))
            clean(it)
        }

    /** Writes the case's file with its source as the case's module, configured as the workspace's, with no errors. */
    fun openModule(data: JsonObject): Document = openModule(data.string("file"), data.string("module"), data.string("source"))

    /** Writes the case's file with [source] as the case's module, configured as the workspace's before it opens. */
    fun configuredModule(
        data: JsonObject,
        source: String = data.string("source"),
    ): Document {
        write(data.string("file"), source)
        configure(listOf(SharedScenarios.SourceModule(data.string("module"), uri(data.string("file")), emptyList())))
        return open(data.string("file"))
    }

    /** Refreshes [project]'s build model, as the Compiler settings page's Refresh does. */
    fun refreshBuildModel(project: Project = with(driver) { singleProject() }) =
        with(driver) { withContext(OnDispatcher.EDT) { utility(CompilerSettingsPage::class).refreshBuildModel(project) } }

    fun configure(modules: JsonElement) =
        configure(
            modules.asJsonArray.map {
                it.asJsonObject.let { module ->
                    SharedScenarios.SourceModule(
                        module.string("name"),
                        uri(module.string("uri")),
                        module.strings("dependencies"),
                        module["resourceRoots"]?.asJsonArray?.map { uri(it.asString) },
                    )
                }
            },
        )

    fun linked(consumer: Document) {
        settle(consumer)
        clean(consumer)
        val location = shared.dependencyNavigation.location
        val result =
            targets(consumer, "definition", SharedScenarios.offset(consumer.text, location.cursor))
        check(result.single().string("uri") == uri(location.targetFile)) { result.toString() }
    }

    fun marked(
        file: String,
        text: String,
    ): Pair<Document, Int> {
        val at = text.indexOf('§')
        check(at >= 0 && text.lastIndexOf('§') == at)
        return open(file).also { replace(it, text.replace("§", "")) } to at
    }

    fun editing(body: String): Pair<Document, Int> {
        val setup = shared.common.editing
        return marked(
            setup.file,
            fixture(setup.file).replace(setup.run, setup.run.replace("{}", "{ $body }")),
        )
    }

    fun virtual(
        file: String,
        text: String,
        version: Int,
        action: () -> Unit,
    ) {
        protocol.notify(
            "textDocument/didOpen",
            mapOf(
                "textDocument" to
                    mapOf(
                        "uri" to uri(file),
                        "languageId" to "xtc",
                        "version" to version,
                        "text" to text,
                    ),
            ),
        )
        try {
            action()
        } finally {
            protocol.notify(
                "textDocument/didClose",
                mapOf("textDocument" to mapOf("uri" to uri(file))),
            )
        }
    }

    fun save(document: Document) =
        with(driver) {
            withContext(OnDispatcher.EDT, semantics = LockSemantics.WRITE_ACTION) {
                service<ParityDocuments>()
                    .saveDocument(cast(document.editor.document, ParityDocument::class))
            }
        }

    fun discard(document: Document) =
        with(driver) {
            // Revert via IntelliJ's file/document manager, preserving the disk line separator.
            reloadFromDisk(
                listOf(
                    document.editor.editor
                        .getVirtualFile()
                        .getPath(),
                ),
            )
            closeEditor(document)
        }

    /** Closes the editor of [document], which has no edits to revert, and waits for the client to close it. */
    fun closeEditor(document: Document) =
        with(driver) {
            val connection = protocol.server()
            closeEditors(listOf(document.editor.editor.getVirtualFile()))
            awaitUi("client closes ${document.file}", HANG_LIMIT) {
                connection.getOpenedDocuments().none {
                    it.getFile().getPath() == Path.of(URI(document.uri)).toString()
                }
            }
        }

    override fun close() {
        try {
            restoreWorkspace()
        } catch (failure: Throwable) {
            throw PlaybookCleanupFailure(failure)
        }
    }

    private fun restoreWorkspace() {
        with(driver) {
            dismissPopups()
            val manager = service<FileEditorManager>(singleProject())
            val files =
                manager
                    .getAllEditors()
                    .map {
                        it.getFile()
                    }.filter { it.getPath().startsWith(directory.toString() + "/") }
                    .distinctBy { it.getPath() }
            closeEditors(files)
            // Closing a tab does not discard its dirty document. A later Save All must
            // not format or save fixtures belonging to an already completed scenario.
            reloadUnsaved(directory)
            if (discovering) changeWorkspaceFolders(directory, projectRoot)
        }
        configure(
            shared.common.sourceModules.map {
                it.copy(uri = projectRoot.resolve(it.uri).toUri().toString())
            },
        )
    }

    companion object {
        fun position(
            text: String,
            offset: Int,
        ): Map<String, Int> {
            check(offset in 0..text.length)
            val prefix = text.take(offset)
            return mapOf(
                "line" to prefix.count { it == '\n' },
                "character" to offset - prefix.lastIndexOf('\n') - 1,
            )
        }

        fun offset(
            text: String,
            position: JsonObject,
        ): Int =
            text.splitToSequence('\n').take(position.int("line")).sumOf { it.length + 1 } +
                position.int("character")
    }
}

/** The Gradle model [model] as an import writes it for the project at [root], whose URI its `${workspace}` stands for. */
internal fun workspaceModel(
    model: JsonElement,
    root: Path,
): String = model.toString().replace("\${workspace}", root.toUri().toString().trimEnd('/'))

/**
 * Gives the language server the settings [content], in place of a configuration of [project]'s own, as a case's Compiler
 * page leaves, with LSP4IJ's trace of it in [project] verbose.
 */
internal fun Driver.configure(
    content: String,
    project: Project = singleProject(),
) = withContext(OnDispatcher.EDT) {
    val settings = new(LspServerSettings::class)
    settings.setConfigurationContent(content)
    service<LspSettings>().updateSettings("xtcLanguageServer", settings)
    val traceSettings =
        new(LspServerSettings::class)
            .setServerTrace(utility(ClientTraceLevel::class).valueOf("verbose"))
    // LSP4IJ keeps a stored configuration for a null one, and clears it for an empty one
    traceSettings.setConfigurationContent("")
    service<ProjectLspSettings>(project)
        .updateSettings("xtcLanguageServer", traceSettings)
}

/**
 * The path IntelliJ gives the editor of a location's URI: its file's, or, for a document that LSP4IJ opens from
 * `workspace/textDocumentContent` (UP25, #1749), such as a bundled library source, the URI itself.
 */
internal fun editorPath(uri: String): String = URI(uri).let { if (it.scheme == "file") Path.of(it).toString() else uri }

/** The path of a library view that LSP4IJ opened from `workspace/textDocumentContent`, which is its URI, as [editorPath] gives it. */
private val URI_PATH = Regex("^[A-Za-z][A-Za-z0-9+.-]+://")

/** Compare local URI spelling without changing objects that must round-trip to the server. */
internal fun JsonObject.string(name: String): String =
    get(name).asString.let { value ->
        if (name in setOf("uri", "targetUri", "oldUri", "newUri") && value.startsWith("file:")) {
            Path.of(URI(value)).toUri().toString()
        } else {
            value
        }
    }

internal fun JsonObject.int(name: String): Int = get(name).asInt

internal fun JsonObject.strings(name: String): List<String> = getAsJsonArray(name).map { it.asString }

internal fun JsonElement.rows(): List<JsonObject> = if (isJsonNull) emptyList() else asJsonArray.map { it.asJsonObject }

internal fun JsonObject.pattern(name: String): Regex =
    getAsJsonObject(name).let {
        Regex(
            it.string("source"),
            if (it.string("flags").contains('i')) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        )
    }

/** Tells IntelliJ's virtual file system of a change on disk at once, as its file watcher would later. */
@Remote("org.xtclang.idea.playbook.probe.DiskChanges", plugin = "org.xtclang.playbook.probe")
interface DiskChangesProbe {
    fun refresh(path: String): VirtualFile?
}

/** Finds fixture files through IntelliJ's virtual filesystem. */
@Remote("com.intellij.openapi.vfs.LocalFileSystem")
interface ParityFiles {
    fun getInstance(): ParityFiles

    fun findFileByPath(path: String): VirtualFile?

    fun refreshAndFindFileByPath(path: String): VirtualFile?
}

/** Obtains native documents for fixture files through the IDE document manager. */
@Remote("com.intellij.openapi.fileEditor.FileDocumentManager")
interface ParityDocuments {
    fun getDocument(file: VirtualFile): ParityDocument?

    fun getUnsavedDocuments(): Array<ParityDocument>

    fun getFile(document: ParityDocument): VirtualFile?

    fun saveDocument(document: ParityDocument)
}

/** Reads the fixture's actual IDE buffer through the driver. */
@Remote("com.intellij.openapi.editor.Document")
interface ParityDocument {
    fun getText(): String

    fun isWritable(): Boolean
}
