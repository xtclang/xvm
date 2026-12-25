package org.xvm.lsp.run

import org.xvm.lsp.adapter.xdk.XdkDependency
import java.io.File

/** The compiled modules in [directory], each from its .xtc file, as a run's request carries them to the worker. */
internal fun modulesIn(directory: File): List<XdkDependency> =
    directory
        .listFiles { file -> file.extension == "xtc" }
        .orEmpty()
        .sortedBy { it.name }
        .map { XdkDependency.fromBinary(it.readBytes()) }
