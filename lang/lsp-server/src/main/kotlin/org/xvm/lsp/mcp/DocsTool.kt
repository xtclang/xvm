package org.xvm.lsp.mcp

import org.xvm.asm.ErrorListener
import org.xvm.lsp.model.Diagnostic
import java.util.Locale

/**
 * `xtc_docs`: the Ecstasy documents that the server's jar carries ([TOPICS]), cut into sections, and the compiler's
 * diagnostic codes. With no arguments it lists the topics; with `topic` it gives a document whole, or its contents when
 * it is longer than [SECTIONS_ROOM]; with `query` the sections whose heading or text mention it, best first, as many in
 * full as fit; and with `code` the compiler's message for a diagnostic code, or what one of the language server's own
 * codes ([SERVER_CODES]) means. It needs no language server, so it answers while one still starts.
 */
internal fun docsTool(): McpTool {
    val documents by lazy { TOPICS.map(Topic::load) }
    return workspaceTool(XTC_DOCS, "Ecstasy docs", DESCRIPTION, DocsArguments) { call ->
        val topic = call[topic]
        val query = call[query]?.trim()
        val code = call[code]?.trim()

        // the documents load only for a call that reads them
        fun chosen() = documents.filter { topic == null || it.topic == topic }
        ToolResult.text(
            when {
                code != null && (topic != null || query != null) ->
                    throw ToolError("Give `code` alone; `topic` and `query` are for the documents.")

                code != null -> codeMessage(code)

                query != null -> search(chosen(), topic?.name, query)

                topic != null -> contents(chosen().single())

                else -> topics(documents)
            },
        )
    }
}

/** The files of the topics as resources, `xtc://doc/<topic>`, or `xtc://doc/<topic>/<page>` for a topic of several. */
internal fun docResources(): List<McpResource> =
    TOPICS.flatMap { topic ->
        topic.files.map { file ->
            val page = file.substringAfterLast('/').substringBeforeLast('.')
            val (name, about) =
                if (topic.files.size == 1) {
                    topic.name to topic.about
                } else {
                    "${topic.name}/$page" to "A page of the editors' user guide: ${page.replace('-', ' ')}"
                }
            McpResource("xtc://doc/$name", name, about, if (topic.grammar) "text/plain" else "text/markdown") { document(file) }
        }
    }

/** The text of [file], one of [Topic.files]. */
private fun document(file: String): String =
    Topic::class.java.getResource("$RESOURCES/$file")?.readText() ?: error("The server's jar has no $file, which $XTC_DOCS serves")

/** A document that `topic` names: its [files], repository paths, in reading order, under [RESOURCES] in the jar. */
private class Topic(
    val name: String,
    val about: String,
    val files: List<String>,
    val grammar: Boolean = false,
) {
    fun load(): Document =
        Document(
            this,
            files.flatMap { file ->
                val lines = document(file).lines()
                if (grammar) rules(file, lines) else sections(file, lines)
            },
        )

    /** A Markdown file's sections, one from each heading to the next; a skill's front matter is for its host. */
    private fun sections(
        file: String,
        lines: List<String>,
    ): List<Section> {
        val start = if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---") + 2 else 0
        // whether each line is in a fenced block, where a line that starts with # is code or a shell comment
        val fenced = lines.runningFold(false) { inside, line -> if (line.trimStart().startsWith("```")) !inside else inside }
        val headings =
            (start until lines.size).filterNot { fenced[it] }.mapNotNull { index ->
                HEADING.matchEntire(lines[index])?.destructured?.let { (marks, title) -> Heading(index, marks.length, title.trim()) }
            }
        // each heading's trail: the headings above it, then its own
        val trails =
            headings.runningFold(emptyList<Heading>()) { above, heading -> above.filter { it.level < heading.level } + heading }.drop(1)
        val ends = headings.map(Heading::index).drop(1) + lines.size
        return headings.zip(trails).zip(ends) { (heading, trail), end ->
            val text = lines.subList(heading.index, end).joinToString("\n").trimEnd()
            Section(this, file, trail.map(Heading::title), heading.index + 1, text)
        }
    }

    /**
     * The grammar's rules, each with the comment lines right above it, under the group that the banner above it names
     * (a `#` line, `# name`, then a `#` line).
     */
    private fun rules(
        file: String,
        lines: List<String>,
    ): List<Section> {
        val banners =
            lines.indices.filter { lines[it] == "#" && lines.getOrNull(it + 1)?.startsWith("# ") == true && lines.getOrNull(it + 2) == "#" }
        val bannerLines = banners.flatMap { it..it + 2 }.toSet()
        return lines.indices.mapNotNull { index ->
            RULE.matchEntire(lines[index])?.let { rule ->
                val group = banners.lastOrNull { it < index }?.let { lines[it + 1].removePrefix("# ").trim() } ?: "grammar"
                val comments = (index - 1 downTo 0).takeWhile { lines[it].startsWith("#") && it !in bannerLines }.size
                val end = (index + 1 until lines.size).firstOrNull { !lines[it].goesOnRule() } ?: lines.size
                val text = lines.subList(index - comments, end).joinToString("\n").trimEnd()
                Section(this, file, listOf(group, rule.groupValues[1]), index + 1, text)
            }
        }
    }
}

