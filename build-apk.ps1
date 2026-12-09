param(
    [string]$ToolchainDir = "",
    [string]$KeystorePath = $env:OPENVISION_KEYSTORE,
    [string]$KeyAlias = $env:OPENVISION_KEY_ALIAS,
    [string]$StorePass = $env:OPENVISION_STORE_PASS,
    [string]$KeyPass = $env:OPENVISION_KEY_PASS
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$rustMobileDir = Join-Path $root "rust-mobile-core"
$androidSrc = Join-Path $root "android"
$distDir = Join-Path $root "dist"

function Resolve-Toolchain {
    param([string]$OverrideDir)

    $candidates = @()
    if ($OverrideDir) { $candidates += $OverrideDir }
    if ($env:ANDROID_TOOLCHAIN_DIR) { $candidates += $env:ANDROID_TOOLCHAIN_DIR }
    $candidates += (Join-Path $root "android-toolchain")

    foreach ($cand in $candidates) {
        if ($cand -and (Test-Path (Join-Path $cand "build-tools\aapt2.exe")) -and (Test-Path (Join-Path $cand "platform\android.jar"))) {
            $jdkHome = Join-Path $cand "jdk"
            $jdkBin = Join-Path $jdkHome "bin"
            if (Test-Path (Join-Path $jdkBin "javac.exe")) {
                return @{
                    JdkHome = $jdkHome
                    JdkBin = $jdkBin
                    BuildTools = Join-Path $cand "build-tools"
                    AndroidJar = Join-Path $cand "platform\android.jar"
                }
            }
        }
    }

    $sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
    if (-not $sdkRoot -or -not (Test-Path $sdkRoot)) {
        throw "Toolchain Android não encontrado. Passe -ToolchainDir ou configure ANDROID_HOME / ANDROID_SDK_ROOT."
    }

    $btDirs = Get-ChildItem (Join-Path $sdkRoot "build-tools") -Directory | Sort-Object Name -Descending
    if (-not $btDirs) { throw "Nenhum build-tools encontrado em $sdkRoot\build-tools" }
    $btDir = $btDirs[0].FullName

    $jarPath = Join-Path $sdkRoot "platforms\android-34\android.jar"
    if (-not (Test-Path $jarPath)) {
        $platDirs = Get-ChildItem (Join-Path $sdkRoot "platforms") -Directory | Sort-Object Name -Descending
        foreach ($pd in $platDirs) {
            $candJar = Join-Path $pd.FullName "android.jar"
            if (Test-Path $candJar) { $jarPath = $candJar; break }
        }
    }
    if (-not (Test-Path $jarPath)) { throw "android.jar não encontrado em $sdkRoot\platforms" }

    $jdkHome = $env:JAVA_HOME
    $jdkBin = if ($jdkHome) { Join-Path $jdkHome "bin" } else { Split-Path -Parent (Get-Command javac.exe).Source }
    if (-not $jdkBin -or -not (Test-Path (Join-Path $jdkBin "javac.exe"))) {
        throw "JDK não encontrado. Configure JAVA_HOME ou adicione javac ao PATH."
    }
    if (-not $jdkHome) { $jdkHome = Split-Path -Parent $jdkBin }

    return @{
        JdkHome = $jdkHome
        JdkBin = $jdkBin
        BuildTools = $btDir
        AndroidJar = $jarPath
    }
}

$tc = Resolve-Toolchain -OverrideDir $ToolchainDir
$jdkBin = $tc.JdkBin
$btDir = $tc.BuildTools
$androidJar = $tc.AndroidJar
$env:JAVA_HOME = $tc.JdkHome
$env:PATH = "$jdkBin;$btDir;$env:PATH"

$cargoCmd = Get-Command cargo.exe -ErrorAction SilentlyContinue
$cargoExe = if ($cargoCmd) { $cargoCmd.Source } else { Join-Path $env:USERPROFILE ".cargo\bin\cargo.exe" }
if (-not (Test-Path $cargoExe)) { throw "cargo.exe não encontrado. Instale o Rust (rustup)." }

$rustcCmd = Get-Command rustc.exe -ErrorAction SilentlyContinue
$rustcExe = if ($rustcCmd) { $rustcCmd.Source } else { Join-Path $env:USERPROFILE ".cargo\bin\rustc.exe" }
$sysroot = (& $rustcExe --print sysroot).Trim()
$ldLld = Join-Path $sysroot "lib\rustlib\x86_64-pc-windows-msvc\bin\gcc-ld\ld.lld.exe"
if (-not (Test-Path $ldLld)) { throw "ld.lld.exe não encontrado em $ldLld" }

$buildDir = Join-Path $androidSrc "build"
if (Test-Path $buildDir) { Remove-Item $buildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$buildDir\compiled_res", "$buildDir\gen", "$buildDir\classes", "$buildDir\dex", $distDir | Out-Null

Write-Host "0. Gerando ícones do launcher..." -ForegroundColor Cyan
python (Join-Path $root "tools\generate_icons.py")
if ($LASTEXITCODE -ne 0) { throw "Falha ao gerar ícones" }

Write-Host "1. Testando e compilando motor nativo Rust (aarch64-linux-android & armv7-linux-androideabi)..." -ForegroundColor Cyan
Push-Location $rustMobileDir
try {
    & $cargoExe test
    if ($LASTEXITCODE -ne 0) { throw "Falha nos testes unitários do rust-mobile-core" }

    & $cargoExe rustc --release --target aarch64-linux-android -- -C relocation-model=pic
    if ($LASTEXITCODE -ne 0) { throw "Falha ao compilar Rust aarch64-linux-android" }
    & $ldLld -shared -Bsymbolic --no-undefined --gc-sections --version-script="$rustMobileDir\exports.map" "--soname=libopenvision_rust.so" -z "max-page-size=16384" `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeVerifyJni `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativePermuteBits `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeFindRsfm `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeMotionPermille `
        "$rustMobileDir\target\aarch64-linux-android\release\libopenvision_rust.a" `
        -o "$androidSrc\lib\arm64-v8a\libopenvision_rust.so"
    if ($LASTEXITCODE -ne 0) { throw "Falha ao linkar libopenvision_rust.so (arm64-v8a)" }

    & $cargoExe rustc --release --target armv7-linux-androideabi -- -C relocation-model=pic
    if ($LASTEXITCODE -ne 0) { throw "Falha ao compilar Rust armv7-linux-androideabi" }
    & $ldLld -shared -Bsymbolic --no-undefined --gc-sections --version-script="$rustMobileDir\exports.map" "--soname=libopenvision_rust.so" -z "max-page-size=16384" `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeVerifyJni `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativePermuteBits `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeFindRsfm `
        --undefined=Java_com_openvision_dvr_RustNativeCore_nativeMotionPermille `
        "$rustMobileDir\target\armv7-linux-androideabi\release\libopenvision_rust.a" `
        -o "$androidSrc\lib\armeabi-v7a\libopenvision_rust.so"
    if ($LASTEXITCODE -ne 0) { throw "Falha ao linkar libopenvision_rust.so (armeabi-v7a)" }
} finally {
    Pop-Location
}

Write-Host "2. Compilando recursos Android com aapt2..." -ForegroundColor Cyan
& "$btDir\aapt2.exe" compile --dir "$androidSrc\res" -o "$buildDir\compiled_res\res.zip"
if ($LASTEXITCODE -ne 0) { throw "Falha no aapt2 compile" }

Write-Host "3. Linkando recursos e gerando R.java..." -ForegroundColor Cyan
& "$btDir\aapt2.exe" link `
    -o "$buildDir\unsigned.unaligned.apk" `
    -I "$androidJar" `
    --manifest "$androidSrc\AndroidManifest.xml" `
    -A "$androidSrc\assets" `
    --java "$buildDir\gen" `
    --auto-add-overlay `
    "$buildDir\compiled_res\res.zip"
if ($LASTEXITCODE -ne 0) { throw "Falha no aapt2 link" }

Write-Host "4. Compilando código Java com javac..." -ForegroundColor Cyan
$javaFiles = @(Get-ChildItem "$androidSrc\src" -Filter "*.java" -Recurse | ForEach-Object { $_.FullName })
$javaFiles += "$buildDir\gen\com\openvision\dvr\R.java"
& "$jdkBin\javac.exe" --release 11 -encoding UTF-8 -cp "$androidJar" -d "$buildDir\classes" $javaFiles
if ($LASTEXITCODE -ne 0) { throw "Falha no javac" }

Write-Host "5. Convertendo bytecode para DEX com d8..." -ForegroundColor Cyan
$classFiles = Get-ChildItem "$buildDir\classes" -Filter "*.class" -Recurse | ForEach-Object { $_.FullName }
& "$jdkBin\java.exe" -cp "$btDir\lib\d8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$androidJar" --output "$buildDir\dex" $classFiles
if ($LASTEXITCODE -ne 0) { throw "Falha no d8" }

Write-Host "6. Empacotando classes.dex e bibliotecas nativas..." -ForegroundColor Cyan
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apkZip = [System.IO.Compression.ZipFile]::Open("$buildDir\unsigned.unaligned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, "$buildDir\dex\classes.dex", "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null

$nativeEntries = @(
    @{ Src = "$androidSrc\lib\arm64-v8a\libt2u.so"; Dst = "lib/arm64-v8a/libt2u.so" },
    @{ Src = "$androidSrc\lib\armeabi-v7a\libt2u.so"; Dst = "lib/armeabi-v7a/libt2u.so" },
    @{ Src = "$androidSrc\lib\arm64-v8a\libopenvision_rust.so"; Dst = "lib/arm64-v8a/libopenvision_rust.so" },
    @{ Src = "$androidSrc\lib\armeabi-v7a\libopenvision_rust.so"; Dst = "lib/armeabi-v7a/libopenvision_rust.so" }
)
foreach ($ent in $nativeEntries) {
    if (-not (Test-Path $ent.Src)) {
        $apkZip.Dispose()
        throw "Biblioteca nativa ausente: $($ent.Src)"
    }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, $ent.Src, $ent.Dst, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
}
$apkZip.Dispose()

Write-Host "7. Alinhando APK (zipalign -p 4)..." -ForegroundColor Cyan
& "$btDir\zipalign.exe" -f -p 4 "$buildDir\unsigned.unaligned.apk" "$buildDir\unsigned.aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "Falha no zipalign" }

if (-not $KeystorePath) {
    $KeystorePath = Join-Path $buildDir "debug.keystore"
    $KeyAlias = "androiddebugkey"
    $StorePass = "android"
    $KeyPass = "android"
    if (-not (Test-Path $KeystorePath)) {
        Write-Host "8. Gerando keystore temporária de debug..." -ForegroundColor Cyan
        & "$jdkBin\keytool.exe" -genkeypair -v `
            -keystore $KeystorePath `
            -alias $KeyAlias `
            -keyalg RSA `
            -keysize 2048 `
            -validity 10000 `
            -storepass $StorePass `
            -keypass $KeyPass `
            -dname "CN=Android Debug,O=Android,C=US"
        if ($LASTEXITCODE -ne 0) { throw "Falha no keytool" }
    }
} else {
    if (-not (Test-Path $KeystorePath)) { throw "Keystore não encontrada: $KeystorePath" }
    if (-not $KeyAlias) { throw "Informe -KeyAlias ou OPENVISION_KEY_ALIAS." }
    if (-not $StorePass) { throw "Informe -StorePass ou OPENVISION_STORE_PASS." }
    if (-not $KeyPass) { $KeyPass = $StorePass }
}

$finalApk = Join-Path $distDir "OpenVisionDVR.apk"

Write-Host "9. Assinando e verificando APK..." -ForegroundColor Cyan
& "$jdkBin\java.exe" -jar "$btDir\lib\apksigner.jar" sign `
    --ks $KeystorePath `
    --ks-key-alias $KeyAlias `
    --ks-pass "pass:$StorePass" `
    --key-pass "pass:$KeyPass" `
    --v1-signing-enabled true `
    --v2-signing-enabled true `
    --v3-signing-enabled true `
    --out $finalApk `
    "$buildDir\unsigned.aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "Falha no apksigner sign" }

& "$jdkBin\java.exe" -jar "$btDir\lib\apksigner.jar" verify --verbose $finalApk
if ($LASTEXITCODE -ne 0) { throw "Falha no apksigner verify" }

Write-Host "`nAPK GERADO E ASSINADO COM SUCESSO!" -ForegroundColor Green
Write-Host " -> $finalApk ($((Get-Item $finalApk).Length) bytes)" -ForegroundColor Green
