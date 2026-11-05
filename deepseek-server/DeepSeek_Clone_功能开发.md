# DeepSeek Clone 功能开发记录

> 项目：DeepSeek Clone（Java + Vue AI 聊天与 RAG 知识库）  
> 记录截至：2026-11-04  
> 进度：第 1～3 周已完成；第 4 周 Day 1～3 已完成，Day 4 已规划、尚未确认完成。  
> 说明：第 1～2 周的逐日标题按已完成的功能顺序归纳；因现有记录未保留每一天的完整原始任务清单，以下逐日分配属于**整理性归类**，不应视为逐日原始日志。

## 1. 项目概览

### 1.1 目标

从零开发一个支持多用户的 AI 聊天应用，逐步加入持久化、多轮上下文、流式输出、JWT 身份认证和 RAG 知识库问答。

### 1.2 技术栈

| 领域 | 技术与约定 |
| --- | --- |
| 后端 | Java 17、Spring Boot 3.5.16、Maven 3.9.16 |
| 数据层 | MySQL 8、MyBatis Spring Boot Starter 3.0.5 |
| 前端 | Vue 3、Vite |
| AI 对话 | DeepSeek Chat Completions API，WebClient、SSE |
| 身份认证 | Spring Security、JWT（JJWT 0.12.6）、BCrypt |
| 文档处理 | Apache PDFBox 3.x、固定长度重叠分块 |
| 向量化 | Qwen3.7 Text Embedding Flash API，1024 维（当前配置） |
| 向量数据库 | Qdrant（第 4 周 Day 4 计划接入） |
| 后端包名 | `com.rh.deepseekserver` |
| 后端端口 | `10080` |
| 数据库 | `deepseek_db` |
| 前端开发代理 | `/api` → `http://localhost:10080` |

### 1.3 总体开发进度

| 周次 | 阶段目标 | 进度 |
| --- | --- | --- |
| Week 1 | AI 聊天最小可运行版本 | ✅ Day 1～7 完成 |
| Week 2 | 会话、消息持久化及上下文 | ✅ Day 1～7 完成 |
| Week 3 | 多用户认证、安全隔离及并发 | ✅ Day 1～7 完成 |
| Week 4 | RAG 知识库 | 🟡 Day 1～3 完成；Day 4 已规划 |

---

## 2. Week 1：AI 聊天基础功能（已完成）

> 本周逐日内容根据已完成模块及开发顺序整理，具体日界可能与原始计划存在差异。

| 日期阶段 | 功能开发 | 主要交付与验收 |
| --- | --- | --- |
| Day 1 | 初始化 Spring Boot 工程，确定 Java、Maven、包名、端口和环境变量配置 | 后端可启动；建立 DeepSeek API 调用基础 |
| Day 2 | 对接 DeepSeek 同步聊天接口 | WebClient 发起请求，完成非流式问答 |
| Day 3 | 接入 DeepSeek 流式响应 | 后端通过 SSE/Flux 持续返回模型输出 |
| Day 4 | 初始化 Vue 3 + Vite 前端，搭建聊天页面 | 输入框、消息区、发送交互 |
| Day 5 | 前后端 SSE 联调 | 浏览器逐字/逐段显示回答；处理 `[DONE]` |
| Day 6 | 完善取消生成、加载状态及异常反馈 | 可停止流式请求；请求失败后恢复操作 |
| Day 7 | 端到端测试与阶段总结 | Week 1 完整聊天链路通过 |

**阶段成果：** 已形成“Vue 输入问题 → Spring Boot → DeepSeek → SSE → Vue 实时展示”的可运行闭环。

---

## 3. Week 2：会话管理与多轮上下文（已完成）

> 本周逐日内容同样是依据已完成模块的整理性归类。

| 日期阶段 | 功能开发 | 主要交付与验收 |
| --- | --- | --- |
| Day 1 | 接入 MySQL、MyBatis，建立会话与消息表 | 会话/消息持久化基础 |
| Day 2 | 实现会话管理 CRUD | 新建、列表、重命名、删除会话 |
| Day 3 | 实现聊天消息落库 | 保存用户消息与 AI 回复、查询历史消息 |
| Day 4 | 实现多轮对话上下文组装 | 根据历史消息构造 DeepSeek 请求上下文 |
| Day 5 | 实现上下文 Token 预算与截断策略 | 控制历史上下文长度，避免无限增长 |
| Day 6 | 完善 Vue 会话侧栏、会话切换、恢复及 SSE 联调 | 切换会话加载历史；恢复上次选中会话 |
| Day 7 | 集成测试、异常状态与代码重构 | Week 2 会话和上下文链路验收 |

### 3.1 主要能力

- 会话新建、列表查询、重命名、删除。
- 持久化用户与 AI 消息；查询会话历史。
- 按会话历史组装多轮对话上下文，并按 Token 预算截断。
- 前端支持会话侧栏、切换、历史恢复、SSE 消息状态展示。

### 3.2 典型链路

