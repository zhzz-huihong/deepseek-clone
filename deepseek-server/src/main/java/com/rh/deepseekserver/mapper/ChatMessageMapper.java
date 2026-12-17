package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.ChatMessage;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface ChatMessageMapper {

    @Insert("""
        INSERT INTO chat_message
            (conversation_id, role, content, status)
        VALUES
            (#{conversationId}, #{role}, #{content}, #{status})
        """)
    @Options(
        useGeneratedKeys = true,
        keyProperty = "id"
    )
    int insert(ChatMessage message);

    @Select("""
        SELECT id, conversation_id, role, content, reasoning_content,
               sources_json, web_sources_json,
               status, prompt_tokens, completion_tokens,
               created_at
        FROM chat_message
        WHERE conversation_id = #{conversationId}
        ORDER BY id ASC
        """)
    List<ChatMessage> findByConversationId(
            Long conversationId
    );

    @Update("""
        UPDATE chat_message
        SET content = #{content},
            status = #{status}
        WHERE id = #{id}
        """)
    int updateContentAndStatus(
            @Param("id") Long id,
            @Param("content") String content,
            @Param("status") String status
    );

    @Update("""
        UPDATE chat_message
        SET content = #{content},
            reasoning_content = #{reasoningContent},
            status = #{status}
        WHERE id = #{id}
        """)
    int updateContentReasoningAndStatus(
            @Param("id") Long id,
            @Param("content") String content,
            @Param("reasoningContent") String reasoningContent,
            @Param("status") String status
    );

    @Update("""
        UPDATE chat_message
        SET content = #{content},
            reasoning_content = #{reasoningContent},
            sources_json = #{sourcesJson},
            web_sources_json = #{webSourcesJson},
            status = #{status}
        WHERE id = #{id}
        """)
    int updateFull(
            @Param("id") Long id,
            @Param("content") String content,
            @Param("reasoningContent") String reasoningContent,
            @Param("sourcesJson") String sourcesJson,
            @Param("webSourcesJson") String webSourcesJson,
            @Param("status") String status
    );

    @Select("""
        SELECT id, conversation_id, role, content, reasoning_content,
               sources_json, web_sources_json,
               status, prompt_tokens, completion_tokens,
               created_at
        FROM chat_message
        WHERE id = #{id}
          AND conversation_id = #{conversationId}
        """)
    ChatMessage findByIdAndConversationId(
            @Param("id") Long id,
            @Param("conversationId") Long conversationId
    );

    @Delete("""
        DELETE FROM chat_message
        WHERE conversation_id = #{conversationId}
          AND id >= #{fromMessageId}
        """)
    int deleteFromId(
            @Param("conversationId") Long conversationId,
            @Param("fromMessageId") Long fromMessageId
    );
}