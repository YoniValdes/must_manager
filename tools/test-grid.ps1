# Prueba el detector de la red (llegadas y cortes de la corriente) en el PC, sin tablet.
$ErrorActionPreference = "Stop"
$JDK = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { "D:\Android\jdk17" }
$root = Split-Path $PSScriptRoot
$out = Join-Path $root "android\build\test-grid"
New-Item -ItemType Directory -Force $out | Out-Null
$src = "$root\android\src\com\jhonny\mustmanager"
& "$JDK\bin\javac.exe" -encoding UTF-8 -d $out "$src\GridDetector.java" "$src\Sun.java" "$root\tools\GridDetectorTest.java"
if ($LASTEXITCODE -ne 0) { exit 1 }
& "$JDK\bin\java.exe" -cp $out GridDetectorTest
exit $LASTEXITCODE
