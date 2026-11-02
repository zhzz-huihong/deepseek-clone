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
        SELECT id, user_id, title, model,
               created_at, updated_at
        FROM conversation
        WHERE id = #{id}
        """)
    Conversation findById(Long id);

    @Select("""
        SELECT id, title, model,
               created_at, updated_at
        FROM conversation
        ORDER BY updated_at DESC, id DESC
        """)
    List<Conversation> findAll();

    @Delete("""
        DELETE FROM conversation
        WHERE id = #{id}
        """)
    int deleteById(Long id);

    @Update("""
    UPDATE conversation
    SET title = #{title}
    WHERE id = #{id}
    """)
    int updateTitle(
            @Param("id") Long id,
            @Param("title") String title
    );
}