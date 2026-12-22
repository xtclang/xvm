package org.xvm.lsp.util

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.mock
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.xvm.testing.awaited
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.FileSystem
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.spi.FileSystemProvider
import java.time.Instant
import java.util.Base64
import java.util.zip.ZipInputStream

/**
 * Exercises session pruning and bounded support archives using real temporary files. Live processes, foreign
 * entries and symlinks must remain untouched, and invalid retention limits must fail before cleanup. A live
 * server is one that holds its session's lock, which a [SessionOwner] in a process of its own does here.
 */
class ServerLogsTest {
    @TempDir lateinit var root: Path

    @Test fun `pruning keeps live processes and foreign files while bounding closed sessions and age`() {
        val now = Instant.parse("2026-10-06T12:00:00Z")

        fun session(
            id: Int,
            ageDays: Long,
            file: String = "server.log",
        ): Path {
            val path = Files.createDirectory(root.resolve("server-$id-1"))
            val time = FileTime.from(now.minusSeconds(ageDays * 86400))
            Files.writeString(path.resolve(file), "retained log")
            Files.setLastModifiedTime(path.resolve(file), time)
            Files.setLastModifiedTime(path, time)
            return path
        }
        val live = session(1, 60)
        val newest = session(2, 0)
        val older = session(3, 1)
        val expired = session(4, 30)
        // a foreign file keeps the session whole, its server's log too, as the playbooks' mark keeps a run's logs
        val foreign = session(5, 60, "unrelated.txt")
        Files.writeString(foreign.resolve("server.log"), "retained log")
        val target = Files.createDirectory(root.resolve("unrelated"))
        Files.createSymbolicLink(root.resolve("server-6-1"), target)
        assertThat(ServerLogs.prune(root, LogRetention(retainedSessions = 1), now) { pid, _ -> pid == 1L }).isEqualTo(2)
        assertThat(live).exists()
        assertThat(newest).exists()
        assertThat(foreign.resolve("server.log")).exists()
        assertThat(target).exists()
        assertThat(older).doesNotExist()
        assertThat(expired).doesNotExist()
    }

    @Test fun `the logs that servers wrote before session directories go, and nothing else beside them`() {
        val old =
            listOf(
                "lsp-server.log",
                "lsp-server.2026-05-22.0.log",
                "dap-server.log",
                "dap-server.2026-10-26.1.log",
                "lsp-trace-4458-1790595825269.jsonl",
                "lsp-trace-93992-1790696578559.2026-09-29.3.jsonl",
            )
        val kept = listOf("server.log", "lsp-server.log.txt", "notes.jsonl", "lsp-trace-x.jsonl")
        (old + kept).forEach { Files.writeString(root.resolve(it), "log") }
        val later = Files.createDirectory(root.resolve("lsp"))
        Files.writeString(later.resolve("lsp-server.log"), "a session's")
        Files.createSymbolicLink(root.resolve("lsp-server.2026-05-23.0.log"), root.resolve("server.log"))
        assertThat(ServerLogs.pruneOld(root)).isEqualTo(old.size)
        assertThat(Files.list(root).use { paths -> paths.map { it.fileName.toString() }.toList() })
            .containsExactlyInAnyOrderElementsOf(kept + "lsp" + "lsp-server.2026-05-23.0.log")
        assertThat(later.resolve("lsp-server.log")).exists()
        // where traces are written, this server's own has such a name
        val trace = Files.createDirectories(ServerLogs.directory).resolve("lsp-trace-1-2.jsonl")
        Files.writeString(trace, "this server's")
        try {
            assertThat(ServerLogs.pruneOld(ServerLogs.directory)).isZero()
            assertThat(trace).exists()
        } finally {
            Files.deleteIfExists(trace)
        }
    }

    @Test fun `pruning keeps a live server's session whatever start time its name has`() {
        val now = Instant.parse("2026-10-06T12:00:00Z")
        Owner("hold").use { owner ->
            // the owner's JVM named its session from the start it computed for itself; this JVM, after a step of
            // the clock, computes another for the owner's PID, as a playbook run's two JVMs did, 5,328 s apart
            val process = owner.process
            val started = process.info().startInstant().orElseThrow()
            val session = Files.createDirectory(root.resolve("server-${process.pid()}-${started.toEpochMilli() + 5_328_000}"))
            Files.writeString(session.resolve("server.log"), "live log")
            // the owner answers once it holds the session
            owner.reply(session.toString())
            age(session, now.minusSeconds(60 * 86400))
            assertThat(ServerLogs.prune(root, LogRetention(historyDays = 1), now)).isZero()
            assertThat(session.resolve("server.log")).exists()
        }
    }

