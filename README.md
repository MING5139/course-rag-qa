# 基于 RAG 的课程知识点智能答疑 Web 系统

本仓库采用 Vue 3、Spring Boot 和 Python FastAPI 三个应用，并使用 PostgreSQL 16 + pgvector 保存业务数据与向量索引。

**当前进度：M1、M2、M3、M4、M5、M6 已完成。** 已支持真实登录、课程管理、三类资料真实解析与 pgvector 建库、基于 READY 资料的 `glm-5.4` 可溯源问答、连续追问、拒答、历史恢复，以及学生“有用/需改进”反馈、原因与说明、教师课程范围反馈记录；并完成事务与恢复加固、结构化日志、频率与长度限制、索引一致性检查、Playwright 端到端测试和 24 题真实模型人工评测。

## 本机已验证工具链

| 工具 | 当前版本 | 说明 |
| --- | --- | --- |
| JDK | 21.0.4 LTS | 使用现有 Oracle JDK，无需降级到 Java 17 |
| Maven | 3.9.14 | 使用现有安装 |
| Node.js | 24.20.0 | 使用现有安装 |
| pnpm | 11.5.0 | 前端包管理器 |
| Python | 3.12.2 | 使用系统 `python` 创建虚拟环境 |
| Docker | 29.7.2 | 通过 Docker Compose 启动 PostgreSQL |
| Docker Compose | 5.5.1 | 使用 Compose 插件 |

这些版本均满足当前基础工程要求。技术方案中的 Java 17、Python 3.11 已按本机可用环境调整为 Java 21、Python 3.12。

## 项目结构

```text
course-rag-qa/
├── frontend/       # Vue 3 + TypeScript + Vite
├── backend/        # Spring Boot 3 + Java 21
├── rag-service/    # FastAPI + Python 3.12
├── deploy/         # PostgreSQL 初始化脚本
├── scripts/        # 本地环境脚本
├── docs/           # 产品设计与技术方案
└── compose.yaml    # 本地 PostgreSQL + pgvector
```

## 首次初始化

以下依赖已在本次环境搭建中安装；换机或重建环境时可重复执行。

### 1. 启动 PostgreSQL

先启动 Docker Desktop，然后在项目根目录执行：

```powershell
./scripts/dev-up.ps1
```

也可以直接执行：

```powershell
docker compose up -d postgres
```

本地开发默认连接信息：

- 地址：`localhost:5432`
- 数据库：`course_rag_qa`
- 用户：`course_rag`
- 密码：`course_rag_local`
- 业务 schema：`business`
- RAG schema：`rag`

默认凭据仅用于本机开发，不可用于生产环境。

### 2. 安装后端依赖并测试

```powershell
cd backend
mvn test
```

### 3. 创建 RAG 服务虚拟环境

```powershell
cd rag-service
python -m venv .venv
.\.venv\Scripts\Activate.ps1      # macOS / Linux：source .venv/bin/activate
python -m pip install -r requirements-dev.txt
python -m pytest
```

激活虚拟环境后，本文档其余命令统一用 `python` 调用该环境的解释器；未激活时请把 `python` 换成对应平台的虚拟环境路径（Windows `.\rag-service\.venv\Scripts\python.exe`，macOS / Linux `./rag-service/.venv/bin/python`）。

### 4. 安装前端依赖并测试

```powershell
cd frontend
pnpm install
pnpm test
pnpm build
```

## 启动开发服务

分别打开三个终端。

**业务后端（M1 认证 + M2 课程资料）：**

