# PDF 文档删除流程设计

## 1. 背景

知识库中的 PDF 文档同时存在于多个存储介质：

- MySQL：文档元数据和文本分块。
- 本地文件系统：原始 PDF 文件。
- Qdrant：文本分块对应的向量 Point。

MySQL 事务无法同时覆盖文件系统和 Qdrant。若在一次 HTTP 请求中依次删除三处数据，任意一步失败都可能造成部分删除。因此，本设计采用：

> MySQL 软删除 + 本地事务创建删除任务 + 后台定时重试 + Qdrant 幂等删除 + 最终一致性。

该方案属于事务型 Outbox/任务表模式，适合当前 Spring Boot、MySQL、Qdrant 的单体项目，也可扩展到多实例部署。

## 2. 设计目标

### 2.1 功能目标

1. 用户只能删除属于自己的文档。
2. 删除接口成功后，文档立即从列表、详情和 RAG 检索中消失。
3. Qdrant 或文件系统暂时不可用时，不影响 MySQL 中的逻辑删除。
4. 外部资源删除失败后可以自动重试。
5. 重复请求、任务重复执行和服务重启均不会产生错误结果。
6. 删除任务可追踪、可告警、可人工重放。

### 2.2 一致性约束

- 文档一旦进入删除状态，就不能再被解析、向量化或参与检索。
- 文档软删除与删除任务创建必须同时提交或同时回滚。
- Qdrant 删除成功但任务状态未更新时，重复执行仍必须安全。
- 后台清理完成前，允许外部资源短暂残留，但不能被业务读取。
- 删除任务最终只能进入 `SUCCEEDED` 或 `DEAD`。

## 3. 总体流程

```mermaid
flowchart TD
    A[DELETE /api/knowledge/documents/{id}] --> B{校验用户与文档归属}
    B -->|无权限或不存在| C[返回 404]
    B -->|合法| D[开启 MySQL 事务]
    D --> E[文档标记为软删除]
    E --> F[插入唯一删除任务 PENDING]
    F --> G[提交事务]
    G --> H[返回 202 Accepted]
    G --> I[文档立即从业务查询中隐藏]
    J[定时任务] --> K[抢占到期任务]
    K --> L[删除 Qdrant Points]
    L --> M[删除本地 PDF]
    M --> N[清理 MySQL Chunk/物理归档]
    N --> O[任务标记 SUCCEEDED]
    L -->|可重试异常| P[RETRY + 下次执行时间]
    M -->|可重试异常| P
    P --> J
    P -->|超过最大次数| Q[DEAD + 告警]
```

## 4. 文档状态设计

当前文档状态描述的是处理过程：

```text
UPLOADED / PROCESSING / READY / FAILED
```

删除属于另一个生命周期维度。推荐新增字段，而不是完全复用现有 `status`：

```text
deleted_at     DATETIME(3) NULL
delete_status  NONE / PENDING / RUNNING / RETRY / SUCCEEDED / DEAD
```

推荐规则：

- `deleted_at IS NULL`：正常业务文档。
- `deleted_at IS NOT NULL`：对用户和 RAG 立即不可见。
- `delete_status=PENDING/RETRY/RUNNING`：外部资源仍在清理。
- `delete_status=SUCCEEDED`：Qdrant 和文件系统均已完成清理。
- `delete_status=DEAD`：超过重试上限，需要人工处理。

如果希望简化第一版，也可以将 `DELETING`、`DELETED` 加入现有 `status`，但后续表达“解析失败且正在删除”等组合状态会比较困难。

## 5. 数据库设计

### 5.1 文档表变更

示例：

```sql
ALTER TABLE knowledge_document
    ADD COLUMN deleted_at DATETIME(3) NULL
        COMMENT '逻辑删除时间',
    ADD COLUMN delete_status VARCHAR(20) NOT NULL DEFAULT 'NONE'
        COMMENT 'NONE/PENDING/RUNNING/RETRY/SUCCEEDED/DEAD',
    ADD KEY idx_document_delete_schedule (
        delete_status,
        deleted_at
    );
```

