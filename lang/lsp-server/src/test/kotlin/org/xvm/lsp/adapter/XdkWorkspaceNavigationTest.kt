package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo.SymbolKind
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks implementations, subtype relationships and call hierarchy across unopened consumers, and the implementations,
 * subtypes and uses of a library's declarations. Closed-file changes must expire old hierarchy handles even without timely
 * watcher delivery.
 */
class XdkWorkspaceNavigationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `unopened consumers contribute implementations subtype edges and selected incoming calls`() {
        val libraryText =
            "module Library { class Base { Int pick(Int value) = value; String pick(String value) = value; } }"
        val library = directory.source("Library", libraryText)
        val consumerText =
            "module Consumer { package lib import Library; class Child extends lib.Base { " +
                "@Override Int pick(Int value) = value + 1; } Int run(lib.Base box) = box.pick(1); }"
        val consumer = directory.source("Consumer", consumerText)
        directory.source("Unrelated", "module Unrelated { class Base { Int pick(Int value) = value; } }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            assertThat(adapter.compile(library, libraryText).diagnostics).isEmpty()
            val type =
                adapter.prepareTypeHierarchy(library, 0, libraryText.indexOf("Base")).single()
            val child = adapter.getSubtypes(type).single()
            assertThat(child.uri).isEqualTo(consumer)
            assertThat(child.name).isEqualTo("Child")
            assertThat(adapter.getSupertypes(child).single().uri).isEqualTo(library)
            assertThat(
                adapter.findImplementation(library, 0, libraryText.indexOf("pick")).map {
                    it.uri
                },
            ).contains(consumer)
                .doesNotContain(directory.resolve("Unrelated.x").toUri().toString())
            val method =
                adapter.prepareCallHierarchy(library, 0, libraryText.indexOf("pick")).single()
            val incoming = adapter.getIncomingCalls(method).single()
            assertThat(incoming.from.uri).isEqualTo(consumer)
            assertThat(incoming.from.name).isEqualTo("run")
            assertThat(
                incoming.fromRanges
                    .single()
                    .start.column,
            ).isEqualTo(consumerText.lastIndexOf("box.pick"))
            assertThat(
                adapter
                    .getOutgoingCalls(incoming.from)
                    .single()
                    .to.uri,
            ).isEqualTo(library)
            val other =
                adapter.prepareCallHierarchy(library, 0, libraryText.lastIndexOf("pick")).single()
            assertThat(adapter.getIncomingCalls(other)).isEmpty()
            assertThat(adapter.findDefinition(consumer, 0, consumerText.lastIndexOf("pick"))!!.uri)
                .isEqualTo(library)
            assertThat(adapter.getCachedResult(consumer)).isNull()
        }
    }

    @Test
    fun `hierarchy handles reject closed file edits without relying on watcher timing`() {
        val libraryText = "module Library { class Base {} }"
        val library = directory.source("Library", libraryText)
        directory.source(
            "Consumer",
            "module Consumer { package lib import Library; class Child extends lib.Base {} }",
        )
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            val alias =
                directory
                    .toFile()
                    .canonicalFile
                    .toURI()
                    .toString() + "./Library.x"
            assertThat(alias).isNotEqualTo(library)
            val item = adapter.prepareTypeHierarchy(alias, 0, libraryText.indexOf("Base")).single()
            assertThat(adapter.getSubtypes(item)).hasSize(1)
            directory.source("Consumer", "module Consumer { package lib import Library; class Child {} }")
            assertThat(adapter.getSubtypes(item)).isEmpty()
            val fresh =
                adapter.prepareTypeHierarchy(library, 0, libraryText.indexOf("Base")).single()
            assertThat(fresh.data).isNotEqualTo(item.data)
            assertThat(adapter.getSubtypes(fresh)).isEmpty()
        }
    }

    @Test
    fun `the names in an import are uses, in the reference list and the reference lens, and references can be asked on them`() {
        val tools = "module Tools { package saws { class Saw { static class Tooth {} static void cut() {} } class Fret extends Saw {} } }"
        directory.source("Tools", tools)
        val text =
            """
            module Shop {
                package kit import Tools;
                import kit.saws.Saw;
                import kit.saws.Saw as Blade;
                import kit.saws.*;
                import kit.saws.Saw.Tooth;
                import kit.saws.Fret.Tooth as Point;
                Saw? one = Null;
                Blade? two = Null;
                Tooth? three = Null;
                import kit.saws.Saw.cut;
                import Blade.Tooth as Edge;
                kit.saws.Saw? four = Null;
                import kit as box;
                box.saws.Saw? five = Null;
            }
            """.trimIndent()
        val shop = directory.source("Shop", text)
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))

            // the uses as line:name, of the name written on this line
            fun uses(
                line: Int,
                name: String,
            ) = adapter.findReferences(shop, line, text.lines()[line].lastIndexOf(name) + 1, false).filter { it.uri == shop }.map {
                "${it.startLine}:${text.lines()[it.startLine].substring(it.startColumn, it.endColumn)}"
            }
            val saw = listOf("2:Saw", "3:Saw", "3:Blade", "5:Saw", "7:Saw", "8:Blade", "10:Saw", "11:Blade", "12:Saw", "14:Saw")
            for ((line, name) in listOf(
                2 to "Saw",
                3 to "Saw",
                3 to "Blade",
                5 to "Saw",
                7 to "Saw",
                8 to "Blade",
                10 to "Saw",
                11 to "Blade",
            )) {
                assertThat(uses(line, name)).describedAs("$line:$name").isEqualTo(saw)
            }
            assertThat(uses(4, "saws")).isEqualTo((2..6).map { "$it:saws" } + listOf("10:saws", "12:saws", "14:saws"))
            // the package's, in imports and types, not the imported module's, which is named once
            val kit = (2..6).map { "$it:kit" } + listOf("10:kit", "12:kit", "13:kit", "13:box", "14:box")
            for ((line, name) in listOf(1 to "kit", 2 to "kit", 12 to "kit", 14 to "box")) {
                assertThat(uses(line, name)).describedAs("$line:$name").isEqualTo(kit)
            }
            assertThat(uses(1, "Tools")).isEqualTo(listOf("1:Tools"))
            assertThat(uses(9, "Tooth")).isEqualTo(listOf("5:Tooth", "6:Tooth", "6:Point", "9:Tooth", "11:Tooth", "11:Edge"))
            // Fret inherits Tooth from Saw
            assertThat(uses(6, "Fret")).isEqualTo(listOf("6:Fret"))
            // an import of a method names all of that name
            assertThat(uses(10, "cut")).isEmpty()

            val library =
                directory
                    .resolve("Tools.x")
                    .toFile()
                    .canonicalFile
                    .toURI()
                    .toString()
            adapter.compile(library, tools)
            val lens = adapter.getCodeLenses(library).first { it.range.start.column == tools.indexOf("Saw {") }
            // and the one in Tools itself, of Fret's extends
            assertThat(lens.command?.title).isEqualTo("${saw.size + 1} references")
        }
    }

    @Test
    fun `a library's type and method lead to what the workspace has of them, also a type that no source names`() {
        val text =
            """
            module App {
                const Rank(Int n);

                service Ticker implements Closeable {
                    @Override void close(Exception? cause = Null) {}
                }

                void stop(Closeable resource) {
                    resource.close();
                }
            }
            """.trimIndent()
        val app = directory.source("App", text)
        // a module that has nothing to do with the other
        val bankText =
            """
            module Bank {
                import ecstasy.mgmt.ResourceProvider;

                service Vault implements ResourceProvider {
                    @Override Supplier getResource(Type type, String name) = "";
                    @Override void close(Exception? cause = Null) {}
                }

                service Safe extends Vault {}
            }
            """.trimIndent()
        val bank = directory.source("Bank", bankText)
        val lines = mapOf(app to text.lines(), bank to bankText.lines())

        fun names(locations: List<Location>) = locations.map { lines.getValue(it.uri)[it.startLine].trim().substringBefore("(") }
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))

            fun declared(name: String): Location = adapter.findLibrarySymbols(name).first { it.qualifiedName.endsWith(name) }.location

            fun implementations(at: Location) = names(adapter.findImplementation(at.uri, at.startLine, at.startColumn))

            fun type(at: Location) = adapter.prepareTypeHierarchy(at.uri, at.startLine, at.startColumn).single()

            // as an editor names it, which opens the source as the server's content and not as a file
            fun shown(at: Location) = at.copy(uri = checkNotNull(adapter.readOnlyDocument(at.uri)).uri)
            val closeable = declared("ecstasy:Closeable")
            val all =
                listOf(
                    "service Ticker implements Closeable {",
                    "service Vault implements ResourceProvider {",
                    "service Safe extends Vault {}",
                )
            assertThat(implementations(closeable)).isEqualTo(all)
            assertThat(implementations(shown(closeable))).isEqualTo(all)
            assertThat(implementations(declared("Closeable.close"))).isEqualTo(List(2) { "@Override void close" })
            // from a name that refers to it, in a library's source too
            val provider = declared("mgmt.ResourceProvider")
            val extended = Files.readAllLines(Path.of(URI(provider.uri)))[provider.startLine + 1]
            assertThat(
                names(adapter.findImplementation(provider.uri, provider.startLine + 1, extended.indexOf("Closeable"))),
            ).isEqualTo(all)
            // no source of the workspace names what makes a const hashable, or the module, which is a const too
            assertThat(implementations(declared("collections.Hashable"))).containsExactly("module App {", "const Rank", "module Bank {")

            // a hierarchy's step is a direct one
            for (at in listOf(closeable, shown(closeable))) {
                val item = type(at)
                assertThat(item.name to item.kind).isEqualTo("Closeable" to SymbolKind.INTERFACE)
                assertThat(adapter.getSubtypes(item).map { it.name to it.uri }).containsExactly("Ticker" to app)
                // the editor hands back the item with its own name of the document
                val again = item.copy(uri = shown(closeable).uri)
                assertThat(adapter.getSubtypes(again).map { it.name to it.uri }).containsExactly("Ticker" to app)
            }
            // and a library's method to its callers there, of a call through the library's type
            val close = declared("Closeable.close")
            for (at in listOf(close, shown(close))) {
                val item = adapter.prepareCallHierarchy(at.uri, at.startLine, at.startColumn).single()
                assertThat(item.name).isEqualTo("close")
                assertThat(adapter.getIncomingCalls(item).map { it.from.name to it.from.uri }).containsExactly("stop" to app)
            }
            val vault = adapter.getSubtypes(type(provider)).single()
            assertThat(vault.name).isEqualTo("Vault")
            assertThat(adapter.getSubtypes(vault).map { it.name to it.uri }).containsExactly("Safe" to bank)

            // content that the server does not know, as of a library it had before, is not a workspace's source at that place
            val unknown = shown(closeable).uri + "x"
            val name = vault.selectionRange.start
            assertThat(adapter.findImplementation(unknown, name.line, name.column)).isEmpty()
            assertThat(adapter.findReferences(unknown, name.line, name.column, true)).isEmpty()
            assertThat(adapter.prepareTypeHierarchy(unknown, name.line, name.column)).isEmpty()

            // the uses, which are listed only while every module that may have one compiles
            for (at in listOf(provider, shown(provider))) {
                assertThat(names(adapter.findReferences(at.uri, at.startLine, at.startColumn, true)))
                    .containsExactly("import ecstasy.mgmt.ResourceProvider;", "service Vault implements ResourceProvider {")
            }
            directory.source("App", text.replace("Int n", "Missing n"))
            assertThat(adapter.findReferences(provider.uri, provider.startLine, provider.startColumn, true)).isEmpty()
        }
    }
}
