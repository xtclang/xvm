package org.xtclang.idea.playbook.probe

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Ends the driven IDE once its UI thread is frozen, as by a deadlock, which it does not leave by itself. A call of the
 * driver that waits for that thread has no limit of its own: it would hold the run until the machine's limit ended
 * both, without the run's reports. Once the IDE is gone the call fails, and with it the run.
 *
 * The IDE watches itself, because the driver makes one call at a time and that call is the one that waits.
 */
object UiThread {
    /** How long the language servers have to give their threads before the IDE ends without them. */
    private const val SERVER_DUMP_MILLIS = 60_000L

    /**
     * Ends the IDE when its UI thread has not run an empty event within [HANG_SECONDS], after writing to the file
     * [dump] what the threads do. The event runs under an open dialog too.
     */
    @JvmStatic
    fun endOnceFrozen(dump: String) {
        val _ =
            thread(isDaemon = true, name = "frozen UI thread watch") {
                do {
                    Thread.sleep(1_000)
                    val ran = CountDownLatch(1)
                    SwingUtilities.invokeLater(ran::countDown)
                } while (ran.await(HANG_SECONDS, TimeUnit.SECONDS))
                try {
                    writeThreads(Path.of(dump))
                } finally {
                    Runtime.getRuntime().halt(1)
                }
            }
    }

    /** Writes the threads of the IDE, with their locks and any deadlock among them, and then those of its language servers. */
    private fun writeThreads(dump: Path) {
        // first, as the file says that the IDE froze also when the JVM does not survive its own thread dump, as on macOS 27
        Files.writeString(dump, "The UI thread ran nothing for $HANG_LIMIT\n== IDE\n")
        Files.writeString(dump, "${MemoryUi.diagnostic("threadPrint", "-l")}\n", StandardOpenOption.APPEND)
        thread(isDaemon = true) {
            MemoryUi.servers().forEach { server ->
                val threads = MemoryUi.jcmd(server.pid(), "Thread.print", "-l")
                Files.writeString(dump, "== language server, pid ${server.pid()}\n$threads\n", StandardOpenOption.APPEND)
            }
        }.join(SERVER_DUMP_MILLIS)
    }
}
