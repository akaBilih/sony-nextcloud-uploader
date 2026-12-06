# Builds a test memory card layout for the stage 1 dry run, from one real JPG, ARW and MP4 of the camera:
# copies them under DCIM/100MSDCF and PRIVATE/M4ROOT/CLIP with the EXIF dates and file times rewritten to known
# values, including edge cases, and writes EXPECTED.txt with what the app's "Would upload, by day" must show.
#
#   pwsh tools/make-test-card.ps1 -Jpg C:\samples\DSC00001.JPG -Arw C:\samples\DSC00001.ARW -Mp4 C:\samples\C0001.MP4
#   pwsh tools/make-test-card.ps1 -SelfTest -Out $env:TEMP\testcard     # synthetic files, for checking the script only
#
# Safety: the script never formats, deletes or overwrites anything. It only reads -Jpg/-Arw/-Mp4 and creates new
# files under -Out (default: samples/local/test-card in the repo, ignored by git). It refuses a drive root
# (such as a memory card's D:\) or a folder that is not empty, unless -AllowNonEmpty; even then it stops before
# writing anything if any file it would create already exists.
#
# Copy the result by hand to the root of a SPARE, empty card. Never use the synthetic (-SelfTest) files on the camera.
# The camera may then offer to repair its image database, because the files were not written by it: that is the
# camera's own database, the photos are not touched.
param(
    [string]$Jpg, [string]$Arw, [string]$Mp4,
    [string]$Out = (Join-Path $PSScriptRoot '../samples/local/test-card'),
    [switch]$SelfTest,
    [switch]$AllowNonEmpty,   # allow a drive root or a non-empty folder; existing files are still never overwritten
    [int]$OffsetMinutes = 60   # the camera's offset from UTC (time zone + summer time) for the video file times
)
$ErrorActionPreference = 'Stop'

