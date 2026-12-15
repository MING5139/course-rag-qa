# M1–M6 API 契约

> 对应技术方案：[TECHNICAL_DESIGN.md](./TECHNICAL_DESIGN.md)
>
> 当前已实现：M1 认证、M2 课程与资料、M3 真实解析与 pgvector 建库、M4 可溯源问答、M5 学生答案反馈和教师反馈记录，以及 M6 的事务拆分、启动恢复、请求追踪与结构化日志。

## 1. 通用约定

- 浏览器仅访问 Spring Boot，基础路径为 `/api`；FastAPI 仅接受来自业务后端的内部调用。
- JSON 使用 UTF-8，字段名使用 `camelCase`，时间使用带时区的 ISO 8601 字符串，资源 ID 使用 UUID。
- 登录后通过 `Authorization: Bearer <token>` 认证；浏览器不保存或发送大模型密钥、RAG 内部凭证。
- 创建成功返回 `201`，一般读取和更新成功返回 `200`，删除成功返回 `204`。
- 列表默认按最近更新时间倒序；分页参数从 `page=0` 开始，`size` 默认 20，最大 100。

### 1.1 统一错误结构

```json
{
  "timestamp": "2026-11-26T08:30:00Z",
  "status": 422,
  "code": "VALIDATION_ERROR",
  "message": "请求参数未通过校验",
  "path": "/api/auth/login",
  "fieldErrors": {
    "username": "用户名不能为空"
  }
}
```

`fieldErrors` 仅在校验失败时返回。生产环境不在错误响应中返回堆栈、SQL、密码、JWT 或模型密钥。

| HTTP 状态 | 使用边界 | 代表错误码 |
| --- | --- | --- |
| 400 | JSON 格式错误、缺少必要请求部件或参数格式无法解析 | `MALFORMED_REQUEST` |
| 401 | 未登录、凭证错误、Token 无效或过期 | `AUTHENTICATION_REQUIRED`、`INVALID_CREDENTIALS`、`INVALID_TOKEN`、`TOKEN_EXPIRED` |
| 403 | 身份有效但角色不允许、账号禁用或资源不属于当前用户 | `FORBIDDEN`、`ACCOUNT_DISABLED`、`RESOURCE_ACCESS_DENIED` |
| 404 | 目标资源不存在；可通过资源枚举场景按权限策略改用 403 | `RESOURCE_NOT_FOUND` |
| 405 | 请求方法不被目标接口支持 | `METHOD_NOT_ALLOWED` |
| 409 | 唯一约束、当前状态与操作冲突、重复任务 | `RESOURCE_CONFLICT`、`INVALID_STATE_TRANSITION` |
| 413 | 上传超过配置大小，或 JSON 请求体超过上限 | `FILE_TOO_LARGE`、`PAYLOAD_TOO_LARGE` |
| 415 | 不支持的资料类型 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | 字段校验通过格式但不符合业务规则，或文档无有效文字 | `VALIDATION_ERROR`、`DOCUMENT_CONTENT_INVALID` |
| 429 | 登录、问答或反馈触发频率限制 | `RATE_LIMITED` |
| 503 | 资料处理队列已满，资料已保存但未入队 | `PROCESSING_QUEUE_FULL` |
| 500 | 未预期服务端错误，客户端可记录时间并联系维护者 | `INTERNAL_ERROR` |
| 502/504 | RAG、Embedding 或模型上游失败/超时 | `UPSTREAM_SERVICE_ERROR`、`UPSTREAM_TIMEOUT` |

### 1.2 分页结构

```json
{
  "items": [],
  "page": 0,
  "size": 20,
  "totalElements": 0,
  "totalPages": 0
}
```

## 2. 认证接口（M1 已实现）

### 2.1 登录

`POST /api/auth/login`，无需 Token。

请求：

```json
{
  "username": "teacher",
  "password": "由本地环境变量提供"
}
```

