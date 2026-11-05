# PDF 删除与向量索引并发控制设计

## 1. 文档目标

解决 PDF 删除流程与向量索引流程并发执行时，删除任务已经清理 Qdrant，但尚未结束的索引线程随后再次执行 `upsert`，导致已删除文档的向量重新出现的问题。

本文档只讨论并发控制与一致性设计，不改变现有的业务接口语义：

- 删除请求首先在 MySQL 中软删除文档。
- 删除任务异步清理 Qdrant、PDF 文件和文本分块。
- Qdrant 删除保持幂等。
- 已软删除文档必须立即对列表、检索和 RAG 不可见。

## 2. 当前实现概况

### 2.1 向量索引流程

当前索引流程大致为：

1. 从 MySQL 查询文档，确认文档未删除且状态为 `READY`。
2. 查询文档分块。
3. 调用外部 Embedding API 生成向量。
4. 删除 Qdrant 中该文档的旧向量。
5. 向 Qdrant 写入新向量。

其中 Embedding 是耗时操作，步骤 1 与步骤 5 之间存在较大的并发窗口。

### 2.2 删除流程

当前删除流程大致为：

1. 使用 `SELECT ... FOR UPDATE` 锁定 `knowledge_document`。
2. 设置 `deleted_at` 和 `delete_status=PENDING`。
3. 在同一 MySQL 事务中创建删除任务。
4. 后台任务删除 Qdrant 向量。
5. 删除 PDF 文件。
6. 删除 MySQL 文本分块。
7. 将删除状态更新为 `SUCCEEDED`。

### 2.3 已有安全措施

当前检索结果会根据 MySQL 文档和分块再次校验。即使 Qdrant 中存在孤儿向量，软删除文档通常也不会直接返回给用户。

这只能作为最后一道安全防线，不能代替 Qdrant 写入和删除之间的并发控制。孤儿向量仍然会：

- 占用 Qdrant 存储空间；
- 占据向量检索的 `topK` 名额；
- 降低有效检索结果数量；
- 让删除任务显示成功，但外部资源实际不干净。

## 3. 问题时序

典型竞态如下：

```text
索引线程                              删除线程
   |                                     |
   | 查询文档：未删除、READY              |
   |                                     |
   | 调用 Embedding API                  |
   |                                     | 锁定文档记录
   |                                     | 设置 deleted_at
   |                                     | 创建删除任务
   |                                     | 提交事务
   |                                     |
   |                                     | 删除 Qdrant 向量
   |                                     | 删除文件和分块
   |                                     | 删除任务 SUCCEEDED
   |                                     |
   | Embedding 返回                      |
   | 删除旧向量                          |
   | upsert 新向量                       |
   |                                     |
   +---------- 已删除向量复活 ----------+
```

Qdrant 请求使用 `wait=true`，只能保证某一次 Qdrant 操作执行完成，不能在 MySQL 删除事务和另一个 Qdrant 写入请求之间建立顺序。

## 4. 一致性目标

设计需要满足以下不变量：

1. `deleted_at IS NOT NULL` 后，不允许开始新的向量写入。
2. 删除请求与最终向量写入必须针对同一文档进行互斥排序。
3. 删除请求先完成时，尚未写入的索引任务必须停止写入。
4. 索引写入先完成时，后续删除任务必须清理该次写入。
5. 所有 Qdrant 写入入口必须经过统一的并发控制，不能绕过协调层直接调用 `upsert`。
6. MySQL 二次过滤必须保留，避免异常和历史脏数据进入 RAG 上下文。

## 5. 当前阶段推荐方案

当前项目建议采用“耗时计算在锁外，最终写入在文档行锁内”的方案。

### 5.1 核心思想

- Embedding 在数据库事务之外执行，避免长时间持有数据库连接和行锁。
- Embedding 完成后，最终写入阶段开启一个新的短事务。
- 索引最终写入和删除请求使用相同的 `knowledge_document` 行锁。
- 获取锁后必须重新读取 `deleted_at` 和文档状态。
- 只有文档仍未删除且状态仍为 `READY` 时，才能执行 Qdrant 写入。

### 5.2 索引流程

```text
读取活动文档
    |
    v
读取 Chunk 并生成 Embedding（事务外）
    |
    v
开启最终写入事务
    |
    v
SELECT knowledge_document ... FOR UPDATE
    |
    +-- 文档不存在或 deleted_at 非空 --> 取消写入
    |
    +-- status 不是 READY ------------> 取消写入
    |
    v
Qdrant 删除旧向量
    |
    v
Qdrant upsert 新向量
    |
    v
提交事务并释放行锁
```

### 5.3 删除流程

删除请求继续使用同一条文档记录的 `FOR UPDATE` 锁：

```text
开启删除事务
    |
    v
SELECT knowledge_document ... FOR UPDATE
    |
    +-- 已软删除 --> 返回已有删除任务状态
    |
    v
设置 deleted_at 和 delete_status=PENDING
    |
    v
创建删除任务
    |
    v
提交事务
```

### 5.4 两种并发顺序

