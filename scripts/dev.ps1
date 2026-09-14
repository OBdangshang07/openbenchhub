param([string]$MavenCache)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    & (Join-Path $PSScriptRoot 'init-env.ps1')
    if ($MavenCache) { $env:M2_CACHE_DIR = (Resolve-Path -LiteralPath $MavenCache).Path }
    docker compose --profile test run --rm verify
    if ($LASTEXITCODE -ne 0) { throw 'Verification failed; application was not started.' }
    docker compose build api
    if ($LASTEXITCODE -ne 0) { throw 'API image build failed.' }
    docker compose up -d mysql api preview
    if ($LASTEXITCODE -ne 0) { throw 'Service startup failed.' }
    $ready = $false
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        try {
            $health = Invoke-RestMethod 'http://localhost:18080/actuator/health' -TimeoutSec 2
            if ($health.status -eq 'UP') { $ready = $true; break }
        } catch { }
        Start-Sleep -Seconds 2
    }
    if (-not $ready) { throw 'API did not become ready; inspect docker compose logs api.' }
    Write-Output 'API: http://localhost:18080 | OpenAPI: http://localhost:18080/v3/api-docs | Docs: http://localhost:18080/docs'
    Write-Output 'Use the admin login and generated password from .env.'
} finally { Pop-Location }
