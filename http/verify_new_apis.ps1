param(
    [string]$Base = "http://localhost:8081",
    [Parameter(Mandatory = $true)][string]$User,
    [Parameter(Mandatory = $true)][string]$Pass
)

$ErrorActionPreference = "Continue"
$script:passCount = 0
$script:failCount = 0

function FixText($s) {
    # PowerShell 5.1 会把 UTF-8 响应按 Latin-1 解码，这里转回来
    if (-not $s) { return $s }
    $bytes = [System.Text.Encoding]::GetEncoding(28591).GetBytes($s)
    return [System.Text.Encoding]::UTF8.GetString($bytes)
}

function Say($ok, $name, $detail) {
    if ($ok) {
        $script:passCount++
        Write-Host ("[PASS] " + $name) -ForegroundColor Green
    } else {
        $script:failCount++
        Write-Host ("[FAIL] " + $name + " -> " + $detail) -ForegroundColor Red
    }
}

function CallApi($method, $path, $token, $form) {
    $headers = @{}
    if ($token) { $headers["Authorization"] = "Bearer $token" }

    $p = @{
        Uri             = $Base + $path
        Method          = $method
        Headers         = $headers
        UseBasicParsing = $true
        TimeoutSec      = 30
    }
    if ($form) {
        $p["Body"] = $form
        $p["ContentType"] = "application/x-www-form-urlencoded"
    }

    try {
        $r = Invoke-WebRequest @p
        $text = FixText $r.Content
        $j = $text | ConvertFrom-Json
        return [pscustomobject]@{ code = $j.code; msg = $j.msg; text = $text }
    } catch {
        $text = ""
        if ($_.ErrorDetails) { $text = FixText $_.ErrorDetails.Message }
        $httpStatus = 0
        try { $httpStatus = [int]$_.Exception.Response.StatusCode } catch { }
        $j = $null
        try { $j = $text | ConvertFrom-Json } catch { }
        $c = $null
        $m = $null
        if ($j) { $c = $j.code; $m = $j.msg }
        if (-not $m) {
            $snippet = ""
            if ($text) { $snippet = $text.Substring(0, [Math]::Min(120, $text.Length)) }
            $m = "HTTP " + $httpStatus + " " + $snippet
            if ($httpStatus -eq 404 -or $httpStatus -eq 405) {
                $m = $m + " (route not registered? restart Spring Boot)"
            }
        }
        return [pscustomobject]@{ code = $c; msg = $m; text = $text; http = $httpStatus }
    }
}

Write-Host "=== 0. login ===" -ForegroundColor Cyan
$body = @{ username = $User; password = $Pass } | ConvertTo-Json -Compress
$login = Invoke-RestMethod -Uri ($Base + "/api/auth/login") -Method Post -ContentType "application/json" -Body $body
$token = $login.data.token
Say ($null -ne $token) "login" ("msg=" + $login.msg)
if (-not $token) { exit 1 }

Write-Host "=== 1. create temp playlist ===" -ForegroundColor Cyan
$ts = Get-Date -Format "HHmmss"
$tempName = "verify_temp_" + $ts
CallApi "POST" "/api/playlists" $token ("name=" + $tempName) | Out-Null

$list = CallApi "GET" "/api/playlists" $token $null
$listJson = $list.text | ConvertFrom-Json
$pl = $listJson.data | Where-Object { $_.name -eq $tempName } | Select-Object -First 1
Say ($null -ne $pl) "create playlist" $list.text
if (-not $pl) { Write-Host "cannot continue without playlist" -ForegroundColor Red; exit 1 }

Write-Host "=== 2. PUT update playlist ===" -ForegroundColor Cyan
$newName = "verify_renamed_" + $ts
$upd = CallApi "PUT" ("/api/playlists/" + $pl.id) $token ("name=" + $newName)
Say ($upd.code -eq 200) "PUT /api/playlists/{id}" ("code=" + $upd.code + " msg=" + $upd.msg)

Write-Host "=== 3. DELETE remove song from playlist ===" -ForegroundColor Cyan
$songs = CallApi "GET" "/api/songs?page=1&size=1" $null $null
$songsJson = $songs.text | ConvertFrom-Json
$songId = $null
if ($songsJson.data -and $songsJson.data.records) { $songId = $songsJson.data.records[0].id }
Say ($null -ne $songId) "pick test song" $songs.text

if ($songId) {
    $rm = CallApi "DELETE" ("/api/playlists/" + $pl.id + "/songs/" + $songId) $token $null
    $ok = ($rm.code -eq 200) -or ($rm.code -eq 404)
    Say $ok "DELETE /api/playlists/{pid}/songs/{sid}" ("code=" + $rm.code + " msg=" + $rm.msg)
}

Write-Host "=== 4. POST report play ===" -ForegroundColor Cyan
if ($songId) {
    $p1 = CallApi "POST" ("/api/songs/" + $songId + "/play") $null $null
    Say ($p1.code -eq 200) "POST /api/songs/{id}/play (#1)" ("code=" + $p1.code + " msg=" + $p1.msg)
    $p2 = CallApi "POST" ("/api/songs/" + $songId + "/play") $null $null
    Say ($p2.code -eq 200) "POST /api/songs/{id}/play (#2)" ("code=" + $p2.code)
    Write-Host ("check db: song id=" + $songId + " play_count should +2") -ForegroundColor Yellow
}

Write-Host "=== 5. DELETE song (safe checks) ===" -ForegroundColor Cyan
$d1 = CallApi "DELETE" "/api/songs/999999999" $token $null
Say ($d1.code -eq 404) "DELETE /api/songs/{id} not found" ("code=" + $d1.code + " msg=" + $d1.msg)

if ($songId) {
    $d2 = CallApi "DELETE" ("/api/songs/" + $songId) $null $null
    Say ($d2.code -eq 401) "DELETE /api/songs/{id} no token" ("code=" + $d2.code + " msg=" + $d2.msg)
}

Write-Host "=== 6. DELETE playlist ===" -ForegroundColor Cyan
$d3 = CallApi "DELETE" ("/api/playlists/" + $pl.id) $token $null
Say ($d3.code -eq 200) "DELETE /api/playlists/{id}" ("code=" + $d3.code + " msg=" + $d3.msg)

$d4 = CallApi "DELETE" ("/api/playlists/" + $pl.id) $token $null
Say ($d4.code -eq 404) "DELETE /api/playlists/{id} again" ("code=" + $d4.code)

Write-Host "=== result ===" -ForegroundColor Cyan
Write-Host ("pass=" + $script:passCount + " fail=" + $script:failCount)
if ($script:failCount -gt 0) { exit 1 }
