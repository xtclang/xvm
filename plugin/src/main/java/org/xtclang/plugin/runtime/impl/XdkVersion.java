package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.List;

import org.xvm.asm.ErrorList;
import org.xvm.tool.Compiler;
import org.xvm.tool.Console;
import org.xvm.tool.LauncherOptions.CompilerOptions;

/**
 * The line that the command line's {@code --version} prints, made by the command line's own code. It compiles nothing.
 */
final class XdkVersion extends Compiler {
    private XdkVersion(final List<File> modulePath, final Console console) {
        super(CompilerOptions.builder().setModulePath(modulePath).build(), console, new ErrorList(ErrorList.UNLIMITED));
    }

    /**
     * @param modulePath where ecstasy is, which has the version; without it, the version is javatools'
     * @return the line
     */
    static String describe(final List<File> modulePath) {
        final var line = new StringBuilder();
        final var version = new XdkVersion(modulePath, new Console() {
            @Override
            public String out(final Object text) {
                line.append(text);
                return String.valueOf(text);
            }
        });
        version.showSystemVersion(version.ensureLibraryRepo());
        return line.toString();
    }
}
