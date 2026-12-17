param(
    [int]$TimeoutMinutes = 9
)
$ErrorActionPreference = "Continue"
$adb = "C:\Users\NeTLA\platform-tools\adb.exe"
$apk = "C:\Users\NeTLA\BatteryMonitor\app\build\outputs\apk\debug\app-debug.apk"
$pkg = "com.batterymonitor.hyper"

if (-not (Test-Path $apk)) { Write-Output "ERROR: APK not found: $apk"; exit 1 }
if (-not (Test-Path $adb)) { Write-Output "ERROR: adb not found: $adb"; exit 1 }

$deadline = (Get-Date).AddMinutes($TimeoutMinutes)
$serial = $null
$lastState = ""

while ((Get-Date) -lt $deadline) {
    $out = (& $adb devices 2>&1 | Out-String)
    $found = @()
    foreach ($raw in ($out -split "`r?`n")) {
        $line = $raw.Trim()
        if ($line -match "^(\S+)\s+(device|unauthorized|offline|recovery|sideload|no permissions.*)$") {
            $found += ,@($Matches[1], $Matches[2])
        }
    }
    $auth = $found | Where-Object { $_[1] -eq "device" } | Select-Object -First 1
    if ($null -ne $auth) { $serial = $auth[0]; break }
    $st = if ($found.Count -gt 0) { ($found | ForEach-Object { "$($_[0]):$($_[1])" }) -join ", " } else { "no device" }
    if ($st -ne $lastState) {
        Write-Output ("[{0:HH:mm:ss}] adb state: {1}" -f (Get-Date), $st)
        $lastState = $st
    }
    Start-Sleep -Seconds 2
}

if (-not $serial) {
    Write-Output "TIMEOUT: phone was not connected/authorized within $TimeoutMinutes min"
    exit 2
}

Write-Output ("[{0:HH:mm:ss}] DEVICE FOUND: {1}" -f (Get-Date), $serial)
Write-Output ("[{0:HH:mm:ss}] Installing APK..." -f (Get-Date))
$install = (& $adb -s $serial install -r -d $apk 2>&1 | Out-String).Trim()
Write-Output ("INSTALL => " + ($install -replace "`r?`n", " | "))
if ($install -notmatch "Success") {
    Write-Output "INSTALL FAILED"
    exit 3
}

$cmds = @(
    "pm grant $pkg android.permission.DUMP",
    "appops set $pkg GET_USAGE_STATS allow",
    "pm grant $pkg android.permission.PACKAGE_USAGE_STATS",
    "pm grant $pkg android.permission.READ_PHONE_STATE",
    "pm grant $pkg android.permission.POST_NOTIFICATIONS",
    "dumpsys deviceidle whitelist +$pkg"
)
foreach ($c in $cmds) {
    $r = (& $adb -s $serial shell $c 2>&1 | Out-String).Trim()
    Write-Output ("CMD [$c] => " + ($r -replace "`r?`n", " | "))
}

$r = (& $adb -s $serial shell am start -n "$pkg/.MainActivity" 2>&1 | Out-String).Trim()
Write-Output ("START APP => " + ($r -replace "`r?`n", " | "))
Write-Output ("[{0:HH:mm:ss}] DONE" -f (Get-Date))
