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

import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import java.util.function.BiConsumer;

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
     * Construct a File System ModuleRepository.
     *
     * @param dir        the directory that contains the repository contents
     * @param fReadOnly  true to make the repository "read-only"
     */
    public DirRepository(File dir, boolean fReadOnly) {
        this(dir, fReadOnly, DirRepository::reportReadFailure);
    }

    /**
     * Construct a repository with an observer for unsuccessful candidate reads.
     *
     * <p>The observer receives the candidate file and original I/O exception synchronously for
     * each failed read attempt, including an unsupported binary version. It replaces the default
     * console report; scanning continues and other files or repositories may supply a module.
     * Cached absence produces no report. A candidate can be unrelated to the requested module,
     * and a report does not identify a failed write, corruption or the file's module identity.
     * Write failures continue to be thrown by {@link #storeModule(ModuleStructure)}.
     *
     * @param dir            the directory that contains the repository contents
     * @param fReadOnly      true to make the repository read-only
     * @param onReadFailure  the non-null observer; it must not reenter this repository
     */
    public DirRepository(File dir, boolean fReadOnly, BiConsumer<File, IOException> onReadFailure) {
        this(dir, fReadOnly, onReadFailure, USER_CACHE_DIR, TEMP_DIR);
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
     */
    DirRepository(File dir, boolean fReadOnly, Path dirCache, Path dirTemp) {
        this(dir, fReadOnly, DirRepository::reportReadFailure, dirCache, dirTemp);
    }

    private DirRepository(File dir, boolean fReadOnly, BiConsumer<File, IOException> onReadFailure,
                          Path dirCache, Path dirTemp) {
        assert dir != null && dir.isDirectory();

        m_dir           = dir;
        m_fRO           = fReadOnly;
        m_onReadFailure = Objects.requireNonNull(onReadFailure);
        m_dirCache      = dirCache;
        m_dirTemp       = dirTemp;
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
        return info == null ? null : info.ensureModule();
    }

    @Override
    public synchronized void storeModule(ModuleStructure module)
            throws IOException {
        if (m_fRO) {
            throw new IOException("repository is read-only: " + this);
        }

        String name = module.getIdentityConstant().getName();
        ModuleInfo info = modulesByName.get(name);
        File file = (info == null)
                ? new File(m_dir, module.getIdentityConstant().getUnqualifiedName() + ".xtc")
                : info.file;

        if (file.exists() && !file.delete()) {
            throw new IOException("unable to delete " + file);
        }

        module.getFileStructure().writeTo(file);

        if (file.exists()) {
            info = createModuleInfo(file);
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
        // An unexpected failure must not leave a partially rebuilt cache marked current.
        lastScan = 0;
        Map<File, ModuleInfo> oldModulesByFile = modulesByFile;
        boolean               fWriteCache      = false;
        if (oldModulesByFile.isEmpty()) {
            Map<File, ModuleInfo> cachedModulesByFile = readCache();
            if (cachedModulesByFile == null) {
                fWriteCache = true;
            } else {
                oldModulesByFile = cachedModulesByFile;
            }
        }

        Map<File, ModuleInfo> newModulesByFile = new HashMap<>();

        modulesByFile = newModulesByFile;
        modulesByName.clear();

        fWriteCache |= files.length != oldModulesByFile.size();
        for (File file : files) {
            ModuleInfo info = oldModulesByFile.get(file);
            if (info == null || info.hasReadFailure()
                    || info.timestamp != file.lastModified() || info.size != file.length()) {
                // build a new one to cache
                info = createModuleInfo(file);
                fWriteCache = true;
            }

            newModulesByFile.put(file, info);
            if (!info.err) {
                modulesByName.put(info.name, info);
            }
        }

        lastScan = System.currentTimeMillis();
        if (fWriteCache) {
            writeCache();
        }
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
        return new ModuleInfo(file, m_onReadFailure);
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
                        new ModuleInfo(file, name, timestamp, size, err, m_onReadFailure)) != null) {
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
     * @param sHome  the user's home directory, or null
     *
     * @return the directory for this cache in the user's home directory, the same on every
     *         platform, or null if there is no usable home directory
     */
    static Path getUserCacheDir(String sHome) {
        try {
            return sHome != null && new File(sHome).isAbsolute()
                    ? Path.of(sHome, ".xtclang", "cache", "dir-repository")
                    : null;
        } catch (RuntimeException _) {
            return null;
        }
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
        // Failed candidates are retried once per second, or immediately when metadata changes.
        boolean recent = System.currentTimeMillis() < lastScan + 1000;
        boolean failed = modulesByFile.values().stream().anyMatch(ModuleInfo::hasReadFailure);
        if (recent && !failed) {
            return true;
        }

        File[] files = m_dir.listFiles(ModulesOnly);
        if (files == null || files.length != modulesByFile.size()) {
            return false;
        }

        for (File file : files) {
            ModuleInfo info = modulesByFile.get(file);
            if (info == null || info.timestamp != file.lastModified() || info.size != file.length()) {
                return false;
            }
        }

        return !failed || recent;
    }

    // ----- inner class: ModuleInfo ---------------------------------------------------------------

    protected static class ModuleInfo {
        public ModuleInfo(File file) {
            this(file, DirRepository::reportReadFailure);
        }

        private ModuleInfo(File file, BiConsumer<File, IOException> onReadFailure) {
            this.onReadFailure = onReadFailure;
            this.file          = file;
            this.timestamp     = file.lastModified();
            this.size          = file.length();

            ModuleStructure module = tryLoad();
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

        private ModuleInfo(File file, String name, long timestamp, long size, boolean err,
                           BiConsumer<File, IOException> onReadFailure) {
            this.onReadFailure = onReadFailure;
            this.file          = file;
            this.name          = name;
            this.versions      = null;
            this.timestamp     = timestamp;
            this.size          = size;
            this.err           = err;
        }

        ModuleStructure tryLoad() {
            try {
                FileStructure struct = new FileStructure(file);
                readFailed = false;
                return struct.getModule();
            } catch (IOException e) {
                readFailed = true;
                onReadFailure.accept(file, e);
                return null;
            }
        }

        boolean hasReadFailure() {
            // A failed entry read from the disk cache must be retried, even with unchanged metadata.
            return err || readFailed;
        }

        ModuleStructure ensureModule() {
            if (err) {
                return null;
            }

            if (module == null || module.isModified()) {
                module = tryLoad();
            }

            return module;
        }

        public final String               name;
        public final File                 file;
        public final VersionTree<Boolean> versions;
        public final long                 timestamp;
        public final long                 size;
        public final boolean              err;

        /**
         * Cached instance of the module struct. If the caller changes it, we will detect it and
         * reload it as necessary.
         */
        private transient ModuleStructure module;

        /** Whether a payload read failed after the header was cached. */
        private boolean readFailed;

        private final BiConsumer<File, IOException> onReadFailure;
    }

    private static void reportReadFailure(File file, IOException cause) {
        System.out.println("Error reading module file " + file + ": " + cause);
    }

    // ----- constants -----------------------------------------------------------------------------

    public static final FileFilter ModulesOnly = file ->
            file.getName().length() > 4 && file.getName().endsWith(".xtc") &&
            file.exists() && file.isFile() && file.canRead() && file.length() > 0;

    private static final int    CACHE_MAGIC           = 0xEC57CA11;
    private static final int    CACHE_VERSION         = 1;
    private static final int    MIN_CACHE_HEADER_SIZE = Integer.BYTES * 3 + Short.BYTES;
    private static final int    MIN_CACHE_ENTRY_SIZE  = Long.BYTES * 2 + Short.BYTES + Byte.BYTES;
    private static final String CACHE_SUFFIX          = ".cache";
    private static final Path   USER_CACHE_DIR        =
            getUserCacheDir(System.getProperty("user.home"));
    private static final Path   TEMP_DIR              = getTempDir();

    // ----- fields --------------------------------------------------------------------------------

    private final File    m_dir;
    private final boolean m_fRO;
    private final Path    m_dirCache;
    private final Path    m_dirTemp;
    private final BiConsumer<File, IOException> m_onReadFailure;

    private       Map<File  , ModuleInfo> modulesByFile = new HashMap<>();
    private final Map<String, ModuleInfo> modulesByName = new TreeMap<>();
    private       long lastScan;
}
