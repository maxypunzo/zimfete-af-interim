param([Parameter(Mandatory = $true)][string]$StagePath)
$ErrorActionPreference = 'Stop'
$workspacePath = [System.IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
function Assert-WorkspacePath([string]$Candidate) {
    $resolved = [System.IO.Path]::GetFullPath($Candidate)
    if (-not $resolved.StartsWith($workspacePath + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing file operation outside this workspace: $resolved"
    }
    return $resolved
}
$stageDirectory = Assert-WorkspacePath (Join-Path $workspacePath $StagePath)
$stageDatabase = Assert-WorkspacePath (Join-Path $stageDirectory 'afs.mv.db')
$dataDirectory = Assert-WorkspacePath (Join-Path $workspacePath 'data')
if (-not $stageDirectory.StartsWith((Join-Path $workspacePath 'target') + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw 'The verified stage must be inside the workspace target folder.'
}
$activeDatabase = Assert-WorkspacePath (Join-Path $dataDirectory 'afs.mv.db')
if (-not (Test-Path -LiteralPath (Join-Path $stageDirectory 'verified.txt'))) { throw 'The staged database has not been verified.' }
if (-not (Test-Path -LiteralPath $stageDatabase) -or -not (Test-Path -LiteralPath $activeDatabase)) { throw 'The stage or active database is missing.' }
foreach ($directory in @($stageDirectory, $dataDirectory)) {
    if (Test-Path -LiteralPath (Join-Path $directory 'afs.lock.db')) { throw 'Stop the app and database builder before activating the clean database.' }
}
foreach ($file in @($stageDatabase, $activeDatabase)) {
    $exclusiveHandle = [System.IO.File]::Open($file, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
    $exclusiveHandle.Dispose()
}
$stageHash = (Get-FileHash -LiteralPath $stageDatabase -Algorithm SHA256).Hash
$activeHash = (Get-FileHash -LiteralPath $activeDatabase -Algorithm SHA256).Hash
$harareTimestamp = [DateTimeOffset]::UtcNow.ToOffset([TimeSpan]::FromHours(2)).ToString('yyyyMMdd-HHmmss')
$backupRoot = Assert-WorkspacePath (Join-Path $workspacePath 'data-backups')
$backupDirectory = Assert-WorkspacePath (Join-Path $backupRoot ('before-clean-reset-' + $harareTimestamp))
if (Test-Path -LiteralPath $backupDirectory) { throw 'Backup destination already exists.' }
New-Item -ItemType Directory -Path $backupRoot -Force | Out-Null
# Both recursive move paths have been resolved and checked against the workspace above.
Move-Item -LiteralPath $dataDirectory -Destination $backupDirectory
try {
    New-Item -ItemType Directory -Path $dataDirectory | Out-Null
    Copy-Item -LiteralPath $stageDatabase -Destination $activeDatabase
    if ((Get-FileHash -LiteralPath $activeDatabase -Algorithm SHA256).Hash -ne $stageHash) { throw 'Replacement database copy verification failed.' }
    if ((Get-FileHash -LiteralPath (Join-Path $backupDirectory 'afs.mv.db') -Algorithm SHA256).Hash -ne $activeHash) { throw 'Backup verification failed.' }
} catch {
    $failedDirectory = Assert-WorkspacePath (Join-Path $workspacePath ('target/failed-clean-install-' + $harareTimestamp))
    if (Test-Path -LiteralPath $dataDirectory) { Move-Item -LiteralPath $dataDirectory -Destination $failedDirectory }
    Move-Item -LiteralPath $backupDirectory -Destination $dataDirectory
    throw
}
Write-Output ('Clean database activated. Original database backup: ' + $backupDirectory)
