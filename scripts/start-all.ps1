<#
.SYNOPSIS
    Windows 一键启动 course-rag-qa 本地开发环境。

.DESCRIPTION
    按以下顺序启动全部服务，每个服务运行在独立的 PowerShell 窗口中：
      1. PostgreSQL + pgvector（Docker，复用 scripts/dev-up.ps1）
      2. RAG 服务（FastAPI，先执行 app.migrations 再启动 uvicorn，默认 127.0.0.1:8000）
      3. 业务后端（Spring Boot，mvn spring-boot:run，local profile，默认 8080）
      4. 前端（Vite dev server，默认 5173，/api 代理到 8080）

    首次运行会自动补齐 rag-service/.venv、frontend/node_modules 以及缺失的 .env 文件。
    端口已被占用的服务会被跳过并提示，不会重复启动。
    关闭对应窗口或在窗口内按 Ctrl+C 即可停止该服务。

    本脚本仅用于本机开发：为后端补齐的 JWT_SECRET、本地账号密码和内部令牌
    都是 README「启动开发服务」一节公开的本地默认值；已有的环境变量或 .env 配置优先。

.PARAMETER Skip
    跳过指定服务，可多选：postgres、rag、backend、frontend。

.PARAMETER NoBrowser
    全部就绪后不自动打开浏览器。

.PARAMETER Yes
    首次运行需要安装依赖时直接执行，不再逐项询问。

.PARAMETER HealthTimeoutSec
    等待单个服务就绪的秒数；0 表示使用默认值（后端 300 秒，其余 120 秒）。

.EXAMPLE
    .\scripts\start-all.ps1

.EXAMPLE
    .\scripts\start-all.ps1 -Skip frontend -NoBrowser
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'rag', 'backend', 'frontend')]
    [string[]]$Skip = @(),

    [switch]$NoBrowser,

    [switch]$Yes,

    [int]$HealthTimeoutSec = 0
)

$ErrorActionPreference = 'Stop'
$scriptDir = $PSScriptRoot
$root = Split-Path -Parent $scriptDir
# 重新拼接 PATH：刚安装的 Docker / JDK / Node 无需重开终端即可被识别（与 dev-up.ps1 相同处理）。
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' +
    [Environment]::GetEnvironmentVariable('Path', 'User') + ';' + $env:Path

$backendDir = Join-Path $root 'backend'
$ragDir = Join-Path $root 'rag-service'
$frontendDir = Join-Path $root 'frontend'
$venvPython = Join-Path $ragDir '.venv\Scripts\python.exe'
$backendPort = 8080
$ragPort = 8000
$frontendPort = 5173

# 与 README「启动开发服务」一致的本地开发默认值。
$localDefaults = [ordered]@{
    JWT_SECRET = 'local-development-only-change-this-32-byte-secret'
    LOCAL_TEACHER_PASSWORD = 'TeacherDemo123!'
    LOCAL_STUDENT_PASSWORD = 'StudentDemo123!'
    RAG_INTERNAL_SERVICE_TOKEN = 'local-rag-internal-token-change-me'
}

# ---------- 输出辅助 ----------
function Write-Step([string]$Message) {
    Write-Host ''
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Write-Ok([string]$Message) {
    Write-Host "[OK]   $Message" -ForegroundColor Green
}

function Write-Warn([string]$Message) {
    Write-Host "[WARN] $Message" -ForegroundColor Yellow
}

function Write-Fail([string]$Message) {
    Write-Host "[FAIL] $Message" -ForegroundColor Red
}

function Confirm-Install([string]$Message) {
    if ($Yes) { return $true }
    return (Read-Host "$Message (Y/N)") -match '^(y|Y)'
}

function Get-WaitTimeout([int]$DefaultSeconds) {
    if ($HealthTimeoutSec -gt 0) { return $HealthTimeoutSec }
    return $DefaultSeconds
}

# ---------- 配置解析 ----------
# 读取 KEY=VALUE 形式的 .env（忽略注释与空行），只用于判断某项是否已被显式配置。
function Get-DotEnv([string]$Path) {
    $map = @{}
    if (Test-Path -LiteralPath $Path) {
        foreach ($line in Get-Content -LiteralPath $Path) {
            if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
                $map[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'")
            }
        }
    }
    return $map
}

# 有效值优先级与 Spring / pydantic 一致：进程环境变量 > .env > 默认值。
function Get-EffectiveSetting([string]$Name, [hashtable]$DotEnv, [string]$Default) {
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if ($value) { return $value }
    if ($DotEnv.ContainsKey($Name) -and $DotEnv[$Name]) { return $DotEnv[$Name] }
    return $Default
}

function Resolve-RequiredTool([string]$Name, [string]$Label) {
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        $script:missingTools.Add("$Name（$Label）")
    }
}

