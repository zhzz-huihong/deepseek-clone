package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.AppUser;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AppUserMapper {

    @Insert("""
        INSERT INTO app_user(username, password_hash)
        VALUES(#{username}, #{passwordHash})
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AppUser user);

    @Select("""
        SELECT id,
               username,
               password_hash AS passwordHash,
               status,
               created_at AS createdAt,
               updated_at AS updatedAt
        FROM app_user
        WHERE id = #{id}
        """)
    AppUser findById(Long id);

    @Select("""
        SELECT id,
               username,
               password_hash AS passwordHash,
               status,
               created_at AS createdAt,
               updated_at AS updatedAt
        FROM app_user
        WHERE username = #{username}
        """)
    AppUser findByUsername(String username);
}