package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageType
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.protocol.HeapReportResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** The heap report offered with a warning about the heap, with the client, the report and the clock as stand-ins. */
class HeapReportOfferTest {
    @TempDir
    lateinit var directory: Path

    private val time = TestTimeSource()
    private val asked = mutableListOf<ShowMessageRequestParams>()
    private val answers = mutableListOf<CompletableFuture<MessageActionItem?>>()
    private val reports = mutableListOf<Boolean>()
    private val shown = mutableListOf<String>()
    private var opens = true
    private var connected = true

    private val offer =
        HeapReportOffer(
            ask = { params ->
                if (connected) {
                    asked += params
                    CompletableFuture<MessageActionItem?>().also { answers += it }
                } else {
                    null
                }
            },
            report = { dump ->
                reports += dump
                CompletableFuture.completedFuture(HeapReportResponse(directory.resolve("heap-$dump.txt").toString(), "summary"))
            },
            show = { uri -> opens.also { if (it) shown += uri } },
            time = time,
            executor = { it.run() },
        )

    @Test
    fun `a warning asks once, with both reports, and the report chosen opens in the editor`() {
        offer.warned("The heap the garbage collections leave in use grew from 578 MB to 1254 MB")
        assertThat(asked).hasSize(1)
        assertThat(asked.single().type).isEqualTo(MessageType.Warning)
        assertThat(asked.single().message).isEqualTo(
            "The heap the garbage collections leave in use grew from 578 MB to 1254 MB. " +
                "A heap report shows what the Ecstasy server's caches hold.",
        )
        assertThat(asked.single().actions.map { it.title })
            .containsExactly(HeapReportOffer.REPORT, HeapReportOffer.REPORT_WITH_DUMP)
        answers.single().complete(MessageActionItem(HeapReportOffer.REPORT))
        assertThat(reports).containsExactly(false)
        assertThat(shown).containsExactly(directory.resolve("heap-false.txt").toUri().toString())
    }

    @Test
    fun `the report with a dump is the one with a dump`() {
        offer.warned("grew")
        answers.single().complete(MessageActionItem(HeapReportOffer.REPORT_WITH_DUMP))
        assertThat(reports).containsExactly(true)
        assertThat(shown).containsExactly(directory.resolve("heap-true.txt").toUri().toString())
    }

    @Test
    fun `it asks at most once in ten minutes, and not while the last request is unanswered`() {
        offer.warned("first")
        // unanswered, so not again, even after the interval
        time += HeapReportOffer.INTERVAL
        offer.warned("second")
        assertThat(asked).hasSize(1)
        // dismissed: no report, and the interval runs from the first request
        answers.single().complete(null)
        assertThat(reports).isEmpty()
        offer.warned("third")
        assertThat(asked.map { it.message })
            .hasSize(2)
            .last()
            .asString()
            .startsWith("third.")
        answers.last().complete(null)
        time += HeapReportOffer.INTERVAL - 1.milliseconds
        offer.warned("too soon")
        assertThat(asked).hasSize(2)
    }

    @Test
    fun `without a client it asks nothing, and asks the next time it can`() {
        connected = false
        offer.warned("nobody to ask")
        assertThat(asked).isEmpty()
        connected = true
        time += HeapReportOffer.INTERVAL
        offer.warned("asked")
        assertThat(asked).hasSize(1)
    }

    @Test
    fun `a client that cannot open the report gets it made all the same, and the server logs its path`() {
        opens = false
        offer.warned("grew")
        answers.single().complete(MessageActionItem(HeapReportOffer.REPORT))
        assertThat(reports).containsExactly(false)
        assertThat(shown).isEmpty()
    }
}
