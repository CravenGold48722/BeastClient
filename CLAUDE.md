# Beast Client — architecture reference

Written for future sessions so the folder doesn't have to be re-scraped. Everything below was
verified against the source in this repo, not recalled from upstream Wurst docs.

## Effort budget (all agents and subagents)

A high, xhigh, or max effort setting is a **ceiling, not a target**. Spend thinking where it changes the
result: being thorough means covering everything the task actually needs, checked properly - not
using up the budget. Match the depth to what the task has in it:

- **Simple / mechanical** (find a file, grep for usages, read and summarise one class, rename,
  move a jar, run a build, a one-line fix whose cause is already known): the work is in doing it
  and checking the result, so put the effort there rather than into deliberating first.
- **Medium** (a bug with a known symptom in a few files, a small feature that follows an existing
  pattern): plan up front, then carry the plan out; revisit it when a result contradicts it.
- **Hard** (anticheat behaviour, aim/prediction math, threading, packet order, a symptom with no
  obvious cause): this is what the budget is for. Work it through fully and verify the answer.

Thinking that adds nothing is what to skip: re-deriving what this file or the prompt already
says, weighing options you won't pick, re-reading files you just read or edited, and restating
the same reasoning twice. Reports cover what changed, what was verified and what wasn't, without
padding. A subagent asked for a specific answer returns that answer in full, not a survey of the
codebase.

## When a task is finished: build, commit, push, install (user, 2026-10-14)

Standing permission - don't ask first. Whenever you finish a piece of work (a code change that
is done and verified, not mid-task and not for questions/read-only work):

1. `./gradlew spotlessApply build -PnoAnticheat` (the anticheat servers aren't needed for the
   jar). If it fails, fix it or stop and report - never commit or install a broken build.
