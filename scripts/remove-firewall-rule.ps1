param(
    [string]$RuleName = "FileBridge (TCP 47821)"
)

$ErrorActionPreference = "Stop"

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Lancez ce script depuis un terminal PowerShell en administrateur."
}

if (Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue) {
    Remove-NetFirewallRule -DisplayName $RuleName
    Write-Host "Regle pare-feu supprimee : $RuleName" -ForegroundColor Green
}
else {
    Write-Host "Aucune regle nommee : $RuleName" -ForegroundColor Yellow
}
