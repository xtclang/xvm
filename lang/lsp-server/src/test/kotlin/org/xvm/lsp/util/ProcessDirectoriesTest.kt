package org.xvm.lsp.util

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.locks.ReentrantLock

/**
 * Checks the cleanup of the directories a server process owns in this user's temporary root ([UserTemporary]), such
 * as its read-only copies of library sources: it deletes its own when its JVM exits, and those of servers that were
 * killed. A running server is one that holds its directory's lock, which a [SessionOwner] in a process of its own does
 * here. The directories that the cases make are of kinds of their own, by this JVM, as a server deletes only in the
 * root, which every test JVM of this user's shares.
 */
class ProcessDirectoriesTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `a directory is deleted with the read-only files in it, and not what a link in it names`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "links")
        val copies = copies("${ABANDONED}1").also { Files.createFile(SessionLock.beside(it)) }
        // links in it to a folder and a file outside the root, which a delete that followed them would empty
        val kept = Files.writeString(Files.createDirectory(directory.resolve("kept")).resolve("kept.txt"), "kept")
        Files.createSymbolicLink(copies.resolve("folder"), kept.parent)
        Files.createSymbolicLink(copies.resolve("file"), kept)
        assertThat(ProcessDirectories.delete(copies)).isTrue()
        assertThat(copies).doesNotExist()
        assertThat(SessionLock.beside(copies)).doesNotExist()
        assertThat(kept).hasContent("kept")
    }

    @Test
    fun `a path is held by a directory of a kind only where the directory is named as a server names it`() {
        val root =
            UserTemporary.current
                .root()
                .toFile()
                .canonicalFile
                .toPath()
        val made = root.resolve("xtc-library-sources-5366563676160639398")
        assertThat(ProcessDirectories.holder(made.resolve("ecstasy/collections/Array.x"), PREFIX)).isEqualTo(made)
        // a user's folder whose name only starts with the prefix, or is the prefix alone, is not one
        assertThat(ProcessDirectories.holder(root.resolve("xtc-library-sources-myapp/App.x"), PREFIX)).isNull()
        assertThat(ProcessDirectories.holder(root.resolve("xtc-library-sources-/App.x"), PREFIX)).isNull()
        // nor is the directory itself, a folder of that name below another folder, or one in the temporary directory itself
        assertThat(ProcessDirectories.holder(made, PREFIX)).isNull()
        assertThat(ProcessDirectories.holder(directory.resolve("xtc-library-sources-1/App.x"), PREFIX)).isNull()
        assertThat(ProcessDirectories.holder(root.resolveSibling("xtc-library-sources-1/App.x"), PREFIX)).isNull()
    }

    @Test
    fun `a directory stays held for other processes when its process makes another of its kind`() {
        // in this user's temporary root, where a server makes its own, under a prefix of this test's
        val first = ProcessDirectories.create(HELD)
        try {
            assertThat(lockable(first)).describedAs("Another process takes the first directory's lock").isFalse()
            // the second's cleanup asks about the directories of its kind, the first among them: a look at the first's lock
            //  that closed its channel to the lock file would release this process's lock on it, and a server that makes
            //  a directory of the kind next would delete it, as test JVMs running beside each other did
            val second = ProcessDirectories.create(HELD)
            try {
                assertThat(lockable(first)).describedAs("Another process takes the first directory's lock").isFalse()
                assertThat(lockable(second)).describedAs("Another process takes the second directory's lock").isFalse()
            } finally {
                ProcessDirectories.delete(second)
            }
        } finally {
            ProcessDirectories.delete(first)
        }
    }

    @Test
    fun `two threads making directories of a kind at once delete none of them, and every lock stays held`() {
        // the first, alone, loads the code that the threads run, so that a thread that waits in it waits for the guard
        val made = ConcurrentLinkedQueue(listOf(ProcessDirectories.create(CONCURRENT)))
        val failures = ConcurrentLinkedQueue<Throwable>()
        val makers =
            List(2) {
                Thread.ofPlatform().unstarted {
                    runCatching { repeat(ROUNDS) { made.add(ProcessDirectories.create(CONCURRENT)) } }.onFailure(failures::add)
                }
            }
        // another server holds the kind's guard, so that the two threads come to it at once
        val guard = SessionOwner.guarding(UserTemporary.current.root().resolve(".${CONCURRENT}lock"))
        try {
            makers.forEach(Thread::start)
            // the thread that takes the kind's lock in this process waits for the guard, and the other for that lock;
            //  without it, the other's attempt at the guard failed, as the first's lock was this process's, and it made its
            //  directories unguarded, which the closing of its channel to the guard file had released
            awaitUntil("a thread waits at the kind's guard for the other, or ends") {
                makers.any { maker ->
                    !maker.isAlive ||
                        maker.stackTrace.any { it.className == ReentrantLock::class.java.name && it.methodName == "tryLock" }
                }
            }
            assertThat(made).describedAs("Directories made while another process holds the kind's guard").hasSize(1)
            guard.outputStream.close()
            makers.forEach { it.awaited() }
            assertThat(failures).isEmpty()
            assertThat(made).hasSize(1 + 2 * ROUNDS).allMatch { Files.isDirectory(it) && Files.isRegularFile(SessionLock.beside(it)) }
            assertThat(lockable(made.toList())).describedAs("Another process takes a directory's lock").containsOnly(false)
        } finally {
            guard.outputStream.close()
            if (!guard.awaited()) guard.destroyForcibly()
            makers.filter { it.state != Thread.State.NEW }.forEach { it.awaited() }
            made.forEach(ProcessDirectories::delete)
        }
    }

    @Test
    fun `a guard another process holds ends a wait at its limit or an interrupt, with why, then at once beside it and after it`() {
        val file = UserTemporary.current.root().resolve(".${BOUNDED}lock")
        val guard = SessionOwner.guarding(file)
        val still = "$file is still locked by another process, which held it past the limit of an earlier wait"
        try {
            // an interrupt ends a wait, with why, and stays set
            val polls = ConcurrentLinkedQueue<Duration>()
            val interrupted = CompletableFuture<Pair<Throwable?, Boolean>>()
            val waiter =
                Thread.ofPlatform().start {
                    val failure = runCatching { SessionLock.guard(file, Duration.ofDays(1), polls::add, notice = Duration.ZERO) {} }
                    interrupted.complete(failure.exceptionOrNull() to Thread.currentThread().isInterrupted)
                }
            awaitUntil("the wait polls the guard") { polls.isNotEmpty() }
            waiter.interrupt()
            val (failure, set) = interrupted.awaited()
            assertThat(failure)
                .isInstanceOf(InterruptedIOException::class.java)
                .hasMessage("Interrupted while waiting for the lock of $file")
            assertThat(set).describedAs("The interrupt stays set").isTrue()
            // a process that never lets go, as a suspended server, fails the wait rather than hang it; the wait is heard
            //  until then, at each notice, here at each try
            val waits = ConcurrentLinkedQueue<Duration>()
            val first = CompletableFuture<Throwable?>()
            Thread.ofPlatform().start {
                first.complete(runCatching { SessionLock.guard(file, LIMIT, waits::add, notice = Duration.ZERO) {} }.exceptionOrNull())
            }
            awaitUntil("the first wait polls the guard") { waits.isNotEmpty() }
            // a wait beside it, as another request's for the same folder, waits for it, within its own limit, and then
            //  fails at once, without a wait of its own, rather than one limit after the other
            val later = ConcurrentLinkedQueue<Duration>()
            assertThatThrownBy { SessionLock.guard(file, Duration.ofDays(1), later::add, notice = Duration.ZERO) {} }
                .isInstanceOf(IOException::class.java)
                .hasMessage(still)
            assertThat(first.awaited())
                .isInstanceOf(IOException::class.java)
                .hasMessage("$file stayed locked by another process for more than 1 s")
            assertThat(waits.toList()).isSorted()
            assertThat(waits.last()).isGreaterThan(LIMIT)
            // and so does each use after it while that process holds it, the making of a directory of the kind too
            assertThatThrownBy { ProcessDirectories.create(BOUNDED) }.isInstanceOf(IOException::class.java).hasMessage(still)
            assertThat(later).isEmpty()
            // once it lets go, the guard is taken at once, and the directory made
            guard.outputStream.close()
            assertThat(guard.awaited()).isTrue()
            assertThat(SessionLock.guard(file, Duration.ofDays(1), later::add, notice = Duration.ZERO) { guarded -> guarded }).isTrue()
            assertThat(later).isEmpty()
            val made = ProcessDirectories.create(BOUNDED)
            assertThat(made).isDirectory()
            ProcessDirectories.delete(made)
        } finally {
            guard.outputStream.close()
            if (!guard.awaited()) guard.destroyForcibly()
            Files.deleteIfExists(file)
        }
    }

    /** A [SessionOwner] in a process of its own, in [mode], until its input ends. */
    private fun owner(mode: String): Process = SessionOwner.start(mode)

    /** Whether a [SessionOwner] in a process of its own can take [directory]'s lock beside it, as a server that deletes it does. */
    private fun lockable(directory: Path): Boolean = lockable(listOf(directory)).single()

    /** Whether a [SessionOwner] in a process of its own can take each of [directories]' locks beside them. */
    private fun lockable(directories: List<Path>): List<Boolean> {
        val owner = owner("processes")
        try {
            owner.outputWriter().apply {
                directories.forEach { write("$it\n") }
                write("\n")
                flush()
            }
            return directories.map { owner.inputReader().readLine() == "true" }
        } finally {
            owner.outputStream.close()
            if (!owner.awaited()) owner.destroyForcibly()
        }
    }

    @Test
    fun `a server deletes the directories of a server that was killed, not those of a running or an older server`() {
        val own = copies("${ABANDONED}1")
        val lock = SessionLock.hold(own, SessionLock.beside(own))
        // the system released the killed server's lock, and left its lock file
        val killed = copies("${ABANDONED}2").also { Files.createFile(SessionLock.beside(it)) }
        // an older server took no lock beside it
        val older = copies("${ABANDONED}3").also { Files.createFile(it.resolve(SessionLock.NAME)) }
        // which reads every file in its directory once it holds it, as a compile fingerprinting resources does: had
        // the lock been in the directory, that would have released it
        val running = copies("${ABANDONED}4")
        val owner = owner("process")
        try {
            owner.outputWriter().apply {
                write("$running\n")
                flush()
            }
            assertThat(owner.inputReader().readLine()).describedAs("The other process holds its directory").isEqualTo("true")

            ProcessDirectories.deleteAbandoned(own, ABANDONED)

            assertThat(killed).doesNotExist()
            assertThat(SessionLock.beside(killed)).doesNotExist()
            assertThat(listOf(own, older, running)).allMatch { Files.isRegularFile(it.resolve(COLLECTION)) }
        } finally {
            owner.outputStream.close()
            if (!owner.awaited()) owner.destroyForcibly()
            lock?.channel()?.close()
            listOf(own, older, running).forEach(ProcessDirectories::delete)
        }
    }

    /** A directory of copies in this user's temporary root, as a server writes it, with read-only copies. */
    private fun copies(name: String): Path =
        Files.createDirectories(UserTemporary.current.root().resolve(name)).also { copies ->
            listOf("ecstasy.x", COLLECTION).forEach { path ->
                val file = copies.resolve(path)
                Files.createDirectories(file.parent)
                Files.writeString(file, "module ecstasy {}\n")
                check(file.toFile().setReadOnly())
            }
        }

    private companion object {
        const val COLLECTION = "ecstasy/collections/Collection.x"
        const val PREFIX = "xtc-library-sources-"

        /** The kind of this test's own directories in this user's temporary root, apart from the servers'. */
        const val HELD = "xtc-held-test-"

        /** The kind of the directories that two threads make at once, apart from [HELD]'s. */
        const val CONCURRENT = "xtc-concurrent-test-"

        /** The kind of the directories that the cases of deletion make, this JVM's alone, apart from other test JVMs'. */
        val ABANDONED = "xtc-abandoned-test-${ProcessHandle.current().pid()}-"

        /** The kind whose guard another process holds past [LIMIT], this JVM's alone, as its guard is. */
        val BOUNDED = "xtc-bounded-test-${ProcessHandle.current().pid()}-"

        /** The limit of the waits at a guard that another process holds here, short, as only the limit ends them. */
        val LIMIT: Duration = Duration.ofSeconds(1)

        /** How many directories each of the two threads makes. */
        const val ROUNDS = 20
    }
}
