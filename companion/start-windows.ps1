# Plug-and-play launcher for Windows. Ctrl-C stops it and unloads the model.
$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot
function Test-Python($command, $commandArgs) {
  $ErrorActionPreference = "Continue"
  if (-not (Get-Command $command -CommandType Application,ExternalScript -ErrorAction SilentlyContinue)) { return $false }
  & $command @commandArgs -c "import sys; sys.exit(sys.version_info < (3, 10))" 2>&1 | Out-Null
  return ($LASTEXITCODE -eq 0)
}

$py = $env:OPOS_GPU_LINK_PYTHON
$pyArgs = @()
if ($py) {
  if (-not (Test-Python $py $pyArgs)) {
    Write-Host "OPOS_GPU_LINK_PYTHON points to an interpreter that could not run Python 3.10 or newer: $py"
    exit 1
  }
} elseif (Test-Python "py" @("-3")) {
  $py = "py"
  $pyArgs = @("-3")
} elseif (Test-Python "python" @()) {
  $py = "python"
}
if (-not $py) {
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
& $py @pyArgs -B gpu_link_autosetup.py @extra @args
exit $LASTEXITCODE
