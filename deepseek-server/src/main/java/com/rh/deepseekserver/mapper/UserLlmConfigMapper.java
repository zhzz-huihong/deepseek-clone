package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.UserLlmConfig;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserLlmConfigMapper {

    @Select("""
            SELECT id, user_id, provider, api_key_encrypted, api_key_masked,
                   created_at, updated_at
            FROM user_llm_config
            WHERE user_id = #{userId} AND provider = #{provider}
            """)
    UserLlmConfig findByUserIdAndProvider(
            @Param("userId") Long userId,
            @Param("provider") String provider
    );

    @Insert("""
            INSERT INTO user_llm_config (user_id, provider, api_key_encrypted, api_key_masked)
            VALUES (#{userId}, #{provider}, #{apiKeyEncrypted}, #{apiKeyMasked})
            ON DUPLICATE KEY UPDATE
                api_key_encrypted = VALUES(api_key_encrypted),
                api_key_masked = VALUES(api_key_masked)
            """)
    int upsert(UserLlmConfig config);

    @Delete("""
            DELETE FROM user_llm_config
            WHERE user_id = #{userId} AND provider = #{provider}
            """)
    int deleteByUserIdAndProvider(
            @Param("userId") Long userId,
            @Param("provider") String provider
    );
}
