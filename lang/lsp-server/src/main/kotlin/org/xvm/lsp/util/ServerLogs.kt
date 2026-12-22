package org.xvm.lsp.util

import ch.qos.logback.core.PropertyDefinerBase
import com.google.gson.GsonBuilder
import org.xvm.lsp.protocol.ServerLaunch
import org.xvm.lsp.protocol.ServerProperties
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedByInterruptException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.jvm.optionals.getOrNull

/**
 * Validated limits for server log rolling and closed-session cleanup. File and total-size limits configure
 * each rolling appender; age also limits its history. Age and session count govern closed-session pruning,
 * which preserves live sessions even when those retention targets are exceeded.
 */
internal data class LogRetention(
    val historyDays: Int = ServerLaunch.logDefault("historyDays"),
    private val maxFileMb: Int = ServerLaunch.logDefault("maxFileMb"),
    val totalSizeMb: Int = ServerLaunch.logDefault("totalSizeMb"),
    val retainedSessions: Int = ServerLaunch.logDefault("retainedSessions"),
) {
    /**
     * The limits by their names, `xtc.logs.<name>`, which [ServerLaunch.logRetention] gives the ranges of. Computed, with no
     * field, so that the service status, which serializes this class, carries the four limits only.
     */
    val values: Map<String, Int>
        get() =
            mapOf(
                "historyDays" to historyDays,
                "maxFileMb" to maxFileMb,
                "totalSizeMb" to totalSizeMb,
                "retainedSessions" to retainedSessions,
            )

    init {
        require(ServerLaunch.logRetentionValid(values)) { "Invalid server log retention limits $values: ${ServerLaunch.logRetentionRule}" }
    }

    companion object {
        fun read(): LogRetention {
            fun value(name: String) = System.getProperty("xtc.logs.$name")?.toIntOrNull() ?: ServerLaunch.logDefault(name)
            return LogRetention(value("historyDays"), value("maxFileMb"), value("totalSizeMb"), value("retainedSessions"))
        }
    }
}

/**
 * A server's hold on its session directory: an OS lock on the session's [NAME], which the system releases when
 * the process ends, however it ends. Pruning takes a session whose lock nobody holds for a closed one, whatever the
 * PID and start time in its name say: the start time of a PID is computed by each JVM, which on Linux reads the
 * boot time once, so after a step of the clock two JVMs disagree about it, and a PID can be reused. The lock is
 * advisory on Linux and macOS, which is enough: every server takes and tests it the same way. A server holds the
 * folder of its library sources' read-only copies the same way, and shares the folder of its bundled libraries with
 * the other servers of its build, for the same cleanup, each by a lock file [beside] the folder.
 */
internal object SessionLock {
    const val NAME = "server.lock"

    /**
     * The lock files that this process holds or shares, or is about to, as [path] names them, which [held] answers for
     * without looking: on Linux and macOS, closing any channel to a file releases the process's locks on it, and a look
     * closes one.
     */
    private val own: MutableSet<Path> = ConcurrentHashMap.newKeySet()

    /**
     * A lock for each [guard] file, by its absolute path, which this process's threads take before its OS lock: the OS
     * lock serializes processes, not the threads of one, where a second thread's attempt on the file fails, and closing
     * its channel then releases the first thread's lock.
     */
    private val guards = ConcurrentHashMap<Path, ReentrantLock>()

    /**
     * The [guard] files, by their absolute paths, that another process held past a wait's limit, as a suspended server
     * does: a use tries such a guard once, and fails at once while that process still holds it, rather than wait the
     * limit again, and the first use that takes it forgets it.
     */
    private val stuck: MutableSet<Path> = ConcurrentHashMap.newKeySet()

    /** [lock] as [own] names it: its real path, which another path to the same file has too, when it exists. */
    private fun path(lock: Path): Path =
        try {
            lock.toRealPath()
        } catch (_: IOException) {
            lock.toAbsolutePath().normalize()
        }