$Out = [IO.Path]::GetFullPath($Out)
$isRoot = $Out.TrimEnd('\', '/') -eq ([IO.Path]::GetPathRoot($Out)).TrimEnd('\', '/')
$notEmpty = (Test-Path -LiteralPath $Out) -and @(Get-ChildItem -LiteralPath $Out -Force).Count -gt 0
if (($isRoot -or $notEmpty) -and -not $AllowNonEmpty) {
    $why = if ($isRoot) { 'is the root of a drive' } else { 'is not empty' }
    throw "Refusing to write to $Out`: it $why. Use an empty folder on the PC (or pass -AllowNonEmpty; existing files are never overwritten)."
}

# Writes a new file; fails if it already exists (never overwrites).
function Write-NewFile([string]$path, [byte[]]$bytes) {
    $fs = [IO.FileStream]::new($path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
    try { $fs.Write($bytes, 0, $bytes.Length) } finally { $fs.Dispose() }
}

function New-SyntheticTiff([string]$date) {
    # Little-endian TIFF: IFD0 with DateTime and an Exif IFD pointer; Exif IFD with DateTimeOriginal.
    $b = New-Object System.Collections.Generic.List[byte]
    $u16 = { param($v) $b.Add([byte]($v -band 0xFF)); $b.Add([byte](($v -shr 8) -band 0xFF)) }
    $u32 = { param($v) & $u16 ($v -band 0xFFFF); & $u16 (($v -shr 16) -band 0xFFFF) }
    $b.AddRange([byte[]](0x49, 0x49)); & $u16 42; & $u32 8
    & $u16 2
    & $u16 0x0132; & $u16 2; & $u32 20; & $u32 56
    & $u16 0x8769; & $u16 4; & $u32 1; & $u32 38
    & $u32 0
    & $u16 1
    & $u16 0x9003; & $u16 2; & $u32 20; & $u32 76
    & $u32 0
    foreach ($i in 1..2) { $b.AddRange([Text.Encoding]::ASCII.GetBytes($date)); $b.Add(0) }
    return , $b.ToArray()
}

function New-SyntheticJpeg([string]$date) {
    $tiff = New-SyntheticTiff $date
    $len = 2 + 6 + $tiff.Length
    $b = New-Object System.Collections.Generic.List[byte]
    $b.AddRange([byte[]](0xFF, 0xD8, 0xFF, 0xE1, [byte]($len -shr 8), [byte]($len -band 0xFF)))
    $b.AddRange([Text.Encoding]::ASCII.GetBytes("Exif")); $b.AddRange([byte[]](0, 0))
    $b.AddRange($tiff); $b.AddRange([byte[]](0xFF, 0xDA, 0, 2, 0xFF, 0xD9))
    return , $b.ToArray()
}

# Replaces every "yyyy:MM:dd HH:mm:ss" in the first 1 MB (where EXIF lives) with $date; returns how many.
function Set-ExifDates([byte[]]$data, [string]$date) {
    $limit = [Math]::Min($data.Length, 1MB) - 19
    $new = [Text.Encoding]::ASCII.GetBytes($date)
    $n = 0
    for ($i = 0; $i -lt $limit; $i++) {
        if ($data[$i + 4] -ne 58 -or $data[$i + 7] -ne 58 -or $data[$i + 10] -ne 32 -or $data[$i + 13] -ne 58 -or $data[$i + 16] -ne 58) { continue }
        $ok = $true
        foreach ($k in 0, 1, 2, 3, 5, 6, 8, 9, 11, 12, 14, 15, 17, 18) { if ($data[$i + $k] -lt 48 -or $data[$i + $k] -gt 57) { $ok = $false; break } }
        if (-not $ok) { continue }
        [Array]::Copy($new, 0, $data, $i, 19); $n++; $i += 18
    }
    return $n
}

if ($SelfTest) {
    $Jpg = $null; $Arw = $null; $Mp4 = $null
    $jpgBytes = New-SyntheticJpeg '2020:01:01 00:00:00'
    $arwBytes = New-SyntheticTiff '2020:01:01 00:00:00'
    $mp4Bytes = [byte[]]::new(64)
} else {
    if (-not ($Jpg -and $Arw)) { throw 'Give -Jpg and -Arw (and -Mp4 if you have a video), or -SelfTest.' }
    $jpgBytes = [IO.File]::ReadAllBytes($Jpg)
    $arwBytes = [IO.File]::ReadAllBytes($Arw)
    $mp4Bytes = if ($Mp4) { [IO.File]::ReadAllBytes($Mp4) } else { $null }
}

$dcim = Join-Path $Out 'DCIM/100MSDCF'
$clip = Join-Path $Out 'PRIVATE/M4ROOT/CLIP'
# Check every file this script creates before writing any of them.
$targets = @('DSC01001.JPG', 'DSC01001.ARW', 'DSC01002.JPG', 'DSC01002.ARW', 'DSC01003.JPG', 'dsc01004.jpg',
             'DSC01005.JPG', 'DSC01006.JPG', 'NOTES.TXT') | ForEach-Object { Join-Path $dcim $_ }
$targets += (Join-Path $clip 'C0001.MP4'), (Join-Path $Out 'EXPECTED.txt')
$clash = @($targets | Where-Object { Test-Path -LiteralPath $_ })
if ($clash.Count) { throw "Not writing anything: these files already exist and are never overwritten: $($clash -join ', ')" }
New-Item -ItemType Directory -Force $dcim, $clip | Out-Null
$expected = New-Object System.Collections.Generic.List[object]

function Add-Photo([string]$name, [byte[]]$src, [string]$exifDate, [string]$kind) {
    $copy = [byte[]]$src.Clone()
    if ($exifDate) {
        if ((Set-ExifDates $copy $exifDate) -eq 0) { throw "No EXIF date found to rewrite in the $kind sample" }
    }
    $path = Join-Path $dcim $name
    Write-NewFile $path $copy
    # File time: an hour after the EXIF time, so a wrong date source shows up.
    $t = if ($exifDate) { [datetime]::ParseExact($exifDate, 'yyyy:MM:dd HH:mm:ss', $null).AddHours(1) } else { [datetime]'2026-12-02 12:00:00' }
    (Get-Item $path).LastWriteTime = $t
    $script:expected.Add([pscustomobject]@{ Day = if ($exifDate) { $exifDate.Substring(0, 10).Replace(':', '-') } else { $null }; Kind = $kind; Size = $copy.Length; Name = $name })
}

# Normal pairs on two days, including both sides of midnight.
Add-Photo 'DSC01001.JPG' $jpgBytes '2026:11:30 23:59:58' 'JPG'
Add-Photo 'DSC01001.ARW' $arwBytes '2026:11:30 23:59:58' 'ARW'
Add-Photo 'DSC01002.JPG' $jpgBytes '2026:12:01 00:00:02' 'JPG'
Add-Photo 'DSC01002.ARW' $arwBytes '2026:12:01 00:00:02' 'ARW'
# The night summer time ended in Europe (02:30 happened twice).
Add-Photo 'DSC01003.JPG' $jpgBytes '2026:10:25 02:30:00' 'JPG'
# Lower-case extension.
Add-Photo 'dsc01004.jpg' $jpgBytes '2026:12:01 12:00:00' 'JPG'
# No usable EXIF date: the date string is blanked, so the app must fall back to the file time.
$noExif = [byte[]]$jpgBytes.Clone()
$blank = [Text.Encoding]::ASCII.GetBytes('    :  :     :  :  ')
$limit = [Math]::Min($noExif.Length, 1MB) - 19
for ($i = 0; $i -lt $limit; $i++) {
    if ($noExif[$i + 4] -eq 58 -and $noExif[$i + 7] -eq 58 -and $noExif[$i + 10] -eq 32 -and $noExif[$i + 13] -eq 58) { [Array]::Copy($blank, 0, $noExif, $i, 19) }
}
$p = Join-Path $dcim 'DSC01005.JPG'; Write-NewFile $p $noExif; (Get-Item $p).LastWriteTime = [datetime]'2026-12-02 12:00:00'
$expected.Add([pscustomobject]@{ Day = 'mtime'; Kind = 'JPG'; Size = $noExif.Length; Name = 'DSC01005.JPG' })
# Empty file (an interrupted copy): listed, dated by its file time.
$p = Join-Path $dcim 'DSC01006.JPG'; Write-NewFile $p ([byte[]]@()); (Get-Item $p).LastWriteTime = [datetime]'2026-12-02 12:00:00'
$expected.Add([pscustomobject]@{ Day = 'mtime'; Kind = 'JPG'; Size = 0; Name = 'DSC01006.JPG' })
# Not media: ignored.
Write-NewFile (Join-Path $dcim 'NOTES.TXT') ([Text.Encoding]::ASCII.GetBytes("not a photo`r`n"))
# Video, dated by its file time in the camera's time zone: 23:30 UTC is already the next day at UTC+1.
if ($mp4Bytes) {
    $p = Join-Path $clip 'C0001.MP4'; Write-NewFile $p $mp4Bytes
    (Get-Item $p).LastWriteTimeUtc = [datetime]'2026-12-03 23:30:00'
    $local = ([datetime]'2026-12-03 23:30:00').AddMinutes($OffsetMinutes)
    $expected.Add([pscustomobject]@{ Day = $local.ToString('yyyy-MM-dd'); Kind = 'VIDEO'; Size = $mp4Bytes.Length; Name = 'C0001.MP4' })
}

$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("Expected stage 1 dry run for this test card (camera offset UTC+$([Math]::Round($OffsetMinutes / 60, 1))).")
$lines.Add("Files dated by EXIF:")
$byDay = $expected | Where-Object { $_.Day -and $_.Day -ne 'mtime' } | Group-Object Day | Sort-Object Name
foreach ($g in $byDay) {
    $j = @($g.Group | Where-Object Kind -eq 'JPG').Count; $a = @($g.Group | Where-Object Kind -eq 'ARW').Count; $v = @($g.Group | Where-Object Kind -eq 'VIDEO').Count
    $mb = ($g.Group | Measure-Object Size -Sum).Sum / 1MB
    $lines.Add([string]::Format([Globalization.CultureInfo]::InvariantCulture, '  {0}: {1} JPG, {2} ARW, {3} video, {4:0.0} MB', $g.Name, $j, $a, $v, $mb))
}
$lines.Add("Dated by file time (2026-12-02 12:00 local on the PC that made the card; the camera may show another hour):")
foreach ($e in $expected | Where-Object Day -eq 'mtime') { $lines.Add("  $($e.Name) ($($e.Size) bytes)") }
$lines.Add("Ignored: NOTES.TXT. Total media files: $($expected.Count).")
Write-NewFile (Join-Path $Out 'EXPECTED.txt') ([Text.Encoding]::UTF8.GetBytes(($lines -join "`r`n") + "`r`n"))
$lines | ForEach-Object { Write-Host $_ }
