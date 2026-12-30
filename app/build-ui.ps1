param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jbr = $env:JAVA_HOME,
    [string]$KsFile = "",
    [string]$KsPass = $env:A2DP_KS_PASS,
    [string]$KsAlias = "",
    [switch]$NoInstall,
    [string]$Serial = ""
)

# 需要：
#   - Android SDK（ANDROID_HOME 或默认路径）
#   - JDK 17+
#   - app/api-82.jar（LSPosed API，见 README「构建」一节）

$ErrorActionPreference = "Stop"
$proj = Split-Path -Parent $MyInvocation.MyCommand.Path

if (-not $Sdk) { $Sdk = "$env:LOCALAPPDATA\Android\Sdk" }
if (-not (Test-Path $Sdk)) { throw "找不到 Android SDK，请设置 ANDROID_HOME 或传 -Sdk" }

if (-not $Jbr) {
    foreach ($c in @("$env:JAVA_HOME", "C:\Program Files\Android\Android Studio\jbr")) {
        if ($c -and (Test-Path "$c\bin\javac.exe")) { $Jbr = $c; break }
    }
}
if (-not $Jbr -or -not (Test-Path "$Jbr\bin\javac.exe")) { throw "找不到 JDK，请设置 JAVA_HOME 或传 -Jbr" }

$bt = Get-ChildItem "$Sdk\build-tools" -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $bt) { throw "Android SDK 里没有 build-tools" }
$bt = $bt.FullName

$androidJar = Get-ChildItem "$Sdk\platforms\android-*\android.jar" | Sort-Object FullName -Descending | Select-Object -First 1
if (-not $androidJar) { throw "Android SDK 里没有 platforms/android-*/android.jar" }
$androidJar = $androidJar.FullName

$api = Join-Path $proj "api-82.jar"
if (-not (Test-Path $api)) { throw "缺少 app/api-82.jar（LSPosed API），见 README" }

$out = Join-Path $proj "out"
$libs = Join-Path $proj "libs"
$adb = Join-Path $Sdk "platform-tools\adb.exe"

if (Test-Path $out) { Remove-Item $out -Recurse -Force }
if (Test-Path $libs) { Remove-Item $libs -Recurse -Force }
New-Item -ItemType Directory -Force $out | Out-Null
New-Item -ItemType Directory -Force $libs | Out-Null

Write-Output "=== 1. SystemProperties stub ==="
& "$Jbr\bin\javac.exe" --release 17 -encoding UTF-8 -classpath $androidJar -d $libs "$proj\src\android\os\SystemProperties.java" 2>&1
Write-Output "exit=$LASTEXITCODE"

Write-Output "=== 2. app classes ==="
$appSrc = @(Get-ChildItem "$proj\src\com\example\a2dpfix" -Filter *.java | ForEach-Object { $_.FullName })
$eap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
& "$Jbr\bin\javac.exe" --release 17 -encoding UTF-8 -classpath "$androidJar;$api;$libs" -d $out $appSrc 2>&1 | ForEach-Object { Write-Output "$_" }
$rc = $LASTEXITCODE
$ErrorActionPreference = $eap
Write-Output "exit=$rc"
if ($rc -ne 0) { throw "javac 编译失败" }

Write-Output "=== 3. d8 ==="
$classes = @(Get-ChildItem $out -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& "$Jbr\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $androidJar --lib $api --lib $libs --output $out $classes 2>&1
Write-Output "exit=$LASTEXITCODE"

Write-Output "=== 4. aapt2 ==="
$resOut = Join-Path $proj "res-compiled.zip"
if (Test-Path $resOut) { Remove-Item $resOut -Force }
& "$bt\aapt2.exe" compile --dir "$proj\res" -o $resOut 2>&1
Write-Output "compile exit=$LASTEXITCODE"
& "$bt\aapt2.exe" link -o "$proj\app-unaligned.apk" --manifest "$proj\AndroidManifest.xml" -I $androidJar -R $resOut --auto-add-overlay --min-sdk-version 26 --target-sdk-version 34 2>&1
Write-Output "exit=$LASTEXITCODE"

Write-Output "=== 5. 打包 assets ==="
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.IO.Compression
$zip = [System.IO.Compression.ZipFile]::Open("$proj\app-unaligned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
foreach ($pair in @(
        @("classes.dex", "$out\classes.dex"),
        @("assets/xposed_init", "$proj\assets\xposed_init"),
        @("assets/a2dp_soft_autofix.sh", "$proj\..\scripts\a2dp_soft_autofix.sh"),
        @("assets/a2dpfix_sync.sh", "$proj\..\scripts\a2dpfix_sync.sh"))) {
    $name = $pair[0]; $src = $pair[1]
    if (-not (Test-Path $src)) { throw "缺少 $src" }
    $e = $zip.GetEntry($name); if ($e) { $e.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $src, $name) | Out-Null
}
$zip.Dispose()

Write-Output "=== 6. 对齐 + 签名 ==="
& "$bt\zipalign.exe" -f 4 "$proj\app-unaligned.apk" "$proj\app-aligned.apk" 2>&1
& "$Jbr\bin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks "$KsFile" --ks-pass "pass:$KsPass" --key-pass "pass:$KsPass" --ks-key-alias "$KsAlias" --out "$proj\app.apk" "$proj\app-aligned.apk"

Write-Output "=== 7. 安装 ==="
if ($NoInstall) {
    Write-Output "skipped (-NoInstall)"
} elseif (Test-Path $adb) {
    $target = if ($Serial) { @("-s", $Serial) } else { @() }
    & $adb @target install -r "$proj\app.apk" 2>&1 | Out-String -Width 200
} else {
    Write-Output "没找到 adb，跳过安装"
}

Write-Output "=== done ==="
Get-Item "$proj\app.apk" | Select-Object Length, LastWriteTime