字段约束：用户名只能包含 1～50 个字母、数字、下划线、点或连字符（`^[\p{L}\p{N}_.\-]{1,50}$`，先去除首尾空白再校验）；密码按 UTF-8 字节计不超过 72 字节（BCrypt 只处理前 72 字节），原样参与校验。响应 `200`：

```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresIn": 7200,
  "user": {
    "id": "b42ee36f-0a46-4f96-a93e-77b8e209ce81",
    "username": "teacher",
    "displayName": "林老师",
    "role": "TEACHER"
  }
}
```

用户名不存在、密码错误均返回 `401 INVALID_CREDENTIALS`，响应文案相同，且两种情况都会执行一次密码哈希比对，避免通过响应时间枚举用户名。禁用账号返回 `403 ACCOUNT_DISABLED`。登录失败日志只记录已通过格式校验的用户名。

### 2.2 当前用户

`GET /api/auth/me`，需要有效 Token。响应 `200` 为用户对象，结构同 `login.user`。每次请求重新读取用户状态和角色，禁用或删除用户后旧 Token 不再可用。

无 Token 返回 `401 AUTHENTICATION_REQUIRED`，无法解析或签名不符返回 `401 INVALID_TOKEN`，过期返回 `401 TOKEN_EXPIRED`。

## 3. 浏览器业务接口（M1–M5 分阶段实现）

### 3.1 课程

| 方法与路径 | 权限 | 成功响应 | 说明 |
| --- | --- | --- | --- |
| `GET /courses?page=0&size=20` | 已登录 | 分页课程列表 | 教师查看本人课程，学生查看可访问课程 |
| `POST /courses` | TEACHER | 201 课程 | 名称 1～100 字符，简介最多 500 字符 |
| `PUT /courses/{courseId}` | 课程负责教师 | 200 课程 | 跨教师操作返回 403 |
| `DELETE /courses/{courseId}` | 课程负责教师 | 204 | 课程仍有资料时返回 409 `COURSE_NOT_EMPTY`；级联删除该课程下的会话、消息与反馈；删除前以 `FOR UPDATE NOWAIT` 锁定课程下全部会话，拿不到锁或仍有会话正在回答时返回 409 `COURSE_BUSY` |

课程对象：

```json
{
  "id": "4b37b9be-c8a5-47af-97eb-c042e8a7d622",
  "name": "操作系统",
  "description": "进程、线程、内存管理与文件系统",
  "teacherId": "b42ee36f-0a46-4f96-a93e-77b8e209ce81",
  "createdAt": "2026-11-26T08:30:00Z",
  "updatedAt": "2026-11-26T08:30:00Z"
}
```

### 3.2 资料

| 方法与路径 | 权限 | 成功响应 | 说明 |
| --- | --- | --- | --- |
| `GET /courses/{courseId}/documents` | 课程负责教师 | 200 资料数组 | 按上传时间倒序 |
| `POST /courses/{courseId}/documents` | 课程负责教师 | 202 资料 | `multipart/form-data`，文件字段名 `file` |
| `POST /documents/{documentId}/reparse` | 资料所属课程负责教师 | 202 资料 | 仅 `READY/FAILED` 可触发，状态冲突返回 409 |
| `DELETE /documents/{documentId}` | 资料所属课程负责教师 | 204 | 先删索引，再删业务记录和文件；失败不谎报成功 |

资料状态严格为 `PENDING`、`PARSING`、`READY`、`FAILED`。响应包含 `id/courseId/originalName/sizeBytes/status/failureReason/retryCount/createdAt/updatedAt`，不向浏览器暴露服务器存储路径。

### 3.3 会话、问答与反馈