# 优先 py 启动器指定的 3.12（pyproject 要求 >=3.12,<3.13），其次 PATH 中的 python。
function Resolve-Python {
    if (Get-Command py -ErrorAction SilentlyContinue) {
        $candidate = & py -3.12 -c 'import sys; print(sys.executable)'
        if ($LASTEXITCODE -eq 0 -and $candidate) {
            return [string]($candidate | Select-Object -Last 1)
        }
    }
    $python = Get-Command python -ErrorAction SilentlyContinue
    if ($python) {
        $probe = & $python.Source -c 'import sys; print(sys.executable)'
        if ($LASTEXITCODE -eq 0 -and $probe) {
            return [string]($probe | Select-Object -Last 1)
        }
    }
    return $null
}

function Test-PortInUse([int]$Port) {
    $connections = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if (-not $connections) { return $null }
    $ownerId = ($connections | Select-Object -First 1).OwningProcess
    $owner = Get-Process -Id $ownerId -ErrorAction SilentlyContinue
    if ($owner) { return $owner.ProcessName }
    return "PID $ownerId"
}

function Start-ServiceWindow([string]$Title, [string]$Directory, [string]$Command) {
    $escapedTitle = $Title.Replace("'", "''")
    $escapedDir = $Directory.Replace("'", "''")
    $inner = "Set-Location -LiteralPath '$escapedDir'; `$Host.UI.RawUI.WindowTitle = '$escapedTitle'; $Command"
    Start-Process -FilePath 'powershell.exe' -ArgumentList '-NoExit', '-Command', $inner | Out-Null
}

function Invoke-HealthProbe([string]$Url) {
    try {
        $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
        return ($response.StatusCode -ge 200 -and $response.StatusCode -lt 400)
    } catch {
        return $false
    }
}

function Wait-Endpoint([string]$Name, [string]$Url, [int]$TimeoutSeconds) {
    Write-Host -NoNewline "      等待 $Name 就绪 ..."
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if (Invoke-HealthProbe $Url) {
            Write-Host ' 就绪' -ForegroundColor Green
            return $true
        }
        Start-Sleep -Seconds 2
    }
    Write-Host " 超时（${TimeoutSeconds} 秒）" -ForegroundColor Red
    return $false
}

# 启动该服务并在超时前等待健康检查；已跳过的服务只做状态记录。
function Start-AndWait([string]$Name, [string]$Title, [string]$Directory, [string]$Command, [string]$Url, [int]$TimeoutSeconds) {
    if ($script:skipNow -contains $Name) {
        if ($Skip -contains $Name) {
            Add-Summary $Name '已跳过' $Url
        } elseif (Invoke-HealthProbe $Url) {
            Add-Summary $Name '已在运行' $Url
        } else {
            Add-Summary $Name '端口被占用' $Url
            $script:degraded = $true
        }
        return
    }
    Start-ServiceWindow $Title $Directory $Command
    if (Wait-Endpoint $Name $Url (Get-WaitTimeout $TimeoutSeconds)) {
        Add-Summary $Name '就绪' $Url
    } else {
        Add-Summary $Name '启动超时' $Url
        $script:degraded = $true
    }
}

