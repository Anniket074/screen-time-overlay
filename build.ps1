$ErrorActionPreference = "Stop"

$jdk    = "C:\Users\annik\AppData\Local\Temp\opencode\androidrepo\jdk-extracted\jdk-17.0.21.1+2"
$bt     = "C:\Users\annik\AppData\Local\Temp\opencode\androidrepo\build-tools-extracted\android-15"
$plat   = "C:\Users\annik\AppData\Local\Temp\opencode\androidrepo\platform-extracted\android-35\android.jar"
$env:JAVA_HOME = $jdk
$env:Path = "$jdk\bin;$bt;$env:Path"

Remove-Item -Recurse -Force build -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force build\classes, build\dex, build\gen | Out-Null

Write-Output "== resources =="
& "$bt\aapt2.exe" compile --dir res -o build\res.zip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link -o build\unsigned.apk -I $plat --manifest AndroidManifest.xml build\res.zip --min-sdk-version 26 --target-sdk-version 35 --java build\gen
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Output "== javac =="
$srcs = (Get-ChildItem -Recurse -Filter *.java src, build\gen).FullName
& "$jdk\bin\javac.exe" -encoding UTF-8 -cp $plat -d build\classes $srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Output "== d8 =="
& "$jdk\bin\jar.exe" cf build\app.jar -C build\classes .
& "$bt\d8.bat" --release --min-api 26 --output build\dex build\app.jar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Output "== add dex =="
python -c "import zipfile; z=zipfile.ZipFile('build/unsigned.apk','a'); z.write('build/dex/classes.dex','classes.dex'); z.close()"
if ($LASTEXITCODE -ne 0) { throw "dex append failed" }

Write-Output "== zipalign + sign =="
& "$bt\zipalign.exe" -p -f 4 build\unsigned.apk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if (-not (Test-Path build\at.jks)) {
    & "$jdk\bin\keytool.exe" -genkeypair -keystore build\at.jks -storepass apptime -keypass apptime -alias at -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=AppTime Widget,OU=Dev,O=Studio,L=India,ST=India,C=IN"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
& "$bt\apksigner.bat" sign --ks build\at.jks --ks-pass pass:apptime --key-pass pass:apptime --v2-signing-enabled true --v3-signing-enabled true --out AppTime.apk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "sign failed" }

Write-Output "== verify =="
& "$bt\apksigner.bat" verify --verbose AppTime.apk
& "$bt\aapt2.exe" dump badging AppTime.apk | Select-Object -First 8
Write-Output ("APK: " + (Resolve-Path AppTime.apk) + "  size=" + (Get-Item AppTime.apk).Length)
