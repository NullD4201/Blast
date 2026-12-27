# Supplemental host-volume averages. Includes other applications on this volume.
param([int]$Samples = 90, [string]$Out = "run/stage15/disk.csv")
$ErrorActionPreference = "Stop"
if (Test-Path $Out) { throw "Use a new output file" }
$volume = (Get-Item "run/stage15").PSDrive.Name + ":"
function Read-BenchDisk {
    Get-CimInstance Win32_PerfRawData_PerfDisk_LogicalDisk -Filter "Name='$volume'"
}
function Measure-BenchDelay($old, $new, $field) {
    $base = $field + "_Base"
    $count = [long]$new.$base - $old.$base
    if ($count -gt 0) {
        [Math]::Round(1000.0 * ([long]$new.$field - $old.$field) / $new.Frequency_PerfTime / $count, 4)
    }
}
$prev = Read-BenchDisk
foreach ($i in 1..$Samples) {
    Start-Sleep -Seconds 10
    $next = Read-BenchDisk
    $recent = Get-ChildItem "run/stage15/*/gc.log" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    [pscustomobject]@{
        sample = $i
        latest_gc = $recent.Directory.Name
        read_ms = Measure-BenchDelay $prev $next "AvgDisksecPerRead"
        write_ms = Measure-BenchDelay $prev $next "AvgDisksecPerWrite"
    } | Export-Csv -NoTypeInformation -Append -Path $Out
    $prev = $next
}
