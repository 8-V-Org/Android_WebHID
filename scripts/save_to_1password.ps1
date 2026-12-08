$ErrorActionPreference = "Stop"

$vault = $env:OP_VAULT_ID
if ([string]::IsNullOrWhiteSpace($vault)) {
  throw "Set OP_VAULT_ID environment variable to your 1Password vault ID before running this script."
}
$saEmail = if ($env:PLAY_SA_EMAIL) { $env:PLAY_SA_EMAIL } else { "" }
$jksPath = Join-Path $HOME ".android\keystores\webhid-upload.jks"
$propsPath = Join-Path $PSScriptRoot "..\keystore.properties"

if (-not (Test-Path $propsPath)) {
  throw "keystore.properties not found at $propsPath"
}

$existing = op item list --vault $vault --format json | ConvertFrom-Json
$titles = @($existing | ForEach-Object { $_.title })

if ($titles -notcontains "WebHID Bridge Android Signing") {
  $props = @{}
  Get-Content $propsPath | ForEach-Object {
    if ($_ -match "^([^=]+)=(.*)$") { $props[$matches[1].Trim()] = $matches[2].Trim() }
  }

  $note = op item create --vault $vault `
    --category "Secure Note" `
    --title "WebHID Bridge Android Signing" `
    --tags "webhid,android,play-console" `
    "storePassword[password]=$($props['storePassword'])" `
    "keyPassword[password]=$($props['keyPassword'])" `
    "keyAlias[text]=$($props['keyAlias'])" `
    "storeFile[text]=$jksPath" `
    "packageName[text]=org.eightv.webhid" `
    "playPublisherServiceAccount[text]=$saEmail" `
    --format json | ConvertFrom-Json
  Write-Output "Created: $($note.id) | $($note.title)"
} else {
  Write-Output "Already exists: WebHID Bridge Android Signing"
}

if ((Test-Path $jksPath) -and ($titles -notcontains "WebHID Bridge Upload Keystore (webhid-upload.jks)")) {
  $jks = op document create $jksPath `
    --vault $vault `
    --title "WebHID Bridge Upload Keystore (webhid-upload.jks)" `
    --tags "webhid,android,keystore" `
    --format json | ConvertFrom-Json
  Write-Output "Created: $($jks.id) | $($jks.title)"
} elseif (Test-Path $jksPath) {
  Write-Output "Already exists: WebHID Bridge Upload Keystore (webhid-upload.jks)"
}
