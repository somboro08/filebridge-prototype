param(
    [int]$Port = 47821,
    [string]$RuleName = "FileBridge (TCP $Port)"
)

$ErrorActionPreference = "Stop"

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Lancez ce script depuis un terminal PowerShell en administrateur."
}

if (Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue) {
    Write-Host "La regle existe deja : $RuleName" -ForegroundColor Yellow
}
else {
    New-NetFirewallRule `
        -DisplayName $RuleName `
        -Direction Inbound `
        -Protocol TCP `
        -LocalPort $Port `
        -Action Allow `
        -Profile Private | Out-Null
    Write-Host "Regle pare-feu ajoutee : TCP $Port (profil prive)" -ForegroundColor Green
}
