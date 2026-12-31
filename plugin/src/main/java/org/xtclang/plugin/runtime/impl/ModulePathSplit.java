package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.List;

import org.xtclang.plugin.runtime.PrivateCopies;

/**
 * A compile's module path, split into its core, which the compiles of a runtime share a pool of module compilers over
 * ({@link EmbeddedCompilers}), and its input, the compile's own dependencies, which each compile gets as {@code ModuleSet.input}.
 *
 * <p>An entry is core when it holds a module that the compiler links into every compile, ecstasy, mack or _native, and
 * the compile does not write it: neither the compile's output directory nor a file in it. That is an installed or
 * extracted XDK's library directory, or in the XDK's own build, the files that its ecstasy and bridge tasks built,
 * which every later task links as they are and no later task changes. Every other entry is input, among them each
 * library that this build builds for a later task, such as json for jsondb: it is read as the task finds it.
 *
 * <p>The set's input is searched before its core, and the command line searches the module path in order. So a path
 * where an entry after a core entry holds a module that the core entry holds too, such as a library of the XDK's that
 * a project's own dependency replaces, has no core: every entry is input, searched in module path order, as the command
 * line searches it. So has a path with a core entry that holds one module in two files: which of them is the module is up
 * to the directory, by its order or its files' times, and a copy of it could answer otherwise. Compiles without a core
 * share one pool, whose compilers have no library loaded.
 *
 * <p>Compiles whose cores have the same content share a pool, so an XDK that each project extracted into a
 * directory of its own is one core. The key is the content's digest, and the compilers read a private copy of that
 * content ({@link PrivateCopies}), never a project's own files, which a later task or build may change.
 *
 * @param core  the core entries, in module path order
 * @param key   what the compiles that share a pool have in common: the core's content
 * @param input the other entries, in module path order
 */
record ModulePathSplit(List<File> core, String key, List<File> input) {
    ModulePathSplit {
        core = List.copyOf(core);
        input = List.copyOf(input);
    }
}
