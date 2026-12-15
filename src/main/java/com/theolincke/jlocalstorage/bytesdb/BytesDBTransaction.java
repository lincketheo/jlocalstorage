
package com.theolincke.jlocalstorage.bytesdb;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.zip.CRC32;

public class BytesDBTransaction implements AutoCloseable {

    private final BytesDB mDb;
    private final Path mFolder;
    private boolean mDone = false;

    /**
     * Opens a transaction against an existing BytesDB directory.
     *
     * @throws BytesDBException if {@code folder} does not exist
     */
    public BytesDBTransaction(BytesDB db, Path folder) throws BytesDBException {
        mDb = db;
        mFolder = folder;

        if (!mFolder.toFile().exists()) {
            throw new BytesDBException("Failed to open transaction in directory: %s - doesn't exist".formatted(folder));
        }
    }

    /**
     * Creates a variable with the given name, or truncates it to zero bytes if it already exists. Equivalent to: delete
     * if present, then create.
     *
     * @param name variable name
     * @throws BytesDBException if the transaction is already closed
     */
    public void createOrElseReset(String name) throws BytesDBException, IOException {
        checkOpen();
        Path varFile = varPath(name);
        if (varFile.toFile().exists()) {
            delete(name);
        }
        create(name);
    }

    public void createOrOverride(String name, byte[] data) throws BytesDBException, IOException {
        checkOpen();
        Path varFile = varPath(name);
        if (varFile.toFile().exists()) {
            delete(name);
        }
        create(name);
        append(name, data);
    }

