package org.xvm.lsp.heap

import org.xvm.asm.Component
import org.xvm.asm.ConstantPool
import org.xvm.compiler.Source
import org.xvm.compiler.ast.AstNode
import org.xvm.util.ShallowSizeOf
import java.lang.ref.Reference
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

/**
 * Walks what the server's caches hold, root by root, in the roots' order, and counts each object once, for the first
 * root that reaches it; a later root that reaches it counts a reference into the earlier root's objects, which is what
 * they share. It follows the fields of the server's and the compiler's classes by reflection, and reads the JDK's
 * collections, atomic references and completed futures through their public methods, as the JDK opens no more of its
 * classes; any other JDK object counts with its own fields only. Class objects and enum constants are the program's
 * rather than a cache's and count for no root.
 *
 * Sizes are [ShallowSizeOf]'s estimates: an object's header and fields, aligned to 8 bytes, without the gaps of field
 * layout; a string with its characters, a byte each where all fit in Latin-1; a JDK collection with a table or an
 * array for its elements. The counts are exact.
 *
 * The walk reads the objects as they are, so the caller runs it where nothing changes them, as the server does on its
 * compiler's worker. Its table of the objects it reached takes about [BYTES_PER_OBJECT] bytes each, so it stops once
 * the table holds [limit] objects, which by default half the free heap bounds, and its report says so.
 */
