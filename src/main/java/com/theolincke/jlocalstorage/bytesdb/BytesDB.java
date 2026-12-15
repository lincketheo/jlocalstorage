package com.theolincke.jlocalstorage.bytesdb;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.CRC32;

/**
 * If you're looking here, you most likely want {@code LocalStorage}. That's a high level wrapper of this database.
 * A lightweight database for storing named byte sequences, designed for contiguous data without the overhead of a
 * general-purpose database dependency.
 *
 * <p>Transactions are serializable — only one may be active at a time, enforced by an internal
 * lock. Durability is provided by a simple undo-log: before any file is mutated, a snapshot copy is written alongside a
 * CRC32 checksum. On rollback or crash recovery, valid snapshots are replayed back over the live files.
 *
 * <p>Recovery runs automatically on construction, so any interrupted transaction from a previous
 * process is cleaned up before the first call to {@link #beginTransaction()}.
 *
 * <p>This is good for lightweight non-durable crucial operations like tokens, local cached data
 * etc. It's reliable and fault tollerant, but probably not as good as a database. Not nearly as fast</p>
 */
public class BytesDB {
    private final Path mFolder;
    private final Lock mLock = new ReentrantLock();

    /**
     * Opens (or creates) a BytesDB at the given directory, then runs crash recovery before returning. If the directory
     * does not exist it is created. The internal lock is held during construction and released only after recovery
     * completes, so the instance is safe to use immediately.
     *
     * @param folder directory to use as the database root
     * @throws IOException if the directory cannot be created or recovery fails
     */
    public BytesDB(Path folder) throws IOException {
        mFolder = folder;

        if (!Files.exists(mFolder)) {
            Files.createDirectory(folder);
        }

        mLock.lock();
        recoverThenUnlock();
    }

    /**
     * Acquires the serialization lock and returns a new transaction. The lock is held until the transaction is either
     * committed or rolled back. Only one transaction may be open at a time; callers that attempt to open a second will
     * block until the first completes.
     *
     * @return a new open transaction scoped to this database's folder
     * @throws BytesDBException if the transaction cannot be initialized
     */
    public BytesDBTransaction beginTransaction() throws BytesDBException {
        mLock.lock();
        try {
            return new BytesDBTransaction(this, mFolder);
        } catch (BytesDBException e) {
            mLock.unlock();
            throw e;
        }
    }

    /**
     * Runs crash recovery while holding the lock, then releases it. Undo snapshots with valid checksums are replayed
     * back over their live files. If a commit marker is present, the transaction completed successfully before the
     * crash and the snapshots are simply deleted without replay.
     *
     * <p>This method acquires the lock itself and is safe to call from outside an active
     * transaction (e.g. to simulate a crash in tests).
     *
     * @throws IOException if any undo replay or cleanup fails
     */
    public void recover() throws IOException {
        mLock.lock();
        try {
            recoverUnsafe();
        } finally {
            mLock.unlock();
        }
    }

    /**
     * Runs crash recovery and unconditionally releases the lock on return. Intended for use when the caller already
     * holds the lock (construction, transaction rollback) and needs recovery plus lock release as a single step.
     *
     * @throws IOException if any undo replay or cleanup fails
     */
    public void recoverThenUnlock() throws IOException {
        try {
            recoverUnsafe();
        } finally {
            mLock.unlock();
        }
    }

