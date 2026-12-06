# Checks that make-test-card.ps1 never overwrites or deletes anything and refuses unsafe destinations.
#   pwsh tools/test-make-test-card.ps1
$ErrorActionPreference = 'Stop'
$script = Join-Path $PSScriptRoot 'make-test-card.ps1'
$base = Join-Path ([IO.Path]::GetTempPath()) ("ncupload-cardtest-" + [Guid]::NewGuid().ToString('N'))
$failures = 0

function Check([string]$name, [bool]$ok) {
    if ($ok) { Write-Host "ok   $name" } else { Write-Host "FAIL $name"; $script:failures++ }
}
function Run([hashtable]$extra) {
    try { & $script -SelfTest @extra *> $null; return $null } catch { return $_.Exception.Message }
}
function Snapshot([string]$dir) {
    Get-ChildItem -LiteralPath $dir -Recurse -File -Force | ForEach-Object { "$($_.FullName)|$($_.Length)|$((Get-FileHash $_.FullName).Hash)" } | Sort-Object
}

try {
    # 1. An empty folder works.
    $a = Join-Path $base 'empty'; New-Item -ItemType Directory $a | Out-Null
    Check 'empty folder: creates the card' ((Run @{ Out = $a }) -eq $null -and (Test-Path (Join-Path $a 'EXPECTED.txt')))

    # 2. Running again: the folder is not empty, refused, nothing changes.
    $before = Snapshot $a
    $err = Run @{ Out = $a }
    Check 'non-empty folder: refused' ($err -match 'not empty')
    Check 'non-empty folder: nothing changed' ((Compare-Object $before (Snapshot $a)) -eq $null)

    # 3. -AllowNonEmpty with one of its file names already there: stops before writing anything.
    $c = Join-Path $base 'clash'; New-Item -ItemType Directory (Join-Path $c 'DCIM/100MSDCF') | Out-Null
    [IO.File]::WriteAllText((Join-Path $c 'DCIM/100MSDCF/DSC01002.ARW'), 'my real photo')
    $err = Run @{ Out = $c; AllowNonEmpty = $true }
    Check 'existing file: refused' ($err -match 'already exist')
    Check 'existing file: untouched' ([IO.File]::ReadAllText((Join-Path $c 'DCIM/100MSDCF/DSC01002.ARW')) -eq 'my real photo')
    Check 'existing file: no other file written' (@(Get-ChildItem $c -Recurse -File).Count -eq 1)

    # 4. -AllowNonEmpty next to unrelated files: works and leaves them alone.
    $d = Join-Path $base 'other'; New-Item -ItemType Directory (Join-Path $d 'DCIM/100MSDCF') | Out-Null
    [IO.File]::WriteAllText((Join-Path $d 'DCIM/100MSDCF/DSC00054.JPG'), 'keep me')
    Check 'unrelated files + -AllowNonEmpty: creates the card' ((Run @{ Out = $d; AllowNonEmpty = $true }) -eq $null)
    Check 'unrelated files: untouched' ([IO.File]::ReadAllText((Join-Path $d 'DCIM/100MSDCF/DSC00054.JPG')) -eq 'keep me')

    # 5. A drive root is refused (checked before anything is written).
    $root = [IO.Path]::GetPathRoot($base)
    Check 'drive root: refused' ((Run @{ Out = $root }) -match 'root of a drive')

    # 6. The script contains no delete/format/overwrite calls.
    $src = Get-Content $script -Raw
    Check 'no Remove-Item/Format-Volume/WriteAll*/Set-Content/Out-File' (-not ($src -match 'Remove-Item|Format-Volume|WriteAllBytes|WriteAllText|WriteAllLines|Set-Content|Out-File|Clear-Content'))
} finally {
    Remove-Item -LiteralPath $base -Recurse -Force -ErrorAction SilentlyContinue
}
if ($failures) { throw "$failures check(s) failed" }
Write-Host 'All make-test-card checks passed.'
