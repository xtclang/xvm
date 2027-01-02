package org.xvm.asm;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import java.util.function.BiConsumer;

import org.jetbrains.annotations.NotNull;

import org.xvm.asm.constants.ModuleConstant;

import static java.util.Objects.requireNonNull;

import static org.xvm.asm.ErrorListener.NOWHERE;

import static org.xvm.util.Severity.WARNING;

/**
 * A simple ModuleRepository that manages its contents in a directory.
 */
/*
 * THREAD SAFETY: the three public entry points below are synchronized on the repository.
 *
 * The scan cache is a plain HashMap (modulesByFile, a non-final field reassigned wholesale) and a
 * plain TreeMap (modulesByName, rebuilt with clear() + a put() loop). Concurrent callers - two
 * parallel compiles resolving library modules, say - otherwise race those rebuilds against get()
 * and against the live keySet() view getModuleNames() hands out, which throws
 * ConcurrentModificationException (and can spin or silently drop entries).
 *
 * A coarse per-repository lock is the right granularity here, not a pessimisation: this is a
 * directory-scan cache consulted once per module lookup, not a hot inner loop. Note that swapping
 * in concurrent maps, or copy-on-write with a volatile swap, would NOT be sufficient on its own,
 * because ModuleInfo.ensureModule() ALSO lazily deserializes ("if (module == null) module =
 * tryLoad()") - two threads would still duplicate that work and could publish a half-built module.
 * The lock covers both the cache rebuild and the lazy materialization reached through it.
 */
