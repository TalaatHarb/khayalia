<#
.SYNOPSIS
    Builds the Windows portable zip: a jpackage app image (bundled Java runtime) around the
    client + embedded local-server desktop jar.
.EXAMPLE
    .\.github\scripts\package-windows-portable.ps1 -Version 0.1.0 -DesktopJar khayalia-desktop\target\khayalia-desktop-0.1.0.jar
#>
param(
    [Parameter(Mandatory)] [string] $Version,
    [Parameter(Mandatory)] [string] $DesktopJar,
    [string] $OutputDirectory = 'target\release'
)
$ErrorActionPreference = 'Stop'

$appName = 'KhayaliaStudio'
$appVersion = [regex]::Match($Version, '^\d+(\.\d+){0,2}').Value
if (-not $appVersion) { throw "Version must start with a number for jpackage: $Version" }
if (-not (Test-Path $DesktopJar -PathType Leaf)) { throw "Desktop jar not found: $DesktopJar" }

$work = Join-Path $OutputDirectory 'windows-portable'
$staging = Join-Path $work 'input'
$images = Join-Path $work 'image'
Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $staging, $images | Out-Null
Copy-Item $DesktopJar (Join-Path $staging 'khayalia-desktop.jar')

# Keep java.exe in the runtime (no --strip-native-commands): the desktop starts its embedded local server with it.
jpackage --type app-image --input $staging --main-jar khayalia-desktop.jar --name $appName `
    --app-version $appVersion --vendor 'Talaat Harb' --description 'Khayalia Creative Production Studio' `
    --java-options '--enable-native-access=ALL-UNNAMED' `
    --jlink-options '--strip-debug --no-man-pages --no-header-files' --dest $images
if ($LASTEXITCODE -ne 0) { throw "jpackage failed with exit code $LASTEXITCODE" }

$app = Join-Path $images $appName
foreach ($required in "$appName.exe", 'runtime\bin\java.exe') {
    if (-not (Test-Path (Join-Path $app $required))) { throw "Packaged image is missing $required" }
}

@"
Khayalia Studio $Version - Windows portable

Run $appName.exe. The desktop starts its own loopback server on 127.0.0.1:8780 and stores
projects, media assets, the server log and a generated local API token in %USERPROFILE%\.khayalia
(override with --khayalia.data-dir=<dir>).

To connect to a remote server instead:
  $appName.exe --khayalia.server-url=https://studio.example.com --khayalia.api-token=<token>

No Java installation is required.
"@ | Set-Content -Encoding utf8 (Join-Path $app 'README.txt')

$zip = Join-Path $OutputDirectory "khayalia-$Version-windows-portable.zip"
Remove-Item $zip -ErrorAction SilentlyContinue
Compress-Archive -Path $app -DestinationPath $zip
Write-Host "Created $zip"
if ($env:GITHUB_OUTPUT) { "zip=$zip" | Out-File -FilePath $env:GITHUB_OUTPUT -Append -Encoding utf8 }