| 方法与路径 | 权限 | 成功响应 | 说明 |
| --- | --- | --- | --- |
| `GET /conversations?courseId={uuid}` | 已登录 | 200 会话数组 | 学生仅本人会话；教师仅本人课程范围内 |
| `POST /conversations` | STUDENT | 201 会话 | 请求包含 `courseId` 和可选 `title` |
| `GET /conversations/{conversationId}/messages` | 会话所有者或授权教师 | 200 消息数组 | 按创建时间升序 |
| `DELETE /conversations/{conversationId}` | 会话所属学生或课程负责教师 | 204 | 级联删除该会话的消息与反馈；删除前以 `FOR UPDATE NOWAIT` 锁定会话行，拿不到锁或会话正在回答时返回 409 `CONVERSATION_BUSY`；会话不存在返回 404 `CONVERSATION_NOT_FOUND`，他人会话返回 403 `RESOURCE_ACCESS_DENIED` |
| `POST /conversations/{conversationId}/questions` | 会话所属学生 | 200 问答结果 | 请求 `content`，1～4000 字符；首版非流式 |
| `POST /messages/{messageId}/feedback` | 消息所属会话学生 | 200 反馈 | 请求 `rating/reason/comment`，同一消息再次提交为更新 |
| `GET /feedback?courseId={uuid}&rating=DOWN&page=0&size=20` | TEACHER | 200 分页反馈记录 | `courseId/rating` 可选，仅本人课程；按更新时间倒序 |

问答成功响应为 `{ "userMessage": {...}, "assistantMessage": {...} }`。消息包含 `id/conversationId/role/content/citations/model/refusal/createdAt/feedback`；新消息和未评价消息的 `feedback=null`，历史助手消息携带当前反馈。引用对象字段为 `number/chunkId/documentId/documentName/location/excerpt`，`number` 是系统预分配且与答案 `[n]` 对应的显式编号。`location` 使用页码、幻灯片号或标题/段落定位，原文和位置均来自数据库快照，不由模型生成。依据不足时助手消息 `refusal=true`、`citations=[]`，HTTP 仍为 200。

会话创建和提问仅允许学生；列表中学生仅见本人会话，教师仅见本人课程内会话；消息读取允许会话所属学生或课程负责教师。后端以最近 8 条既有消息作为追问上下文，每条历史按 Unicode 码点安全截断到最多 4000 字符。提问拆分为两个短事务：准备事务以 `FOR UPDATE NOWAIT` 锁定会话、校验归属、读取历史与 READY 资料、写入用户消息并标记会话“提问中”；RAG 调用在事务之外执行，不占用数据库连接；完成事务写入助手消息并清除标记。消息按会话内递增的 `sequenceNo` 排序，并由 `(conversation_id, sequence_no)` 唯一约束保证顺序。锁被占用或会话仍有未超时的提问标记时立即返回 `409 QUESTION_IN_PROGRESS`；标记默认 5 分钟未清除后允许新提问接管。完成和放弃只清除本次写入的标记（按标记时间戳比对），标记已被新提问接管时不再清除，避免旧提问清掉新提问的标记。RAG 异常时删除本次用户消息、清除标记并回退本次写入的会话标题与最近提问时间；超时返回 504，其余上游问答错误返回 502；清理本身失败不会掩盖原始错误。删除会话使用同一条 `FOR UPDATE NOWAIT` 锁，锁被提问准备占用或会话仍有未超时的提问标记时立即返回 `409 CONVERSATION_BUSY`，不与提问准备交错。

反馈请求 `rating` 为 `UP/DOWN`。无用评价的 `reason` 必填，取值为 `INACCURATE`、`NOT_ANSWERED`、`CITATION_MISMATCH` 或 `OTHER`；有用评价的 `reason` 必须为 `null`。`comment` 可空、最多 1000 字符，保存前去除首尾空白。响应为 `messageId/rating/reason/comment/createdAt/updatedAt`。同一消息仅保留一条反馈，重复提交更新原记录。只能评价本人会话中的助手消息，用户消息返回 `422 FEEDBACK_NOT_ALLOWED`，非法评价组合返回 `422 INVALID_FEEDBACK`。

