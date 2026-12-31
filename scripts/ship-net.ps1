# Ships the trainer's champion: puts it in the jar as the shipped net, builds
# (with every test) and installs the jar in the mods folder. No git.
# Runs by itself whenever training ends, however it ends:
#   - train.ps1 starts "ship-net -WaitPid <trainer>" next to every trainer, so
#     stoptrain, -Until, a crash or a killed process all ship right after;
#   - a reboot (Windows Update) kills both, so the Startup folder's
#     BeastShipNet.cmd runs it at the next logon.
# It only ships when trainer\ship-pending exists (written at every training
# start) and no trainer is running. Log: trainer\ship.log, everything Gradle
# printed: trainer\ship-build.log.
# It builds in its own copy of the project (build-copy.ps1). If your unfinished
# edits don't build, it ships the net with the last commit instead, and the repo
# only gets the new net once every test has passed with it.
param(
	[int]$WaitPid = 0
)

# not "Stop": PowerShell 5.1 turns a native program's stderr (gradle, java)
# into errors, which killed the first ship; exit codes are checked instead
$ErrorActionPreference = "Continue"
$Repo = Split-Path -Parent $PSScriptRoot
# $Neural and $Mods
. "$PSScriptRoot\game-folder.ps1"
# $BuildCopy
. "$PSScriptRoot\build-copy.ps1"
$Dir = Join-Path $Neural "trainer"
$Pending = Join-Path $Dir "ship-pending"
$ShipLog = Join-Path $Dir "ship.log"
$BuildLog = Join-Path $Dir "ship-build.log"
$PidFile = Join-Path $Dir "pid"
$AssetPath = "src\main\resources\assets\wurst\neural\aimassist_pvp.bin"

function Note([string]$m) {
	New-Item -ItemType Directory -Force $Dir | Out-Null
	Add-Content $ShipLog "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $m"
}

function Trainer-Running {
	if (-not (Test-Path $PidFile)) { return $false }
	$p = Get-Process -Id ([int](Get-Content $PidFile -Raw)) -ErrorAction SilentlyContinue
	return [bool]($p -and $p.ProcessName -like "java*")
}

# same test as train.ps1: Minecraft holds the installed jar open
function Test-MinecraftRunning {
	if (Get-Process | Where-Object { $_.MainWindowTitle -match "^Minecraft\*? \d" }) { return $true }
	$game = Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
		Where-Object {
			$_.CommandLine -match "net\.minecraft\.client\.main\.Main|KnotClient|net\.fabricmc\.loader\.impl\.launch|minecraft\.launcher\.brand|prismlauncher|multimc" -and
			$_.CommandLine -notmatch "beast-trainer"
		}
	return [bool]$game
}

function Find-Java {
	if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { return "$env:JAVA_HOME\bin\java.exe" }
	$java = Get-Command java.exe -ErrorAction SilentlyContinue
	if ($java) { return $java.Source }
	throw "No Java found (needs Java 25: set JAVA_HOME or put it on PATH)."
}

function Get-JarVersion([string]$name) {
	return [version]($name -replace '^Beast-Client-v([\d.]+).*', '$1')
}

function Get-ModVersion([string]$root) {
	$line = Select-String -Path "$root\gradle.properties" -Pattern '^mod_version=v([\d.]+)' | Select-Object -First 1
	return [version]$line.Matches[0].Groups[1].Value
}

# The repo's gradle.properties and net, now that this jar has them. Not over a
# version you have built since, nor over a net of another format or one that
# was changed meanwhile.
function Update-Repo($assetBefore) {
	$built = Get-ModVersion $BuildCopy
	if ((Get-ModVersion $Repo) -lt $built) {
		$file = "$Repo\gradle.properties"
		$text = [IO.File]::ReadAllText($file) -replace '(?m)^mod_version=v[\d.]+', "mod_version=v$built"
		[IO.File]::WriteAllText($file, $text)
	}
	if ((Test-SameFormat) -and (Get-FileHash "$Repo\$AssetPath").Hash -eq $assetBefore) {
		Copy-Item "$BuildCopy\$AssetPath" "$Repo\$AssetPath" -Force
	} else { Note "  (the repo's own net was changed meanwhile: left as it is)" }
}

# Whether the copy's net and the repo's have the same inputs and layers
function Test-SameFormat {
	$a = [IO.File]::ReadAllBytes("$BuildCopy\$AssetPath")
	$b = [IO.File]::ReadAllBytes("$Repo\$AssetPath")
	return $a.Length -eq $b.Length -and [BitConverter]::ToString($a, 0, 8) -eq [BitConverter]::ToString($b, 0, 8)
}