function Add-Summary([string]$Name, [string]$Status, [string]$Url) {
    $script:summary.Add([pscustomobject]@{
        服务 = $Name
        状态 = $Status
        地址 = $Url
    })
}

# ---------- 0. 目录检查 ----------
foreach ($dir in $backendDir, $ragDir, $frontendDir) {
    if (-not (Test-Path -LiteralPath $dir)) {
        throw "目录不存在：$dir。请把本脚本放在项目的 scripts 目录中运行。"
    }
}
$script:skipNow = @($Skip)
$script:summary = New-Object System.Collections.Generic.List[object]
$script:degraded = $false

# ---------- 1. 工具检查 ----------
Write-Step '检查本机工具'
$script:missingTools = New-Object System.Collections.Generic.List[string]
if ($script:skipNow -notcontains 'postgres') {
    Resolve-RequiredTool 'docker' 'Docker Desktop'
}
if ($script:skipNow -notcontains 'backend') {
    Resolve-RequiredTool 'java' 'JDK 21'
    Resolve-RequiredTool 'mvn' 'Maven'
}
$script:pythonPath = $null
if ($script:skipNow -notcontains 'rag' -and -not (Test-Path -LiteralPath $venvPython)) {
    $script:pythonPath = Resolve-Python
    if (-not $script:pythonPath) {
        $script:missingTools.Add('python（需要 Python 3.12，或安装 py 启动器）')
    }
}
if ($script:skipNow -notcontains 'frontend') {
    Resolve-RequiredTool 'node' 'Node.js'
    Resolve-RequiredTool 'pnpm' 'pnpm 11'
}
if ($script:missingTools.Count -gt 0) {
    throw ('缺少工具：' + ($script:missingTools -join '、') + '。请安装后重试，或用 -Skip 跳过对应服务。')
}
Write-Ok '工具检查通过'

# ---------- 2. 配置文件 ----------
Write-Step '准备 .env 配置文件'
$envFiles = @(
    @{ Path = (Join-Path $ragDir '.env'); Example = (Join-Path $ragDir '.env.example') },
    @{ Path = (Join-Path $backendDir '.env'); Example = (Join-Path $backendDir '.env.example') },
    @{ Path = (Join-Path $frontendDir '.env'); Example = (Join-Path $frontendDir '.env.example') }
)
foreach ($file in $envFiles) {
    if (-not (Test-Path -LiteralPath $file.Path) -and (Test-Path -LiteralPath $file.Example)) {
        Copy-Item -LiteralPath $file.Example -Destination $file.Path
        Write-Warn "未找到 $($file.Path)，已从 .env.example 复制一份，可按需修改"
    }
}
$backendDotEnv = Get-DotEnv (Join-Path $backendDir '.env')
$ragDotEnv = Get-DotEnv (Join-Path $ragDir '.env')

# RAG 端口跟随 RAG_SERVICE_BASE_URL，保证 uvicorn 与后端配置指向同一端口。
$ragBaseUrl = Get-EffectiveSetting 'RAG_SERVICE_BASE_URL' $backendDotEnv "http://127.0.0.1:$ragPort"
if ($ragBaseUrl -match ':(\d+)\s*/?\s*$') {
    $ragPort = [int]$matches[1]
}

$ragToken = Get-EffectiveSetting 'RAG_INTERNAL_SERVICE_TOKEN' $ragDotEnv $localDefaults.RAG_INTERNAL_SERVICE_TOKEN
# 后端未显式配置时会在下方跟随 RAG 侧令牌，因此只有后端显式配置了且不同才告警。
$backendToken = Get-EffectiveSetting 'RAG_INTERNAL_SERVICE_TOKEN' $backendDotEnv ''
if ($backendToken -and $backendToken -ne $ragToken) {
    Write-Warn '后端与 RAG 服务的 RAG_INTERNAL_SERVICE_TOKEN 不一致，建库和问答会被 RAG 拒绝（401），请统一 backend/.env、rag-service/.env 或环境变量中的取值。'
}

