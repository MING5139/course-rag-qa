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

## 执行

```powershell
$env:EVAL_TEACHER_USERNAME = "eval-teacher"
$env:EVAL_TEACHER_PASSWORD = "<教师密码>"
$env:EVAL_STUDENT_USERNAME = "eval-student"
$env:EVAL_STUDENT_PASSWORD = "<学生密码>"
rag-service\.venv\Scripts\python.exe evaluation\run_evaluation.py run
```

可选环境变量：`EVAL_BASE_URL`（默认 `http://127.0.0.1:8080/api`）、`EVAL_RAG_URL`（默认 `http://127.0.0.1:8000`）、`EVAL_DATABASE_URL`（默认本地开发库）、`EVAL_CLEANUP`（默认 `1`，结束后删除评测资料、会话和课程）。

脚本不会读取或打印模型密钥，也不会把密钥写入结果文件。

## 独立数据库

为避免污染开发库，可以用独立数据库执行评测：

```powershell
$env:E2E_DB_NAME = "course_rag_qa_eval"
rag-service\.venv\Scripts\python.exe scripts\e2e_database.py prepare
```

随后让 RAG 服务和后端都连接该数据库，并在执行时设置 `EVAL_DATABASE_URL`。

最近一次执行结果保存在 `results/evaluation-20261212T065903Z.json`，指标结论记录在 `docs/DEVELOPMENT_PLAN.md` 的 M6 完成记录中。

## 人工结论

执行完成后，逐题在结果文件的 `manual` 字段填写人工结论：

```json
"manual": { "verdict": "PASS", "note": "依据与期望一致" }
```

`verdict` 取 `PASS` 或 `FAIL`。填写后重新汇总：

```powershell
rag-service\.venv\Scripts\python.exe evaluation\run_evaluation.py summarize evaluation\results\<文件名>.json
```

汇总指标包括：题量与分类数量、资料不足拒答率、引用有效性（引用属于当前课程且摘录能在原资料中找到）、直接回答人工正确率、耗时分位数和失败数量。
