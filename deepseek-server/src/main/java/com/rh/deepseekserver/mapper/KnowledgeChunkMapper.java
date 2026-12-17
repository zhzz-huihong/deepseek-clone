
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
                c.id,
                c.document_id AS documentId,
                c.user_id AS userId,
                c.chunk_index AS chunkIndex,
                c.content,
                c.char_count AS charCount,
                c.created_at AS createdAt
            FROM knowledge_chunk c
            INNER JOIN knowledge_document d
                ON d.id = c.document_id
               AND d.user_id = c.user_id
            WHERE c.id = #{chunkId}
              AND c.user_id = #{userId}
              AND d.deleted_at IS NULL
    """)
    KnowledgeChunk findOwnedById(
            @Param("userId") Long userId,
            @Param("chunkId") Long chunkId
    );

    record IndexedChunk(
            Long chunkId,
            Long documentId,
            Integer chunkIndex,
            String content,
            String filename
    ) {}

    @Select("""
        SELECT
                c.id AS chunkId,
                c.document_id AS documentId,
                c.chunk_index AS chunkIndex,
                c.content AS content,
                d.filename AS filename
            FROM knowledge_chunk c
            INNER JOIN knowledge_document d
                ON d.id = c.document_id
               AND d.user_id = c.user_id
            WHERE c.user_id = #{userId}
              AND d.status = 'INDEXED'
              AND d.deleted_at IS NULL
            LIMIT 5000
    """)
    List<IndexedChunk> listIndexedByUser(@Param("userId") Long userId);
}