    /**
     * The lock file of a [directory] that other code may read every file of, beside it rather than in it: on Linux and
     * macOS a process that opens and closes a file it holds a lock on, by any channel or stream, releases the lock. A
     * compile does so in the library source copies' folder, whose files it reads to fingerprint a module's resources,
     * which let other servers take a running server's folder for a killed one's and delete it.
     */
    fun beside(directory: Path): Path = directory.resolveSibling("${directory.fileName}.lock")

    /**
     * Locks [lock], by default the directory's [NAME], for the rest of this process, creating the directory and the
     * lock file; null when it cannot. A lock file that cannot be locked, on a file system without locks, is removed,
     * so that pruning judges the session by its name as it does one written before servers took the lock.
     */
    fun hold(
        directory: Path,
        lock: Path = directory.resolve(NAME),
    ): FileLock? =
        try {
            Files.createDirectories(directory)
            val channel = FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS)
            // before the lock, so that no look of another thread's, between the two, closes a channel to it and releases it
            val owned = path(lock)
            // false when another call of this process's noted it first, whose note a failure here must not remove
            val noted = own.add(owned)
            try {
                channel.tryLock().also {
                    if (it == null) {
                        own.remove(owned)
                        channel.close()
                    }
                }
            } catch (failure: IOException) {
                if (noted) own.remove(owned)
                channel.close()
                Files.deleteIfExists(lock)
                throw failure
            }
        } catch (_: IOException) {
            null
        }

    /**
     * Takes a shared lock on [lock] for the rest of this process, creating it, for a directory that servers use
     * together; null when it cannot. [held] is true of the directory while any process holds it.
     */
    fun share(lock: Path): FileLock? =
        try {
            val channel = FileChannel.open(lock, CREATE, READ, WRITE, NOFOLLOW_LINKS)
            // before the lock, as hold does
            val owned = path(lock)
            val noted = own.add(owned)
            try {
                channel.tryLock(0, Long.MAX_VALUE, true).also {
                    if (it == null) {
                        own.remove(owned)
                        channel.close()
                    }
                }
            } catch (failure: IOException) {
                if (noted) own.remove(owned)
                channel.close()
                throw failure
            }
        } catch (_: IOException) {
            null
        }

    /**
     * How long a server waits at a [guard] for another process that holds it: a server holds one for the moments that
     * it makes or deletes a directory of its kind, so only a holder that stopped, as one suspended in a debugger or by
     * SIGSTOP, keeps another waiting that long.
     */
    val LIMIT: Duration = Duration.ofMinutes(2)

    /** How often a [guard] tries its lock again while another process holds it, and how often it says how long it waited. */
    private val POLL: Duration = Duration.ofMillis(100)
    private val NOTICE: Duration = Duration.ofSeconds(10)

    /**
     * Runs [action] holding [file]'s lock, creating the file: the lock that servers make their directories of one kind
     * under, and delete the [unheld] ones, so that no server sees another's directory before that one is held. The
     * threads of this process take it one at a time, by its lock in [guards]; [action] is told whether it holds the
     * lock, which it does not on a file system without locks, where nothing is to be deleted. The call waits at most
     * [limit] in all, for this process's other threads and for another process that holds it, rather than forever on
     * one that never lets go, as a suspended server: the lock is tried again every [POLL], [waiting] hears how long it
     * has waited at each [notice], and once [limit] has passed this fails with why, an [IOException] that names [file].
     * A guard that another process held past a wait's limit fails at once while that process still holds it ([stuck]).
     * An interrupt ends the wait with an [InterruptedIOException], and stays set.
     */
    fun <T> guard(
        file: Path,
        limit: Duration,
        waiting: (Duration) -> Unit,
        notice: Duration = NOTICE,
        action: (guarded: Boolean) -> T,
    ): T {
        val started = System.nanoTime()
        val key = file.toAbsolutePath().normalize()
        val threads = guards.computeIfAbsent(key) { ReentrantLock() }
        take(threads, file, limit)
        try {
            val channel =
                try {
                    FileChannel.open(file, CREATE, WRITE, NOFOLLOW_LINKS)
                } catch (_: IOException) {
                    null
                }
            return channel.use {
                var guarded = attempt(channel, file)
                var noticed = Duration.ZERO
                while (guarded == null) {
                    // one that another process held past an earlier wait's limit is not waited for again while it holds it
                    if (key in stuck) throw IOException(still(file))
                    val waited = Duration.ofNanos(System.nanoTime() - started)
                    if (waited - noticed >= notice) {
                        noticed = waited
                        waiting(waited)
                    }
                    if (waited > limit) {
                        stuck.add(key)
                        throw IOException(locked(file, limit))
                    }
                    interruptible(file) { Thread.sleep(POLL.toMillis()) }
                    guarded = attempt(channel, file)
                }
                stuck.remove(key)
                action(guarded)
            }
        } finally {
            threads.unlock()
        }
    }

    /** Takes [threads], [file]'s lock among this process's threads, within [limit], or fails past it, as [guard] does. */
    private fun take(
        threads: ReentrantLock,
        file: Path,
        limit: Duration,
    ) {
        if (!interruptible(file) { threads.tryLock(limit.toNanos(), NANOSECONDS) }) throw IOException(locked(file, limit))
    }

    /** Why a [guard] of [file] failed at once, as another process still holds it past an earlier wait's limit ([stuck]). */
    private fun still(file: Path) = "$file is still locked by another process, which held it past the limit of an earlier wait"

    /** Why a [guard] of [file] failed once [limit] passed. */
    private fun locked(
        file: Path,
        limit: Duration,
    ) = "$file stayed locked by another process for more than ${limit.toSeconds()} s"

    /** [wait]'s value, or, where it is interrupted, an [InterruptedIOException] that names [file], with the interrupt kept set. */
    private inline fun <T> interruptible(
        file: Path,
        wait: () -> T,
    ): T =
        try {
            wait()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interruption(file, interrupted)
        }

    /** The end of a wait for [file]'s lock that an interrupt, [cause], ended. */
    private fun interruption(
        file: Path,
        cause: Exception,
    ) = InterruptedIOException("Interrupted while waiting for the lock of $file").apply { initCause(cause) }

    /**
     * Tries the lock of [channel], [file]'s: true once it holds it, false where it cannot be held, as without a lock file
     * or on a file system without locks, and null while another process holds it. An interrupt, which closes the
     * channel and stays set, ends the wait, as in [interruptible].
     */
    private fun attempt(
        channel: FileChannel?,
        file: Path,
    ): Boolean? =
        when (channel) {
            null -> false

            else ->
                try {
                    channel.tryLock()?.let { true }
                } catch (interrupted: ClosedByInterruptException) {
                    throw interruption(file, interrupted)
                } catch (_: IOException) {
                    false
                }
        }

    /**
     * The other directories beside [own] whose names match [glob], which the same user owns and whose lock [beside]
     * them no process holds: those of servers that ended. One without that lock file, which a server wrote before
     * servers took it there, is not among them. Asked under the [guard] of their kind, whose holder alone makes one.
     */
    fun unheld(
        own: Path,
        glob: String,
    ): List<Path> =
        try {
            val owner = Files.getOwner(own, NOFOLLOW_LINKS)
            Files.newDirectoryStream(own.parent, glob).use { entries ->
                entries.filter { entry ->
                    entry != own &&
                        Files.isDirectory(entry, NOFOLLOW_LINKS) &&
                        Files.getOwner(entry, NOFOLLOW_LINKS) == owner &&
                        held(entry, beside(entry)) == false
                }
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: UnsupportedOperationException) {
            // a file system without owners
            emptyList()
        }

    /**
     * Whether a process holds the session's lock, [lock], by default its [NAME], or null when the session has no lock
     * file, as one written before servers took it, or its lock cannot be tested. One that this process holds or shares
     * is held without a look ([own]): on Linux and macOS, the look's closing of its channel to the file would release
     * this process's lock, and another process would take the session or directory for an ended one's and delete it, as
     * a second directory of a kind made in one process did to the first ([ProcessDirectories.create]).
     */
    fun held(
        directory: Path,
        lock: Path = directory.resolve(NAME),
    ): Boolean? {
        if (!Files.isRegularFile(lock, NOFOLLOW_LINKS)) return null
        if (path(lock) in own) return true
        return try {
            FileChannel.open(lock, WRITE, NOFOLLOW_LINKS).use { channel ->
                try {
                    channel.tryLock()?.use { false } ?: true
                } catch (_: OverlappingFileLockException) {
                    true
                }
            }
        } catch (_: IOException) {
            null
        }
    }
}

