package com.nakshatra.resume.storage;

import java.io.IOException;
import java.io.InputStream;

public interface ResumeStorage {
    void store(String key, byte[] content, String contentType) throws IOException;
    InputStream open(String key) throws IOException;
    void delete(String key) throws IOException;
    boolean exists(String key) throws IOException;
}