/** Whether the line goes on a grammar rule: an alternative, which is indented, or a comment among them. */
private fun String.goesOnRule(): Boolean = isNotBlank() && (this[0].isWhitespace() || this[0] == '#')

/** A Markdown heading: its line's [index], its [level], the number of its #s, and its [title]. */
private class Heading(
    val index: Int,
    val level: Int,
    val title: String,
)

/** A topic's sections, in reading order. */
private class Document(
    val topic: Topic,
    val sections: List<Section>,
) {
    val length = sections.sumOf { it.text.length }

    /** How many sections, or for the grammar rules, it has. */
    fun parts(): String = counted(sections.size, if (topic.grammar) "rule" else "section")
}

/**
 * A part of a document: the headings down to its own ([trail]), the [line] it starts at, and its [text], its heading's
 * line included.
 */
private class Section(
    val topic: Topic,
    val file: String,
    val trail: List<String>,
    val line: Int,
    val text: String,
) {
    private val heading = trail.last().lowercase(Locale.ROOT)
    private val lower = text.lowercase(Locale.ROOT)

    /** How well the section answers [phrase], whose [words] it has: its heading first, then its text; null for not at all. */
    fun rank(
        phrase: String,
        words: List<String>,
    ): Rank? =
        when {
            heading == phrase -> Rank(Match.HEADING)
            phrase in heading -> Rank(Match.PHRASE_IN_HEADING)
            words.all { it in heading } -> Rank(Match.WORDS_IN_HEADING)
            phrase in lower -> Rank(Match.PHRASE_IN_TEXT, occurrences(phrase))
            words.all { it in lower } -> Rank(Match.WORDS_IN_TEXT, words.sumOf(::occurrences))
            else -> null
        }

    private fun occurrences(word: String): Int = lower.split(word).size - 1

    /** Where the section is, as a reader finds it: its topic, its file and line, then its headings. */
    val place: String get() = "${topic.name}  $file:$line  ${trail.joinToString(" > ")}"
}

/** How a section matches a query, best first. */
private enum class Match { HEADING, PHRASE_IN_HEADING, WORDS_IN_HEADING, PHRASE_IN_TEXT, WORDS_IN_TEXT }

/**
 * A section's [match] of a query, and within that the occurrences of the query, or of its words, in its text, of which
 * up to [HITS_LIMIT] count.
 */
private class Rank(
    val match: Match,
    occurrences: Int = 0,
) : Comparable<Rank> {
    private val hits = occurrences.coerceAtMost(HITS_LIMIT)

    override fun compareTo(other: Rank): Int = compareValuesBy(this, other, { it.match }, { -it.hits })
}

private fun topics(documents: List<Document>): String =
    buildString {
        append("The Ecstasy docs, by topic. Give `topic` for one's contents, `query` for the sections that mention it, ")
        append("in every topic or in `topic`'s, and `code` for a diagnostic code's message.\n\n")
        documents.forEach { document ->
            val topic = document.topic
            val files =
                topic.files.singleOrNull() ?: (topic.files.first().substringBeforeLast('/') + "/, " + counted(topic.files.size, "page"))
            appendLine("  ${topic.name}  ${topic.about}. $files, ${document.parts()}.")
        }
    }

