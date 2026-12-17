# DeepSeek Clone

一个基于 **Spring Boot 3 + Vue 3 + MySQL 8 + Qdrant** 的全栈 AI 对话与私有知识库（RAG）应用，支持多轮流式对话、深度思考、智能联网搜索、混合检索知识库问答、用户自定义加密 API Key 管理、滑动拼图防攻击认证以及 Docker Compose 一键部署。

---

## 核心功能

### 1. AI 对话体验
- **SSE 实时流式输出**：支持 Markdown 实时渲染、代码语法高亮与代码块一键复制。
- **深度思考模式**：支持开启模型推理链（`reasoning_content`），可折叠/展开并持久化保存。
- **智能联网搜索**：可选开启实时联网检索，自动汇总网页来源并持久化展示。
- **完整会话管理**：
  - 首轮消息自动生成会话标题，避免重复创建空白会话；
  - 支持历史对话**置顶 / 取消置顶**、重命名与删除；
  - 消息气泡悬停显示**一键复制**与**用户消息原地编辑重发**（截断旧分支并重新生成）。

### 2. 私有知识库（RAG）
- **可视化知识库管理页面**：支持拖拽/点击上传 PDF（单文件最大 20 MB）、状态追踪、分块内容预览、一键解析与建立索引、异步安全删除。
- **语义边界递归切分**：按章节标题、段落与句子边界切分，同章节跨块保留句级重叠并注入所属章节上下文。
- **混合检索 + RRF 融合**：结合 Qdrant 1024 维向量语义召回与 MySQL 轻量 BM25 词法召回，采用 RRF（Reciprocal Rank Fusion）重排，同文档命中片段按原始 `chunkIndex` 升序拼装。
- **多轮 Query 改写**：多轮追问时自动结合最近对话上下文改写独立检索词（5 秒超时自动安全降级）。
- **引用来源持久化**：展示真实文档文件名与片段序号，并与联网来源一同持久化至数据库，刷新页面不丢失。

### 3. 用户自定义 API Key（多租户隔离）
- **无服务端 Key 兜底**：每位用户登录后在右上角「API 设置」中自行配置：
  - **对话模型（DeepSeek）API Key**
  - **向量模型（Embedding）API Key**（用于知识库切分向量化与语义检索）
- **安全存储**：服务端使用 **AES-256-GCM** 加密落库，接口仅返回脱敏后的 `maskedApiKey`，支持在线连通性测试与一键清除。

### 4. 登录安全防护
- **JWT 无状态鉴权** + `BCrypt` 密码加密。
- **IP 滑动窗口限流**：防止暴力撞库与 BCrypt CPU 耗尽（返回 HTTP `429` 与冷却倒计时）。
- **滑动拼图验证码**：基于纯 Java2D 实现（无第三方依赖），连续输错 2 次密码后第 3 次自动触发，校验对齐坐标与基础拖动行为，一次性消费防重放。
- **账号临时锁定 & 防时序枚举**：连续失败 5 次临时锁定 15 分钟；用户不存在时仍执行虚拟 BCrypt 校验，消除耗时差异。

---

## 技术栈

| 层级 | 技术选型 |
| :--- | :--- |
| **前端** | Vue 3、Vite 8、Marked、DOMPurify、Highlight.js |
| **后端** | Java 17、Spring Boot 3.5、Spring Security、Spring WebFlux（WebClient / SSE）、MyBatis 3、Apache PDFBox、Jsoup |
| **数据存储** | MySQL 8.0（业务数据与加密密钥）、Qdrant（1024 维向量索引） |
| **部署运维** | Docker、Docker Compose、Nginx（SPA 托管 + SSE 无缓冲反代） |

---

## 项目结构

```text
deepseek-clone/
├── docker-compose.yml              # Docker Compose 一键编排（适配 2C4G 内存限制）
├── .env.example                    # 生产环境变量模板
├── deploy/
│   └── mysql/
│       ├── init.sql                # 全部 7 张业务表初始化 DDL
│       └── my.cnf                  # 2C4G 专用 MySQL 内存调优配置
├── deepseek-server/                # Spring Boot 后端服务
│   ├── Dockerfile                  # Maven + JRE 17 多阶段构建
│   ├── settings.docker.xml         # Docker 构建用阿里云 Maven 镜像配置
│   └── src/main/java/com/rh/deepseekserver/
│       ├── config/                 # Security、WebClient、RAG/Embedding/Qdrant 配置
│       ├── controller/             # Auth、Chat、Conversation、Knowledge、Settings 接口
│       ├── crypto/                 # AES-256-GCM API Key 加解密器
│       ├── llm/                    # DeepSeekClient、EmbeddingClient
│       ├── rag/                    # 混合检索、BM25、Query 改写、Prompt 构建
│       ├── search/                 # 联网搜索提供者与编排
│       ├── security/               # JWT、IP 限流与账号锁定、Java2D 滑动拼图验证码
│       ├── service/                # 会话、消息、知识库解析/切分/索引/异步删除
│       └── vector/                 # Qdrant 向量存储封装
└── deepseek-web/                   # Vue 3 前端应用
    ├── Dockerfile                  # Node 22 构建 + Nginx 托管
    ├── nginx.conf                  # Gzip、SPA 回退、SSE 无缓冲反代
    └── src/
        ├── api/                    # http、auth、conversation、knowledge、settings
        ├── components/             # AuthView、SlideCaptchaModal、ConversationSidebar、KnowledgeBaseView、LlmSettingsModal
        └── utils/                  # Markdown 安全渲染与代码高亮
```

