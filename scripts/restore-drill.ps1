param([Parameter(Mandatory = $true)][string]$BackupDirectory)
$ErrorActionPreference = 'Stop'
py -3.11 (Join-Path $PSScriptRoot 'maintenance.py') restore (Resolve-Path -LiteralPath $BackupDirectory).Path
if ($LASTEXITCODE -ne 0) { throw 'Isolated restore drill failed.' }
