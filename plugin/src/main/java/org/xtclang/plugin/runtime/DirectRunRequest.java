package org.xtclang.plugin.runtime;

import java.io.File;
import java.util.List;

public record DirectRunRequest(
        File projectDir,
        List<File> modulePath,
        boolean showVersion,
        boolean verbose,
        boolean jit,
        String moduleName,
        String methodName,
        List<String> moduleArgs,
        List<String> injections) {

    public DirectRunRequest {
        modulePath = List.copyOf(modulePath);
        moduleArgs = List.copyOf(moduleArgs);
        injections = List.copyOf(injections);
    }
}
