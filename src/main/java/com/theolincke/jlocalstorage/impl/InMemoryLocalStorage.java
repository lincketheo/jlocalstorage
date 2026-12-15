
package com.theolincke.jlocalstorage.impl;

import com.theolincke.jlocalstorage.LocalStorage;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class InMemoryLocalStorage implements LocalStorage {
    private final Map<String, byte[]> mData = new HashMap<>();

    @Override
    public Optional<byte[]> get(final String name) {
        return Optional.ofNullable(mData.getOrDefault(name, null));
    }

    @Override
    public void save(final String name, final byte[] data) {
        mData.put(name, data);
    }

    @Override
    public boolean remove(final String name) throws Exception {
        return mData.remove(name) != null;
    }

    /**
     * Returns the default in memory local storage
     *
     * @return Default in memory local storage
     */
    public static InMemoryLocalStorage build() {
        return new InMemoryLocalStorage();
    }
}
