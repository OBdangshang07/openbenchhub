$ErrorActionPreference = 'Stop'
py -3.11 (Join-Path $PSScriptRoot 'maintenance.py') backup
if ($LASTEXITCODE -ne 0) { throw 'Backup failed; inspect the error before relying on the backup.' }
