<#
  Builds the module APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
  Requirements: JDK 17+, Android SDK build-tools (36.0.0) + platform android-36, python on PATH.
  ANDROID_HOME must point at the SDK. Output: out\HDs-Status-Bar-Icon-Hider.apk
  Signing: uses keystore\release.keystore (created on first run, NOT committed). Keep that file:
  APK updates must be signed with the same key as the installed version.
#>
param([string]$BuildTools = "36.0.0", [string]$Platform = "android-36")
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not $env:ANDROID_HOME) { throw "Set ANDROID_HOME to your Android SDK folder" }
$bt  = "$env:ANDROID_HOME\build-tools\$BuildTools"
$jar = "$env:ANDROID_HOME\platforms\$Platform\android.jar"
$api = "libs\api-82.jar"
$out = "out"; $tmp = "out\tmp"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$tmp\compiled","$tmp\classes","$tmp\dex","$tmp\testclasses" | Out-Null

if (-not (Test-Path $api)) { throw 'libs\api-82.jar missing (Xposed API 82 compile-time jar, see libs\NOTICE.md)' }
Write-Host "[1] unit tests (pure logic, desktop JVM)"
& javac --release 11 -Xlint:-options -d "$tmp\testclasses" app\src\com\heladeradragon\hdsstatusbariconhider\IconFilter.java app\src\com\heladeradragon\hdsstatusbariconhider\CalcWrapper.java app\test\com\heladeradragon\hdsstatusbariconhider\IconFilterTest.java app\test\com\heladeradragon\hdsstatusbariconhider\CalcWrapperTest.java ; if ($LASTEXITCODE) { throw "javac tests" }
& java -cp "$tmp\testclasses" com.heladeradragon.hdsstatusbariconhider.IconFilterTest ; if ($LASTEXITCODE) { throw "unit tests failed (IconFilter)" }
& java -cp "$tmp\testclasses" com.heladeradragon.hdsstatusbariconhider.CalcWrapperTest ; if ($LASTEXITCODE) { throw "unit tests failed (CalcWrapper)" }
Write-Host "[2] aapt2 compile + link"
& "$bt\aapt2.exe" compile --dir app\res -o "$tmp\compiled" ; if ($LASTEXITCODE) { throw "aapt2 compile" }
$flats = @(Get-ChildItem "$tmp\compiled" -Filter *.flat | ForEach-Object { $_.FullName })
& "$bt\aapt2.exe" link -o "$tmp\base.apk" -I $jar --manifest app\AndroidManifest.xml -A app\assets --min-sdk-version 33 --target-sdk-version 36 @flats ; if ($LASTEXITCODE) { throw "aapt2 link" }
Write-Host "[3] javac"
$src = @(Get-ChildItem app\src -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& javac --release 11 -Xlint:-options -cp "$jar;$api" -d "$tmp\classes" @src ; if ($LASTEXITCODE) { throw "javac" }
Write-Host "[4] d8"
$cls = @(Get-ChildItem "$tmp\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& "$bt\d8.bat" --min-api 33 --lib $jar --output "$tmp\dex" @cls ; if ($LASTEXITCODE) { throw "d8" }
Write-Host "[5] package + zipalign"
python -c "import zipfile; z=zipfile.ZipFile(r'$tmp\base.apk','a',zipfile.ZIP_DEFLATED); z.write(r'$tmp\dex\classes.dex','classes.dex'); z.close()" ; if ($LASTEXITCODE) { throw "zip" }
& "$bt\zipalign.exe" -f -p 4 "$tmp\base.apk" "$tmp\aligned.apk" ; if ($LASTEXITCODE) { throw "zipalign" }
$ks = "keystore\release.keystore"
if (-not (Test-Path $ks)) {
  Write-Host "[5b] creating signing key $ks (keep it private + backed up)"
  New-Item -ItemType Directory -Force -Path keystore | Out-Null
  & keytool -genkeypair -keystore $ks -storepass android -keypass android -alias release -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=HD Status Bar Icon Hider" ; if ($LASTEXITCODE) { throw "keytool" }
}
Write-Host "[6] apksigner"
$apk = "$out\HDs-Status-Bar-Icon-Hider.apk"
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out $apk "$tmp\aligned.apk" ; if ($LASTEXITCODE) { throw "apksigner" }
& "$bt\apksigner.bat" verify $apk ; if ($LASTEXITCODE) { throw "verify" }
Remove-Item "$apk.idsig" -ErrorAction SilentlyContinue
Write-Host "DONE: $apk ($((Get-Item $apk).Length) bytes)"