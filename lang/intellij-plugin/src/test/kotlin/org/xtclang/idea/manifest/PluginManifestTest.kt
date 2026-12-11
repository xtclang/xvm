package org.xtclang.idea.manifest

import com.google.gson.Gson
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.w3c.dom.Element
import org.xtclang.idea.lsp.ECSTASY_PAGES
import org.xtclang.idea.lsp.SETTINGS_PAGES
import org.xvm.lsp.protocol.TestEvent
import java.io.InputStream
import java.net.URI
import java.nio.file.Path
import java.util.jar.JarFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies the rules of META-INF/plugin.xml that IntelliJ reports no breach of, as it shows only in other IDEs, in other
 * LSP4IJ versions or in the Settings dialog: what LSP4IJ registers for TEXT or TextMate only, where the settings pages
 * stand, the plugins it requires, the macOS shortcuts, and the jar of the protocol it shares with the server.
 */
@DisplayName("Plugin manifest (META-INF/plugin.xml)")
class PluginManifestTest {
    private val pluginXml: Element by lazy {
        // Read via openStream() rather than File(uri) so we work both when
        // the resource is loose on disk (build/resources/main/...) and when
        // it ships inside the instrumented plugin JAR on the test classpath
        // — File(URI) throws IllegalArgumentException for jar: URLs.
        val resourceUrl =
            javaClass.classLoader.getResource("META-INF/plugin.xml")
                ?: error("META-INF/plugin.xml not on test classpath")
        DocumentBuilderFactory
            .newInstance()
            .apply { isNamespaceAware = false }
            .newDocumentBuilder()
            .parse(resourceUrl.openStream())
            .documentElement
    }

    @Test
    @DisplayName("registers for Ecstasy what LSP4IJ registers for TEXT or TextMate only, or says why not")
    fun lsp4ijTextFeaturesApplyToEcstasy() {
        // LSP4IJ registers some features only for the TEXT and TextMate languages. An Ecstasy file's PSI is of the
        // Ecstasy language since XtcParserDefinition, so each needs a registration for Ecstasy, with LSP4IJ's class
        // or a class of the plugin's that extends it, unless NOT_FOR_ECSTASY says why not
        val lsp4ij = lsp4ijPluginXml()
        val textOnly = registrations(lsp4ij, "TEXT") + registrations(lsp4ij, "textmate")
        assertThat(textOnly.map { it.first })
            .contains("lang.foldingBuilder", "lang.psiStructureViewFactory", "codeInsight.parameterInfo")
        val ecstasy = registrations(pluginXml, "Ecstasy")
        val missing =
            textOnly
                .filterNot { (tag, theirs) ->
                    tag in NOT_FOR_ECSTASY || ecstasy.any { (ours, by) -> ours == tag && extends(by, theirs) }
                }.toSet()
        assertThat(missing).withFailMessage("plugin.xml registers none of these for Ecstasy: %s", missing).isEmpty()
        assertThat(NOT_FOR_ECSTASY.keys - textOnly.map { it.first }.toSet())
            .withFailMessage("LSP4IJ no longer registers these for TEXT or TextMate; drop their reasons")
            .isEmpty()
    }

    @Test
    @DisplayName("accounts for each LSP4IJ extension whose code acts in TEXT or TextMate files only")
    fun lsp4ijTextChecksAreAccountedFor() {
        // these are registered for every language but act only where LSP4IJ's code finds a TEXT or TextMate file;
        // TEXT_CHECKS says what an Ecstasy file has instead, so one that LSP4IJ renames or adds needs a look
        val elements = lsp4ijPluginXml().getElementsByTagName("*")
        val ids = (0 until elements.length).map { (elements.item(it) as Element).getAttribute("id") }.toSet()
        assertThat(TEXT_CHECKS.keys - ids).withFailMessage("LSP4IJ has none of these extensions any more").isEmpty()
    }

