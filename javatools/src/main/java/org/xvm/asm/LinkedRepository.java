package org.xvm.asm;

import java.io.IOException;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.jetbrains.annotations.NotNull;

import static java.util.Objects.requireNonNull;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.Silence.DISCARD;
import static org.xvm.asm.ErrorListener.silent;

import static org.xvm.util.Severity.ERROR;

/**
 * A repository that delegates to a chain of repositories. Reads occur from the repositories in the
 * order that they were provided to the constructor. Writes occur to the first repository only.
 */
public class LinkedRepository
        implements ModuleRepository {
    // ----- constructors  -------------------------------------------------------------------------

    /**
     * Construct a LinkedRepository that only searches: it copies no module, so it has nothing to
     * report.
     *
     * @param repos  a sequence of repositories to use, in order, to search through; null entries
     *               and repeats of an earlier repository are skipped
     */
    public LinkedRepository(ModuleRepository... repos) {
        // the listener is never called: only a copy that fails is reported, and a repository
        // without read-through copies nothing
        this(false, silent(DISCARD), repos);
    }

    /**
     * Construct a LinkedRepository.
     *
     * @param fReadThrough  pass true to store a copy of all read modules in the first repository
     * @param errs          the ErrorListener to report a module that cannot be copied to
     * @param repos         a sequence of repositories to use, in order, to search through; null
     *                      entries and repeats of an earlier repository are skipped, so an optional
     *                      repository can be passed as it is
     */
    public LinkedRepository(boolean fReadThrough, @NotNull ErrorListener errs,
                            ModuleRepository... repos) {
        this.repos       = Arrays.stream(repos)
                                 .filter(Objects::nonNull)
                                 .distinct()
                                 .toArray(ModuleRepository[]::new);
        this.readThrough = fReadThrough;
        this.errs        = requireNonNull(errs, "errs");

        assert this.repos.length > 0;
    }

    // ----- accessors -----------------------------------------------------------------------------

    /**
     * @return a list of the repositories that underlie this repository
     */
    public List<ModuleRepository> asList() {
        return List.of(repos);
    }

    // ----- ModuleRepository API ------------------------------------------------------------------

    @Override
    public Set<String> getDomainNames() {
        TreeSet<String> names = new TreeSet<>();
        for (ModuleRepository repo : repos) {
            names.addAll(repo.getDomainNames());
        }
        return names;
    }

    @Override
    public Set<String> getModuleNames(String sDomain) {
        TreeSet<String> names = new TreeSet<>();
        for (ModuleRepository repo : repos) {
            names.addAll(repo.getModuleNames(sDomain));
        }
        return names;
    }

    @Override
    public Set<String> getModuleNames() {
        TreeSet<String> names = new TreeSet<>();
        for (ModuleRepository repo : repos) {
            names.addAll(repo.getModuleNames());
        }
        return names;
    }

    @Override
    public VersionTree<Boolean> getAvailableVersions(String sModule) {
        VersionTree<Boolean> vers = new VersionTree<>();
        for (ModuleRepository repo : repos) {
            for (Version ver : repo.getAvailableVersions(sModule)) {
                vers.put(ver, true);
            }
        }
        return vers;
    }

    @Override
    public ModuleStructure loadModule(String sModule) {
        for (int i = 0, c = repos.length; i < c; ++i) {
            ModuleRepository repo   = repos[i];
            ModuleStructure  module = repo.loadModule(sModule);
            if (module != null) {
                // technically we could automatically merge this module with all the other versions
                // found in all of the other repositories; the choice at this point is to defer
                // that work
                if (i > 0 && readThrough) {
                    try {
                        // create a copy, allowing the compiler to mutate the repos[0] contents
                        FileStructure fileClone = new FileStructure(module, false);
                        repos[0].storeModule(module = fileClone.getModule());
                    } catch (IOException e) {
                        errs.log(ERROR, UNCOPIED_MODULE, NOWHERE, sModule, e.getMessage());
                        break;
                    }
                }

                return module;
            }
        }
        return null;
    }

    @Override
    public ModuleStructure loadModule(String sModule, Version version, boolean fExact) {
        for (int i = 0, c = repos.length; i < c; ++i) {
            ModuleRepository repo   = repos[i];
            ModuleStructure  module = repo.loadModule(sModule, version, fExact);
            if (module != null) {
                if (i > 0 && readThrough) {
                    try {
                        // create a copy, as loadModule(String) does: the module is the repository's,
                        // which other compilations read too, and the compiler mutates what it loads
                        FileStructure fileClone = new FileStructure(module, false);
                        repos[0].storeModule(module = fileClone.getModule());
                    } catch (IOException e) {
                        errs.log(ERROR, UNCOPIED_MODULE, NOWHERE, sModule, e.getMessage());
                        break;
                    }
                }

                return module;
            }
        }
        return null;
    }

    @Override
    public void storeModule(ModuleStructure module)
            throws IOException {
        repos[0].storeModule(module);
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * A sequence of repositories to use, in order, to search through. All writes occur to the first
     * repository in the array.
     */
    private final ModuleRepository[] repos;

    /**
     * A value of true stores a copy of all read modules in the first repository.
     */
    private final boolean            readThrough;

    /**
     * The ErrorListener to report a module that cannot be copied to the first repository to.
     */
    private final ErrorListener      errs;
}