    @Test fun `pruning removes a session whose lock no process holds, whatever its name's PID and start time say`() {
        val now = Instant.parse("2026-10-06T12:00:00Z")
        val session = Files.createDirectory(root.resolve("server-7-1"))
        Files.writeString(session.resolve("server.log"), "closed log")
        // a server that ended left its lock file, and the system released its lock
        Files.createFile(session.resolve(SessionLock.NAME))
        age(session, now.minusSeconds(60 * 86400))
        // the PID is live with that start time, as a reused one, or one another JVM computes, can be
        assertThat(ServerLogs.prune(root, LogRetention(historyDays = 1), now) { _, _ -> true }).isEqualTo(1)
        assertThat(session).doesNotExist()
    }

    @Test fun `a directory that servers share is held while any of them runs, and one nobody holds is unheld`() {
        val own = Files.createDirectory(root.resolve("xtc-lsp-xdk-1"))
        val shared = Files.createDirectory(root.resolve("xtc-lsp-xdk-2"))
        // a server of another build ended, and the system released its lock
        val ended = Files.createDirectory(root.resolve("xtc-lsp-xdk-3")).also { Files.createFile(SessionLock.beside(it)) }
        // a server wrote it before servers took the lock, so it is never unheld
        Files.createDirectory(root.resolve("xtc-lsp-xdk-4"))
        Owner("share").use { first ->
            Owner("share").use { second ->
                assertThat(first.reply(shared.toString())).isEqualTo("true")
                assertThat(second.reply(shared.toString())).describedAs("Servers of one build share it").isEqualTo("true")
                assertThat(SessionLock.unheld(own, "xtc-lsp-xdk-*")).containsExactly(ended)
            }
            assertThat(SessionLock.unheld(own, "xtc-lsp-xdk-*")).describedAs("One server still holds it").containsExactly(ended)
        }
        assertThat(SessionLock.unheld(own, "xtc-lsp-xdk-*")).containsExactlyInAnyOrder(shared, ended)
    }

    @Test fun `a server's pruning keeps its own session locked`() {
        Owner("server").use { owner ->
            val session = Path.of(owner.reply())
            assertThat(session.parent).isEqualTo(root)
            assertThat(SessionLock.held(session)).isTrue()
        }
    }

    @Test fun `a failed take of a lock that this process holds leaves it held for other processes`() {
        val session = root.resolve("server-8-1")
        val lock = checkNotNull(SessionLock.hold(session))
        try {
            // another call's take of the same lock file fails, as on a file system without locks: the lock stays this
            //  process's, which held must answer for without a look, as the look's closing of its channel releases it
            val unlockable = unlockable(session.resolve(SessionLock.NAME))
            assertThat(SessionLock.hold(session, unlockable)).isNull()
            assertThat(SessionLock.held(session)).isTrue()
            Owner("hold").use { owner ->
                val taken = owner.reply(session.toString())
                assertThat(taken).describedAs("Another process takes the lock after a failed hold").isEqualTo("false")
            }
            assertThat(SessionLock.share(unlockable)).isNull()
            assertThat(SessionLock.held(session)).isTrue()
            Owner("hold").use { owner ->
                val taken = owner.reply(session.toString())
                assertThat(taken).describedAs("Another process takes the lock after a failed share").isEqualTo("false")
            }
        } finally {
            lock.channel().close()
        }
    }

