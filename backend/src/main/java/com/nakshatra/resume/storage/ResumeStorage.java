package com.nakshatra.resume.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;

public interface ResumeStorage {
    void store(String key, byte[] content, String contentType) throws IOException;
    InputStream open(String key) throws IOException;
    void delete(String key) throws IOException;
    boolean exists(String key) throws IOException;

    /** Only a successful, synchronous, single-writer return may affirm this. Ambiguous calls never qualify. */
    default boolean acknowledgesSingleWrite() { return false; }

    String APPLICATION_PREFIX = "applications/";

    static String applicationKey(UUID id) {
        return APPLICATION_PREFIX + id;
    }

    static String validated(String key) {
        String leaf = key.startsWith(APPLICATION_PREFIX) ? key.substring(APPLICATION_PREFIX.length()) : key;
        if (!UUID.fromString(leaf).toString().equals(leaf)) throw new IllegalArgumentException("Invalid private key");
        return key;
    }

    List<UUID> applicationKeys(String after, int limit) throws IOException;
}
