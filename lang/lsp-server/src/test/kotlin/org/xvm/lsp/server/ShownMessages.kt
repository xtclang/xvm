package org.xvm.lsp.server

import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.services.LanguageClient
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Records each message that the server asks the mock [client] to show, `window/showMessage`, in [messages], in the order
 * it asks, and answers [messages].
 */
internal fun shownMessages(
    client: LanguageClient,
    messages: MutableList<MessageParams> = CopyOnWriteArrayList(),
): MutableList<MessageParams> {
    doAnswer {
        messages += it.getArgument<MessageParams>(0)
        null
    }.`when`(client)
        .showMessage(any())
    return messages
}
