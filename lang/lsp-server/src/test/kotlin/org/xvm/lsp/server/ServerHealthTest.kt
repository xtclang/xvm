package org.xvm.lsp.server

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import ch.qos.logback.classic.Level as LogbackLevel

/** The health rules, fed with figures and times, so that no test depends on a collection or the clock. */
class ServerHealthTest {
    private val logged = mutableListOf<Pair<Boolean, String>>()
    private val events = HealthEvents { warning, text -> logged += warning to text }

    @Test
    fun `a minute in which the server worked is logged with its figures, an idle one is not, and the session at its end`() {
        val lines = mutableListOf<String>()
        val activity = ActivityWatch(ActivityWatch.Sample(0, 0, 0, 0, 0)) { lines += it }
        // an idle minute: half a second of CPU
        activity.window(ActivityWatch.Sample(60_000, 500_000_000, 2, 10, 1), 100 * MB..120 * MB, 2048 * MB)
        assertThat(lines).isEmpty()
        assertThat(activity.latest()).isNull()
        // a busy one: 30 seconds of CPU, half a core
        activity.window(ActivityWatch.Sample(120_000, 30_500_000_000, 14, 810, 15), 610 * MB..1850 * MB, 2048 * MB)
        assertThat(lines).containsExactly(
            "activity in the last 60 s: CPU 30.0 s (50% of a core), 12 collections in 800 ms, " +
                "heap left in use 610 MB to 1850 MB of 2048 MB, 14 requests answered",
        )
        assertThat(activity.latest()).containsEntry("cpuMillis", 30_000L).containsEntry("requests", 14L)
        activity.session(ActivityWatch.Sample(3_720_000, 31_000_000_000, 20, 2_400, 16), 1850 * MB, 2048 * MB)
        assertThat(lines.last()).isEqualTo(
            "session of 1 h 2 min: CPU 31.0 s, 20 collections in 2 s, heap left in use at most 1850 MB of 2048 MB, " +
                "16 requests answered",
        )
    }

    @Test
    fun `the heap warns once on each share of its maximum that the lowest collection of the last minute reaches`() {
        val heap = HeapWatch(events)
        heap.collected(0, 400 * MB, 1000 * MB)
        assertThat(logged).isEmpty()
        heap.collected(1_000, 520 * MB, 1000 * MB)
        // the lowest of the last minute, 400 MB, is below half: one collection's figure is not the live data
        assertThat(logged).isEmpty()
        heap.collected(61_500, 530 * MB, 1000 * MB)
        assertThat(
            logged,
        ).containsExactly(true to "The heap the garbage collections leave in use is at 53% of its maximum: 530 MB of 1000 MB")
        heap.collected(62_000, 560 * MB, 1000 * MB)
        assertThat(logged).hasSize(1)
        heap.collected(130_000, 760 * MB, 1000 * MB)
        assertThat(
            logged.last(),
        ).isEqualTo(true to "The heap the garbage collections leave in use is at 76% of its maximum: 760 MB of 1000 MB")
        assertThat(heap.status())
            .containsEntry("afterLastCollectionBytes", 760 * MB)
            .containsEntry("lowestAfterCollectionBytes", 760 * MB)
            .containsEntry("peakAfterCollectionBytes", 760 * MB)
    }

    @Test
    fun `the heap says once that it is back, ten points below the share it reached`() {
        val heap = HeapWatch(events)
        heap.collected(0, 600 * MB, 1000 * MB)
        heap.collected(61_000, 410 * MB, 1000 * MB)
        assertThat(logged).hasSize(1)
        heap.collected(62_000, 390 * MB, 1000 * MB)
        assertThat(
            logged.last(),
        ).isEqualTo(false to "The heap the garbage collections leave in use is back at 39% of its maximum, below 50%")
        heap.collected(63_000, 380 * MB, 1000 * MB)
        assertThat(logged).hasSize(2)
    }

    @Test
    fun `each warning about the heap, and no recovery, goes to what offers a heap report`() {
        val offered = mutableListOf<String>()
        val heap = HeapWatch(events) { offered += it }
        heap.collected(0, 600 * MB, 1000 * MB)
        heap.collected(61_000, 610 * MB, 1000 * MB)
        heap.collected(62_000, 390 * MB, 1000 * MB)
        assertThat(logged.map { it.second }).hasSize(2)
        assertThat(offered).containsExactly("The heap the garbage collections leave in use is at 60% of its maximum: 600 MB of 1000 MB")
        val growth = HeapWatch(events) { offered += it }
        growth.collected(100_000, 200 * MB, 16_384 * MB)
        growth.collected(161_000, 460 * MB, 16_384 * MB)
        assertThat(offered.last()).isEqualTo("The heap the garbage collections leave in use grew from 200 MB to 460 MB")
    }

    @Test
    fun `the heap warns when what the collections leave has doubled, by 256 MB or more`() {
        val heap = HeapWatch(events)
        val max = 16_384 * MB
        heap.collected(0, 200 * MB, max)
        heap.collected(61_000, 390 * MB, max)
        assertThat(logged).isEmpty()
        heap.collected(122_000, 460 * MB, max)
        assertThat(logged).containsExactly(true to "The heap the garbage collections leave in use grew from 200 MB to 460 MB")
        // from the level it warned at, not again until that has doubled
        heap.collected(183_000, 900 * MB, max)
        assertThat(logged).hasSize(1)
        heap.collected(244_000, 920 * MB, max)
        assertThat(logged.last()).isEqualTo(true to "The heap the garbage collections leave in use grew from 460 MB to 920 MB")
    }

