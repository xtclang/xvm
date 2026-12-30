package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.api.EmbeddingSupport
import org.xvm.lsp.adapter.xdk.CompilerHooks
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Challenges renames with capture, overload and named-argument cases. Successful recompilation is necessary
 * but insufficient: every surviving binding must retain its intended identity.
 */
class XdkRenameTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `local rename preserves captures and shadowed lambda parameters`() {
        val text =
            "module Rename { Int run() { Int local = 1; function Int() f = () -> local; " +
                "function Int(Int) g = (Int local) -> local; return f() + g(2); } }"
        withCompiled(URI, text) { adapter ->
            val edit = requireNotNull(adapter.rename(URI, 0, text.indexOf("local"), "renamed"))
            assertThat(edit.versioned).isTrue()
            val changed = apply(text, edit.changes.getValue(URI))
            assertThat(changed)
                .contains("Int renamed = 1", "f = () -> renamed", "(Int local) -> local")
            assertThat(adapter.getCachedResult(URI)?.success).isTrue()
            assertThat(adapter.prepareRename(URI, 0, text.indexOf("local"))?.placeholder)
                .isEqualTo("local")
            assertThat(adapter.compile(URI, changed).success).isTrue()
        }
    }

    @Test
    fun `successful compilation alone does not allow capturing an untouched property`() {
        val text =
            "module Rename { Int value = 10; Int run() { Int local = 1; return local + value; } }"
        withCompiled(URI, text) { adapter ->
            assertThat(adapter.rename(URI, 0, text.indexOf("local"), "value")).isNull()
            assertThat(adapter.getCachedResult(URI)?.diagnostics).isEmpty()
        }
    }

    @Test
    fun `private parameter rename covers reordered named defaults and generic visible indices`() {
        val text =
            "module Rename { private <T> T pick(T input, Int count = 1) = input; String run() = pick(count = 2, input = \"yes\"); }"
        withCompiled(URI, text) { adapter ->
            val edit = requireNotNull(adapter.rename(URI, 0, text.lastIndexOf("input"), "value"))
            assertThat(edit.changes.getValue(URI)).hasSize(3)
            val changed = apply(text, edit.changes.getValue(URI))
            assertThat(changed).contains("T value", "= value", "value = \"yes\"")
            assertThat(adapter.compile(URI, changed).success).isTrue()
        }
    }

    @Test
    fun `overloaded parameter labels only edit the selected private method`() {
        val text =
            "module Rename { private Int pick(Int input) = input; private String pick(String input) = input; " +
                "Int run() = pick(input = 1); String text() = pick(input = \"one\"); }"
        withCompiled(URI, text) { adapter ->
            val edit = requireNotNull(adapter.rename(URI, 0, text.indexOf("input"), "number"))
            val changed = apply(text, edit.changes.getValue(URI))
            assertThat(changed)
                .contains(
                    "Int number) = number",
                    "pick(number = 1)",
                    "String input) = input",
                    "pick(input = \"one\")",
                )
            assertThat(adapter.compile(URI, changed).success).isTrue()
        }
    }

    @Test
    fun `public contracts require a configured project`() {
        val text =
            "module Rename { class Item(Int value) {} " +
                "Int run(Int input) { function Int(Int) f = (Int argument) -> argument; return f(input); } }"
        withCompiled(URI, text) { adapter ->
            for (name in listOf("Item", "value", "run", "input")) {
                assertThat(adapter.prepareRename(URI, 0, text.indexOf(name)))
                    .describedAs(name)
                    .isNull()
                assertThat(adapter.rename(URI, 0, text.indexOf(name), "other"))
                    .describedAs(name)
                    .isNull()
            }
        }
    }

    @Test
    fun `private parameter rename preserves positional method value calls`() {
        val text =
            "module Rename { private Int pick(Int input) = input; Int run() { function Int(Int) f = &pick; return f(1); } }"
        withCompiled(URI, text) { adapter ->
            val edit = requireNotNull(adapter.rename(URI, 0, text.indexOf("input"), "value"))
            assertThat(apply(text, edit.changes.getValue(URI)))
                .isEqualTo(text.replace("input", "value"))
        }
    }

    @Test
    fun `collisions keywords and non-identifiers produce no edits or live diagnostics`() {
        val text =
            "module Rename { Int run() { Int local = 1; Int other = 2; return local + other; } }"
        withCompiled(URI, text) { adapter ->
            for (name in listOf("other", "return", "", "two words", "x.y", "x/*comment*/")) {
                assertThat(adapter.rename(URI, 0, text.indexOf("local"), name))
                    .describedAs(name)
                    .isNull()
            }
            assertThat(adapter.getCachedResult(URI)?.diagnostics).isEmpty()
        }
    }

    @Test
    fun `UTF16 positions and CRLF newlines survive a longer name`() {
        val text =
            "module Rename {\r\n    Int run() { String emoji = \"🙂\"; Int local = 1; return local; }\r\n}"
        withCompiled(URI, text) { adapter ->
            val column = text.lines()[1].indexOf("local")
            val edit = requireNotNull(adapter.rename(URI, 1, column, "longerName"))
            val changed = apply(text, edit.changes.getValue(URI))
            assertThat(changed).contains("Int longerName = 1", "return longerName;")
            assertThat(adapter.compile(URI, changed).success).isTrue()
        }
    }

    @Test
    fun `rename in a closed member uses the whole module and rejects changed disk membership`() {
        directory = directory.toRealPath()
        val root = directory.resolve("Rename.x").toFile()
        val member = directory.resolve("Rename/Child.x").toFile()
        val text = "module Rename {}"
        val child =
            "class Child { private Int pick(Int input) = input; Int run() = pick(input = 1); }"
        root.writeText(text)
        member.parentFile.mkdirs()
        member.writeText(child)
        val uri = root.toURI().toString()
        XdkAdapter().use { adapter ->
            val compilation = adapter.compile(uri, text)
            assertThat(compilation.diagnostics).isEmpty()
            val edit =
                requireNotNull(
                    adapter.rename(member.toURI().toString(), 0, child.indexOf("input"), "value"),
                )
            assertThat(edit.changes.keys).containsExactly(member.toURI().toString())
            assertThat(apply(child, edit.changes.getValue(member.toURI().toString())))
                .contains("value = 1")
            assertThat(member.readText()).isEqualTo(child)
            member.writeText("\n$child")
            // the proof finds the closed member changed on disk, which no watcher said: overtaken, not refused
            assertThatThrownBy { adapter.rename(member.toURI().toString(), 0, child.indexOf("input"), "value") }
                .rootCause()
                .isInstanceOf(RenameOvertaken::class.java)
            // the module analyzed again, as a watcher's event has it, the rename is proven of the member as it now is
            adapter.didChangeWatchedFile(member.toURI().toString(), 2)
            assertThat(adapter.compile(uri, text).diagnostics).isEmpty()
            assertThat(adapter.rename(member.toURI().toString(), 1, child.indexOf("input"), "value")?.changes?.keys)
                .containsExactly(member.toURI().toString())
        }
    }

    @Test
    fun `a rename that its proof refuses in a closed member changed on disk is overtaken, not refused`() {
        directory = directory.toRealPath()
        val root = directory.resolve("Rename.x").toFile()
        val member = directory.resolve("Rename/Child.x").toFile()
        val text = "module Rename {}"
        // input renamed to other would read the parameter where the property is read: the proof refuses it
        val child = "class Child { Int other = 2; private Int pick(Int input) = input + other; Int run() = pick(1); }"
        root.writeText(text)
        member.parentFile.mkdirs()
        member.writeText(child)
        val uri = member.toURI().toString()
        XdkAdapter().use { adapter ->
            assertThat(adapter.compile(root.toURI().toString(), text).diagnostics).isEmpty()
            assertThat(adapter.rename(uri, 0, child.indexOf("input"), "other")).isNull()
            member.writeText("\n$child")
            // the proof refuses the old snapshot of a member that changed on disk, which no watcher said: overtaken
            assertThatThrownBy { adapter.rename(uri, 0, child.indexOf("input"), "other") }
                .rootCause()
                .isInstanceOf(RenameOvertaken::class.java)
        }
    }

    @Test
    fun `editing or closing the module cancels a blocked rename proof`() {
        for (close in listOf(false, true)) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val attempts = AtomicInteger()
            val adapter =
                XdkAdapter(
                    CompilerHooks(
                        compileSource = { source, _, errors ->
                            if (attempts.incrementAndGet() == 2) {
                                entered.countDown()
                                check(release.awaited())
                            }
                            EmbeddingSupport.instance().compileModule(source, null, errors)
                        },
                    ),
                )
            val text = "module Rename { Int run() { Int local = 1; return local; } }"
            try {
                CompilerTestSupport.configure()
                assertThat(adapter.compile(URI, text).success).isTrue()
                val result = adapter.renameAsync(URI, 0, text.indexOf("local"), "value")
                assertThat(entered.awaited()).isTrue()
                if (close) adapter.closeDocument(URI) else adapter.compileAsync(URI, "\n$text")
                assertThat(result.isCancelled).isTrue()
            } finally {
                release.countDown()
                adapter.close()
            }
        }
    }

    @Test
    fun `a cancel of a rename proposal outside a project query reaches its proof`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val attempts = AtomicInteger()
        val adapter =
            XdkAdapter(
                CompilerHooks(
                    compileSource = { source, _, errors ->
                        // the first compile analyzes the module, the second is the proof's of its sources before the edit
                        if (attempts.incrementAndGet() == 2) {
                            entered.countDown()
                            check(release.awaited())
                        }
                        EmbeddingSupport.instance().compileModule(source, null, errors)
                    },
                ),
            )
        val text = "module Rename { Int run() { Int local = 1; return local; } }"
        try {
            CompilerTestSupport.configure()
            assertThat(adapter.compile(URI, text).success).isTrue()
            val proposal = adapter.renameProposalAsync(URI, 0, text.indexOf("local"), "value")
            assertThat(entered.awaited()).isTrue()
            assertThat(proposal.cancel(false)).isTrue()
            release.countDown()
            // the compiler's one worker compiles Other once the proof has ended: after the compile it was in, as the
            // cancel reached it, where it would otherwise go on to compile the sources after the edit first
            assertThat(adapter.compileAsync(OTHER, "module Other {}").awaited().success).isTrue()
            assertThat(attempts.get()).isEqualTo(3)
        } finally {
            release.countDown()
            adapter.close()
        }
    }

    private companion object {
        const val URI = "file:///Rename.x"
        const val OTHER = "file:///Other.x"
    }
}
