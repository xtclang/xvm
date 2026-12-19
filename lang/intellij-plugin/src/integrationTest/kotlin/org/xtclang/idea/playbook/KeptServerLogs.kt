package org.xtclang.idea.playbook

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.WatchService
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps every session of a run's server logs, [directory], for the rest of the run, a failed case's too: a server that
 * starts deletes the sessions of all but the newest five that have ended (ServerLogs.prune in the language server), and
 * a run of every case ends dozens of them, but it deletes no session that holds a file which no server writes, as
 * [MARK]. A thread marks each session as it begins, at each event of the directory's watch service, which looks at
 * every session, so that a lost event loses none; [close] ends it, and says how many sessions it kept, and which of
 * them a prune emptied as the thread marked it. A session that it lists but finds deleted, or cannot mark, says so;
 * one that a server deletes before the thread lists it leaves no line.
 */
internal class KeptServerLogs(
    private val directory: Path,
) : AutoCloseable {
    private val service: WatchService = directory.fileSystem.newWatchService()
    private val kept: MutableSet<Path> = ConcurrentHashMap.newKeySet()
    private val thread: Thread

    init {
        try {
            val _ = Files.createDirectories(directory)
            val _ = directory.register(service, ENTRY_CREATE)
        } catch (e: IOException) {
            service.close()
            throw e
        }
        keep()
        thread =
            Thread
                .ofPlatform()
                .daemon()
                .name("kept-server-logs")
                .start(::watch)
    }

    private fun watch() {
        try {
            while (true) {
                val key = service.take()
                val _ = key.pollEvents()
                keep()
                if (!key.reset()) {
                    println("[playbook] the server logs are kept no longer: $directory cannot be watched")
                    return
                }
            }
        } catch (_: ClosedWatchServiceException) {
            // closed: the run has ended
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Marks each session that has no mark yet. */
    private fun keep() {
        val sessions =
            try {
                Files
                    .list(directory)
                    .use { entries ->
                        entries.filter { Files.isDirectory(it, NOFOLLOW_LINKS) && SESSION.matches(it.fileName.toString()) }.toList()
                    }
            } catch (e: IOException) {
                println("[playbook] the server logs in $directory could not be listed: $e")
                return
            } catch (e: UncheckedIOException) {
                println("[playbook] the server logs in $directory could not be listed: $e")
                return
            }
        sessions.forEach { session ->
            try {
                val _ = Files.writeString(session.resolve(MARK), "The playbook keeps every server log of its run.\n", CREATE_NEW, WRITE)
                val _ = kept.add(session)
            } catch (_: FileAlreadyExistsException) {
                val _ = kept.add(session)
            } catch (_: NoSuchFileException) {
                println("[playbook] the server logs of ${session.fileName} were deleted before the playbook could keep them")
            } catch (e: IOException) {
                println("[playbook] the server logs of ${session.fileName} could not be kept: $e")
            }
        }
    }

    override fun close() {
        service.close()
        if (!thread.join(JOIN_LIMIT)) println("[playbook] the keeping of the server logs did not end in $JOIN_LIMIT")
        keep()
        // every server has written its log by now: a session that holds the mark alone lost its logs to a prune
        val emptied =
            kept.filter { session ->
                runCatching {
                    Files.list(session).use { files ->
                        files.allMatch {
                            it.fileName.toString() ==
                                MARK
                        }
                    }
                }.getOrDefault(true)
            }
        println(
            "[playbook] kept the server logs of ${kept.size} sessions in $directory" +
                if (emptied.isEmpty()) {
                    ""
                } else {
                    "; a prune deleted those of ${emptied.joinToString {
                        it.fileName.toString()
                    }} as the playbook marked them"
                },
        )
    }

    private companion object {
        const val MARK = "kept-by-playbook"
        val SESSION = Regex("server-[0-9]+-[0-9]+")
        val JOIN_LIMIT: Duration = Duration.ofMinutes(1)
    }
}
