package com.nakshatra.resume.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("(dev | test) & !prod")
@ConditionalOnProperty(name = "app.resume.storage.provider", havingValue = "local", matchIfMissing = true)
public class LocalResumeStorage implements ResumeStorage {
    private final Path root;

    public LocalResumeStorage(@Value("${app.resume.directory:${user.home}/.nakshatra/resumes}") Path configured)
            throws IOException {
        Files.createDirectories(configured);
        root = configured.toRealPath();
    }

    private Path path(String key) {
        if (!UUID.fromString(key).toString().equals(key)) {
            throw new IllegalArgumentException("Invalid resume object key");
        }
        return root.resolve(key);
    }

    @Override
    public void store(String key, byte[] content, String contentType) throws IOException {
        Path target = path(key);
        if (Files.getFileStore(root).supportsFileAttributeView("posix")) {
            Files.createFile(target, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(target);
        }
        try {
            Files.write(target, content, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @Override
    public InputStream open(String key) throws IOException {
        return Files.newInputStream(path(key), LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public void delete(String key) throws IOException {
        Files.deleteIfExists(path(key));
    }

    @Override
    public boolean exists(String key) {
        return Files.isRegularFile(path(key), LinkOption.NOFOLLOW_LINKS);
    }
}
