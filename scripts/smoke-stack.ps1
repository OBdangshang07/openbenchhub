param([switch]$Stop, [string]$FrontendBaseUrl = 'http://localhost:5173')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    if ($Stop) {
        foreach ($name in @('openbenchhub-smoke-preview', 'openbenchhub-smoke-api')) {
            $existing = docker inspect $name 2>$null | ConvertFrom-Json
            if ($LASTEXITCODE -eq 0 -and $existing[0].Config.Labels.'io.openbenchhub.purpose' -eq 'smoke') {
                docker rm -f $name | Out-Null
            }
        }
        exit 0
    }
    docker compose --profile test up -d --wait test-db
    if ($LASTEXITCODE -ne 0) { throw 'Test database startup failed.' }
    $configuration = @{}
    foreach ($line in Get-Content -LiteralPath '.env') {
        if ($line -match '^([^#=]+)=(.*)$') { $configuration[$matches[1]] = $matches[2] }
    }
    $runtimeDirectory = Join-Path $projectRoot '.runtime'
    New-Item -ItemType Directory -Force $runtimeDirectory | Out-Null
    $smokeEnv = Join-Path $runtimeDirectory 'smoke.env'
    $lines = @(
        'DB_URL=jdbc:mysql://test-db:3306/openbenchhub_test?connectionTimeZone=UTC',
        'DB_USER=obh_test',
        "DB_PASSWORD=$($configuration['TEST_DB_PASSWORD'])",
        "PREVIEW_KEY=$($configuration['PREVIEW_KEY'])",
        "BOOTSTRAP_ADMIN_LOGIN=$($configuration['BOOTSTRAP_ADMIN_LOGIN'])",
        "BOOTSTRAP_ADMIN_PASSWORD=$($configuration['BOOTSTRAP_ADMIN_PASSWORD'])",
        'PUBLIC_BASE_URL=http://localhost:18082',
        "FRONTEND_BASE_URL=$FrontendBaseUrl",
        'PREVIEW_BASE_URL=http://localhost:18083',
        'STORAGE_ROOT=/data',
        'API_UPSTREAM=openbenchhub-smoke-api:8080',
        'PREVIEW_FRAME_ANCESTORS=http://localhost:18082 http://localhost:5173'
    )
    [System.IO.File]::WriteAllLines($smokeEnv, $lines, (New-Object System.Text.UTF8Encoding $false))
    docker run -d --name openbenchhub-smoke-api --label io.openbenchhub.purpose=smoke --network openbenchhub_default --env-file $smokeEnv -p 127.0.0.1:18082:8080 -v openbenchhub-smoke-assets:/data openbenchhub-api
    if ($LASTEXITCODE -ne 0) { throw 'Smoke API startup failed; existing containers were preserved.' }
    $template = Join-Path $projectRoot 'infra\preview.conf.template'
    docker run -d --name openbenchhub-smoke-preview --label io.openbenchhub.purpose=smoke --network openbenchhub_default --env-file $smokeEnv -p 127.0.0.1:18083:8081 --mount "type=bind,source=$template,target=/etc/nginx/templates/default.conf.template,readonly" nginx:1.28-alpine
    if ($LASTEXITCODE -ne 0) { throw 'Smoke preview startup failed.' }
    Write-Output 'Isolated smoke API: http://localhost:18082 | preview: http://localhost:18083'
} finally { Pop-Location }