internal class HeapWalk(
    /** The objects that the walk does not enter, unless a root names one: the services that own the caches. */
    boundaries: Collection<Any>,
    /** The most objects that the walk's table holds, the services among them; see [budget]. */
    private val limit: Long = budget(),
) {
    /** Which root's tally holds each object reached so far, or [boundary] for an object the walk does not enter. */
    private val owners = IdentityHashMap<Any, Tally>()
    private val boundary = Tally(HeapRoot("", "", "", emptyList()), -1)
    private val readable = HashMap<Class<*>, List<Field>>()
    private val byClass = HashMap<Class<*>, LongArray>()
    private var reached = 0L

    /** JDK collections that changed while the walk read them, which counts them as far as it got. */
    private var changed = 0

    /** Whether the walk's table reached its [limit], which ends the walk. */
    private var stopped = false

    /** How many objects the walk's table holds, which the [limit] bounds. */
    internal val tracked: Int get() = owners.size

    init {
        boundaries.forEach { owners[it] = boundary }
    }

    /**
     * The report of [roots], in their order, with the caller's [notes] after the walk's own, such as where it ran. A walk
     * is done once: a second would find every object counted.
     */
    fun walk(
        roots: List<HeapRoot>,
        notes: List<String> = emptyList(),
    ): HeapReport {
        check(reached == 0L) { "A heap walk walks once" }
        val tallies = roots.mapIndexed { index, root -> Tally(root, index) }
        tallies.forEach { if (!stopped) walk(it) }
        val lines =
            buildList {
                add("Each object counts once, for the first root below that reaches it; a later root lists its references into it.")
                add("Sizes are estimates (ShallowSizeOf: headers, fields and 8-byte alignment; JDK collections from their element counts).")
                add("Counts are exact. JDK objects other than collections, strings and atomic references count their own fields only.")
                add("Class objects and enum constants count for no root.")
                if (stopped) {
                    add("STOPPED with ${HeapReport.count(owners.size.toLong())} objects in the walk's table, which the free heap bounds;")
                    add("  the roots after the one it stopped in count nothing.")
                }
                if (changed > 0) add("$changed JDK collections changed while the walk read them; they count as far as it got.")
                addAll(notes)
            }
        val top =
            byClass.entries
                .sortedByDescending { it.value[1] }
                .take(TOP_CLASSES)
                .map { (type, tally) -> ClassTally(type.typeName, tally[0], tally[1]) }
        return HeapReport("Heap report: a walk of the language server's caches", lines, tallies.map(Tally::result), top)
    }

    /** Walks one root, until its table is full ([stopped]). */
    private fun walk(tally: Tally) {
        val pending = ArrayDeque<Any>()
        tally.root.objects.filterNotNull().forEach { entry ->
            if (entry is Class<*>) {
                statics(entry).forEach { reach(it, tally, pending) }
            } else {
                // a root may name a boundary, which it then enters
                if (owners[entry] === boundary) owners.remove(entry)
                reach(entry, tally, pending)
            }
        }
        while (pending.isNotEmpty() && !stopped) {
            val next = pending.removeLast()
            val size = size(next)
            reached++
            tally.count(next, size)
            byClass.getOrPut(next.javaClass) { LongArray(2) }.let {
                it[0]++
                it[1] += size
            }
            references(next) { reach(it, tally, pending) }
        }
    }

    private fun reach(
        target: Any,
        tally: Tally,
        pending: ArrayDeque<Any>,
    ) {
        if (target is Class<*> || target is Enum<*>) return
        if (owners.size >= limit && target !in owners) {
            stopped = true
            return
        }
        when (val owner = owners.putIfAbsent(target, tally)) {
            null -> pending.addLast(target)
            tally, boundary -> {}
            else -> tally.share(owner.index)
        }
    }

    /** Calls [each] with each object that [target] refers to, as far as the walk reads it; see the class's comment. */
    private fun references(
        target: Any,
        each: (Any) -> Unit,
    ) {
        val type = target.javaClass
        when {
            target is Array<*> -> target.forEach { it?.let(each) }
            type.isArray || target is Reference<*> || target is ClassLoader || target is Thread -> {}
            opens(type) -> fields(type).forEach { field -> field.get(target)?.let(each) }
            else -> library(target, each)
        }
    }

    /** What a JDK object refers to, through its public methods. */
    private fun library(
        target: Any,
        each: (Any) -> Unit,
    ) {
        try {
            when (target) {
                is Map<*, *> ->
                    target.forEach { (key, value) ->
                        key?.let(each)
                        value?.let(each)
                    }

                is Collection<*> -> target.forEach { it?.let(each) }

                is Map.Entry<*, *> -> listOfNotNull(target.key, target.value).forEach(each)

                is AtomicReference<*> -> target.get()?.let(each)

                is Optional<*> -> if (target.isPresent) each(target.get())

                is CompletableFuture<*> -> if (target.isDone && !target.isCompletedExceptionally) target.join()?.let(each)
            }
        } catch (_: ConcurrentModificationException) {
            changed++
        }
    }

    /** The instance fields of [type] and its superclasses that hold references, where the JDK lets the walk read them. */
    private fun fields(type: Class<*>): List<Field> =
        readable.getOrPut(type) {
            generateSequence(type) { it.superclass }
                .filter(::opens)
                .flatMap { it.declaredFields.asSequence() }
                .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive && it.trySetAccessible() }
                .toList()
        }

    /** The values of [type]'s static fields that hold references, which a root that names a class stands for. */
    private fun statics(type: Class<*>): List<Any> =
        type.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && !it.type.isPrimitive && it.trySetAccessible() }
            .mapNotNull { it.get(null) }

    /** Whether the walk may read the fields of [type]: its module opens its package to the server, as the classpath's does. */
    private fun opens(type: Class<*>): Boolean = type.module.isOpen(type.packageName, HeapWalk::class.java.module)

    /** [target]'s estimated size in bytes; see the class's comment. */
    private fun size(target: Any): Long {
        val own = ShallowSizeOf.`object`(target)
        return when {
            target is String ->
                own +
                    ShallowSizeOf.arrayOf(BYTE, if (target.all { it.code <= LATIN1 }) target.length else target.length * 2)

            target.javaClass.isArray || opens(target.javaClass) -> own

            target is Map<*, *> -> own + table(target.size)

            target is Set<*> -> own + table(target.size)

            target is Collection<*> -> own + ShallowSizeOf.arrayOf(Any::class.java, target.size)

            else -> own
        }
    }

    /** A hash table's estimated size: its array, at three quarters full at most, and a node for each entry. */
    private fun table(entries: Int): Long =
        if (entries == 0) {
            0
        } else {
            ShallowSizeOf.arrayOf(Any::class.java, Integer.highestOneBit((entries / MAX_LOAD).toInt()) * 2) + entries * NODE_BYTES
        }

    /** What one root holds so far. */
    private class Tally(
        val root: HeapRoot,
        val index: Int,
    ) {
        private var objects = 0L
        private var bytes = 0L
        private var pools = 0L
        private var constants = 0L
        private val structures = sortedMapOf<String, Long>()
        private var astNodes = 0L
        private var astTrees = 0L
        private var sources = 0L
        private var byteArrays = 0L
        private var byteArrayBytes = 0L
        private val shares = sortedMapOf<Int, Long>()

        fun count(
            target: Any,
            size: Long,
        ) {
            objects++
            bytes += size
            when (target) {
                is ConstantPool -> {
                    pools++
                    constants += target.size()
                }

                is Component -> structures.merge(target.javaClass.simpleName, 1L, Long::plus)

                is AstNode -> {
                    astNodes++
                    if (target.parent == null) astTrees++
                }

                is Source -> sources++

                is ByteArray -> {
                    byteArrays++
                    byteArrayBytes += size
                }
            }
        }

        fun share(earlier: Int) {
            shares.merge(earlier, 1L, Long::plus)
        }

        fun result() =
            RootTally(
                root.folder,
                root.module,
                root.cache,
                objects,
                bytes,
                pools = pools,
                constants = constants,
                structures = structures.toMap(),
                astNodes = astNodes,
                astTrees = astTrees,
                sources = sources,
                byteArrays = byteArrays,
                byteArrayBytes = byteArrayBytes,
                shares = shares.toMap(),
            )
    }

    companion object {
        /** About what the walk's table takes for each object it reaches, with room for the table to grow. */
        const val BYTES_PER_OBJECT = 48L

        /** The fewest objects that [budget] allows, whatever the free heap. */
        private const val MIN_OBJECTS = 100_000L
        private const val TOP_CLASSES = 15
        private const val LATIN1 = 0xFF

        /** How full a hash table is at most before it grows, as the JDK's maps keep theirs by default. */
        private const val MAX_LOAD = 0.75

        /** A hash map node's size with compressed references: its header, hash, key, value and next. */
        private const val NODE_BYTES = 32L
        private val BYTE: Class<*> = ByteArray::class.java.componentType

        /** The most objects that half the heap that is free now holds the walk's table of. */
        fun budget(): Long {
            val runtime = Runtime.getRuntime()
            val free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            return (free / 2 / BYTES_PER_OBJECT).coerceAtLeast(MIN_OBJECTS)
        }
    }
}