if ($script:skipNow -notcontains 'rag') {
    $ragEnvName = (Get-EffectiveSetting 'RAG_ENV' $ragDotEnv '').ToLower()
    if ($ragEnvName -ne 'local' -and $ragEnvName -ne 'test' -and $ragToken -eq $localDefaults.RAG_INTERNAL_SERVICE_TOKEN) {
        Write-Warn 'rag-service/.env 中 RAG_ENV 不是 local/test 且使用默认内部令牌，RAG 服务会拒绝启动。'
    }
    $llmBase = Get-EffectiveSetting 'LLM_API_BASE' $ragDotEnv ''
    $llmKey = Get-EffectiveSetting 'LLM_API_KEY' $ragDotEnv ''
    if (-not $llmBase -or -not $llmKey) {
        Write-Warn '未配置 LLM_API_BASE / LLM_API_KEY：建库可用，但提问会返回 LLM_CONFIGURATION_ERROR，请编辑 rag-service/.env。'
    }
}

$backendEmbedding = Get-EffectiveSetting 'EMBEDDING_MODEL' $backendDotEnv 'hashing-local-v1'
$ragEmbedding = Get-EffectiveSetting 'EMBEDDING_MODEL' $ragDotEnv 'hashing-local-v1'
if ($backendEmbedding -ne $ragEmbedding) {
    Write-Warn "后端 EMBEDDING_MODEL（$backendEmbedding）与 RAG（$ragEmbedding）不一致，建库会被拒绝。"
}

if ($script:skipNow -notcontains 'backend') {
    # 仅在进程环境变量和 backend/.env 都未配置时补齐；RAG 令牌跟随 RAG 侧取值，保证两边一致。
    foreach ($key in $localDefaults.Keys) {
        $existing = [Environment]::GetEnvironmentVariable($key, 'Process')
        if ($existing) { continue }
        if ($backendDotEnv.ContainsKey($key) -and $backendDotEnv[$key]) { continue }
        $value = $localDefaults[$key]
        if ($key -eq 'RAG_INTERNAL_SERVICE_TOKEN') { $value = $ragToken }
        Set-Item -Path "env:$key" -Value $value
    }
    Write-Ok '后端本地默认值已就绪（JWT_SECRET、本地账号密码、RAG_INTERNAL_SERVICE_TOKEN）'
}
Write-Ok '.env 文件检查完成'

# ---------- 3. 端口占用检查 ----------
Write-Step '检查端口占用'
$ports = @{ backend = $backendPort; rag = $ragPort; frontend = $frontendPort }
foreach ($name in 'backend', 'rag', 'frontend') {
    if ($script:skipNow -contains $name) { continue }
    $owner = Test-PortInUse $ports[$name]
    if ($owner) {
        $script:skipNow += $name
        Write-Warn "端口 $($ports[$name]) 已被进程 $owner 占用，跳过启动 $name"
    }
}
Write-Ok '端口检查完成'

# ---------- 4. PostgreSQL ----------
if ($script:skipNow -contains 'postgres') {
    Add-Summary 'PostgreSQL' '已跳过' 'localhost:5432'
    Write-Warn '已跳过 PostgreSQL，请确认数据库可用（默认 localhost:5432）'
} else {
    Write-Step '启动 PostgreSQL + pgvector 容器'
    & (Join-Path $scriptDir 'dev-up.ps1')
    Add-Summary 'PostgreSQL' '已启动' 'localhost:5432'
}

