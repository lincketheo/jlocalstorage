package com.theolincke.jlocalstorage.bytesdb;

import com.theolincke.jlocalstorage.LocalStorage;

import java.io.IOException;
import java.util.Optional;

/**
 * Stores bytes on disk in a local bytes db database
 */
public class BytesDBLocalStorage implements LocalStorage {
    private final BytesDB mDb;

    public BytesDBLocalStorage(BytesDB db) {
        mDb = db;
    }

    @Override
    public Optional<byte[]> get(final String name) throws BytesDBException, IOException {
        try (BytesDBTransaction tx = mDb.beginTransaction()) {
            if (tx.exists(name)) {
                return Optional.of(tx.read(name));
            } else {
                return Optional.empty();
            }
        }
    }

    @Override
    public void save(final String name, final byte[] data) throws BytesDBException, IOException {
        try (BytesDBTransaction tx = mDb.beginTransaction()) {
            tx.createOrOverride(name, data);
        }
    }

    @Override
    public boolean remove(final String name) throws BytesDBException, IOException {
        try (BytesDBTransaction tx = mDb.beginTransaction()) {
            return tx.deleteIfExists(name);
        }
    }
}
