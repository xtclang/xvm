package org.xvm.compiler;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.asm.constants.ModuleConstant;

/**
 * An in-memory repository for the modules being built by the compiler.
 */
public class BuildRepository
        implements ModuleRepository {
    // ----- ModuleRepository API ------------------------------------------------------------------

    @Override
    public Set<String> getModuleNames() {
        return modules().map(ModuleStructure::getName).collect(Collectors.toSet());
    }

    @Override
    public ModuleStructure loadModule(String sModule) {
        for (Map.Entry<ModuleConstant, ModuleStructure> entry : modulesById.entrySet()) {
            if (entry.getKey().getName().equals(sModule)) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    public ModuleStructure loadModule(String sModule, Version version, boolean fExact) {
        if (version == null) {
            return loadModule(sModule);
        }

        // an import of a version links only to a module that has the version in its id
        return findVersion(versionsById, sModule, version, fExact)
                .or(() -> findVersion(modulesById, sModule, version, fExact)
                        .map(module -> module.extractVersion(module.getVersion())))
                .orElse(null);
    }

    @Override
    public void storeModule(ModuleStructure module) {
        assert module != null;

        ModuleConstant idModule = module.getIdentityConstant();
        if (idModule.getVersion() != null) {
            versionsById.put(idModule, module);
            return;
        }

        Version version = module.getVersion();
        if (version != null) {
            idModule = idModule.getConstantPool().
                            ensureModuleConstant(idModule.getName(), version);
        }
        modulesById.put(idModule, module);
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * @return a stream of all the modules in this repository
     */
    public Stream<ModuleStructure> modules() {
        return Stream.concat(modulesById.values().stream(), versionsById.values().stream());
    }

    /**
     * Copy all the modules from a specified BuildRepository.
     */
    public void storeAll(BuildRepository repoThat) {
        modulesById.putAll(repoThat.modulesById);
        versionsById.putAll(repoThat.versionsById);
    }

    /**
     * Find a version of a module.
     *
     * @param modules  the modules to look in
     * @param sModule  the module's name
     * @param version  the version
     * @param fExact   true to find only that version, false to allow one that can replace it
     *
     * @return the module as it is in "modules", if there is one
     */
    private static Optional<ModuleStructure> findVersion(
            Map<ModuleConstant, ModuleStructure> modules, String sModule, Version version,
            boolean fExact) {
        return modules.values().stream()
                .filter(module -> module.getName().equals(sModule)
                        && module.getVersion() instanceof Version ver
                        && (fExact ? ver.equals(version) : ver.isSubstitutableFor(version)))
                .findFirst();
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The modules without a version in their ids, as an import without a version links to, by id
     * and version.
     */
    private final Map<ModuleConstant, ModuleStructure> modulesById = new TreeMap<>();

    /**
     * The modules with a version in their ids, as an import of that version links to, by id.
     */
    private final Map<ModuleConstant, ModuleStructure> versionsById = new TreeMap<>();
}