```text
用户选择会话
  → 查询历史消息
  → 输入新问题
  → 组装历史上下文
  → DeepSeek 生成
  → SSE 展示
  → 持久化回复及状态
```

---

## 4. Week 3：多用户身份认证与数据安全（已完成）

| 天数 | 开发主题 | 主要实现内容 | 状态 |
| --- | --- | --- | --- |
| Day 1 | 用户数据模型 | 建立 `app_user`，为 `conversation` 增加 `user_id`；更新实体与 Mapper | ✅ |
| Day 2 | 注册与登录 | BCrypt 密码哈希；注册、登录接口 | ✅ |
| Day 3 | JWT 与 Spring Security | JWT 签发/校验、认证过滤器、接口保护及测试 | ✅ |
| Day 4 | 会话与消息隔离 | `CurrentUser.id()`、按 `user_id` 查询/修改/删除、跨用户 404、SSE 归属校验 | ✅ |
| Day 5 | Vue 认证页面 | 登录/注册、Token 存储、请求自动携带 Bearer、401 处理、退出登录 | ✅ |
| Day 6 | SSE 并发与取消 | 同会话生成互斥、取消后可再次发送、避免重复自动创建会话、异常与状态清理 | ✅ |
| Day 7 | 集成与安全验收 | 双用户隔离、JWT 异常场景、SSE 并发/取消、数据库与部署安全检查 | ✅ |

### 4.1 主要接口

| 接口 | 功能 |
| --- | --- |
| `POST /api/auth/register` | 注册 |
| `POST /api/auth/login` | 登录并返回 JWT |
| `POST /api/chat/stream` | 带用户归属校验的流式聊天 |
| 会话 CRUD 接口 | 只允许访问当前用户拥有的会话 |

### 4.2 关键实现规则

- JWT 认证后，后端从 SecurityContext 获取用户 ID；业务接口不信任前端提交的 `userId`。
- 会话和消息查询必须带 `user_id` 条件；无权限访问按不存在处理（404）。
- SSE 取消时，前端使用 `AbortController.abort()`；后端清理生成状态和会话占用。
- 消息状态覆盖 `STREAMING`、`COMPLETED`、`FAILED`、`CANCELLED`。
- 避免在创建会话的异步请求完成前重复提交；退出登录时清理相关前端状态。

**阶段成果：** 从单用户聊天演进为具有登录、身份认证、数据隔离与流式生成控制的多用户 AI 应用。

---

## 5. Week 4：RAG 知识库开发（进行中）

| 天数 | 开发主题 | 主要内容 | 状态 |
| --- | --- | --- | --- |
| Day 1 | PDF 上传与文档管理 | `knowledge_document`、上传、列表、详情、删除、用户归属校验 | ✅ 已完成 |
| Day 2 | PDF 解析与文本分块 | PDFBox、`knowledge_chunk`、800 字符/120 重叠分块、处理状态 | ✅ 已完成 |
| Day 3 | Qwen Embedding | Qwen3.7 Text Embedding Flash API、批量向量化、1024 维校验、预览与测试 | ✅ 已完成 |
| Day 4 | Qdrant 向量存储与检索 | Collection、向量写入、Top K 检索、按 `userId` 过滤 | 📋 已规划，未确认完成 |
| Day 5 | RAG 问答 | 检索相关 Chunk、组装 Prompt、DeepSeek 生成并引用来源 | 📋 计划 |
| Day 6 | Vue 知识库页面 | 文档上传、状态、索引与检索结果展示 | 📋 计划 |
| Day 7 | RAG 集成测试 | 端到端测试、检索质量与数据隔离验收 | 📋 计划 |

### Day 1：PDF 上传与文档管理（完成）

**数据库：** `knowledge_document`，字段包括 `id`、`user_id`、`filename`、`storage_path`、`file_size`、`status`、`created_at`、`updated_at`。

**Java 类：**

```text
entity/KnowledgeDocument.java
mapper/KnowledgeDocumentMapper.java
service/KnowledgeDocumentService.java
controller/KnowledgeDocumentController.java
```

**接口：**

| 方法 | URL | 说明 |
| --- | --- | --- |
| POST | `/api/knowledge/documents/upload` | 上传 PDF |
| GET | `/api/knowledge/documents` | 查询本人文档列表 |
| GET | `/api/knowledge/documents/{id}` | 查询本人文档详情 |
| DELETE | `/api/knowledge/documents/{id}` | 删除本人文档 |

**实现要点：** 文件大小限制、PDF 扩展名和文件头初步校验、UUID 存储文件名、按用户划分磁盘目录、文档归属检查。API 建议返回 DTO，不暴露服务器真实存储路径。

### Day 2：PDF 解析与文本分块（完成）

**数据库：** `knowledge_chunk`，保存 `document_id`、`user_id`、`chunk_index`、`content`、`char_count` 等。

**Java 类：**

```text
entity/KnowledgeChunk.java
mapper/KnowledgeChunkMapper.java
service/PdfTextExtractor.java
service/TextChunker.java
service/KnowledgeProcessingService.java
```

