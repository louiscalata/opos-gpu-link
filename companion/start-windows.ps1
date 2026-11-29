# Plug-and-play launcher for Windows. Ctrl-C stops it and unloads the model.
$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot
function Find-Python($command, $commandArgs, $showFailure = $false) {
  $ErrorActionPreference = "Continue"
  if ($command -match '[/\\]') {
    $file = Get-Item -LiteralPath $command -ErrorAction SilentlyContinue
    if ($file -is [System.IO.FileInfo]) { $candidate = $file.FullName }
  } else {
    $candidate = Get-Command $command -CommandType Application,ExternalScript -ErrorAction SilentlyContinue
  }
  if (-not $candidate) { return }
  $global:LASTEXITCODE = 0
  $output = & $candidate @commandArgs -c "import sys; sys.exit(sys.version_info < (3, 10))" 2>&1
  if ($? -and $LASTEXITCODE -eq 0) { return $candidate }
  if ($showFailure) { $output | ForEach-Object { Write-Host $_ } }
}

$override = $env:OPOS_GPU_LINK_PYTHON
$pyArgs = @()
if ($override) {
  $python = Find-Python $override $pyArgs $true
  if (-not $python) {
    Write-Host "OPOS_GPU_LINK_PYTHON must run Python 3.10 or newer. Check $override."
    exit 1
  }
} else {
  $python = Find-Python "py" @("-3")
  if ($python) {
    $pyArgs = @("-3")
  } else {
    $python = Find-Python "python" @()
  }
}
if (-not $python) {
  Write-Host "GPU Link needs Python 3.10 or newer."
  Write-Host "Install it with:  winget install Python.Python.3.12   (or from https://www.python.org/downloads/)"
  exit 1
}
# Show-day default: --offline (no downloads). --prefetch is the at-home way to fetch.
$extra = @()
$hasPrefetch = $false
$hasOffline = $false
foreach ($a in $args) {
  if ($a -eq "--prefetch") { $hasPrefetch = $true }
  if ($a -eq "--offline" -or $a -eq "--no-download") { $hasOffline = $true }
}
if (-not $hasPrefetch -and -not $hasOffline) { $extra = @("--offline") }
& $python @pyArgs -B gpu_link_autosetup.py @extra @args
exit $LASTEXITCODE
