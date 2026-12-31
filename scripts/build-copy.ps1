# The automatic builds' own copy of this project (ship-net.ps1, train.ps1): in
# the repo itself they ran at the same moment as each other, as Claude's builds
# or as the ones you start, and overwrote each other's classes ("100 errors" for
# code that was fine, 2026-12-31), or they caught a file in the middle of an edit.
# Gradle doesn't stop two builds of one folder from doing that.
# Only what changed is copied, so a build there is as quick as here; the first
# one takes a few minutes. Deleting the folder is fine, it's made again.
# Needs $Repo.
$BuildCopy = Join-Path $env:LOCALAPPDATA "BeastClient\build-copy"

# The copy for this script alone, or $null if another one still has it after
# that many seconds. Close() what this returns when done.
function Enter-BuildCopy([int]$WaitSeconds) {
	New-Item -ItemType Directory -Force $BuildCopy | Out-Null
	$end = (Get-Date).AddSeconds($WaitSeconds)
	while ($true) {
		try { return [IO.File]::Open("$BuildCopy.lock", "OpenOrCreate", "ReadWrite", "None") }
		catch {
			if ((Get-Date) -ge $end) { return $null }
			Start-Sleep -Seconds 2
		}
	}
}

# Brings the copy up to date with the repo as it is now, or as it was at the
# last commit. The copy keeps its own build and .gradle folders.
function Sync-BuildCopy([switch]$LastCommit) {
	$from = $Repo
	if ($LastCommit) {
		$from = "$BuildCopy.commit"
		if (Test-Path $from) { Remove-Item $from -Recurse -Force }
		New-Item -ItemType Directory -Force $from | Out-Null
		& git -C $Repo archive -o "$from.tar" HEAD
		if ($LASTEXITCODE -ne 0) { throw "Couldn't get the last commit (git archive: $LASTEXITCODE)" }
		# (Expand-Archive took 90 s for this, Windows' tar takes a few)
		& "$env:SystemRoot\System32\tar.exe" -xf "$from.tar" -C $from
		if ($LASTEXITCODE -ne 0) { throw "Couldn't unpack the last commit (tar: $LASTEXITCODE)" }
		Remove-Item "$from.tar" -Force
	}
	# (named on both sides: left out here, and not deleted there)
	$skip = foreach ($d in ".git", ".gradle", ".claude", "build", "bin", "out", "run", "logs", "mods", "trainer") {
		Join-Path $from $d
		Join-Path $BuildCopy $d
	}
	& robocopy $from $BuildCopy /MIR /XD $skip /XJ /R:2 /W:1 /NFL /NDL /NJH /NJS /NP | Out-Null
	# 0-7: copied, nothing to copy, extra files; 8 and up: something failed
	if ($LASTEXITCODE -ge 8) { throw "Couldn't copy the project to $BuildCopy (robocopy: $LASTEXITCODE)" }
	$global:LASTEXITCODE = 0
	if ($LastCommit) { Remove-Item $from -Recurse -Force }
}

# Runs Gradle in the copy, below everything else you do. Returns whether it
# worked; everything it printed is in $LogFile (cmd writes it: PowerShell 5.1
# turned Gradle's warnings into errors and the log into UTF-16).
function Invoke-BuildCopy([string]$GradleArgs, [string]$LogFile) {
	# its own process, not "& cmd": the Gradle daemon it starts inherited the
	# pipe this function's result is read from, so the call only came back when
	# the daemon ended, hours later (WaitForExit, not -Wait: that waits for the
	# daemon too)
	$p = Start-Process cmd.exe -WindowStyle Hidden -PassThru -WorkingDirectory $BuildCopy -ArgumentList `
		"/d /s /c `".\gradlew.bat $GradleArgs --priority low > `"$LogFile`" 2>&1`""
	# (without a look at Handle, ExitCode stays empty)
	$null = $p.Handle
	$p.WaitForExit()
	return $p.ExitCode -eq 0
}

# The lines of that log that say what went wrong
function Get-BuildErrors([string]$LogFile) {
	Get-Content $LogFile -ErrorAction SilentlyContinue |
		Where-Object { $_ -match " > .+ FAILED|AssertionFailedError|tests completed|: error: |^\* What went wrong|^> |^Execution failed|OutOfMemory" -and $_ -notmatch "^> (Run with|Get more help)" } |
		Select-Object -First 25 | ForEach-Object { "    " + $_.Trim() }
}