#### 索引先获得行锁

```text
索引获得行锁
Qdrant 写入完成
索引提交并释放行锁
删除请求获得行锁
设置软删除标记并创建任务
删除任务清理 Qdrant
```

最终 Qdrant 中不存在该文档向量。

#### 删除先获得行锁

```text
删除请求获得行锁
设置 deleted_at 并提交
索引获得行锁
索引重新检查发现 deleted_at 非空
索引取消 Qdrant 写入
```

最终 Qdrant 中同样不存在复活向量。

## 6. 代码结构建议

### 6.1 行锁查询

索引和删除必须复用语义相同的锁定查询。该查询不能过滤 `deleted_at IS NULL`，否则无法区分“文档不存在”和“文档已经删除”。

```java
@Select("""
    SELECT
        id,
        user_id AS userId,
        filename,
        storage_path AS storagePath,
        file_size AS fileSize,
        status,
        delete_status AS deleteStatus,
        deleted_at AS deletedAt,
        created_at AS createdAt,
        updated_at AS updatedAt
    FROM knowledge_document
    WHERE id = #{id}
      AND user_id = #{userId}
    FOR UPDATE
    """)
KnowledgeDocument lockOwned(
        @Param("id") Long id,
        @Param("userId") Long userId
);
```

### 6.2 最终写入协调服务

建议将最终写入放进独立 Spring Bean，确保 `@Transactional` 能通过 Spring 代理生效。

```java
@Service
public class KnowledgeVectorIndexFinalizer {

    private final KnowledgeDeleteDocumentMapper documentMapper;
    private final QdrantVectorStore vectorStore;

    public KnowledgeVectorIndexFinalizer(
            KnowledgeDeleteDocumentMapper documentMapper,
            QdrantVectorStore vectorStore
    ) {
        this.documentMapper = documentMapper;
        this.vectorStore = vectorStore;
    }

    @Transactional
    public int finalizeIndex(
            Long userId,
            Long documentId,
            List<ChunkEmbedding> embeddings
    ) {
        KnowledgeDocument document =
                documentMapper.lockOwned(documentId, userId);

        if (document == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "文档不存在"
            );
        }

        if (document.getDeletedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档已删除，取消向量写入"
            );
        }

        if (!"READY".equals(document.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "文档状态不允许建立索引"
            );
        }

        vectorStore.deleteByDocument(userId, documentId);
        vectorStore.upsert(embeddings);

        return embeddings.size();
    }
}
```

### 6.3 外层索引服务

```java
public IndexResult indexDocument(Long userId, Long documentId) {
    KnowledgeDocument document =
            documentService.get(userId, documentId);

    if (!"READY".equals(document.getStatus())) {
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "文档尚未完成解析"
        );
    }

    // 耗时操作在事务外执行。
    List<ChunkEmbedding> embeddings =
            embeddingService.embedDocument(userId, documentId);

    if (embeddings.isEmpty()) {
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "文档没有可索引的文本"
        );
    }

    // Collection 初始化不需要文档级行锁。
    vectorStore.ensureCollection();

    int count = indexFinalizer.finalizeIndex(
            userId,
            documentId,
            embeddings
    );

    return new IndexResult(documentId, "INDEXED", count);
}
```

### 6.4 事务代理注意事项

不能在同一个类中通过 `this.finalizeIndex(...)` 调用带有 `@Transactional` 的方法，因为这种自调用不会经过 Spring 事务代理。

可选择：

- 将最终写入方法放进独立 Spring Bean；
- 或显式使用 `TransactionTemplate`。

## 7. 为什么不能只做二次检查

下面的代码仍然存在竞态：

```java
if (!documentDeleted(documentId)) {
    vectorStore.upsert(embeddings);
}
```

可能发生：

```text
索引检查未删除
删除任务删除 Qdrant
索引执行 upsert
```

检查和写入不是原子操作，因此二次检查必须与删除请求通过同一把锁建立顺序。

## 8. 为什么不能只做补偿删除

在 `upsert` 后再次读取 MySQL，如果发现已删除就补偿调用 Qdrant 删除，能够缩小问题窗口，但不能独立保证正确性：

- 进程可能在 `upsert` 成功后、补偿删除前崩溃；
- 网络超时可能导致客户端认为写入失败，但 Qdrant 实际已经写入；
- 删除任务可能已经是 `SUCCEEDED`，不会再次清理。

补偿删除可以保留为额外保护，但不能替代互斥排序。

## 9. 异常处理要求

### 9.1 Qdrant 写入失败

- 最终写入方法抛出异常。
- 不返回 `INDEXED`。
- 文档不能被错误标记为索引成功。
- 允许用户重试索引。

### 9.2 索引等待行锁期间文档被删除

- 获得锁后检查到 `deleted_at IS NOT NULL`。
- 返回 `409 Conflict`。
- 不执行 Qdrant 写入。

### 9.3 删除等待行锁期间索引完成

- 删除获得锁后设置软删除标记并创建删除任务。
- 删除任务随后清理刚刚写入的向量。