```powershell
cd backend
$env:JWT_SECRET = 'local-development-only-change-this-32-byte-secret'
$env:LOCAL_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:LOCAL_STUDENT_PASSWORD = 'StudentDemo123!'
$env:RAG_INTERNAL_SERVICE_TOKEN = 'local-rag-internal-token-change-me'
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

`local` profile 仅在账号不存在时创建本地教师和学生账号，默认用户名分别为 `teacher`、`student`。密码必须来自环境变量；以上仅为本机示例，不可复用于部署环境。可通过 `LOCAL_TEACHER_USERNAME`、`LOCAL_STUDENT_USERNAME` 等变量调整账号和显示名称。

不使用 `local` profile 启动时不会自动创建账号，但仍需配置至少 32 字节的 `JWT_SECRET`；同时 `RAG_INTERNAL_SERVICE_TOKEN` 必须是自定义值，使用公开默认值会在启动时直接失败。本机开发请显式带上 `local` profile（或设置 `SPRING_PROFILES_ACTIVE=local`）。JWT 默认有效期为 2 小时，可用 `JWT_EXPIRATION` 调整。资料默认保存到后端工作目录的 `storage/uploads`，可用 `DOCUMENT_STORAGE_ROOT` 指定其他位置；生产环境建议使用绝对路径并持久化该目录。

**RAG 服务（M3 建库 + M4 课程问答）：**

```powershell
cd rag-service
$env:RAG_INTERNAL_SERVICE_TOKEN = 'local-rag-internal-token-change-me'
python -m app.migrations
python -m uvicorn app.main:app --reload --host 127.0.0.1 --port 8000
```

默认 `RAG_EMBEDDING_PROVIDER=hashing`、`EMBEDDING_MODEL=hashing-local-v1`、`EMBEDDING_DIMENSION=64`，用于无外部依赖的功能联调，**不具备语义检索能力**。使用真实模型时在 `rag-service/.env` 或进程环境中设置 `RAG_EMBEDDING_PROVIDER=openai`、`EMBEDDING_API_BASE`、`EMBEDDING_API_KEY`、`EMBEDDING_MODEL` 和该模型真实的 `EMBEDDING_DIMENSION`。请求默认每 16 条分段一批，429、5xx 和网络超时采用有限次数及指数退避重试，可通过 `EMBEDDING_BATCH_SIZE`、`EMBEDDING_MAX_ATTEMPTS` 和 `EMBEDDING_RETRY_BACKOFF_SECONDS` 调整。后端 `EMBEDDING_MODEL` 必须与 RAG 完全一致；同课程禁止混用不同模型或维度，更换配置前需清理该课程旧资料索引并完整重建。密钥不得提交到 Git。

M4 问答还需要在 `rag-service/.env` 配置 `LLM_API_BASE`、`LLM_API_KEY` 和 `LLM_MODEL`。本机使用智谱 Z.AI 通用 OpenAI 兼容地址 `https://api.z.ai/api/paas/v4` 和 `glm-5.4`，密钥仅保存在被 Git 忽略的本地文件中。`LLM_TIMEOUT_SECONDS`、`LLM_MAX_ATTEMPTS`、`LLM_RETRY_BACKOFF_SECONDS` 控制调用上限和有限退避；`QA_TOP_K`、`QA_MIN_SIMILARITY`、`QA_MAX_CONTEXT_CHARS`、`QA_HISTORY_MESSAGES` 控制检索与上下文。没有 READY 资料或证据不足时直接统一拒答，不调用模型补写。

上传 `.doc` / `.ppt` 旧版 Office 资料需要 RAG 服务所在机器安装 LibreOffice：RAG 会以无界面模式把文件转换成 `.docx` / `.pptx` 后走同一套解析。默认从 `PATH` 查找 `soffice`，找不到时用 `OFFICE_CONVERTER_PATH` 指定可执行文件绝对路径，`OFFICE_CONVERSION_TIMEOUT_SECONDS`（默认 60 秒）控制单次转换上限。未安装 LibreOffice 时这两种格式会直接失败并提示教师另存为新版格式，其余格式不受影响。

本机已在被 Git 忽略的 `rag-service/.env` 配置阿里云百炼 OpenAI 兼容地址和 `qwen3.7-text-embedding`，实际验证维度为 256；`backend/.env` 保存一致的非敏感模型名。2026-12-09 已通过 17 条输入的真实跨批次调用，以及 PDF、DOCX、PPTX 建库、重建、删除和重启持久化冒烟。该模型不接受 64 维；其他机器应重新填写自己的密钥，不要复制本机密钥。

后端和 RAG 服务的内部凭证必须一致，且不得复用浏览器 JWT。默认内部凭证只适用于本机开发；共享或部署环境必须覆盖。后端和 RAG 在 non-local/test 环境检测到空凭证或公开默认凭证时会拒绝启动。

**前端：**

```powershell
cd frontend
pnpm dev
```

启动后访问：