所有正常查询必须包含：

```sql
AND deleted_at IS NULL
```

包括：

- 文档列表。
- 文档详情。
- PDF 解析入口。
- Embedding 入口。
- Qdrant 索引入口。
- Chunk 查询。
- RAG 检索后的 MySQL 二次校验。

### 5.2 删除任务表

```sql
CREATE TABLE document_delete_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    document_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    storage_path VARCHAR(1024) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        COMMENT 'PENDING/RUNNING/RETRY/SUCCEEDED/DEAD',
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 8,
    next_retry_at DATETIME(3) NOT NULL,

    locked_by VARCHAR(100) DEFAULT NULL,
    locked_until DATETIME(3) DEFAULT NULL,

    last_error VARCHAR(2000) DEFAULT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3),
    completed_at DATETIME(3) DEFAULT NULL,

    PRIMARY KEY (id),
    UNIQUE KEY uk_delete_task_document (document_id),
    KEY idx_delete_task_schedule (
        status,
        next_retry_at,
        locked_until
    )
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci
  COMMENT='知识库文档删除任务表';
```

设计说明：

- `UNIQUE(document_id)` 防止重复删除生成重复任务。
- `storage_path` 保存任务创建时的文件路径，避免文档记录物理删除后无法清理文件。
- `locked_by`、`locked_until` 用于多实例任务抢占和宕机恢复。
- `last_error` 不保存完整堆栈，只保存经过截断和脱敏的错误摘要。
- 第一版可以保留成功任务用于审计，后续再定期归档。

## 6. 删除接口事务边界

删除接口只在同一个 MySQL 事务中执行以下操作：

1. 按 `document_id + user_id` 查询并校验归属。
2. 使用条件更新将文档标记为软删除。
3. 插入删除任务；重复删除时利用唯一键保持幂等。
4. 提交事务。

伪代码：

```text
transaction {
    document = findOwnedActive(documentId, userId)
    if document 不存在:
        return 404

    update document
       set deleted_at = now,
           delete_status = PENDING
     where id = documentId
       and user_id = userId
       and deleted_at is null

    insert document_delete_task if absent
}
```

事务内禁止执行：

- Qdrant HTTP 请求。
- `Files.delete*`。
- 长时间 PDF 处理。
- Embedding 调用。

这些操作无法被 MySQL 回滚，并会延长数据库锁持有时间。

## 7. API 语义

推荐：

```http
DELETE /api/knowledge/documents/{id}
Authorization: Bearer <token>

HTTP/1.1 202 Accepted
```

可选响应：

```json
{
  "documentId": 123,
  "deleteStatus": "PENDING"
}
```

语义：

- 首次删除：文档立即不可见，返回 `202`。
- 同一用户重复删除：保持幂等，可返回 `202` 或 `204`。
- 文档不存在或属于其他用户：统一返回 `404`，避免资源枚举。
- 删除任务进入 `DEAD` 不应使文档重新可见。

## 8. 后台任务调度

### 8.1 任务抢占

多实例或调度重叠时，不能让多个 Worker 同时执行同一任务。推荐在短事务内领取任务：

```sql
SELECT *
FROM document_delete_task
WHERE status IN ('PENDING', 'RETRY')
  AND next_retry_at <= NOW(3)
  AND (
      locked_until IS NULL
      OR locked_until < NOW(3)
  )
ORDER BY next_retry_at, id
LIMIT 20
FOR UPDATE SKIP LOCKED;
```

然后设置：

```text
status       = RUNNING
locked_by    = 当前实例标识
locked_until = 当前时间 + 租约时长
```

提交领取事务后，再执行 Qdrant 和文件系统操作。

### 8.2 租约恢复

只使用 `RUNNING` 状态不够。如果应用在执行中宕机，任务会永久卡住。因此：

- `locked_until` 到期后允许其他实例重新领取。
- Worker 执行时间可能超过租约时，应续租或设置足够安全的租约时间。
- 任务完成更新时校验 `locked_by`，防止旧 Worker 覆盖新 Worker 的结果。

