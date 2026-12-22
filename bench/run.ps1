<#
.SYNOPSIS
  서버 jar 를 시나리오별로 반복 측정해 run/bench/results.jsonl 에 기록한다.
.EXAMPLE
  ./bench/run.ps1 -Servers 'youer=run/jars/youer.jar','paper=run/jars/paper.jar' -Scenarios R,L -Cpu 16 -Repeat 3
#>
param(
    [Parameter(Mandatory)] [string[]] $Servers,
    [string[]] $Scenarios = @('I', 'R', 'L'),
    [string[]] $Cpu = @('16'),
    [int] $Repeat = 1,
    [int] $Bots = 60,
    [int] $Seconds = 60,
    [string] $Vanilla = 'run/jars/vanilla-26.3.jar',
    [string] $JavaHome = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$java = Join-Path $JavaHome 'bin/java.exe'
$bench = Join-Path $root 'run/bench'
$libs = Join-Path $root 'run/vanilla'
if (-not (Test-Path (Join-Path $libs 'META-INF'))) {
    New-Item -ItemType Directory -Force $libs | Out-Null
    tar -xf (Join-Path $root $Vanilla) -C $libs META-INF
}
$classpath = (Get-ChildItem $libs -Recurse -Filter *.jar | ForEach-Object FullName) -join ';'
# 서버 순서를 회차마다 섞지 않고 번갈아 실행해, 시간이 지나며 생기는 온도·배경 부하의 영향을 고르게 나눈다.
foreach ($round in 1..$Repeat) {
    foreach ($cpuSet in $Cpu) {
        foreach ($scenario in $Scenarios) {
            foreach ($entry in $Servers) {
                $label, $jar = $entry -split '=', 2
                Write-Host "== $round/$Repeat $label $scenario cpu=$cpuSet"
                & $java --enable-native-access=ALL-UNNAMED -cp $classpath (Join-Path $PSScriptRoot 'BlastBench.java') `
                    "--label=$label" "--dir=$(Join-Path $bench $label)" "--jar=$(Join-Path $root $jar)" `
                    "--scenario=$scenario" "--cpu=$cpuSet" "--bots=$Bots" "--seconds=$Seconds" `
                    "--result=$(Join-Path $bench 'results.jsonl')" 2>&1 | Where-Object { "$_" -notmatch 'WARNING' } | ForEach-Object { "$_" }
                if ($LASTEXITCODE -ne 0) { Write-Host "   실패: 종료 코드 $LASTEXITCODE" }
            }
        }
    }
}
