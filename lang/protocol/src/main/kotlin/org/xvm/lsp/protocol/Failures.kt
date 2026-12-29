package org.xvm.lsp.protocol

import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/** What failed: the cause that a future wrapped in this exception, however often, or this exception if none did. */
tailrec fun Throwable.unwrapped(): Throwable {
    val inner = cause
    return if ((this is CompletionException || this is ExecutionException) && inner != null) inner.unwrapped() else this
}