/** The document whole when it fits; else its headings, or the grammar's rules by group, each with its line. */
private fun contents(document: Document): String {
    val topic = document.topic
    if (document.length <= SECTIONS_ROOM) {
        return "`${topic.name}`: ${topic.about}, whole.\n\n" + document.sections.joinToString("\n\n") { it.text } + "\n"
    }
    return buildString {
        append("Contents of `${topic.name}`, ${document.parts()}. ")
        appendLine("Give `query` with a heading for its section, or with words for the sections that mention them.")
        document.sections.groupBy { it.file }.forEach { (file, sections) ->
            appendLine().appendLine(file)
            if (topic.grammar) {
                sections.groupBy { it.trail.first() }.forEach { (group, rules) ->
                    appendLine("  $group  line ${rules.first().line}: ${rules.joinToString { it.trail.last() }}")
                }
            } else {
                sections.forEach { appendLine("${"  ".repeat(it.trail.size)}${it.trail.last()}  line ${it.line}") }
            }
        }
    }
}

/** The sections of [documents] that mention [query], best first: as many in full as fit, then the rest by place. */
private fun search(
    documents: List<Document>,
    topic: String?,
    query: String,
): String {
    val phrase = query.lowercase(Locale.ROOT)
    // a word of one or two letters is in nearly every heading, so it counts only in the phrase, or when all are so short
    val words = phrase.split(Regex("\\s+")).let { all -> all.filter { it.length > 2 }.ifEmpty { all } }
    val where = if (topic == null) "the docs" else "`$topic`"
    // each section ranked once; a sort that keeps the reading order of a tie
    val matches =
        documents
            .flatMap(Document::sections)
            .mapNotNull { section -> section.rank(phrase, words)?.let { it to section } }
            .sortedBy { it.first }
            .map { it.second }
    if (matches.isEmpty()) return "No section of $where mentions `$query`. $XTC_DOCS with no arguments lists the topics."
    val full = matches.asSequence().map { "\n${it.place}\n\n${it.text}\n" }.fitting(SECTIONS_ROOM, first = true, length = String::length)
    val rest = matches.drop(full.size)
    val verb = if (matches.size == 1) "mentions" else "mention"
    val given =
        when {
            rest.isEmpty() -> "."
            full.size == 1 -> "; the first in full."
            else -> "; the first ${full.size} in full."
        }
    return buildString {
        appendLine("${counted(matches.size, "section")} of $where $verb `$query`, best first$given")
        full.forEach { append(if (it.length > SECTIONS_ROOM) cut(it) else it) }
        if (rest.isNotEmpty()) {
            appendLine().appendLine(
                "Also, each by its topic, place and headings; give its heading as `query`, with its `topic`, for its text:",
            )
            rest.take(ALSO_LIMIT).forEach { appendLine("  ${it.place}") }
            if (rest.size > ALSO_LIMIT) appendLine("  and ${rest.size - ALSO_LIMIT} more; narrow `query`, or give `topic`.")
        }
    }
}

/** [block] cut at its last paragraph within [SECTIONS_ROOM], saying so. */
private fun cut(block: String): String {
    val end = block.lastIndexOf("\n\n", SECTIONS_ROOM).takeIf { it > 0 } ?: SECTIONS_ROOM
    return block.substring(0, end) + "\n\n(Cut at ${end * 100 / block.length}% of the section.)\n"
}

/** The compiler's message for [code], whose `{0}`, `{1}` and on a diagnostic fills in, or what a server code means. */
internal fun codeMessage(code: String): String {
    val key = code.uppercase(Locale.ROOT)
    SERVER_CODES[key]?.let {
        return "$key: $it\n\nThe language server's own code, not the compiler's; the diagnostic's message, which " +
            "$XTC_DIAGNOSTICS or $XTC_BUILD shows, says more.\n"
    }
    val codes = ErrorListener.RESOURCES.keySet()
    if (key !in codes) {
        val near = (codes + SERVER_CODES.keys).filter { it.startsWith(key) }.sorted()
        val families = codes.map { it.substringBefore('-') }.toSortedSet().joinToString()
        throw ToolError(
            "No diagnostic code is `$code`" +
                if (near.isNotEmpty()) {
                    "; those that start so: ${near.take(NEAR_CODES).joinToString()}."
                } else {
                    "; a compiler's code is a family and a number, such as COMPILER-01, of $families, and the language " +
                        "server's own are ${SERVER_CODES.keys.sorted().joinToString()}."
                },
        )
    }
    return "$key: ${ErrorListener.RESOURCES.getString(key)}\n\nThe compiler's message for the code; {0}, {1} and on stand for " +
        "what each diagnostic names, which $XTC_DIAGNOSTICS shows.\n"
}

