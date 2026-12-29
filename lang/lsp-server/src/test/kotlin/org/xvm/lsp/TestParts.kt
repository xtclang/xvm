package org.xvm.lsp

import org.junit.platform.engine.FilterResult
import org.junit.platform.engine.TestDescriptor
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.PostDiscoveryFilter
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs only the part of the suite that the system property [PART] names, `k/n` for the k-th of n, as CI's test jobs set
 * it (`-PlspTestPart`), and the parts of `mcpTest`, to run the parts side by side; every test runs otherwise. The slow
 * classes, which the durations of the tier that the system property [DURATIONS] names list, go whole to the parts by
 * how long they took ([spread]); Gradle runs a class in one JVM anyway. Any other test method's part follows from a
 * SHA-256 of its class and name, so a parameterized test's cases stay together, and with thousands of such methods each
 * part gets about as many of them, whichever tests come and go. A class none of whose methods are in the part does not
 * run. JUnit registers it through its service file.
 */
class TestParts : PostDiscoveryFilter {
    override fun apply(descriptor: TestDescriptor): FilterResult {
        val (part, parts) =
            System.getProperty(PART)?.split('/')?.map(String::toInt)
                ?: return FilterResult.included("Every part of the suite runs")
        val method =
            descriptor.source.orElse(null) as? MethodSource
                ?: return FilterResult.included("Not a test method")
        val index = slowClasses(System.getProperty(DURATIONS), parts)[method.className] ?: hashed(method, parts)
        return FilterResult.includedIf(
            index == part - 1,
            { "In part $part of $parts" },
            { "In another part than $part of $parts" },
        )
    }

    companion object {
        /** The system property that chooses the part of the suite to run: `k/n`, the k-th of n. */
        const val PART = "xtc.lsp.testPart"

        /**
         * The system property that names the tier whose durations spread the slow classes: `default`, `all` or `mcp`, for the
         * resource `test-durations/<tier>.txt`, which `.github/scripts/lsp-test-durations.py` writes from a CI run's test
         * results. Without it, every test method's part follows from its hash.
         */
        const val DURATIONS = "xtc.lsp.testDurations"

        private val spreads = ConcurrentHashMap<Pair<String, Int>, Map<String, Int>>()

        /** The part index, from 0, of each slow class of [tier], spread over [parts] parts. */
        private fun slowClasses(
            tier: String?,
            parts: Int,
        ): Map<String, Int> =
            tier?.let { spreads.computeIfAbsent(it to parts) { (name, count) -> spread(durations(name), count) } }.orEmpty()

        /** The seconds that each class of [tier]'s durations took, one `seconds class` line each, `#` lines aside. */
        private fun durations(tier: String): Map<String, Double> {
            val resource = "/test-durations/$tier.txt"
            val text =
                requireNotNull(TestParts::class.java.getResource(resource)) { "No test durations for the tier $tier: $resource" }
                    .readText()
            return text
                .lineSequence()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .associate { line -> line.split(Regex("\\s+"), limit = 2).let { (seconds, name) -> name to seconds.toDouble() } }
        }

        /**
         * The part index, from 0, of each class of [durations] over [parts] parts: the longest first, each into the part
         * that has taken the least so far, the first of those that tie, so that every JVM of every part agrees.
         */
        internal fun spread(
            durations: Map<String, Double>,
            parts: Int,
        ): Map<String, Int> {
            val taken = DoubleArray(parts)
            return durations.entries
                .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
                .associate { (name, seconds) ->
                    val least = taken.indices.minBy { taken[it] }
                    taken[least] += seconds
                    name to least
                }
        }

        /** [method]'s part index, from 0, of [parts], from a SHA-256 of its class and name. */
        private fun hashed(
            method: MethodSource,
            parts: Int,
        ): Int {
            val digest = MessageDigest.getInstance("SHA-256").digest("${method.className}#${method.methodName}".toByteArray())
            return (Integer.toUnsignedLong(ByteBuffer.wrap(digest).int) % parts).toInt()
        }
    }
}
