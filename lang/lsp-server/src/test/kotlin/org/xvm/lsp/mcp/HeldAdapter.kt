package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.testing.awaited
import java.util.concurrent.CountDownLatch

/** An adapter whose making waits for the test to release it, and which says when it is closed. */
internal class HeldAdapter {
    val asked = CountDownLatch(1)
    val release = CountDownLatch(1)
    val closed = CountDownLatch(1)

    fun make(): Adapter {
        asked.countDown()
        release.awaited("the test to release the adapter")
        return Closing(MockAdapter())
    }

    private inner class Closing(
        private val inner: Adapter,
    ) : Adapter by inner {
        override fun close() {
            closed.countDown()
            inner.close()
        }
    }
}
