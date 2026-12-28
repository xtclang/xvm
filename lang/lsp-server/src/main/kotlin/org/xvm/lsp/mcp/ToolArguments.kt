package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlin.reflect.KProperty

/**
 * The arguments of a tool, each declared once, as a property that has the argument's name:
 *
 *     private object SearchArguments : ToolArguments() {
 *         val query by text("A name, or a qualified name.")
 *         val kind by choice(KINDS, "Only declarations of this kind.").optional()
 *         val limit by integer(1..500, "How many declarations to list at most.").default(50)
 *     }
 *
 * What a client is told of them, the [schema], and what a call reads, as `call[limit]`, both come from there. A call must
 * give an argument, unless it is [optional][RequiredKind.optional] or has a [default][RequiredKind.default]. The schema
 * only tells the client of a default: a call without the argument gets it here.
 */
internal abstract class ToolArguments {
    // filled as the object's properties are made, and only read after that
    private val declared = mutableListOf<Argument<*>>()

    /** The arguments' names, as they are declared. */
    val names: List<String> get() = declared.map { it.name }

    /** The JSON Schema of the arguments, as `tools/list` gives it. */
    fun schema(): JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().also { properties -> declared.forEach { properties.add(it.name, it.kind.schema) } })
            val required = declared.filter { it.kind.required }.map { it.name }
            if (required.isNotEmpty()) add("required", required.json())
            addProperty("additionalProperties", false)
        }

    /** Text, which is not blank unless [blank] says that it may be. */
    protected fun text(
        description: String,
        blank: Boolean = false,
    ): RequiredKind<String> =
        kind(
            type = "string",
            takes = if (blank) "text" else "text that is not blank",
            description,
            write = ::JsonPrimitive,
            limits = { if (!blank) addProperty("pattern", "\\S") },
        ) { value ->
            value.string()?.takeIf { blank || it.isNotBlank() }
        }

    /** True or false. */
    protected fun flag(description: String): RequiredKind<Boolean> =
        kind(type = "boolean", takes = "true or false", description, write = ::JsonPrimitive) { value ->
            value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
        }

    /** A list of strings, of at least [min] of them. */
    protected fun strings(
        description: String,
        min: Int = 0,
    ): RequiredKind<List<String>> =
        kind(
            type = "array",
            takes = if (min == 0) "a list of strings" else "a list of at least ${counted(min, "string")}",
            description,
            write = { it.json() },
            limits = {
                add("items", JsonObject().apply { addProperty("type", "string") })
                if (min > 0) addProperty("minItems", min)
            },
        ) { value ->
            (value as? JsonArray)?.map { it.string() ?: return@kind null }?.takeIf { it.size >= min }
        }

    /** A list of objects, whose members [members] declares, and which are read by them as a call's arguments are. */
    protected fun objects(
        members: ToolArguments,
        description: String,
    ): RequiredKind<List<JsonObject>> =
        kind(
            type = "array",
            takes = "a list of objects",
            description,
            write = { items -> JsonArray().also { items.forEach(it::add) } },
            limits = { add("items", members.schema()) },
        ) { value ->
            (value as? JsonArray)?.map { item ->
                (item as? JsonObject)?.also { checkArguments(it, members.names) } ?: return@kind null
            }
        }

    /** An integer from [range], which ends with [Int.MAX_VALUE] for no maximum. */
    protected fun integer(
        range: IntRange,
        description: String,
    ): RequiredKind<Int> =
        kind(
            type = "integer",
            takes = range.words(),
            description,
            write = ::JsonPrimitive,
            limits = {
                addProperty("minimum", range.first)
                if (range.last < Int.MAX_VALUE) addProperty("maximum", range.last)
            },
        ) { value ->
            // a fraction, or a number past an Int's range, is none
            value
                .takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.let { runCatching { it.asBigDecimal.intValueExact() }.getOrNull() }
                ?.takeIf { it in range }
        }

    /** One of the words of [values], which stands for its value. */
    protected fun <T : Any> choice(
        values: Map<String, T>,
        description: String,
    ): RequiredKind<T> =
        kind(
            type = "string",
            takes = "one of ${values.keys.joinToString { "`$it`" }}",
            description,
            write = { value -> JsonPrimitive(values.entries.first { it.value == value }.key) },
            limits = { add("enum", values.keys.toList().json()) },
        ) { value -> value.string()?.let(values::get) }

    /** One of the names of [E]'s values, in lower case. */
    protected inline fun <reified E : Enum<E>> choice(description: String): RequiredKind<E> =
        choice(enumValues<E>().associateBy { it.name.lowercase() }, description)

    protected operator fun <T> ArgumentKind<T>.provideDelegate(
        owner: ToolArguments,
        property: KProperty<*>,
    ): Argument<T> = Argument(property.name, this).also(declared::add)

    /** An argument of JSON [type] within [limits]: [takes] says so to the model, and [read] gives null for any other value. */
    private fun <T : Any> kind(
        type: String,
        takes: String,
        description: String,
        write: (T) -> JsonElement,
        limits: JsonObject.() -> Unit = {},
        read: (JsonElement) -> T?,
    ): RequiredKind<T> {
        val schema =
            JsonObject().apply {
                addProperty("type", type)
                limits()
                addProperty("description", description)
            }
        return RequiredKind(schema, write) { name, value ->
            if (value == null) throw missing(name)
            read(value) ?: throw ToolError("`$name` is $takes, not $value")
        }
    }

    private fun JsonElement.string(): String? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}

