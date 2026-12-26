# Stage 13-2 runs only on copies of stopped, synthetic stage 13 servers.
$ErrorActionPreference = "Stop"
if (!$env:BLAST_MATRIX_ROOT) { throw "Set BLAST_MATRIX_ROOT to a new local test folder" }
$base = $env:BLAST_MATRIX_ROOT
$dest = "$base/F/server/plugins"
if (!(Test-Path "$dest/PlacementProbe.jar") -or (Test-Path "$dest/SnapshotProbe.jar")) {
    throw "Expected an unused F fixture"
}
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$base/snapshot" bench/matrix/probe/SnapshotProbe.java
if ($LASTEXITCODE) { throw "javac" }
(Get-Content bench/matrix/probe/plugin.yml -Raw).Replace("PlacementProbe","SnapshotProbe") |
    Set-Content "$base/snapshot/plugin.yml" -Encoding ascii
jar cf "$dest/SnapshotProbe.jar" -C "$base/snapshot" .
if ($LASTEXITCODE) { throw "jar" }
