package org.xvm.lsp.adapter.xdk

import org.xvm.asm.ClassStructure
import org.xvm.asm.ConstantPool
import org.xvm.asm.MethodStructure
import org.xvm.asm.constants.IdentityConstant
import org.xvm.asm.constants.ModuleConstant
import org.xvm.asm.constants.MultiMethodConstant
import org.xvm.lsp.adapter.ReadOnlyDocument
import org.xvm.lsp.util.ProcessDirectories
import org.xvm.lsp.util.UserTemporary
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/** Read-only snapshots, for navigation and hover: attachments never become writable project modules. */
internal object XdkAttachedSources {
    private const val FOLDER_PREFIX = "xtc-attached-sources-"

    /**
     * The folder of the snapshots, deleted when this process exits, or by the next server if it is killed. Made with
     * the first snapshot, whose read fails where it cannot be, as where another server keeps its kind's guard past the
     * guard's limit ([ProcessDirectories.create]); the next read tries again.
     */
    private val directory by lazy { ProcessDirectories.create(FOLDER_PREFIX) }

    /**
     * Mapping from dependency symbols to attached source locations and doc comments, and the read-only source
     * documents; and from methods to their parameters' locations by name, in the source of the method's.
     */
    data class Index(
        val declarations: Map<Int, SemanticModel.SourceLocation>,
        val documents: Map<String, ReadOnlyDocument>,
        val documentation: Map<Int, String>,
        val parameters: Map<Int, Map<String, SemanticModel.Range>>,
    )

    /**
     * [uri] as an [Index] writes it, `file:/…`, when it is in the folder of the snapshots: clients write the same file
     * as `file:///…`. No other URI costs a look at the disk.
     */
    fun snapshotUri(uri: String): String = if (FOLDER_PREFIX in uri) XdkSources.file(uri)?.toURI()?.toString() ?: uri else uri

    /**
     * The path of [document], one of an [Index]'s documents, in its module's sources, as [read] ends its URI's path with
     * it, after the module and the two revisions: the folders that hold a module's other files are its packages.
     */
    fun sourcePath(document: ReadOnlyDocument): String = URI(document.uri).path.split('/', limit = 5).last()

    fun read(
        dependency: XdkDependency,
        roots: List<File>,
    ): Index {
        val binary = dependency.open()
        return ConstantPool.withPool(binary.constantPool).use {
            val identities =
                binary.constantPool.constants
                    .toList()
                    .filterIsInstance<IdentityConstant>()
                    .filter { it.moduleConstant?.name == dependency.module }
            val files =
                identities
                    .mapNotNull { identity ->
                        val component = identity.component ?: return@mapNotNull null
                        val owner = component as? ClassStructure ?: component.getContainingClass(false)
                        owner?.sourcePath?.value
                    }.distinct()
                    .associateWith { sourcePath ->
                        val relative = Path.of(sourcePath).normalize()
                        require(
                            !relative.isAbsolute && !relative.startsWith(".."),
                        ) { "Attachment requires a relative artifact source path: $sourcePath" }
                        val source = roots.asSequence().map { it.toPath().resolve(relative).toFile() }.firstOrNull(File::isFile)
                        requireNotNull(source) { "No attached source for ${dependency.module}: $sourcePath" }
                        val text = XdkSources.read(source)
                        val revision = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
                        val snapshot = directory.resolve(dependency.revision).resolve(revision).resolve(relative)
                        synchronized(directory) {
                            // in the root as it is now, never through a link
                            if (Files.notExists(snapshot, NOFOLLOW_LINKS)) {
                                UserTemporary.current.write(snapshot, text.toByteArray())
                                check(snapshot.toFile().setReadOnly()) { "Cannot protect attached source $sourcePath" }
                            }
                        }
                        // URI authorities are case-insensitive (and lowercased by VS Code).
                        // Module identities are case-sensitive, so retain them in the path.
                        val uri =
                            URI(
                                XdkLibrarySources.SCHEME,
                                "attached",
                                "/${dependency.module}/${dependency.revision}/$revision/$sourcePath",
                                null,
                                null,
                            ).toASCIIString()
                        Triple(
                            snapshot
                                .toFile()
                                .canonicalFile
                                .toURI()
                                .toString(),
                            ReadOnlyDocument(uri, text),
                            libraryDeclarations(text, sourcePath),
                        )
                    }
            val declarations =
                identities
                    .mapNotNull { identity ->
                        val component = identity.component ?: return@mapNotNull null
                        val owner = component as? ClassStructure ?: component.getContainingClass(false)
                        val source = files[owner?.sourcePath?.value] ?: return@mapNotNull null
                        val namespace =
                            generateSequence(identity) { it.namespace }
                                .takeWhile { it !is ModuleConstant }
                                .filterNot { it is MultiMethodConstant }
                                .map { it.name }
                                .toList()
                                .asReversed()
                        val method = component as? MethodStructure
                        method?.sourceText?.takeIf(String::isNotBlank)?.let { original ->
                            require(
                                source.second.text.contains(original.trim()),
                            ) { "Attached source does not match ${dependency.module}: ${owner?.sourcePath?.value}" }
                        }
                        val candidates = overloads(source.third.filter { it.path == namespace }, method)
                        selectLibraryDeclaration(
                            candidates,
                            method?.takeIf { it.sourceText != null }?.sourceLineNumber,
                        ) { it.firstLine..it.lastLine }
                            ?.let { Triple(identity.position, SemanticModel.SourceLocation(source.first, it.range), it) }
                    }
            require(declarations.isNotEmpty()) { "No matching artifact declarations in attached sources for ${dependency.module}" }
            Index(
                declarations.associate { (index, location) -> index to location },
                files.values.associate { it.first to it.second },
                declarations.mapNotNull { (index, _, declaration) -> declaration.documentation?.let { index to it } }.toMap(),
                declarations
                    .filter { (_, _, declaration) -> declaration.parameters.isNotEmpty() }
                    .associate { (index, _, declaration) -> index to declaration.parameters },
            )
        }
    }
}