---

## 快速部署（Docker Compose，推荐）

适配 **2C4G 及以上** Linux 云服务器，内置 MySQL 自动建表、2C4G 内存限额与国内 Maven/npm 镜像加速：

```bash
# 1. 拉取代码
git clone <你的仓库地址> && cd deepseek-clone

# 2. 复制并配置环境变量（务必修改数据库密码、JWT_SECRET 与 APP_CRYPTO_SECRET）
cp .env.example .env
vim .env

# 3. 一键构建并后台启动
docker compose up -d --build
```

启动完成后访问 `http://<服务器IP>`（若修改了 `WEB_PORT` 如 `8080`，则访问 `http://<服务器IP>:8080`）：
1. 点击登录页下方 **「没有账号？注册」** 创建账号并登录；
2. 点击右上角 **「API 设置」** 配置你自己的 DeepSeek API Key（使用知识库问答时同步配置向量模型 API Key）。

### 主要环境变量（`.env`）

| 变量名 | 说明 | 示例 / 默认值 |
| :--- | :--- | :--- |
| `WEB_PORT` | 对外暴露的 HTTP 端口 | `80`（80 被占用可改 `8080`） |
| `MYSQL_ROOT_PASSWORD` | MySQL root 密码 | 必填，强随机密码 |
| `DB_USERNAME` / `DB_PASSWORD` | 应用数据库账号与密码 | `deepseek` / 必填强密码 |
| `JWT_SECRET` | JWT 签名密钥（建议 ≥ 64 位十六进制） | `openssl rand -hex 32` 生成 |
| `APP_CRYPTO_SECRET` | 用户 API Key 加密主密钥（**上线后勿随意修改**） | 必填，强随机字符串 |
| `APP_TRUST_PROXY_HEADERS` | 是否信任反代头（Nginx 部署时开启以识别真实 IP） | `true` |
| `JAVA_OPTS` | JVM 内存与无头绘图参数 | `-Xms384m -Xmx768m -XX:MaxMetaspaceSize=256m -Djava.awt.headless=true` |

---

## 本地开发运行

### 前置依赖
- JDK 17+
- Node.js 20+
- MySQL 8.0（导入 [deploy/mysql/init.sql](deploy/mysql/init.sql) 创建 `deepseek_db`）
- Qdrant（监听 `http://localhost:16333`，如 `docker run -d -p 16333:6333 qdrant/qdrant`）

### 启动后端（默认端口 `10080`）
```bash
cd deepseek-server
./mvnw spring-boot:run
# Windows PowerShell: .\mvnw.cmd spring-boot:run
```

### 启动前端（开发代理 `/api` → `http://localhost:10080`）
```bash
cd deepseek-web
npm install
npm run dev -- --host 127.0.0.1 --port 3000
```

### 运行测试与构建
```bash
# 后端单元测试
cd deepseek-server && ./mvnw test

# 前端生产构建
cd deepseek-web && npm run build
```

---

## 核心 API 概览

| 模块 | 接口 | 说明 |
| :--- | :--- | :--- |
| **认证与风控** | `POST /api/auth/register` / `POST /api/auth/login` | 注册与登录（含 IP 限流、失败锁定与验证码校验） |
| **滑动验证码** | `GET /api/auth/captcha/slide` / `POST /api/auth/captcha/verify` | 获取与校验滑动拼图挑战 |
| **API Key 设置** | `GET /api/settings/llm/all`、`PUT/DELETE/POST /api/settings/llm(/test)?provider=...` | 管理 DeepSeek 与向量模型 Key |
| **会话管理** | `GET/POST /api/conversations`、`PATCH /{id}`、`PATCH /{id}/pin`、`DELETE /{id}` | 会话增删改、置顶与历史消息查询 |
| **流式对话** | `POST /api/chat/stream`、`POST /api/chat/messages/{id}/edit` | SSE 流式对话与编辑用户消息重发 |
| **知识库管理** | `POST /api/knowledge/documents/upload`、`/{id}/process`、`/{id}/index`、`/{id}/chunks`、`DELETE /{id}` | PDF 上传、切分、索引、分块预览与异步删除 |

---

## 许可证

详见 [LICENSE](LICENSE)。
