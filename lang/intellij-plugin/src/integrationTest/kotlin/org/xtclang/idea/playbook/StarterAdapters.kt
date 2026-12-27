package org.xtclang.idea.playbook

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.ide.starter.ci.CIServer
import com.intellij.ide.starter.ci.NoCIServer
import com.intellij.ide.starter.ide.IdeInstaller
import com.intellij.ide.starter.models.IdeInfo
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

// IDE Starter follows the IDE that the playbook drives, and its interfaces change between versions: one adds a parameter,
// another makes a suspending function a blocking one. The playbook's implementations of them are proxies, which need only
// the arguments that they use, so that they fit every version.

/** Starter's CI server for the playbook: it reports nothing, and keeps each IDE failure that Starter reports in [failures]. */
internal fun failureCollector(failures: MutableList<String>): CIServer =
    replacing<CIServer>(NoCIServer, "reportTestFailure") { (testName, message, details, linkToLogs), _ ->
        failures += "$testName: $message\n$details\n$linkToLogs"
    }

/** Reuses a matching native installation ([CachedIdes]) before it asks [fallback] to download an installer archive. */
internal fun cachedIdeInstaller(fallback: IdeInstaller): IdeInstaller =
    replacing(fallback, "install") { (ideInfo), install -> CachedIdes.installed(ideInfo as IdeInfo) ?: install() }

/**
 * Waits for the IDE's startup progress, indexing among it, to finish before the playbook's first case. A Starter can ask
 * tests to pause the driver on indicators instead, by an opt-in on this wait; the playbook keeps this one, in its first
 * case, and suppresses the warning rather than naming the opt-in, which not every Starter has.
 */
@Suppress("OPT_IN_USAGE")
internal fun Driver.awaitStartupIndicators() = waitForIndicators(HANG_LIMIT)

/**
 * [original] with its function [name] replaced by [replacement], which gets the arguments of a call, and the call of
 * [original]'s own function with them. Fails if T does not have exactly one function of that name: nothing would call the
 * replacement of a function that a Starter has renamed, and the playbook would miss the IDE's failures without a word.
 */
private inline fun <reified T : Any> replacing(
    original: T,
    name: String,
    crossinline replacement: (arguments: List<Any?>, call: () -> Any?) -> Any?,
): T {
    val functions = T::class.java.methods.count { it.name == name }
    check(functions == 1) { "Starter's ${T::class.java.name} has $functions functions named $name, not one" }
    return Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, function, arguments ->
        try {
            val call = { function.invoke(original, *arguments.orEmpty()) }
            if (function.name == name) replacement(arguments.asList(), call) else call()
        } catch (failure: Exception) {
            // Java replaces a checked exception that the interface does not declare by one without its message
            val cause = if (failure is InvocationTargetException) failure.targetException else failure
            throw cause as? RuntimeException ?: cause as? Error ?: IllegalStateException(cause.toString(), cause)
        }
    } as T
}
