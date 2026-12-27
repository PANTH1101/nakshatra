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
        Path target = root.resolve(ResumeStorage.validated(key));
        if (Files.isSymbolicLink(target.getParent())) throw new IllegalArgumentException("Invalid private directory");
        return target;
    }

    // CREATE_NEW and synchronous write/close. No asynchronous writer survives a successful return.
    @Override
    public boolean acknowledgesSingleWrite() { return true; }

    @Override
    public void store(String key, byte[] content, String contentType) throws IOException {
        Path target = path(key);
        Files.createDirectories(target.getParent());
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
    public boolean exists(String key) throws IOException {
        try {
            var attributes = Files.readAttributes(path(key), java.nio.file.attribute.BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (key.startsWith(APPLICATION_PREFIX) && !attributes.isRegularFile()) {
                throw new IOException("Unexpected private object type");
            }
            return attributes.isRegularFile();
        } catch (java.nio.file.NoSuchFileException missing) {
            return false;
        }
    }

    @Override
    public java.util.List<UUID> applicationKeys(String after, int limit) throws IOException {
        Path directory = root.resolve(APPLICATION_PREFIX);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return java.util.List.of();
        try (var entries = Files.list(directory)) {
            return entries.map(p -> p.getFileName().toString()).filter(name -> name.compareTo(after) > 0)
                    .filter(name -> name.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))
                    .sorted().limit(limit).map(UUID::fromString).toList();
        }
    }
}