public class DirRepository
        implements ModuleRepository {
    // ----- constructors  -------------------------------------------------------------------------

    /**
     * Construct a File System ModuleRepository. It saves its index of module names in
     * {@code ~/.xtc/cache/dir-repository}, unless the system property
     * {@code xtc.cache.directory}, or else the environment variable {@code XTC_CACHE_DIR}, moves
     * that cache or turns it off; the setting is read once, when this class loads. A setting that
     * turns the cache off without saying {@code off} is reported to the listener of each
     * repository made so, as {@link ModuleRepository#UNUSABLE_CACHE_SETTING}.
     *
     * @param dir        the directory that contains the repository contents
     * @param fReadOnly  true to make the repository "read-only"
     * @param errs       the ErrorListener to report a module file that cannot be read to, and an
     *                   unusable cache setting
     */
    public DirRepository(File dir, boolean fReadOnly, @NotNull ErrorListener errs) {
        this(dir, fReadOnly, CACHE.dir(), TEMP_DIR, errs);
        if (!CACHE.refused().isEmpty()) {
            errs.log(WARNING, UNUSABLE_CACHE_SETTING, NOWHERE, CACHE.refused().toArray());
        }
    }

    /**
     * Construct a File System ModuleRepository that saves its index of module names in
     * {@code dirCache}, so that a later process reads the index instead of every module file.
     *
     * @param dir        the directory that contains the repository contents
     * @param fReadOnly  true to make the repository "read-only"
     * @param dirCache   the directory to save the index in, or null to save none
     * @param dirTemp    the real path of the temporary directory, or null; a repository in it, such
     *                   as a test's, is deleted soon after it is used, so its index is not saved
     * @param errs       the ErrorListener to report a module file that cannot be read to
     */
    DirRepository(File dir, boolean fReadOnly, Path dirCache, Path dirTemp,
                  @NotNull ErrorListener errs) {
        assert dir != null && dir.isDirectory();

        m_dir      = dir;
        m_fRO      = fReadOnly;
        m_dirCache = dirCache;
        m_dirTemp  = dirTemp;
        this.errs  = requireNonNull(errs, "errs");
    }

    // ----- accessors -----------------------------------------------------------------------------

    /**
     * @return the directory containing the module files
     */
    public File getDir() {
        return m_dir;
    }

    /**
     * @return true iff read-only
     */
    @Override
    public boolean isReadOnly() {
        return m_fRO;
    }

    // ----- ModuleRepository API ------------------------------------------------------------------

    @Override
    public synchronized Set<String> getModuleNames() {
        ensureCache();
        return Collections.unmodifiableSet(modulesByName.keySet());
    }

    @Override
    public synchronized ModuleStructure loadModule(String sModule) {
        ensureCache();
        ModuleInfo info = modulesByName.get(sModule);
        return info == null ? null : info.ensureModule(errs);
    }

    @Override
    public synchronized void storeModule(ModuleStructure module)
            throws IOException {
        if (m_fRO) {
            throw new IOException("repository is read-only: " + this);
        }

        ensureCache();

        String name = module.getIdentityConstant().getName();
        File   file = fileFor(module.getIdentityConstant());

        if (file.exists() && !file.delete()) {
            throw new IOException("unable to delete " + file);
        }

        module.getFileStructure().writeTo(file);

        if (file.exists()) {
            ModuleInfo info = createModuleInfo(file);
            modulesByName.put(name, info);
            modulesByFile.put(file, info);
        } else {
            modulesByName.remove(name);
            modulesByFile.remove(file);
        }

        writeCache();
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return m_dir.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this || !(obj instanceof DirRepository that)) {
            return obj == this;
        }

        return this.m_dir.equals(that.m_dir) &&
               this.m_fRO     == that.m_fRO;
    }

    @Override
    public String toString() {
        return "DirRepository(Path=" + m_dir.toString() + ", RO=" + m_fRO + ")";
    }

    // ----- internal ------------------------------------------------------------------------------

    /**
     * Make sure that the cache is up to date.
     */
    protected void ensureCache() {
        if (isCacheValid()) {
            return;
        }

        Optional.ofNullable(m_dir.listFiles(ModulesOnly))
                .ifPresentOrElse(this::rebuildCache, this::clearCache);
    }

    private void rebuildCache(File[] files) {
        Map<File, ModuleInfo> oldModulesByFile = modulesByFile;
        boolean               fWriteCache      = false;
        boolean               fSaved           = false;
        if (oldModulesByFile.isEmpty()) {
            Map<File, ModuleInfo> cachedModulesByFile = readCache();
            if (cachedModulesByFile == null) {
                fWriteCache = true;
            } else {
                oldModulesByFile = cachedModulesByFile;
                fSaved           = true;
            }
        }

        Map<File, ModuleInfo> newModulesByFile = new HashMap<>();

        modulesByFile = newModulesByFile;
        modulesByName.clear();

        fWriteCache |= files.length != oldModulesByFile.size();
        for (File file : files) {
            ModuleInfo info = oldModulesByFile.get(file);
            // a file that the saved index has as unreadable is read again, to report it here too
            if (info == null || fSaved && info.err ||
                    info.changed(file)) {
                // build a new one to cache
                info = createModuleInfo(file);
                fWriteCache = true;
            }

            newModulesByFile.put(file, info);
            if (!info.err) {
                // of two files with the same module, the newer one has what was compiled last, such
                // as after a compile with "--qualify" and one without, unless the files were copied
                // or restored without their times; a later file wins a tie
                modulesByName.merge(info.name, info,
                        (prev, next) -> prev.timestamp > next.timestamp ? prev : next);
            }
        }

        lastScan = System.currentTimeMillis();
        if (fWriteCache) {
            writeCache();
        }
    }

    /**
     * Determine the file to store a module in: the one that the module is loaded from, whatever its
     * name, or for a new module, the one named after it.
     *
     * @param idModule  the identity of the module
     *
     * @return the file, which may not exist yet
     *
     * @throws IOException if the file contains another module
     */
    private File fileFor(ModuleConstant idModule)
            throws IOException {
        String     name = idModule.getName();
        ModuleInfo info = modulesByName.get(name);
        File       file = info == null
                ? new File(m_dir, idModule.getUnqualifiedName() + ".xtc")
                : info.file;
        if (file.exists()) {
            // the name may be another module's with the same unqualified name, or with one that
            // differs only in case where the file system ignores that; and another module may have
            // been written to the file since the directory was scanned
            ModuleInfo other = createModuleInfo(file);
            if (!other.err && !other.name.equals(name)) {
                throw new IOException("unable to store module " + name + ": " + file +
                        " contains module " + other.name);
            }
        }
        return file;
    }

    private void clearCache() {
        modulesByFile.clear();
        modulesByName.clear();
        lastScan = System.currentTimeMillis();
    }

    /**
     * Create the information cached for a module file.
     *
     * @param file  the module file
     *
     * @return the module information
     */
    protected ModuleInfo createModuleInfo(File file) {
        return new ModuleInfo(file, errs);
    }

    /**
     * Read the module information saved by a previous instance of this repository.
     *
     * @return the cached module information, or null if no valid cache exists
     */
    private Map<File, ModuleInfo> readCache() {
        File fileCache = getCacheFile();
        if (fileCache == null || !fileCache.isFile()) {
            return null;
        }

        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(Files.newInputStream(fileCache.toPath())))) {
            if (in.readInt() != CACHE_MAGIC || in.readInt() != CACHE_VERSION ||
                    !in.readUTF().equals(m_dir.getCanonicalPath())) {
                return null;
            }

            int  cModules  = in.readInt();
            long cbEntries = fileCache.length() - MIN_CACHE_HEADER_SIZE;
            if (cModules < 0 || cbEntries < (long) cModules * MIN_CACHE_ENTRY_SIZE) {
                // probably a corrupted file
                return null;
            }

            Map<File, ModuleInfo> modulesByFile = new HashMap<>(cModules);
            for (int i = 0; i < cModules; ++i) {
                String fileName = in.readUTF();
                if (!fileName.equals(new File(fileName).getName())) {
                    return null;
                }

                File    file      = new File(m_dir, fileName);
                long    timestamp = in.readLong();
                long    size      = in.readLong();
                boolean err       = in.readBoolean();
                String  name      = err ? null : in.readUTF();

                if (modulesByFile.put(file,
                        new ModuleInfo(file, name, timestamp, size, err)) != null) {
                    return null;
                }
            }
            return in.read() < 0 ? modulesByFile : null;
        } catch (IOException | RuntimeException _) {
            // a persistent cache is only a performance aid
            return null;
        }
    }

    /**
     * Save enough module information to avoid deserializing unchanged files in the next process.
     */
    private void writeCache() {
        File fileCache = getCacheFile();
        if (fileCache == null) {
            return;
        }

        Path pathCache = fileCache.toPath();
        Path pathTemp  = null;
        try {
            Path pathDir = pathCache.getParent();
            Files.createDirectories(pathDir);
            pathTemp = Files.createTempFile(pathDir, fileCache.getName(), ".tmp");

            try (DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(pathTemp)))) {
                out.writeInt(CACHE_MAGIC);
                out.writeInt(CACHE_VERSION);
                out.writeUTF(m_dir.getCanonicalPath());
                out.writeInt(modulesByFile.size());

                for (ModuleInfo info : modulesByFile.values()) {
                    out.writeUTF(info.file.getName());
                    out.writeLong(info.timestamp);
                    out.writeLong(info.size);
                    out.writeBoolean(info.err);
                    if (!info.err) {
                        out.writeUTF(info.name);
                    }
                }
            }

            try {
                Files.move(pathTemp, pathCache,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException _) {
                Files.move(pathTemp, pathCache, StandardCopyOption.REPLACE_EXISTING);
            }
            pathTemp = null;
        } catch (IOException | RuntimeException _) {
            // a persistent cache is only a performance aid
        } finally {
            if (pathTemp != null) {
                deleteTempCacheFile(pathTemp);
            }
        }
    }

    private static void deleteTempCacheFile(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException _) {
            path.toFile().deleteOnExit();
        }
    }

    /**
     * @return the persistent cache file for this repository, or null if it cannot be determined or
     *         the repository is in the temporary directory
     */
    private File getCacheFile() {
        if (m_dirCache == null) {
            return null;
        }

        try {
            String path = m_dir.getCanonicalPath();
            if (m_dirTemp != null && Path.of(path).startsWith(m_dirTemp)) {
                // a throwaway repository, such as a test's
                return null;
            }

            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(path.getBytes(StandardCharsets.UTF_8));
            return m_dirCache.resolve(HexFormat.of().formatHex(hash) + CACHE_SUFFIX).toFile();
        } catch (IOException | NoSuchAlgorithmException | RuntimeException _) {
            return null;
        }
    }

    /**
     * @param sProperty  the value of the system property {@link #CACHE_PROPERTY}, or null
     * @param sEnv       the value of the environment variable {@link #CACHE_ENV}, or null
     * @param sHome      the user's home directory, or null
     * @param refuse     takes the name and the value of a setting that turns the cache off
     *                   without saying {@code off}
     *
     * @return the directory for this cache: in the root that the setting names, the property's
     *         before the environment's, a blank value being none; without a setting, in the
     *         user's home directory; or null if the setting turns the cache off, as {@code off}
     *         and, with a warning, any other value but an absolute path do, {@code ~/...}
     *         included, or if there is no setting and no usable home directory
     */
    static Path getCacheDir(String sProperty, String sEnv, String sHome,
                            BiConsumer<String, String> refuse) {
        boolean fProperty = sProperty != null && !sProperty.isBlank();
        String  sRoot     = fProperty ? sProperty : sEnv;
        if (sRoot == null || sRoot.isBlank()) {
            return getUserCacheDir(sHome);
        }
        if (sRoot.equals(CACHE_OFF)) {
            return null;
        }

        try {
            Path root = Path.of(sRoot);
            if (root.isAbsolute()) {
                return root.resolve(CACHE_NAME);
            }
        } catch (RuntimeException _) {
            // not a path at all, which the warning covers too
        }
        refuse.accept(fProperty ? CACHE_PROPERTY : CACHE_ENV, sRoot);
        return null;
    }

    /**
     * @param sHome  the user's home directory, or null
     *
     * @return the directory for this cache in the user's home directory, the same on every
     *         platform, or null if there is no usable home directory
     */
    static Path getUserCacheDir(String sHome) {
        try {
            return sHome != null && new File(sHome).isAbsolute()
                    ? Path.of(sHome, ".xtc", "cache", CACHE_NAME)
                    : null;
        } catch (RuntimeException _) {
            return null;
        }
    }

    /**
     * The module index cache's directory, as the setting names it when this class loads, or null
     * if there is none.
     *
     * @param dir      the directory, or null
     * @param refused  the name and the value of a setting that turned the cache off without
     *                 saying {@code off}, the parameters of
     *                 {@link ModuleRepository#UNUSABLE_CACHE_SETTING}; empty if none did
     */
    private record Cache(Path dir, List<String> refused) {}

    private static Cache readCacheSetting() {
        var refused = new ArrayList<String>();
        Path dir = getCacheDir(System.getProperty(CACHE_PROPERTY), System.getenv(CACHE_ENV),
                System.getProperty("user.home"),
                (name, value) -> refused.addAll(List.of(name, value)));
        return new Cache(dir, List.copyOf(refused));
    }

    private static Path getTempDir() {
        try {
            return Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        } catch (IOException | RuntimeException _) {
            return null;
        }
    }

    /**
     * Quick scan to make sure that the cache is still valid.
     *
     * @return true if the cache is still good, or false if it needs to be rebuilt
     */
    private boolean isCacheValid() {
        // only scan once a second (at the most)
        if (System.currentTimeMillis() < lastScan + 1000) {
            return true;
        }

        File[] files = m_dir.listFiles(ModulesOnly);
        if (files == null || files.length != modulesByFile.size()) {
            return false;
        }

        for (File file : files) {
            ModuleInfo info = modulesByFile.get(file);
            if (info == null || info.changed(file)) {
                return false;
            }
        }

        return true;
    }

    // ----- inner class: ModuleInfo ---------------------------------------------------------------

    protected static class ModuleInfo {
        /**
         * @param file  the module file
         * @param errs  the ErrorListener to report the file to if it cannot be read
         */
        public ModuleInfo(File file, @NotNull ErrorListener errs) {
            this.file      = file;
            this.timestamp = file.lastModified();
            this.size      = file.length();
            this.readable  = file.canRead();

            ModuleStructure module = tryLoad(requireNonNull(errs, "errs"));
            if (module == null) {
                this.name     = null;
                this.versions = null;
                this.err      = true;
            } else {
                this.name     = module.getIdentityConstant().getName();
                this.versions = module.getVersions();
                this.err      = false;
            }
        }

        private ModuleInfo(File file, String name, long timestamp, long size, boolean err) {
            this.file      = file;
            this.name      = name;
            this.versions  = null;
            this.timestamp = timestamp;
            this.size      = size;
            this.err       = err;
            this.readable  = true; // unreadable entries from a saved index are always retried
        }

        private boolean changed(File file) {
            return timestamp != file.lastModified() || size != file.length() || readable != file.canRead();
        }

        ModuleStructure tryLoad(ErrorListener errs) {
            try {
                FileStructure struct = new FileStructure(file);
                return struct.getModule();
            } catch (Exception e) {
                if (!reported) {
                    reported = true;
                    errs.log(WARNING, UNREADABLE_MODULE, NOWHERE, file,
                            Objects.toString(e.getMessage(), e.getClass().getName()));
                }
            }

            return null;
        }

        ModuleStructure ensureModule(ErrorListener errs) {
            if (err) {
                return null;
            }

            if (module == null || module.isModified()) {
                module = tryLoad(errs);
            }

            return module;
        }

        public final String               name;
        public final File                 file;
        public final VersionTree<Boolean> versions;
        public final long                 timestamp;
        public final long                 size;
        public final boolean              err;

        // Permissions may change without changing the file's timestamp or size.
        private final boolean readable;

        /**
         * True once the file was reported, as each lookup of its module tries to read it again.
         */
        private boolean reported;

        /**
         * Cached instance of the module struct. If the caller changes it, we will detect it and
         * reload it as necessary.
         */
        private transient ModuleStructure module;
    }

    // ----- constants -----------------------------------------------------------------------------

    // Reading the file reports a permission failure or an empty file to the caller.
    public static final FileFilter ModulesOnly = file ->
            file.getName().length() > 4 && file.getName().endsWith(".xtc") && file.isFile();

    private static final int    CACHE_MAGIC           = 0xEC57CA11;
    private static final int    CACHE_VERSION         = 1;
    private static final int    MIN_CACHE_HEADER_SIZE = Integer.BYTES * 3 + Short.BYTES;
    private static final int    MIN_CACHE_ENTRY_SIZE  = Long.BYTES * 2 + Short.BYTES + Byte.BYTES;
    private static final String CACHE_SUFFIX          = ".cache";
    private static final String CACHE_NAME            = "dir-repository";
    private static final String CACHE_PROPERTY        = "xtc.cache.directory";
    private static final String CACHE_ENV             = "XTC_CACHE_DIR";
    private static final String CACHE_OFF             = "off";
    private static final Cache  CACHE                 = readCacheSetting();
    private static final Path   TEMP_DIR              = getTempDir();

    // ----- fields --------------------------------------------------------------------------------

    private final File    m_dir;
    private final boolean m_fRO;
    private final Path    m_dirCache;
    private final Path    m_dirTemp;

    /**
     * The ErrorListener to report a module file that cannot be read to.
     */
    private final ErrorListener errs;

    private       Map<File  , ModuleInfo> modulesByFile = new HashMap<>();
    private final Map<String, ModuleInfo> modulesByName = new TreeMap<>();
    private       long lastScan;
}