教师反馈记录字段为 `id/messageId/conversationId/conversationTitle/question/answer/courseId/courseName/studentName/rating/reason/comment/createdAt/updatedAt`。`question` 是该助手消息之前最近的一条用户消息原文，批量查询取得，不以会话标题冒充问题；确实找不到前置用户消息时 `question` 为 `null`。指定课程时先校验课程归属，不指定课程时 SQL 仍限定当前教师；学生调用返回 403。分页 `size` 为 1～100，`page >= 0`，越界返回 `400 MALFORMED_REQUEST`。

## 4. Spring Boot 与 RAG 内部接口（M3 建库、M4 问答均已实现）

内部接口使用 `X-Internal-Service-Token: <独立凭证>`，不接收或依赖用户 JWT。业务后端设置连接/读取超时，只对可安全重试的幂等操作执行有限重试。

### 4.1 建库

`POST /internal/documents/{documentId}/index`

```json
{
  "courseId": "4b37b9be-c8a5-47af-97eb-c042e8a7d622",
  "documentId": "4563b2f8-3685-4f0c-939d-ffefeaef8aa5",
  "storagePath": "受控内部路径",
  "originalName": "第二章_进程与线程.pptx",
  "contentHash": "64 位小写 SHA-256",
  "embeddingModel": "由服务端配置核对的模型标识",
  "processingVersion": 0
}
```

成功返回 `200`：

```json
{
  "documentId": "4563b2f8-3685-4f0c-939d-ffefeaef8aa5",
  "status": "READY",
  "chunkCount": 12,
  "embeddingModel": "hashing-local-v1",
  "vectorDimension": 64
}
```

同一 `documentId + processingVersion + contentHash + embeddingModel + vectorDimension` 重试复用已有结果；重新解析由后端增加 `processingVersion`，在单事务内替换旧分段。同课程其他资料存在不同模型或维度时返回 422，不混合写入。无有效文字返回 `422 DOCUMENT_CONTENT_INVALID`。存储路径只通过受控内部通道传递，绝不出现在浏览器响应或日志错误正文中。

内部错误响应包含 `code/message/stage/retryable`。主要错误码为 `DOCUMENT_CONTENT_INVALID`、`EMBEDDING_MODEL_CONFLICT`、`EMBEDDING_CONFIGURATION_ERROR`、`EMBEDDING_UPSTREAM_ERROR`、`INDEX_STORAGE_ERROR`、`STORAGE_PATH_INVALID`、`STORAGE_FILE_UNREADABLE`、`INDEX_REQUEST_INVALID`；上游密钥、堆栈和原始异常正文不进入该结构。`retryable` 由 RAG 服务显式给出，后端据此决定是否重试：上游返回 429 等不可重试的失败时 `retryable=false`，即使状态码是 5xx 也不再重试。

### 4.2 删除索引

`DELETE /internal/documents/{documentId}/index`。无论索引是否存在，完成清理后均返回 `204`，保证重试幂等。

### 4.3 课程问答

`POST /internal/qa`

```json
{
  "courseId": "4b37b9be-c8a5-47af-97eb-c042e8a7d622",
  "question": "进程和线程有什么区别？",
  "history": [
    {"role": "USER", "content": "之前的问题"},
    {"role": "ASSISTANT", "content": "之前的答案"}
  ],
  "readyDocumentIds": [
    "4563b2f8-3685-4f0c-939d-ffefeaef8aa5"
  ]
}
```

响应：

```json
{
  "answer": "进程是资源分配的基本单位……[1]",
  "refusal": false,
  "model": "configured-model",
  "citations": [
    {
      "number": 1,
      "chunkId": "32ab3f9f-c154-4927-bf2a-62ca42ce58cf",
      "documentId": "4563b2f8-3685-4f0c-939d-ffefeaef8aa5",
      "documentName": "第二章_进程与线程.pptx",
      "location": "幻灯片 18",
      "excerpt": "检索到的真实原文"
    }
  ]
}
```