| 服务 | 地址 |
| --- | --- |
| 前端 | http://localhost:5173 |
| 后端健康检查 | http://localhost:8080/api/health |
| RAG 服务健康检查 | http://127.0.0.1:8000/internal/health |
| RAG 接口文档 | http://127.0.0.1:8000/docs |

## 配置文件

- 根目录 `.env.example`：PostgreSQL、Docker Compose 及可复制的 Spring Boot 配置示例。
- `backend/.env.example`：后端模型配置示例；从 `backend` 目录启动时会自动读取同目录 `.env`。
- `frontend/.env.example`：前端 API 地址示例。
- `rag-service/.env.example`：RAG 数据库及模型配置示例。
- `docs/API_CONTRACT.md`：M1–M6 已实现的认证、课程、资料、建库、问答、引用、反馈、教师查询、请求追踪与限流契约。

需要覆盖默认值时设置对应环境变量；Docker Compose 可读取根目录 `.env`。从 `backend` 目录启动时 Spring Boot 会读取 `backend/.env`，进程环境变量仍可覆盖；前端变量在各自终端或进程环境中配置。真实模型密钥只能放在本地 `.env`，该文件已被 Git 忽略。

### 登录限流与反向代理

登录限流按对端地址计数（默认每分钟 10 次），不信任客户端提交的 `X-Forwarded-For`。因此在校园网 NAT 或 Nginx 之后，所有用户共用同一个桶，第 11 次登录会收到“请求过于频繁”。部署到反向代理后时二选一：

- 后端只允许代理访问，并设置 `SERVER_FORWARD_HEADERS_STRATEGY=native`，同时用 `server.tomcat.remoteip.internal-proxies` 把可信代理限制为代理所在网段，使 `getRemoteAddr()` 还原为真实客户端地址。
- 或调高 `RATE_LIMIT_LOGIN_MAX_REQUESTS`，并在部署说明中写明多人共用时的取值。

提问和反馈限流按登录用户计数，不受代理影响。

### 单实例部署约束

当前后端只能以**单实例**运行，不能水平扩展：

- 启动时会清除所有“提问中”标记并删除未回答的用户提问（`ConversationRecoveryService`）。另一个实例正在回答的提问会被误删。
- 登录、提问和反馈限流计数保存在进程内存（`RateLimiter`），多实例时各算各的，上限不再准确。
- 资料处理队列与恢复任务是进程内线程池，多实例会重复入队同一份资料。

要支持多实例，需要先给“提问中”标记加上归属与租约，并把限流窗口和任务队列迁到共享存储（数据库或 Redis）。演示与验收请只启动一个后端进程。

## 完整验证

```powershell
cd backend
mvn test

cd ../frontend
pnpm test
pnpm build

cd ../rag-service
python -m pytest
python -m ruff check app tests

cd ..
./scripts/dev-up.ps1
```

当前 M1–M6 已完成：真实认证、课程与资料管理、向量建库、READY 白名单检索、真实大模型生成、引用校验、拒答、会话与引用快照、学生反馈和教师反馈记录均已接通，并完成事务与恢复加固、频率与长度限制、索引一致性检查、Playwright 端到端测试和 24 题人工评测。M7 将准备演示数据、部署和验收材料。

### M2 真实联调冒烟

后端和 RAG 服务运行后，在项目根目录执行以下命令。脚本生成临时 PDF、DOCX、PPTX，验证上传、权限、重复文件、伪造文件、重建与删除，并保留一门联调课程：

```powershell
$env:M2_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:M2_STUDENT_PASSWORD = 'StudentDemo123!'
$env:M2_STATE_FILE = "$env:TEMP\course-rag-m2-state.json"
python scripts/m2_smoke_test.py
```

重启后端后执行第二阶段，确认数据持久化并清理该课程及三份资料：

```powershell
$env:M2_VERIFY_ONLY = '1'
python scripts/m2_smoke_test.py
```

`M2_STATE_FILE` 仅保存联调课程和资料 UUID，不保存 Token 或密码。若第一阶段失败，请保留该文件和联调数据用于排查；成功完成第二阶段后文件会自动删除。

### M3 真实向量建库联调

先执行 RAG 迁移并启动后端、RAG 服务，然后在项目根目录运行：