    /**
     * Core recovery logic, called with the lock already held.
     *
     * <p>If a {@code commit} marker file exists the transaction had already finished writing, so
     * undo replay is skipped and only cleanup is needed. Otherwise every undo snapshot whose CRC32 checksum matches is
     * copied back over its live file before cleanup runs.
     */
    private void recoverUnsafe() throws IOException {
        // If a commit marker exists, the transaction completed successfully —
        // and we failed mid-commit tail.
        // That's ok, the commit file was logged, so this data is valid —
        // just clean up the recovery files and return.
        if (Files.exists(mFolder.resolve("commit"))) {
            deleteAllRecoveryFiles();
            return;
        }

        for (UndoEntry e : findAllUndoEntries()) {
            if (verifyChecksum(e.undoPath())) {
                Path target = e.varPath();
                Files.copy(e.undoPath(), target, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        deleteAllRecoveryFiles();
    }

    /**
     * Finalizes a transaction: writes a {@code commit} marker to signal that all mutations are complete, deletes all
     * undo snapshots and the marker itself, then releases the lock.
     *
     * <p>The commit marker is the atomicity boundary. If the process crashes between marker
     * creation and cleanup, recovery will see the marker and skip undo replay, preserving the committed data.
     *
     * @throws IOException if the marker cannot be created or cleanup fails
     */
    void commit() throws IOException {
        try {
            // Commit marker signals recovery to skip undo replay if we crash mid-cleanup.
            // Although file creation is not strictly atomic, a reader either sees the file
            // or it doesn't, which is sufficient to distinguish committed from in-progress.
            Files.createFile(mFolder.resolve("commit"));
            deleteAllRecoveryFiles();
        } finally {
            mLock.unlock();
        }
    }

    /**
     * Deletes all undo snapshot files ({@code *.undo}), their CRC sidecar files ({@code *.undo.crc}), and the
     * {@code commit} marker if present. Called at the end of both commit and recovery. All deletions are attempted even
     * if an earlier one fails; any errors are accumulated and re-thrown as a single exception with suppressed entries.
     *
     * @throws IOException if one or more files cannot be deleted
     */
    private void deleteAllRecoveryFiles() throws IOException {
        IOException err = null;

        for (UndoEntry entry : findAllUndoEntries()) {
            try {
                Files.deleteIfExists(entry.undoPath);
                Files.deleteIfExists(entry.crcPath);
            } catch (IOException e) {
                if (err != null) {
                    err.addSuppressed(e);
                } else {
                    err = e;
                }
            }
        }

        if (err != null) {
            throw err;
        }

        Files.deleteIfExists(mFolder.resolve("commit"));
    }

    /**
     * Verifies the CRC32 checksum of {@code target} against its {@code .crc} sidecar file. Returns {@code false} if the
     * sidecar does not exist rather than throwing, so callers can treat a missing checksum as an untrustworthy snapshot
     * and skip replay.
     *
     * @param target path to the file whose checksum should be verified
     * @return {@code true} if the sidecar exists and its recorded checksum matches the file
     * @throws IOException if the file or sidecar cannot be read
     */
    private static boolean verifyChecksum(Path target) throws IOException {
        Path crcFile = Path.of(target + ".crc");
        if (!Files.exists(crcFile)) {
            return false;
        }
        CRC32 crc = new CRC32();
        crc.update(Files.readAllBytes(target));
        String expected = Files.readString(crcFile).strip();
        return expected.equals(Long.toHexString(crc.getValue()));
    }

    /**
     * Returns all undo snapshot entries found in the database folder by scanning for files whose names end in
     * {@code .undo}.
     *
     * @return list of parsed {@link UndoEntry} records; empty if none exist
     * @throws IOException if the directory cannot be listed
     */
    private List<UndoEntry> findAllUndoEntries() throws IOException {
        try (var stream = Files.list(mFolder)) {
            return stream
                .filter(p -> p.getFileName().toString().matches(".*\\.undo"))
                .map(UndoEntry::parse)
                .toList();
        }
    }

    /**
     * Groups the three paths that make up one undo entry: the snapshot file ({@code <var>.undo}), its CRC sidecar
     * ({@code <var>.undo.crc}), and the live variable file ({@code <var>}).
     */
    private record UndoEntry(Path undoPath, Path crcPath, Path varPath) {
        /**
         * Derives all three paths from the {@code .undo} file path {@code p}.
         */
        static UndoEntry parse(Path p) {
            String name = p.getFileName().toString();
            String var = name.substring(0, name.lastIndexOf('.'));
            Path varPath = p.getParent().resolve(Path.of(var));
            Path crcPath = p.getParent().resolve(Path.of(var + ".undo.crc"));
            return new UndoEntry(p, crcPath, varPath);
        }
    }

    public static void main(String[] args) throws Exception {
        BytesDB db = new BytesDB(Path.of("./database"));

        byte[] data = new byte[10];
        for (int i = 0; i < data.length; ++i) {
            data[i] = (byte) i;
        }

        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("example");
        tx.append("example", data);
        tx.insert("example", 5, data);
        tx.remove("example", 1, 5);
        tx.commit();

        tx = db.beginTransaction();
        byte[] dest = new byte[(int) tx.get("example").length()];
        tx.read("example", 0, dest);
        tx.commit();

        for (int i = 0; i < dest.length; ++i) {
            System.out.printf(" %d ", dest[i]);
        }
        System.out.println();
    }
}