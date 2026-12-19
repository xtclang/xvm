package org.xvm.asm;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;

import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;

import java.util.stream.Stream;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.ModuleConstant;
import org.xvm.asm.constants.TypeConstant;

import static org.xvm.util.Handy.intToHexString;
import static org.xvm.util.Handy.readIndex;
import static org.xvm.util.Handy.readMagnitude;
import static org.xvm.util.Handy.readUtf8String;
import static org.xvm.util.Handy.toInputStream;
import static org.xvm.util.Handy.writeMagnitude;
import static org.xvm.util.Handy.writeUtf8String;

/**
 * A representation of the file structure that contains one or more Ecstasy (XVM) modules. The
 * FileStructure is generally used as a container of one module, which may have dependencies on
 * other modules, some of which may be wholly embedded into the file structure. In other words, the
 * FileStructure is the "module container".
 */
public final class FileStructure
        extends Component {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a file structure that will initially contain one module. The module has no
     * creation timestamp; {@link ModuleStructure#setTimestamp} gives it one.
     *
     * @param sModule   the fully qualified module name
     */
    public FileStructure(String sModule) {
        super(null, Access.PUBLIC, true, true, true, Format.FILE, null, null);

        // module name required
        if (sModule == null) {
            throw new IllegalArgumentException("module name required");
        }

        // create and register the main module
        ConstantPool    pool     = new ConstantPool(this);
        ModuleConstant  idModule = pool.ensureModuleConstant(sModule);
        ModuleStructure module   = new ModuleStructure(this, idModule);

        if (!addChild(module)) {
            throw new IllegalStateException("module already exists");
        }

        m_pool       = pool;
        m_idModule   = idModule;
        m_nMajorVer  = VERSION_MAJOR_CUR;
        m_nMinorVer  = VERSION_MINOR_CUR;
        m_fLazyDeser = false;
    }

    /**
     * Construct a file structure for an existing file.
     *
     * @param file  the file that contains the existing FileStructure
     *
     * @throws IOException  if an IOException occurs while reading the FileStructure
     */
    public FileStructure(File file)
            throws IOException {
        this(file, true);
    }

    /**
     * Construct a file structure for an existing file.
     *
     * @param file   the file that contains the existing FileStructure
     * @param fLazy  true to defer the module deserialization until necessary
     *
     * @throws IOException  if an IOException occurs while reading the FileStructure
     */
    public FileStructure(File file, boolean fLazy)
            throws IOException {
        this(toInputStream(file), true, fLazy);

        m_file = file;
    }

    /**
     * Construct a file structure for an existing file. Note that the stream is not closed by the
     * constructor.
     *
     * @param in  a stream that contains a FileStructure
     *
     * @throws IOException  if an IOException occurs while reading the FileStructure
     */
    public FileStructure(InputStream in)
            throws IOException {
        this(in, false, true);
    }

    /**
     * Construct a file structure for an existing file.
     *
     * @param in          a stream that contains a FileStructure
     * @param fAutoClose  true to close the stream; false to leave the stream open
     * @param fLazy       true to defer the module deserialization until necessary
     *
     * @throws IOException  if an IOException occurs while reading the FileStructure
     */
    public FileStructure(InputStream in, boolean fAutoClose, boolean fLazy)
            throws IOException {
        super(null, Access.PUBLIC, true, true, true, Format.FILE, null, null);

        m_fLazyDeser = fLazy;
        try {
            disassemble(new DataInputStream(in));
        } finally {
            if (fAutoClose) {
                try {
                    in.close();
                } catch (IOException ignore) {}
            }
        }
    }

    /**
     * Copy constructor.
     *
     * @param module       the module to copy
     * @param fSynthesize  if true, synthesize all necessary structures
     */
    public FileStructure(ModuleStructure module, boolean fSynthesize) {
        super(null, Access.PUBLIC, true, true, true, Format.FILE, null, null);

        FileStructure fileStructure = module.getFileStructure();

        m_nMajorVer  = fileStructure.m_nMajorVer;
        m_nMinorVer  = fileStructure.m_nMinorVer;
        m_pool       = new ConstantPool(this);
        m_fLazyDeser = false;

        merge(module, fSynthesize, true);
    }

    /**
     * Copy an entire FileStructure, including every module, version, fingerprint, and nested
     * structure that it contains.
     *
     * @param that  the FileStructure to copy
     */
    public FileStructure(FileStructure that) {
        this(that.getModule(), false);

        ModuleStructure moduleMain = that.getModule();
        for (ModuleStructure moduleFirst : that.children()) {
            for (ModuleStructure module = moduleFirst; module != null;
                    module = (ModuleStructure) module.getNextSibling()) {
                if (module != moduleMain) {
                    merge(module, false, false);
                }
            }
        }

        for (Constant constant : that.getConstantPool().getConstants()) {
            m_pool.register(constant);
        }

        m_kind    = that.m_kind;
        m_fLinked = that.m_fLinked;
        resetModified();
    }

    /**
     * Merge the specified module into this FileStructure.
     *
     * <p>A fingerprint child with the merged module's id is superseded by the real module. The
     * merged module's external dependencies are represented here as fingerprints: fingerprints
     * of the source file are cloned in, and dependencies that exist in the source file as real
     * (embedded) sibling modules — as in a multi-module container ("bundle") — are synthesized
     * as required fingerprints, so the merged module remains linkable when detached from its
     * source container.
     *
     * @param module       the module to merge
     * @param fSynthesize  if true, synthesize all necessary structures
     * @param fTakeFile    if true, this FileStructure takes on the merged module's os-file info,
     *                     and the merged module becomes this FileStructure's main module
     */
    public void merge(ModuleStructure module, boolean fSynthesize, boolean fTakeFile) {
        verifyMutable();

        ensureCodeWritten(module);
        ModuleStructure moduleClone = module.cloneBody();
        moduleClone.setContaining(this);

        // a fingerprint with the same id (e.g. cloned in by an earlier merge) is superseded by the
        // real module; without this, addChild() would refuse the clone and keep the stub
        var moduleExist = getModule(moduleClone.getIdentityConstant());
        if (moduleExist != null && moduleExist.isFingerprint()) {
            removeChild(moduleExist);
        }

        addChild(moduleClone);
        // prevent duplication of already cloned children
        if (!moduleClone.hasChildren()) {
            moduleClone.cloneChildren(module.children());
        }

        if (fTakeFile) {
            // provisionally establish the primary module id before any fingerprint synthesis:
            // modules created in a file that already has a (different) primary module id are
            // automatically constructed as fingerprints; the id is re-established below once the
            // clone's constants have been registered against this file's pool
            m_idModule = moduleClone.getIdentityConstant();
        }

        ConstantPool pool = m_pool;

        var fileSource = module.getFileStructure();

        try (var _ = ConstantPool.withPool(pool)) {
            // add fingerprints
            fileSource.children().stream()
                    .filter(child -> child.isFingerprint() && getModule(child.getIdentityConstant()) == null)
                    .map(ModuleStructure::cloneBody)
                    .forEach(clone -> {
                        clone.setContaining(this);
                        addChild(clone);
                        clone.registerConstants(pool);
                    });

            // if the source is a multi-module container, dependencies of the merged module may be
            // present there as real (embedded) sibling modules rather than fingerprints; those
            // dependencies must still be represented here, or the merged clone's constants cannot
            // be re-registered against this pool and the module is unlinkable when detached
            if (fileSource.isBundle()) {
                module.collectDependencies().keySet().stream()
                        .filter(id -> !id.equals(module.getIdentityConstant()) && getModule(id) == null)
                        .map(fileSource::getModule)
                        .filter(sibling -> sibling != null && !sibling.isFingerprint())
                        .forEach(sibling ->
                                ensureModule(sibling.getIdentityConstant().getName()).fingerprintRequired());
            }

            moduleClone.registerConstants(pool);
            moduleClone.registerChildrenConstants(pool);
            if (fSynthesize) {
                moduleClone.synthesizeChildren();
            }

            TypeConstant typeNakedRef = module.getConstantPool().getNakedRefType();
            if (typeNakedRef != null) {
                pool.setNakedRefType(typeNakedRef);
            }
        }

        if (fTakeFile) {
            // re-establish the primary module id: registration above replaced the clone's
            // source-pool identity constant with the one owned by this file's pool
            m_idModule = moduleClone.getIdentityConstant();
            m_file     = module.getFileStructure().m_file;
            moduleClone.markPrimary();
        }
    }

    /**
     * Record that code that is not written yet was made for a method in this file.
     */
    void markUnwrittenCode() {
        if (!m_fUnwrittenCode) {
            m_fUnwrittenCode = true;
        }
    }

    /**
     * Write the code of each method in the module that is not written yet, before the module is
     * copied into this file. A copy of unwritten code shares its ops, and registering the copy's
     * constants in this file's pool would rewrite the ops of the method it was copied from; a copy
     * of written code reads its own. A module whose file never had unwritten code, such as one read
     * from a file, is not walked.
     *
     * @param module  the module that is about to be copied
     */
    private static void ensureCodeWritten(ModuleStructure module) {
        if (module.getFileStructure().m_fUnwrittenCode) {
            writeCode(module);
        }
    }

    /**
     * Write the code of each method in the component and its children that is not written yet.
     *
     * @param component  the component whose code to write
     */
    private static void writeCode(Component component) {
        if (component instanceof MethodStructure method) {
            method.ensureCodeWritten();
        }
        for (Component child : component.children()) {
            for (Component each = child; each != null; each = each.getNextSibling()) {
                writeCode(each);
            }
        }
    }

    // ----- serialization -------------------------------------------------------------------------

    /**
     * Write the FileStructure to the specified file.
     *
     * @param file  the file to write to
     *
     * @throws IOException  if an IOException occurs while writing the FileStructure
     */
    public void writeTo(File file)
            throws IOException {
        FileOutputStream fos = new FileOutputStream(file);

        try {
            BufferedOutputStream bos = new BufferedOutputStream(fos);
            try {
                writeTo(bos);
            } finally {
                bos.flush();
                bos.close();
            }
        } finally {
            fos.flush();
            fos.close();
        }
    }

    /**
     * Write the FileStructure to the provided OutputStream.
     *
     * @param out  the stream to write to
     *
     * @throws IOException  if an IOException occurs while writing the FileStructure
     */
    public void writeTo(OutputStream out)
            throws IOException {
        writeTo((DataOutput) new DataOutputStream(out));
    }

    /**
     * Write the FileStructure to the provided DataOutput stream.
     *
     * @param out  the DataOutput stream to write to
     *
     * @throws IOException  if an IOException occurs while writing the FileStructure
     */
    public void writeTo(DataOutput out)
            throws IOException {
        // this is not considered a "mutation" of the FileStructure
        reregisterConstants(true);
        assemble(out);
        resetModified();
    }

    // ----- module API ----------------------------------------------------------------------------

    /**
     * Write the API of a module file to another file. The API is what a module that imports a
     * compiled module compiles against: the module file without its methods' code, the source
     * text of their bodies, the time it was built and the directory it was compiled from,
     * together with whether each method is abstract, native or has code.
     *
     * <p>The compiler reads no method's code or source text from the modules it compiles against,
     * so two module files with the same API compile every module that imports them to the same
     * bytes. A build can then skip compiling the importers again after a change that leaves the
     * API the same, such as one inside a method body. The API is only compared, never loaded; it
     * is not a valid module file.
     *
     * @param module  a module file, as the compiler writes it
     * @param api     the file to write the API to
     *
     * @throws IOException  if the module file cannot be read or the API cannot be written
     */
    public static void writeApi(Path module, Path api)
            throws IOException {
        FileStructure file;
        try (InputStream in = Files.newInputStream(module)) {
            file = new FileStructure(in, false, false);
        }
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(api))) {
            file.writeApiTo(out);
        }
    }

    /**
     * Strip this FileStructure down to its API, and write the API to the provided OutputStream.
     *
     * @param out  the stream to write to
     *
     * @throws IOException  if an IOException occurs while writing the API
     *
     * @see #writeApi(Path, Path)
     */
    public void writeApiTo(OutputStream out)
            throws IOException {
        writeApiTo(out, (method, flags) -> {});
    }

    /**
     * Strip this FileStructure down to its API, and write the API to the provided OutputStream,
     * as {@link #writeApiTo(OutputStream)} does, telling the provided consumer of each method's
     * flags as the method is stripped.
     *
     * @param out          the stream to write to
     * @param methodFlags  receives each method and whether it was abstract, native and had code,
     *                     as {@link MethodStructure#stripToApi} returns them
     *
     * @throws IOException  if an IOException occurs while writing the API
     */
    void writeApiTo(OutputStream out, ObjIntConsumer<MethodStructure> methodFlags)
            throws IOException {
        try (var _ = ConstantPool.withPool(getConstantPool())) {
            byte[] abFlags = stripToApi(methodFlags);
            writeTo(out);
            out.write(abFlags);
        }
    }

    /**
     * Remove what the API leaves out from each module in this FileStructure.
     *
     * @return for each method, whether it is abstract, native or has code, in the order the file
     *         holds the methods, which is the same for two files whose other contents are the same
     */
    byte[] stripToApi() {
        return stripToApi((method, flags) -> {});
    }

    /**
     * Remove what the API leaves out from each module in this FileStructure, telling the provided
     * consumer of each method's flags as the method is stripped.
     *
     * @param methodFlags  receives each method and whether it was abstract, native and had code
     *
     * @return for each method, whether it is abstract, native or has code, in the order the file
     *         holds the methods, which is the same for two files whose other contents are the same
     */
    byte[] stripToApi(ObjIntConsumer<MethodStructure> methodFlags) {
        ByteArrayOutputStream outFlags = new ByteArrayOutputStream();
        for (Component component : apiTree(this).toList()) {
            switch (component) {
            case ModuleStructure module -> module.stripToApi();
            case MethodStructure method -> {
                int nFlags = method.stripToApi();
                methodFlags.accept(method, nFlags);
                outFlags.write(nFlags);
            }
            default -> {
            }
            }
        }
        return outFlags.toByteArray();
    }

    /**
     * @return the component and every component that it holds, each with its conditional
     *         variants, in the order the file holds them; unlike {@link #visitChildren}, this
     *         also descends into the variants that are not the eldest sibling
     */
    static Stream<Component> apiTree(Component component) {
        return Stream.concat(Stream.of(component), component.children().stream()
                .flatMap(child -> Stream.<Component>iterate(child, Objects::nonNull,
                        Component::getNextSibling))
                .flatMap(FileStructure::apiTree));
    }

    // ----- metadata --------------------------------------------------------------------------------

    /**
     * @return the persistent file kind
     */
    public FileKind getFileKind() {
        ensureChildren();
        // TODO maintain m_kind so that it is always correct and we don't have to hack it here
        return m_kind == FileKind.Single && hasLibraryPayload() ? FileKind.Library : m_kind;
    }
    // TODO get rid of this
    private boolean hasLibraryPayload() {
        var modules = realModules().toList();
        return modules.size() > 1 || modules.stream().anyMatch(module -> module.getVersions().size() > 1);
    }

    /**
     * Set the persistent file kind.
     *
     * @param kind  the file kind
     */
    public void setFileKind(FileKind kind) {
        if (kind == null) {
            throw new IllegalArgumentException("file kind required");
        }

        if (m_kind != kind) {
            verifyMutable();
            m_kind = kind;
            markModified();
        }
    }

    /**
     * @return the FileInfo reflecting the current state of the FileStructure
     */
    public FileInfo buildFileInfo() {
        return new FileInfo(getFileMajorVersion(), getFileMinorVersion(), getFileKind(), moduleVersionsByName());
    }

    /**
     * Read the persistent FileInfo metadata from a file without deserializing the constant pool or
     * modules.
     *
     * @param file  the File to read from
     *
     * @return a FileInfo for the file
     *
     * @throws IOException       if the file is not a valid and supported ".xtc" file or an error
     *                           occurs reading the FileInfo
     * @throws RuntimeException  if some other assertion or failure is encountered while parsing and
     *                           constructing the FileInfo data
     */
    public static FileInfo readFileInfo(File file)
            throws IOException {
        try (InputStream in = toInputStream(file)) {
            DataInput data = new DataInputStream(in);
            return readFileInfo(data);
        }
    }

    /**
     * Read the persistent FileInfo metadata from a stream without deserializing the constant pool or
     * modules. The stream is not closed by this method.
     *
     * @param in  the stream to read from
     *
     * @return a FileInfo for the file
     *
     * @throws IOException       if the stream does not contain a valid and supported ".xtc" file
     *                           header, or an error occurs while reading the FileInfo
     * @throws RuntimeException  if some other assertion or failure is encountered while parsing and
     *                           constructing the FileInfo data
     */
    public static FileInfo readFileInfo(InputStream in)
            throws IOException {
        DataInput data = new DataInputStream(in);
        return readFileInfo(data);
    }

    /**
     * Read the persistent FileInfo metadata from a DataInput source without deserializing the
     * constant pool or modules.
     *
     * @param in  the DataInput to read from
     *
     * @return a FileInfo for the file
     *
     * @throws IOException       if the input does not contain a valid and supported ".xtc" file
     *                           header, or an error occurs while reading the FileInfo
     * @throws RuntimeException  if some other assertion or failure is encountered while parsing and
     *                           constructing the FileInfo data
     */
    public static FileInfo readFileInfo(DataInput in)
            throws IOException {
        return readFileInfo(in, false);
    }

    /**
     * Read the persistent FileInfo metadata from a DataInput source without deserializing the
     * constant pool or modules.
     *
     * @param in            the DataInput to read from
     * @param skipContents  pass true to skip reading the module names and module version lists
     *
     * @return a FileInfo for the file
     *
     * @throws IOException       if the stream does not contain a value and supported ".xtc" file
     *                           header, or an error occurs while reading the FileInfo
     * @throws RuntimeException  if some other assertion or failure is encountered while parsing and
     *                           constructing the FileInfo data
     */
    private static FileInfo readFileInfo(DataInput in, boolean skipContents)
            throws IOException {
        // validate that it is an xtc/xvm file format
        int nMagic = in.readInt();
        if (nMagic != FILE_MAGIC) {
            throw new IOException("Not an .xtc format file; invalid magic value: "
                    + intToHexString(nMagic)
                    + " (expected magic value: " + intToHexString(FILE_MAGIC) + ")");
        }

        // validate the version; this is rather simple in the beginning (before there is a long
        // history of evolution of the Ecstasy language and the XVM specification), as versions will
        // initially be ascending-only, but at some point, only up-to-specific-minor-versions of
        // specific-major-versions are likely to be supported
        int nMajorVer = in.readInt();
        int nMinorVer = in.readInt();
        if (!isFileVersionSupported(nMajorVer, nMinorVer)) {
            throw new IOException("Unsupported .xtc version: " + nMajorVer + "." + nMinorVer
                    + " (supported version is " + VERSION_MAJOR_CUR + "." + VERSION_MINOR_CUR + ")");
        }

        FileKind kind = FileKind.fromOrdinal(readMagnitude(in));

        Map<String, VersionTree<Boolean>> modules = null;
        int cb = readMagnitude(in);
        assert cb > 0;
        if (skipContents) {
            in.skipBytes(cb);
        } else {
            int cModules = readMagnitude(in);
            modules = new LinkedHashMap(cModules);
            for (int iModule = 0; iModule < cModules; ++iModule) {
                String sName = readUtf8String(in);
                int cVersions = readMagnitude(in);
                VersionTree<Boolean> versions = new VersionTree<>();
                for (int iVersion = 0; iVersion < cVersions; ++iVersion) {
                    versions.put(new Version(readUtf8String(in)), true);
                }
                modules.put(sName, versions);
            }
        }

        return new FileInfo(nMajorVer, nMinorVer, kind, modules);
    }

    /**
     * Write the file header including the persistent FileInfo metadata.
     *
     * @param out  the DataOutput stream to write to
     */
    private void writeFileInfo(DataOutput out)
            throws IOException {
        out.writeInt(FILE_MAGIC);
        out.writeInt(VERSION_MAJOR_CUR);
        out.writeInt(VERSION_MINOR_CUR);

        ensureChildren();
        writeMagnitude(out, getFileKind().ordinal());

        // the FileInfo's module names and versions contents are length-encoded
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        DataOutputStream      outInfo  = new DataOutputStream(outBytes);

        Map<String, VersionTree<Boolean>> moduleVersByName = moduleVersionsByName();
        int                               cModules         = moduleVersByName.size();
        assert cModules >= 1;
        writeMagnitude(outInfo, cModules);

        for (Entry<String, VersionTree<Boolean>> entry : moduleVersByName.entrySet()) {
            String name = entry.getKey();
            writeUtf8String(outInfo, name);

            VersionTree<Boolean> vers = entry.getValue();
            writeMagnitude(outInfo, vers.size());

            for (Version ver : vers) {
                writeUtf8String(outInfo, ver.toString());
            }
        }

        outInfo.flush();
        byte[] ab = outBytes.toByteArray();
        writeMagnitude(out, ab.length);
        out.write(ab);
    }

    /**
     * @return the "table of contents" of the FileStructure as a Map of module names to the
     *         (optional) versions of those modules
     */
    private Map<String, VersionTree<Boolean>> moduleVersionsByName() {
        // for all non-fingerprint modules, collect all Versions of that module within the
        // FileStructure; it is possible for the same module name to appear multiple times in the
        // ModuleByIdMap, since the ModuleConstants for each may have a different Version number;
        // alternatively, a single unversioned ModuleConstant may correspond to any number of
        // ModuleStructure siblings that each has its own Version
        LinkedHashMap<String, VersionTree<Boolean>> moduleVersByName = new LinkedHashMap();
        for (Entry<ModuleConstant, ModuleStructure> entry : getModuleByIdMap().entrySet()) {
            ModuleConstant  moduleId = entry.getKey();
            ModuleStructure module   = entry.getValue();
            if (!module.isFingerprint()) {
                String               name = moduleId.getName();
                VersionTree<Boolean> vers = new VersionTree<>();
                VersionTree<Boolean> prev = moduleVersByName.get(name);
                if (prev != null) {
                    vers.putAll(prev);
                }

                // the module id may contain version information
                Version idVer = moduleId.getVersion();
                if (idVer == null) {
                    // must not allow both versioned and unversioned of the same module, or two
                    // unversioned of the same module
                    assert prev == null;

                    // the module itself may contain one or more versions
                    boolean first = true;
                    for (Iterator iter = module.siblings(); iter.hasNext(); first = false) {
                        Version structVer = ((ModuleStructure) iter.next()).getVersion();
                        if (structVer == null) {
                            // must not allow both versioned and unversioned of the same module
                            assert vers.isEmpty();
                        } else {
                            assert first || !vers.isEmpty();
                            vers.put(structVer.withoutBuildString(), true);
                        }
                    }
                } else {
                    // must not allow both versioned and unversioned of the same module
                    assert prev == null || !prev.isEmpty();

                    // this id must be the first time we're encountering this version
                    idVer = idVer.withoutBuildString();
                    assert !vers.contains(idVer);

                    // siblings must be either unversioned or the same version as the id
                    for (Iterator iter = module.siblings(); iter.hasNext(); ) {
                        Version structVer = ((ModuleStructure) iter.next()).getVersion();
                        assert structVer == null || structVer.withoutBuildString().equals(idVer);
                    }

                    vers.put(idVer, true);
                }

                moduleVersByName.put(name, vers.ensureReadOnly());
            }
        }
        return moduleVersByName;
    }

    private Stream<? extends ModuleStructure> realModules() {
        return children().stream().filter(module -> !module.isFingerprint());
    }

    /**
     * Compare the passed FileInfo (presumed to come from the header of a file) with the state of
     * this actual FileStructure.
     *
     * @param info  a FileInfo presumably read from a file
     *
     * @throws IOException if the passed FileInfo doesn't perfectly match this FileStructure
     */
    private void verifyFileInfo(FileInfo info)
            throws IOException {
        Map<String, VersionTree<Boolean>> moduleVersByName = moduleVersionsByName();
        if (!info.modules.equals(moduleVersByName)) {
            throw new IOException("FileInfo metadata does not match the FileStructure contents");
        }
    }

    // ----- module containment --------------------------------------------------------------------

    /**
     * Obtain the primary module that the FileStructure represents.
     *
     * @return the primary ModuleStructure that this FileStructure represents
     */
    public ModuleStructure getModule() {
        return getModule(getModuleId());
    }

    /**
     * @return the ModuleConstant id of the primary Module
     */
    public ModuleConstant getModuleId() {
        return m_idModule;
    }

    /**
     * @return an unmodifiable set of the module ids contained within this FileStructure
     */
    public Set<ModuleConstant> moduleIds() {
        return getModuleByIdMap().keySet();
    }

    /**
     * @return a read-only map containing ModuleStructure keyed by ModuleConstant
     */
    Map<ModuleConstant, ModuleStructure> getModuleByIdMap() {
        ensureChildren();
        return m_moduleById;
    }

    /**
     * Obtain the specified module from the FileStructure.
     *
     * @param id  the module id
     *
     * @return the specified module, or null if it does not exist in this FileStructure
     */
    public ModuleStructure getModule(ModuleConstant id) {
        return id == null ? null : getModuleByIdMap().get(id);
    }

    /**
     * Obtain the specified module from the FileStructure, creating it if it does not already
     * exist in the FileStructure.
     *
     * @param sName  the qualified module name
     *
     * @return the specified module
     */
    public ModuleStructure ensureModule(String sName) {
        return ensureModule(m_pool.ensureModuleConstant(sName));
    }

    /**
     * Obtain the specified module from the FileStructure, creating it if it does not already
     * exist in the FileStructure.
     *
     * @param id  the module constant
     *
     * @return the specified module
     */
    public ModuleStructure ensureModule(ModuleConstant id) {
        ModuleStructure module = getModule(id);
        if (module == null) {
            addChild(module = new ModuleStructure(this, id));
        }
        return module;
    }

    /**
     * Link the modules in this FileStructure.
     *
     * @param repository  the module repository to load modules from
     * @param fRuntime    if true, the linked modules need to be adopted by this file structure as
     *                    part of the linking process; otherwise the modules might still be in the
     *                    process of compiling, so cloning the current incomplete state would cause
     *                    the linking to miss the build completion
     *
     * @return null iff success, otherwise the id of the first module that could not be linked to
     */
    public ModuleConstant linkModules(ModuleRepository repository, boolean fRuntime) {
        if (fRuntime) {
            if (m_fLinked) {
                return null;
            }
        }

        verifyMutable();

        ModuleConstant idMissing = findMissing(repository, new HashSet<>(), fRuntime);
        if (idMissing == null) {
            idMissing = linkModules(repository, this, new HashSet<>(), fRuntime);
            if (idMissing == null) {
                markLinked();
            }
        }
        return idMissing;
    }

    /**
     * The first phase of the linkModules() implementation - check if any necessary modules are
     * missing from the repository.
     *
     * @return the first missing module name; null all modules are present
     */
    private ModuleConstant findMissing(
            ModuleRepository repository,
            Set<String>      setFilesChecked,
            boolean          fRuntime) {
        if (!setFilesChecked.add(getModuleId().getName())) {
            return null;
        }

        List<FileStructure>  listFilesTodo   = new ArrayList<>();
        List<ModuleConstant> listModulesTodo = new ArrayList<>(moduleIds());
        Set<ModuleConstant>  setModulesDone  = new HashSet<>();

        // the primary module is implicitly linked already
        setModulesDone.add(getModuleId());

        // recursive check of all downstream modules
        for (ModuleConstant idModule : listModulesTodo) {
            // only need to link it once (each node in the graph gets visited once)
            if (!setModulesDone.add(idModule)) {
                continue;
            }

            ModuleStructure moduleFingerprint = getModule(idModule);
            assert moduleFingerprint != null;
            if (moduleFingerprint.isLinked()) {
                // this module is already in our FileStructure as a real, fully loaded and linked
                // module
                continue;
            }

            String sModule = idModule.getName();
            if (repository.getModuleNames().contains(sModule)) {
                // no need to recurse at run-time since all contained modules must have
                // corresponding fingerprints at the top file
                if (!fRuntime) {
                    ModuleStructure moduleUnlinked = idModule.getVersion() == null
                            ? repository.loadModule(sModule)
                            : repository.loadModule(sModule, idModule.getVersion(), !fRuntime);
                    assert moduleUnlinked != null;

                    FileStructure fileUnlinked = moduleUnlinked.getFileStructure();
                    if (!setFilesChecked.contains(sModule)) {
                        listFilesTodo.add(fileUnlinked); // recurse downstream
                    }
                }
            } else {
                // no error is logged here; the package that imports the module will detect the
                // error when it is asked to resolve global names; see TypeCompositionStatement
                return idModule;
            }
        }

        for (FileStructure fileDownstream : listFilesTodo) {
            assert !fRuntime;
            ModuleConstant idMissing = fileDownstream.findMissing(repository, setFilesChecked, false);
            if (idMissing != null) {
                return idMissing;
            }
        }

        return null;
    }

    /**
     * The second phase of the linkModules implementation - actual linking.
     *
     * @return null iff success, otherwise the id of the first module that could not be linked to
     */
    private ModuleConstant linkModules(
            ModuleRepository    repository,
            FileStructure       fileTop,
            Set<ModuleConstant> setFilesDone,
            boolean             fRuntime) {
        if (!setFilesDone.add(getModuleId())) {
            return null;
        }

        List<FileStructure>   listFilesTodo = new ArrayList<>();
        List<ModuleStructure> listReplace   = new ArrayList<>();

        // collect the child module names; we're already processing the primary module of this
        // file structure, so mark it as "done" to avoid recursively processing the same one again
        List<ModuleConstant> listModulesTodo = new ArrayList<>(moduleIds());
        Set<ModuleConstant>  setModulesDone  = new HashSet<>();
        setModulesDone.add(getModuleId());

        // recursive link of all downstream modules; by now nothing is missing
        for (int iNextTodo = 0; iNextTodo < listModulesTodo.size(); ++iNextTodo) {
            // only need to link it once (each node in the graph gets visited once)
            ModuleConstant idModule = listModulesTodo.get(iNextTodo);
            if (!setModulesDone.add(idModule)) {
                continue;
            }

            ModuleStructure moduleFingerprint = getModule(idModule);
            if (moduleFingerprint == null) {
                if (fRuntime) {
                    // the id was absorbed from a multi-module file (see the addAll below) but this
                    // structure has no fingerprint for it, i.e. nothing here imports it; a module
                    // that merely shares a container with a dependency is not itself a dependency
                    continue;
                }
                return idModule;
            }

            ModuleStructure moduleUnlinked = idModule.getVersion() == null
                    ? repository.loadModule(idModule.getName())
                    : repository.loadModule(idModule.getName(), idModule.getVersion(), !fRuntime);
            if (moduleUnlinked == null) {
                return idModule;
            }

            FileStructure fileUnlinked = moduleUnlinked.getFileStructure();

            if (idModule.getVersion() != null) {
                moduleUnlinked.registerConstants(fileTop.m_pool);
                moduleUnlinked.registerChildrenConstants(fileTop.m_pool);
            }

            if (fRuntime) {
                if (!moduleFingerprint.isFingerprint()) {
                    // this module is already in our FileStructure as a real, fully loaded and linked
                    // module
                    continue;
                }

                listReplace.add(moduleUnlinked);
                listModulesTodo.addAll(fileUnlinked.moduleIds());
            } else { // compile-time
                if (!moduleFingerprint.isLinked()) {
                    moduleFingerprint.setFingerprintOrigin(moduleUnlinked);
                }

                if (fileTop.getModule(idModule) == null) {
                    fileTop.addChild(moduleFingerprint);
                }

                if (!setFilesDone.contains(idModule)) {
                    listFilesTodo.add(fileUnlinked); // recurse downstream
                }
            }
        }

        if (!listReplace.isEmpty()) {
            assert fRuntime;
            replace(listReplace);
        }

        for (FileStructure fileDownstream : listFilesTodo) {
            assert !fRuntime;
            ModuleConstant idMissing = fileDownstream.linkModules(repository, fileTop, setFilesDone, false);
            if (idMissing != null) {
                return idMissing;
            }
        }
        return null;
    }

    /**
     * Replace "fingerprint" modules with an actual ones.
     *
     * @param listUnlinked  the list of "raw" modules to replace the fingerprint with
     */
    public void replace(List<ModuleStructure> listUnlinked) {
        verifyMutable();

        List<ModuleStructure> listLinked = new ArrayList<>();
        for (ModuleStructure moduleUnlinked : listUnlinked) {
            ensureCodeWritten(moduleUnlinked);
            ModuleStructure moduleLinked = moduleUnlinked.cloneBody();

            moduleLinked.setContaining(this);
            moduleLinked.cloneChildren(moduleUnlinked.children());

            replaceChild(getModule(moduleLinked.getIdentityConstant()), moduleLinked);

            listLinked.add(moduleLinked);
        }

        ConstantPool pool = m_pool;
        for (ModuleStructure moduleLinked : listLinked) {
            moduleLinked.registerConstants(pool);
            moduleLinked.registerChildrenConstants(pool);
        }

        for (ModuleStructure moduleLinked : listLinked) {
            moduleLinked.synthesizeChildren();
        }
    }

    /**
     * @return true iff the FileStructure has been fully linked
     */
    public boolean isLinked() {
        return m_fLinked;
    }

    /**
     * Mark this FileStructure as linked.
     */
    public void markLinked() {
        if (!m_fLinked) {
            verifyMutable();
            m_fLinked = true;
        }
    }

    // ----- FileStructure methods -----------------------------------------------------------------

    /**
     * Obtain the AssemblerContext that is used to specify conditional sections during creation of
     * the hierarchical XVM structures.
     *
     * @return the AssemblerContext, or null if none has been created
     */
    public AssemblerContext getContext() {
        return m_ctx;
    }

    /**
     * Obtain the AssemblerContext that is used to specify conditional sections during creation of
     * the hierarchical XVM structures.
     *
     * @return the AssemblerContext, creating one if necessary
     */
    protected AssemblerContext ensureContext() {
        AssemblerContext ctx = m_ctx;
        if (ctx == null) {
            m_ctx = ctx = new AssemblerContext(m_pool);
        }
        return ctx;
    }

    /**
     * Determine the major version of the XVM specification and related tool-chain that this
     * particular FileStructure corresponds to.
     *
     * <p>This is unrelated to version labels and the versioning of modules.
     *
     * @return the major version of the binary form that this FileStructure was constructed from, or
     *         the current major version if this FileStructure was constructed from scratch
     */
    public int getFileMajorVersion() {
        return m_nMajorVer;
    }

    /**
     * Determine the minor version of the XVM specification and related tool-chain that this
     * particular FileStructure corresponds to.
     *
     * <p>This is unrelated to version labels and the versioning of modules.
     *
     * @return the minor version of the binary form that this FileStructure was constructed from, or
     *         the current minor version if this FileStructure was constructed from scratch
     */
    public int getFileMinorVersion() {
        return m_nMinorVer;
    }

    /**
     * @return the OS file that this structure was loaded from or null if the structure
     *         is transient (in-memory only)
     */
    public File getOSFile() {
        return m_file;
    }

    /**
     * Determine the current major version of the XVM specification and related tool-chain that this
     * implementation supports.
     *
     * <p>This is unrelated to version labels and the versioning of modules.
     *
     * @return the current major version of the XVM specification and related tool-chain that this
     *         implementation supports
     */
    public static int getToolMajorVersion() {
        return VERSION_MAJOR_CUR;
    }

    /**
     * Determine the current minor version of the XVM specification and related tool-chain that this
     * implementation supports.
     *
     * <p>This is unrelated to version labels and the versioning of modules.
     *
     * @return the current minor version of the XVM specification and related tool-chain that this
     *         implementation supports
     */
    public static int getToolMinorVersion() {
        return VERSION_MINOR_CUR;
    }

    /**
     * Determine if the specified version of an XVM file structure is supported by this version of
     * the XVM assembler.
     *
     * <p>This is unrelated to version labels and the versioning of modules.
     *
     * @param nVerMajor  major version number
     * @param nVerMinor  minor version number
     *
     * @return true if this version of the XVM assembler can correctly read in and deal with a file
     *         structure of the specified version
     */
    public static boolean isFileVersionSupported(int nVerMajor, int nVerMinor) {
        if (nVerMajor == VERSION_MAJOR_CUR && nVerMinor == VERSION_MINOR_CUR) {
            return true;
        }

        // NOTE to future self: this is where specific version number backwards compatibility checks
        //                      will be added

        return false;
    }

    /**
     * Change the identity of the main (versionless) module in this FileStructure and all constants
     * that refer to its id with the specified versioned module id.
     *
     * <p>Note: this FileStructure must be temporary as it will be rendered unusable.
     *
     * @return the new ModuleStructure that has all the child components referring to it by the
     *         new (versioned) id
     */
    public ModuleStructure replaceModuleId(ModuleConstant idNew) {
        verifyMutable();

        ModuleStructure module = getModule();
        ModuleConstant  idOld  = module.getIdentityConstant();

        idNew = m_pool.register(idNew);
        module.replaceThisIdentityConstant(idNew);
        m_pool.replaceModule(idOld, idNew);
        markModified();

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        try {
            assemble(new DataOutputStream(outBytes));
            FileStructure fileStructure = new FileStructure(
                    new DataInputStream(new ByteArrayInputStream(outBytes.toByteArray())));
            return fileStructure.getModule();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    // ----- Component methods ---------------------------------------------------------------------

    @Override
    public String getName() {
        return m_file == null
                ? getModuleId().getUnqualifiedName() + ".xtc"
                : m_file.getName();
    }

    @Override
    public boolean isGloballyVisible() {
        // file is not identifiable, and therefore is not visible
        return false;
    }

    @Override
    protected boolean isSiblingAllowed() {
        return getFileKind() != FileKind.Linked;
    }

    @Override
    protected void replaceChildIdentityConstant(IdentityConstant idOld, IdentityConstant idNew) {
        ModuleConstant midOld = (ModuleConstant) idOld;
        ModuleConstant midNew = (ModuleConstant) idNew;
        if (midNew != midOld) {
            verifyMutable();
            var kids = getModuleByIdMap();
            if (kids.containsKey(midOld)) {
                var moduleOld  = kids.get(midOld);
                var replaceNew = !midOld.equals(midNew) && kids.containsKey(midNew);
                var modules    = new LinkedHashMap<ModuleConstant, ModuleStructure>(kids.size());
                for (var entry : kids.entrySet()) {
                    var id = entry.getKey();
                    if (id.equals(midOld)) {
                        if (!replaceNew) {
                            modules.put(midNew, moduleOld);
                        }
                    } else if (replaceNew && id.equals(midNew)) {
                        modules.put(midNew, moduleOld);
                    } else {
                        modules.put(id, entry.getValue());
                    }
                }
                m_moduleById = Collections.unmodifiableMap(modules);
            }
            if (m_idModule.equals(midOld)) {
                m_idModule = midNew;
            }
            markModified();
        }
    }

    @Override
    public Map<String, Component> getChildByNameMap() {
        // there could be number of child modules with the same name
        throw new UnsupportedOperationException();
    }

    @Override
    public Map<String, Component> ensureChildByNameMap() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean addChild(Component child) {
        // FileStructure can only hold ModuleStructures
        assert child instanceof ModuleStructure;
        verifyMutable();

        Map<ModuleConstant, ModuleStructure> kids    = getModuleByIdMap();
        ModuleStructure                      module  = (ModuleStructure) child;
        ModuleConstant                       id      = module.getIdentityConstant();
        ModuleStructure                      sibling = kids.get(id);
        if (sibling == null) {
            var modules = new LinkedHashMap<ModuleConstant, ModuleStructure>(kids);
            modules.put(id, module);
            m_moduleById = Collections.unmodifiableMap(modules);
        } else if (isSiblingAllowed()) {
            linkSibling(module, sibling);
        } else {
            return false;
        }

        markModified();
        return true;
    }

    @Override
    public void removeChild(Component child) {
        assert child instanceof ModuleStructure;
        assert child.getParent() == this;
        verifyMutable();

        Map<ModuleConstant, ModuleStructure> kids    = getModuleByIdMap();
        ModuleStructure                      module  = (ModuleStructure) child;
        ModuleConstant                       id      = module.getIdentityConstant();
        ModuleStructure                      sibling = kids.get(id);
        if (sibling != null) {
            if (sibling == child) {
                var modules = new LinkedHashMap<ModuleConstant, ModuleStructure>(kids);
                if (child.getNextSibling() == null) {
                    modules.remove(id); // the only sibling with that id
                } else {
                    modules.put(id, (ModuleStructure) child.getNextSibling());
                }
                m_moduleById = Collections.unmodifiableMap(modules);
                markModified();
            } else {
                // the child to remove must be in the middle of the linked list
                do {
                    if (sibling.getNextSibling() == child) {
                        sibling.setNextSibling(child.getNextSibling());
                        markModified();
                        break;
                    }
                    sibling = (ModuleStructure) sibling.getNextSibling();
                } while (sibling != null);
            }
        }
    }

    @Override
    protected void replaceChild(Component childOld, Component childNew) {
        assert childOld instanceof ModuleStructure;
        assert childNew instanceof ModuleStructure;
        assert childNew.getParent() == this;
        assert childOld.getIdentityConstant().equals(childNew.getIdentityConstant());
        verifyMutable();
        var modules = new LinkedHashMap<ModuleConstant, ModuleStructure>(getModuleByIdMap());
        modules.put((ModuleConstant) childNew.getIdentityConstant(), (ModuleStructure) childNew);
        m_moduleById = Collections.unmodifiableMap(modules);
    }

    @Override
    protected void unlinkSibling(Map kids, Object id, Component child, Component sibling) {
        throw new UnsupportedOperationException();
    }

    @Override
    protected boolean areChildrenIdentical(Component that) {
        return equalChildMaps(this.getModuleByIdMap(), ((FileStructure) that).getModuleByIdMap());
    }

    @Override
    public ModuleStructure getChild(Constant constId) {
        return constId instanceof ModuleConstant idModule ? getModuleByIdMap().get(idModule) : null;
    }

    @Override
    public ModuleStructure getChild(String sName) {
        return getModuleByIdMap().get(getConstantPool().ensureModuleConstant(sName));
    }

    @Override
    public int getChildrenCount() {
        return getModuleByIdMap().size();
    }

    @Override
    public boolean hasChildren() {
        return getChildrenCount() > 0;
    }

    @Override
    public Collection<? extends ModuleStructure> children() {
        return getModuleByIdMap().values();
    }

    /**
     * @return true iff this FileStructure contains more than one module, i.e. it is a
     *         multi-module container rather than a plain single-module file
     */
    public boolean isBundle() {
        return getChildrenCount() > 1 && getModuleByIdMap().values().stream()
                .filter(component -> component instanceof ModuleStructure module && !module.isFingerprint())
                .limit(2)
                .count() > 1;
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    public FileStructure ensureMutable() {
        return (FileStructure) super.ensureMutable();
    }

    @Override
    public FileStructure ensureReadOnly() {
        return (FileStructure) super.ensureReadOnly();
    }

    @Override
    protected FileStructure findThisIn(FileStructure thatFileStructure) {
        return thatFileStructure;
    }

    @Override
    public FileStructure getFileStructure() {
        return this;
    }

    @Override
    public ConstantPool getConstantPool() {
        return m_pool;
    }

    @Override
    public Iterable<? extends XvmStructure> getContained() {
        return () -> Stream.concat(
                Stream.of(m_pool),
                children().stream()).iterator();
    }

    @Override
    public boolean isConditional() {
        // the FileStructure does not support conditional inclusion of itself
        return false;
    }

    @Override
    public boolean isPresent(LinkerContext ctx) {
        // the FileStructure does not support conditional inclusion of itself
        return true;
    }

    @Override
    protected void disassemble(DataInput in)
            throws IOException {
        FileInfo info = readFileInfo(in, false); // TODO true
        m_nMajorVer = info.majorVer;
        m_nMinorVer = info.minorVer;
        m_kind      = info.kind;

        // read in the constant pool
        ConstantPool pool = new ConstantPool(this);
        m_pool = pool;
        pool.disassemble(in);

        m_idModule = pool.getConstant(readIndex(in), ModuleConstant.class);
        disassembleChildren(in, m_fLazyDeser);

        // TODO remove
        verifyFileInfo(info);

        // must be at least one module (the first module is considered to be the "main" module)
        if (moduleIds().isEmpty()) {
            throw new IOException("the file does not contain any modules");
        }
    }

    /**
     * Re-registers all referenced constants with the pool.
     */
    public void reregisterConstants(boolean fOptimize) {
        // this is not considered a "mutation" of the FileStructure, although there is the potential
        // for internal changes
        ConstantPool pool = m_pool;
        pool.preRegisterAll();
        registerConstants(pool);
        pool.postRegisterAll(fOptimize);
    }

    @Override
    protected void registerConstants(ConstantPool pool) {
        pool.registerConstants(pool);
        registerChildrenConstants(pool);
    }

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        writeFileInfo(out);
        m_pool.assemble(out);
        writeMagnitude(out, getModuleId().getPosition());
        assembleChildren(out);

        // after assembling the FileStructure, we assume that we have fully upgraded the structures
        // to the latest versions, since we only assemble the current XVM version of the structures
        m_nMajorVer = VERSION_MAJOR_CUR;
        m_nMinorVer = VERSION_MINOR_CUR;
    }

    @Override
    public String getDescription() {
        StringBuilder sb = new StringBuilder();

        String sName = getModuleId().getName();
        sb.append("main-module=")
          .append(sName);

        boolean first = true;
        for (ModuleConstant id : moduleIds()) {
            if (!id.getName().equals(sName)) {
                if (first) {
                    sb.append(", other-modules={");
                    first = false;
                } else {
                    sb.append(", ");
                }
                sb.append(id.getName());
            }
        }
        if (!first) {
            sb.append('}');
        }

        sb.append(", xvm-version=")
                .append(getFileMajorVersion())
                .append('.')
                .append(getFileMinorVersion())
                .append(", ")
                .append(super.getDescription());

        return sb.toString();
    }

    @Override
    protected void dump(PrintWriter out, String sIndent) {
        out.print(sIndent);
        out.println(this);

        final ConstantPool pool = m_pool;
        if (pool != null) {
            pool.dump(out, nextIndent(sIndent));
        }

        dumpChildren(out, sIndent);
    }

    /**
     * For debugging only: ensure that all constants for all children belong to the same pool, and
     * that the pool has been primed with the NakedRef type (which only holds at run time).
     */
    public boolean validateConstants() {
        assert m_pool.getNakedRefType() != null;
        return validateModuleConstants();
    }

    /**
     * For debugging only: ensure that all constants for all children belong to the same pool.
     * Unlike {@link #validateConstants()}, this is also usable outside a running container, e.g.
     * when bundling compiled modules offline, where no NakedRef type exists in the pool.
     */
    public boolean validateModuleConstants() {
        Consumer<Component> visitor = component -> {
            if (component instanceof ClassStructure) {
                component.getContributionsAsList().forEach(contrib -> {
                    assert contrib.getTypeConstant().getConstantPool() == m_pool;
                });
            } else if (component instanceof MethodStructure method) {
                Constant[] aconst = method.getLocalConstants();
                if (aconst != null) {
                    for (Constant constant : aconst) {
                        assert constant.getConstantPool() == m_pool;
                    }
                }
            }
        };
        visitChildren(visitor, false, true);
        return true;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return getModule().hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }

        if (obj instanceof FileStructure that) {
            // ignore the constant pool, since its only purpose is to be referenced from the nested
            // XVM structures
            return this.m_nMajorVer == that.m_nMajorVer
                    && this.m_nMinorVer == that.m_nMinorVer
                    && this.m_kind.equals(that.m_kind)
                    && this.m_idModule.equals(that.m_idModule)
                    && this.getModuleByIdMap().equals(that.getModuleByIdMap());
        }

        return false;
    }

    // ----- file metadata ---------------------------------------------------------------------------

    /**
     * A representation of the "kind" of a FileStructure.
     */
    public enum FileKind {
        /**
         * A FileTemplate containing a Single primary module, and the fingerprints of the modules
         * that the primary module depends upon. This Kind corresponds to the output of the
         * compiler.
         */
        Single,

        /**
         * A Library FileTemplate can contain multiple modules and/or versions of those modules that
         * have been bundled together, plus all of the module fingerprints of the dependencies of
         * those modules. This Kind corresponds to the contents managed by a repository, and also
         * is used for deploying an application composed of multiple modules as a single file.
         */
        Library,

        /**
         * A Linked FileTemplate is a fully linked, transitively closed module graph, with no
         * fingerprints. This Kind corresponds to the representation of a linked module at runtime,
         * and can also be used to pre-link and store an application in a manner that it is more
         * quickly loaded when being executed from an OS terminal.
         */
        Linked,
        ;

        public static FileKind fromOrdinal(int i) {
            return switch (i) {
                case 0 -> Single;
                case 1 -> Library;
                case 2 -> Linked;
                default -> throw new IllegalArgumentException("illegal FileKind ordinal " + i);
            };
        }
    }

    /**
     * Metadata stored in the FileStructure header for fast access. For efficiency, this metadata
     * does not reference or use a ConstantPool.
     *
     * @param majorVer  the major XVM (.xtc) version of the file
     * @param minorVer  the minor XVM (.xtc) version of the file
     * @param kind      the persistent file kind
     * @param modules   (optional) module names and any versions thereof contained in the file;
     *                  fingerprint modules should not be included
     */
    public record FileInfo(
            int                               majorVer,
            int                               minorVer,
            FileKind                          kind,
            Map<String, VersionTree<Boolean>> modules) {
        public FileInfo {
            if (kind == null) {
                throw new IllegalArgumentException("file kind required");
            }

            if (modules != null) {
                assert kind != FileKind.Single || modules.size() == 1;
                // preserve the caller's deterministic module order (main module first); collecting
                // to an unordered map would make getModuleNames() and the reflection module list
                // non-deterministic
                var canonical = new LinkedHashMap<String, VersionTree<Boolean>>(modules.size());
                for (var entry : modules.entrySet()) {
                    canonical.put(entry.getKey(), entry.getValue().ensureReadOnly());
                }
                modules = Collections.unmodifiableMap(canonical);
            }
        }

        /**
         * @return `true` iff the file physically contains more than one real module
         */
        public boolean hasMultipleModules() {
            return modules.size() > 1;
        }

        /**
         * @return `true` iff this metadata describes a Library or Linked file
         */
        public boolean isBundle() {
            return kind != FileKind.Single;
        }
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The file that the file structure was loaded from.
     */
    private File m_file;

    /**
     * If the structure was disassembled from a binary, this is the major version of the Ecstasy/XVM
     * specification that the binary was assembled with. Otherwise, it is the current version.
     */
    private int m_nMajorVer;

    /**
     * If the structure was disassembled from a binary, this is the minor version of the Ecstasy/XVM
     * specification that the binary was assembled with. Otherwise, it is the current version.
     */
    private int m_nMinorVer;

    /**
     * The persistent file kind.
     */
    private FileKind m_kind = FileKind.Single;

    /**
     * The indicator that deserialization of components should be done lazily (deferred).
     */
    private final boolean m_fLazyDeser;

    /**
     * True once code that is not written yet has been made for a method in this file, as the
     * compiler makes it; a file whose code was all read in never sets it. It is never cleared.
     */
    private volatile boolean m_fUnwrittenCode;

    /**
     * The indicator that the file structure has been linked by the run-time.
     */
    private boolean m_fLinked;

    /**
     * The id of the main module that the FileStructure represents. There may be additional
     * modules in the FileStructure, but generally, they only represent imports (included embedded
     * modules) of the main module.
     *
     * <p>Note: for persistent file structures the main module id is never versioned (its version is
     * null).
     */
    private ModuleConstant m_idModule;

    /**
     * This holds the child ModuleStructure objects, keyed by ModuleConstant. The Map must always be
     * an unmodifiable Map.
     */
    private Map<ModuleConstant, ModuleStructure> m_moduleById = Collections.emptyMap();

    /**
     * The ConstantPool for the FileStructure.
     */
    private ConstantPool m_pool;

    /**
     * The AssemblerContext that is associated with this FileStructure.
     */
    private transient AssemblerContext m_ctx;
}