/**
 * Locates, prunes and exports this server's logs and execution traces. Each process gets its own
 * session directory; concurrent servers share only the root and the lock used for pruning.
 *
 * Cleanup removes closed sessions only when every entry is a recognized regular log file or the session's
 * [SessionLock]. Unknown files, symlinks and live servers keep a directory intact. Export reads bounded tails
 * from the current session and configured trace directory, so a support bundle cannot grow with the log files.
 */
internal object ServerLogs {
    val process = TraceProcessId().propertyValue
    val root: Path =
        Path.of(
            System.getProperty(
                ServerProperties.LOGS_DIRECTORY,
            ) ?: System.getenv("XTC_LSP_LOG_DIR") ?: "${System.getProperty("user.home")}/.xtc/logs/lsp",
        )
    val directory: Path = root.resolve("server-$process")

    // this process's lock on its session, held while it runs; the reference keeps its channel open
    @Suppress("unused")
    private val session: FileLock? = SessionLock.hold(directory)
    private val traceDirectory: Path =
        Path.of(System.getProperty(ServerProperties.TRACE_DIRECTORY) ?: System.getenv("XTC_LSP_TRACE_DIR") ?: directory.toString())
    val retention = LogRetention.read()
    private val sessionName = Regex("server-([0-9]+)-([0-9]+)")