RAG 服务必须在 SQL 检索时同时限定 `courseId`、Embedding 模型、维度和 `readyDocumentIds` 白名单；空白名单直接统一拒答，不调用 Embedding 或大模型。有历史时先改写成独立检索问题，改写失败时回退为原始问题继续检索。检索使用 Top K、相似度阈值、正文去重和上下文长度限制，证据不足时 `refusal=true`、`citations=[]`、`model=null`（拒答不调用模型，因此没有模型名）。答案只可使用系统预分配编号；编号缺失、越界或纠正后仍不合法时降级拒答。引用原文、资料名与位置来自数据库，Spring 再次检查引用课程白名单后才保存。

## 5. 安全与联调检查

- 登录和 `/auth/me` 的响应不返回密码哈希；日志不得记录登录密码和 Bearer Token。
- 学生调用教师接口、跨教师课程操作、跨用户会话和反馈访问必须返回 403。
- JWT 仅用于浏览器到业务后端；内部服务凭证独立配置，二者不可混用。
- 后续开发若变更字段、状态或错误码，应先更新本契约并同步测试，再进行三端联调。

## 6. M2 已实现课程与资料接口

### 6.1 课程接口

| 方法与路径 | 角色 | 成功状态 | 行为 |
|---|---|---:|---|
| `GET /api/courses?page=0&size=20` | 教师、学生 | 200 | 教师只列自己的课程；学生列出全部课程；按 `updatedAt` 倒序分页 |
| `POST /api/courses` | 教师 | 201 | 创建当前教师课程 |
| `PUT /api/courses/{courseId}` | 课程负责教师 | 200 | 更新名称和简介 |
| `DELETE /api/courses/{courseId}` | 课程负责教师 | 204 | 课程仍有关联资料时返回 409；无资料时级联删除该课程下的会话、消息与反馈 |

分页范围为 `page >= 0`、`1 <= size <= 100`。创建和更新请求：

```json
{
  "name": "操作系统",
  "description": "进程、线程、内存与文件系统"
}
```

`name` 去除首尾空白后为 1～100 字符，`description` 最多 500 字符。同一教师下课程名称忽略大小写唯一，冲突返回 `409 COURSE_NAME_CONFLICT`；课程仍有关联资料时返回 `409 COURSE_NOT_EMPTY`；课程下仍有会话处于“提问中”时返回 `409 COURSE_BUSY`；删除前先以 `FOR UPDATE NOWAIT` 锁定课程下全部会话，锁被提问准备占用时同样返回 `409 COURSE_BUSY` 而不等待。删除课程会级联删除该课程下的会话、消息和反馈。

分页响应为 `{ "items": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }`。课程项在原有字段上增加 `documentCount` 和 `readyDocumentCount`，用于列表展示，不作为权限依据。

### 6.2 资料接口

| 方法与路径 | 角色 | 成功状态 | 行为 |
|---|---|---:|---|
| `GET /api/courses/{courseId}/documents` | 课程负责教师 | 200 | 按上传时间倒序列出资料 |
| `POST /api/courses/{courseId}/documents` | 课程负责教师 | 202 | 接收一个 `multipart/form-data` 的 `file` 字段，创建 PENDING 记录并提交异步任务；处理队列已满时资料保存为 FAILED 并返回 503 `PROCESSING_QUEUE_FULL`，稍后可重新解析 |
| `POST /api/documents/{documentId}/reparse` | 课程负责教师 | 202 | 仅 READY/FAILED 可重建；版本号与重试次数加一，状态变为 PENDING |
| `DELETE /api/documents/{documentId}` | 课程负责教师 | 204 | 仅 READY/FAILED 可删除；按索引、原始文件、业务记录顺序执行 |

资料响应字段：

```json
{
  "id": "4563b2f8-3685-4f0c-939d-ffefeaef8aa5",
  "courseId": "36c300a2-95f5-43ab-a40b-c6ae4974f0ec",
  "originalName": "第二章_进程与线程.pptx",
  "sizeBytes": 2456789,
  "status": "PENDING",
  "failureReason": null,
  "retryCount": 0,
  "chunkCount": null,
  "createdAt": "2026-12-07T08:00:00Z",
  "updatedAt": "2026-12-07T08:00:00Z"
}
```

