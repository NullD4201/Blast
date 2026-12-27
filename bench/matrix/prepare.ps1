param([string]$Target = "run/stage13check/client2", [switch]$ProjectFeatures)
$ErrorActionPreference = "Stop"
if (Test-Path $Target) { throw "Use a new client directory" }
$src = "bench/matrix"
New-Item -ItemType Directory "$Target/src/main/java/shots", "$Target/src/main/resources/META-INF" | Out-Null
Copy-Item "$src/client/build.gradle","$src/client/settings.gradle" $Target
Copy-Item "$src/Shots.java","$src/NoCapture.java" "$Target/src/main/java/shots"
if ($ProjectFeatures) {
    Copy-Item "$src/ProjectActions.java" "$Target/src/main/java/shots"
}
Copy-Item "$src/client/neoforge.mods.toml" "$Target/src/main/resources/META-INF"
Copy-Item "$src/client/shots.mixins.json" "$Target/src/main/resources"
.\gradlew.bat -p $Target --offline --console=plain runClient
if ($LASTEXITCODE -ne 0 -or !(Test-Path "$Target/client.json")) { throw "Could not export client" }
if ($ProjectFeatures) {
    $root = Split-Path (Resolve-Path $Target) -Parent
    $mods = (Get-ChildItem "$root/D/server/mods" -Filter "*.jar").FullName -join ";"
    $cp = (Get-Content "$Target/cp.txt" -Raw).Trim() + ";" + $mods
    $argsPath = "$root/craft.args"
    [IO.File]::WriteAllText($argsPath, '-cp "' + $cp.Replace('\','/') + '"')
    javac -proc:none --release 25 -encoding UTF-8 "@$argsPath" -d "$root/craft" "$src/craft/CraftProbe.java"
    if ($LASTEXITCODE -ne 0) { throw "Could not compile CraftProbe" }
    jar cf "$root/craftprobe.jar" -C "$root/craft" . -C "$src/craft" META-INF
    if ($LASTEXITCODE -ne 0) { throw "Could not package CraftProbe" }
}
