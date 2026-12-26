param([string]$Target = "run/stage13check/client2")
$ErrorActionPreference = "Stop"
if (Test-Path $Target) { throw "Use a new client directory" }
$src = "bench/matrix"
New-Item -ItemType Directory "$Target/src/main/java/shots", "$Target/src/main/resources/META-INF" | Out-Null
Copy-Item "$src/client/build.gradle","$src/client/settings.gradle" $Target
Copy-Item "$src/Shots.java","$src/NoCapture.java" "$Target/src/main/java/shots"
Copy-Item "$src/client/neoforge.mods.toml" "$Target/src/main/resources/META-INF"
Copy-Item "$src/client/shots.mixins.json" "$Target/src/main/resources"
.\gradlew.bat -p $Target --offline --console=plain runClient
if ($LASTEXITCODE -ne 0 -or !(Test-Path "$Target/client.json")) { throw "Could not export client" }
