$ErrorActionPreference = "Stop"
$base = "run/stage13check"
$dest = "$base/F/server"
if (Test-Path $dest) { throw "Expected a fresh F directory" }
New-Item -ItemType Directory "$dest/plugins" | Out-Null
Copy-Item "$base/A20/server/libraries" $dest -Recurse
foreach ($item in "eula.txt","ops.json","whitelist.json") {
    Copy-Item "$base/A20/server/$item" $dest
}
Copy-Item "$base/B/server/plugins/CoreProtect-CE-25.0.jar" "$dest/plugins"
(Get-Content "$base/A20/server/server.properties" -Raw).Replace("server-port=29301","server-port=29306") |
    Set-Content "$dest/server.properties" -Encoding ascii
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$base/probe" bench/matrix/probe/PlacementProbe.java
if ($LASTEXITCODE) { throw "javac" }
Copy-Item bench/matrix/probe/plugin.yml "$base/probe"
jar cf "$dest/plugins/PlacementProbe.jar" -C "$base/probe" .
if ($LASTEXITCODE) { throw "jar" }