### 8.3 重试策略

建议指数退避并加入随机抖动：

```text
第 1 次：10 秒
第 2 次：30 秒
第 3 次：2 分钟
第 4 次：10 分钟
第 5 次：1 小时
后续：按上限继续退避
```

错误分类：

| 错误类型 | 处理方式 |
|---|---|
| 网络超时、连接失败 | RETRY |
| HTTP 429 | RETRY |
| Qdrant 5xx | RETRY |
| 文件暂时被占用 | RETRY |
| 参数或过滤器非法 | DEAD |
| Collection 配置错误 | DEAD 并告警 |
| 向量或文件已经不存在 | 视为成功 |

达到 `max_attempts` 后：

```text
status = DEAD
last_error = 最后一次错误摘要
```

需要提供人工重新执行或重置为 `RETRY` 的运维能力。

## 9. Qdrant 幂等删除

当前 Point payload 已包含：

```json
{
  "userId": 1,
  "documentId": 123,
  "chunkId": 456,
  "chunkIndex": 0
}
```

删除时必须同时使用 `userId + documentId`：

```json
{
  "filter": {
    "must": [
      {
        "key": "userId",
        "match": { "value": 1 }
      },
      {
        "key": "documentId",
        "match": { "value": 123 }
      }
    ]
  }
}
```

请求：

```http
POST /collections/{collection}/points/delete?wait=true
```

约束：

- 使用 `/points/delete` 删除完整 Point，不使用 `/points/payload/delete`。
- `wait=true`，确认 Qdrant 已完成操作后再标记步骤成功。
- 删除不到任何 Point 也视为成功，以支持重复执行。
- 对 `userId`、`documentId` 创建 Qdrant payload index，提高过滤检索和过滤删除效率。
- Qdrant 超时不能直接判断操作未执行；重试必须依赖幂等性。

## 10. 本地 PDF 删除

文件删除使用：

```text
Files.deleteIfExists(path)
```

执行前必须：

1. 将路径转换为绝对规范路径。
2. 验证路径位于配置的 `storageRoot/userId` 目录中。
3. 禁止删除存储根目录、用户目录或目录外路径。
4. 记录失败原因并进入重试，不能静默吞掉异常。

Qdrant 删除成功、文件删除失败时，任务整体进入 `RETRY`。下次重新执行 Qdrant 删除不会产生副作用，然后继续尝试文件删除。

可在任务表增加分步进度：

```text
vector_deleted_at
file_deleted_at
chunks_deleted_at
```

第一版也可以每次完整重放全部步骤，以简化状态机。

## 11. MySQL Chunk 与检索隔离

软删除提交后，后台任务可能尚未删除 Qdrant Point。因此必须确保旧向量即使被检索到，也无法返回业务结果。

推荐在查询 Chunk 时关联文档表：

```sql
SELECT c.*
FROM knowledge_chunk c
JOIN knowledge_document d
  ON d.id = c.document_id
WHERE c.id = #{chunkId}
  AND c.user_id = #{userId}
  AND d.deleted_at IS NULL;
```

这样即使 Qdrant 中仍有残留 Point，MySQL 二次校验也会丢弃该结果。

另一种方案是在软删除事务中直接删除 Chunk。该方案简单，但会失去恢复文档的能力。

## 12. 删除与处理/索引并发

必须处理以下竞态：

```text
索引任务读取到 READY
    ↓
删除任务删除 Qdrant Point
    ↓
旧索引任务完成并重新写入 Point
    ↓
已删除文档的向量复活
```

最低要求：

- 解析、Embedding、索引入口均拒绝 `deleted_at IS NOT NULL` 的文档。
- 写入 Qdrant 前再次检查文档删除状态。
- 删除任务必须在可能的旧索引任务之后再次执行幂等删除。

推荐增强方案：