**主要流程：**

```text
UPLOADED → PROCESSING
              ↓
        PDFBox 提取文本
              ↓
        清洗、固定窗口分块
              ↓
        保存 knowledge_chunk
              ↓
            READY
        （失败则 FAILED）
```

**接口：**

- `POST /api/knowledge/documents/{id}/process`：处理文档。
- `GET /api/knowledge/documents/{id}/chunks`：查看分块。

**参数：** 默认每块 800 个 Java 字符，重叠 120 字符；该数值不等于 Token 数量。扫描版 PDF 暂未实现 OCR。

### Day 3：Qwen Embedding 文本向量化（完成）

**模型：** Qwen3.7 Text Embedding Flash；当前配置 1024 维、每批最多 20 条。Embedding 服务与 DeepSeek 聊天服务独立配置。

**Java 类：**

```text
config/EmbeddingProperties.java
llm/EmbeddingClient.java
service/KnowledgeEmbeddingService.java
dto/ChunkEmbedding.java
controller/KnowledgeEmbeddingController.java
```

> **路径变更记录：** `EmbeddingClient.java` 已从 `client/` 移动至 `llm/`，包名为 `com.rh.deepseekserver.llm`。后续引用统一使用新路径。

**接口：**

- `POST /api/knowledge/embedding/test`：单条文本向量化调试。
- `POST /api/knowledge/documents/{id}/embedding/preview`：按文档分块生成向量预览。

**实现要点：** 分批调用、按响应 `index` 对齐 Chunk、维度校验、数值合法性检查、超时及 HTTP 错误处理；暂不持久化向量。

### Day 4：Qdrant 向量存储与检索（已规划）

**计划配置：** Qdrant Docker、Collection `knowledge_chunks`、1024 维、Cosine 距离、Top K 默认 5。

**计划类：**

```text
config/QdrantProperties.java
vector/QdrantVectorStore.java
vector/VectorSearchResult.java
service/KnowledgeVectorService.java
controller/KnowledgeVectorController.java
```

**计划接口：**

- `POST /api/knowledge/documents/{id}/index`：向量入库。
- `POST /api/knowledge/search`：根据问题检索相关 Chunk。

**计划 Payload：** `userId`、`documentId`、`chunkId`、`chunkIndex`；所有检索必须按当前登录用户过滤。需要考虑重复索引幂等、删除文档后清理向量以及 MySQL/Qdrant 跨存储一致性。

---

## 6. 当前系统架构

```text
Vue 3 + Vite
  ├── 登录 / 注册 / JWT
  ├── 会话列表与历史消息
  ├── SSE 流式聊天与取消
  └── 知识库 UI（Week 4 Day 6 计划）
           │
           ▼
Spring Boot 3 + Spring Security
  ├── AuthController / JWT
  ├── ConversationController / ChatController
  ├── KnowledgeDocumentController
  ├── KnowledgeProcessingService
  └── KnowledgeEmbeddingService
           │
           ├── MySQL 8
           │    ├── app_user
           │    ├── conversation
           │    ├── chat_message
           │    ├── knowledge_document
           │    └── knowledge_chunk
           │
           ├── DeepSeek API（聊天生成）
           ├── Qwen Embedding API（向量化）
           └── Qdrant（Day 4 待实现）
```

## 7. 后续待办与里程碑

- [x] Week 1：完成基本 AI 聊天。
- [x] Week 2：完成会话、消息持久化和上下文。
- [x] Week 3：完成多用户认证、隔离和 SSE 并发控制。
- [x] Week 4 Day 1：完成 PDF 上传管理。
- [x] Week 4 Day 2：完成 PDF 解析和文本分块。
- [x] Week 4 Day 3：完成 Qwen Embedding。
- [ ] Week 4 Day 4：完成 Qdrant 向量入库与语义检索。
- [ ] Week 4 Day 5：完成 RAG 问答链路。
- [ ] Week 4 Day 6：完成 Vue 知识库管理页面。
- [ ] Week 4 Day 7：完成 RAG 集成测试和效果评估。

## 8. 需要持续关注的工程问题

1. **跨用户隔离：** MySQL 查询和 Qdrant 向量搜索均应使用服务端取得的 `userId`。
2. **状态与并发：** SSE 取消、文档处理中断、重复索引等操作需要释放锁并维护正确状态。
3. **跨存储一致性：** 本地文件、MySQL、Qdrant 之间无法依靠单个数据库事务保证原子性，需要补偿与清理机制。
4. **模型配置：** 向量维度、模型版本和查询/文档的 Embedding 方式必须保持兼容。
5. **安全：** API Key/JWT Secret 使用环境变量，生产环境限制调试接口、上传大小和外部服务访问。
6. **RAG 质量：** 当前固定字符分块是基础版本，后续可改进为按段落/句子或 Token 预算分块，并建立检索评估集。

---

*文档根据截至 2026-11-04 的项目对话和完成确认整理。已规划但未确认实现的内容明确标记为“计划”，避免将设计方案误记为实际开发成果。*