    @Test
    @DisplayName("every settings page stands under Languages & Frameworks | Ecstasy, which links each one")
    fun settingsPagesShareOneNode() {
        val elements = pluginXml.getElementsByTagName("*")
        val pages =
            (0 until elements.length)
                .map { elements.item(it) as Element }
                .filter { it.tagName == "applicationConfigurable" || it.tagName == "projectConfigurable" }
                .filter { it.getAttribute("instance").startsWith("org.xtclang.") }
                .associateBy { it.getAttribute("id") }
        assertThat(pages.getValue("xtc").getAttribute("parentId")).isEqualTo("language")
        // a pointer beside the IDE's build tools leads to the build mode's page
        assertThat(pages.getValue("xtc.build.pointer").getAttribute("parentId")).isEqualTo("build")
        val children = pages.filterKeys { it != "xtc" && it != "xtc.build.pointer" }
        assertThat(children.values.map { it.getAttribute("parentId") }).containsOnly("xtc")
        assertThat(ECSTASY_PAGES.associate { it.id to it.name })
            .isEqualTo(children.mapValues { it.value.getAttribute("displayName") })
        // each page has the words that find it in the Settings dialog's search
        assertThat(SETTINGS_PAGES.associate { it.id to it.name })
            .isEqualTo(pages.mapValues { it.value.getAttribute("displayName") })
    }

    private fun lsp4ijPluginXml(): Element =
        javaClass.classLoader
            .getResources("META-INF/plugin.xml")
            .toList()
            .map { url -> parse(url.openStream()) }
            // the test classpath can hold LSP4IJ's jar more than once
            .first {
                it
                    .getElementsByTagName("id")
                    .item(0)
                    ?.textContent
                    ?.trim() == "com.redhat.devtools.lsp4ij"
            }

    /** Whether the class [ours] is the class [theirs] or extends it. */
    private fun extends(
        ours: String,
        theirs: String,
    ): Boolean = ours == theirs || load(theirs).isAssignableFrom(load(ours))

    private fun load(name: String): Class<*> = Class.forName(name, false, javaClass.classLoader)

    /** The extensions of com.intellij that [root] registers for [language], as their tag and class. */
    private fun registrations(
        root: Element,
        language: String,
    ): Set<Pair<String, String>> {
        val elements = root.getElementsByTagName("*")
        return (0 until elements.length)
            .map { elements.item(it) as Element }
            .filter {
                it.getAttribute("language") == language &&
                    (it.parentNode as? Element)?.getAttribute("defaultExtensionNs") == "com.intellij"
            }.map { it.tagName to it.getAttribute("implementationClass") }
            .toSet()
    }

    private fun parse(input: InputStream): Element =
        input.use {
            DocumentBuilderFactory
                .newInstance()
                .apply { isNamespaceAware = false }
                .newDocumentBuilder()
                .parse(it)
                .documentElement
        }

    @Test
    @DisplayName("requires only plugins that every JetBrains IDE has, so that the Marketplace offers it for all of them")
    fun requiresOnlyPluginsOfEveryIde() {
        val elements = pluginXml.getElementsByTagName("depends")
        val required =
            (0 until elements.length)
                .map { elements.item(it) as Element }
                .filter { it.getAttribute("optional") != "true" }
                .map { it.textContent.trim() }
        // the Marketplace derives the supported products from these: a required com.intellij.modules.java or
        // com.intellij.gradle leaves only IntelliJ IDEA, Android Studio and MPS
        assertThat(required)
            .containsExactlyInAnyOrder(
                "com.intellij.modules.platform",
                "org.jetbrains.plugins.textmate",
                "com.redhat.devtools.lsp4ij",
                "intellij.testRunner.plugin",
            )
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["com.intellij.gradle", "com.intellij.problemsView", "org.editorconfig.editorconfigjetbrains"])
    @DisplayName(
        "depends optionally on IntelliJ's Gradle plugin, which only some IDEs have, its Problems view plugin, whose " +
            "classes Project Errors needs from 2026.3, and its EditorConfig plugin, which a user can disable",
    )
    fun optionalDependency(id: String) {
        val elements = pluginXml.getElementsByTagName("depends")
        val dependency =
            (0 until elements.length)
                .map { elements.item(it) as Element }
                .single { it.textContent.trim() == id }
        assertThat(dependency.getAttribute("optional")).isEqualTo("true")
        val config = dependency.getAttribute("config-file")
        assertThat(javaClass.classLoader.getResource("META-INF/$config")).describedAs(config).isNotNull()
    }

