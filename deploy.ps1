param(
    [string]$Message = ""
)

$ErrorActionPreference = "Stop"

if (-not [string]::IsNullOrWhiteSpace($Message)) {
    git add .
    git commit -m $Message
}

$headBefore = git rev-parse HEAD
git push origin main

Start-Sleep -Seconds 5

$runId = ""
for ($i = 0; $i -lt 15; $i++) {
    $runId = gh run list --branch main --event push --limit 1 --json databaseId,headSha --jq ".[] | select(.headSha == \"$headBefore\") | .databaseId"
    if (-not [string]::IsNullOrWhiteSpace($runId)) { break }
    Start-Sleep -Seconds 2
}

if ([string]::IsNullOrWhiteSpace($runId)) {
    $runId = gh run list --branch main --limit 1 --json databaseId --jq ".[0].databaseId"
}

Write-Host "Đang theo dõi workflow run ID: $runId ..." -ForegroundColor Cyan
gh run watch $runId

$status = gh run view $runId --json conclusion --jq ".conclusion"
if ($status -ne "success") {
    throw "Workflow run $runId kết thúc với trạng thái: $status"
}

Remove-Item ".\AutoStreak-Release-APK\*" -Recurse -Force -ErrorAction SilentlyContinue
gh run download $runId --dir ".\AutoStreak-Release-APK"

$apkFile = Get-ChildItem -Path ".\AutoStreak-Release-APK" -Filter "app-release.apk" -Recurse | Select-Object -First 1
if (-not $apkFile) {
    throw "Không tìm thấy app-release.apk sau khi tải artifact."
}

Write-Host "Đang cài đặt: $($apkFile.FullName)" -ForegroundColor Yellow
adb install -r $apkFile.FullName
adb shell pm grant com.autostreak.app android.permission.WRITE_SECURE_SETTINGS 2>$null | Out-Null
adb shell dumpsys package com.autostreak.app | findstr WRITE_SECURE_SETTINGS