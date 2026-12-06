# Refreshes the bundled root certificates from Mozilla's root store, as published by curl
# (https://curl.se/docs/caextract.html: cacert.pem holds only the roots Mozilla trusts for TLS servers).
#
#   pwsh tools/update-roots.ps1                 # download cacert.pem + .sha256 from curl.se and verify it
#   pwsh tools/update-roots.ps1 -Pem some.pem   # use a local PEM file instead (no download, no checksum)
#
# Writes core/src/main/resources/com/github/akabilih/ncupload/net/roots/ROOTS.BIN (every root: sha256 of the
# DER subject, 32 bytes; DER length, 2 bytes big-endian; the DER) and INDEX.txt (not packaged in the APK).
# TrustStore.bundled() reads a root from there only when a certificate chain needs it. One file instead of one
# per root since 0.8.3 (APK size: the camera's /data is ~0.9 MB). Review INDEX.txt's diff before committing.
param([string]$Pem)
$ErrorActionPreference = 'Stop'

$repo = Split-Path $PSScriptRoot -Parent
$out = Join-Path $repo 'core/src/main/resources/com/github/akabilih/ncupload/net/roots'

if (-not $Pem) {
    $tmp = Join-Path ([IO.Path]::GetTempPath()) ("cacert-" + [guid]::NewGuid())
    New-Item -ItemType Directory $tmp | Out-Null
    $Pem = Join-Path $tmp 'cacert.pem'
    Invoke-WebRequest 'https://curl.se/ca/cacert.pem' -OutFile $Pem
    Invoke-WebRequest 'https://curl.se/ca/cacert.pem.sha256' -OutFile "$Pem.sha256"
    $expected = ((Get-Content "$Pem.sha256" -Raw).Trim() -split '\s+')[0].ToLower()
    $actual = (Get-FileHash $Pem -Algorithm SHA256).Hash.ToLower()
    if ($expected -ne $actual) { throw "cacert.pem checksum mismatch: expected $expected, got $actual" }
    Write-Host "cacert.pem checksum OK ($actual)"
}

$text = Get-Content $Pem -Raw
$source = ([regex]::Match($text, 'Certificate data from Mozilla as of: (.+)')).Groups[1].Value.Trim()

if (Test-Path $out) { Remove-Item (Join-Path $out '*') -Force }
New-Item -ItemType Directory -Force $out | Out-Null
$ders = Join-Path ([IO.Path]::GetTempPath()) ("roots-" + [guid]::NewGuid())
New-Item -ItemType Directory $ders | Out-Null

$sha = [Security.Cryptography.SHA256]::Create()
$index = New-Object System.Collections.Generic.List[string]
$index.Add("# Mozilla root store via curl's cacert.pem, data as of: $source")
$index.Add("# <sha256(subject)>  <notAfter>  <subject>")
$count = 0
foreach ($m in [regex]::Matches($text, '-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----', 'Singleline')) {
    $der = [Convert]::FromBase64String(($m.Groups[1].Value -replace '\s', ''))
    $cert = [Security.Cryptography.X509Certificates.X509Certificate2]::new($der)
    $key = ([BitConverter]::ToString($sha.ComputeHash($cert.SubjectName.RawData)) -replace '-', '').ToLower()
    $file = Join-Path $ders "$key.der"
    if (Test-Path $file) {
        # Two roots with the same name (e.g. a re-issued root): keep the one that expires last.
        $old = [Security.Cryptography.X509Certificates.X509Certificate2]::new([IO.File]::ReadAllBytes($file))
        if ($old.NotAfter -ge $cert.NotAfter) { continue }
    }
    [IO.File]::WriteAllBytes($file, $der)
    $index.Add("$key  $($cert.NotAfter.ToString('yyyy-MM-dd'))  $($cert.Subject)")
    $count++
}
[IO.File]::WriteAllLines((Join-Path $out 'INDEX.txt'), $index)
# Pack: sorted by key, so the file only changes when the roots do
$bin = New-Object IO.MemoryStream
foreach ($f in Get-ChildItem $ders -Filter '*.der' | Sort-Object Name) {
    $der = [IO.File]::ReadAllBytes($f.FullName)
    $k = [byte[]]::new(32)
    for ($i = 0; $i -lt 32; $i++) { $k[$i] = [Convert]::ToByte($f.BaseName.Substring(2 * $i, 2), 16) }
    $bin.Write($k, 0, 32)
    $bin.WriteByte(($der.Length -shr 8) -band 0xFF)
    $bin.WriteByte($der.Length -band 0xFF)
    $bin.Write($der, 0, $der.Length)
}
[IO.File]::WriteAllBytes((Join-Path $out 'ROOTS.BIN'), $bin.ToArray())
Remove-Item $ders -Recurse -Force
Write-Host "Wrote $count roots to $out (Mozilla data as of: $source)"
