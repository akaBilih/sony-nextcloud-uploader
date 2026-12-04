# Refreshes the bundled root certificates from Mozilla's root store, as published by curl
# (https://curl.se/docs/caextract.html: cacert.pem holds only the roots Mozilla trusts for TLS servers).
#
#   pwsh tools/update-roots.ps1                 # download cacert.pem + .sha256 from curl.se and verify it
#   pwsh tools/update-roots.ps1 -Pem some.pem   # use a local PEM file instead (no download, no checksum)
#
# Writes one DER file per root to core/src/main/resources/com/github/akabilih/ncupload/net/roots/,
# named <sha256 of the DER subject>.der, plus INDEX.txt. TrustStore.bundled() reads a root from there
# only when a certificate chain needs it. Review the diff (added/removed roots) before committing.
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

$sha = [Security.Cryptography.SHA256]::Create()
$index = New-Object System.Collections.Generic.List[string]
$index.Add("# Mozilla root store via curl's cacert.pem, data as of: $source")
$index.Add("# <sha256(subject)>  <notAfter>  <subject>")
$count = 0
foreach ($m in [regex]::Matches($text, '-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----', 'Singleline')) {
    $der = [Convert]::FromBase64String(($m.Groups[1].Value -replace '\s', ''))
    $cert = [Security.Cryptography.X509Certificates.X509Certificate2]::new($der)
    $key = ([BitConverter]::ToString($sha.ComputeHash($cert.SubjectName.RawData)) -replace '-', '').ToLower()
    $file = Join-Path $out "$key.der"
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
Write-Host "Wrote $count roots to $out (Mozilla data as of: $source)"
