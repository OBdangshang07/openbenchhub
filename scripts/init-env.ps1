$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $projectRoot '.env'
if (Test-Path -LiteralPath $envPath) {
    Write-Output '.env already exists; preserved existing configuration.'
    exit 0
}
function New-ProjectSecret {
    $bytes = New-Object byte[] 32
    $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    return ([System.BitConverter]::ToString($bytes)).Replace('-', '').ToLowerInvariant()
}
$lines = @(
    "DB_PASSWORD=$(New-ProjectSecret)",
    "MYSQL_ROOT_PASSWORD=$(New-ProjectSecret)",
    "TEST_DB_PASSWORD=$(New-ProjectSecret)",
    "TEST_DB_ROOT_PASSWORD=$(New-ProjectSecret)",
    "PREVIEW_KEY=$(New-ProjectSecret)",
    'BOOTSTRAP_ADMIN_LOGIN=admin',
    "BOOTSTRAP_ADMIN_PASSWORD=$(New-ProjectSecret)",
    'PUBLIC_BASE_URL=http://localhost:18080',
    'FRONTEND_BASE_URL=http://localhost:5173',
    'PREVIEW_BASE_URL=http://localhost:18081',
    'CORS_ORIGINS=http://localhost:3000,http://localhost:5173',
    'PREVIEW_FRAME_ANCESTORS=http://localhost:3000 http://localhost:5173 http://localhost:18080'
)
[System.IO.File]::WriteAllLines($envPath, $lines, (New-Object System.Text.UTF8Encoding $false))
Write-Output 'Created .env with random local credentials. Credentials were not printed.'