### 9.4 删除任务重复执行

Qdrant 删除继续保持幂等。同一文档不存在向量时再次删除，应视为成功。

### 9.5 超时控制

由于最终写入期间会持有数据库行锁，Qdrant 客户端必须配置明确且较短的超时时间，避免数据库连接和文档行锁被无限占用。

## 10. 必须统一的写入入口

以下入口都不得绕过最终写入协调服务：

- 手动文档索引接口；
- PDF 解析完成后的自动索引；
- 重新解析后的重新索引；
- 索引失败重试任务；
- 后续批量导入和后台索引任务。

如果任意入口直接调用 `QdrantVectorStore.upsert()`，并发控制就会失效。

建议把 `QdrantVectorStore` 视为基础设施组件，只由索引协调服务和删除清理服务调用。

## 11. 测试设计

### 11.1 删除先完成

1. 索引线程完成 Embedding，但暂停在最终写入之前。
2. 发起删除并等待软删除事务提交。
3. 运行删除任务并完成 Qdrant 清理。
4. 恢复索引线程。
5. 断言索引返回冲突，不执行 `upsert`。
6. 断言 Qdrant 不存在该文档向量。

### 11.2 索引先获得锁

1. 索引最终写入事务获得文档行锁。
2. 暂停 Qdrant `upsert`。
3. 并发发起删除请求。
4. 断言删除请求等待行锁。
5. 恢复并完成索引写入。
6. 删除请求获得锁并创建删除任务。
7. 删除任务清理 Qdrant。
8. 断言最终不存在该文档向量。

### 11.3 多个索引请求并发

1. 同时发起两个相同文档的索引请求。
2. 断言最终写入阶段按行锁串行执行。
3. 断言 Qdrant 中没有重复或残留的旧 Chunk。

后续可增加独立的 `index_status` 或索引任务表，避免重复计算 Embedding。

### 11.4 删除任务重试

1. 模拟第一次 Qdrant 删除超时。
2. 断言删除任务进入 `RETRY`。
3. 再次执行删除。
4. 断言任务最终 `SUCCEEDED`，且 Qdrant 无残留向量。

### 11.5 检索安全兜底

1. 人工向 Qdrant 插入一个属于软删除文档的测试 Point。
2. 执行语义检索。
3. 断言 MySQL 二次校验过滤该结果。
4. 断言该结果不会进入 RAG 上下文。

## 12. 方案局限

该方案适合当前学习项目和中低并发场景，但需要在数据库事务中执行 Qdrant 网络请求，因此存在以下代价：

- Qdrant 响应较慢时，数据库连接占用时间增加；
- 同一文档的删除和索引会被串行化；
- MySQL 与 Qdrant 仍然不是分布式事务；
- 极端情况下，数据库连接中断与外部请求结果不确定仍需要对账任务处理。

因此必须同时保留：

- Qdrant 幂等删除；
- 删除任务重试；
- MySQL 检索结果二次过滤；
- 定期孤儿向量对账或清理能力。

## 13. 后续生产化演进

当索引规模和并发量上升后，可升级为版本化索引和任务状态机：

1. `knowledge_document` 增加 `lifecycle_version` 或 `index_version`。
2. 删除时在同一事务内递增版本号并设置软删除标记。
3. 索引任务记录启动时读取到的版本号。
4. Qdrant Point ID 和 payload 包含索引版本号。
5. 旧版本任务即使迟到写入，也只能生成旧版本 Point，不能覆盖当前版本。
6. 检索结果根据 MySQL 当前文档状态和版本再次校验。
7. 后台对账任务周期性删除软删除文档和过期版本的所有 Point。
8. 所有索引和删除操作进入统一的文档级任务队列，实现单文档有序执行。

示例 payload：

```json
{
  "userId": 10,
  "documentId": 25,
  "chunkId": 3001,
  "chunkIndex": 0,
  "indexVersion": 4
}
```

版本化方案重点解决跨进程崩溃、网络结果不确定和大规模异步任务问题，但实现成本高于当前行锁方案，建议分阶段建设。

## 14. 实施顺序

建议按以下顺序实施：

1. 抽取统一的文档行锁查询。
2. 新增独立的索引最终写入协调服务。
3. 将 Embedding 保持在事务外。
4. 在行锁内重新检查 `deleted_at` 和文档状态。
5. 将所有 Qdrant 写入入口切换到协调服务。
6. 增加并发测试和删除重试测试。
7. 保留 MySQL 二次过滤。
8. 后续增加索引状态、版本号和孤儿向量对账任务。

## 15. 验收标准

- 删除先完成时，迟到的索引任务不能执行 Qdrant `upsert`。
- 索引先完成时，删除任务最终能够清理全部向量。
- 删除接口和索引接口并发压测后，Qdrant 不存在已删除文档的残留 Point。
- 已删除文档不会出现在列表、检索结果或 RAG 上下文中。
- Qdrant 临时故障后，删除任务能够重试并最终成功。
- 任何业务代码都不能绕过协调服务直接写入文档向量。

