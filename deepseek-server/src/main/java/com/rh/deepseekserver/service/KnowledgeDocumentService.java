
package com.rh.deepseekserver.service;

import com.rh.deepseekserver.entity.KnowledgeDocument;
import com.rh.deepseekserver.mapper.KnowledgeDocumentMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;

@Service
public class KnowledgeDocumentService {

    private static final long MAX_FILE_SIZE =
            20L * 1024 * 1024;

    private final KnowledgeDocumentMapper mapper;
    private final Path storageRoot;

    public KnowledgeDocumentService(
            KnowledgeDocumentMapper mapper,
            @Value("${app.knowledge.storage-path:./uploads/knowledge}")
            String storagePath
    ) {
        this.mapper = mapper;
        this.storageRoot = Paths.get(storagePath)
                .toAbsolutePath()
                .normalize();
    }

    public KnowledgeDocument upload(
            Long userId,
            MultipartFile file
    ) {
        validateFile(file);

        Path userDirectory = storageRoot
                .resolve(String.valueOf(userId))
                .normalize();

        Path target = null;

        try {
            Files.createDirectories(userDirectory);

            String storedFilename =
                    UUID.randomUUID() + ".pdf";

            target = userDirectory
                    .resolve(storedFilename)
                    .normalize();

            // 再次确认目标文件位于用户目录内
            if (!target.startsWith(userDirectory)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "非法文件路径"
                );
            }

            try (InputStream input = file.getInputStream()) {
                Files.copy(input, target);
            }

            KnowledgeDocument document =
                    new KnowledgeDocument();

            document.setUserId(userId);
            document.setFilename(
                    sanitizeFilename(file.getOriginalFilename())
            );
            document.setStoragePath(target.toString());
            document.setFileSize(file.getSize());
            document.setStatus("UPLOADED");

            mapper.insert(document);

            return mapper.findOwned(
                    document.getId(),
                    userId
            );

        } catch (IOException e) {
            deleteQuietly(target);

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "PDF文件保存失败",
                    e
            );
        } catch (RuntimeException e) {
            // 数据库插入失败时清理已保存文件
            deleteQuietly(target);
            throw e;
        }
    }

    public List<KnowledgeDocument> list(Long userId) {
        return mapper.listOwned(userId);
    }

    public KnowledgeDocument get(
            Long userId,
            Long documentId
    ) {
        KnowledgeDocument document =
                mapper.findOwned(documentId, userId);

        if (document == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "文档不存在"
            );
        }

        return document;
    }

    public void delete(
            Long userId,
            Long documentId
    ) {
        KnowledgeDocument document =
                get(userId, documentId);

        int deleted = mapper.deleteOwned(
                documentId,
                userId
        );

        if (deleted == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "文档不存在"
            );
        }

        // 数据库删除成功后清理磁盘文件
        deleteQuietly(
                Paths.get(document.getStoragePath())
        );
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "上传文件不能为空"
            );
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "PDF文件不能超过20MB"
            );
        }

        String filename = file.getOriginalFilename();

        if (filename == null ||
                !filename.toLowerCase(java.util.Locale.ROOT)
                        .endsWith(".pdf")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "只允许上传PDF文件"
            );
        }

        // 校验 PDF 文件头，而非仅依赖扩展名
        try (InputStream input = file.getInputStream()) {
            byte[] header = input.readNBytes(5);

            if (!java.util.Arrays.equals(
                    header,
                    new byte[]{'%', 'P', 'D', 'F', '-'}
            )) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "文件不是有效的PDF格式"
                );
            }
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "无法读取上传文件",
                    e
            );
        }
    }

    private String sanitizeFilename(String filename) {
        if (filename == null) {
            return "unknown.pdf";
        }

        String normalized = filename.replace('\\', '/');
        String name = normalized.substring(
                normalized.lastIndexOf('/') + 1
        );

        name = name.replaceAll("[\\p{Cntrl}]", "_");

        if (name.isBlank()) {
            return "unknown.pdf";
        }

        // 数据库字段长度限制
        return name.length() > 255
                ? name.substring(name.length() - 255)
                : name;
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }

        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 生产环境建议记录日志并安排清理任务
        }
    }
}