    /** The server's logs and traces, which a support bundle takes ([export]) and a closed session's cleanup deletes. */
    private val logName = Regex("server(?:\\.[0-9.-]+)?\\.log|lsp-trace-[0-9.-]+\\.jsonl")

    /** A heap report's file (`xtc/heapReport`), which a closed session's cleanup deletes with the logs; no bundle takes it. */
    private val reportName = Regex("heap-report-[0-9-]+\\.txt")

    /**
     * A heap dump of `xtc/heapReport`, or its analysis' scratch file: large, and holding source text, so no bundle takes
     * it, and the cleanup deletes a closed session's at once, whatever the retention keeps of the session's logs.
     */
    private val dumpName = Regex("heap-[0-9-]+\\.(?:hprof|analysis)")

    /**
     * What servers wrote straight into `~/.xtc/logs` before each had a session directory: the server's log, the debug
     * adapter's and the trace, each also rolled, as `lsp-server.2026-11-30.0.log`.
     */
    private val oldLogName =
        Regex(
            "(?:lsp|dap)-server(?:\\.[0-9]{4}-[0-9]{2}-[0-9]{2}\\.[0-9]+)?\\.log" +
                "|lsp-trace-[0-9]+-[0-9]+(?:\\.[0-9]{4}-[0-9]{2}-[0-9]{2}\\.[0-9]+)?\\.jsonl",
        )
    private const val FILE_LIMIT = 512 * 1024
    private const val EXPORT_LIMIT = 4 * 1024 * 1024

    fun status(): Map<String, Any> =
        mapOf(
            "directory" to directory.toString(),
            "traceDirectory" to traceDirectory.toString(),
            "retention" to retention,
            "exportLimitBytes" to EXPORT_LIMIT,
            "exportFileLimitBytes" to FILE_LIMIT,
        )

