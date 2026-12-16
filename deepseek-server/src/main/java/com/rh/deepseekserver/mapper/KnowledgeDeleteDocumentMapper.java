package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.KnowledgeDocument;
import org.apache.ibatis.annotations.*;

@Mapper
public interface KnowledgeDeleteDocumentMapper {
    // Lock row to serialize competing deletion requests and prevent duplicate task creation.
    @Select("""
        SELECT id,user_id AS userId,filename,storage_path AS storagePath,file_size AS fileSize,
               status, delete_status AS deleteStatus,deleted_at AS deletedAt,created_at AS createdAt,
               updated_at AS updatedAt
        FROM knowledge_document WHERE id=#{id} AND user_id=#{userId} FOR UPDATE
        """)
    KnowledgeDocument lockOwned(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT deleted_at IS NOT NULL FROM knowledge_document WHERE id=#{id} AND user_id=#{userId}")
    Boolean isDeleted(@Param("id") Long id, @Param("userId") Long userId);

    @Update("""
        UPDATE knowledge_document SET deleted_at=NOW(3),delete_status='PENDING'
        WHERE id=#{id} AND user_id=#{userId} AND deleted_at IS NULL
        """)
    int softDelete(@Param("id") Long id, @Param("userId") Long userId);

    @Update("""
        UPDATE knowledge_document SET delete_status=#{status}
        WHERE id=#{id} AND user_id=#{userId} AND deleted_at IS NOT NULL
        """)
    int updateDeleteStatus(@Param("id") Long id, @Param("userId") Long userId,
                           @Param("status") String status);

    @Delete("DELETE FROM knowledge_chunk WHERE document_id=#{id} AND user_id=#{userId}")
    int deleteChunks(@Param("id") Long id, @Param("userId") Long userId);
}
