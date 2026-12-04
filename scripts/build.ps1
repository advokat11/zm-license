<#
    Offline build of the LSPosed module without Android SDK.
    Requires: JDK 11+ (javac/java/keytool) and internet on the first run.
    Produces: dist\ZM-License.apk
#>
param(
    [string]$OutApk = "dist\ZM-License.apk"
)
$ErrorActionPreference = "Stop"
$root  = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root "tools"
$build = Join-Path $root "build"
New-Item -ItemType Directory -Force -Path $tools, $build, (Join-Path $root "dist") | Out-Null

function Get-File([string]$url, [string]$path) {
    if (Test-Path $path) { return }
    Write-Host "download $(Split-Path -Leaf $path)"
    Invoke-WebRequest -Uri $url -OutFile $path -UseBasicParsing -TimeoutSec 300
}

# ---- toolchain -------------------------------------------------------------
$androidJar = Join-Path $tools "android.jar"
$xposedJar  = Join-Path $tools "XposedBridgeAPI-82.jar"
$r8Jar      = Join-Path $tools "r8.jar"
$apksigJar  = Join-Path $tools "apksig.jar"
$annotJar   = Join-Path $tools "annotations.jar"
$aapt2      = Join-Path $tools "aapt2.exe"

Get-File "https://repo1.maven.org/maven2/com/google/android/android/4.1.1.4/android-4.1.1.4.jar" $androidJar
Get-File "https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar" $xposedJar
Get-File "https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.13.25/r8-8.13.25.jar" $r8Jar
Get-File "https://dl.google.com/dl/android/maven2/com/android/tools/build/apksig/8.13.2/apksig-8.13.2.jar" $apksigJar
Get-File "https://dl.google.com/dl/android/maven2/com/android/tools/annotations/31.13.2/annotations-31.13.2.jar" $annotJar

if (-not (Test-Path $aapt2)) {
    $apktool = Join-Path $tools "apktool.jar"
    if (-not (Test-Path $apktool)) {
        $rel = Invoke-RestMethod -Uri "https://api.github.com/repos/iBotPeaches/Apktool/releases/latest" -UseBasicParsing
        $asset = $rel.assets | Where-Object { $_.name -like "apktool_*.jar" } | Select-Object -First 1
        Get-File $asset.browser_download_url $apktool
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($apktool)
    $entry = $zip.Entries | Where-Object { $_.FullName -eq "prebuilt/windows/aapt2.exe" }
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $aapt2, $true)
    $zip.Dispose()
}

# ---- compile ---------------------------------------------------------------
$classes = Join-Path $build "classes"
$dex     = Join-Path $build "dex"
Remove-Item -Recurse -Force $classes, $dex -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $classes, $dex | Out-Null

$javaSrc = Get-ChildItem (Join-Path $root "app\src\main\java") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$androidJar;$xposedJar" -d $classes $javaSrc
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classFiles = Get-ChildItem $classes -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& java -cp $r8Jar com.android.tools.r8.D8 --release --min-api 26 --lib $androidJar --output $dex $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# ---- resources -------------------------------------------------------------
$resZip  = Join-Path $build "res.zip"
$baseApk = Join-Path $build "base.apk"
& $aapt2 compile --dir (Join-Path $root "app\src\main\res") -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
& $aapt2 link -o $baseApk -I $androidJar --manifest (Join-Path $root "app\src\main\AndroidManifest.xml") -R $resZip --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# ---- package (add dex + assets) -------------------------------------------
$unsigned = Join-Path $build "app-unsigned.apk"
if (Test-Path $unsigned) { Remove-Item $unsigned }
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.IO.Compression
$zipOut = [System.IO.Compression.ZipFile]::Open($unsigned, "Create")
$zipIn  = [System.IO.Compression.ZipFile]::OpenRead($baseApk)
foreach ($e in $zipIn.Entries) {
    $ms = New-Object System.IO.MemoryStream
    $s = $e.Open(); $s.CopyTo($ms); $s.Dispose()
    $new = $zipOut.CreateEntry($e.FullName)
    $out = $new.Open(); $ms.Position = 0; $ms.CopyTo($out); $out.Dispose(); $ms.Dispose()
}
$zipIn.Dispose()

function Add-File([System.IO.Compression.ZipArchive]$z, [string]$name, [string]$path) {
    $entry = $z.CreateEntry($name)
    $stream = $entry.Open()
    $bytes = [System.IO.File]::ReadAllBytes($path)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Dispose()
}
Add-File $zipOut "classes.dex" (Join-Path $dex "classes.dex")
Add-File $zipOut "assets/xposed_init" (Join-Path $root "app\src\main\assets\xposed_init")
Add-File $zipOut "META-INF/xposed/scope.list" (Join-Path $root "scripts\scope.list")
$zipOut.Dispose()

# ---- sign ------------------------------------------------------------------
$keystore = Join-Path $build "zm.keystore"
if (-not (Test-Path $keystore)) {
    & keytool -genkeypair -keystore $keystore -storetype PKCS12 -storepass zmlicense -keypass zmlicense -alias zmkey -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=ZM License, O=local, C=RU"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
$outPath = Join-Path $root $OutApk
& java -cp "$apksigJar;$annotJar" (Join-Path $root "scripts\Sign.java") $unsigned $keystore zmlicense zmkey $outPath
if ($LASTEXITCODE -ne 0) { throw "sign failed" }

& java -cp "$apksigJar;$annotJar" (Join-Path $root "scripts\Verify.java") $outPath
Write-Host "OK -> $outPath"