    @Test
    @DisplayName("every default shortcut keeps Control on both macOS keymaps, as VS Code and the docs do")
    fun macShortcutsKeepControl() {
        val elements = pluginXml.getElementsByTagName("action")
        val actions = (0 until elements.length).map { elements.item(it) as Element }
        val checked =
            actions.mapNotNull { action ->
                val shortcuts = action.getElementsByTagName("keyboard-shortcut")
                val byKeymap =
                    (0 until shortcuts.length)
                        .map { shortcuts.item(it) as Element }
                        .associate {
                            it.getAttribute("keymap") to
                                (it.getAttribute("first-keystroke") to it.getAttribute("second-keystroke"))
                        }
                byKeymap["\$default"]?.let { default ->
                    // "Mac OS X 10.5+", the default macOS keymap, otherwise turns $default's ctrl into Command
                    assertThat(byKeymap["Mac OS X"]).describedAs(action.getAttribute("id")).isEqualTo(default)
                    assertThat(byKeymap["Mac OS X 10.5+"]).describedAs(action.getAttribute("id")).isEqualTo(default)
                    action.getAttribute("id")
                }
            }
        assertThat(checked).contains("xtc.selectLanguageAdapter", "xtc.selectBuildMode", "xtc.restartLanguageServer", "xtc.toggleServerLog")
    }

    @Test
    @DisplayName("takes the protocol it shares with the server from a jar of its own, which holds no lsp4j, Gson or Kotlin")
    fun sharedProtocolJar() {
        // the plugin's lib/ has the protocol's jar, as buildPlugin checks; lsp4j and Gson are LSP4IJ's and the IDE's
        val protocol = archive(TestEvent::class.java)
        assertThat(protocol.substringAfterLast('/')).startsWith("protocol-").endsWith(".jar")
        val bundled =
            JarFile(Path.of(URI(protocol.removePrefix("jar:"))).toFile()).use { jar ->
                jar
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { name -> listOf("org/eclipse/lsp4j/", "com/google/gson/", "kotlin/").any { name.startsWith(it) } }
                    .toList()
            }
        assertThat(bundled).isEmpty()
        assertThat(archive(JsonRequest::class.java)).isNotEqualTo(protocol)
        assertThat(archive(Gson::class.java)).isNotEqualTo(protocol)
    }

    /** The jar that [type] was loaded from, as a `jar:` URL: IntelliJ's test class loader gives a class no code source. */
    private fun archive(type: Class<*>): String =
        requireNotNull(type.getResource("${type.simpleName}.class")) { "no class file for $type" }.toString().substringBefore("!/")

    private companion object {
        /** LSP4IJ's registrations for TEXT or TextMate, by tag, that an Ecstasy file needs none of, and why. */
        val NOT_FOR_ECSTASY =
            mapOf(
                "lang.fileViewProviderFactory" to
                    "a file's view provider comes by its file type's language, Ecstasy before and after the PSI, so " +
                    "LSP4IJ's, which splits a file without structure by its semantic tokens, never applied",
            )

        /** LSP4IJ's extensions, by id, that act in TEXT or TextMate files only, and what an Ecstasy file has instead. */
        val TEXT_CHECKS =
            mapOf(
                "LSPEditorImprovementsTypedHandler" to "abstract and TextMate file types only; XtcBraceMatcher",
                "LSPImprovedTextMateNestedBracesTypedHandler" to "TextMate's file type only; XtcEnterAfterUnmatchedBraceHandler",
                "LSPClientSideOnTypeFormattingTypedHandler" to "TextMate's brace pairs only; the server's on-type formatting",
                "LSPEditorImprovementsBackspaceHandler" to "abstract and TextMate file types only; nothing is paired to delete",
                "LSPEditorImprovementsEnterBetweenBracesHandler" to "abstract and TextMate file types only; XtcEnterHandlerDelegate",
                "LSPCompletionContributor" to
                    "outside TEXT and TextMate, a typed prefix is the PSI leaf at the caret, a word by XtcLexer, and " +
                    "the file's words when the server has nothing come by XtcWordCompletionFilter",
                "LSPSemanticTokensHighlightVisitor" to "outside TEXT and TextMate, highlights the file's tokens at once, not by element",
            )
    }
}
