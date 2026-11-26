# 基于 RAG 的课程知识点智能答疑 Web 系统

本仓库采用 Vue 3、Spring Boot 和 Python FastAPI 三个应用，并使用 PostgreSQL 16 + pgvector 保存业务数据与向量索引。

## 本机已验证工具链

| 工具 | 当前版本 | 说明 |
| --- | --- | --- |
| JDK | 21.0.4 LTS | 使用现有 Oracle JDK，无需降级到 Java 17 |
| Maven | 3.9.14 | 使用现有安装 |
| Node.js | 24.20.0 | 使用现有安装 |
| pnpm | 11.5.0 | 前端包管理器 |
| Python | 3.12.2 | 使用 `D:\dev\Python\Python3.12.2\python.exe` 创建虚拟环境 |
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
D:\dev\Python\Python3.12.2\python.exe -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
.\.venv\Scripts\python.exe -m pytest
```

### 4. 安装前端依赖并测试

```powershell
cd frontend
pnpm install
pnpm test
pnpm build
```

## 启动开发服务

分别打开三个终端。

**业务后端（M1 本地认证）：**

```powershell
cd backend
$env:JWT_SECRET = 'local-development-only-change-this-32-byte-secret'
$env:LOCAL_TEACHER_PASSWORD = 'TeacherDemo123!'
$env:LOCAL_STUDENT_PASSWORD = 'StudentDemo123!'
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

`local` profile 仅在账号不存在时创建本地教师和学生账号，默认用户名分别为 `teacher`、`student`。密码必须来自环境变量；以上仅为本机示例，不可复用于部署环境。可通过 `LOCAL_TEACHER_USERNAME`、`LOCAL_STUDENT_USERNAME` 等变量调整账号和显示名称。

不使用 `local` profile 启动时不会自动创建账号，但仍需配置至少 32 字节的 `JWT_SECRET`。JWT 默认有效期为 2 小时，可用 `JWT_EXPIRATION` 调整。

**RAG 服务：**

```powershell
cd rag-service
.\.venv\Scripts\python.exe -m uvicorn app.main:app --reload --host 127.0.0.1 --port 8000
```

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

- 根目录 `.env.example`：PostgreSQL、Spring Boot、JWT 和本地初始化账号配置示例。
- `frontend/.env.example`：前端 API 地址示例。
- `rag-service/.env.example`：RAG 数据库及模型配置示例。
- `docs/API_CONTRACT.md`：M1 统一错误、分页、认证及后续浏览器/内部接口契约。

需要覆盖默认值时设置对应环境变量；Docker Compose 可读取根目录 `.env`，Spring Boot 和前端运行所需变量应在各自终端或进程环境中配置。真实模型密钥只能放在本地 `.env`，该文件已被 Git 忽略。

## 完整验证

```powershell
cd backend
mvn test

cd ../frontend
pnpm test
pnpm build

cd ../rag-service
.\.venv\Scripts\python.exe -m pytest
.\.venv\Scripts\python.exe -m ruff check app tests

cd ..
./scripts/dev-up.ps1
```

当前 M1 已完成：业务数据库迁移、统一 API 错误契约、教师/学生真实登录、BCrypt 密码校验、JWT 签发与验证、角色导航、路由守卫以及课程/会话归属校验基础均已实现。前端可通过 `/auth/me` 在刷新后恢复身份；M2 课程管理、资料上传与建库功能后续实现。

后端测试包含独立 Docker PostgreSQL 迁移验证，会在随机端口启动临时容器并在结束后自动删除，因此执行 `mvn test` 前需要启动 Docker Desktop。
