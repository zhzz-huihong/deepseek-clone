package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.DocumentDeleteTask;
import com.rh.deepseekserver.vector.QdrantVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

@Service
public class KnowledgeCleanupService {
    private final QdrantVectorStore vectors;
    private final Path storageRoot;

    public KnowledgeCleanupService(QdrantVectorStore vectors,
            @Value("${app.knowledge.storage-path:./uploads/knowledge}") String root) {
        this.vectors = vectors;
        this.storageRoot = Path.of(root).toAbsolutePath().normalize();
    }

    public void cleanupExternalResources(DocumentDeleteTask task) throws IOException {
        // Validate before any destructive action.
        Path path = validatedPdfPath(task);
        vectors.deleteByDocument(task.getUserId(), task.getDocumentId());
        Files.deleteIfExists(path);
    }

    private Path validatedPdfPath(DocumentDeleteTask task) throws IOException {
        Path userDir = storageRoot.resolve(task.getUserId().toString()).normalize();
        Path path = Path.of(task.getStoragePath());
        if (!path.isAbsolute()) path = path.toAbsolutePath();
        path = path.normalize();
        if (!path.startsWith(userDir) || path.equals(userDir)
                || !path.getParent().equals(userDir)
                || !path.getFileName().toString().toLowerCase().endsWith(".pdf")) {
            throw new SecurityException("INVALID_PDF_PATH");
        }
        // Reject symbolic links in the directory chain and the file itself.
        if (Files.isSymbolicLink(storageRoot) || Files.isSymbolicLink(userDir)
                || Files.isSymbolicLink(path)) {
            throw new SecurityException("SYMLINK_PATH_FORBIDDEN");
        }
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new SecurityException("NOT_A_REGULAR_PDF");
        }
        return path;
    }
}
