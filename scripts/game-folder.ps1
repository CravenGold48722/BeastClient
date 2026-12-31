# Where the Minecraft you play with is (OneClient since 2026-11-29). train.ps1
# and ship-net.ps1 both take it from here: when only one of them was changed,
# the trainer kept learning from the old .minecraft's fights and nothing it
# learned was shipped (2026-12-25 to 12-31). Playing from somewhere else: change
# it here, only here.
$Minecraft = Join-Path $env:APPDATA "Polyfrost\OneClient\.minecraft"
$Mods = Join-Path $Minecraft "mods\26.1.2 Fabric"
# the recorded fights, the opponents, the champion; the trainer's own files are
# in its "trainer" folder
$Neural = Join-Path $Minecraft "wurst\neural"
