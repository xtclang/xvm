package org.xvm.tool;

import java.io.File;
import java.io.IOException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jetbrains.annotations.NotNull;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.Version;

import org.xvm.compiler.CompilerException;
import org.xvm.compiler.Lexer;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import org.xvm.compiler.ast.Statement;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.TypeCompositionStatement;

import org.xvm.util.ListMap;

import static org.xvm.asm.Constants.ECSTASY_MODULE;
import static org.xvm.asm.Constants.TURTLE_MODULE;

import static org.xvm.tool.Launcher.DUP_NAME;
import static org.xvm.tool.Launcher.MISSING_PKG_NODE;
import static org.xvm.tool.Launcher.READ_FAILURE;

import static org.xvm.tool.ResourceDir.NoResources;

import static org.xvm.util.Handy.dateString;
import static org.xvm.util.Handy.getExtension;
import static org.xvm.util.Handy.listFiles;
import static org.xvm.util.Handy.parseDelimitedString;
import static org.xvm.util.Handy.readFileChars;
import static org.xvm.util.Handy.removeExtension;
import static org.xvm.util.Handy.resolveFile;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.in;

import static org.xvm.asm.ErrorListener.Silence.DISCARD;
import static org.xvm.asm.ErrorListener.silent;

/**
 * Information gleaned about a module from a single specified file. This is a lazily populated
 * structure, not a point-in-time snapshot; as a result, in the presence of realtime changes
 * occurring to the module source/resource files or compiled files after this object is
 * instantiated, this cannot be depended upon to reflect either the snapshot state of the module
 * as it was when the ModuleInfo was instantiated, nor the snapshot state of the module as it is
 * right now.
 */
