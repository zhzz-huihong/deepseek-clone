package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.Conversation;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface ConversationMapper {

    @Insert("""
        INSERT INTO conversation(user_id, title, model)
        VALUES(#{userId}, #{title}, #{model})
        """)
    @Options(
        useGeneratedKeys = true,
        keyProperty = "id"
    )
    int insert(Conversation conversation);

    @Select("""
    SELECT id, user_id AS userId, title, model,
           created_at AS createdAt,
           updated_at AS updatedAt
    FROM conversation
    WHERE id = #{id} AND user_id = #{userId}
    """)
    Conversation findOwned(
            @Param("id") Long id,
            @Param("userId") Long userId
    );

    @Select("""
    SELECT id, user_id AS userId, title, model,
           created_at AS createdAt,
           updated_at AS updatedAt
    FROM conversation
    WHERE user_id = #{userId}
    ORDER BY updated_at DESC
    """)
    List<Conversation> listOwned(@Param("userId") Long userId);

    @Update("""
    UPDATE conversation
    SET title = #{title}
    WHERE id = #{id} AND user_id = #{userId}
    """)
    int renameOwned(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("title") String title
    );

    @Update("""
    UPDATE conversation
    SET title = #{title}
    WHERE id = #{id} AND user_id = #{userId} AND title = #{defaultTitle}
    """)
    int renameIfDefault(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("defaultTitle") String defaultTitle,
            @Param("title") String title
    );

    @Delete("""
    DELETE FROM conversation
    WHERE id = #{id} AND user_id = #{userId}
    """)
    int deleteOwned(
            @Param("id") Long id,
            @Param("userId") Long userId
    );
}