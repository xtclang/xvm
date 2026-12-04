package org.xvm.lsp

import org.junit.platform.engine.FilterResult
import org.junit.platform.engine.TestDescriptor
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.PostDiscoveryFilter
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Runs only the part of the suite that the system property [PART] names, `k/n` for the k-th of n, as CI's test jobs set
 * it (`-PlspTestPart`) to run the parts side by side; every test runs otherwise. A test method's part follows from a
 * SHA-256 of its class and name, so a parameterized test's cases stay together, and with thousands of methods the parts
 * take about as long each, whichever tests come and go. A class none of whose methods are in the part does not run.
 * JUnit registers it through its service file.
 */
class TestParts : PostDiscoveryFilter {
    override fun apply(descriptor: TestDescriptor): FilterResult {
        val (part, parts) =
            System.getProperty(PART)?.split('/')?.map(String::toInt)
                ?: return FilterResult.included("Every part of the suite runs")
        val method =
            descriptor.source.orElse(null) as? MethodSource
                ?: return FilterResult.included("Not a test method")
        val digest = MessageDigest.getInstance("SHA-256").digest("${method.className}#${method.methodName}".toByteArray())
        return FilterResult.includedIf(
            Integer.toUnsignedLong(ByteBuffer.wrap(digest).int) % parts == part - 1L,
            { "In part $part of $parts" },
            { "In another part than $part of $parts" },
        )
    }

    companion object {
        /** The system property that chooses the part of the suite to run: `k/n`, the k-th of n. */
        const val PART = "xtc.lsp.testPart"
    }
}
