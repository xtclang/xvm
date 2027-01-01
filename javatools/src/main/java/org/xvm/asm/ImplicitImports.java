package org.xvm.asm;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.stream.Collectors;
import org.xvm.asm.constants.ModuleConstant;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

/**
 * The names of an "implicit.x", which modules import automatically from the Ecstasy core module.
 *
 * @param byName  each name, mapped to the parts of its qualified path
 * @param byPath  each dotted path, mapped to the name that first declared it
 */
public record ImplicitImports(Map<String, String[]> byName, Map<String, String> byPath) {
    /**
     * The names of the "implicit.x" that these tools were built with.
     */
    static final ImplicitImports BUNDLED = readBundled();

    /**
     * @param idEcstasy  the Ecstasy core module
     *
     * @return the names that modules import automatically from that core module, which are the
     *         bundled ones if it is not loaded or does not say
     */
    public static ImplicitImports of(ModuleConstant idEcstasy) {
        return idEcstasy.getComponent() instanceof ModuleStructure module
                && module.getImplicitImports() instanceof ImplicitImports imports
                ? imports
                : BUNDLED;
    }

    /**
     * @param source  the import statements
     * @param errs    the listener to report syntax errors to
     *
     * @return the names that the statements declare
     */
    public static ImplicitImports parse(Source source, ErrorListener errs) {
        var byName = new Parser(source, errs).parseImplicits();
        var byPath = byName.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        entry -> String.join(".", entry.getValue()),
                        Map.Entry::getKey,
                        (first, _) -> first));
        return new ImplicitImports(Map.copyOf(byName), byPath);
    }

    /**
     * @param source       the import statements, which are known to be correct
     * @param description  what they are, for the exception if they are not
     *
     * @return the names that the statements declare
     */
    static ImplicitImports parse(Source source, String description) {
        var errs    = new ErrorList(1);
        var imports = parse(source, errs);
        if (errs.hasSeriousErrors()) {
            throw new IllegalStateException("unable to parse " + description + ": " + errs.getErrors());
        }
        return imports;
    }

    private static ImplicitImports readBundled() {
        // Class.getResourceAsStream falls back to the system resources when this class was loaded
        // by the bootstrap loader, which is the only case where getClassLoader() returns null
        try (InputStream in = ImplicitImports.class.getResourceAsStream("/implicit.x")) {
            if (in == null) {
                throw new IllegalStateException("implicit.x is missing from the classpath");
            }
            return parse(new Source(in), "implicit.x");
        } catch (IOException e) {
            throw new IllegalStateException("unable to read implicit.x", e);
        }
    }
}
