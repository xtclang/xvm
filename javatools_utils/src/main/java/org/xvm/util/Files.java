package org.xvm.util;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import java.nio.ByteBuffer;

import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.channels.NonReadableChannelException;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import java.nio.file.attribute.BasicFileAttributes;

import java.text.Normalizer;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.nio.file.Files.copy;
import static java.nio.file.Files.exists;
import static java.nio.file.Files.isDirectory;
import static java.nio.file.Files.isSameFile;
import static java.nio.file.Files.move;
import static java.nio.file.Files.notExists;
import static java.nio.file.Files.readAllBytes;
import static java.nio.file.Files.readAttributes;
import static java.nio.file.Files.walkFileTree;

/**
 * File system operations used by both XVM runtimes.
 */
public final class Files {
    private Files() {}

    // ----- file names ----------------------------------------------------------------------------

    /**
     * Obtain a form of a file name that two names share if a file system may take them for one. The
     * form is the same everywhere, and strict, so that what is built on one system can be copied to
     * another: two names can share it that the file system at hand, or even every one, keeps apart.
     *
     * @param name  a file name, without its directory
     *
     * @return the name without its case, through upper case, as "\u00DF" is "SS" there, and from
     *         lower case, as "\u1E9E" is "\u00DF" only there; and without how its letters are
     *         composed
     */
    public static String foldFileName(String name) {
        // decomposed first: a change of case can turn a mark within a letter into a letter of its own,
        // and the marks after it would no longer be put in order with those before it
        String decomposed = Normalizer.normalize(name, Normalizer.Form.NFD);
        return Normalizer.normalize(
                decomposed.toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    // ----- path conversion -----------------------------------------------------------------------

    /**
     * Convert an OS path to the '/'-separated form of an Ecstasy {@code Path}, which does not
     * recognize '\' as a separator. On Windows, see {@link #windowsToStorePath}; elsewhere, the
     * path is returned as is.
     *
     * @param path  an OS path
     *
     * @return the path in the form of an Ecstasy {@code Path}
     */
    public static String toStorePath(Path path) {
        return WINDOWS ? windowsToStorePath(path.toString(), CURRENT_DRIVE) : path.toString();
    }

    /**
     * Convert a path string to an OS path. Accepts both OS paths and the Ecstasy {@code Path} form
     * produced by {@link #toStorePath}; on Windows, see {@link #storeToWindowsPath}.
     *
     * @param sPath  an OS path or a path in the form of an Ecstasy {@code Path}
     *
     * @return the OS path
     */
    public static Path toOsPath(String sPath) {
        return Path.of(WINDOWS ? storeToWindowsPath(sPath) : sPath);
    }

    /**
     * Convert a Windows path to the form of an Ecstasy {@code Path}. Paths on the current drive are
     * rooted at "/" ("D:\a\b" and "\a\b" become "/a/b"), other drives become a leading segment
     * ("C:\a" becomes "/C:/a" and "C:\" becomes "/C:"), and any other path only has its separators
     * replaced. Works on any OS, so the Windows mapping can be tested everywhere.
     *
     * @param sPath          a Windows path, such as "C:\a\b"
     * @param sCurrentDrive  the drive of the current directory, such as "D:", or null if none
     *
     * @return the path in the form of an Ecstasy {@code Path}
     */
    static String windowsToStorePath(String sPath, String sCurrentDrive) {
        Matcher drive = WINDOWS_DRIVE_PATH.matcher(sPath);
        if (drive.matches()) {
            String sRest = toStoreSeparators(drive.group(2));
            if (drive.group(1).equalsIgnoreCase(sCurrentDrive)) {
                return SEPARATOR + sRest;
            }
            String sDrive = SEPARATOR + drive.group(1);
            return sRest.isEmpty() ? sDrive : sDrive + SEPARATOR + sRest;
        }
        Matcher rooted = WINDOWS_ROOTED_PATH.matcher(sPath);
        if (rooted.matches()) {
            return SEPARATOR + toStoreSeparators(rooted.group(1));
        }
        return toStoreSeparators(sPath);
    }

    /**
     * Convert a path in the form of an Ecstasy {@code Path} to a string that names the same Windows
     * path: "/C:/a" becomes "C:/a", and "/C:" becomes the drive root "C:/" rather than "C:", which
     * means the current directory on that drive. Any other path is returned as is. Works on any OS,
     * so the Windows mapping can be tested everywhere.
     *
     * @param sPath  a path in the form of an Ecstasy {@code Path}, or a Windows path
     *
     * @return a Windows path string
     */
    static String storeToWindowsPath(String sPath) {
        Matcher drive = DRIVE_STORE_PATH.matcher(sPath);
        if (drive.matches()) {
            String sRest = drive.group(2);
            return drive.group(1) + (sRest == null ? SEPARATOR : sRest);
        }
        return sPath;
    }

    /**
     * @return the drive of a Windows path, such as "C:" for "C:\a", or null if it has none
     */
    private static String driveOf(String sPath) {
        Matcher drive = WINDOWS_DRIVE_PATH.matcher(sPath);
        return drive.matches() ? drive.group(1) : null;
    }

    /**
     * @return the path with its Windows separators replaced by the separator of an Ecstasy {@code Path}
     */
    private static String toStoreSeparators(String sPath) {
        return sPath.replace("\\", SEPARATOR);
    }

    // ----- file store operations -----------------------------------------------------------------

    /**
     * Perform the requested filesystem operation on the backing file system.
     */
    public static Path copyOrMove(Path source, Path dest, String destString, long operation)
                throws IOException {
        if (operation != REPLACE) {
            // a rename must reject directory aliases that Files.move would accept as a no-op
            boolean conflict = operation == RENAME
                    ? exists(dest, LinkOption.NOFOLLOW_LINKS)
                    : exists(dest) && !isDirectory(dest);
            if (conflict) {
                throw new FileAlreadyExistsException("Could not overwrite file or directory: " + destString);
            }
        }

        return switch (Math.toIntExact(operation)) {
            case COPY         -> copy(source, dest);
            case MOVE, RENAME -> move(source, dest);
            case REPLACE      -> {
                BasicFileAttributes sourceAttrs = readAttributes(
                        source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                boolean replaceDirectory = sourceAttrs.isDirectory();
                boolean sourceIsDirectoryLink = sourceAttrs.isSymbolicLink()
                        && isDirectory(source);
                boolean destIsDirectory = replaceDirectory
                        ? isDirectory(dest, LinkOption.NOFOLLOW_LINKS)
                        : isDirectory(dest);
                if (sourceIsDirectoryLink
                        || (exists(dest, LinkOption.NOFOLLOW_LINKS)
                            && destIsDirectory != replaceDirectory)) {
                    throw new FileAlreadyExistsException(dest.toString(), null,
                            "Replacement requires matching file or directory types");
                }
                try {
                    yield move(source, dest, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    if (replaceDirectory) {
                        yield retryDirectoryReplacement(source, dest, e);
                    }
                    if (!(e instanceof AtomicMoveNotSupportedException
                          || e instanceof FileAlreadyExistsException)) {
                        throw e;
                    }
                    yield move(source, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            default -> throw new IllegalArgumentException("Unknown file operation: " + operation);
        };
    }

    private static Path retryDirectoryReplacement(Path source, Path dest, IOException atomicFailure)
            throws IOException {
        if (!isDirectory(dest, LinkOption.NOFOLLOW_LINKS)) {
            if (atomicFailure instanceof AtomicMoveNotSupportedException
                    || atomicFailure instanceof FileAlreadyExistsException) {
                return move(source, dest);
            }
            throw atomicFailure;
        }

        if (!isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            throw atomicFailure;
        }

        if (isSameFile(source, dest)) {
            return move(source, dest);
        }

        Path realSource = source.toRealPath();
        Path realDest   = dest.toRealPath();
        if (realSource.startsWith(realDest) || realDest.startsWith(realSource)) {
            throw atomicFailure;
        }

        try {
            return move(source, dest, StandardCopyOption.REPLACE_EXISTING);
        } catch (DirectoryNotEmptyException e) {
            // the walk does not follow symbolic links
            walkFileTree(dest, DELETE_VISITOR);
            return move(source, dest);
        }
    }

    /**
     * Throw {@link NoSuchFileException} if the source does not exist.
     */
    public static void requireSource(Path source, String sourceString)
                throws IOException {
        if (notExists(source)) {
            throw new NoSuchFileException("Could not find file or directory: " + sourceString);
        }
    }

    /**
     * Return the total space in bytes on the file system containing the root path.
     */
    public static long totalSpace() {
        return ROOT.getTotalSpace();
    }

    /**
     * Return the free space in bytes on the file system containing the root path.
     */
    public static long freeSpace() {
        return ROOT.getFreeSpace();
    }

    /**
     * Return the used space in bytes on the file system containing the root path.
     */
    public static long usedSpace() {
        return totalSpace() - freeSpace();
    }

    /**
     * List the directory's entry names, or return an empty array if it cannot be listed.
     */
    public static String[] listNames(Path path) {
        String[] names = path.toFile().list();
        return names == null ? NO_NAMES : names;
    }

    /**
     * Create a directory, including any missing parent directories.
     */
    public static boolean createDirectory(Path path) {
        if (exists(path) && isDirectory(path)) {
            return false;
        }
        return path.toFile().mkdirs();
    }

    /**
     * Create an empty file if it does not already exist.
     */
    public static boolean createFile(Path path)
                throws IOException {
        if (exists(path) && !isDirectory(path)) {
            return false;
        }

        Path parent = path.getParent();
        if (!exists(parent)) {
            throw new IOException("Cannot create file, parent directory does not exist: " + path);
        }
        if (!isDirectory(parent)) {
            throw new IOException("Cannot create file, parent is not a directory: " + path);
        }
        return path.toFile().createNewFile();
    }

    /**
     * Delete a file or empty directory if it exists.
     */
    public static boolean delete(Path path) {
        return exists(path) && path.toFile().delete();
    }

    /**
     * Delete a directory and its contents without following symbolic links.
     */
    public static boolean deleteRecursively(Path path)
                throws IOException {
        if (!path.toFile().isDirectory()) {
            return false;
        }
        walkFileTree(path, DELETE_VISITOR);
        return true;
    }

    // ----- file metadata -------------------------------------------------------------------------

    /**
     * Return the creation time in milliseconds since the Unix epoch.
     */
    public static long createdMillis(Path path)
            throws IOException {
        return attributes(path).creationTime().toMillis();
    }

    /**
     * Return the last access time in milliseconds since the Unix epoch.
     */
    public static long accessedMillis(Path path)
            throws IOException {
        return attributes(path).lastAccessTime().toMillis();
    }

    /**
     * Return the last modification time in milliseconds since the Unix epoch.
     */
    public static long modifiedMillis(Path path)
            throws IOException {
        return attributes(path).lastModifiedTime().toMillis();
    }

    /**
     * Return the file size in bytes, or zero if the path does not exist.
     */
    public static long sizeIfExists(Path path)
            throws IOException {
        return exists(path) ? attributes(path).size() : 0L;
    }

    private static BasicFileAttributes attributes(Path path)
            throws IOException {
        return readAttributes(path, BasicFileAttributes.class);
    }

    // ----- file I/O -------------------------------------------------------------------------------

    /**
     * Read the raw bytes contained in the specified file.
     *
     * @param file  the file to read
     *
     * @return the binary contents of the file
     *
     * @throws IOException  indicates a failure to read the binary contents
     *         of the specified file
     */
    public static byte[] readFileBytes(File file)
            throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("file required");
        }

        if (!file.exists() || !file.isFile()) {
            throw new FileNotFoundException(file.toString());
        }

        long lcb = file.length();
        if (lcb == 0L) {
            return Handy.EMPTY_BYTE_ARRAY;
        } else if (lcb > Integer.MAX_VALUE - 1024) {
            // assume a maximum byte array size just under 2GB
            throw new IOException("file exceeds max supported length (2GB): "
                                          + file + "=" + lcb + " bytes");
        }

        return readAllBytes(file.toPath());
    }

    /**
     * Read from the given file offset into the buffer.
     */
    public static int readAt(Path path, ByteBuffer buffer, long position)
            throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            return channel.read(buffer, position);
        }
    }

    /**
     * Shorten the file to the specified size in bytes.
     */
    public static void truncate(Path path, long size)
            throws IOException {
        try (FileChannel channel = size == 0
                ? FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
                : FileChannel.open(path, StandardOpenOption.WRITE)) {
            if (size > 0) {
                channel.truncate(size);
            }
        }
    }

    /**
     * Open a stream that appends to the file, creating the file if needed.
     */
    public static OutputStream openAppendStream(Path path)
            throws IOException {
        return new FileOutputStream(path.toFile(), /*append*/ true);
    }

    /**
     * Append the source file's contents to the destination file.
     */
    public static void appendFile(Path source, Path dest)
            throws IOException {
        try (InputStream in = new FileInputStream(source.toFile());
             OutputStream out = openAppendStream(dest)) {
            byte[] buffer = new byte[1024];
            int    count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
        }
    }

    /**
     * Read bytes into the buffer, returning -1 at EOF, -2 if unreadable, or -3 if closed.
     */
    public static int readChunk(FileChannel channel, ByteBuffer buffer)
            throws IOException {
        try {
            return channel.read(buffer);
        } catch (NonReadableChannelException e) {
            return -2; // InputShutdown
        } catch (ClosedChannelException e) {
            return -3; // closed
        }
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * Shared immutable sets of options for opening file channels.
     */
    public static final Set<OpenOption> NO_ACCESS  = Set.of();
    public static final Set<OpenOption> READ_ONLY  = Set.of(StandardOpenOption.READ);
    public static final Set<OpenOption> WRITE_ONLY = Set.of(StandardOpenOption.WRITE);
    public static final Set<OpenOption> READ_WRITE = Set.of(StandardOpenOption.READ, StandardOpenOption.WRITE);

    /**
     * Buffer capacity in bytes for a single raw file channel read.
     */
    public static final int CHANNEL_READ_SIZE = 8192;

    /**
     * Operation codes for {@link #copyOrMove(Path, Path, String, long)}.
     * <ul>
     *   <li>{@link #COPY} and {@link #MOVE} use the file store's usual collision rules;</li>
     *   <li>{@link #RENAME} requires the destination to be absent;</li>
     *   <li>{@link #REPLACE} moves the source. If the destination exists, it must be of the
     *       same kind and is replaced along with any directory contents.</li>
     * </ul>
     */
    public static final int COPY    = 0;
    public static final int MOVE    = 1;
    public static final int RENAME  = 2;
    public static final int REPLACE = 3;

    private static final File     ROOT     = new File("/");
    private static final String[] NO_NAMES = new String[0];

    /**
     * A file visitor to recursively delete files and directories.
     */
    private static final SimpleFileVisitor<Path> DELETE_VISITOR = new SimpleFileVisitor<>() {
        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                throws IOException {
            java.nio.file.Files.delete(file);
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult postVisitDirectory(Path dir, IOException exc)
                throws IOException {
            java.nio.file.Files.delete(dir);
            return FileVisitResult.CONTINUE;
        }
    };

    /**
     * True iff the OS uses '\' as its path separator.
     */
    public static final boolean WINDOWS = File.separatorChar == '\\';

    /**
     * The separator of an Ecstasy {@code Path}; a path that starts with it is absolute.
     */
    public static final String SEPARATOR = "/";

    /**
     * A Windows path on a drive, such as "C:\" or "C:\a\b"; the groups are the drive, such as "C:",
     * and the rest of the path, such as "a\b".
     */
    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile("([A-Za-z]:)\\\\(.*)");

    /**
     * A Windows path rooted on the current drive, such as "\" or "\a\b" but not a UNC path such as
     * "\\server\share"; the group is the rest of the path, such as "a\b".
     */
    private static final Pattern WINDOWS_ROOTED_PATH = Pattern.compile("\\\\(?!\\\\)(.*)");

    /**
     * A path on a drive in the form of an Ecstasy {@code Path}, such as "/C:" or "/C:/a"; the groups
     * are the drive, such as "C:", and the optional rest of the path, such as "/a".
     */
    private static final Pattern DRIVE_STORE_PATH = Pattern.compile("/([A-Za-z]:)(/.*)?");

    /**
     * On Windows, the drive that holds the current directory, such as "D:"; otherwise null.
     */
    private static final String CURRENT_DRIVE = driveOf(Path.of("").toAbsolutePath().getRoot().toString());
}
