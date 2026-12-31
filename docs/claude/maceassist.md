# MaceAssistHack

Moved word for word from CLAUDE.md (2026-10-24); CLAUDE.md keeps the short version and points here.

### MaceAssistHack (COMBAT)

A port of the standalone **BetterMaceSwap** mod (`C:\Users\rbnst\BetterMaceSwap`, package
`com.ritesh`, keybind-driven with an AutoConfig screen) into one Wurst hack — every mod keybind
became a checkbox, every config value a slider or dropdown. Implements `UpdateListener`,
`RenderListener`, `PlayerAttacksEntityListener`, `LeftClickListener`, `RightClickListener`.

Features: attribute swapping (best Density/Breach mace, smart switch, swap-back delay, swap scope),
stun slam (axe shield break, mace smash the next tick - see below), pearl catching (pitch lock + wind
charge, return slot Previous/Sword/Axe/Elytra/**Pearl**), wind-on-right-click, air pots, lunge
swapping (spear flick), mace aim assist (now the shared per-frame `CameraAim` / `HumanAim` engine, the
same one AimAssist uses; "Humanize aim" switches the human-like curve on), mace trigger bot, auto
chestplate.

## Stun slam - what the videos teach (user, 2026-11-11)

Sources, both watched in full: XCOW "Stun Slamming Is Easy, Actually" (5:42, the transcript only
in Bengali) and Corzen01 "FULL COURSE on Spear Mace PvP | All 17 Techniques" (17:35). Notes with
timestamps are in the session scratchpad (`video-notes.md`). Every vanilla claim below was checked
against the 26.1.2 bytecode. There are no decompiled sources: use `javap -c -p` on
`.gradle/loom-cache/minecraftMaven/.../minecraft-merged-*-26.1.2.jar`.

**The technique.**
- Tick N: axe key + click. Tick N+1: mace key + click (XCOW 0:46 / 4:30, Corzen #14 10:53).
- Both clicks in tick N is only a "stun" (XCOW 4:36, a diagram of [axe, click, click | mace]).
  `Minecraft.handleKeybinds` runs every hotbar key before the attack clicks, so both clicks go
  out with the item selected in that tick: the axe.
- XCOW's "tick lockout" (1:15-1:30): when two slot keys land in one tick, the later one in the loop
  (the higher slot) wins. His hotbar has the mace on slot 1 and the axe on slot 9, so pressing
  both together gives the axe. "Always stunning" can mean your mace key landed in the axe's tick
  and lost (4:42-4:45): you were too fast.
- Corzen's "the axe key ends the tick" diagram (11:53) contradicts the handleKeybinds order. Only
  the order explains the timing.
- Any height works (XCOW 4:51).
- Pre-click at the first moment you can (Corzen trick 4): on a fast dive you are in reach for only 1-3
  ticks, and the mace needs the tick after the axe.

**Vanilla, from the bytecode (council MECHANICS).**
- `MaceItem.canSmashAttack` = fallDistance > 1.5 (strict) and not gliding.
- Smash bonus: 4/block up to 3, 2/block up to 8, then 1/block, plus Density 0.5 × level per block.
  `Player.attack` adds it after the cooldown scaling, so it is not reduced by attack strength. That is
  why the mace still smashes one tick after the axe reset your cooldown.
- Shield (`LivingEntity.applyItemBlocking`):
  - Blocks within 90° of the target's head yaw, horizontally only. Straight above (zero horizontal
    vector) counts as blocked.
  - Needs 5 ticks raised.
  - An axe hit that is blocked disables it for 5 s (100 ticks). A mace never disables a shield.
- A fully blocked axe hit leaves lastHurt = 0, so the mace in the i-frames deals its full damage.
- Any hit within ~10 ticks after the mace deals only the part above the mace's damage, which is
  nothing for a smash (it could matter after a very short drop). That is why the old 2-3 tick
  "follow-up" hit was removed: it mostly just reset your own charge.
- Elytra: while gliding, a y-velocity above -0.5 caps fallDistance at 1
  (`Entity.checkFallDistanceAccumulation`). That is XCOW's "don't aim too high in a dive bomb or
  your damage resets" ("Didn't Pop", 5:09).

**How MaceAssist does it now.**
- `doStunSlam` only selects the axe. The click or trigger-bot hit that fired the event is the axe
  hit. It used to send a second axe attack of its own in the same tick.
- When `willSmashNextTick` (in the air, not gliding, fallDistance plus this tick's fall above
  max(1.5, Min fall distance)), `hacks/maceassist/StunSlamPlan` (`StunSlamPlanTest`) runs from N+1.
- **Firing the mace:** SetCarried(mace), Attack, Swing, at the first tick `HitCheck.isVerifiable`
  passes. The slot goes back after, held to the next tick's start.
- **Waiting for aim:** the slot goes back at once, so you don't hold the axe.
- **Giving up:** after 10 ticks, on landing, or if the target is gone or the mace was moved.
- The tick of the axe hit itself is skipped via `PacketOrder.ticksEnded()`. A click (handleKeybinds)
  and the trigger bot both come before the hack's tick.
- **Backstab** (Corzen #10): if the shield can't block you (`canShieldBlockYou`: > 90° + 20° margin
  for the lagging head yaw), there is no axe and the attribute swap sends the mace straight in. An
  unblocked axe hit would deal damage first and leave the mace only the difference.
- **Spear reach swap** (Corzen #5, checkbox, on):
  - With a spear held since the onUpdate before last, falling for a smash, your click on a target
    becomes a mace hit at the spear's reach. Against a raised shield it becomes the stun slam's axe
    hit, if a mace can follow.
  - `trySpearReachSwap` runs in LeftClickEvent, which fires in `startAttack` before the held item is
    read (offset ~10 vs 104). A spear click would otherwise go out as a STAB, with no attack event.
  - It's the same packets as a player pressing the mace key with the click. The swap back is the
    attribute swap's.
  - Gametest `-parts reach`: a husk 3.6 blocks off to the side of a 12-block fall (never within 3),
    and the trigger bot has to land a mace smash on it.
- **Trigger spear reach** (checkbox, **off by default**): the trigger bot itself hits from the
  spear's reach (- 0.25), as a reach-swap mace hit or a stun slam's axe hit (Corzen #15). It is
  off because the bot picks the 4.25-block hits itself and it hasn't been tried against Intave.
- **Spear reach, why it works** (Corzen #15):
  - The spear's 4.5 reach is the item component ATTACK_RANGE (min 2.0, max 4.5), not an attribute.
  - Vanilla's crosshair picks with the held item's range (`LocalPlayer.raycastHitResult`).
    `startAttack` re-checks only a new item that has its own range, so an axe has none to check.
  - The vanilla server (`ServerGamePacketListenerImpl.handleAttack` -> `isWithinAttackRange(main
    hand, box, 3.0)` -> `AttackRange.isInRange`) allows max range + hitbox margin + 3.0, so it
    accepts the hit.
  - Grim's `Reach` uses the start-of-tick stack's max range and margin when the current stack has
    none (Reach.java:134-180), not its 2.0 minimum. `CompensatedInventory` sets the start stack at
    each tick packet. This was read from Grim's source, not tested against a Grim server.
  - Paper and Intave are unknown (ANTICHEAT: run the Intave test before defaulting the trigger
    reach on).
  - The spear has to be held since the onUpdate before last (`sameSlotTicks >= 2`, or `>= 1` plus
    the same slot when asked before this tick's onUpdate). Then the server's start-of-tick stack is
    the spear.
  - The trigger's checks use `HitCheck.isVerifiable(target, reach)`. The stun slam's mace hit at N+1
    is back to normal reach.
  - Mace and axe have no ATTACK_RANGE of their own (MACE in the bytecode: tool, attributes, weapon
    only).
- **Guards:**
  - No new swaps while a slam is in flight. The trigger bot yields.
  - Your own mace click during the slam replaces ours (`userMaced`).
  - A slam started while an attribute swap was still waiting to switch back returns to your
    pre-swap slot.
  - `fullReset` on a new world or respawn (identity hashes).
  - Trigger hits per fall resets on landing or on a real launch (rise faster than 0.6 b/t, not the
    smash's 0.01 hop).
- `PacketOrder` counts a spear STAB (ServerboundPlayerActionPacket) as acting, which Grim's
  PacketOrderE does. `PacketBudgetTest` counts it too.
- Gametest `MaceTriggerTest` (`gametest mace -parts stun`): a NoAI husk with a raised shield
  (`startUsingItem` server-side), a 12-block fall from 1.2 blocks in front of it, and the trigger
  bot. It checks the packets that went out (`PacketTrace`). Only a Player's shield can be disabled
  (`Player.blockUsingItem` overrides it with `BlocksAttacks.disable`), so a mob keeps blocking.
  - Facing you: the wire must read `S2 A | S7 A | S0`, the axe hit then the mace one tick later,
    one attack each.
  - From behind: no axe, one mace hit, a smash landed (2026-11-11: 45 damage), and the shield
    still up.
  - Both: you end on the sword.
  - Passed 2026-11-11 (1 tick apart).

**Both videos' stun slam, verified (user, 2026-11-11: "the way video 1 says ... combining it with the
way video 2 says ... verify both methods").** `gametest mace -parts stun` runs 7 scenarios. Each
checks the wire (axe hit, mace exactly 1 tick later, no tick with two attacks) and that you end
on the right slot:
- Corzen "hold anything before": trigger runs starting from a sword, a wind charge, an empty hand,
  and the axe itself (`A | S7 A | S0`, no swap needed).
- XCOW "any height": 6, 12 and 20 blocks.
- Corzen's pre-click (trick 4): one click while still out of reach.
- XCOW by hand: the test presses the axe key + click itself, and MaceAssist adds only the mace and
  leaves you on the axe.
- The backstab (no axe).
All passed 2026-11-11, every one with the mace 1 tick after the axe.

**What each video's elements map to in the code:**
- XCOW 2 ticks, inputs registering at the tick end: StunSlamPlan + `slamAxeTick`.
- "Never 2 clicks in a tick": each attack is in its own tick, and `PacketOrder` gates the slot
  change.
- Tick lockout: `handleKeybinds` order, by hand.
- Hit timing: ticks, not milliseconds.
- Practice: the "Stun slam feedback" chat line ("mace 1 tick after the axe - perfect", or why not).
- Crosshair placement (opt-in "Slam crosshair placement"): `computeSlamPitch` simulates your fall
  with vanilla air physics and turns the pitch to whichever pitch keeps the crosshair on the target
  for the most ticks.
- Corzen's axe key + LMB then mace key + LMB: the same plan.
- Pre-click: `tryPreClick`/`tickPreClick`. Only a click that hits nothing (not a block) while
  falling onto a blockable shield within 8 blocks is held, for 5 ticks (~250 ms), and only if an
  axe and the swap settings allow the slam.
- Spear stun slam: "Spear reach swap" by hand, "Trigger spear reach" for the bot.
- The pitch-turning features (crosshair placement, dive bomb) let your mouse take over at once and
  resume 150 ms after it is still (`lastMouseNanos`; the 2026-11-03 "easy to pull away" rule).

## Dive bomb (XCOW 4:52-5:13, user 2026-11-11, checkbox off by default)

- **The flight:** while gliding with a target below, `computeDiveRotation` cruises level (pitch 0;
  25° down while slower than 0.8 b/t) toward it. Once the target is at least "Dive bomb angle"
  (default 70°) below, it dives straight at the target's upper body (0.65 of its height; the top
  edge let the ray skim over), leading the target's movement.
- **Why steep:** the elytra caps fallDistance at 1 every tick it's slower than 0.5 b/t downward
  (`checkFallDistanceAccumulation`). At 55° the free fall after the chestplate dropped short of
  the target, which is why the default is 70°.
- **Chestplate:** it goes on at reach + 3 × speed (about 3 ticks out), even with Auto chestplate
  off, because there's no smash while gliding.
- **Camera and targets:** the camera turns via `CameraAim.turnCamera` at ≥ 240°/s, with your
  mouse taking over. Targets are picked up to "Dive bomb range" (64) while gliding.
- **Elytra physics (bytecode, `LivingEntity.updateFallFlyingMovement`):**
  1. m.y += g(-1 + 0.75 cos²p).
  2. If falling: l = m.y × -0.1 × cos²p, added along the look and down.
  3. If looking up: c = |m.xz| × -sin p × 0.04, taken from the horizontal and added × 3.2 upward.
  4. The horizontal turns 10% toward the look.
  5. × (0.99, 0.98, 0.99).
- **Gametest `-parts dive`:** a glide starting 30 blocks out and 40 up. It passed 2026-11-11 with
  28.5 blocks of fall kept and 41 damage, after two failures that the flight log (per-tick
  distance, height, gliding, fall, vy) explained.

## Angle pearl catch (Corzen #12 9:34, user 2026-11-11)

**Why the solver never shot.** The solver's flat catches (30° and 10° up) never fired in game: 0
wind charges used, and the pearl landed 70-90 blocks away. A trace of `tickCatch` showed its best
plan rated 3-9%, never locked, so it never fired.
- `hitRate` counts each spread sample with the server a tick early, on time and late. A flat
  meeting is a crossing (the pearl comes down onto the wind charge's line), so a tick off misses.
- `PearlCatchSolverTest.flatThrowsCatchMostly` ("~95%") used the 5-argument `solve` (no camera
  turn limit) and fired at the exact tick.

**Corzen's way, measured by hand in game** (`gametest mace -parts anglemeasure`, MaceAssist off):
pearl at θ up, the next tick the wind charge d° lower, 3 tries per cell.

| Throw | Best d | Catch height (blocks up) |
|---|---|---|
| 15° | 13-15° (3/3) | 3 |
| 20° | 13° (3/3) | 5 |
| 25° | 11° (3/3) | 7 |
| 30° | 11° (3/3) | 9 |
| 35° | 9-11° (3/3) | 10 |
| 40° | 9° (3/3) | 12 |
| 45° | 7° (3/3) | 12 |
| 55° | 7° (2/3) | 14 |

At 10° nothing caught (21 tries, d = 0-14°).

**MaceAssist's angle catch** (`isAngleCatchThrow`, `tickAngleCatch`):
- Throws 42-50° up go out as they are: no jump or sprint-jump prep.
- Why 42: automated runs gave 50° 5/5, 45° 5/5 in four runs, 40° 3/5, 35° 2/5, 30° 4/5, 3/5,
  then 0/5 with the same code, 25° 2/5 and 20° 1/5, then 0/5.
- Shallow meetings are crossings, so a tick's difference in when the server handles the wind
  charge (that shifts between sessions) decides them. By hand in one session they looked fine
  (3/3), but that doesn't hold across sessions.
- Under 42° the pearl flies as before: the solver rates those shots too unsure to fire.
- In the pearl's tick, after its use goes out, the wind charge goes in hand. `onPearlThrown` runs
  inside the RightClickEvent, before vanilla's own use, so a slot change there would have thrown
  the wind charge instead.
- The next tick: a flick down by `ANGLE_CATCH_DROPS` (interpolated) and the wind charge's use.
  Then back to the pearl's or the return slot.
- Steeper throws keep the exact-trajectory solver (70°+ caught 3-5/5).
- Gametest `-parts catch` now also asserts 50° and 45° ≥ 3/5 and logs 40°. A catch is a teleport
  more than 2 blocks up; the pearl landing teleports you along the ground.
- "Launch first" (1/5 in each of these runs, 0-4/5 before) is logged but no longer fails the run.

## Grappling (Corzen #13 10:05, user 2026-11-11, checkbox off by default)

Throw an ender pearl with a target within 12° of the crosshair and up to 24 blocks away
(`startGrapple` cancels vanilla's throw; `tickGrapple` makes the throws):
1. **WIND:** if the target stands on something, a wind charge goes at its feet.
   `standsOnSomething` checks for a block under it; a still entity's `onGround` flag never reaches
   the client.
2. **WAIT:** until it's in the air going up, or the wind charge's flight time + 8 ticks.
3. **PEARL:** the pearl is thrown where it will meet the target (`grappleAim`).
   - The target's middle is stepped forward tick by tick: ballistic in the air (0.91/0.98 drag,
     -0.08 gravity), sliding to a stop on the ground (×0.546).
   - The pearl after t ticks has gone v0·A - 0.03·B up, with A = d(1-d^t)/(1-d) and
     B = d/(1-d)·(t-A), d = 0.99.
   - It bisects for the first, fractional t where the throw's speed (your movement taken out) is
     the pearl's 1.5.
   - The first try stepped whole ticks with a 0.1 tolerance. The needed speed jumps past 1.5
     between two ticks, so it found nothing.
- **Gametest `-parts grapple`:** a husk 8 blocks away with zero walking speed but physics (a NoAI
  husk is frozen, so no launch) on a floor (the test world has none there). It passed 2026-11-11:
  1 wind charge and 1 pearl, the husk launched 8.8 up, and you got within 0.5 of it at 8.9 up.

## Wind charge jump (`maceassist/WindJump`, user 2026-12-31, checkbox on by default)

Throw a wind charge at your feet and the jump goes out in the one tick that adds the most height.
From the bytecode: `jumpFromGround` sets `max(0.42, vy)` (**replaces** the speed), the blast is
**added** to it. So the jump has to come before the blast, as late as possible:

| Jump | Straight down, flat ground |
|---|---|
| none, or after the blast | 6.1 blocks up |
| 1 tick before (what it does) | 11.5-12.1 |
| 2 ticks before | 9.1-11.3 |
| 3 ticks before | 7-10.4 |

- **When the blast comes:** the charge leaves your eyes at 1.5 blocks/tick and hits in its 2nd
  server tick (sneaking: the 1st). Its spawn packet comes one server tick before the knockback,
  whatever the ping, so the jump goes into the first client tick after that packet. Sneaking there's
  no such warning: the delay of the throws before is used instead (53% exact, else a tick early).
- Don't jump a little early "to be safe" while the spawn packet isn't in: that made 15% of the jumps
  a tick early. Now 92% are exact (`WindJumpTest`, with ping and jitter).
- It uses real time, not `GameClock`: packets arrive in real time.
- Only for a blast that throws you up at least as fast as a jump (up to ~1.3 blocks from your feet).
- **Gametest `-parts windjump`:** 90° 6.1 -> 11.5, 75° 4.4 -> 9.2, sneaking 6.1 -> 9.1-11.3, and no
  jump for a throw 20° down.

## Auto aim speed (`maceassist/AutoAimSpeed`, user 2026-12-31, Aim speed 0 = "auto", the default)

The slider's lowest value is "auto" (drawn in blue, `SliderSetting.withSpecialValue`). The top speed
is worked out every frame: calm (4.5 x the degrees left, 160-500°/s), up to 1.6 times that to be on
the target when you come into reach or it lands, and as fast as needed (at most 1200°/s) to be on it
0.15 s before **you** land.
- With more than 0.8 s left it hesitates when a target reverses; with less it doesn't
  (`AimYield.setMayHesitate`) and reacts faster (`HumanAim.hurryReaction`). **So does a speed set by
  hand** (user, 2026-12-31): that one hesitated until the hit.
- **Half a tick of lead** (at most 0.15 blocks): `HitCheck` wants the rotation sent last tick on the
  hitbox as well as this one, and a sprinting target next to you moves 10° in between.
- `AutoAimSpeedTest`: on target before the ground from 10+ blocks up, up to 90° off, 100% of the
  time, a fixed 635°/s 98-100% (60-67% on strafing targets while it hesitated); 170° off 83-90%.
- **Gametest `-parts autoaim`:** real drops from 10-30 up, 90-170° off, two of them onto a target
  that lands first and sprints off, four onto one that strafes (auto and 635°/s). The test client draws one frame per tick, so the aim there is up
  to a tick behind - harder than in a real game.

## Dash chain and spear-mace chain (`maceassist/DashChain`, Corzen01 #17 and #8, both off by default)

- **Lunge from the files** (`lunge.json`, `ApplyEntityImpulse`): a stab pushes you 0.458 x level
  blocks/tick along your look, sideways only, so x cos(pitch): look level for a long dash, down for a
  short one. Lunge III level = 15 blocks in all (x0.91 per tick). It leaves your fall speed alone.
  Nothing below 7 food, on the ground doesn't matter to vanilla (it does here), not gliding, riding
  or in water.
- **The low-cooldown item:** a stab needs a full attack charge, and the charge counts at the speed of
  the item in hand while it built up: ~20 ticks with a spear, 5 with a wind charge. So the spear is
  only in hand for the stab's tick: `S3 D | S5 | | | | | | S3 D` - a dash every 7 ticks.
- **Dash chain:** hold left click after a dash in the air (your own, or Lunge swapping's). Letting go,
  landing or picking another item ends it, on the slot you started with.
- **Spear-mace chain:** after a mace smash in the air it takes the target nearest your crosshair
  (45°, sideways) that only a dash gets you to (`DashChain.arrives`: right over it, low enough to
  hit, 1.5+ blocks into the fall), dashes in the tick that lands you there with the look you have,
  and gives the weapon back at once. In practice that takes a Wind Burst mace or a lower target: a
  smash leaves you ~3 blocks up, too low to dash to one at the same height.
- The first ticks after a smash or a dash it decides nothing: their push arrives a ping later.
- **Gametest `-parts dash`:** 5 dashes in a 30-block fall (55 blocks), from a spear and from a stick;
  a Wind Burst smash, a 7-block dash and a second smash (45 and 71 damage), sword back in hand.

## D-tap (`maceassist/DTap`, Corzen01 #9, off by default)

Hold right click with a spear in a fall: the spear pops the totem, the mace kills.
- **The spear hits by itself** (`KineticWeapon.damageEntities`), on the server, once per tick, along
  the look it knows: from 2 to 4.5 blocks **plus the blocks you moved that tick**. So it always hits
  before the mace is in reach, however fast you fall. It needs its delay (0.4-0.75 s held) and speed.
- `S7 R | A`: the mace key and letting go in one tick (vanilla's own order in `handleKeybinds`), the
  hit in the next, since vanilla takes no attack in the tick you let go. From there it runs as a
  stun slam (`StunSlamPlan`) that opened with a spear.
- `keyUse` is put up, as if you had let go: otherwise vanilla would right-click with the mace.
- Spear not charged in time, or on the ground a tick later: the mace smash without the spear.
- The mace only deals what its hit has over the spear's (i-frames), and the totem gives 8 absorption:
  it takes Density or a long fall. Against full netherite the spear alone may not pop it.
- The trigger bot doesn't hit while you hold an item up (spear, bow, food): vanilla can't either.
- **Gametest `-parts dtap`:** a husk with a totem, from 25, 60 and 150 up: dead each time. Spear
  raised too late: the smash only pops the totem.

**Not automated (and why).**
- #16 wind-charge reset: the way the video tells it (falling, throw one straight down), vanilla
  26.1.2 doesn't do it. Measured with `-parts resetmeasure`: the charge keeps your fall speed + 1.5,
  so you catch up with it only in a long fall, from above - and it goes through you, or hits your
  head and pushes you **down** by 0.08. Thrown while flying up at 1.8, the charge rises back to you
  from below - and went through you as well: it only hits when its short move that tick (0.3 blocks)
  happens to cross your feet, and starting inside your hitbox is a miss.
- #3 spear dash: Lunge swapping and SpearAssist already do it.

Design points that were deliberate, don't "fix" them blindly:
- **Trigger bot = real geometry, once per tick, in the tick.** It used to check sub-tick slices with
  both positions moved ahead along their velocities, plus once per rendered frame - hits on positions
  the server never saw (Grim "HITBOX: hit without any intersection", user report 2026-10-02). Now
  `isCrosshairOnTarget`: current eyes, current look, min(Trigger range, `entityInteractionRange()`),
  hitbox + pick radius, block line of sight. Don't bring the prediction back.
- **Mace aim turns like AimAssist and gives way (user, 2026-11-03: "like the one in
  whataimassistturningshouldbelike.mp4 / MaceAimAssistTurning Inspirations, smooth, EXTREMELY
  human, and easy to pull away from").** `CameraAim.assistYaw`: `HumanAim.pidStep` (AimAssist's
  video-matched turn, `max(340, 8 x degrees left)` capped by Aim speed, tolerance = the
  footprint's half width as seen), yaw only, scaled by `util/AimYield` (Kclient's ideas, no
  code): your mouse dragging against the pull drops it to 3% within ~50 ms (at most ~10°/s
  against you; 10% still held a 100°/s drag to 29° in 0.5 s), back over ~0.12 s once the mouse
  is still for 150 ms; the target changing direction (> 6°/s both ways) eases the pull off for
  300-400 ms, not again for 450 ms. `AimYieldTest.pullAwayThenBack`: 100°/s drag -> 38° off in
  0.5 s, let go -> back from 37° to 0.5° in 0.3 s, no swing past. Mouse friction (`Aim
  stickiness` 50%, `onMouseUpdate`, `AimFriction.slow(..., leaveStickiness 0)`) only while
  closing in - never while pulling away. The spring below (`springYawStep`) is no longer used
  by MaceAssist; the hold-on-footprint / turn / settle logic stays.
- **Mace aim = yaw only, smooth (user, 2026-10-12, second pass).** It never touches pitch (the
  player aims up/down). A PID onto the 3D hitbox with yaw-first, flick-on-urgent and aiming from
  predicted eyes was tried first and made macing *worse than off* ("snapping, off target"):
  urgent flicks up to 3600°/s, aiming from where the eyes would be (looks off on screen), tremor.
  Now `HumanAim.springYawStep` (via `CameraAim.turnYawSmoothly`): accel-limited (full speed in
  1/12 s - a plain critically damped spring starts at full speed on a big turn, its pull grows
  with the gap: 0 -> 126°/s in one frame at 180°/s), brakes in time (sqrt profile), last bit like
  a spring (omega = speed/15, 6..60/s), lands without overshoot, feed-forward of the target's
  sideways motion; Humanize = reaction delay on a new target only. `YawSpringTest` checks no
  overshoot, pitch untouched, no speed jump > speed/3 per frame, 90° in < 0.2 s at 1800,
  following a 40°/s target within 2°. On target = your horizontal direction crosses the
  footprint 0.1 inside its sides (directly above: always); held still there; a turn starts
  once off it, aims for the footprint's middle third, and ends once settled and the target isn't
  sliding > 5°/s across the view (hysteresis - stopping at the edge made it stop-start). Aim speed
  0.5-1800. **Approach target**: more than 3 blocks away sideways and reachable before you fall to
  its height (vanilla air physics) -> W held until within 3.
- **Fast dives (riptide, long falls):** the hit goes out from the eyes the server has at the next
  tick, and the rotation sent the tick before must hit from there too - with yaw-only aim the
  player's pitch decides that. Falling onto a target, aim range counts sideways and the "in front"
  filter is skipped (a 10k-block drop is never within 15 blocks in the air). Too fast to ever be
  in reach in the air (gravity 1: ~49 blocks/tick) the hit lands the tick after landing - a
  normal hit, no smash (the server resets fall distance on the landing packet), and only with
  "Trigger while falling only" off. The gravity attribute is capped at 1 by vanilla (`base set
  50` = 1). `HitCheck`'s post-move check ignores the downward pull while on the ground (with
  gravity 1 it put the eyes a block low). Gametest `MaceTriggerTest` (the test sets the pitch, Aim
  speed 1800): 40-block 3.5 blocks/tick dive from 1.5 blocks to the side facing 90° away (one
  tick in reach, hits in the air), a 10,000-block drop at max gravity 2 blocks to the side facing
  away (hits after landing), and the cobweb. Test mobs need `PersistenceRequired` - hostile mobs
  despawn instantly >128 blocks (3D) from players.
- **Pearl catch, solved exactly** (user, 2026-10-17: "calculates the EXACT trajectory of the
  pearl ... and the angle you need to throw the wind-charge"; `util/PearlCatchSolver`,
  `PearlCatchSolverTest`). The catch = the **pearl** hitting your own wind charge (wind
  charges are pickable, pearls aren't) - you land at the pearl's position before that move,
  **keeping your velocity**. Vanilla, read from 26.1.2 and checked against server traces in
  the gametest (every predicted wind spawn = the server's; 5 of 5 traced throws predicted
  right):
  - both throws: `shootFromRotation` - float-trig direction (`Mth`), normalized, + random
    `triangle(0, 0.0172275)` per axis (server-side, unknowable), x1.5, + the thrower's
    **known movement** = the last movement packet's position change (`handleMovePlayer`
    `clientDeltaMovement`; ZERO if a tick had none), its y only if not on the ground; the
    server uses the rotation in the use packet (wrapped). The use goes out at tick start, so
    the known movement is the last tick's.
  - pearl from feet x/z, eye y - 0.1F: velocity -0.03 y, x0.99F, move; wind charge from eye
    height, constant velocity. Pearl's spawn packet comes **inside a bundle** (missed it at
    first: never exact, never fired) - it gives the exact start incl. the spread.
  - hit: the pearl's move must **enter** the wind charge's box (0.3125, from 0.15 below its
    position) grown by `clamp((tickCount - 2)/20, 0, 0.3)` - `getEntityHitResult` is
    `bb.clip(from, to)` only, starting inside misses (counting "inside" rated angled shots
    90%+ that missed). The pearl ticks first; the wind charge is at its previous position.
  The solver: every fire tick x meeting point, aimed centred, plus straight up and at the
  camera's yaw (no turn), only shots the camera can turn to in time (yaw+pitch distance -
  near straight up a yaw swing counted as 9 ticks made every shot late), rated by **hit
  rate over 200 spread samples x the server a tick early/on time/late** (client ticks vs
  server ticks; head-on meetings with the falling pearl miss on a tick, chases don't).
  Highest catch with 85%+, else the best rate. MaceAssist locks a plan (re-checked every
  tick; a new plan each tick made the camera chase), fires on the actual rotation's rate.
  Throws: steeper than 45° waits for a jump, flatter for a sprint-jump, thrown on the first
  airborne tick (the jump in the pearl's speed). Launch first waits for its own wind charge
  cooldown (<= 2 ticks) before throwing - the sure window is 2-4 ticks after the pearl.
  Gametest `MaceTriggerTest` (`gametest mace -parts catch` runs it alone, first): straight
  up 5/5 (~35 blocks), 70° 4/5, Launch first 3/5 (33); 30°/10° 0/5 in game though the
  simulation says ~95% - not found yet. A solve is ~1.7 ms. **Chaining** (checkbox, off):
  catch after catch until a fresh right-click of yours. A catch that never gets a good shot lasts
  until its pearl lands (~90 ticks) and the next throw follows; until 2026-12-31 the chain gave up
  after 60 ticks, so one miss ended it.
- **Cobweb on right click** (default on): a fresh right-click on a block with a sword puts a
  cobweb there from the hotbar (offhand: vanilla does it, the sword has no use), before Wind on
  right click. Placed the tick after the click and switched back the tick after that (vanilla's
  own sword click goes out in the click's tick; `PacketOrder`). Fresh clicks are `keyUse` held now
  but not last tick **or** a `RightClickEvent` this tick - polling `isDown` alone missed taps
  shorter than a tick (wind charges had the same blind spot).
- Item detection uses `ItemTags.SWORDS/AXES/SPEARS/CHEST_ARMOR` (the mod used
  `item.toString().contains("sword")`).
- **Mannequins**: `net.minecraft.world.entity.decoration.Mannequin extends Avatar`, and in 26.1.2
  `Player extends Avatar` too — so `instanceof Player` does **not** match a mannequin. Targeting is
  explicit checkboxes: players / mannequins / hostile (`instanceof Enemy`) / passive `Mob` /
  `ArmorStand`.
- `slamAttacking` is a re-entrancy guard for the stun slam's own `MC.gameMode.attack` calls only.
  Trigger-bot hits deliberately flow through `onPlayerAttacksEntity` so they get the same swaps a
  manual click gets.
- Trigger-bot clicks run `tryLungeSwap()` only when `Attribute swapping` is off (otherwise the spear
  switch would throw away the lined-up mace hit). Manual clicks always lunge-swap.
- `Swap scope` (All / Weapons only) gates **both** the mace swap and the stun slam's axe swap.
- Auto chestplate records the slot, uses the chestplate, and switches back inline in the same call
  (packet order: SetCarriedItem → UseItem → SetCarriedItem).
- `selectSlot()` sets `inventory.setSelectedSlot(slot)` and then calls
  `IMC.getInteractionManager().syncSelectedSlot()` (vanilla's own sync), so the slot is sent once,
  immediately, and vanilla doesn't send it again on the next attack or tick.
- Aim-assist sliders step 0.5; `Min fall distance` defaults to 1.5 and gates on `player.fallDistance`
  (the mod only checked downward velocity).
