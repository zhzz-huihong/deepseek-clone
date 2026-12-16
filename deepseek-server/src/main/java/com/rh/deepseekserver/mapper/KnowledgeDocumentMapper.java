
package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.KnowledgeDocument;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface KnowledgeDocumentMapper {

    @Insert("""
        INSERT INTO knowledge_document (
            user_id, filename, storage_path,
            file_size, status
        ) VALUES (
            #{userId}, #{filename}, #{storagePath},
            #{fileSize}, #{status}
        )
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeDocument document);

    @Select("""
        SELECT
            id,
            user_id AS userId,
            filename,
            storage_path AS storagePath,
            file_size AS fileSize,
            status,
            delete_status AS deleteStatus,
            deleted_at AS deletedAt,
            created_at AS createdAt,
            updated_at AS updatedAt
        FROM knowledge_document
        WHERE id = #{id}
          AND user_id = #{userId}
          AND deleted_at IS NULL
        """)
    KnowledgeDocument findOwned(
            @Param("id") Long id,
            @Param("userId") Long userId
    );

    @Select("""
        SELECT
            id,
            user_id AS userId,
            filename,
            storage_path AS storagePath,
            file_size AS fileSize,
            status,
            delete_status AS deleteStatus,
            deleted_at AS deletedAt,
            created_at AS createdAt,
            updated_at AS updatedAt
        FROM knowledge_document
        WHERE user_id = #{userId}
            AND deleted_at IS NULL
        ORDER BY created_at DESC, id DESC
        """)
    List<KnowledgeDocument> listOwned(
            @Param("userId") Long userId
    );

    @Update("""
        UPDATE knowledge_document
        SET status = #{status}
        WHERE id = #{id}
          AND user_id = #{userId}
          AND deleted_at IS NULL
        """)
    int updateStatus(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("status") String status
    );

    @Delete("""
        DELETE FROM knowledge_document
        WHERE id = #{id}
          AND user_id = #{userId}
        """)
    int deleteOwned(
            @Param("id") Long id,
            @Param("userId") Long userId
    );

    @Update("""
    UPDATE knowledge_document
    SET status = 'PROCESSING'
    WHERE id = #{id}
      AND user_id = #{userId}
      AND deleted_at IS NULL
      AND status IN ('UPLOADED', 'FAILED')
    """)
    int acquireProcessing(
            @Param("id") Long id,
            @Param("userId") Long userId
    );
}
