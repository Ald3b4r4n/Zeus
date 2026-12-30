#Requires -Version 7
<#
.SYNOPSIS
  Compila o item "Enviar com Zeus" do Explorador e monta o pacote assinado do menu do Windows 11.

  O resultado vai para desktop\src\main\resources\explorer e fica no Git: a compilação normal do Zeus
  não depende deste script. Rode só quando mudar algo nesta pasta (e suba a Version do manifesto).

  Requisitos: Visual Studio Build Tools (C++) e Windows SDK. A chave de assinatura fica no Windows de
  quem publica (Cert:\CurrentUser\My, CN=Zeus) e não sai de lá. Sem ela o script cria outra, e cada PC
  com o Zeus precisa autorizar o menu mais uma vez.
#>
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$root = Split-Path (Split-Path $here)
$out = Join-Path $root 'desktop\src\main\resources\explorer'
$work = Join-Path $root 'desktop\build\winshell'

$vs = & "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vs) { throw 'Visual Studio Build Tools com C++ não encontrado.' }
$sdk = Get-ChildItem "${env:ProgramFiles(x86)}\Windows Kits\10\bin" -Directory -Filter '10.*' |
    Where-Object { Test-Path (Join-Path $_ 'x64\makeappx.exe') } | Sort-Object { [version]$_.Name } | Select-Object -Last 1
if (-not $sdk) { throw 'Windows SDK (makeappx.exe) não encontrado.' }
$tools = Join-Path $sdk.FullName 'x64'

if (Test-Path $work) { Remove-Item $work -Recurse -Force }
$stage = New-Item -ItemType Directory (Join-Path $work 'pacote\Assets') -Force | ForEach-Object { $_.Parent.FullName }
New-Item -ItemType Directory $out -Force | Out-Null

# DLL. /MT: não depende do Visual C++ instalado no PC de quem usa.
$build = @"
@call "$vs\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
cl /nologo /std:c++17 /utf-8 /DUNICODE /D_UNICODE /O1 /MT /EHsc /W4 /WX /LD "$here\ZeusShell.cpp" /Fo"$work\\" /Fe"$work\ZeusShell.dll" /link /DEF:"$here\ZeusShell.def" /Brepro ole32.lib shell32.lib shlwapi.lib advapi32.lib user32.lib runtimeobject.lib
"@
$cmd = Join-Path $work 'compilar.cmd'
Set-Content $cmd $build -Encoding oem
& cmd.exe /c $cmd
if ($LASTEXITCODE -ne 0) { throw 'Falha ao compilar a ZeusShell.dll.' }

# Ícones do pacote.
Add-Type -AssemblyName System.Drawing
$logo = [System.Drawing.Image]::FromFile((Join-Path $root 'art\zeus.png'))
foreach ($icon in @{ 'StoreLogo.png' = 50; 'Square44x44Logo.png' = 44; 'Square150x150Logo.png' = 150 }.GetEnumerator()) {
    $bitmap = New-Object System.Drawing.Bitmap $icon.Value, $icon.Value
    $canvas = [System.Drawing.Graphics]::FromImage($bitmap)
    $canvas.InterpolationMode = 'HighQualityBicubic'
    $canvas.DrawImage($logo, 0, 0, $icon.Value, $icon.Value)
    $bitmap.Save((Join-Path $stage "Assets\$($icon.Key)"), [System.Drawing.Imaging.ImageFormat]::Png)
    $canvas.Dispose(); $bitmap.Dispose()
}
$logo.Dispose()

# Pacote. /nv: o makeappx procuraria aqui o Zeus.exe e a DLL, que ficam fora do pacote.
Copy-Item (Join-Path $here 'AppxManifest.xml') $stage
$msix = Join-Path $work 'ZeusMenu.msix'
& "$tools\makeappx.exe" pack /o /nv /d $stage /p $msix | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Falha no makeappx.' }

$key = Get-ChildItem Cert:\CurrentUser\My | Where-Object { $_.Subject -eq 'CN=Zeus' -and $_.HasPrivateKey } | Sort-Object NotAfter | Select-Object -Last 1
if (-not $key) {
    $key = New-SelfSignedCertificate -Type Custom -Subject 'CN=Zeus' -FriendlyName 'Zeus: menu do Explorador' -KeyUsage DigitalSignature `
        -KeyExportPolicy NonExportable -CertStoreLocation Cert:\CurrentUser\My -NotAfter (Get-Date).AddYears(30) `
        -TextExtension '2.5.29.37={text}1.3.6.1.5.5.7.3.3', '2.5.29.19={text}'
    Write-Host "Chave de assinatura criada: $($key.Thumbprint)" -ForegroundColor Yellow
}
& "$tools\signtool.exe" sign /q /fd SHA256 /sha1 $key.Thumbprint /s My $msix
if ($LASTEXITCODE -ne 0) { throw 'Falha ao assinar o pacote.' }

Copy-Item (Join-Path $work 'ZeusShell.dll'), $msix $out
Export-Certificate -Cert $key -FilePath (Join-Path $out 'zeus.cer') | Out-Null
Remove-Item $work -Recurse -Force
Get-ChildItem $out | Format-Table Name, Length
