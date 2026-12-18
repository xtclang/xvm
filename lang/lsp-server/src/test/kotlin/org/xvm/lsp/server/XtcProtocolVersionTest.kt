package org.xvm.lsp.server

import com.google.gson.annotations.SerializedName
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.junit.jupiter.api.Test
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.XtcProtocol
import org.xvm.lsp.protocol.XtcServerProtocol
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType

/**
 * The `xtc/` messages have the shapes that the snapshot of [XtcProtocol.VERSION], `protocol/xtc-protocol-<VERSION>.txt`,
 * records: each request and notification of [XtcServerProtocol], [XtcClientProtocol] and the server's own
 * `xtc/healthCheck`, with its parameter and result types, and each field, by the name that Gson writes and its type, of
 * the protocol's types that they carry, one line each, sorted. A line of the snapshot that is gone is an incompatible
 * change, which raises the version; lines that are only new, a new message or field, keep it, and the snapshot takes
 * them. Reflection sees names and types: not whether a field may be null, nor the keys of the maps that `xtc/busy`,
 * `xtc/languageServiceStatus` and `xtc/healthCheck` answer with.
 */
class XtcProtocolVersionTest {
    @Test
    fun `the xtc messages have the shapes of their version's snapshot`() {
        val version = XtcProtocol.VERSION
        val actual = shapes()
        val snapshot =
            javaClass
                .getResource("/protocol/${file(version)}")
                ?.readText()
                ?.lines()
                ?.filter(String::isNotBlank)
                .orEmpty()
        val gone = snapshot - actual.toSet()
        val added = actual - snapshot.toSet()

        assertThat(snapshot)
            .withFailMessage { "There is no snapshot of xtcProtocol version $version: ${write(version, actual)}" }
            .isNotEmpty()
        assertThat(gone)
            .withFailMessage {
                "An incompatible change to the xtc/ messages: these lines of ${file(version)} are gone or changed:\n" +
                    gone.joinToString("\n") +
                    "\nRaise XtcProtocol.VERSION to ${version + 1}, remove ${file(version)}, and " + write(version + 1, actual)
            }.isEmpty()
        assertThat(added)
            .withFailMessage {
                "New xtc/ messages or fields, which keep xtcProtocol version $version:\n" + added.joinToString("\n") +
                    "\nIf they are compatible, " + write(version, actual)
            }.isEmpty()
        assertThat(snapshot).isEqualTo(actual)
    }

    /** Every message and every field of the protocol's types that they carry, one line each, sorted. */
    private fun shapes(): List<String> {
        val methods =
            listOf(
                "server" to XtcServerProtocol::class.java,
                "client" to XtcClientProtocol::class.java,
                "server" to XtcLanguageServer::class.java,
            ).flatMap { (side, type) ->
                type.declaredMethods
                    .filterNot { it.isSynthetic || it.isBridge }
                    .mapNotNull { method -> message(method)?.let { Triple(side, method, it) } }
            }
        val types = methods.flatMap { (_, method, _) -> (method.genericParameterTypes.toList() + result(method)).flatMap(::protocolTypes) }
        return (methods.map { (side, method, name) -> line(side, method, name) } + fields(types)).distinct().sorted()
    }

    /** The `xtc/` name of the request or notification [method], none for any other method. */
    private fun message(method: Method): String? =
        (method.getAnnotation(JsonRequest::class.java)?.value ?: method.getAnnotation(JsonNotification::class.java)?.value)
            ?.takeIf { it.startsWith("xtc/") }

    /** A message's line: who answers it, its kind and name, its parameter types, and a request's result type. */
    private fun line(
        side: String,
        method: Method,
        name: String,
    ): String {
        val parameters = method.genericParameterTypes.joinToString(", ", "(", ")", transform = ::named)
        return if (method.isAnnotationPresent(JsonRequest::class.java)) {
            "$side request $name$parameters -> ${result(method).joinToString(transform = ::named)}"
        } else {
            "$side notification $name$parameters"
        }
    }

    /** The type that the request [method]'s future completes with; none for a notification. */
    private fun result(method: Method): List<Type> =
        (method.genericReturnType as? ParameterizedType)?.actualTypeArguments?.toList().orEmpty()

    /**
     * A line for each field of [roots] and of the protocol's types that their fields carry, as Gson writes them: neither
     * static nor transient, under the name that [SerializedName] gives; an enum's constants instead.
     */
    private fun fields(roots: List<Class<*>>): List<String> {
        val seen = mutableSetOf<Class<*>>()
        val queue = ArrayDeque(roots)
        val lines = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val type = queue.removeFirst()
            if (!seen.add(type)) continue
            if (type.isEnum) {
                type.enumConstants?.forEach { lines += "enum ${named(type)} ${(it as Enum<*>).name}" }
                continue
            }
            generateSequence<Class<*>>(type) { it.superclass }
                .takeWhile { it != Any::class.java }
                .flatMap { it.declaredFields.asSequence() }
                .filterNot { Modifier.isStatic(it.modifiers) || Modifier.isTransient(it.modifiers) || it.isSynthetic }
                .forEach { field ->
                    val name = field.getAnnotation(SerializedName::class.java)?.value ?: field.name
                    lines += "type ${named(type)} $name: ${named(field.genericType)}"
                    queue += protocolTypes(field.genericType)
                }
        }
        return lines
    }

    /** The classes of `org.xvm.lsp.protocol` that [type] names, its type arguments' too. */
    private fun protocolTypes(type: Type): List<Class<*>> =
        when (type) {
            is Class<*> ->
                when {
                    type.isArray -> protocolTypes(type.componentType)
                    type.packageName == XtcProtocol::class.java.packageName -> listOf(type)
                    else -> emptyList()
                }

            is ParameterizedType -> protocolTypes(type.rawType) + type.actualTypeArguments.flatMap(::protocolTypes)

            is WildcardType -> (type.upperBounds + type.lowerBounds).flatMap(::protocolTypes)

            is GenericArrayType -> protocolTypes(type.genericComponentType)

            else -> emptyList()
        }

    /** [type]'s name, without the packages `java.lang`, `java.util` and the protocol's own. */
    private fun named(type: Type): String = PACKAGES.replace(type.typeName, "")

    /** What to do to bring the snapshot of [version] up to date. */
    private fun write(
        version: Int,
        actual: List<String>,
    ): String = "write lang/lsp-server/src/test/resources/protocol/${file(version)} with these lines:\n" + actual.joinToString("\n")

    private fun file(version: Int) = "xtc-protocol-$version.txt"

    private companion object {
        val PACKAGES = Regex("""\b(?:java\.lang|java\.util|org\.xvm\.lsp\.protocol)\.(?=[A-Z])""")
    }
}