public class ModuleInfo {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct host-supplied source identity without discovering or requiring physical files.
     * This supports immutable overlays and proposed source layouts before a file operation.
     * Subclasses supply {@link #readSource}, {@link #sourceEntries}, {@link #isSourceTree}, and
     * {@link #getResourceDir} from the same snapshot. Ordinary file constructors retain discovery.
     *
     * @param sourceFile  the logical module root, including its source extension
     * @param moduleName  the module identity obtained from the host's source snapshot
     */
    protected ModuleInfo(File sourceFile, String moduleName) {
        this.fileSpec   = Objects.requireNonNull(sourceFile, "sourceFile").getAbsoluteFile();
        this.moduleName = Objects.requireNonNull(moduleName, "moduleName");
        if (moduleName.isBlank() || !isExplicitSourceFile(this.fileSpec.getName())) {
            throw new IllegalArgumentException("A module name and .x source root are required");
        }
        this.sourceFile    = this.fileSpec;
        this.deduce        = false;
        this.qualify       = false;
        this.fileName      = removeExtension(this.fileSpec.getName());
        this.sourceDir     = this.fileSpec.getParentFile();
        this.projectDir    = this.sourceDir;
        this.sourceStatus  = Status.Exists;
        this.sourceContent = Content.Module;
        this.resourceDir   = NoResources;
        this.binaryDir     = this.sourceDir;
        this.binaryStatus  = Status.NotExists;
        this.binaryContent = Content.Invalid;
    }

    /**
     * Construct the module information from the specified file.
     *
     * @param fileSpec the file to analyze, which may or may not exist
     * @param deduce   pass true to enable the algorithm to deduce/search for likely locations
     */
    public ModuleInfo(File fileSpec, final boolean deduce) {
        this(fileSpec, deduce, null, null);
    }

    /**
     * Construct the module information from the specified file, with no resource path.
     *
     * @param fileSpec    the file or directory to analyze, which may or may not exist
     * @param deduce      pass true to enable the algorithm to deduce/search for likely locations
     * @param binarySpec  the file or directory which represents the target of the binary as
     *                    provided to the compiler using the "-o" command line switch; may be null
     */
    public ModuleInfo(File fileSpec, final boolean deduce, File binarySpec) {
        this(fileSpec, deduce, List.of(), binarySpec);
    }

    /**
     * Construct the module information from the specified file.
     *
     * @param fileSpec      the file or directory to analyze, which may or may not exist
     * @param deduce        pass true to enable the algorithm to deduce/search for likely locations
     * @param resourceSpecs a list of files and/or directories which represent (in aggregate)
     *                      the resource path; null indicates that the default resources
     *                      location should be used, while an empty list explicitly indicates
     *                      that there is no resource path; as provided to the compiler using
     *                      the "-rp" command line switch
     * @param binarySpec    the file or directory which represents the target of the binary; as
     *                      provided to the compiler using the "-o" command line switch
     */
    public ModuleInfo(File fileSpec, final boolean deduce, List<File> resourceSpecs, File binarySpec) {
        this(fileSpec, deduce, resourceSpecs, binarySpec, false);
    }

    /**
     * Construct the module information from the specified file.
     *
     * @param fileSpec      the file or directory to analyze, which may or may not exist
     * @param deduce        pass true to enable the algorithm to deduce/search for likely locations
     * @param resourceSpecs a list of files and/or directories which represent (in aggregate)
     *                      the resource path; null indicates that the default resources
     *                      location should be used, while an empty list explicitly indicates
     *                      that there is no resource path; as provided to the compiler using
     *                      the "-rp" command line switch
     * @param binarySpec    the file or directory which represents the target of the binary; as
     *                      provided to the compiler using the "-o" command line switch
     * @param qualify       pass true to name the binary after the qualified module name that the
     *                      source declares, instead of after the source file, unless the binary
     *                      file itself is specified; as requested of the compiler using the
     *                      "--qualify" command line switch
     */
    public ModuleInfo(File fileSpec, final boolean deduce, List<File> resourceSpecs, File binarySpec,
                      final boolean qualify) {
        if (fileSpec == null) {
            throw new IllegalArgumentException("A file specification is required for the module");
        }

        this.fileSpec = fileSpec;
        this.deduce   = deduce;
        this.qualify  = qualify;

        // start by figuring out the directory to work from and the file name to look for (which may
        // not be specified!), based on some combination of the current working directory and the
        // fileSpec; if the fileSpec refers to something that exists, it's either a directory or a
        // file, and the file may be a source or a compiled binary file; if the fileSpec refers to
        // a non-existent location, it might indicate either a directory or a file
        File resolved = resolveFile(fileSpec);
        File dirSpec  = resolved.getParentFile();
        fileName = resolved.getName();
        if (fileName.isEmpty()) {
            fileName = null;
        }
        if (resolved.isDirectory()) {
            // it's possible that the module name was specified without the ".x" extension, which
            // would match the name of the subdirectory containing the package and class files
            // within the module; this should be obvious because there will also be a source file
            if (dirSpec == null || fileName != null && !new File(dirSpec, fileName + ".x").exists()) {
                // we don't know the file name specified, because the name was of a directory
                dirSpec  = resolved;
                fileName = null;
            }
        }
        if (dirSpec == null || !dirSpec.isDirectory()) {
            throw new IllegalArgumentException("Unable to identify a module directory for " + fileSpec);
        }

        // the specified name may be a source file name, binary file name, qualified module name,
        // or simple module name
        String shorterName = null;
        if (fileName != null) {
            if (isExplicitEcstasyFile(fileName)) {
                fileName = removeExtension(fileName);
            }

            int dot = fileName.indexOf('.');
            if (dot > 0) {
                shorterName = fileName.substring(0, dot);
            }
        }

        // working from the dirSpec, attempt to identify the project directory, given that the
        // dirSpec could be any of:
        //   1) project dir
        //   2) any of ./src/main/x (etc.) dir
        //   3) any source dir nested somewhere under ./src/main/x (etc.) dir
        //   4) any of ./build or ./target dir
        // we may be able to identify the source and/or binary directories as a side effect of this
        // search, but the main thing we're looking for here is the project directory
        File curDir = null;     // no project dir identified, but begin looking from here
        do {
            var srcFiles = sourceFiles(dirSpec);
            var binFiles = compiledFiles(dirSpec);
            if (!srcFiles.isEmpty() && !binFiles.isEmpty()) {
                // we're in a directory with both source and compiled files; assume that this is
                // where we'll find everything that we need
                projectDir = binaryDir = sourceDir = dirSpec;
                break;
            }

            if (srcFiles.isEmpty() && !binFiles.isEmpty()) {
                // we're in a directory with compiled files; it's probably a "build" directory under
                // the project directory
                binaryDir = dirSpec;
                break;
            }

            if (srcFiles.isEmpty()) {
                // no source files, no binary files, so start looking for the project directory from this point
                curDir = dirSpec;
            } else {
                File   searchDir = dirSpec;
                String srcName   = fileName    == null ? null : fileName    + ".x";
                String srcName2  = shorterName == null ? null : shorterName + ".x";
                do {
                    sourceDir = searchDir;
                    if (srcName == null) {
                        if (srcFiles.size() == 1) {
                            File file = srcFiles.getFirst();
                            moduleName = extractModuleName(file);
                            if (moduleName != null) {
                                // we found "the" module
                                fileName      = removeExtension(file.getName());
                                sourceFile    = file;
                                sourceContent = Content.Module;
                                break;
                            }
                        }
                    } else {
                        if (srcFiles.stream().anyMatch(f -> !f.isDirectory()
                                && (f.getName().equals(srcName) || f.getName().equals(srcName2)))) {
                            break;
                        }
                    }

                    searchDir = searchDir.getParentFile();
                    if (searchDir == null) {
                        break;
                    }

                    srcFiles = sourceFiles(searchDir);
                } while (deduce && !srcFiles.isEmpty());
            }
        } while (false);

        if (projectDir == null) {
            if (sourceDir != null) {
                projectDir = deduce ? projectDirFromSubDir(sourceDir) : sourceDir;
            } else if (binaryDir != null) {
                projectDir = deduce ? projectDirFromSubDir(binaryDir) : binaryDir;
            } else {
                projectDir = deduce ? projectDirFromSubDir(curDir) : curDir;
            }
        }

        // at this point, there's a project directory; if we have not already done so, locate the
        // source file for the module from the project directory
        if (sourceFile == null) {
            if (deduce && sourceDir == null) {
                sourceDir = sourceDirFromPrjDir(projectDir);
            }

            if (sourceDir != null) {
                if (fileName == null) {
                    final var files = sourceFiles(sourceDir);
                    if (files.size() == 1) {
                        fileName = removeExtension(files.getFirst().getName());
                    }
                }

                if (fileName != null) {
                    sourceFile = new File(sourceDir, fileName + ".x");
                }
            }
        }

        if (deduce && fileName != null && (sourceFile == null || !sourceFile.exists())) {
            // the module's source may be in the project's conventional source directory, such as
            // ./src/main/x, even when the directory searched first, such as the current one, has
            // other source files of its own, which made it the source directory
            String name  = fileName;
            File   found = sourceDirFromPrjDir(projectDir, name);
            if (found == null && shorterName != null) {
                name  = shorterName;
                found = sourceDirFromPrjDir(projectDir, name);
            }
            if (found != null) {
                fileName   = name;
                sourceDir  = found;
                sourceFile = new File(found, name + ".x");
                if (binaryDir != null && binaryDir.equals(dirSpec) && binarySpec == null) {
                    // the binary goes where the project's does, not beside the other sources
                    binaryDir = null;
                }
            }
        }

        if (sourceFile == null || !sourceFile.exists()) {
            sourceStatus = Status.NotExists;
        } else {
            sourceStatus = Status.Exists;

            if (sourceDir == null) {
                sourceDir = sourceFile.getParentFile();
            }

            sourceIsTree = new File(sourceDir, fileName).exists();
        }

        if (binarySpec != null) {
            // if it exists, it must either be an .xtc file or a directory
            final var resolvedBinary = resolveFile(binarySpec);
            if (resolvedBinary.exists()) {
                if (resolvedBinary.isDirectory()) {
                    binaryDir = resolvedBinary;
                } else {
                    String sExt = getExtension(resolvedBinary.getName());
                    if ("xtc".equals(sExt)) {
                        binaryFile   = resolvedBinary;
                        binaryDir    = resolvedBinary.getParentFile();
                        binaryStatus = Status.Exists;
                    } else {
                        throw new IllegalArgumentException("Target destination " + resolvedBinary
                                + " must use an .xtc extension");
                    }
                }
            } else {
                // if it doesn't exist, it needs to be located somewhere under some directory
                // that does exist
                File fileParent = resolvedBinary.getParentFile();
                while (true) {
                    if (fileParent == null) {
                        throw new IllegalArgumentException("Target destination " + resolvedBinary
                            + " is illegal because it does not exist and cannot be created");
                    }

                    if (fileParent.exists()) {
                        if (!fileParent.isDirectory()) {
                            throw new IllegalArgumentException("Target destination "
                                    + resolvedBinary + " is illegal because parent file "
                                    + fileParent + " is not a directory");
                        }
                        break;
                    }

                    fileParent = fileParent.getParentFile();
                }

                String sExt = getExtension(resolvedBinary.getName());
                if ("xtc".equals(sExt)) {
                    binaryFile   = resolvedBinary;
                    binaryDir    = resolvedBinary.getParentFile();
                    binaryStatus = Status.NotExists;
                } else {
                    binaryDir = resolvedBinary;
                }
            }
        }

        if (resourceSpecs != null && !resourceSpecs.isEmpty()) {
            for (File file : resourceSpecs) {
                if (file == null) {
                    throw new IllegalArgumentException("A resource location is specified as null");
                }

                if (!file.exists()) {
                    throw new IllegalArgumentException("The resource location " + file
                            + " does not exist");
                }
            }

            // merge the resource directory lists, with the specified ones having priority
            final var dftResDirs = getResourceDir().getLocations();
            final var allResDirs = new ArrayList<>(resourceSpecs);
            if (!dftResDirs.isEmpty()) {
                allResDirs.addAll(dftResDirs);
            }

            resourceDir = new ResourceDir(allResDirs);
        }
    }

    // ----- general -------------------------------------------------------------------------------

    /**
     * @return the "file spec" that the ModuleInfo started from
     */
    public File getFileSpec() {
        return fileSpec;
    }

    /**
     * @return the file name (the short name without an extension) that the ModuleInfo is using
     */
    @SuppressWarnings("unused")
    public String getFileName() {
        return fileName;
    }

    /**
     * @return the inferred "project directory", which may be one or more steps above the
     *         directory containing the module source code
     */
    public File getProjectDir() {
        return projectDir;
    }

    /**
     * @return True if the module binary exists and is at least as up to date as the existent source
     *         and resource files and directories
     */
    public boolean isUpToDate() {
        long binTimestamp = getBinaryTimestamp();
        return binTimestamp >  0L
            && binTimestamp >= getSourceTimestamp()
            && binTimestamp >= getResourceTimestamp();
    }

    /**
     * @return True if the module name uses a qualified format
     */
    @SuppressWarnings("unused")
    public boolean isModuleNameQualified() {
        return getQualifiedModuleName().indexOf('.') >= 0;
    }

    /**
     * @return the full module name, which may or may not be qualified
     */
    public String getQualifiedModuleName() {
        if (moduleName != null) {
            return moduleName;
        }

        // Try to extract the module name from the source file
        if (sourceStatus == Status.Exists && sourceContent != Content.Invalid) {
            moduleName = extractModuleName(sourceFile);
            if (moduleName != null) {
                sourceContent = Content.Module;
                return moduleName;
            }
            sourceContent = Content.Invalid;
        }

        // Try to get the module name from the compiled module file
        if (getBinaryFile() != null && binaryContent != Content.Invalid && loadBinaryFile()) {
            return moduleName;
        }

        // Fall back to guessing from file/directory names
        if (sourceFile != null) {
            moduleName = removeExtension(sourceFile.getName());
        } else if (binaryFile != null) {
            moduleName = removeExtension(binaryFile.getName());
        } else {
            moduleName = Objects.requireNonNullElseGet(fileName, () -> projectDir.getName());
        }
        return moduleName;
    }

    /**
     * @return the module name that the module's source declares, as a scan of its header finds it
     *         or as the host that supplies the source names it; null if the source declares none,
     *         where {@link #getQualifiedModuleName()} guesses one from the compiled module or the
     *         names of the files
     */
    public String getDeclaredModuleName() {
        // asked first: finding the name scans the source's header, which is what sets sourceContent
        String name = getQualifiedModuleName();
        return sourceContent == Content.Module ? name : null;
    }

    /**
     * Determine if the specified module node represents a system module.
     *
     * @return true iff this module is for the Ecstasy or native prototype module
     */
    public boolean isSystemModule() {
        String sModule = getQualifiedModuleName();
        return sModule.equals(ECSTASY_MODULE)
            || sModule.equals(TURTLE_MODULE);
    }

    /**
     * @return the unqualified module name
     */
    @SuppressWarnings("unused")
    public String getSimpleModuleName() {
        String moduleName = getQualifiedModuleName();
        int firstDot = moduleName.indexOf('.');
        return firstDot >= 0 ? moduleName.substring(0, firstDot) : moduleName;
    }

    // ----- source --------------------------------------------------------------------------------

    /**
     * @return the module source file, or null if none can be resolved
     */
    public File getSourceFile() {
        return sourceFile;
    }

    /**
     * @return the module source file, or null if none can be resolved
     */
    public File getSourceDir() {
        return sourceDir;
    }

    /**
     * @return true iff the locations were deduced and the module's source is in its project's
     *         conventional test source directory, such as ./src/test/x, where "xtc init" puts the
     *         test module that imports the project's module
     */
    public boolean isTestSource() {
        return deduce && sourceDir != null && projectDir != null
                && sourceDir.equals(conventionalSourceDir(projectDir, "test"));
    }

    /**
     * @return for a test module in its project's test source directory ({@link #isTestSource()}),
     *         the module source files in the project's conventional main source directory, such as
     *         ./src/main/x, which it can import, and which compile with it: "xtc build", "xtc run"
     *         and "xtc test" all take them; for any other module, none
     */
    public List<File> getProjectModuleFiles() {
        File mainDir = isTestSource() ? conventionalSourceDir(projectDir, "main") : null;
        return mainDir == null
                ? List.of()
                : sourceFiles(mainDir).stream()
                        .filter(file -> file.isFile() && extractModuleName(file) != null)
                        .toList();
    }

    /**
     * @return true iff one of the {@link #getProjectModuleFiles() project's modules} that this
     *         test module compiles with is not up to date, so that the test module compiles again
     *         with it
     */
    public boolean isProjectChanged() {
        return getProjectModuleFiles().stream().anyMatch(file -> !new ModuleInfo(file, true).isUpToDate());
    }

    /**
     * @param path  a module path
     *
     * @return the module path to compile or run this module with: for a test module that has
     *         {@link #getProjectModuleFiles() project's modules}, the project's binary directory,
     *         once it exists, ahead of the given path, where they are compiled to; otherwise the
     *         given path
     */
    public List<File> withProjectBinaries(List<File> path) {
        File dir = getBinaryDir();
        if (getProjectModuleFiles().isEmpty() || dir == null || !dir.isDirectory() || path.contains(dir)) {
            return path;
        }
        return Stream.concat(Stream.of(dir), path.stream()).toList();
    }

    /**
     * @return true iff the source code appears to be organized using the multiple-file,
     *         hierarchical, name-spaced tree
     */
    public boolean isSourceTree() {
        return sourceIsTree;
    }

    /**
     * @return lazily computed and cached latest-timestamp of the module source file or source
     *         directory contents, or 0 if none
     */
    public long getSourceTimestamp() {
        File fileSrc = getSourceFile();
        if (fileSrc != null && fileSrc.exists() && sourceTimestamp == 0L) {
            sourceTimestamp = sourceFile.lastModified();
            if (isSourceTree()) {
                File parent = sourceFile.getParentFile();
                File subDir = new File(parent, removeExtension(sourceFile.getName()));
                if (subDir.isDirectory()) {
                    sourceTimestamp = collectFiles(subDir, "x")
                            .mapToLong(File::lastModified)
                            .reduce(sourceTimestamp, Math::max);
                }
            }
        }

        return sourceTimestamp;
    }

    // ----- resources -----------------------------------------------------------------------------

    /**
     * @return the ResourceDir object representing the root resource directory
     */
    public ResourceDir getResourceDir() {
        if (resourceDir == null) {
            File sourceFile = getSourceFile();
            resourceDir = sourceFile.exists()
                        ? ResourceDir.forSource(sourceFile, deduce)
                        : NoResources;
        }

        return resourceDir;
    }

    /**
     * @return lazily computed and cached latest-timestamp of the resource directory contents,
     *         or 0 if none
     */
    public long getResourceTimestamp() {
        if (resourceTimestamp == 0L) {
            resourceTimestamp = getResourceDir().getTimestamp();
        }

        return resourceTimestamp;
    }

    // ----- binary --------------------------------------------------------------------------------

    /**
     * @return the file indicating the compiled form of the module, or null if the file cannot be
     *         determined, such as when the project "./build/" or "./target/" directory is missing
     */
    public File getBinaryFile() {
        if (binaryFile == null) {
            // a qualified name comes from the source, since the binary is the file being named
            String name = qualify && sourceStatus == Status.Exists
                    ? Objects.requireNonNullElse(extractModuleName(sourceFile), fileName)
                    : fileName;
            binaryFile   = new File(getBinaryDir(), name + ".xtc");
            binaryStatus = binaryFile.exists() ? Status.Exists : Status.NotExists;
        }

        return binaryFile;
    }

    /**
     * @return the directory which should contain the compiled form of the module, or null if there
     *         is no existent directory that should contain the binary, such as when the project
     *         "./build/" or "./target/" directory is missing
     */
    public File getBinaryDir() {
        if (binaryDir == null) {
            binaryDir = binaryFile == null
                    ? (deduce ? binaryDirFromPrjDir(projectDir) : projectDir)
                    : binaryFile.getParentFile();
        }

        return binaryDir;
    }

    /**
     * @return the version of the compiled module, or null if either the compiled module
     *         does not exist or if it has no version
     */
    public Version getModuleVersion() {
        if (binaryVersion == null) {
            loadBinaryFile();
        }

        return binaryVersion;
    }

    /**
     * Attempt to read the compiled form of the module, extracting information from it, including
     * the module name and version.
     *
     * @return true iff the file exists and was successfully loaded and parsed
     */
    private boolean loadBinaryFile() {
        if (binaryStatus != Status.NotExists && binaryContent == Content.Unknown) {
            File file = getBinaryFile();
            if (file != null && file.exists()) {
                binaryStatus  = Status.Exists;
                binaryContent = Content.Invalid;
                try {
                    FileStructure struct = new FileStructure(file);
                    moduleName    = struct.getModuleId().getName();
                    binaryVersion = struct.getModule().getVersion();
                    binaryContent = Content.Module;
                    return true;
                } catch (Exception _) {}
            } else {
                binaryStatus = Status.NotExists;
            }
        }

        return false;
    }

    /**
     * @return lazily computed and cached timestamp of the compiled module file, or 0 if none
     */
    public long getBinaryTimestamp() {
        if (binaryTimestamp == 0L) {
            File file = getBinaryFile();
            if (file != null && file.exists()) {
                binaryTimestamp = file.lastModified();
            }
        }

        return binaryTimestamp;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public String toString() {
        return "Module(name="         + Objects.toString(moduleName, "<unknown>")
             + ", fileSpec="          + fileSpec
             + ", fileName="          + fileName
             + ", projectDir="        + projectDir
             + ", sourceStatus="      + sourceStatus
             + ", sourceDir="         + sourceDir
             + ", sourceIsTree="      + sourceIsTree
             + ", sourceFile="        + sourceFile
             + ", sourceContent="     + sourceContent
             + ", sourceTimestamp="   + dateString(sourceTimestamp, "<unknown>")
             + ", resourceDir="       + Objects.toString(resourceDir, "<unknown>")
             + ", resourceTimestamp=" + dateString(resourceTimestamp, "<unknown>")
             + ", binaryStatus="      + binaryStatus
             + ", binaryDir="         + Objects.toString(binaryDir, "<unknown>")
             + ", binaryFile="        + Objects.toString(binaryFile, "<unknown>")
             + ", binaryVersion="     + Objects.toString(binaryVersion, "<unknown>")
             + ", binaryContent="     + binaryContent
             + ", binaryTimestamp="   + dateString(binaryTimestamp, "<unknown>");
    }

    // ----- internal ------------------------------------------------------------------------------

    /**
     * Recursively collect all files matching the optional extension within the specified directory,
     * returning them as a stream in a stable, repeatable order.
     *
     * @param dir  a directory
     * @param ext  an optional extension to match; otherwise null
     *
     * @return a stream of matching non-directory files
     */
    private Stream<File> collectFiles(File dir, String ext) {
        final var children = new TreeMap<String, File>(String.CASE_INSENSITIVE_ORDER);
        for (File child : listFiles(dir)) {
            String name = child.getName();
            if (ext == null || ext.equalsIgnoreCase(getExtension(name))) {
                children.put(name, child);
            }
        }

        return children.values().stream()
                .flatMap(child -> child.isDirectory()
                        ? collectFiles(child, ext)
                        : Stream.of(child));
    }

    // ----- source tree ---------------------------------------------------------------------------

    /**
     * A source-tree entry. The directory flag describes the input snapshot, so a host can supply
     * files and packages that have not yet been saved to disk.
     */
    public record SourceEntry(File file, boolean directory) {}

    /**
     * Parses a source file of the module into its syntax tree.
     */
    @FunctionalInterface
    public interface SourceParser {
        /**
         * @param source  the source file
         * @param errs    the listener for the source's errors
         *
         * @return the source's syntax tree
         */
        StatementBlock parse(Source source, ErrorListener errs);
    }

    /**
     * List the immediate source-tree entries of a directory. Hosts overriding this together with
     * {@link #readSource} must use one consistent input snapshot for the entire compilation.
     * Resource lookup remains based on the original disk locations.
     *
     * @param directory  the directory to enumerate
     * @return the entries, including directories needed to assemble nested packages
     */
    protected List<SourceEntry> sourceEntries(File directory) {
        return listFiles(directory).stream()
                .map(file -> new SourceEntry(file, file.isDirectory()))
                .toList();
    }

    /**
     * Read the text of a discovered source file. Hosts may override this to supply unsaved text
     * while retaining the file's identity and resource directory. Use a fresh ModuleInfo for each
     * compilation; source trees and their text are cached for this instance.
     *
     * @param file  the discovered source file, resolved by ModuleInfo; hosts should normalize
     *              overlay keys to the same canonical paths
     *
     * @return the source characters, owned by the caller
     *
     * @throws IOException if the source cannot be read
     */
    protected char[] readSource(File file)
            throws IOException {
        return readFileChars(file);
    }

    /**
     * When working with a source code tree and given a "module file", produce a source tree of
     * the desired processing stage.
     *
     * @param errs  the reporting and cancellation listener for this attempt
     *
     * @return the root {@link Node} of the tree, or null if the ModuleInfo does not know the source
     *         location, or if serious errors occur loading the source tree
     */
    public Node getSourceTree(@NotNull ErrorListener errs) {
        return getSourceTree(errs, STANDARD_PARSER);
    }

    /**
     * Assemble the source tree using an attempt-owned source parser. This supports explicit
     * partial analysis while retaining the same source snapshot, resources and package assembly.
     * The parser must report other syntax errors to its supplied listener; incomplete syntax
     * must never be passed to ordinary compilation. Use a fresh ModuleInfo for each attempt.
     *
     * @param errs   the diagnostic listener and abort policy for this operation
     * @param parse  the parser applied to each discovered source, with its diagnostic listener
     *
     * @return the assembled source root, or null if loading or parsing prevented assembly
     */
    public Node getSourceTree(@NotNull ErrorListener errs, SourceParser parse) {
        Objects.requireNonNull(errs, "errs");
        Objects.requireNonNull(parse, "parse");
        if (errs.isAbortDesired()) {
            return null;
        }
        if (sourceNode != null) {
            return sourceNode;
        }

        File srcDir  = getSourceDir();
        File srcFile = getSourceFile();
        if (srcDir == null || srcFile == null) {
            return null;
        }

        if (isSourceTree()) {
            assert fileName != null;
            File subDir = new File(srcDir, fileName);
            DirNode dirNode = new DirNode(/*parent=*/null, subDir, srcFile);
            dirNode.buildSourceTree();
            sourceNode = dirNode;
        } else {
            sourceNode = new FileNode(null, srcFile);
        }
        sourceNode.logErrors(errs);
        if (errs.hasSeriousErrors() || errs.isAbortDesired()) {
            return null;
        }

        sourceNode.parse(errs, parse);
        sourceNode.logErrors(errs);
        if (errs.hasSeriousErrors() || errs.isAbortDesired()) {
            return null;
        }

        sourceNode.registerNames();
        sourceNode.logErrors(errs);
        if (errs.hasSeriousErrors() || errs.isAbortDesired()) {
            return null;
        }

        sourceNode.linkParseTrees();
        sourceNode.logErrors(errs);
        if (errs.hasSeriousErrors() || errs.isAbortDesired()) {
            return null;
        }

        return sourceNode;
    }

    /**
     * @return true once {@link #getSourceTree} has begun to assemble this module's sources,
     *         whatever came of it: the sources it read stay with this ModuleInfo, which therefore
     *         serves one attempt
     */
    public boolean isSourceTreeLoaded() {
        return sourceNode != null;
    }

    /**
     * Read the source trees retained by the last loading attempt, including recovered syntax
     * when {@link #getSourceTree(ErrorListener)} could not assemble the module. This does not load,
     * parse, register names or link trees. Synthetic package sources are excluded.
     *
     * @return a snapshot of the available per-file syntax; these trees may be incomplete and
     *         must not be used for semantic compilation after a loading/parsing error
     */
    public List<StatementBlock> getParsedSources() {
        var sources = new ArrayList<StatementBlock>();
        collectParsedSources(sourceNode, sources);
        return List.copyOf(sources);
    }

    private void collectParsedSources(Node node, List<StatementBlock> sources) {
        switch (node) {
            case DirNode dir -> {
                collectParsedSources(dir.sourceNode(), sources);
                dir.classNodes().values().forEach(file -> collectParsedSources(file, sources));
                dir.packageNodes().forEach(pkg -> collectParsedSources(pkg, sources));
            }
            // a FileNode with a file is a .x source; the one without is an implied package's
            // synthetic source
            case FileNode file when file.file() != null && file.ast() instanceof StatementBlock block ->
                    sources.add(block);
            case null, default -> {
            }
        }
    }

    /**
     * Represents either a module/package or a class source node.
     */
    public abstract class Node
            implements ErrorListener {
        /**
         * Construct a Node.
         *
         * @param parent  the parent node
         * @param file    the file that this node will represent
         */
        protected Node(DirNode parent, File file) {
            // at least one of the parameters is required
            assert parent != null || file != null;

            m_parent = parent;
            m_file   = file;
        }

        /**
         * @return the parent of this node
         */
        public DirNode parent() {
            return m_parent;
        }

        /**
         * @return the root node
         */
        public Node root() {
            return m_parent == null ? this : m_parent.root();
        }

        /**
         * @return the node representing the module
         */
        public FileNode module() {
            Node rootNode = root();
            if (rootNode instanceof DirNode rootDir) {
                return rootDir.sourceNode();
            } else {
                return (FileNode) rootNode;
            }
        }

        /**
         * @return the ModuleInfo for the module
         */
        public ModuleInfo moduleInfo() {
            return ModuleInfo.this;
        }

        /**
         * @return the depth of this node
         */
        public int depth() {
            return parent() == null ? 0 : 1 + parent().depth();
        }

        /**
         * @return the file that this node represents
         */
        public File file() {
            return m_file;
        }

        /**
         * @return the ResourceDir for this node; never null
         */
        @SuppressWarnings("unused")
        public abstract ResourceDir resourceDir();

        /**
         * @return the child directory name for this node's ResourceDir compared to its parent's,
         *         or null to indicate that the parent's ResourceDir should be used
         */
        @SuppressWarnings("unused")
        protected String resourcePathPart() {
            return null;
        }

        /**
         * Load and parse the source code, as necessary.
         */
        public abstract void parse();

        /**
         * Parse while observing the host's abort request. The no-argument entry point is retained
         * for CLI consumers that drain the node's diagnostics themselves.
         *
         * @param errs  the diagnostic listener and abort policy for this operation
         */
        public void parse(ErrorListener errs) {
            if (!errs.isAbortDesired()) {
                parse();
            }
        }

        /**
         * Parse with an attempt-owned strategy; existing custom nodes retain their own parser.
         *
         * @param errs   the diagnostic listener and abort policy for this operation
         * @param parse  the parser applied to each discovered source, with its diagnostic listener
         */
        public void parse(ErrorListener errs, SourceParser parse) {
            parse(errs);
        }

        /**
         * Collect the various top-level type names within the module.
         */
        public abstract void registerNames();

        /**
         * Link the various nodes of the module together
         */
        public void linkParseTrees() {
        }

        /**
         * @return the name of this node
         */
        public abstract String name();

        /**
         * @return a descriptive name for this node
         */
        @SuppressWarnings("unused")
        public abstract String descriptiveName();

        /**
         * @return the parsed AST from this node
         */
        public abstract Statement ast();

        /**
         * @return the type (from the parsed AST) of this node
         */
        public abstract TypeCompositionStatement type();

        @Override
        public void log(ErrorInfo err) {
            errs().log(err);
        }

        @Override
        public boolean isAbortDesired() {
            return f_errs.isAbortDesired();
        }

        @Override
        public boolean hasSeriousErrors() {
            return f_errs.hasSeriousErrors();
        }

        @Override
        public boolean hasError(String sCode) {
            return f_errs.hasError(sCode);
        }

        /**
         * @return the list containing any errors accumulated on (or under) this node
         */
        public ErrorList errs() {
            return f_errs;
        }

        /**
         * Log any errors accumulated on (or under) this node
         */
        public void logErrors(ErrorListener errs) {
            f_errs.logTo(errs);
            f_errs.clear();
        }

        // ----- fields ------------------------------------------------------------------------

        /**
         * The parent node, or null.
         */
        protected DirNode m_parent;

        /**
         * The file that this node is based on.
         */
        protected File m_file;

        /**
         * The cached ResourceDir for this Node.
         */
        protected ResourceDir m_resdir;

        /**
         * The errors accumulated on (or under) this node. A Node is an ErrorListener, so it has
         * to be able to answer for what it has seen from the moment it exists; the list is built
         * with the node, so the three queries above answer for it from the start, and two threads
         * can't build two lists and keep different halves of the errors.
         */
        private final ErrorList f_errs = new ErrorList();
    }

    /**
     * A source directory or file node. Its parsing goes through a caller-selected parser; the
     * shorter entry points use the standard parser, and the no-argument form discards the
     * diagnostics it would report.
     */
    public abstract class SourceNode
            extends Node {
        /**
         * Construct a SourceNode.
         *
         * @param parent  the parent node
         * @param file    the file that this node will represent
         */
        protected SourceNode(DirNode parent, File file) {
            super(parent, file);
        }

        /**
         * Parse this node and all nodes it contains.
         */
        @Override
        public void parse() {
            parse(silent(DISCARD));
        }

        @Override
        public void parse(ErrorListener errs) {
            parse(errs, STANDARD_PARSER);
        }

        @Override
        public abstract void parse(ErrorListener errs, SourceParser parse);
    }

    /**
     * A DirNode represents a source directory, which corresponds to a module or package.
     */
    public class DirNode
            extends SourceNode {
        /**
         * Construct the root DirNode.
         *
         * @param parent   the parent node, which is null for the root node
         * @param dir      the directory that this node will represent
         * @param fileSrc  the file for the package.x file (or null if it does not exist)
         */
        DirNode(DirNode parent, File dir, File fileSrc) {
            super(parent, dir);

            m_fileSrc = fileSrc;
            if (fileSrc != null) {
                m_nodeSrc = new FileNode(this, fileSrc);
            }
        }

        /**
         * Build a subtree of nodes that are contained within this node.
         */
        void buildSourceTree() {
            File thisDir = file();
            List<SourceEntry> entries = sourceEntries(thisDir);
            var directories = entries.stream().filter(SourceEntry::directory)
                    .map(entry -> entry.file().getName()).collect(Collectors.toSet());
            var files = entries.stream().filter(entry -> !entry.directory())
                    .map(entry -> entry.file().getName()).collect(Collectors.toSet());
            for (SourceEntry entry : entries) {
                File file = entry.file();
                String name = file.getName();
                if (entry.directory()) {
                    // if the directory has no corresponding ".x" file, then it is an implied package;
                    // ignore invalid package names; they wouldn't have compiled anyway
                    if (!files.contains(name + ".x") && Lexer.isValidIdentifier(name)) {
                        DirNode child = new DirNode(this, file, null);
                        packageNodes().add(child);
                        child.buildSourceTree();
                    }
                } else if (name.endsWith(".x")) {
                    // if there is a directory by the same name (minus the ".x"), then recurse to create
                    // a subtree
                    File subDir = new File(thisDir, removeExtension(name));
                    if (directories.contains(subDir.getName())) {
                        // create a subtree
                        DirNode child = new DirNode(this, subDir, file);
                        packageNodes().add(child);
                        child.buildSourceTree();
                    } else {
                        // it's a source file
                        classNodes().put(file, new FileNode(this, file));
                    }
                }
            }
        }

        /**
         * @return the simple package name, or if this is a module, the fully qualified module name
         */
        @Override
        public String name() {
            return file().getName();
        }

        @Override
        public String descriptiveName() {
            if (parent() == null) {
                return "module " + name();
            }

            final var sb = new StringBuilder()
                .append("package ")
                .append(name());

            DirNode node = parent();
            while (node.parent() != null) {
                sb.insert(8, node.name() + '.');
                node = node.parent();
            }

            return sb.toString();
        }

        @Override
        public ResourceDir resourceDir() {
            if (m_resdir == null) {
                DirNode     parent    = parent();
                ResourceDir parentDir = parent == null
                        ? ModuleInfo.this.getResourceDir()
                        : parent.resourceDir();
                m_resdir = parentDir.getDirectory(resourcePathPart());

                // if no resources could be found, use an empty ResourceDir; this is helpful because
                // we can't "cache" the null result, and the caller doesn't have to check for null,
                // either
                if (m_resdir == null) {
                    m_resdir = NoResources;
                }
            }
            return m_resdir;
        }

        @Override
        protected String resourcePathPart() {
            String name = file().getName();
            int    dot  = name.indexOf('.');
            return dot >= 0 ? name.substring(0, dot) : name;
        }

        @Override
        public void parse(ErrorListener errs, SourceParser parse) {
            if (errs.isAbortDesired()) {
                return;
            }
            if (m_nodeSrc == null) {
                // provide a default implementation
                assert m_parent != null;
                m_nodeSrc = new FileNode(this, "package " + file().getName() + "{}");
            }
            m_nodeSrc.parse(errs, parse);

            for (FileNode cmpFile : m_mapClzNodes.values()) {
                cmpFile.parse(errs, parse);
            }

            for (DirNode child : m_listPkgNodes) {
                child.parse(errs, parse);
            }
        }

        /**
         * Go through all the packages and types in this package and register their names.
         */
        public void registerNames() {
            // code was created by the parse phase if there was none
            assert sourceNode() != null;

            sourceNode().registerNames();

            for (FileNode clz : classNodes().values()) {
                clz.registerNames();
                registerName(clz.name(), clz);
            }

            for (DirNode pkg : packageNodes()) {
                pkg.registerNames();
                registerName(pkg.name(), pkg);
            }
        }

        /**
         * Register a node under a specified name.
         *
         * @param name  a name that must not conflict with any other child's name; if null, the
         *              request is ignored because it is assumed that an error has already been
         *              raised
         * @param node  the child node to register with the specified name
         */
        public void registerName(String name, Node node) {
            if (name != null) {
                if (children().containsKey(name)) {
                    error(DUP_NAME, NOWHERE, name, descriptiveName());
                } else {
                    children().put(name, node);
                }
            }
        }

        @Override
        public void linkParseTrees() {
            Node nodePkg = sourceNode();
            if (nodePkg == null) {
                error(MISSING_PKG_NODE, NOWHERE, descriptiveName());
            } else {
                TypeCompositionStatement typePkg = nodePkg.type();

                for (FileNode nodeClz : classNodes().values()) {
                    typePkg.addEnclosed(nodeClz.ast());
                }

                for (DirNode nodeNestedPkg : packageNodes()) {
                    // nest the package within this package
                    typePkg.addEnclosed(nodeNestedPkg.sourceNode().ast());

                    // recursively nest the classes and packages of the nested package within it
                    nodeNestedPkg.linkParseTrees();
                }
            }
        }

        @Override
        public Statement ast() {
            return sourceNode() == null ? null : sourceNode().ast();
        }

        @Override
        public TypeCompositionStatement type() {
            return sourceNode() == null ? null : sourceNode().type();
        }

        @Override
        public ErrorList errs() {
            if (sourceNode() != null) {
                return sourceNode().errs();
            }

            return null;
        }

        @Override
        public void logErrors(ErrorListener errs) {
            super.logErrors(errs);

            if (sourceNode() != null) {
                sourceNode().logErrors(errs);
            }

            for (FileNode clz : classNodes().values()) {
                clz.logErrors(errs);
            }

            for (DirNode pkg : packageNodes()) {
                pkg.logErrors(errs);
            }
        }

        /**
         * @return the module, package, or class source file, or null if none
         */
        @SuppressWarnings("unused")
        public File sourceFile() {
            return m_fileSrc;
        }

        /**
         * @return the corresponding node for the {@link #sourceFile()}
         */
        public FileNode sourceNode() {
            return m_nodeSrc;
        }

        /**
         * @return the list of child nodes that are packages
         */
        public List<DirNode> packageNodes() {
            return m_listPkgNodes;
        }

        /**
         * @return the map containing all class nodes by file
         */
        public ListMap<File, FileNode> classNodes() {
            return m_mapClzNodes;
        }

        /**
         * @return the map containing all children by name
         */
        public Map<String, Node> children() {
            return m_mapChildren;
        }

        @Override
        public String toString() {
            Node parent = parent();
            return parent == null
                    ? '/' + name() + '/'
                    : parent + name() + '/';
        }

        // ----- fields ------------------------------------------------------------------------

        /**
         * The module.x or package.x file, or null.
         */
        private final File m_fileSrc;

        /**
         * The node for the module, package, or class source.
         */
        private FileNode m_nodeSrc;

        /**
         * The classes nested directly in the module or package.
         */
        private final ListMap<File, FileNode> m_mapClzNodes = new ListMap<>();

        /**
         * The packages nested directly in the module or package.
         */
        private final List<DirNode> m_listPkgNodes = new ArrayList<>();

        /**
         * The child nodes (both packages and classes) nested directly in the module or package.
         */
        private final Map<String, Node> m_mapChildren = new HashMap<>();
    }

    /**
     * A FileNode represents an individual ".x" source file.
     */
    public class FileNode
            extends SourceNode {
        /**
         * Construct a FileNode.
         *
         * @param parent  the parent node
         * @param file    the file that this node will represent
         */
        FileNode(DirNode parent, File file) {
            super(parent, file);
            m_text = null;
        }

        /**
         * Construct a FileNode from the code that would have been in a file.
         *
         * @param code  the source code
         */
        public FileNode(DirNode parent, String code) {
            super(parent, null);
            m_text = code;
        }

        @Override
        public int depth() {
            int     cDepth     = super.depth();
            DirNode nodeParent = parent();
            if (nodeParent != null && nodeParent.parent() == null) {
                // this is a synthetic "root" parent
                --cDepth;
            }
            return cDepth;
        }

        @Override
        public String name() {
            TypeCompositionStatement stmtType = type();
            if (stmtType != null) {
                return stmtType.getName();
            }

            File file = file();
            if (file != null) {
                String sName = file().getName();
                if (sName.endsWith(".x")) {
                    sName = sName.substring(0, sName.length() - 2);
                }
                return sName;
            }

            DirNode parent = parent();
            return parent == null
                    ? "<unknown>"
                    : parent.file().getParent();
        }

        @Override
        public String descriptiveName() {
            return m_stmtType == null
                    ? file().getAbsolutePath()
                    : type().getCategory().getId().TEXT + ' ' + name();
        }

        @Override
        public ResourceDir resourceDir() {
            if (m_resdir == null) {
                DirNode parent = parent();
                if (parent == null || parent.parent() == null && isPackageSource()) {
                    // this is the root node; use the root ResourceDir
                    m_resdir = ModuleInfo.this.getResourceDir();
                } else if (isPackageSource()) {
                    m_resdir = parent.parent().resourceDir();
                } else {
                    m_resdir = parent.resourceDir();
                }
            }
            return m_resdir;
        }

        /**
         * @return true iff this FileNode is the node that represents the module or package code for
         *         the DirNode that contains this node (or if this is a single file module)
         */
        public boolean isPackageSource() {
            DirNode parent = parent();
            return parent == null || this == parent.sourceNode();
        }

        /**
         * @return the source code text for this node, or an empty array if the source code is
         *         unavailable
         */
        public char[] content() {
            if (m_text != null) {
                return m_text.toCharArray();
            }

            try {
                return readSource(m_file);
            } catch (IOException e) {
                error(READ_FAILURE, NOWHERE, m_file, e);
            }

            return new char[0];
        }

        /**
         * @return the source code for this node
         */
        public Source source() {
            if (m_source == null) {
                m_source = new Source(this);
            }

            return m_source;
        }

        /**
         * Determine the File referenced by the provided path string, relative to this node.
         *
         * @param path  a path string composed of any legal sequence of a "/" root path indicator,
         *               a "./" current directory indicator, "." directories, ".." parent
         *               directories, named directories, and a file name, following the rules
         *               defined in the Ecstasy BNF
         *
         * @return a File, a ResourceDir, or null if unresolvable
         */
        public Object resolveResource(String path) {
            String resPath = path;
            ResourceDir dir;
            if (resPath.startsWith("/")) {
                resPath = resPath.substring(1);
                if (resPath.startsWith("/")) {
                    return null;
                }

                dir = ModuleInfo.this.getResourceDir();
            } else {
                dir = resourceDir();
            }

            boolean fRequireDir = resPath.endsWith("/");
            if (fRequireDir) {
                resPath = resPath.substring(0, resPath.length() - 1);
                if (resPath.endsWith("/")) {
                    return null;
                }
            }

            if (dir == null || resPath.isEmpty()) {
                return dir;
            }

            String[] segments = parseDelimitedString(resPath, '/');
            for (int i = 0, last = segments.length - 1; i <= last; ++i) {
                String segment = segments[i];
                if (segment.isEmpty() || ".".equals(segment)) {
                    // nothing to do
                } else if ("..".equals(segment)) {
                    dir = dir.getParent();
                    if (dir == null) {
                        return null;
                    }
                } else {
                    Object resource = dir.getByName(segment);
                    if (resource instanceof ResourceDir subDir) {
                        dir = subDir;
                    } else {
                        return i == last && !fRequireDir ? resource : null;
                    }
                }
            }
            return dir;
        }

        @Override
        public void parse(ErrorListener errs, SourceParser parse) {
            if (errs.isAbortDesired()) {
                return;
            }
            Source source = source();
            try {
                m_stmtAST = parse.parse(source, ErrorListener.cancellable(this, errs::isAbortDesired));
            } catch (CompilerException e) {
                if (!hasSeriousErrors() && !errs.isAbortDesired()) {
                    fatal(Parser.FATAL_ERROR, in(source, source.getPosition(), source.getPosition()));
                }
            }
        }

        @Override
        public void registerNames() {
            // this can only happen if the errors were ignored
            Statement stmt = ast();
            if (stmt != null) {
                m_stmtType = (TypeCompositionStatement) (stmt instanceof StatementBlock sb
                        ? sb.getStatements().getLast()
                        : stmt);
            }
        }

        @Override
        public Statement ast() {
            return m_stmtAST;
        }

        @Override
        public TypeCompositionStatement type() {
            return m_stmtType;
        }

        @Override
        public String toString() {
            String text = "";

            Node parent = parent();
            if (parent != null) {
                text = parent.toString();
                if (text.endsWith("/")) {
                    text = text.substring(0, text.length() - 1);
                }
            }

            return text + name() + ".x";
        }

        // ----- fields ------------------------------------------------------------------------

        /**
         * The source code text for the file node.
         */
        private final String             m_text;

        /**
         * The Source object code for the file node; lazily created.
         */
        private Source                   m_source;

        /**
         * The AST for the source code, once it has been parsed.
         */
        private Statement                m_stmtAST;

        /**
         * The primary class (or another type) that the source file declares.
         */
        private TypeCompositionStatement m_stmtType;
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Check if the specified source or binary file contains a module, and if so, return the
     * module's name.
     *
     * @param file  the file (source or binary) to examine
     *
     * @return the module's name if the file declares a module; null otherwise
     */
    public static String extractModuleName(File file) {
        if (file.exists() && file.canRead()) {
            String name = file.getName();
            if (isExplicitSourceFile(name)) {
                try {
                    Source source = new Source(file);
                    Parser parser = new Parser(source, silent(DISCARD));
                    return parser.parseModuleNameIgnoreEverythingElse();
                } catch (CompilerException | IOException _) {}
            } else if (isExplicitCompiledFile(name)) {
                try {
                    return new FileStructure(file).getModuleId().getName();
                } catch (IOException _) {}
            }
        }

        return null;
    }

    /**
     * Determine if the specified module name is an explicit Ecstasy source or compiled module file
     * name.
     *
     * @param sFile  a module name or file name
     *
     * @return true iff the passed name is an explicit Ecstasy source or compiled module file name
     */
    public static boolean isExplicitEcstasyFile(String sFile) {
        String sExt = getExtension(sFile);
        return "x".equalsIgnoreCase(sExt) || "xtc".equalsIgnoreCase(sExt);
    }

    /**
     * Determine if the specified module name is an explicit Ecstasy source file name.
     *
     * @param sFile  a module name or file name
     *
     * @return true iff the passed name is an explicit Ecstasy source or compiled module file name
     */
    public static boolean isExplicitSourceFile(String sFile) {
        String sExt = getExtension(sFile);
        return "x".equalsIgnoreCase(sExt);
    }

    /**
     * Obtain an array of files from the specified directory that are Ecstasy source files.
     *
     * @param dir  a directory that may contain Ecstasy source files
     *
     * @return a list of zero or more source files
     */
    public static List<File> sourceFiles(File dir) {
        return listFiles(dir, "x");
    }

    /**
     * Determine if the specified module name is an explicit Ecstasy compiled module file name.
     *
     * @param sFile  a module name or file name
     *
     * @return true iff the passed name is an explicit Ecstasy source or compiled module file name
     */
    public static boolean isExplicitCompiledFile(String sFile) {
        String sExt = getExtension(sFile);
        return "xtc".equalsIgnoreCase(sExt);
    }

    /**
     * Obtain a list of files from the specified directory that are Ecstasy compiled module files.
     *
     * @param dir  a directory that may contain Ecstasy compiled module files
     *
     * @return a list of zero or more compiled module files
     */
    public static List<File> compiledFiles(File dir) {
        return listFiles(dir, "xtc");
    }

    /**
     * @param dir  a directory
     *
     * @return true iff the directory appears to be a project directory
     */
    @SuppressWarnings("unused")
    public static boolean isProjectDir(File dir) {
        return dir != null && dir.isDirectory() &&
            (new File(dir, "src"   ).exists() && !new File(dir, "src.x"   ).exists() ||
             new File(dir, "source").exists() && !new File(dir, "source.x").exists());
    }

    /**
     * Walk up the directory tree to find a project directory (or make the best guess).
     *
     * @param dir  the directory to start from
     *
     * @return the best-guess project directory
     */
    public static File projectDirFromSubDir(File dir) {
        assert dir != null;

        String name   = dir.getName();
        File   curDir = dir;
        File   prjDir;
        if (   "build" .equalsIgnoreCase(name)
            || "target".equalsIgnoreCase(name)) {
            prjDir = curDir.getParentFile();
        } else {
            prjDir = curDir;

            if (   "x"      .equalsIgnoreCase(name)
                || "xtc"    .equalsIgnoreCase(name)
                || "ecstasy".equalsIgnoreCase(name)) {
                curDir = prjDir.getParentFile();
                if (curDir == null) {
                    return prjDir;
                }
                prjDir = curDir;
                name   = curDir.getName();
            }

            if (   "main".equalsIgnoreCase(name)
                || "test".equalsIgnoreCase(name)) {
                curDir = prjDir.getParentFile();
                if (curDir == null) {
                    return prjDir;
                }
                prjDir = curDir;
                name   = curDir.getName();
            }

            if (   "src"   .equalsIgnoreCase(name)
                || "source".equalsIgnoreCase(name)) {
                curDir = prjDir.getParentFile();
                if (curDir == null) {
                    return prjDir;
                }
                prjDir = curDir;
            }
        }

        if (prjDir == null) {
            prjDir = curDir;
        }

        return prjDir;
    }

    /**
     * Given a project directory, produce the best guess at the location of the source directory.
     *
     * @param prjDir  the project directory
     *
     * @return the best guess at the location of the source directory
     */
    public static File sourceDirFromPrjDir(File prjDir) {
        assert prjDir != null;

        // Locate the source directory by drilling down through conventional project structures.
        // Tries paths like: prjDir/src/main/x/ or prjDir/source/main/ecstasy/ etc.
        // Each level is optional; we stop when source files are found or no more subdirs match.
        File curDir = prjDir;

        for (int level = 0; level <= 2; level++) {
            if (!sourceFiles(curDir).isEmpty()) {
                return curDir;
            }

            // Try to find a subdirectory at any level from 'level' onward
            File subDir = findSourceSubDir(curDir, level);
            if (subDir == null) {
                break;  // No matching subdirectory found at any remaining level
            }
            curDir = subDir;
        }

        // Check for source files in the final directory we descended to
        if (!sourceFiles(curDir).isEmpty()) {
            return curDir;
        }

        return prjDir;
    }

    /**
     * Given a project directory, find the conventional source directory, as
     * {@link #sourceDirFromPrjDir(File)} does, that has the source file of the specified name,
     * also past directories with other source files; or else the project's conventional test
     * source directory, such as ./src/test/x, when it has the file, as it has a test module that
     * "xtc init" makes.
     *
     * @param prjDir    the project directory
     * @param fileName  the name of the source file, without its ".x" extension
     *
     * @return the source directory with that file, or null if none has it
     */
    public static File sourceDirFromPrjDir(File prjDir, String fileName) {
        assert prjDir != null && fileName != null;
        File found = mainSourceDirWith(prjDir, fileName);
        if (found != null) {
            return found;
        }
        File testDir = conventionalSourceDir(prjDir, "test");
        return testDir != null && new File(testDir, fileName + ".x").isFile() ? testDir : null;
    }

    private static File mainSourceDirWith(File prjDir, String fileName) {
        File curDir = prjDir;
        for (int level = 0; level <= 2; level++) {
            if (new File(curDir, fileName + ".x").isFile()) {
                return curDir;
            }
            File subDir = findSourceSubDir(curDir, level);
            if (subDir == null) {
                return null;
            }
            curDir = subDir;
        }
        return new File(curDir, fileName + ".x").isFile() ? curDir : null;
    }

    /**
     * Find the project's conventional source directory of a source set, such as ./src/main/x or
     * ./src/test/x: one of "src" or "source", then the set's name, then one of "x", "xtc" or
     * "ecstasy".
     *
     * @param prjDir  the project directory
     * @param set     the name of the source set, such as "main" or "test"
     *
     * @return the directory, or null if the project has none
     */
    private static File conventionalSourceDir(File prjDir, String set) {
        for (String src : List.of("src", "source")) {
            for (String lang : List.of("x", "xtc", "ecstasy")) {
                File dir = new File(new File(new File(prjDir, src), set), lang);
                if (dir.isDirectory()) {
                    return dir;
                }
            }
        }
        return null;
    }

    /**
     * Find a conventional source subdirectory starting from the given level.
     * Levels represent the typical project structure:
     * <ul>
     *   <li>Level 0: "src" or "source"</li>
     *   <li>Level 1: "main" (note: explicitly NOT "test")</li>
     *   <li>Level 2: "x", "xtc", or "ecstasy"</li>
     * </ul>
     *
     * @param dir   the directory to search in
     * @param level the starting level (0-2)
     * @return the first matching subdirectory, or null if none found
     */
    private static File findSourceSubDir(File dir, final int level) {
        for (int i = level; i <= 2; i++) {
            File subDir = switch (i) {
                case 0 -> firstDirectory(dir, "src", "source");
                case 1 -> firstDirectory(dir, "main");
                case 2 -> firstDirectory(dir, "x", "xtc", "ecstasy");
                default -> null;
            };
            if (subDir != null) {
                return subDir;
            }
        }
        return null;
    }

    /**
     * Return the first subdirectory that exists from the given list of names.
     *
     * @param parent the parent directory
     * @param names  the subdirectory names to try
     * @return the first existing subdirectory, or null if none exist
     */
    private static File firstDirectory(File parent, String... names) {
        return Stream.of(names)
                .map(name -> new File(parent, name))
                .filter(File::isDirectory)
                .findFirst()
                .orElse(null);
    }

    /**
     * Given a project directory, produce the best guess at the location of the binary (compiled
     * module) directory.
     *
     * @param prjDir  the project directory
     *
     * @return the best guess at the location of the binary directory
     */
    public static File binaryDirFromPrjDir(File prjDir) {
        assert prjDir != null;

        File subDir;
        if ((subDir = new File(prjDir, "build")).isDirectory() ||
            (subDir = new File(prjDir, "target")).isDirectory()) {
            return subDir;
        }

        if (!sourceFiles(prjDir).isEmpty() || !compiledFiles(prjDir).isEmpty()) {
            return prjDir;
        }

        // we assume that the absence of either source or compiled files in the project directory
        // implies that the build (or target) directory has not been created yet, which is a common
        // condition after a "clean" build command
        return new File(prjDir, "build");
    }

    // ----- fields --------------------------------------------------------------------------------

    private enum Status  {Unknown, NotExists, Exists}
    private enum Content {Unknown, Invalid, Module}

    /**
     * The parser used when a caller does not supply its own.
     */
    private static final SourceParser STANDARD_PARSER =
            (source, listener) -> new Parser(source, listener).parseSource();

    private final File    fileSpec;       // original file spec that was used to create this info
    private final boolean deduce;         // use knowledge of common file layouts to find locations
    private final boolean qualify;        // name the binary after the qualified module name
    private String        fileName;       // selected file name, without the file extension
    private String        moduleName;     // the module name (potentially qualified)
    private File          projectDir;     // the directory containing the "project"

    private final Status  sourceStatus;
    private File          sourceDir;      // directory containing source code
    private File          sourceFile;     // the "module root" source code file
    private boolean       sourceIsTree;   // true iff the module sources include subdirectories
    private Content       sourceContent = Content.Unknown;  // what is known about the module source file content
    private long          sourceTimestamp;// last known change to a source file
    private Node          sourceNode;     // root node of the source tree

    private ResourceDir   resourceDir;
    private long          resourceTimestamp;

    private Status        binaryStatus = Status.Unknown;
    private File          binaryDir;
    private File          binaryFile;
    private Version       binaryVersion;
    private Content       binaryContent = Content.Unknown;  // what is known about the compiled module file content
    private long          binaryTimestamp;
}