- 增加 `index_version`。
- Qdrant payload 写入 `indexVersion`。
- 索引任务通过数据库条件更新获取执行权。
- 删除任务按 `userId + documentId` 删除所有版本。
- 解析、索引和删除共享明确的数据库状态机或互斥控制。

## 13. 最终物理删除

完成外部资源清理后有两种策略。

### 策略 A：保留墓碑记录

- 文档记录保留，状态为 `SUCCEEDED`。
- 便于审计和重复删除判断。
- 定期归档历史数据。

### 策略 B：延迟物理删除

- 任务成功后物理删除 `knowledge_chunk`。
- 延迟若干天后物理删除 `knowledge_document`。
- 删除任务独立保留审计记录。

推荐第一版使用策略 A，等删除链路稳定后再增加定期物理清理。

如果删除任务表对文档表设置外键，不要使用会在文档删除时级联删除任务的配置，否则可能丢失审计和失败恢复信息。

## 14. 可观测性

建议记录以下指标：

- `PENDING`、`RETRY`、`RUNNING`、`DEAD` 任务数量。
- 最老待处理任务的等待时长。
- 删除成功率和平均执行时间。
- Qdrant 删除失败次数。
- 文件删除失败次数。
- 每个任务的重试次数。
- 租约过期后被重新领取的次数。

日志字段至少包含：

```text
taskId
documentId
userId
attemptCount
workerId
status
errorType
```

不得记录 JWT、API Key、完整 PDF 内容或未经处理的敏感文件路径。

## 15. 测试清单

### 15.1 事务测试

- 删除任务插入失败时，文档软删除回滚。
- 文档软删除失败时，不创建任务。
- 重复删除不产生重复任务。
- 用户 A 不能删除用户 B 的文档。

### 15.2 Worker 测试

- Qdrant 不可用时进入 `RETRY`。
- Qdrant 删除成功但任务状态更新前宕机，重试仍成功。
- 文件已经不存在时任务成功。
- 文件暂时不可删除时进入重试。
- 超过最大重试次数后进入 `DEAD`。
- 租约过期后任务可以被重新领取。
- 两个 Worker 不会同时执行同一任务。

### 15.3 业务隔离测试

- 软删除提交后，文档立即不出现在列表中。
- 详情接口对软删除文档返回 404。
- 解析、Embedding、索引接口拒绝软删除文档。
- Qdrant 尚未清理时，软删除文档也不会出现在 RAG 结果中。
- 删除与索引并发时，不会产生向量复活。

### 15.4 幂等测试

- 同一删除接口调用多次结果一致。
- 同一任务执行多次结果一致。
- Qdrant 中没有 Point 时删除仍成功。
- 本地 PDF 已被删除时重复执行仍成功。

## 16. 分阶段实施建议

### 第一阶段：最小可用闭环

1. 增加 `deleted_at` 和删除任务表。
2. 软删除与任务创建放入同一事务。
3. 所有业务查询排除软删除文档。
4. 单实例 `@Scheduled` 执行 Qdrant 和文件删除。
5. 指数重试、最大次数和 `DEAD` 状态。
6. 补充核心失败和幂等测试。

### 第二阶段：并发安全

1. `FOR UPDATE SKIP LOCKED` 批量领取任务。
2. 增加 `locked_by`、`locked_until` 和租约恢复。
3. 解决删除与解析/索引并发问题。
4. 增加 Qdrant payload index。

### 第三阶段：生产化

1. 指标、告警和任务管理接口。
2. 人工重放 `DEAD` 任务。
3. 成功任务归档。
4. 延迟物理删除墓碑记录。
5. 多实例压测和故障注入测试。

## 17. 评审结论

该设计方向合理，适合当前项目。上线前必须满足以下三个核心条件：

1. **软删除和删除任务在同一个 MySQL 事务中提交。**
2. **软删除成功后，所有读取和 RAG 查询立即排除该文档。**
3. **任务具备唯一约束、幂等执行、租约抢占、退避重试和 DEAD 状态。**

最需要重点验证的风险是删除与解析/索引并发。若不处理，Qdrant Point 可能在删除后被旧索引任务重新写入。