/** The arguments of a tool that takes none. */
internal object NoArguments : ToolArguments()

/**
 * What an argument takes: its [schema], whether a call must give it ([required]), the value of a call that does not give
 * it ([fallback]), null for one without a default, and the value that a call gives, or a [ToolError] that names the
 * argument and says what it takes ([read]).
 */
internal open class ArgumentKind<T>(
    val schema: JsonObject,
    val required: Boolean,
    val fallback: T? = null,
    val read: (name: String, value: JsonElement?) -> T,
)

/** What an argument takes that a call must give, unless it is made [optional] or has a [default]; [write] gives a value as JSON. */
internal class RequiredKind<T : Any>(
    schema: JsonObject,
    private val write: (T) -> JsonElement,
    read: (name: String, value: JsonElement?) -> T,
) : ArgumentKind<T>(schema, required = true, read = read) {
    /** The same, null when a call does not give it. */
    fun optional(): ArgumentKind<T?> = ArgumentKind(schema, required = false) { name, value -> value?.let { read(name, it) } }

    /** The same, [value] when a call does not give it, which the schema says too; it must be one that a call could give. */
    fun default(value: T): ArgumentKind<T> {
        val written = write(value)
        val default = read("default", written)
        return ArgumentKind(schema.deepCopy().apply { add("default", written) }, required = false, default) { name, given ->
            if (given == null) default else read(name, given)
        }
    }
}

/** The argument [name] of a tool, as [ToolArguments] declares it. */
internal class Argument<T>(
    val name: String,
    val kind: ArgumentKind<T>,
) {
    operator fun getValue(
        owner: ToolArguments,
        property: KProperty<*>,
    ): Argument<T> = this
}

/** What this object, a call's arguments or an [objects][ToolArguments] item, gives for [argument]; a null is as not given. */
internal operator fun <T> JsonObject.get(argument: Argument<T>): T =
    argument.kind.read(argument.name, get(argument.name)?.takeUnless { it.isJsonNull })

/** What this call gives for [argument]. */
internal operator fun <T> ToolCall.get(argument: Argument<T>): T = arguments[argument]

/** What this call gives for [argument], from [range], which is known only in the call, as the lines of its file are. */
internal operator fun <T : Int?> ToolCall.get(
    argument: Argument<T>,
    range: IntRange,
): T = this[argument].also { if (it != null && it !in range) throw ToolError("`${argument.name}` is ${range.words()}, not $it") }

/** Whether this call gives [argument] another value than its default, which a client may give too, as the schema has it. */
internal fun ToolCall.sets(argument: Argument<*>): Boolean = this[argument] != argument.kind.fallback

/** That a call does not give the argument [name], which it has to. */
internal fun missing(name: String): ToolError = ToolError("`$name` is missing")

private fun IntRange.words(): String = if (last == Int.MAX_VALUE) "an integer of $first or more" else "an integer from $first to $last"