`storagePath`、内容哈希、内部凭证和上游异常堆栈不会返回浏览器。M3 真实建库成功时 `chunkCount > 0`、`vectorDimension > 0`；历史 M2 契约假实现的零值结果不再被后端接受。

### 6.3 文件与状态约束

- 单文件必须非空且不超过 50 MB，每门课程最多 50 份；仅接受 PDF、DOC、DOCX、PPT、PPTX。
- 服务端同时检查扩展名、声明 MIME、文件特征；DOCX/PPTX 还检查 ZIP 中的必需内部条目，并按条目解压累计体积，超过 `app.documents.max-uncompressed-bytes`（默认 200 MB）即拒绝，防止压缩炸弹。
- DOC/PPT 是二进制复合文档，只校验 OLE 文件特征（`D0 CF 11 E0 A1 B1 1A E1`）；声明 MIME 允许 `application/octet-stream`，因为未注册旧版 Office 类型的机器会这样上报。RAG 服务用 LibreOffice 无界面模式转换为 DOCX/PPTX 后走同一套解析，转换在独立临时目录和独立用户配置下执行，受 `OFFICE_CONVERSION_TIMEOUT_SECONDS`（默认 60 秒）限制；未安装或无法启动 LibreOffice 返回 422 `LEGACY_CONVERTER_UNAVAILABLE`，转换失败或超时返回 422 `LEGACY_CONVERSION_FAILED`，后端会提示教师另存为新版格式。
- 存储路径由服务端使用课程 UUID 和资料 UUID 生成，忽略客户端路径；内容哈希用于同课程重复文件检测。
- 重复内容返回 `409 DUPLICATE_DOCUMENT`，数量超限返回 `409 DOCUMENT_LIMIT_REACHED`。
- 状态固定为 `PENDING → PARSING → READY/FAILED`；READY/FAILED 可重新进入 PENDING。非法操作返回 `409 INVALID_STATE_TRANSITION`。
- 所有异步更新同时匹配资料 ID、处理版本和当前状态，旧任务或重复任务不得覆盖新版本结果。
- 启动时扫描全部 `PENDING/PARSING` 资料：重试次数未达上限时提升处理版本并重新入队，达到上限时标记为 `FAILED` 并给出可读原因，避免无限重试；运行期间每 10 分钟扫描超过 15 分钟未更新的同类资料。恢复扫描逐条处理，单份资料入队失败只记录告警，不影响其余资料。资料恢复、限流窗口清理和索引对账共用 `spring.task.scheduling.pool.size`（默认 3）的调度线程池，避免耗时的对账阻塞其他定时任务。启动时同时清除中断的提问标记，并删除没有对应回答的用户消息。
- 建库调用对连接/读取超时和 5xx 做有限重试；最终失败保存可读的 `failureReason`。删除索引失败时保留资料并返回 502/504，文件删除失败时保留 FAILED 记录供重试。
- 每 30 分钟（启动 2 分钟后首次执行，间隔由 `app.documents.consistency-check-interval-ms` 配置）比对业务资料与 RAG 索引状态：业务记录已不存在或资料为 `FAILED` 的残留索引会自动删除，删除失败保留并在下次检查重试；清理前会重新读取资料状态，资料已被重新处理时跳过，避免误删新索引；`READY` 资料缺少索引或分段数不一致时只记录告警，由教师重新解析修复；`PENDING/PARSING` 资料不参与清理，避免影响进行中的建库。索引状态列表被 RAG 截断（`truncated=true`）时整轮检查跳过，不基于不完整数据做任何删除，并在告警中带上当前返回的条目数，便于判断是否需要调大 `INDEX_STATE_MAX_DOCUMENTS`。

### 6.4 M3 真实解析与向量索引