    /**
     * Removes expired or excess closed sessions and returns the number deleted. A held retention lock
     * makes this call a no-op. A session whose [SessionLock] a process holds is kept, and so is this
     * process's own; a session without a lock file is judged by [active], from its name's PID and start
     * time: a live PID with that start time, or an unknown one, keeps it.
     */
    fun prune(
        root: Path = this.root,
        policy: LogRetention = retention,
        now: Instant = Instant.now(),
        active: (Long, Long) -> Boolean = ::isActive,
    ): Int {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return 0
        return FileChannel.open(root.resolve(".retention.lock"), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock =
                try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
            lock?.use { pruneClosed(root, policy, now, active) } ?: 0
        }
    }

    private fun pruneClosed(
        root: Path,
        policy: LogRetention,
        now: Instant,
        active: (Long, Long) -> Boolean,
    ): Int {
        val candidates =
            Files
                .list(root)
                .use { paths -> paths.filter { Files.isDirectory(it, NOFOLLOW_LINKS) }.toList() }
                .asSequence()
                .mapNotNull { path -> sessionName.matchEntire(path.fileName.toString())?.let { path to it } }
                .filter { (path, name) ->
                    val pid = name.groupValues[1].toLongOrNull()
                    val started = name.groupValues[2].toLongOrNull()
                    // this process's own session is live, and testing its lock would release it
                    pid != null && pid > 0 && started != null && path != directory &&
                        !(SessionLock.held(path) ?: active(pid, started))
                }.onEach { (path, _) -> deleteDumps(path) }
                .map { (path, _) -> path to Files.list(path).use { files -> files.toList() } }
                .filter { (_, files) ->
                    files.all { Files.isRegularFile(it, NOFOLLOW_LINKS) && ownFile(it.fileName.toString()) }
                }.map { (path, files) ->
                    Triple(
                        path,
                        files,
                        (
                            files.map { Files.getLastModifiedTime(it).toInstant() } +
                                Files.getLastModifiedTime(path).toInstant()
                        ).max(),
                    )
                }.sortedByDescending { it.third }
                .toList()
        return candidates
            .filterIndexed { index, candidate ->
                index >= policy.retainedSessions ||
                    candidate.third.isBefore(now.minusSeconds(policy.historyDays * 86400L))
            }.count { (path, files, _) ->
                files.forEach(Files::deleteIfExists)
                Files.deleteIfExists(path)
            }
    }

