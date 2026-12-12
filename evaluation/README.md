# M6 人工评测集

本目录保存 M6 的人工评测集与执行结果，用于验证真实模型下的问答正确性、拒答、引用有效性、耗时和失败原因。

## 组成

- `generate_documents.py`：生成两个课程（操作系统、数据结构）共 6 份资料，覆盖 PDF、DOCX、PPTX 三类文档。
- `documents/`：生成的评测资料，属于可重复生成的派生产物。
- `questions.json`：24 题评测集。
  - `DIRECT` D01–D12：12 题可直接回答。
  - `FOLLOW_UP` F01–F04：4 题连续追问，`followUpOf` 指向被追问的问题，沿用同一会话。
  - `INSUFFICIENT` I01–I04：4 题资料不足，期望拒答。
  - `CITATION_BOUNDARY` C01–C04：4 题引用边界或易混淆问题。
  - 每题记录 `expectedOutcome` 和 `expectedEvidence`（期望资料与关键短语）。
- `run_evaluation.py`：对真实后端、RAG 服务和真实模型执行评测并保存结果。
- `results/`：每次执行的结果文件 `evaluation-<UTC 时间>.json`。

## 执行前提

- PostgreSQL 与 pgvector 已启动。
- RAG 服务以真实嵌入模型和真实对话模型配置启动（`rag-service/.env`）。
- 后端以 `local` 配置启动，且内部服务令牌与 RAG 服务一致。
- 后端与 RAG 服务连接的是**评测专用数据库**，不是开发库（见下文“独立数据库”）。脚本默认直接连接 `course_rag_qa_eval_e2e` 清理会话；后端连接的库与 `EVAL_DATABASE_URL` 不一致时清理会失败并打印原因。

## 执行

```powershell
$env:EVAL_TEACHER_USERNAME = "eval-teacher"
$env:EVAL_TEACHER_PASSWORD = "<教师密码>"
$env:EVAL_STUDENT_USERNAME = "eval-student"
$env:EVAL_STUDENT_PASSWORD = "<学生密码>"
python evaluation\run_evaluation.py run
```

可选环境变量：`EVAL_BASE_URL`（默认 `http://127.0.0.1:8080/api`）、`EVAL_RAG_URL`（默认 `http://127.0.0.1:8000`）、`EVAL_DATABASE_URL`（默认 `course_rag_qa_eval_e2e` 评测库）、`EVAL_CLEANUP`（默认 `1`，结束后删除评测资料、会话和课程；资料准备阶段失败时同样会清理已创建的课程）。

脚本不会读取或打印模型密钥，也不会把密钥写入结果文件。

## 独立数据库

评测默认使用独立数据库，先创建它（库名必须以 `_e2e` 结尾，脚本据此拒绝误删其他库）：

```powershell
$env:E2E_DB_NAME = "course_rag_qa_eval_e2e"
python scripts\e2e_database.py prepare
```

随后让 RAG 服务和后端都连接该数据库，再执行评测。若确实要在开发库上执行，必须显式设置 `EVAL_DATABASE_URL` 指向开发库，并自行承担数据被清理的风险。

## 人工抽查

题目、提示词和人工结论都出自同一实现方，汇总里的正确率偏乐观。演示前必须：

1. 逐题打开结果文件，核对 `answer`、`citations` 与原资料，填写 `manual` 字段后再汇总。
2. 用真实学生可能提出的、资料只覆盖了一部分的问题再跑一轮，确认拒答与引用边界符合预期。

最近一次执行结果保存在 `results/evaluation-20261212T065903Z.json`，指标结论记录在 `docs/DEVELOPMENT_PLAN.md` 的 M6 完成记录中。

## 人工结论

执行完成后，逐题在结果文件的 `manual` 字段填写人工结论：

```json
"manual": { "verdict": "PASS", "note": "依据与期望一致" }
```

`verdict` 取 `PASS` 或 `FAIL`。填写后重新汇总：

```powershell
python evaluation\run_evaluation.py summarize evaluation\results\<文件名>.json
```

汇总指标包括：题量与分类数量、资料不足拒答率、引用有效性（引用属于当前课程且摘录能在原资料中找到）、直接回答人工正确率、耗时分位数和失败数量。