- `POST /internal/documents/{documentId}/index`：校验内部凭证和请求后，真实解析 PDF/DOC/DOCX/PPT/PPTX（DOC/PPT 先经 LibreOffice 转换），清洗与分段，调用所配置的 Embedding 提供方，并在 pgvector 中幂等替换该资料索引。
- 建库请求的 `storagePath` 必须是绝对路径且文件可读；路径不在 `RAG_STORAGE_ROOT` 内返回 422 `STORAGE_PATH_INVALID`，文件不存在或不可读返回 422 `STORAGE_FILE_UNREADABLE`，请求字段不合法返回 422 `INDEX_REQUEST_INVALID`。后端按错误码给出对应的可读失败原因，不暴露路径。
- `DELETE /internal/documents/{documentId}/index`：在同一事务中删除知识分段和索引状态，无论原先是否存在均返回 204。
- 两个端点要求 `X-Internal-Service-Token`；错误凭证返回 401。后端默认读取超时为 120 秒，对连接/读取超时与 5xx 做有限重试，非重试型 422 直接映射为安全失败原因。
- `GET /internal/documents/index-state`：返回当前全部索引状态（`documentId/courseId/processingVersion/embeddingModel/vectorDimension/chunkCount/storedChunkCount`）与 `truncated` 标记，供后端做一致性检查；同样要求内部凭证。
- 来源位置 JSON 字段为 `sourceType/pageNumber/slideNumber/heading/headingLevel/paragraphStart/paragraphEnd`，按格式保留适用字段，不为 DOCX 伪造页码。
- RAG 迁移通过 `pg_advisory_lock` 串行化，多个进程同时启动不会重复或冲突地应用迁移；已应用迁移的校验和不一致时直接失败。
- 默认 `hashing-local-v1` 是确定性功能测试提供方，不具备语义能力；真实语义建库需配置 OpenAI 兼容 Embedding API，并保证后端与 RAG 的模型标识一致。

### 6.5 M2/M3 错误码补充

| 状态 | 错误码示例 |
|---:|---|
| 400 | `MALFORMED_REQUEST` |
| 409 | `COURSE_NAME_CONFLICT`、`COURSE_NOT_EMPTY`、`COURSE_BUSY`、`CONVERSATION_BUSY`、`DUPLICATE_DOCUMENT`、`DOCUMENT_LIMIT_REACHED`、`INVALID_STATE_TRANSITION`、`QUESTION_IN_PROGRESS` |
| 413 | `FILE_TOO_LARGE` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `DOCUMENT_CONTENT_INVALID`、`EMBEDDING_MODEL_CONFLICT`、`EMBEDDING_CONFIGURATION_ERROR`、`LEGACY_CONVERTER_UNAVAILABLE`、`LEGACY_CONVERSION_FAILED` |
| 500 | `FILE_STORAGE_ERROR`、`FILE_DELETE_FAILED` |
| 502 | `UPSTREAM_SERVICE_ERROR` |
| 503 | `PROCESSING_QUEUE_FULL` |
| 504 | `UPSTREAM_TIMEOUT` |

## 7. M4 已实现问答细则

- 学生首次提问时可由前端自动创建会话；正常响应中的 `userMessage` 和 `assistantMessage` 按顺序追加到当前消息列表。
- 统一拒答文案为“未在当前课程资料中找到足够依据，请调整问题或联系教师补充资料。”；拒答不携带引用。
- 引用编号必须使用响应中的显式 `number`，不能在过滤引用后按数组下标重新编号。
- 历史消息中的引用是 JSONB 快照。资料删除后旧消息仍可查看原引用，但新问答的 READY 白名单不再包含该资料。
- 内部 LLM 错误码为 `LLM_CONFIGURATION_ERROR`、`LLM_UPSTREAM_ERROR`；密钥、请求正文和上游堆栈不返回浏览器。Spring 对外统一映射为安全的 502/504 响应。
- 问答为有限上下文同步调用，不使用 SSE；浏览器提问请求取消默认 10 秒超时，由服务端超时和有限重试控制上限。

