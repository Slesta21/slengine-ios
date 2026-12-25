# Creates the secret signing key of the Slengine app. Run it ONCE, on your own Windows PC:
#   right-click this file -> "Run with PowerShell"
# It saves the key to Documents\Slengine-Schluessel and copies the text for the GitHub secret to the clipboard.
# Nothing is sent anywhere. Never put the folder or the text into a repository, a chat or a screenshot.
param([string]$Folder = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'Slengine-Schluessel'), [switch]$Test)
$ErrorActionPreference = 'Stop'

$pfx = Join-Path $Folder 'slengine.p12'
$txt = Join-Path $Folder 'github-secret.txt'
if (Test-Path $pfx) {
    Write-Host "Es gibt schon einen Schluessel in $Folder. Er wird nicht ueberschrieben." -ForegroundColor Yellow
    if (-not $Test) { Get-Content $txt -Raw | Set-Clipboard; Write-Host 'Der Text fuer GitHub ist wieder in der Zwischenablage.'; Read-Host 'Enter zum Schliessen' }
    exit 0
}
New-Item -ItemType Directory -Force $Folder | Out-Null

$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$password = -join ($bytes | ForEach-Object { '{0:x2}' -f $_ })

$cert = New-SelfSignedCertificate -Subject 'CN=Slengine' -KeyAlgorithm RSA -KeyLength 4096 -HashAlgorithm SHA256 `
    -KeyExportPolicy Exportable -KeyUsage DigitalSignature -Type Custom -CertStoreLocation 'Cert:\CurrentUser\My' -NotAfter (Get-Date).AddYears(50)
try {
    Export-PfxCertificate -Cert $cert -FilePath $pfx -Password (ConvertTo-SecureString $password -AsPlainText -Force) | Out-Null
} finally {
    Remove-Item "Cert:\CurrentUser\My\$($cert.Thumbprint)" -DeleteKey
}
$secret = $password + ':' + [Convert]::ToBase64String([IO.File]::ReadAllBytes($pfx))
[IO.File]::WriteAllText($txt, $secret)

if ($Test) { exit 0 }
Set-Clipboard $secret
Write-Host ''
Write-Host 'Fertig. Der Text fuer GitHub ist in der Zwischenablage.' -ForegroundColor Green
Write-Host '1. Die Seite, die gleich aufgeht: Name  ANDROID_KEY , dann ins Feld Secret einfuegen (Strg+V), Add secret.'
Write-Host "2. Den Ordner $Folder auf einen USB-Stick kopieren. Ohne ihn gibt es nie wieder ein Update."
Read-Host 'Enter oeffnet GitHub'
Start-Process 'https://github.com/Slesta21/slengine-ios/settings/secrets/actions/new'
