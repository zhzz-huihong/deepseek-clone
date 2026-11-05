
package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.KnowledgeChunk;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface KnowledgeChunkMapper {

    @Insert("""
        INSERT INTO knowledge_chunk (
            document_id, user_id, chunk_index,
            content, char_count
        ) VALUES (
            #{documentId}, #{userId}, #{chunkIndex},
            #{content}, #{charCount}
        )
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeChunk chunk);

    @Select("""
        SELECT id,
               document_id AS documentId,
               user_id AS userId,
               chunk_index AS chunkIndex,
               content,
               char_count AS charCount,
               created_at AS createdAt
        FROM knowledge_chunk
        WHERE document_id = #{documentId}
          AND user_id = #{userId}
        ORDER BY chunk_index
        """)
    List<KnowledgeChunk> listOwned(
            @Param("userId") Long userId,
            @Param("documentId") Long documentId
    );

    @Delete("""
        DELETE FROM knowledge_chunk
        WHERE document_id = #{documentId}
          AND user_id = #{userId}
        """)
    int deleteByDocument(
            @Param("userId") Long userId,
            @Param("documentId") Long documentId
    );


    @Select("""
    SELECT
        id,
        document_id AS documentId,
        user_id AS userId,
        chunk_index AS chunkIndex,
        content,
        char_count AS charCount,
        created_at AS createdAt
    FROM knowledge_chunk
    WHERE id = #{chunkId}
      AND user_id = #{userId}
    """)
    KnowledgeChunk findOwnedById(
            @Param("userId") Long userId,
            @Param("chunkId") Long chunkId
    );
}