## 8. M6 请求追踪与结构化日志

- 后端 `RequestIdFilter` 为每个请求生成或复用 `X-Request-Id`（仅接受 `[A-Za-z0-9_-]{1,64}`，其余一律重新生成），写入 MDC `requestId` 并回写响应头；日志级别行统一追加 `[requestId=...]`。
- 后端调用 RAG 内部接口时透传当前 `X-Request-Id`；RAG 服务用同名中间件接收或生成请求号，注入 `request_id` 上下文变量并回写响应头，日志行包含 `[request_id=...]`，便于两端串联同一次调用。
- 建库、删除索引、问答、登录和资料删除记录 `key=value` 结构化日志，至少包含 `courseId/documentId/conversationId/processingVersion/chunkCount/refusal/citationCount/durationMs` 中适用的字段。
- 日志只记录标识与计数，不记录登录密码、Bearer Token、JWT、内部服务凭证、模型密钥、完整敏感配置、提问正文和文档正文；上游异常只记录可读原因与堆栈，响应中仅返回安全文案。

## 9. M6 频率限制、长度限制与配置检查

- 登录按客户端地址限流（使用 `getRemoteAddr()`，不信任 `X-Forwarded-For`），默认每分钟 10 次；提问按学生用户默认每分钟 20 次；反馈按学生用户默认每分钟 30 次。超限直接返回 429 `RATE_LIMITED`，不调用下游服务。
- 登录限流按对端地址计数，因此 NAT 或反向代理后的所有用户共用同一个桶：校园网出口或 Nginx 后的第 11 次登录会收到 429。部署在反向代理后时必须二选一：后端只允许代理访问并启用 `server.forward-headers-strategy=native`，同时用 `server.tomcat.remoteip.internal-proxies` 把可信代理限制为代理所在网段；或调高 `RATE_LIMIT_LOGIN_MAX_REQUESTS` 并在部署说明中写明。直接信任客户端提交的 `X-Forwarded-For` 会让限流可被伪造绕过，因此不在代码中实现。
- 上限与窗口由 `app.rate-limit.*`（环境变量 `RATE_LIMIT_*`）配置，上限设为 0 表示关闭对应限流。计数保存在单实例内存中并按窗口过期清理；跟踪键数达到 `app.rate-limit.max-tracked-keys` 时先清理过期窗口，仍满则淘汰最早过期的键并记录告警，保证内存有界；多实例部署需改为共享存储。
- 角色校验先于限流：教师调用提问或反馈接口仍返回 403，不消耗限流配额。
- JSON 请求体超过 `app.request-limits.max-json-body-bytes`（默认 256 KB）时返回 413 `PAYLOAD_TOO_LARGE`；声明的 `Content-Length` 超限直接拒绝，未声明长度（分块传输）的请求由有上限的输入流在读取超限时中断，`getInputStream()` 与 `getReader()` 都基于该受限流，同样返回 413，且发生在认证与限流之前；文件上传仍由 multipart 大小限制返回 413 `FILE_TOO_LARGE`。
- 字段长度限制：登录用户名 ≤ 50（仅限字母、数字、下划线、点、连字符）、密码 ≤ 72 字节（UTF-8）；提问内容 ≤ 4000；反馈补充说明 ≤ 1000；会话标题 ≤ 200。
- 存储路径：后端按课程 UUID 与资料 UUID 生成相对路径，并在解析时做越界校验；RAG 端只接受绝对路径，配置 `RAG_STORAGE_ROOT` 后路径必须位于该目录内。
- 凭证与密钥：`JWT_SECRET` 至少 32 字节；只有显式激活 `local` 或 `test` profile 时才允许使用默认内部凭证，其他情况（包括未激活任何 profile）必须设置非默认的 `RAG_INTERNAL_SERVICE_TOKEN`，否则拒绝启动；模型密钥只存在于本地 `.env`，不提交仓库、不写入日志、不返回浏览器。
