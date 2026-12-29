package org.xvm.lsp.util

/** This list cut into runs, each as long as [continues] holds of an element and the one after it. */
internal fun <T> List<T>.runs(continues: (T, T) -> Boolean): List<List<T>> {
    if (isEmpty()) return emptyList()
    val starts = listOf(0) + (1..lastIndex).filterNot { continues(this[it - 1], this[it]) }
    return (starts + size).zipWithNext(::subList)
}