/** What each of the codes that the language server gives its own problems ([Diagnostic.Codes]) means. */
private val SERVER_CODES =
    mapOf(
        Diagnostic.Codes.ANALYSIS_FAILED to "The analysis of a module failed unexpectedly; the server's log has the cause.",
        Diagnostic.Codes.SOURCE_GRAPH to
            "The workspace's modules do not make a graph that the server can build: they import each other, one module's " +
            "folder holds another's file, or two files declare the same module, which keeps both out of the graph, though " +
            "each is analyzed on its own.",
        Diagnostic.Codes.SOURCE_UNAVAILABLE to "A module's source could not be read.",
        Diagnostic.Codes.DEPENDENCY_FAILED to
            "A module that this one imports has no compiled form, as it does not compile or its source cannot be read, so " +
            "this one is not compiled; the import's own diagnostics say why.",
        Diagnostic.Codes.PROJECT_MODULE to
            "A module's file declares another module than the name that the server has for it, from its build or the " +
            "editor's configuration.",
        Diagnostic.Codes.REPLACED_LIBRARY to
            "A workspace module that replaces a library of the XDK has errors, which the server's own compiler may cause.",
        Diagnostic.Codes.DOCUMENT_OUT_OF_SYNC to "The server could not apply the editor's changes, so its text is not the editor's.",
        Diagnostic.Codes.BUILD_INPUTS_CHANGED to
            "A build stopped, as its modules' files changed on disk while it compiled, every time that it tried.",
    )

/** Where [Topic.files] are in the jar, each under its repository path; lsp-server's build copies them there. */
private const val RESOURCES = "/org/xvm/lsp/mcp/docs"

private val TOPICS =
    listOf(
        Topic(
            "notes",
            "Notes on writing Ecstasy: its idioms, null checks and narrowing, assertions, aggregators, time, doc comments, " +
                "and adding a library to the XDK",
            listOf("doc/llm/ecstasy-skill.md"),
        ),
        Topic(
            "language",
            "The language's design, a draft of 2018: types, classes, services, modules, statements and expressions",
            listOf("doc/x.md"),
        ),
        Topic("grammar", "The language's grammar, rule by rule", listOf("doc/bnf.x"), grammar = true),
        Topic("cli", "The xtc command line: creating, building, running, testing and bundling modules", listOf("doc/xtc-cli.md")),
        Topic(
            "guide",
            "The user guide: editing, refactoring, building, testing and debugging in the IntelliJ plugin and the VS Code " +
                "extension, and coding agents over MCP",
            listOf(
                "getting-started",
                "features",
                "editing-and-navigation",
                "refactoring",
                "building-and-running",
                "testing",
                "debugging",
                "settings-and-troubleshooting",
                "coding-agents",
            ).map { "lang/doc/user-guide/$it.md" },
        ),
    )

private val HEADING = Regex("(#{1,6}) (.+)")
private val RULE = Regex("([A-Za-z][A-Za-z0-9_-]*)\\s*(#.*)?")

private const val ALSO_LIMIT = 20

/** The most occurrences of a query that rank a section, so that the longest sections do not come first for their length. */
private const val HITS_LIMIT = 50

/** The room of the sections given in full: what [TEXT_LIMIT] leaves after the first line and [ALSO_LIMIT] places. */
private const val SECTIONS_ROOM = TEXT_LIMIT - 4_000
private const val NEAR_CODES = 20

private const val DESCRIPTION =
    "The Ecstasy docs and the diagnostic codes: notes on writing Ecstasy, the language's design and grammar, " +
        "the xtc command line, and the editors' user guide. With no arguments, lists the topics. `topic` gives one's " +
        "contents, or the whole of a short one. `query` finds the sections whose heading or text mention its words, best " +
        "first, in every topic or in `topic`'s, and gives as many in full as fit; a section's heading as `query` gives " +
        "that section, and a grammar rule's name that rule. `code`, a diagnostic's code as $XTC_DIAGNOSTICS shows it, " +
        "such as COMPILER-01, gives the compiler's message for it, or what a code of the language server's own, such as " +
        "SOURCE-GRAPH, means. For a declaration of the XDK, use $XTC_SEARCH and $XTC_DESCRIBE."

private object DocsArguments : ToolArguments() {
    val topic by choice(TOPICS.associateBy(Topic::name), "A topic, as $XTC_DOCS with no arguments lists them.").optional()
    val query by text(
        "Words to find in the sections' headings and text, or a section's heading or a grammar rule's name.",
    ).optional()
    val code by text("A diagnostic's code, such as COMPILER-01, alone.").optional()
}
