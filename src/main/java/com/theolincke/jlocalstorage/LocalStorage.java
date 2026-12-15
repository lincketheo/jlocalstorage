
package com.theolincke.jlocalstorage;

import com.theolincke.jlocalstorage.bytesdb.BytesDB;
import com.theolincke.jlocalstorage.bytesdb.BytesDBLocalStorage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * A way to store arbitrary byte array data. Supports get remove and save for byte data A basic key value for data
 */
public interface LocalStorage {
    /**
     * Opens the default local storage: a {@link BytesDB} database in {@code folder}. Creates the folder if it does
     * not exist (its parent must exist) and runs crash recovery before it returns.
     *
     * @param folder The directory that holds the database files
     * @return A local storage backed by BytesDB
     * @throws IOException if the folder cannot be created or recovery fails
     */
    static LocalStorage of(Path folder) throws IOException {
        return new BytesDBLocalStorage(new BytesDB(folder));
    }

    /**
     * Fetch data with key {@code name}
     *
     * @param name The variable to fetch
     * @return A full optional if {@code name} exists, otherwise empty if {@code name} doesn't exist
     * @throws Exception Inheritors throw specific exceptions
     */
    Optional<byte[]> get(String name) throws Exception;

    /**
     * Saves data associated with key {@code name}
     *
     * @param name The name of the variable to store under
     * @param data The data to store
     * @throws Exception Inheritors throw specific exceptions
     */
    void save(String name, byte[] data) throws Exception;

    /**
     * Remove variable {@code name} from local storage
     *
     * @param name The variable to remove
     * @return true if the variable existed, false if it didn't
     * @throws Exception Inheritors throw specific exceptions
     */
    boolean remove(String name) throws Exception;
}
