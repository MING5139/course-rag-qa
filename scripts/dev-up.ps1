$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User') + ';' + $env:Path

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw '未找到 Docker CLI，请先安装或配置 Docker Desktop。'
}

docker info --format '{{.ServerVersion}}' | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw 'Docker 引擎未就绪，请先启动 Docker Desktop。'
}

Push-Location $root
try {
    docker compose up -d postgres
    if ($LASTEXITCODE -ne 0) {
        throw 'PostgreSQL 容器启动失败。'
    }

    $healthy = $false
    for ($i = 0; $i -lt 24; $i++) {
        Start-Sleep -Seconds 5
        $status = docker inspect --format '{{.State.Health.Status}}' course-rag-qa-postgres 2>$null
        if ($status -eq 'healthy') {
            $healthy = $true
            break
        }
    }

    if (-not $healthy) {
        throw 'PostgreSQL 在 120 秒内未通过健康检查。'
    }

    docker compose exec -T postgres psql -U course_rag -d course_rag_qa -c "SELECT extname FROM pg_extension WHERE extname = 'vector';"
    if ($LASTEXITCODE -ne 0) {
        throw 'pgvector 扩展验证失败。'
    }

    'PostgreSQL 16 与 pgvector 已就绪：jdbc:postgresql://localhost:5432/course_rag_qa'
}
finally {
    Pop-Location
}