    @Test
    fun `the queue warns once when it backs up, says once that it caught up, and warns of each long job once`() {
        val queue = QueueWatch(events) { _, _ -> }
        val running = listOf("#7 compile file:///A.x")
        queue.check(0, jobs(3), 29_000, 1_000, running)
        assertThat(logged).isEmpty()
        queue.check(5_000, jobs(3), 34_000, 6_000, running)
        assertThat(logged).containsExactly(
            true to "The compile queue is backing up: 3 jobs queued, the oldest for 34 s; running: #7 compile file:///A.x",
        )
        queue.check(10_000, jobs(12), 39_000, 11_000, running)
        assertThat(logged).hasSize(1)
        queue.check(80_000, emptyList(), 0, 0, emptyList())
        assertThat(logged.last()).isEqualTo(
            false to
                "The compile queue has caught up, 1 min 15 s after it began backing up; it held as many as 12 jobs, one of them for 39 s",
        )
        queue.check(85_000, emptyList(), 0, 0, emptyList())
        assertThat(logged).hasSize(2)
        queue.check(90_000, emptyList(), 0, 120_000, listOf("#9 compile ecstasy.x"))
        queue.check(95_000, emptyList(), 0, 125_000, listOf("#9 compile ecstasy.x"))
        assertThat(logged.last()).isEqualTo(true to "A compile job has run for 120 s: #9 compile ecstasy.x")
        assertThat(logged).hasSize(3)
    }

    @Test
    fun `a backed up queue lists its jobs at DEBUG when it warns, and at TRACE at each check whose jobs changed`() {
        val listings = mutableListOf<Pair<Level, String>>()
        val queue = QueueWatch(events) { level, text -> listings += level to text() }
        val running = listOf("#1 compile file:///A.x")
        queue.check(0, jobs(2), 1_000, 1_000, running)
        assertThat(listings).isEmpty()
        queue.check(5_000, jobs(10), 6_000, 6_000, running)
        assertThat(listings).containsExactly(
            Level.DEBUG to
                (
                    listOf("The compile queue's jobs: 1 running, 10 queued, oldest first", "    running #1 compile file:///A.x") +
                        jobs(10).map { "    queued  $it" }
                ).joinToString("\n"),
        )
        // the same jobs, so nothing new to list
        queue.check(10_000, jobs(10), 11_000, 11_000, running)
        assertThat(listings).hasSize(1)
        // #2 left the queue and runs
        queue.check(15_000, jobs(10).drop(1), 16_000, 16_000, listOf("#2 compile file:///M2.x"))
        assertThat(listings.last().first).isEqualTo(Level.TRACE)
        assertThat(listings.last().second.lines())
            .startsWith("The compile queue's jobs: 1 running, 9 queued, oldest first", "    running #2 compile file:///M2.x")
            .doesNotContain("    queued  #2 compile file:///M2.x")
            .hasSize(11)
        queue.check(20_000, emptyList(), 0, 0, emptyList())
        assertThat(listings).hasSize(2)
    }

    @Test
    fun `the server log has the all-clear at WARN, as the warning, and the queue's jobs only at DEBUG and TRACE`() {
        val logger = LoggerFactory.getLogger(ServerHealth::class.java) as Logger
        val levels = mutableListOf<String>()
        val appender =
            object : AppenderBase<ILoggingEvent>() {
                override fun append(event: ILoggingEvent) {
                    levels += event.level.toString()
                }
            }.apply { start() }
        val before = logger.level
        logger.addAppender(appender)
        try {
            fun backUpAndCatchUp() =
                QueueWatch(HealthEvents()).apply {
                    check(0, jobs(10), 1_000, 1_000, emptyList())
                    check(5_000, jobs(10).drop(1), 6_000, 1_000, emptyList())
                    check(10_000, emptyList(), 0, 0, emptyList())
                }
            logger.level = LogbackLevel.INFO
            backUpAndCatchUp()
            assertThat(levels).containsExactly("WARN", "WARN")
            levels.clear()
            logger.level = LogbackLevel.TRACE
            backUpAndCatchUp()
            assertThat(levels).containsExactly("WARN", "DEBUG", "TRACE", "WARN")
        } finally {
            logger.detachAppender(appender)
            appender.stop()
            logger.level = before
        }
    }

    @Test
    fun `the status keeps the latest twenty lines, oldest first`() {
        repeat(25) { events.warn(it * 1_000L, "line $it") }
        val recent = events.recent()
        assertThat(recent).hasSize(20)
        assertThat(
            recent.first(),
        ).containsEntry("text", "line 5").containsEntry("kind", "warning").containsEntry("at", "1970-01-01T00:00:05Z")
        assertThat(recent.last()).containsEntry("text", "line 24")
    }

    private companion object {
        const val MB = 1L shl 20

        /** The labels of [count] queued jobs, oldest first, from #2. */
        fun jobs(count: Int) = (2..count + 1).map { "#$it compile file:///M$it.x" }
    }
}
