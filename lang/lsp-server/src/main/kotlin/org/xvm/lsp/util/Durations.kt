package org.xvm.lsp.util

import java.util.Locale
import kotlin.time.Duration
import kotlin.time.DurationUnit

/** This in seconds with one decimal: `12.4 s` in every locale, where `toString` with a number of decimals follows the default one. */
internal fun Duration.inSeconds(): String = "%.1f s".format(Locale.ROOT, toDouble(DurationUnit.SECONDS))
