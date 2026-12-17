-- DeepSeek Clone 初始化数据库表结构（全部 7 张业务表）
-- 挂载至 MySQL 容器 /docker-entrypoint-initdb.d/01-init.sql，首次启动自动执行

CREATE DATABASE IF NOT EXISTS `deepseek_db`
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

USE `deepseek_db`;

CREATE TABLE IF NOT EXISTS `app_user` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT,
    `username`      VARCHAR(64)  NOT NULL,
    `password_hash` VARCHAR(255) NOT NULL,
    `status`        TINYINT      NOT NULL DEFAULT 1,
    `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_app_user_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户表';

CREATE TABLE IF NOT EXISTS `conversation` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '会话ID',
    `user_id`    BIGINT       DEFAULT NULL COMMENT '所属用户ID',
    `title`      VARCHAR(255) NOT NULL DEFAULT '新对话',
    `model`      VARCHAR(100) NOT NULL DEFAULT 'deepseek-flash',
    `pinned`     TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否置顶',
    `pinned_at`  DATETIME(3)  DEFAULT NULL COMMENT '置顶时间',
    `created_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_updated_at` (`updated_at`),
    KEY `idx_conversation_user_updated` (`user_id`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话表';

CREATE TABLE IF NOT EXISTS `chat_message` (
    `id`                BIGINT      NOT NULL AUTO_INCREMENT COMMENT '消息ID',
    `conversation_id`   BIGINT      NOT NULL COMMENT '会话ID',
    `role`              VARCHAR(20) NOT NULL COMMENT 'system/user/assistant',
    `content`           LONGTEXT    NOT NULL COMMENT '消息正文',
    `reasoning_content` LONGTEXT    DEFAULT NULL COMMENT '深度思考推理过程',
    `sources_json`      TEXT        DEFAULT NULL COMMENT '知识库引用来源快照(JSON数组)',
    `web_sources_json`  TEXT        DEFAULT NULL COMMENT '联网搜索来源快照(JSON数组)',
    `status`            VARCHAR(20) NOT NULL DEFAULT 'COMPLETED' COMMENT 'STREAMING/COMPLETED/FAILED/CANCELLED',
    `prompt_tokens`     INT         DEFAULT NULL,
    `completion_tokens` INT         DEFAULT NULL,
    `created_at`        DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_conversation_message` (`conversation_id`, `id`),
    CONSTRAINT `fk_message_conversation`
        FOREIGN KEY (`conversation_id`) REFERENCES `conversation` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='对话消息表';

CREATE TABLE IF NOT EXISTS `knowledge_document` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '文档ID',
    `user_id`       BIGINT        NOT NULL COMMENT '用户ID',
    `filename`      VARCHAR(255)  NOT NULL COMMENT '原始文件名',
    `storage_path`  VARCHAR(1024) NOT NULL COMMENT '文件存储路径',
    `file_size`     BIGINT        NOT NULL COMMENT '文件大小(字节)',
    `status`        VARCHAR(20)   NOT NULL DEFAULT 'UPLOADED' COMMENT 'UPLOADED/PROCESSING/READY/INDEXED/FAILED',
    `deleted_at`    DATETIME(3)   DEFAULT NULL COMMENT '逻辑删除时间',
    `delete_status` VARCHAR(20)   NOT NULL DEFAULT 'NONE' COMMENT 'NONE/PENDING/RUNNING/RETRY/SUCCEEDED/DEAD',
    `created_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '上传时间',
    `updated_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_knowledge_document_user_created` (`user_id`, `created_at`),
    KEY `idx_knowledge_document_user_status` (`user_id`, `status`),
    KEY `idx_document_delete_schedule` (`delete_status`, `deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='RAG知识库文档表';

CREATE TABLE IF NOT EXISTS `knowledge_chunk` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT,
    `document_id` BIGINT      NOT NULL COMMENT '文档ID',
    `user_id`     BIGINT      NOT NULL COMMENT '用户ID',
    `chunk_index` INT         NOT NULL COMMENT '分块序号(从0开始)',
    `content`     TEXT        NOT NULL COMMENT '分块文本',
    `char_count`  INT         NOT NULL COMMENT '字符数',
    `created_at`  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_document_chunk` (`document_id`, `chunk_index`),
    KEY `idx_chunk_user_document` (`user_id`, `document_id`),
    CONSTRAINT `fk_chunk_document`
        FOREIGN KEY (`document_id`) REFERENCES `knowledge_document` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='RAG知识库文本分块表';

CREATE TABLE IF NOT EXISTS `document_delete_task` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT,
    `document_id`   BIGINT        NOT NULL,
    `user_id`       BIGINT        NOT NULL,
    `storage_path`  VARCHAR(1024) NOT NULL,
    `status`        VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    `attempt_count` INT           NOT NULL DEFAULT 0,
    `max_attempts`  INT           NOT NULL DEFAULT 8,
    `next_retry_at` DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `locked_by`     VARCHAR(100)  DEFAULT NULL,
    `locked_until`  DATETIME(3)   DEFAULT NULL,
    `last_error`    VARCHAR(2000) DEFAULT NULL,
    `created_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `completed_at`  DATETIME(3)   DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_delete_task_document` (`document_id`),
    KEY `idx_delete_task_schedule` (`status`, `next_retry_at`, `locked_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库异步删除任务表';

CREATE TABLE IF NOT EXISTS `user_llm_config` (
    `id`                BIGINT      NOT NULL AUTO_INCREMENT,
    `user_id`           BIGINT      NOT NULL,
    `provider`          VARCHAR(32) NOT NULL DEFAULT 'deepseek',
    `api_key_encrypted` TEXT        NOT NULL,
    `api_key_masked`    VARCHAR(64) NOT NULL,
    `created_at`        DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`        DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_llm_provider` (`user_id`, `provider`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户自定义模型API Key配置表';
