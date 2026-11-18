package org.xtclang._native.fs;

import java.io.FileNotFoundException;
import java.io.IOException;

import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.fs.AccessDenied;
import org.xtclang.ecstasy.fs.File;
import org.xtclang.ecstasy.fs.FileAlreadyExists;
import org.xtclang.ecstasy.fs.FileNotFound;
import org.xtclang.ecstasy.fs.Path;
import org.xtclang.ecstasy.fs.Directory;
import org.xtclang.ecstasy.fs.FileStore;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

import org.xvm.util.Files;

/**
 * The native implementation of {@code _native.fs.OSFileStore}.
 */
@JitGenerated
public class OSFileStore
        extends nObject
        implements FileStore {

    private OSFileStore() {
        super(null);
    }

    /**
     * The primitive constructor
     * {@code construct(OSStorage storage, Boolean readOnly)}
     */
    @JitGenerated
    public static OSFileStore $new$p(Ctx ctx, boolean async, OSStorage storage, boolean readOnly) {
        // this method is declared so that other native code can call the constructor
        // the JIT will generate the code for this method from the natural code in
        // _native.fs.OSFileStore.x
        return null;
    }

    /**
     * The native implementation of {@code @Lazy Directory root.calc()}.
     */
    @JitGenerated
    public Directory root$get(Ctx ctx, boolean async) {
        // this method is declared so that other native code can access the root directory property
        // the JIT will generate the code for this method from the natural code in
        // _native.fs.OSFileStore.x
        return null;
    }

    /**
     * The native implementation of {@code @RO Int capacity;}.
     */
    public long capacity$get$p(Ctx ctx, boolean async) {
        return Files.totalSpace();
    }

    /**
     * The native implementation of {@code @RO Int bytesUsed;}.
     */
    public long bytesUsed$get$p(Ctx ctx, boolean async) {
        return Files.usedSpace();
    }

    /**
     * The native implementation of {@code @RO Int bytesFree;}.
     */
    public long bytesFree$get$p(Ctx ctx, boolean async) {
        return Files.freeSpace();
    }

    @Override
    @JitGenerated
    public boolean find$p(Ctx ctx, Path path) {
        return false;
    }

    @Override
    @JitGenerated
    public Object copy(Ctx ctx, Path source, Path dest) {
        return null;
    }

    @Override
    @JitGenerated
    public Object move(Ctx ctx, Path source, Path dest) {
        return null;
    }

    @Override
    @JitGenerated
    public FileStore ensureReadOnly(Ctx ctx) {
        return null;
    }

    /**
     * The native implementation of {@code Directory dirFor(Path path);}.
     */
    @Override
    public Directory dirFor(Ctx ctx, boolean async, Path path) {
        return dirFor(ctx, false, path.toString(ctx, false));
    }

    /**
     * The native implementation of {@code Directory dirFor(Path path);}.
     */
    @JitName
    public OSDirectory dirFor(Ctx ctx, boolean async, String pathString) {
        java.nio.file.Path path = OSFileNode.$toOsPath(ctx, pathString);
        return new OSDirectory(ctx, this, path);
    }

    /**
     * The native implementation of {@code File fileFor(Path path);}.
     */
    @Override
    public File fileFor(Ctx ctx, boolean async, Path path) {
        return fileFor(ctx, false, path.toString(ctx, false));
    }

    /**
     * The native implementation of {@code File fileFor(Path path);}.
     */
    @JitName
    public OSFile fileFor(Ctx ctx, boolean async, String pathString) {
        java.nio.file.Path path = OSFileNode.$toOsPath(ctx, pathString);
        return new OSFile(ctx, this, path);
    }

    /**
     * The native implementation of the OSFileStore.x method:
     * {@code OSDirectory|OSFile copyOrMove(Path sourcePath, String sourceStr, Path destPath,
     *                                      String destStr, Int operation)}.
     */
    @JitName
    public Object copyOrMove$p(Ctx ctx, boolean async, Path sourcePath, String sourceStr,
                               Path destPath, String destStr, long operation) {
        try {
            java.nio.file.Path pathSrc = OSFileNode.$toOsPath(ctx, sourceStr);
            Files.requireSource(pathSrc, sourceStr.toString());

            java.nio.file.Path pathDest   = OSFileNode.$toOsPath(ctx, destStr);
            java.nio.file.Path pathResult = Files.copyOrMove(
                    pathSrc, pathDest, destStr.toString(), operation);

            return OSFileNode.$nodeFor(ctx, this, pathResult);
        } catch (NoSuchFileException | FileNotFoundException e) {
            throw new FileNotFound(ctx).$init(ctx, false, e.getMessage(), sourcePath);
        } catch (FileAlreadyExistsException e) {
            throw new FileAlreadyExists(ctx).$init(ctx, false, e.getMessage(), destPath);
        } catch (SecurityException | AccessDeniedException e) {
            throw new AccessDenied(ctx).$init(ctx, false, e.getMessage(), destPath);
        } catch (IOException | InvalidPathException e) {
            throw Exception.$io(ctx, e.getMessage());
        }
    }

    @JitName
    @JitGenerated
    public boolean linkAsFile$p(Ctx ctx, OSFileNode pathString) {
        return false;
    }

    /**
     * The native implementation of the OSFileStore.x method:
     * {@code conditional OSFile linkAsFile(String pathString)}.
     */
    @JitName
    public boolean linkAsFile$p(Ctx ctx, boolean async, String pathString) {
        java.nio.file.Path pathSrc = OSFileNode.$toOsPath(ctx, pathString);
        // TODO implement native support for link files
        return false;
    }
}