2. Commit everything that belongs to the task on `main` (message ends with the
   `Co-Authored-By` line from the session's attribution reminder) and `git push BeastClient main`.
3. Move the new jar from `build/libs/` (the highest `Beast-Client-v*.jar`; the build bumps
   `mod_version` every time) to `%APPDATA%\Polyfrost\OneClient\.minecraft\mods\26.1.2 Fabric`
   (the user plays through OneClient since 2026-11-29; `scripts/game-folder.ps1` has the path
   for the scripts), deleting the previous `Beast-Client-*.jar` there first - only one Beast
   jar may be in mods. Everything in `wurst/` that the user's game writes is in that
   `.minecraft` too, not in `%APPDATA%\.minecraft`.
4. Say in the report that it was committed, pushed and installed (with the commit hash and the
   jar name).

Don't commit unrelated leftovers you didn't make without asking; never force-push.

## Detail docs (read the one you need, not all)

| Working on | Read |
|---|---|
| AimAssist turning/combo/VexBot, BowAimbot prediction | `docs/claude/aimassist.md` |
| Neural network, PvpSim, trainer, `train.ps1` | `docs/claude/neural.md` |
| MaceAssist | `docs/claude/maceassist.md` |
| ScaffoldWalk | `docs/claude/scaffoldwalk.md` |
| AntiHide (players in /hide) | `docs/claude/antihide.md` |
| ClickGUI look/bar/animations | `docs/claude/gui.md` |
| Porting from CevAPI/Meteor | `docs/claude/ported-features.md` |
| Test client, gametest rounds, Grim/Intave tests | `docs/claude/tests.md` |
| Package layout, startup order, events + which mixin fires them, writing a hack, settings types, files in `.minecraft/wurst/`, GUIs, commands, utilities, Beast-only parts, 26.1.2 API notes | `docs/claude/architecture.md` |
| "Check everything" / audits / finding bugs unprompted | `docs/claude/auditing.md` |

## Token habits (user, 2026-10-30)

Spend tokens on the work, not on bulk output: read files with offset/limit or grep, not whole;
filter command output (`grep`, `tail -n`, `head`) before it lands in context; long jobs run in
the background and the turn ends (no polling or sleep loops); videos and YouTube links go
through the `watch-video` skill (`vw watch` for all of it at 144p in 20k tokens, `--tutorial`
for PvP tutorials/gameplay; `vw scan` + `vw sheet` crops for a cheaper look - user, 2026-11-10/11);
reply in short, simple sentences: result first, the numbers that matter, nothing said twice, no
fact left out (user, 2027-01-01). Never at the cost of checking the result.

**Simple tasks stay cheap** (user, 2026-11-01): a status check, a jar move, a one-line fix or a
short question gets a short think, the fewest tool calls that answer it, and a reply of a few
lines - even on high/xhigh effort. No subagents for them: a subagent starts cold and re-reads
what this session already knows, so it costs more. Use one only for a wide search whose raw
output would otherwise flood this context (it returns just the conclusion).

**Look-ups together** (user, 2027-01-01): send look-ups that don't depend on each other together
in one step; wait only when one needs another's result.

**Finding files outside the repo: Everything's CLI `es`** (user, 2026-10-30) - it answers from
Everything's live index in milliseconds, where `find`, `du`, `ls -R` or `Get-ChildItem -Recurse`
walk the disk for minutes (a 24 h churn scan of the user folder took several). Installed at
`%LOCALAPPDATA%\Programs\Everything-CLI\es.exe` (on the user PATH; ES 1.1.0.38, signed
voidtools; needs Everything running). Examples: `es -n 20 -sort size-descending ext:mp4`,
`es -n 50 -sort dm-descending dm:today path:C:\Users\rbnst`, `es -get-result-count <query>`,
`es -size -dm <query>` (columns). It finds files by **name/path**; for text **inside** files the
Grep tool (ripgrep, the fastest there is) stays - tokens come from what a search prints, so use
`files_with_matches`, `head_limit` and context only when needed. Error 7 "bad IPC reply" was
Everything **Lite** (no command line; the full 1.4.1.1032 replaced it 2026-10-30); Error 8 "IPC not
found" = the Everything app (tray) isn't running - start it with `Everything.exe -startup`.

## Editing files (user, 2026-10-30)

**Never edit files with the Bash tool** (no `python`/`sed -i`/heredoc rewrites, no `cat >`).
Short edits: the **Edit** tool. Long edits or whole new files: the **Write** tool. Bash is for
running things (builds, tests, git, the trainer), not for changing file contents.

Keeping edits cheap (user, 2026-11-01): Edit needs the file Read first, and that read is the
real cost (a whole 2,000-line hack is ~30k tokens) - Grep for the spot, then Read only those
lines with offset/limit. Keep `old_string` to the shortest snippet that is unique (it is
typed out as output tokens, the expensive kind); use `replace_all` for a repeated change;
Write only for new files or a rewrite of most of one.

## What this repo is

**Beast Client** — a personal fork of [Wurst 7](https://github.com/Wurst-Imperium/Wurst7) by
CravenGold48722, living at `github.com/CravenGold48722/BeastClient` (remote name: `BeastClient`,
branch `main`). Java package names, class names and the mod id are all still `wurst` /
`net.wurstclient`; only the branding, the color palette and a handful of extra hacks are Beast's.

Git history is squashed into an "Initial commit" from the upstream tree, so **`git log` cannot tell
you which files are fork-custom**. Don't try; judge from content.

| | |
|---|---|
| Minecraft | `26.1.2` (`gradle.properties`, `WurstClient.MC_VERSION`) |
| Mappings | **Mojang official (mojmap)** — `Minecraft`, `LocalPlayer`, `ItemStack.is()`, `Mth`, `AABB`. Not Yarn. |
| Loader | Fabric, loader `0.20.1`, Fabric API `0.155.3+26.1.2`, Loom `1.18-SNAPSHOT`, Gradle `9.8.1` (Loom 1.18 needs 9.7+; it made run configs' `vmArgs`/`programArgs` read-only - use `vmArg(...)`/`programArg(...)`) |
| Java | **25** (source, target, and mixin `compatibilityLevel`) |
| Version string | `WurstClient.VERSION` is read from the mod metadata (`mod_version` in `gradle.properties`, minus the `-MC…` suffix); jar `Beast-Client` |
| Mod id / name | `wurst` / "Beast Client" (`src/main/resources/fabric.mod.json`) |

`fabric.mod.json` breaks on `wi_zoom` and `vulkanmod`, suggests `mo_glass`, and declares
`wurst.mixins.json` + `wurst.accesswidener`.

## Build, run, format

```bash
./gradlew compileJava          # fast correctness check — use this after every edit
./gradlew spotlessApply        # REQUIRED before finishing; see the trap below
./gradlew spotlessCheck        # verifies formatting
./gradlew build                # full build + tests
./gradlew runClient            # launch the game
./gradlew runClientWithMods    # launch with Sodium etc. from modrinth_deps.json
.\gametest [mace scaffold]     # in-game tests, summary only (gametest.cmd -> scripts/gametest.ps1;
                               #   = runClientGameTest -Ponly=mace,scaffold; -mods, -update, -help)
```

Eclipse launch configs (`Wurst7_client.launch`, …) exist for IDE use. `scripts/` holds
`build.cmd`, `genSources-eclipse.cmd`, `migrateMappings*.cmd`, `update_version_constants.py`.

**Spotless trap (hit this in a real session):** the formatter is
`eclipse().configFile(codestyle/formatter.xml)` and it **strips the trailing tabs that this
codebase's style puts on blank lines inside methods**. Hand-written code uses `\t\t` on blank lines;
after `spotlessApply` those lines are empty. So an `Edit` whose `old_string` spans a blank line will
fail with "String to replace not found" if you wrote the file pre-format and are matching
post-format text. Re-read the region (or match around single lines) after running spotless.

**Bash trap:** a heredoc big enough to hold a whole hack file blows up with
`ENAMETOOLONG: name too long, uv_spawn` on this Windows setup. Use the `Write` tool for new files.

Formatting style, for matching the surrounding code: tabs, Allman braces, `if(x)` with no space
before the paren, `}else` on one line, ~80 column wrap, GPL header on every file (Spotless enforces
the header via `LicenseHeaderStep`).

## Threads (read before any listener, packet or background-thread code)

**Threads (each of these has caused a real crash or disconnect):**
- `PacketInputListener` runs on the **netty thread**, and any exception there is rethrown and
  disconnects you. Read `MC.player` etc. into a local once, compare entity IDs instead of
  `level.getEntity()`, and only set flags/volatiles — do the work in the next `onUpdate`.
- Never touch chat, screens, widgets, hack state (`setEnabled`) or the connection from a
  background thread: hand it over with `MC.execute(...)` (or `MC.submit(...).join()` if the thread
  needs the result). `ChatUtils.component/sendAsPlayer` already do this themselves.
- `IdentityHashMap` iterator entries die on `itr.remove()` — read the key first, or iterate a copy.

## Do it for real, don't fake it (user requirement, 2026-09-30)

The user wants every action that doesn't inherently need a fake packet done the way a player
does it. When writing or touching a hack:

- **Jump / sprint / swim up / sneak:** `KeyPresser.press(MC.options.keyJump)` (or `keySprint`,
  `keyShift`), never `jumpFromGround()`, `setSprinting(true)`, `push(0, 0.04, 0)` or velocity
  edits. Since 1.21.2 the client sends `ServerboundPlayerInputPacket` with the held keys, so a jump
  without the key pressed is visible to anti-cheats. `KeyPresser` holds the key for N reads of
  `KeyboardInput.tick()` (hooked by `KeyboardInputMixin`) and then restores the physical state;
  it uses `IKeyMapping.setDownIgnoringToggle()` so Toggle Sprint/Sneak keys don't flip.
  Presses wait while any screen is open (vanilla takes no movement input then) unless InvWalk
  is on, so `.jump` from chat fires right after the chat closes.
  A press is a real key from GLFW up (user, 2026-11-04: "down to the key itself"; CreamyKeys/
  TipTapShow must show it; no OS-level SendInput - Windows flags it as injected): PRESS/RELEASE
  go into the callbacks vanilla gave GLFW (captured in `InputConstantsMixin`) right after the
  frame's `glfwPollEvents` (`RenderSystemMixin`), real scancode + held modifiers - then vanilla's
  task queue and `KeyboardHandler.keyPress` like any key; not with a screen open (space would
  click its focused button). `GlfwKeyStateMixin` makes `glfwGetKey/glfwGetMouseButton` report it
  (a `@WrapMethod` - around Ixeris' cached answer too), `InputConstantsMixin` `isKeyDown` (Fabric's
  gametest input answers that at HEAD). A used-up press comes up at the next tick's input read,
  so frames draw it down; pressing again before that keeps it down (no new click).
  `isActuallyDown()`/`KeyPresser.readPhysical` read only the user's keys.
  Only movement cheats that can't be done with keys (Flight, Jetpack, Speed, NoClip…) keep velocity
  edits.
- **Aiming at entities:** use the shared engine, never a hand-rolled turn: `util/HumanAim` (the
  math; `HumanAimTest`, `PidAimTest`, `VideoAimTest`) driven per frame by `util/CameraAim` (from
  `onRender`, or per tick for silent aim). Used by AimAssist, MaceAssist, BowAimbot, Killaura
  (Client-side), KillauraLegit, FightBot, Protect. Only one hack turns the camera at a time
  (MaceAssist yields while `AimAssist.isTurningCamera()`). Lead a target by the previous frame's
  dt, never the current one. AimAssist hits are sprint hits or crits only, never sweeps.
  BowAimbot leads with `util/BallisticSolver` + `util/TargetPredictor` - never plain velocity
  lead. **Read `docs/claude/aimassist.md` before changing AimAssist (turning, mouse friction,
  Auto combo, Combat style / Adaptive, VexBot fights) or BowAimbot's prediction.**
- **MaceAssist aim** also rounds to the real mouse step (both Humanize and snappy); humanize jitter is
  whole mouse counts. KillauraLegit moves via MouseUpdateEvent deltas, so vanilla applies sensitivity.
- **Mouse-step rotations:** every Wurst-made rotation (client via `Rotation.applyToClientPlayer`,
  silent via `RotationFaker.faceRotationPacket`) is snapped with `Rotation.snapToMouseSteps` to
  multiples of `Rotation.getMouseStep()` (vanilla's sensitivity math). Never call
  `setYRot/setXRot` with a computed angle directly — un-snapped deltas are what GCD/"aim modulo"
  checks look for, and float noise otherwise sends a rotation packet every tick.
- **VanillaSpoof** (on by default): brand -> "vanilla"; drops every other `ServerboundCustomPayloadPacket`
  (Fabric channel lists); login-query answers -> null; known data packs filtered to vanilla's
  trusted list; sign/anvil text resolved via `withVanillaTranslations` (language rebuilt
  from non-mod packs by `VanillaLanguage`, fallback `ModTranslationKeys`; mod keybinds raw;
  covered by gametest `VanillaSpoofTest`); "Sign chat like vanilla" suspends NoChatReports.
  Packet rewrites skip singleplayer. New fingerprint fixes go here.
- **Never go silent:** a hack that blocks the player's movement packets (RemoteView) must still
  send vanilla's once-per-20-ticks position reminder with the real position — a long silence
  then a burst is what blink checks flag.
- **Background traffic:** Plausible analytics is off by default (config v3) and the upstream
  `WurstUpdater` is not registered — both only phoned upstream Wurst's servers.
- **Rotations:** `FaceTargetSetting` defaults to `CLIENT` everywhere; hard-coded
  `faceVectorPacket`/`sendPlayerLookPacket` is only allowed behind a user-selected option. With
  CLIENT/SERVER, act on one target per tick (`canFaceMultipleTargetsPerTick()`).
- **Swings / clicks:** `SwingHand.CLIENT`; use `InteractionSimulator.rightClickBlock/rightClickItem`
  (swings only when vanilla would). `IMultiPlayerGameMode.rightClickBlock` no longer sends a stray
  UseItem after a successful block click. Hold `keyUse` for eating instead of re-sending UseItem.
- **Inventory:** `windowClick_*` automatically opens the real `InventoryScreen` first via
  `InventoryOpener` (only when no screen is open, not in creative) and closes it with `onClose()`
  3 idle ticks later, which sends the container-close packet. While that auto-opened
  screen is up, `KeyboardInputMixin` zeroes movement input (unless InvWalk). Skipped while riding
  something with its own inventory. Attacking, using, placing or mining closes it first
  (`MultiPlayerGameModeMixin` → `InventoryOpener.beforeWorldInteraction()`), since nobody can do
  those with the inventory open.
- **Hotbar slot:** after `setSelectedSlot`, sync with `IMC.getInteractionManager().syncSelectedSlot()`
  (vanilla's `ensureHasSentCarriedItem`), never a hand-built `ServerboundSetCarriedItemPacket`.
- **Attacks (Grim HITBOX / Reach):** only attack inside the tick (UpdateEvent, HandleInput, the
  attack event) - never from `onRender`, the movement packet after it must carry the rotation the
  hit was aimed with - and only when a ray from the current eye position along the current look
  hits the target's current hitbox (+ pick radius) within `player.entityInteractionRange()`, with no
  block in between. No predicted positions, no extra range. Gate the attack on `util/HitCheck.isVerifiable`:
  the last-sent rotation (`yRotLast`/`xRotLast`) must hit 0.03 inside the hitbox sides and the
  current one the hitbox, from the current and the post-move eye position - the attack packet
  precedes this tick's movement packet, so hitting the moment a per-frame turn lands flagged
  Matrix HITBOX ("hit without any intersection", AimAssist, 2026-10-02). AimAssist and
  MaceAssist use it. (2026-10-15: it was 0.1 inside for both rotations - against a strafing,
  jumping VexBot that turned down 74% of the ticks with a hit to take, mostly by hundredths of a
  block; Grim's `Reach` accepts a hit if any one of the next, the last or a mixed look ray
  passes any box the target could have had on the client's screen. Now 46%, the rest mostly
  ticks where the sent rotation was off the target.)
- **Packet order (Grim PacketOrderE):** a slot change must never go out after an attack, interact,
  use, use-on-block, release, PlayerCommand or sneak/sprint input change in the same tick (tick =
  up to `ServerboundClientTickEndPacket`). `util/PacketOrder` tracks that from the sent packets and
  `MultiPlayerGameModeMixin` holds `ensureHasSentCarriedItem` back; vanilla's `tick()` sends it at
  the start of the next tick. Code that switches and then attacks/uses must check
  `PacketOrder.canChangeSlotNow()` and wait a tick if false (MaceAssist does), or the action goes
  out with the old item. `PacketBudgetTest` counts violations independently (MaceAssist swap-back
  scenario: 9/9 violations without the guard, 0 with it).
- **ScaffoldWalk Client-side = a real godbridge, any direction** (`util/Godbridge`,
  `GodbridgeTest`, gametest `ScaffoldWalkHackTest`): camera at bridge + 180 + 45k, keys remapped
  in `KeyboardInputMixin`, clicks only on the real crosshair hit with the sent rotation on the
  same face. **Read `docs/claude/scaffoldwalk.md` before touching it** - every rule there cost a
  round of falls.
- **Chat / server commands:** `ChatUtils.sendAsPlayer("/cmd …")` — same normalisation and chat
  history as typing it; doesn't fire `ChatOutputEvent`, so it can't loop.
- **Changing a default:** `settings.json` stores defaults too, so add an entry to
  `settings/LegitDefaultsMigration` (add a new `Batch` with its own marker name). It only moves settings
  still on the old default.

### AimAssist "Neural network" (user, 2026-10-19)

AimAssist's "Neural network" checkbox (`hacks/aimassist/neural/`): a small MLP picks the keys
every tick, trained by self-play in `PvpSim` (vanilla rules), learning in game per opponent
(`OnlineLearner`, `FightAdapter`) and offline (`ContinuousTrainer`, `scripts/train.ps1`).
`NeuralObservation.VERSION`/`SIZE` and `NeuralAction.OUTPUTS` must match the shipped
`assets/wurst/neural/aimassist_pvp.bin` (`ShippedNetFitsTest`) - change them only together with
a retrain. **Read `docs/claude/neural.md` before any neural, PvpSim or trainer work.**
Keep full `train start` running while you edit too - it runs at idle priority, which already
keeps Claude Code from lagging; don't switch to `train lite` for editing (user, 2026-10-25). Stop
it only for steps that rewrite its own files (widen, teach) or to restart it on new code (delete
`trainer\ship-pending` first so nothing ships mid-task).

### Features ported from other clients (user, 2026-10-18)

Features of CevAPI (`../UI+Feature_Inpirations`) and Meteor (`../Feature_Inpirations+Additions`)
that Beast lacks get ported; **never replace a Beast feature with theirs**, never bulk-copy
unread code, nothing server-disrupting. Gametest `PortedFeaturesTest` lists every ported hack.
**Read `docs/claude/ported-features.md` before porting more** (skipped duplicates, the 26.3 ->
26.1.2 API map, shims, what was left out and why).

### MaceAssistHack (COMBAT)

A port of the **BetterMaceSwap** mod into one hack (attribute swapping, stun slam, pearl catch,
wind charges, lunge swap, dash and spear-mace chains, d-tap, yaw-only mace aim, trigger bot, auto
chestplate, cobweb on right click). Trigger bot = current geometry once per tick, no prediction; the aim is yaw only.
Stun slam = axe hit in tick N (the click itself, nothing extra sent), mace smash in N+1
(`maceassist/StunSlamPlan`); backstab and spear-reach variants. These come from XCOW's and
Corzen01's videos (user, 2026-11-11), and the vanilla rules were checked in the bytecode.
**Read `docs/claude/maceassist.md` before changing it** - its design points are deliberate.

## Tests

JUnit tests in `src/test/java` (HumanAim, BallisticSolver, TargetPredictor, the neural net/PvpSim/trainer);
in-game gametests in `src/gametest/` (`gametest` script, real Grim/Intave/vanilla servers). Every
trap, flag and rule: **`docs/claude/tests.md`** - read it before running or changing tests.
