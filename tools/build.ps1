[CmdletBinding()]
param (
    [ValidateSet('arm64-v8a', 'x86_64')][string]$Abi = 'arm64-v8a',
    [ValidateSet('Release','Debug')][string]$Variant = 'Release',
    [switch]$Check,
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT }
if (-not $env:ANDROID_HOME) { throw 'Set ANDROID_HOME first.' }
if (-not (Test-Path -LiteralPath (Join-Path $env:ANDROID_HOME 'ndk\28.2.13676358\source.properties'))) {
    throw 'Install NDK 28.2.13676358 using the Android SDK Manager first.'
}
function Assert-LazyRoamSuccess([string]$Stage) {
    if ($LASTEXITCODE -ne 0) { throw "$Stage failed (exit $LASTEXITCODE)" }
}
$variantDir = $Variant.ToLowerInvariant()
$manifest = Get-Content -Encoding UTF8 -LiteralPath (Join-Path $root 'core\Cargo.toml') -Raw
if ($manifest -notmatch '(?m)^version = "(\d+\.\d+\.\d+)"') { throw 'Missing release version in core/Cargo.toml.' }
$version = $Matches[1]
$toolsDir = Join-Path $env:ANDROID_HOME 'build-tools\37.0.0'
$cargoArgs = @('--locked')
if ($Offline) { $cargoArgs += '--offline' }
if ($Check) {
    cargo fmt --all -- --check
    Assert-LazyRoamSuccess 'rustfmt'
    cargo test --workspace @cargoArgs
    Assert-LazyRoamSuccess 'Rust tests'
    cargo clippy @cargoArgs --all-targets -- -D warnings
    Assert-LazyRoamSuccess 'clippy'
}
if ($Variant -eq 'Release') {
    $signDir = Join-Path $root '.signing'
    $store = Join-Path $signDir 'letang.p12'
    $config = Join-Path $signDir 'release.properties'
    if ((Test-Path -LiteralPath $store) -ne (Test-Path -LiteralPath $config)) {
        throw 'Incomplete signing configuration. Restore the matching keystore and properties before building.'
    }
    if (-not (Test-Path -LiteralPath $store)) {
        New-Item -Path $signDir -ItemType Directory -Force | Out-Null
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $bytes = New-Object byte[] 36
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $password = [Convert]::ToBase64String($bytes)
        $pwFile = Join-Path $signDir 'initialization.tmp'
        try {
            [IO.File]::WriteAllText($pwFile, $password, [Text.Encoding]::ASCII)
            & keytool.exe -genkeypair -noprompt -keystore $store -storetype PKCS12 -storepass:file $pwFile -alias letang -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=LazyRoam Local Release'
            Assert-LazyRoamSuccess 'Signing identity creation'
            [IO.File]::WriteAllText($config, "password=$password", [Text.Encoding]::ASCII)
        } finally {
            if (Test-Path -LiteralPath $pwFile) { Remove-Item -LiteralPath $pwFile -Force }
            $password = $null
        }
        Write-Output 'Keep .signing private and back it up separately for future APK updates.'
    }
}
$tasks = @('--console=plain', "-Pabi=$Abi", ":app:stage${Variant}Apk")
if ($Check) { $tasks += @(':app:testDebugUnitTest', ":app:lint$Variant") }
if ($Offline) { $tasks += '--offline' }
& .\gradlew.bat @tasks
Assert-LazyRoamSuccess 'Gradle'
$raw = Join-Path $root "build\apk\$Abi\$variantDir\app-$variantDir.apk"
& (Join-Path $toolsDir 'apksigner.bat') verify --verbose $raw
Assert-LazyRoamSuccess 'APK signature verification'
& (Join-Path $toolsDir 'zipalign.exe') -c -P 16 4 $raw
Assert-LazyRoamSuccess '16 KB ZIP alignment'
if ($Check) {
    python -B (Join-Path $PSScriptRoot 'verify_apk.py') $raw $Abi
    Assert-LazyRoamSuccess 'APK contents'
}
$dest = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dest | Out-Null
$archSuffix = if ($Abi -eq 'x86_64') { '-x86_64' } else { '' }
$buildSuffix = if ($Variant -eq 'Debug') { '-debug' } else { '' }
$file = Join-Path $dest "LazyRoam-v$version$archSuffix$buildSuffix.apk"
Copy-Item -LiteralPath $raw -Destination $file -Force
$size = (Get-Item -LiteralPath $file).Length
# Get-FileHash can be missing when Windows PowerShell inherits PowerShell 7's module path.
$sha256 = [System.Security.Cryptography.SHA256]::Create()
try {
    $stream = [IO.File]::OpenRead($file)
    try {
        $hash = [BitConverter]::ToString($sha256.ComputeHash($stream)).Replace('-', '').ToLowerInvariant()
    } finally { $stream.Dispose() }
} finally { $sha256.Dispose() }
[IO.File]::WriteAllText("$file.sha256", "$hash  $([IO.Path]::GetFileName($file))" + [Environment]::NewLine,[Text.Encoding]::ASCII)
Write-Output "Verified $file ($size bytes)"
if ($Abi -eq 'arm64-v8a' -and $Variant -eq 'Release' -and $size -gt 10000000) {
    throw 'Release exceeds the 10 MB APK budget.'
}