    @Test fun `exports bounded tails with a manifest and excludes symlinks`() {
        val log = root.resolve("server.log")
        Files.writeString(log, "a".repeat(600_000) + "END")
        val secret = root.resolve("other.txt").also { Files.writeString(it, "outside input") }
        val link = root.resolve("linked.log").also { Files.createSymbolicLink(it, secret) }
        val archive = ServerLogs.archive(listOf(log, link), mapOf("pid" to 42))
        val contents =
            ZipInputStream(ByteArrayInputStream(Base64.getDecoder().decode(archive.getValue("base64")))).use { zip ->
                buildMap { generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readBytes()) } }
            }
        assertThat(contents.keys).containsExactly("0-server.log", "manifest.json")
        assertThat(contents.getValue("0-server.log").size).isEqualTo(512 * 1024)
        assertThat(String(contents.getValue("0-server.log"))).endsWith("END")
        val manifest = JsonParser.parseString(String(contents.getValue("manifest.json"))).asJsonObject
        assertThat(
            manifest["files"]
                .asJsonArray
                .single()
                .asJsonObject["truncated"]
                .asBoolean,
        ).isTrue()
        assertThat(manifest["service"].asJsonObject["pid"].asInt).isEqualTo(42)
    }

    @Test fun `a support bundle takes the logs, and neither a heap dump, its analysis nor a heap report`() {
        val session = Files.createDirectories(ServerLogs.directory)
        val written =
            listOf("heap-20990101-000000-000-1.hprof", "heap-20990101-000000-000-1.analysis", "heap-report-20990101-000000-000-1.txt")
                .map { Files.writeString(session.resolve(it), "the sources' text, as a dump holds it") }
        try {
            val archive = ServerLogs.export(mapOf("pid" to 42))
            val entries =
                ZipInputStream(ByteArrayInputStream(Base64.getDecoder().decode(archive.getValue("base64")))).use { zip ->
                    generateSequence { zip.nextEntry }.map { it.name }.toList()
                }
            assertThat(entries).contains("manifest.json").noneMatch { it.contains("heap-") }
        } finally {
            written.forEach(Files::deleteIfExists)
        }
    }

    @Test fun `a file that is gone when the bundle reads it is left out, and the bundle is made`() {
        val log = root.resolve("server.log").also { Files.writeString(it, "kept") }
        val archive = ServerLogs.archive(listOf(vanishing(), log), mapOf("pid" to 42))
        val contents =
            ZipInputStream(ByteArrayInputStream(Base64.getDecoder().decode(archive.getValue("base64")))).use { zip ->
                generateSequence { zip.nextEntry }.map { it.name }.toList()
            }
        assertThat(contents).containsExactly("1-server.log", "manifest.json")
    }

    @Test fun `pruning deletes a closed session's heap dumps at once, and keeps its logs as long as retention does`() {
        val now = Instant.parse("2026-10-06T12:00:00Z")
        val session = Files.createDirectory(root.resolve("server-9-1"))
        val log = Files.writeString(session.resolve("server.log"), "recent")
        val dumps = listOf("heap-20261006-115900-000-1.hprof", "heap-20261006-115900-000-1.analysis").map { session.resolve(it) }
        dumps.forEach { Files.writeString(it, "a dump") }
        val report = Files.writeString(session.resolve("heap-report-20261006-115900-000-1.txt"), "a report")
        age(session, now)

        assertThat(ServerLogs.prune(root, LogRetention(historyDays = 1), now) { _, _ -> false }).isZero()
        assertThat(dumps).allMatch { Files.notExists(it) }
        assertThat(log).exists()
        assertThat(report).exists()
    }

    @Test fun `retention rejects impossible limits`() {
        assertThatThrownBy { LogRetention(totalSizeMb = 1) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { LogRetention(historyDays = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { LogRetention(retainedSessions = 0) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test fun `the status carries the four retention limits and nothing else`() {
        assertThat(
            Gson()
                .toJsonTree(LogRetention(2, 1, 3, 2))
                .asJsonObject
                .entrySet()
                .associate { (key, value) -> key to value.asInt },
        ).isEqualTo(mapOf("historyDays" to 2, "maxFileMb" to 1, "totalSizeMb" to 3, "retainedSessions" to 2))
    }

    /** Dates a session's files and directory [time], so that only its liveness keeps it from expiring. */
    private fun age(
        session: Path,
        time: Instant,
    ) {
        Files.list(session).use { files -> files.forEach { Files.setLastModifiedTime(it, FileTime.from(time)) } }
        Files.setLastModifiedTime(session, FileTime.from(time))
    }

    /** A path to [lock], whose channels fail to take a lock, as on a file system without locks. */
    private fun unlockable(lock: Path): Path {
        val channel = mock(FileChannel::class.java, answer { if (it.method.name == "tryLock") throw IOException("No locks") else null })
        val provider = mock(FileSystemProvider::class.java, answer { if (it.method.name == "newFileChannel") channel else null })
        val fileSystem = mock(FileSystem::class.java, answer { if (it.method.name == "provider") provider else null })
        val real = lock.toRealPath()
        return mock(
            Path::class.java,
            answer {
                when (it.method.name) {
                    "getFileSystem" -> fileSystem
                    "toRealPath" -> real
                    else -> null
                }
            },
        )
    }

    /** A path to a regular file that is gone when it is opened, as one that a cleanup deletes as the bundle is made. */
    private fun vanishing(): Path {
        val attributes = mock(BasicFileAttributes::class.java, answer { if (it.method.name == "isRegularFile") true else null })
        val provider =
            mock(
                FileSystemProvider::class.java,
                answer {
                    when (it.method.name) {
                        "readAttributes", "readAttributesIfExists" -> attributes
                        "newByteChannel" -> throw NoSuchFileException("gone.log")
                        else -> null
                    }
                },
            )
        val fileSystem = mock(FileSystem::class.java, answer { if (it.method.name == "provider") provider else null })
        return mock(Path::class.java, answer { if (it.method.name == "getFileSystem") fileSystem else null })
    }

    /** Answers by [answer], or as a mock does by default where it answers null. */
    private fun answer(answer: (InvocationOnMock) -> Any?): Answer<Any?> = Answer { answer(it) ?: RETURNS_DEFAULTS.answer(it) }

    /** A [SessionOwner] in a process of its own, whose log root is [root], until its input ends. */
    private inner class Owner(
        mode: String,
    ) : AutoCloseable {
        val process: Process = SessionOwner.start(mode, "-Dxtc.logs.directory=$root")
        private val input = process.outputWriter()
        private val output = process.inputReader()

        /** Sends [line], when there is one, and returns the owner's next line. */
        fun reply(line: String? = null): String {
            line?.let {
                input.write("$it\n")
                input.flush()
            }
            return checkNotNull(output.readLine()) { "Session owner ${process.pid()} ended" }
        }

        override fun close() {
            input.close()
            if (!process.awaited()) process.destroyForcibly()
            output.close()
        }
    }
}