```powershell
$env:M3_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:M3_STATE_FILE = "$env:TEMP\course-rag-m3-state.json"
python scripts/m3_smoke_test.py
```

脚本动态生成真实 PDF、DOCX、PPTX，验证三类资料进入 READY、分段数大于零、模型与实际向量维度一致、页码/标题/段落/幻灯片来源位置、重复文件拦截、处理版本重建无重复，以及删除后 pgvector 最近邻检索不再返回该资料。数据库地址可通过 `M3_DATABASE_URL` 覆盖，模型和维度通过 `EMBEDDING_MODEL`、`EMBEDDING_DIMENSION` 与运行服务保持一致。

重启后端后执行第二阶段，确认业务状态和索引持久化，并清理联调课程、资料及向量：

```powershell
$env:M3_VERIFY_ONLY = '1'
python scripts/m3_smoke_test.py
```

`M3_STATE_FILE` 仅保存课程和资料 UUID，不保存 Token、密码或模型密钥。RAG 的 pytest 集成测试也会启动独立临时 pgvector 容器，验证真实迁移、幂等替换、冲突与事务回滚，结束后自动删除容器，不使用业务数据库。

### M4 真实可溯源问答联调

配置真实 Embedding、Z.AI `glm-5.4` 并启动后端和 RAG 后，在项目根目录运行：

```powershell
$env:M4_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:M4_STUDENT_PASSWORD = 'StudentDemo123!'
$env:M4_CLEANUP = '1'
python scripts/m4_smoke_test.py
```

脚本生成并上传真实 PDF，通过浏览器 API 验证正常引用回答、连续追问、资料外拒答、无 READY 资料的跨课程隔离、教师只读与学生提问权限、六条消息和 JSONB 引用快照恢复，以及资料删除后旧引用保留而新提问拒答。`M4_CLEANUP=1` 在成功或失败后清理本次生成的数据；排查故障时可设为 `0` 保留现场。模型名可通过 `M4_LLM_MODEL` 覆盖，脚本不会读取或打印 API Key。

### M5 真实反馈联调

沿用 M4 的真实模型配置并启动后端和 RAG 后运行：

```powershell
$env:M5_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:M5_STUDENT_PASSWORD = 'StudentDemo123!'
$env:M5_CLEANUP = '1'
python scripts/m5_smoke_test.py
```

脚本用真实 `glm-5.4` 回答验证 UP 创建、DOWN 更新、反馈随历史恢复、教师课程/评价筛选、教师无筛选查询、原始问题返回、空课程零结果、跨角色权限和用户消息拒绝。`M5_CLEANUP=1` 会清理本次课程、资料、会话和反馈；模型名可通过 `M5_LLM_MODEL` 覆盖，数据库地址可通过 `M5_DATABASE_URL` 覆盖。

后端测试包含独立 Docker PostgreSQL 迁移验证，会在随机端口启动临时容器并在结束后自动删除，因此执行 `mvn test` 前需要启动 Docker Desktop。

### M6 Playwright 端到端测试

端到端测试使用独立的 `course_rag_qa_e2e` 数据库、哈希向量和本地桩模型，不调用真实模型额度，也不会写入开发数据库。

前置条件：Docker PostgreSQL 已启动（`./scripts/dev-up.ps1`），`rag-service/.venv` 已创建，端口 18001、18099、18000、18080 和 15173 空闲。

```powershell
cd frontend
pnpm exec playwright install chromium   # 首次执行
pnpm e2e
```

Playwright 会依次启动数据库准备服务、桩模型、RAG 服务、后端和前端，再执行 `frontend/e2e/specs` 下的主流程与关键异常流程用例，结束后关闭全部进程。测试资料位于 `frontend/e2e/fixtures`，可用 `python frontend/e2e/fixtures/generate_fixtures.py`（在项目根目录、已激活 RAG 虚拟环境时）重新生成。涉及真实外部模型的问答质量由 `evaluation` 目录的人工评测集负责，不纳入普通自动化测试。

### M6 人工问答评测

`evaluation` 目录保存 24 题评测集、真实模型执行脚本和最近一次结果，执行方式与指标说明见 `evaluation/README.md`，指标结论记录在 `docs/DEVELOPMENT_PLAN.md` 的 M6 完成记录中。
