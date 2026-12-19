param(
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Gradle = "$PSScriptRoot\gradlew.bat",
    [string]$Destination = "$PSScriptRoot\build\release",
    [string]$Version = '0.1.8',
    [switch]$ImageOnly
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
function Invoke-Checked([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed ($LASTEXITCODE)" }
}
$packager = Join-Path $Jdk 'bin\jpackage.exe'
if (!(Test-Path $packager)) { throw "Set -Jdk to an x64 OpenJDK 21 directory." }
$Destination = [IO.Path]::GetFullPath($Destination)
$build = Join-Path $PSScriptRoot 'build'
$stage = Join-Path $build 'stage'
$imageRoot = Join-Path $build ("image-"+[guid]::NewGuid())
$image = Join-Path $imageRoot 'GGGateway'
# Run Sync on every package build so previous docs and WebHost files cannot leak into it.
Invoke-Checked $Gradle @('-p',$PSScriptRoot,'stage','--rerun','--console=plain')
Invoke-Checked 'dotnet' @('build',"$PSScriptRoot\WebHost",'-c','Release')
New-Item -ItemType Directory -Force $Destination,$imageRoot,"$stage\web","$stage\docs" | Out-Null
$hostDir = "$PSScriptRoot\WebHost\bin\Release\net48"
foreach($name in 'GGWeb.exe','GGWeb.exe.config','Microsoft.Web.WebView2.Core.dll','Microsoft.Web.WebView2.WinForms.dll','WebView2Loader.dll','playground-hook.js') {
    Copy-Item -LiteralPath "$hostDir\$name" -Destination "$stage\web"
}
$assets = Get-Content "$PSScriptRoot\WebHost\obj\project.assets.json" -Raw | ConvertFrom-Json
$package = ($assets.libraries.PSObject.Properties | Where-Object Name -Like "Microsoft.Web.WebView2/*").Value.path
$packageDir = $assets.packageFolders.PSObject.Properties.Name | ForEach-Object {Join-Path $_ $package} | Where-Object {Test-Path $_} | Select-Object -First 1
Copy-Item "$packageDir\LICENSE.txt","$packageDir\NOTICE.txt" -Destination "$stage\web"
Copy-Item "$PSScriptRoot\LICENSE" -Destination "$stage\LICENSE.txt"
if(Test-Path "$PSScriptRoot\README.md") {Copy-Item "$PSScriptRoot\README.md" -Destination "$stage\Windows.md"}

Copy-Item -LiteralPath "$PSScriptRoot\CHANGELOG.md" -Destination "$stage\CHANGELOG.md"
Get-ChildItem -LiteralPath "$PSScriptRoot\docs" | Copy-Item -Destination "$stage\docs" -Recurse -Force
# Encode the application artwork as a multi-size Windows icon.
Add-Type -AssemblyName System.Drawing
$icon = "$build\GGGateway.ico"
$source = [Drawing.Image]::FromFile((Resolve-Path "$PSScriptRoot\src\main\resources\assets\AppIcon.png").Path)
$writer = [IO.BinaryWriter]::new([IO.File]::Create($icon))
try {
    $sizes = 16,32,48,64,128,256
    $writer.Write([uint16]0);$writer.Write([uint16]1);$writer.Write([uint16]$sizes.Count)
    $offset = 6 + 16*$sizes.Count
    $all = @()
    foreach($size in $sizes) {
        $bitmap = [Drawing.Bitmap]::new($source,$size,$size)
        $stream = [IO.MemoryStream]::new()
        $bitmap.Save($stream,[Drawing.Imaging.ImageFormat]::Png)
        $bytes = $stream.ToArray()
        $stream.Dispose();$bitmap.Dispose()
        $all += ,$bytes
        $writer.Write([byte]($size%256));$writer.Write([byte]($size%256));$writer.Write([uint16]0)
        $writer.Write([uint16]1);$writer.Write([uint16]32)
        $writer.Write([int]$bytes.Length);$writer.Write([int]$offset)
        $offset += $bytes.Length
    }
    foreach($bytes in $all) {$writer.Write([byte[]]$bytes)}
} finally { $writer.Dispose();$source.Dispose() }

$base = @('--name','GGGateway','--app-version',$Version,'--vendor','GGGateway','--icon',$icon)
Invoke-Checked $packager ($base + @('--type','app-image','--dest',$imageRoot,'--input',$stage,
    '--main-jar','GGGateway.jar','--main-class','com.gggateway.desktop.MainKt',
    '--java-options','-Dfile.encoding=UTF-8','--java-options',"-Dgg.version=$Version",
    '--add-modules','java.se,jdk.crypto.ec,jdk.unsupported,jdk.localedata,jdk.charsets,jdk.zipfs,jdk.crypto.mscapi'))
Set-Content "$build\last-image.txt" $image -Encoding utf8
Write-Output $image
if ($ImageOnly) { return }
Invoke-Checked $packager ($base + @('--type','exe','--app-image',$image,'--dest',$imageRoot,
    '--win-per-user-install','--win-menu','--win-shortcut','--win-dir-chooser',
    '--win-upgrade-uuid','215efe15-8947-4a0e-99f8-4d674b53d1d4'))
Copy-Item -LiteralPath "$imageRoot\GGGateway-$Version.exe" -Destination "$Destination\GGGateway-Windows-x64-Setup.exe"
Compress-Archive -LiteralPath $image -DestinationPath "$Destination\GGGateway-Windows-x64-Portable.zip" -Force
Get-FileHash -LiteralPath "$Destination\GGGateway-Windows-x64-Portable.zip","$Destination\GGGateway-Windows-x64-Setup.exe" | ForEach-Object {
    "$($_.Hash)  $([IO.Path]::GetFileName($_.Path))"
} | Set-Content "$Destination\SHA256SUMS.txt" -Encoding ascii