# Builds the champion into a jar: its file, "nothing" (no new champion) or
# $null (it didn't build; the log says why)
function Build-Ship([switch]$LastCommit) {
	Sync-BuildCopy -LastCommit:$LastCommit
	if ($LastCommit) {
		# (the version numbers go on from the ones already used)
		$v = Get-ModVersion $Repo
		$file = "$BuildCopy\gradle.properties"
		[IO.File]::WriteAllText($file, ([IO.File]::ReadAllText($file) -replace '(?m)^mod_version=v[\d.]+', "mod_version=v$v"))
		# the net that the champion was trained from, usually newer than the
		# commit: with another one the export finds no champion
		if (Test-SameFormat) { Copy-Item "$Repo\$AssetPath" "$BuildCopy\$AssetPath" -Force }
	}

	# a fresh trainer jar: its export step reads the champion
	$jar = "$BuildCopy\build\neural\beast-trainer.jar"
	Remove-Item $jar -Force -ErrorAction SilentlyContinue
	if (-not (Invoke-BuildCopy "neuralTrainerJar -q -PnoAnticheat" $BuildLog)) {
		Note "  the trainer didn't build:"
		Get-BuildErrors $BuildLog | ForEach-Object { Note $_ }
		return $null
	}
	$out = & (Find-Java) --add-modules jdk.incubator.vector -cp $jar `
		net.wurstclient.hacks.aimassist.neural.NeuralTrainer export $Neural "$BuildCopy\$AssetPath" 2>&1
	$code = $LASTEXITCODE
	$said = ($out | ForEach-Object { "$_" } | Where-Object { $_ -notmatch "incubator modules" }) -join ' '
	Note "  export: $said"
	if ($code -eq 2) { return "nothing" }
	if ($code -ne 0) { Note "  export FAILED (exit $code)"; return $null }

	# (only this build's jar)
	Get-ChildItem "$BuildCopy\build\libs" -Filter "Beast-Client-*.jar" -ErrorAction SilentlyContinue | Remove-Item -Force
	if (-not (Invoke-BuildCopy "spotlessApply build -PnoAnticheat -q" $BuildLog)) {
		Note "  build FAILED:"
		Get-BuildErrors $BuildLog | ForEach-Object { Note $_ }
		return $null
	}
	return Get-ChildItem "$BuildCopy\build\libs\Beast-Client-v*.jar" |
		Where-Object { $_.Name -notmatch "sources|dev" } | Select-Object -Last 1
}

if ($WaitPid -gt 0) {
	$p = Get-Process -Id $WaitPid -ErrorAction SilentlyContinue
	if ($p) { $p.WaitForExit() }
}

# a scheduled run ended (its marker): lite takes over until the next one -
# training goes on 24/7 (user, 2026-10-31). Not after "train stop" by the
# user (that removes the marker).
$ThenLite = Join-Path $Dir "then-lite"
$script:thenLite = Test-Path $ThenLite
if ($script:thenLite) { Remove-Item $ThenLite -Force }
function Continue-Lite {
	if (-not $script:thenLite) { return }
	$script:thenLite = $false
	Note "lite until the next scheduled run"
	# its own process, not "& ... *>> log": the trainer it starts inherited
	# that output pipe, so the call only returned when lite ended - the new
	# jar waited 8 h to be installed (2026-11-03)
	$p = Start-Process powershell.exe -WindowStyle Hidden -PassThru -ArgumentList @(
		"-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$PSScriptRoot\train.ps1`"", "continue")
	$p.WaitForExit()
}

try {
if (-not (Test-Path $Pending)) { exit 0 }
if (Trainer-Running) { exit 0 }

# one ship at a time (the watcher and the logon run can meet)
$lockFile = Join-Path $Dir "ship.lock"
try { $lock = [IO.File]::Open($lockFile, "OpenOrCreate", "ReadWrite", "None") }
catch { exit 0 }
try {
	if (-not (Test-Path $Pending)) { exit 0 }

	trap { Note "  ERROR: $_"; exit 1 }
	Note "training ended - shipping"
	$copy = Enter-BuildCopy 600
	if (-not $copy) { Note "  another build has the copy for 10 min now - the next ship does it"; exit 1 }
	try {
		$assetBefore = (Get-FileHash "$Repo\$AssetPath").Hash
		$built = Build-Ship
		if (-not $built) {
			Note "  once more, with the last commit instead of the files as they are now"
			$built = Build-Ship -LastCommit
		}
		Remove-Item $Pending -Force
		if ($built -is [string]) { Note "  nothing new to ship"; exit 0 }
		if (-not $built) {
			# (the repo still has the old net, so the next ship tries again)
			Note "  not installed: neither builds (everything it printed: $BuildLog)"
			exit 1
		}
		Update-Repo $assetBefore
		# out of the copy: the next build there may start before the game closes
		$ready = Join-Path $Dir $built.Name
		Move-Item $built.FullName $ready -Force
	} finally { $copy.Close() }

	# (lite goes on meanwhile: the jar only waits for the game to close)
	Continue-Lite
	while (Test-MinecraftRunning) { Start-Sleep -Seconds 60 }
	$installed = Get-ChildItem $Mods -Filter "Beast-Client-*.jar"
	$newer = $installed | Where-Object { (Get-JarVersion $_.Name) -ge (Get-JarVersion $built.Name) }
	if ($newer) {
		Note "  $($newer[0].Name) was installed meanwhile: $($built.Name) isn't needed"
		Remove-Item $ready -Force
	} else {
		$installed | Remove-Item -Force
		Move-Item $ready $Mods
		Note "  installed $($built.Name)"
	}
} finally { $lock.Close() }
} finally {
	# however the ship went (nothing new, failed, installed)
	Continue-Lite
}