    /**
     * Fetch all variables in the database
     *
     * @return A list of variables
     * @throws IOException if the check of files fails
     */
    public List<Variable> getAll() throws IOException {
        try (var stream = Files.list(mFolder)) {
            return stream
                .filter(p -> p.getFileName().toString().matches(".*\\.undo"))
                .map(path -> {
                    try {
                        return new Variable(path.getFileName().toString(), Files.size(path));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .toList();
        }
    }

    /**
     * Creates a new, empty variable with the given name.
     *
     * @param name variable name
     * @throws BytesDBException if a variable with that name already exists, or the transaction is closed
     */
    public void create(String name) throws BytesDBException, IOException {
        checkOpen();

        Path varFile = varPath(name);
        if (!varFile.toFile().createNewFile()) {
            throw new BytesDBException("Variable already exists: %s".formatted(name));
        }
    }

    /**
     * Returns metadata for an existing variable.
     *
     * @param name variable name
     * @return a {@link Variable} containing the name and current byte length
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public Variable get(String name) throws BytesDBException, IOException {
        checkOpen();

        Path file = varPath(name);

        if (!file.toFile().exists()) {
            throw new BytesDBException("Variable does not exist: %s".formatted(name));
        }

        try (RandomAccessFile fp = new RandomAccessFile(file.toFile(), "r")) {
            return new Variable(name, fp.length());
        }
    }

    /**
     * Checks if variable {@code name} exists
     *
     * @param name The name of the variable to check
     * @return If {@code name} exists
     * @throws BytesDBException Propagated from checkOpen
     */
    public boolean exists(String name) throws BytesDBException, IOException {
        checkOpen();

        Path file = varPath(name);

        return file.toFile().exists();
    }

    /**
     * Gets if variable {@code name} exists
     *
     * @param name The name of the variable to check
     * @return If {@code name} exists
     * @throws BytesDBException Propagated from checkOpen
     */
    public Optional<Variable> getIfExists(String name) throws BytesDBException, IOException {
        checkOpen();

        Path file = varPath(name);

        if (!file.toFile().exists()) {
            return Optional.empty();
        }

        try (RandomAccessFile fp = new RandomAccessFile(file.toFile(), "r")) {
            return Optional.of(new Variable(name, fp.length()));
        }
    }

    /**
     * Deletes a variable and its backing file entirely. The variable will no longer be accessible within this
     * transaction or after commit.
     *
     * @param var variable name
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public void delete(String var) throws BytesDBException, IOException {
        checkOpen();
        update(var, Files::delete);
    }

    /**
     * Deletes a variable and its backing file entirely. The variable will no longer be accessible within this
     * transaction or after commit.
     *
     * @param var variable name
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public boolean deleteIfExists(String var) throws BytesDBException, IOException {
        checkOpen();
        Path file = varPath(var);
        if (!file.toFile().exists()) {
            return false;
        }
        delete(var);
        return true;
    }

    /**
     * Appends {@code data} to the end of the variable's byte content.
     *
     * @param var variable name
     * @param data bytes to append
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public void append(String var, byte[] data) throws BytesDBException, IOException {
        update(
            var, working -> {
                try (RandomAccessFile file = new RandomAccessFile(working.toFile(), "rw")) {
                    file.seek(file.length());
                    file.write(data);
                }
            });
    }

    /**
     * Prepends {@code data} before the variable's existing byte content. The existing content is shifted right by
     * {@code data.length} bytes.
     *
     * @param var variable name
     * @param data bytes to prepend
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public void prepend(String var, byte[] data) throws BytesDBException, IOException {
        update(
            var, working -> {
                try (RandomAccessFile file = new RandomAccessFile(working.toFile(), "rw")) {
                    byte[] existing = new byte[(int) (file.length())];
                    file.seek(0);
                    file.readFully(existing);

                    file.seek(0);
                    file.write(data);
                    file.write(existing);
                }
            });
    }

    /**
     * Inserts {@code data} at byte offset {@code ofst}, shifting all subsequent bytes right. An offset equal to the
     * current length appends to the end.
     *
     * @param var variable name
     * @param ofst byte offset at which to insert; must be in {@code [0, length]}
     * @param data bytes to insert
     * @throws BytesDBException if {@code ofst} is out of bounds, the variable does not exist, or the transaction is
     *     closed
     */
    public void insert(String var, int ofst, byte[] data) throws BytesDBException, IOException {
        update(
            var, working -> {
                try (RandomAccessFile file = new RandomAccessFile(working.toFile(), "rw")) {
                    if (ofst < 0 || ofst > file.length()) {
                        throw new BytesDBException("Offset %d out of bounds (length=%d)"
                            .formatted(ofst, file.length()));
                    }

                    byte[] tail = new byte[(int) ((file.length() - ofst))];
                    file.seek(ofst);
                    file.readFully(tail);

                    file.seek(ofst);
                    file.write(data);
                    file.write(tail);
                }
            });
    }

    /**
     * Reads bytes from the variable into {@code dest}, starting at byte offset {@code ofst}. Exactly
     * {@code dest.length} bytes are read.
     *
     * @param var variable name
     * @param ofst byte offset to read from
     * @param dest buffer to fill
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     * @throws IOException if the read would exceed the variable's length
     */
    public void read(String var, long ofst, byte[] dest) throws BytesDBException, IOException {
        checkOpen();
        try (RandomAccessFile file = new RandomAccessFile(varPath(var).toFile(), "r")) {
            file.seek(ofst);
            file.readFully(dest);
        }
    }

    /**
     * Reads the entire contents of bytes of {@code name} from offset 0 to data length.
     *
     * @param name Variable name
     * @return All the data that {@code name} contains
     * @throws BytesDBException Propagated from {@code read}
     * @throws IOException Propagated from {@code read}
     */
    public byte[] read(String name) throws BytesDBException, IOException {
        Variable v = get(name);
        byte[] dest = new byte[(int) (v.length())];
        read(name, 0, dest);
        return dest;
    }

    /**
     * Reads {@code length} bytes from the variable starting at byte offset {@code ofst}.
     *
     * @param var variable name
     * @param ofst byte offset to read from
     * @param length number of bytes to read
     * @return a new byte array of length {@code length} containing the result
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     * @throws IOException if the read would exceed the variable's length
     */
    public byte[] read(String var, long ofst, long length) throws BytesDBException, IOException {
        byte[] dest = new byte[(int) (length)];
        read(var, ofst, dest);
        return dest;
    }

    /**
     * Overwrites bytes in the variable starting at byte offset {@code ofst}. The variable's length is unchanged;
     * {@code ofst + data.length} must not exceed it.
     *
     * @param var variable name
     * @param ofst byte offset to write at
     * @param data bytes to write
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     * @throws IOException if the write would exceed the variable's length
     */
    public void write(String var, long ofst, byte[] data) throws BytesDBException, IOException {
        update(
            var, working -> {
                try (RandomAccessFile file = new RandomAccessFile(working.toFile(), "rw")) {
                    file.seek(ofst);
                    file.write(data);
                }
            });
    }

    /**
     * Removes {@code length} bytes starting at byte offset {@code ofst}, closing the gap by shifting all subsequent
     * bytes left. If {@code ofst + length} exceeds the variable's length, bytes are removed only up to the end.
     *
     * @param var variable name
     * @param ofst byte offset of the first byte to remove
     * @param length number of bytes to remove
     * @throws BytesDBException if the variable does not exist, or the transaction is closed
     */
    public void remove(String var, int ofst, long length) throws BytesDBException, IOException {
        update(
            var, working -> {
                try (RandomAccessFile file = new RandomAccessFile(working.toFile(), "rw")) {
                    long end = Math.min(ofst + length, file.length());
                    long newLength = file.length() - (end - ofst);

                    byte[] all = new byte[(int) file.length()];
                    file.seek(0);
                    file.readFully(all);
                    file.seek(0);
                    file.write(all, 0, ofst);
                    file.write(all, (int) end, (int) (file.length() - end));
                    file.setLength(newLength);
                }
            });
    }

    /**
     * Commits this transaction, making all mutations durable and visible to subsequent transactions. The transaction is
     * closed after this call; no further operations are permitted.
     *
     * @throws BytesDBException if the transaction is already closed
     */
    public void commit() throws BytesDBException, IOException {
        checkOpen();
        mDb.commit();
        mDone = true;
    }

    /**
     * Rolls back this transaction, discarding all mutations made since it was opened. The transaction is closed after
     * this call; no further operations are permitted. Calling rollback on an already-committed transaction is a no-op.
     *
     * @throws BytesDBException if the transaction is already closed
     */
    public void rollback() throws BytesDBException, IOException {
        checkOpen();
        mDone = true;
        mDb.recoverThenUnlock();
    }

    private void checkOpen() throws BytesDBException {
        if (mDone) {
            throw new BytesDBException("Transaction is already closed");
        }
    }

    private Path varPath(String name) {
        return mFolder.resolve(name);
    }

    private static void writeChecksum(Path target) throws IOException {
        CRC32 crc = new CRC32();
        crc.update(Files.readAllBytes(target));
        Files.writeString(Path.of(target + ".crc"), Long.toHexString(crc.getValue()));
    }

    @FunctionalInterface
    private interface UpdateOp {
        void run(Path working) throws BytesDBException, IOException;
    }

    /**
     * Runs a function {@code op} that mutates a file ({@code working}). It creates a backup file with crc if one
     * doesn't already exist.
     *
     * <p>Note, in the classical sense of a write ahead log, multiple modifications to
     * the same file yield multiple log entries, that could be compacted into one undo log entry, which this function
     * captures. It's not that this doesn't follow a WAL protocol, it does, it's just that each entry would compact with
     * the previous to form a single undo entry and because entries don't share data with one another, it's easier just
     * to copy the entire first file. Read about DO - UNDO - REDO protocol to understand</p>
     *
     * @param var The variable we want to modify
     * @param op The operation we want to do on the variable - passing in the file that expresses the variable
     * @throws BytesDBException If thrown, a rollback is initiated, this is important to know, you mustn't manually
     *     rollback failed updates!!!
     * @throws IOException Also roll's back data
     */
    private void update(String var, UpdateOp op) throws BytesDBException, IOException {
        checkOpen();
        try {
            // Find the path of the variable we want to modify
            Path working = varPath(var);

            // Copy the data to a file with an ".undo" suffix
            // if it doesn't already exist
            Path undoPath = mFolder.resolve(var + ".undo");
            if (!undoPath.toFile().exists()) {
                Files.copy(working, undoPath);
            }

            // Write the checksum - this is useful for partially written
            // undo's - it ensures a undo is atomic
            writeChecksum(undoPath);

            // Run the operation
            op.run(working);
        } catch (IOException | BytesDBException e) {
            try {
                rollback();
            } catch (BytesDBException re) {
                e.addSuppressed(re);
            }
            throw e;
        }
    }

    @Override
    public void close() throws IOException, BytesDBException {
        if (!mDone) {
            commit();
        }
    }
}