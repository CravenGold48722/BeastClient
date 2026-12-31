# AntiHide (user, 2026-12-31)

Shows players in `/hide` as who they are: real skin, name tag and tab list entry, looking like
everyone else's. `hacks/AntiHideHack`, `hacks/antihide/{AccountLookup,NameReveal}`, four
`AntiHide*Mixin`s plus a line in `LivingEntityRendererMixin`; command `.antihide`.

## How /hide works (researched, not from the guide)

From the source of a DonutSMP replica (UltimateDonutSMP-V2: `HideProtocolLibBridge`,
`HideIdentityPolicy`):

- The profile in the player info packet gets another name and other textures but **keeps its ID**.
- A team `udsh_...` with name tag visibility "never" switches the name tag off. Its members are the
  alias **and the real name**.
- A text display with the alias in scrambled (`§k`) text rides on the player instead.
- The tab list entry gets the scrambled alias as its display name.

DonutSMP's own `/hide` "scrambles your username and skin" (fan wiki); replicas leave chat and tab
alone. On macesmp.net hidden players still chat under their real names (the user's logs). What its
packets look like is **not known** - no recording exists. `.antihide` next to a hidden player shows
what there is to go by (ID, whose skin, team) if the reveal fails there.

`§k§n§o§8...` "names" in the fight recordings are PvPHQ's, with IDs Mojang doesn't know: not /hide.

## Who is hidden

1. **Skin data signed by Mojang that names the profile's own ID and name:** nothing hidden, nobody
   is asked. That's nearly everyone on an online-mode server.
2. **Otherwise** the ID's account is asked from Mojang's session server (one request at a time, at
   most 2 per second, a minute's pause when rate limited, every answer once). Another name than the
   shown one = hidden. Same name with another skin = just a skin, left alone.
3. **No such account** (made-up ID, or an NPC) - only with proof, never a guess:
   - the entity ID belonged to a player seen under their own name (a player keeps it while online), or
   - the real name is the only other one in their team, and nobody else here has it.

The guide's other idea, picking unknown names from command suggestions, has no link between a name
and a player: it would put strangers' names on NPCs. Left out.

## What you see

- The profile stays the server's; name and skin are replaced where they're read
  (`Player.getName`/`getDisplayName`, `PlayerInfo.getSkin`, the tab list's name and sort keys). So
  friends, ESPs and so on know the real name, and `NpcUtils` has to use the profile's name.
- Name and skin change together, once the skin is downloaded.
- The scrambled text display isn't drawn and the vanilla name tag is back, with vanilla's rules
  (invisible, sneaking, F1). If the server draws **everyone's** name tag with a text display
  (`tagsAreDisplays`, judged by players who aren't hidden), the real name goes into it instead.
- `NameReveal` keeps everything around the name (rank, color, hearts).
- Hide a text display with `state.textRenderState = null`: that's what `hasSubState` checks; a null
  `cachedInfo` crashes.
- NameProtect also covers the revealed names.

## Tests

`AntiHideTest` (unit: texts and parsing) and gametest `antihide`: the replica's packets for two real
accounts, asked from Mojang for real, a server with display name tags, a made-up ID and an NPC.