    /**
     * Deletes the files in [directory], `~/.xtc/logs`, that servers wrote there before each had a session directory
     * ([oldLogName]), which no retention deletes, and returns the number deleted. Nothing else there is deleted, and
     * nothing at all while [directory] is the trace directory, where this server's own trace has such a name.
     */
    fun pruneOld(directory: Path = Path.of(System.getProperty("user.home"), ".xtc", "logs")): Int {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS) ||
            directory.toAbsolutePath().normalize() == traceDirectory.toAbsolutePath().normalize()
        ) {
            return 0
        }
        return Files
            .list(directory)
            .use { paths ->
                paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) && oldLogName.matches(it.fileName.toString()) }.toList()
            }.count {
                try {
                    Files.deleteIfExists(it)
                } catch (_: IOException) {
                    // an old server that still writes it, on Windows; the next server's start tries again
                    false
                }
            }
    }

    /** Whether a session's file of this [name] is one that a server writes, which a closed session's cleanup deletes. */
    private fun ownFile(name: String): Boolean =
        logName.matches(name) || reportName.matches(name) || dumpName.matches(name) || name == SessionLock.NAME

    /** Deletes the heap dumps of the closed [session] now: each is as large as a server's heap was. */
    private fun deleteDumps(session: Path) {
        Files
            .list(session)
            .use { files -> files.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) && dumpName.matches(it.fileName.toString()) }.toList() }
            .forEach {
                try {
                    Files.deleteIfExists(it)
                } catch (_: IOException) {
                    // another server's cleanup, or the user, may have it; the next cleanup tries again
                }
            }
    }

    private fun isActive(
        pid: Long,
        started: Long,
    ): Boolean {
        val process = ProcessHandle.of(pid).getOrNull() ?: return false
        if (!process.isAlive) return false
        val actualStart = process.info().startInstant().getOrNull()
        return actualStart == null || actualStart.toEpochMilli() == started
    }

    /** Packages recent log tails and the supplied service status as a bounded, base64-encoded ZIP. */
    fun export(status: Map<String, Any?>): Map<String, String> {
        val files =
            listOf(directory, traceDirectory)
                .asSequence()
                .distinct()
                .filter { Files.isDirectory(it, NOFOLLOW_LINKS) }
                .flatMap { path -> Files.list(path).use { stream -> stream.filter { exported(path, it) }.toList() } }
                .mapNotNull { file -> modified(file)?.let { file to it } }
                .sortedByDescending { it.second }
                .map { it.first }
                .take(EXPORT_LIMIT / FILE_LIMIT)
                .toList()
        return archive(files, status)
    }

    /** Whether a support bundle takes [file] of directory [path]: the session's logs, or this process's traces. */
    private fun exported(
        path: Path,
        file: Path,
    ): Boolean {
        val name = file.fileName.toString()
        return Files.isRegularFile(file, NOFOLLOW_LINKS) &&
            if (path == directory) logName.matches(name) else name.startsWith("lsp-trace-$process") && name.endsWith(".jsonl")
    }

    /** When [file] was last changed, in milliseconds, or null when it is gone, as one that a cleanup deleted meanwhile. */
    private fun modified(file: Path): Long? =
        try {
            Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis()
        } catch (_: NoSuchFileException) {
            null
        }

    internal fun archive(
        files: List<Path>,
        status: Map<String, Any?>,
    ): Map<String, String> {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val included =
                files.take(EXPORT_LIMIT / FILE_LIMIT).mapIndexedNotNull { index, path ->
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@mapIndexedNotNull null
                    // a file that a cleanup deletes as the bundle is made is left out
                    val opened =
                        try {
                            Files.newByteChannel(path, setOf(READ, NOFOLLOW_LINKS))
                        } catch (_: NoSuchFileException) {
                            return@mapIndexedNotNull null
                        }
                    // Read at most one tail, even when a producer continues appending during export.
                    val entry =
                        opened.use { channel ->
                            val size = channel.size()
                            val bytes = ByteBuffer.allocate(minOf(size, FILE_LIMIT.toLong()).toInt())
                            channel.position((size - FILE_LIMIT).coerceAtLeast(0))
                            while (bytes.hasRemaining() && channel.read(bytes) >= 0) { /* bounded snapshot */ }
                            val name = "$index-${path.fileName}"
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(bytes.array(), 0, bytes.position())
                            zip.closeEntry()
                            mapOf(
                                "entry" to name,
                                "originalBytes" to size,
                                "includedBytes" to bytes.position(),
                                "truncated" to (size > bytes.position()),
                            )
                        }
                    entry
                }
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                GsonBuilder()
                    .setPrettyPrinting()
                    .create()
                    .toJson(
                        mapOf(
                            "schemaVersion" to 1,
                            "createdAt" to Instant.now().toString(),
                            "service" to status,
                            "files" to included,
                            "scope" to
                                "Recent server logs and execution traces; IDE protocol consoles are separate. Each file is a bounded tail and may start mid-line.",
                        ),
                    ).toByteArray(),
            )
            zip.closeEntry()
        }
        return mapOf("fileName" to "ecstasy-server-$process.zip", "base64" to Base64.getEncoder().encodeToString(output.toByteArray()))
    }
}

/** Logback evaluates this before opening either process-owned rolling appender. */
class ServerLogDirectory : PropertyDefinerBase() {
    override fun getPropertyValue(): String = ServerLogs.directory.toString()
}

/**
 * Logback evaluates this for each rolling limit that its `<define>` names in `<limit>`, such as `maxFileMb`: the value of
 * the server's checked [LogRetention].
 */
class ServerLogLimit : PropertyDefinerBase() {
    /** The name of the limit, which logback sets from the `<limit>` element. */
    var limit: String = ""

    override fun getPropertyValue(): String =
        ServerLogs.retention.values
            .getValue(limit)
            .toString()
}
