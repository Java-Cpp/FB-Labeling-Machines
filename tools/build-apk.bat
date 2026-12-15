@echo off
chcp 65001 >nul
setlocal
title FB Labeling Machines - build APK without Gradle

rem ==========================================================================
rem  本机没有 Gradle 时的备用打包脚本（纯 SDK 工具链：aapt2 + javac + d8 + apksigner）
rem  用法：双击运行，或在命令行执行 tools\build-apk.bat
rem  产物：app\build\outputs\apk\debug\app-debug.apk
rem  前提：已装 JDK 17 与 Android SDK（platform 34 / build-tools 34.0.0）
rem ==========================================================================

set "JAVA_HOME=E:\Java\jdk-17"
set "SDK=E:\Android\Sdk"
set "BT=%SDK%\build-tools\34.0.0"
set "PLAT=%SDK%\platforms\android-34\android.jar"
set "PROJ=%~dp0.."
set "OUT=%PROJ%\app\build\apkbuild"
set "ZXING=%OUT%\zxing-core-3.5.3.jar"
set "KS=%PROJ%\tools\debug.keystore"

if not exist "%PLAT%" (
  echo [错误] 找不到 android.jar，请改脚本里的 SDK 路径：%PLAT%
  goto :end
)
if not exist "%KS%" (
  echo [错误] 找不到签名用的 tools\debug.keystore
  goto :end
)

if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%\gen" "%OUT%\classes" "%OUT%\dex"

echo [1/6] 编译资源 ...
"%BT%\aapt2.exe" compile --dir "%PROJ%\app\src\main\res" -o "%OUT%\res.zip" || goto :fail

echo [2/6] 生成 R.java 与资源包 ...
rem AGP 8 的 manifest 没有 package 属性，aapt2 需要，这里复制一份补上
powershell -NoProfile -Command "(Get-Content -Raw -Encoding UTF8 '%PROJ%\app\src\main\AndroidManifest.xml') -replace '<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">','<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"com.febin.header\">' | Set-Content -Encoding UTF8 '%OUT%\AndroidManifest.xml'"
"%BT%\aapt2.exe" link -o "%OUT%\base.apk" -I "%PLAT%" --manifest "%OUT%\AndroidManifest.xml" -R "%OUT%\res.zip" --java "%OUT%\gen" --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0.0 --auto-add-overlay || goto :fail

echo [3/6] 准备 ZXing（首次需要联网下载）...
if not exist "%ZXING%" (
  powershell -NoProfile -Command "Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar' -OutFile '%ZXING%'"
)

echo [4/6] 编译 Java ...
"%JAVA_HOME%\bin\javac" -nowarn -encoding UTF-8 -d "%OUT%\classes" -classpath "%PLAT%;%ZXING%" "%OUT%\gen\com\febin\header\R.java" "%PROJ%\app\src\main\java\com\febin\header\*.java" || goto :fail

echo [5/6] 转 dex ...
for /r "%OUT%\classes" %%f in (*.class) do echo "%%f" >> "%OUT%\classes.txt"
"%BT%\d8.bat" --lib "%PLAT%" --min-api 26 --output "%OUT%\dex" --file "%OUT%\classes.txt" "%ZXING%" || goto :fail

echo [6/6] 打包并签名 ...
copy /y "%OUT%\base.apk" "%OUT%\unsigned.apk" >nul
pushd "%OUT%\dex"
"%JAVA_HOME%\bin\jar" uf "%OUT%\unsigned.apk" classes.dex || goto :fail
popd
"%BT%\zipalign.exe" -f 4 "%OUT%\unsigned.apk" "%OUT%\aligned.apk" || goto :fail
"%BT%\apksigner.bat" sign --ks "%KS%" --ks-pass pass:android --key-pass pass:android --out "%OUT%\app-debug.apk" "%OUT%\aligned.apk" || goto :fail

if not exist "%PROJ%\app\build\outputs\apk\debug" mkdir "%PROJ%\app\build\outputs\apk\debug"
copy /y "%OUT%\app-debug.apk" "%PROJ%\app\build\outputs\apk\debug\app-debug.apk" >nul

echo.
echo 构建成功：%PROJ%\app\build\outputs\apk\debug\app-debug.apk
echo 安装到手机：tools\install-to-phone.bat
goto :end

:fail
echo.
echo [失败] 上一步出错了，看上面的报错信息。

:end
echo.
pause
