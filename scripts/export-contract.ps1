$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    New-Item -ItemType Directory -Force contracts | Out-Null
    Invoke-WebRequest -Uri 'http://localhost:18080/v3/api-docs' -OutFile 'contracts/openapi.json'
    npx --yes openapi-typescript@7.13.0 contracts/openapi.json -o contracts/api-types.d.ts
    if ($LASTEXITCODE -ne 0) { throw 'TypeScript contract generation failed.' }
} finally { Pop-Location }
