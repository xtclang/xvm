package org.xvm.lsp.heap

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.testing.awaitCall
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * [HprofHeap] on dumps that are not well formed, written here record by record: each fails at once, with an error that
 * says what is wrong, rather than reading past the file, going round a loop, or answering garbage. And the fields that
 * the analysis reads by name are fields of the classes it names, so that a renamed one fails here rather than zeroing a
 * report's counts.
 */
class HprofHeapTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `a dump with an identifier size other than 4 or 8 is refused`() {
        assertMalformed(Dump(idSize = 3).bytes(), "an identifier size of 3")
    }

    @Test
    fun `a record that runs past the file's end is refused`() {
        val dump = Dump().apply { record(HEAP_DUMP_SEGMENT, ByteArray(SHORT_BODY), declared = SHORT_BODY * 10) }
        assertMalformed(dump.bytes(), "past the file's end")
    }

    @Test
    fun `an array whose length does not fit a Java array is refused`() {
        val dump =
            Dump().apply {
                record(HEAP_DUMP_SEGMENT) {
                    writeByte(PRIMITIVE_ARRAY_DUMP)
                    writeInt(1)
                    writeInt(0)
                    // a length of 2^31, which a signed read takes for a negative one
                    writeInt(Int.MIN_VALUE)
                    writeByte(BYTE_TYPE)
                }
            }
        assertMalformed(dump.bytes(), "an array of 2147483648 elements")
    }

    @Test
    fun `classes whose superclasses form a cycle are refused`() {
        val dump =
            Dump().apply {
                record(HEAP_DUMP_SEGMENT) {
                    classDump(id = 1, superclass = 2)
                    classDump(id = 2, superclass = 1)
                }
            }
        assertMalformed(dump.bytes(), "a superclass cycle")
    }

    @Test
    fun `each field that the analysis reads by name is a field of the class that it names`() {
        (HprofHeap.READ + HprofAnalyzer.READ).forEach { field ->
            assertThat(runCatching { field.owner().getDeclaredField(field.name()) }.getOrNull())
                .describedAs("${field.owner().name}.${field.name()}")
                .isNotNull()
        }
    }

    /** Reads [bytes] as a dump, which must fail at once, bounded against a hang, with an error that says [why]. */
    private fun assertMalformed(
        bytes: ByteArray,
        why: String,
    ) {
        val file = Files.write(directory.resolve("malformed.hprof"), bytes)
        assertThatThrownBy { awaitCall { HprofHeap.read(file, emptySet()).close() } }
            .hasStackTraceContaining("malformed heap dump")
            .hasStackTraceContaining(why)
    }

    /** An HPROF dump, written record by record, with identifiers of [idSize] bytes. */
    private class Dump(
        val idSize: Int = 4,
    ) {
        private val out = ByteArrayOutputStream()

        init {
            DataOutputStream(out).apply {
                write("JAVA PROFILE 1.0.2".toByteArray())
                writeByte(0)
                writeInt(idSize)
                writeLong(0)
            }
        }

        /** A record of [tag] with [body], whose header says [declared] bytes. */
        fun record(
            tag: Int,
            body: ByteArray,
            declared: Int = body.size,
        ) {
            DataOutputStream(out).apply {
                writeByte(tag)
                writeInt(0)
                writeInt(declared)
                write(body)
            }
        }

        /** A record of [tag] whose body [write] writes. */
        fun record(
            tag: Int,
            write: DataOutputStream.() -> Unit,
        ) = record(tag, ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray())

        /** A class without fields, statics or constants, of [id], whose superclass is [superclass]. */
        fun DataOutputStream.classDump(
            id: Int,
            superclass: Int,
        ) {
            writeByte(CLASS_DUMP)
            writeInt(id)
            writeInt(0)
            writeInt(superclass)
            // its class loader, signers, protection domain and two reserved identifiers
            repeat(5) { writeInt(0) }
            writeInt(0)
            // no constants, statics or fields
            repeat(3) { writeShort(0) }
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private companion object {
        const val HEAP_DUMP_SEGMENT = 0x1C
        const val CLASS_DUMP = 0x20
        const val PRIMITIVE_ARRAY_DUMP = 0x23
        const val BYTE_TYPE = 8
        const val SHORT_BODY = 10
    }
}
