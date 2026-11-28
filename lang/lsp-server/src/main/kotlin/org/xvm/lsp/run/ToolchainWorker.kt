package org.xvm.lsp.run

import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.util.Enumeration

/**
 * Entry point of an execution worker started from a project's own XDK ([org.xvm.lsp.adapter.xdk.XdkToolchain]) rather
 * than the bundled one: the worker, [RunWorker], runs with that XDK's javatools, whose jar [RunWorker.JAVATOOLS] names,
 * in place of the javatools that the language server bundles, which its class path has too, merged into the server's
 * jar. It loads [RunWorker] through a [ToolchainClassLoader], so that every class of javatools that the worker and the
 * programs it runs use is that XDK's, and runs its `main`. This class and what it uses must not refer to javatools.
 */
object ToolchainWorker {
    @JvmStatic
    fun main(args: Array<String>) {
        val javatools = System.getenv(RunWorker.JAVATOOLS)
        require(javatools != null) {
            "An execution worker of a project's own XDK runs from the language server, which gives it ${RunWorker.JAVATOOLS}"
        }
        val server =
            System
                .getProperty("java.class.path")
                .split(File.pathSeparator)
                .filter { it.isNotEmpty() }
                .map { File(it) }
        val loader = ToolchainClassLoader(File(javatools), server)
        Thread.currentThread().contextClassLoader = loader
        loader
            .loadClass(WORKER)
            .getMethod("main", Array<String>::class.java)
            .invoke(null, args)
    }

    /** [RunWorker]'s name, which loads it through the loader rather than this class's. */
    private const val WORKER = "org.xvm.lsp.run.RunWorker"
}

/**
 * The class loader of an execution worker of a project's own XDK: the classes and resources of that XDK's [javatools]
 * jar come first, then those of the language server's [server] class path, which this loader defines too, so that what
 * they refer to of javatools is the XDK's. A class of javatools' own packages, `org.xvm` but the language server's and
 * its debugger's, comes from [javatools] alone, never from the server's copy, which would mix two javatools; so do the
 * resources of a name that [javatools] has, as its services and its error messages. The libraries that javatools
 * bundles, such as gson, slf4j and jline, come from [javatools] too, as it has them first: the worker's JSON code shares
 * the XDK's gson with that XDK's DebugProtocol. Only what [javatools] does not have, the worker's own classes, of
 * `org.xvm.lsp`, and Kotlin's, comes from the server's class path. The JDK's classes come from the platform.
 */
internal class ToolchainClassLoader(
    javatools: File,
    server: List<File>,
) : URLClassLoader(
        "xtc-toolchain",
        (listOf(javatools) + server).map { it.toURI().toURL() }.toTypedArray(),
        getPlatformClassLoader(),
    ) {
    /** Finds classes and resources in [javatools] alone. */
    private val own = URLClassLoader(arrayOf(javatools.toURI().toURL()), null)

    override fun findClass(name: String): Class<*> {
        if (javatoolsClass(name) && own.findResource(name.replace('.', '/') + ".class") == null) {
            throw ClassNotFoundException("$name is not in the XDK's javatools")
        }
        return super.findClass(name)
    }

    override fun findResources(name: String): Enumeration<URL> {
        val owned = own.findResources(name)
        return if (owned.hasMoreElements()) owned else super.findResources(name)
    }

    override fun close() {
        own.close()
        super.close()
    }

    companion object {
        /** Whether [name] is a class of javatools' own packages: `org.xvm`, but the language server's and its debugger's. */
        fun javatoolsClass(name: String): Boolean =
            name.startsWith("org.xvm.") && !name.startsWith("org.xvm.lsp.") && !name.startsWith("org.xvm.debug.")
    }
}
