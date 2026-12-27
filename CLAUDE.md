# Exchange Life: handoff for Claude Code

Server-side Fabric mod for a ~10-player SMP called Exchange Life, based on the Life Series (Last Life above all). Its own twist is the Exchange, where the server sells one life a day at a random price (since 1.2.0; before that, players sold their own). Since 1.1.0 players can also give a life directly with `/givelife`. Players join with vanilla clients. The README has the rules and every command; keep it in step with the code.

## Targets

- Minecraft 26.4. (26.4.1 also exists, with Fabric API `0.169.5+26.4.1`. The owner hasn't said which the server runs, so the build targets 26.4. Ask before switching.)
- Fabric Loader 0.20.1, Loom `1.19-SNAPSHOT` (resolves to 1.19.7), Gradle 9.8.0 (wrapper in the repo), Fabric API `0.169.4+26.4`, Java 25.
- Build plugin `net.fabricmc.fabric-loom`. 26.x is unobfuscated: no mappings line, plain `implementation` dependencies.
- Building needs a full JDK 25 with `javac`, not just the runtime (Fedora: `java-25-openjdk-devel`).

## Build, test, deploy

- `./gradlew build` produces `build/libs/exchange-life-1.2.0.jar`. That's the deployable jar; the `-sources` jar is not.
- `./gradlew runGameTest` runs the server gametests. All 33 pass: 10 in `MarketGameTest`, 5 in `SessionGameTest`, 9 in `TransferGameTest`, 8 in `ShopGameTest`, and 1 that comes with the test setup.
- GitHub: `numycode/exchange-life` (public, MIT). `.github/workflows/build.yml` tests every push; a `v<mod_version>` tag also publishes a release with only the mod jar (steps in the README). Never commit player data, server addresses or `dist/`.
- Deploy: put `exchange-life-1.2.0.jar` and Fabric API `0.169.4+26.4` in the server's `mods/`, on a Fabric 26.4 server with loader 0.20.1. Clients need nothing.
- Data lives in `<world>/exchangelife.json`. If that file can't be read, the server refuses to start; it doesn't overwrite it. Fix or remove the file. The shop's prices are in `config/exchangelife-shop.json`; a broken one only logs warnings.

## State (2026-12-18; 1.1.0 added 2026-12-23, 1.2.0 on 2026-12-24)

- Builds, all gametests pass, and the mod booted on a real dedicated server: zero errors, the 5 life teams created, console commands working, the data file written and reloaded on a second boot.
- The owner joined that server with a vanilla client and confirmed it worked well. That was before the Bogeyman, the lives roll, the session timer and the op life tools were added (change log 20–27). Those have passed gametests and a server boot, but nobody has seen them on a real client yet.
- 1.1.0 (`/givelife`) is live on the real server and loaded with no errors. A real `/givelife` between two players is still untested.
- 1.2.0 (the server's shop) has passed gametests and dedicated server boots, including 1.1.0 save → 1.2.0 → 1.1.0 → 1.2.0. It isn't deployed, and no real client has seen it.
- These are the first two of three pieces for running the server 24/7. The everyday Bogeyman comes later; don't build it until asked.

## Files (`src/main/java/com/exchangelife/`)

- `ExchangeLife` holds `LOGGER` and registers events: server start (load store, set up teams, start the shop), stop (save), join, death (the Bogeyman kill check, then the life loss), respawn, the server tick (scheduler, session timer, and a shop check once a second), and commands.
- `LifeManager` holds lives, teams and colours, join/death/respawn handling, elimination (lightning, title, spectator), titles (`showTitle`, `announce`), `livesText`, `adminSet`, `randomizeAll` (the op lives roll with a slot-machine title), `revive` (every 0→lives path: teleport to the highest solid block at their x/z inside the border, else world spawn, then survival), and a small tick scheduler (`later`, `tick`; not kept over restarts).
- `Session` handles sessions with an optional timer in minutes (`start`, `end`, `togglePause`, `status`, `tick`, `format`). It picks up to `bogeymanCount` Bogeymen 10 s after the start (`reveal`), cures on killing a non-red player (`onKill`), handles `/bogeyman fail` (`selfFail`), and drops failed Bogeymen to 1 life (`fail`). A `generation` counter stops an old countdown firing into a newer session.
- `LifeStore` is JSON persistence. `Data` holds players, the listing, claims, `lastListed` (epoch ms), `lastItem`, `announced`, `owedLife` (see `Shop`), `session`, `paused`, `ticksLeft` (-1 = no limit; saved once a minute and on stop), `revealed`, `bogeymen` (uuids not yet cured) and `bogeymanCount`. `PlayerRec`, `Listing` and `Claim` are nested classes. `PlayerRec` also holds `lastGift` (epoch ms of their last `/givelife`) and `giftsFrom` (givers to name at their next join).
- `Shop` puts up the server's life: `start` (load the config, return a pre-1.2.0 player listing, check), `check` (a new life if one is due, and the chat message once someone is online), `lastDrop` (the latest noon, from the local date), `roll`, `parse` (config). `DROP_TIME`, `ZONE` and `DEFAULT_POOL` are at the top. `check` runs at start, on join and once a second. It compares saved real time, because an empty server pauses and doesn't tick.
- `Listing.seller` is `Shop.SELLER` (the all-zero uuid) for the server's lives. Keep it: 1.1.0 calls `seller.equals` and `UUID.fromString` on it, so null or free text would break a downgrade. Any other seller means a player's listing from before 1.2.0. That life goes back through `owedLife`, saved together with the lives, so it's returned once; at the cap it waits for a join with room.
- `Market` handles buying (`buy`), `adminClear`, delivery of payment owed from before 1.2.0 (`deliverClaims`; nothing adds claims any more), and plain-payment checks (`countPlain`, `isPlain`).
- `Transfer` handles `/givelife` (`give`) and the notices for lives received while offline (`deliverNotices`, called by `onJoin`). The rules most likely to change are constants at the top: `COMMAND`, `COOLDOWN_HOURS`, `MIN_LIVES`, `BOGEYMAN_CAN_GIVE`.
- `MarketMenu` is the vanilla 3-row chest GUI. It cancels every click except a plain left-click on the buy slot, and only buys the listing it showed.
- `ModCommands` registers the player commands `/lives`, `/session`, `/bogeyman fail`, `/market`, `/givelife`, `/claim`. The op commands are `/exchangelife lives|setlives|addlives|removelives|randomizelives|bogeymen|session start [minutes]|session pause|session end|clearmarket`. `livesCommand` builds set/add/remove from one player lookup; `playerArgument` is the shared player-name argument.
- `ItemLookup` does item id ↔ item via `BuiltInRegistries.ITEM`, and price text.
- `src/gametest/` holds the test mod `exchangelife-test` (entrypoint `fabric-gametest`), `MarketGameTest`, `SessionGameTest`, `TransferGameTest` and `ShopGameTest`.

## Game rules as built (the README is the source of truth)

- New players have 3 lives until an op runs `/exchangelife randomizelives` at the start of the season. That rolls 2–6 for everyone, revives eliminated players, and removes the life for sale (the next one comes at noon). Cap is 6; 1 life lost per death.
- Colours: dark green 4–6, green 3, yellow 2, red 1, gray 0. Every lost life shows everyone a title. At 1 life chat announces the player "may attack anyone"; that's a player rule, not enforced. At 0: lightning, a title, a broadcast, and spectator on respawn.
- Kills never give lives, red players included. Between players, lives move only through `/givelife`.
- Market: the server puts up one life a day at 12:00 America/Chicago, for a random item and amount from the pool, never the same item twice in a row. It replaces an unsold one; missed days give one life, not a backlog. Buyers need 1–5 lives and pay with plain (undamaged, unenchanted, unnamed) items from their inventory, which are destroyed. Buyers are anonymous in chat and logged in the console.
- `/givelife <player>`: one life per giver every 24 real hours, with or without a session. The giver needs 2+ lives and can't be an uncured Bogeyman; the target can't be the giver or at the cap. A target at 0 comes back red with 1 life, at their next join if offline. Private messages only, plus a console log. Refusals change nothing.
- Sessions: an op starts one, with or without minutes. At 10 s, up to N online players with 2+ lives become secret Bogeymen. Killing a non-red player cures a Bogeyman. Uncured Bogeymen drop to 1 life when the session ends (by an op, or when the timer hits zero). `/bogeyman fail` takes the penalty early. The timer warns at 30/10/5/1 min, counts down the last 10 s, and can be paused.

## Owner decisions (don't undo these without asking)

- Only the server sells lives, one a day at a random price; `/selllife` and `/cancellife` are gone (2026-12-24). This replaces the player market and the decision about taking the seller's life at listing time.
- The Nether is disabled, so no price may need it.
- Suggested by Claude and not confirmed, so keep them easy to change: noon America/Chicago, no item twice in a row, replacing an unsold life, one life after missed days, one on first start, the chat message, and every item and amount in the pool.
- Players give lives with `/givelife` (2026-12-23). The owner called the 24-hour limit, the last-life rule, the Bogeyman rule and the command name suggestions, so keep them easy to change.
- Red players get nothing for kills.
- The hunter is called "Bogeyman" (the owner's choice).
- The lives roll is an op command for the start of the season, not automatic on join.
- No life counts in the player list, because dark green hides 4–6 on purpose.
- Exchange Life is meant to draw on the whole Life Series, not only Last Life. No other season's mechanics (Third Life, Double Life, Limited Life, Secret Life and so on) have been chosen yet. Ask which before building any.

## Reference: LifeSeries (github.com/Mat0u5/LifeSeries)

- The owner pointed to this mod and its wiki (mat0u5.github.io/LifeSeries-docs) as the model. Their words: "you can base our code off of it, just don't copy".
- Its license (LFE-1.0) lets you view the source for personal use but bars using any portion of it in a distributed work. Take rules and behaviour from it (the wiki first) and write all code yourself. Never paste or closely paraphrase its code.
- Last Life rules from the wiki that we match: 2–6 starting lives; the colours above; spectator at 0; red may attack anyone; only non-red players can be the Bogeyman; cured only by killing a non-red player; failure drops to the last life; the pick is secret.
- Wiki features we don't have: `/claimkill` for indirect kills; adding or removing time on a running timer; an always-on timer display; the enchanting-table blacklist.

## 26.4 API facts (checked with javap, not guessed)

Check signatures against `~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged-deobf/26.4/minecraft-merged-deobf-26.4.jar`.

- The command tree is serialized. Brigadier `IntegerArgumentType`/`StringArgumentType` and lambdas in `.requires`/`.suggests` compile but crash at world load. Use `net.minecraft.commands.arguments.IntegerArgument`/`StringArgument` (`integer()`, `integer(min)`, `integer(min, max)`), `Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS)`, and `SuggestionProviders.serverOnly(...)` with `SuggestionContext.suggest(...)`. Lambdas in `.executes` are fine. Every command runs through the real dispatcher in `commandsParseAndRun`, and the server boots with them.
- `ItemArgument.item()` takes no arguments; `ItemInput.createItemStack(int)` works.
- `ClickType` is now `net.minecraft.world.inventory.ContainerInput` (PICKUP, QUICK_MOVE, SWAP, CLONE, THROW, QUICK_CRAFT, PICKUP_ALL).
- `PlayerTeam.setColor(Optional<TeamColor>)`. Team colours are `net.minecraft.world.scores.TeamColor`; `textColor()` gives a `TextColor`.
- Entity type constants are in `EntityTypes` (e.g. `EntityTypes.LIGHTNING_BOLT`). `EntityType#create(Level, EntitySpawnReason)` exists.
- `ServerPlayer#playNotifySound` is gone. Send `new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), source, x, y, z, vol, pitch, seed)` on `player.connection`. Some `SoundEvents` are `Holder`s (e.g. `UI_BUTTON_CLICK`, `NOTE_BLOCK_*`); the code only uses plain `SoundEvent` ones.
- Colour item constants are `ColorCollection`s, e.g. `Items.STAINED_GLASS_PANE.gray()`.
- `ResourceLocation` is now `net.minecraft.resources.Identifier` (`Identifier.tryParse`); `Registry#getOptional(Identifier)` exists.
- `GameProfile#name()`, `ChestMenu#sendAllDataToRemote()`, `ItemStack#getComponentsPatch()`, `PlayerList#saveAll()`, `ClientboundSetTitleTextPacket`/`ClientboundSetSubtitleTextPacket`/`ClientboundSetTitlesAnimationPacket(int,int,int)`, `ServerPlayer#hasDisconnected()` and `DamageSource#getEntity()` all exist as used.
- Fabric: `CommandRegistrationCallback` passes `(dispatcher, buildContext, selection)`; `ServerTickEvents.END_SERVER_TICK` exists.

## Gametests

- Set up in `build.gradle` with `fabricApi { configureTests { createSourceSet = true; modId = "exchangelife-test"; enableClientGameTests = false } }`.
- Tests share `LifeManager.store`, so each calls `reset()` first. All tests in a batch start on the same tick. Tick-delayed tests (the countdown) do their setup a few ticks in, after the synchronous tests have run.
- `MarketGameTest` covers:
  - a purchase adds a life and destroys the payment, only plain stacks pay, and payment is taken across slots
  - buyers at 0, at the cap or short on items lose nothing; of two buyers at once only one pays
  - the GUI only buys the listing it showed, and other clicks do nothing
  - death count, team colours, elimination, spectator on respawn
  - admin set, clamping, game mode
  - payment owed by an old save waits while the inventory is full, then `/claim` delivers it once
  - every market, life and session command, including op permission
  - an unreadable data file stops the load and stays untouched
- `SessionGameTest` covers:
  - new players start with 3, and the roll gives 2–6, revives eliminated players and clears the listing
  - the Bogeyman is never red
  - self-kills, being killed and killing a red player don't cure; killing a non-red player does
  - several Bogeymen and `/bogeyman fail`
  - the timer pauses, runs, ends at zero and punishes on timeout
  - no re-pick, and no pick after an early end
  - the real 10 s countdown, including end-and-restart within it
- `TransferGameTest` covers:
  - one life moves, with or without a session, and only the two players are told
  - every refusal leaves both players' lives and the giver's day unchanged
  - a Bogeyman is refused privately, then can give once cured or once the session ends
  - the cooldown uses real time, survives a reload of the data file, and 1.0.1 files still load
  - online, offline, death-screen and End-void revives; each happens once, also with a join and a transfer in the same tick, in either order
  - its players are real `ServerPlayer`s that quit and rejoin through vanilla's `PrepareSpawnTask`, so the offline-revive branch in `onJoin` is tested here
  - mutation-checked: removing any limit, the saved cooldown, the once-only revive check or the revive on join each makes a test fail
- `ShopGameTest` covers:
  - every pool row reaches every amount in its range, and no item repeats back to back
  - first start, noon, missed days, a restart mid-day, and both daylight saving changes
  - an overdue life goes up on join, and chat says so once
  - broken config rows and files, unknown items, an empty pool
  - a player's listing from a 1.1.0 save comes back once: offline, at 0, at the cap, after repeated restarts
  - mutation-checked: the repeat rule, the daylight saving handling, the check on join, the single announcement, the cap and the once-only return each make a test fail when removed
- Mutation-checked: undoing the plain-items fix, the stale-GUI fix, the refuse-broken-file fix, the countdown generation check, or timer pausing each makes a test fail.
- `GameTestHelper.makeMockServerPlayerInLevel()` is deprecated for removal. Mock players override `gameMode()` to CREATIVE, so `isSpectator()` is always false on them; tests read `p.gameMode.getGameModeForPlayer()`. For real game modes and rejoins, use the `player` and `join` helpers in `TransferGameTest`.
- Not testable without a client: how titles, sounds and chat look.

## Known limits

- A server restart during the 10 s countdown leaves the session running with no Bogeyman. The op ends it and starts again.
- If only one player with 2+ lives is online, they're always the Bogeyman.
- A Bogeyman who is offline when the session ends still drops to red. They can use `/bogeyman fail` before leaving.
- After a downgrade to 1.1.0 and back, the shop has forgotten its last drop, so a new life goes up at once and may repeat the last item.
- `setlives`/`removelives` to 0 is quiet: spectator, but no lightning or elimination title.
- `randomizelives` has no confirmation; running it mid-season re-rolls everyone.
- `onJoin` returns any player who rejoins as a spectator with lives left to survival, ops included (marked with a `shortcut:` comment).

## Change log

Build
1. Generated the Gradle 9.8.0 wrapper (distribution checksum verified).
2. Fixed compile errors with javap-verified 26.4 APIs: `TeamColor`, `EntityTypes.LIGHTNING_BOLT`, the sound packet instead of `playNotifySound`, `Items.STAINED_GLASS_PANE.gray()`.

Review fixes
3. `LifeStore.load` throws on an unreadable file instead of continuing with empty data, which would have wiped everyone's lives on the next save.
4. `MarketMenu` remembers the listing it showed and refuses to buy if it changed.
5. Payment only takes plain stacks (`Market.isPlain`), so damaged or enchanted items don't pay and come out as new ones.
6. `onJoin` returns a player who rejoins as a spectator with lives left to survival, for revives done while they were offline.
7. `Market.buy` calls `PlayerList#saveAll()`, so a crash can't roll back inventories while the JSON keeps the trade.
8. `ItemLookup.find` uses the registry instead of its own cache.
9. README build steps: full JDK needed; the wrapper is in the repo.

Life Series feel (market-only kept at the time)
10. Death titles and sounds for everyone, with the player's name in their new colour.
11. At 1 life: chat broadcast "<name> is now RED and may attack anyone."
12. `/lives` shows your own lives, in your colour, only to you. The commands and look are our own; nothing is copied from other Life Series mods.

UX pass
13. The market GUI shows whether you can afford the price, and says damaged or enchanted items don't count.
14. Clicking the empty-market barrier does nothing.
15. The buyer gets a "+1 Life" title and the totem sound.
16. On join, a seller is told when payment arrived, and to `/claim` if it didn't all fit.
17. Eliminated players get a message on respawn; online players are told when an admin changes their lives.
18. Bare `/selllife` prints usage; the welcome message points to `/lives` and `/market`.

Tests
19. Added the gametest source set and `MarketGameTest`.

Last Life round
20. Random start lives on first join (later replaced by item 25).
21. Sessions and the Bogeyman: `/exchangelife session start|end`, a 3-2-1 countdown, a secret pick at 10 s among online players with 2+ lives, and "You are NOT the Bogeyman" for the rest.
22. A Bogeyman kill cures them. `session end` drops an uncured Bogeyman to 1 and announces it. A Bogeyman who rejoins mid-session is reminded privately.
23. Red players get nothing for kills.
24. The owner joined a test dedicated server with a vanilla client and confirmed it worked well.
25. The lives roll became the op command `/exchangelife randomizelives`; new players start with 3 until then.
26. From the LifeSeries wiki: only killing a non-red player cures a Bogeyman.
27. From the wiki gap list (all chosen by the owner):
    - the session timer (`session start [minutes]`, warnings, final countdown, auto-end, `session pause`, `/session`)
    - `/bogeyman fail`
    - several Bogeymen (`/exchangelife bogeymen <count>`)
    - op life tools (`lives`, `addlives`, `removelives`)
    - The data field `bogeyman` became the list `bogeymen`; an old `bogeyman` key is ignored.
28. The owner reviewed the vision and chose to keep the market taking the life at listing time (see Owner decisions).

## Rules for this project

- Keep it server-side only. Clients must not need the mod.
- Keep the rules as in the README and the owner decisions above. Update the README with any rule change the owner asks for.
- Make small, reversible changes. Don't add features that weren't asked for.
- Check Minecraft signatures with javap against the Loom cache jar; don't guess.
- Write all code yourself; LifeSeries is a reference for rules only (see its license above).

Dec 19 group test (1.0.1)
29. Revive fix: a revived spectator was switched to survival in mid-air and died of fall damage. `LifeManager.revive` now moves them to the ground first (adminSet, randomizeAll, onJoin). `adminAndOfflineRevive` checks it; mutation-checked.
30. Each Exchange purchase logs `[Exchange] <buyer> bought a life from <seller> for <item> x<amount>` to the console. Chat stays anonymous.

Life transfers (1.1.0, 2026-12-23)
31. `/givelife <player>` in the new `Transfer` class, with `lastGift` and `giftsFrom` in `PlayerRec`.
32. `onJoin` now runs on `ServerPlayerEvents.JOIN` (end of the join) instead of `ServerPlayConnectionEvents.JOIN`, which fires before the player is in the world. A revive there that fell back to world spawn from another dimension (eliminated over the End void, for example) left the player in both dimensions.
33. `adminAndOfflineRevive` loads its chunk first. It failed at random in fresh test worlds, before 1.1.0 too.

The server's shop (1.2.0, 2026-12-24)
34. New `Shop` class with the config file `config/exchangelife-shop.json`. Removed `/selllife`, `/cancellife`, `Market.list`, `Market.cancel` and paying sellers.
35. `/market` no longer mentions a seller, and `clearmarket` only removes the life. `/claim` stays for payment owed by older saves.