# ---------- 5. 首次安装依赖 ----------
if ($script:skipNow -notcontains 'rag' -and -not (Test-Path -LiteralPath $venvPython)) {
    Write-Step '创建 RAG 虚拟环境'
    $python = $script:pythonPath
    $version = & $python -c 'import sys; print("%d.%d" % sys.version_info[:2])'
    if ("$version" -ne '3.12') {
        Write-Warn "Python 版本为 $version，pyproject 要求 3.12，依赖安装可能失败。"
    }
    if (-not (Confirm-Install "未找到 rag-service/.venv，是否用 $python 创建虚拟环境并安装依赖？")) {
        throw '未创建 RAG 虚拟环境，无法启动 RAG 服务。'
    }
    Push-Location $ragDir
    try {
        & $python -m venv .venv
        if ($LASTEXITCODE -ne 0) { throw '创建虚拟环境失败。' }
        & $venvPython -m pip install -r (Join-Path $ragDir 'requirements-dev.txt')
        if ($LASTEXITCODE -ne 0) { throw '安装 RAG 依赖失败，请检查网络或 requirements 文件。' }
    } catch {
        Write-Fail "RAG 虚拟环境创建失败：$($_.Exception.Message)"
        throw
    } finally {
        Pop-Location
    }
    Write-Ok 'RAG 虚拟环境已创建'
}

if ($script:skipNow -notcontains 'frontend' -and -not (Test-Path -LiteralPath (Join-Path $frontendDir 'node_modules'))) {
    Write-Step '安装前端依赖'
    if (-not (Confirm-Install '未找到 frontend/node_modules，是否执行 pnpm install？')) {
        throw '未安装前端依赖，无法启动前端。'
    }
    Push-Location $frontendDir
    try {
        pnpm install
        if ($LASTEXITCODE -ne 0) { throw 'pnpm install 失败。' }
    } finally {
        Pop-Location
    }
    Write-Ok '前端依赖已安装'
}

# ---------- 6. 启动服务并等待就绪 ----------
Write-Step '打开服务窗口并等待就绪（首次启动 Maven 需要编译，较慢）'
# Start-AndWait 内部处理三种情况：正常启动并等待、显式 -Skip、端口被占用跳过。
Start-AndWait 'backend' "后端 Spring Boot (:$backendPort)" $backendDir `
    "mvn spring-boot:run '-Dspring-boot.run.profiles=local'" `
    "http://localhost:$backendPort/api/health" 300

$escapedPython = $venvPython.Replace("'", "''")
$ragCommand = '& {0} -m app.migrations; if ($LASTEXITCODE -ne 0) {{ Write-Host ''数据库迁移失败，RAG 服务未启动，请查看上方错误。'' -ForegroundColor Red }} else {{ & {0} -m uvicorn app.main:app --reload --host 127.0.0.1 --port {1} }}' -f "'$escapedPython'", $ragPort
Start-AndWait 'rag' "RAG 服务 FastAPI (:$ragPort)" $ragDir $ragCommand `
    "http://127.0.0.1:$ragPort/internal/health" 120

Start-AndWait 'frontend' "前端 Vite (:$frontendPort)" $frontendDir 'pnpm dev' `
    "http://localhost:$frontendPort/" 120

# 固定按 PostgreSQL、后端、RAG、前端的顺序展示，避免因跳过而乱序。
$order = 'PostgreSQL', 'backend', 'rag', 'frontend'
Write-Step '启动结果'
foreach ($name in $order) {
    foreach ($row in $script:summary) {
        if ($row.服务 -eq $name) {
            $color = 'Gray'
            if ($row.状态 -eq '就绪' -or $row.状态 -eq '已启动' -or $row.状态 -eq '已在运行') { $color = 'Green' }
            elseif ($row.状态 -ne '已跳过') { $color = 'Red' }
            Write-Host ('  {0,-12} {1,-14} {2}' -f $row.服务, $row.状态, $row.地址) -ForegroundColor $color
        }
    }
}

Write-Host ''
Write-Host '  停止服务：关闭对应窗口，或在窗口中按 Ctrl+C。再次运行本脚本会跳过已占用端口的服务。'
if ($script:degraded) {
    Write-Fail '有服务未就绪，请查看对应窗口中的输出。'
    exit 1
}
if (-not $NoBrowser) {
    foreach ($row in $script:summary) {
        if ($row.服务 -eq 'frontend' -and ($row.状态 -eq '就绪' -or $row.状态 -eq '已在运行')) {
            Start-Process "http://localhost:$frontendPort/"
        }
    }
}
exit 0
# 注：部分内容可能由AI生成
