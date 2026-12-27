# Exchange Life

Server-side Fabric mod for the Exchange Life SMP. Players join with vanilla clients; only the server needs the mod.

Every player has a limited number of lives and becomes a spectator at 0. The server sells one life a day for a random price, players can give each other lives, and timed sessions secretly pick a Bogeyman who has to kill someone or drop to their last life.

Target: Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.4+26.4, Java 25.

## Rules

- New players start with 3 lives. At the start of the season an op runs `/exchangelife randomizelives`: every player rolls 2–6 lives (online players see a rolling title). Hard cap 6 (`MAX_LIVES` in `LifeManager.java`), 1 lost per death.
- Every lost life shows everyone an on-screen title with the player's name, plus a sound.
- 1 life (red): server-wide announcement. Red players may attack anyone; this is a player rule, not enforced by the mod.
- 0 lives: lightning strike, "eliminated" title, server-wide announcement, Spectator Mode on respawn.
- Name colors: 4-6 dark green, 3 lime, 2 yellow, 1 red, 0 gray.
- Only the server sells lives, on the Exchange. Between players, lives move only through `/givelife`. Kills never give lives, even for red players.

## The Exchange

- The server puts up one new life every day at 12:00 America/Chicago, and chat says what it costs. If nobody is online then, chat says so when the next player joins.
- The price is a random item from the price pool and a random amount in that item's range. The same item never comes up twice in a row.
- There is never more than one life for sale: an unsold life is replaced by the next day's. If the server slept through one or more days, one new life goes up, not a backlog. On its first ever start the shop puts one up right away.
- Buy it with `/market`. You need 1 to 5 lives and the full price in your inventory, in plain items: undamaged, unenchanted, unnamed. The payment is destroyed.
- Chat says that someone bought a life, not who. The server console logs the buyer, the item and the amount.

### Price pool

The server creates `config/exchangelife-shop.json` on its first start:

```json
{
  "minecraft:amethyst_shard": "32-64",
  "minecraft:spyglass": "3-6"
}
```

(shortened; the real file has 12 items). Each line is an item id and its lowest and highest amount, both included. Add, change or remove lines, then restart the server.

- A broken amount falls back to that item's default. An item without a default is skipped. An amount above 36 stacks counts as broken, because nobody could carry it.
- An unknown item is skipped. If the whole file is missing or isn't valid JSON, the default pool is used.
- Each of these logs a warning. An item you removed stays removed. With no usable items at all, no lives are sold.
- With only one item left in the pool, that item does repeat.

The time and time zone are constants at the top of `Shop.java`.

### Upgrading from 1.1.0 or older

- A life a player still had listed goes back to them at the first start, even if they're offline or eliminated, and they're told when they next join. If they already have 6 lives, it waits until they join with room for it.
- Payment still owed to a seller arrives when they join, or with `/claim`.
- You can go back to 1.1.0 with the same save. It sells the server's last life as a normal listing, and puts up no new ones. A life still waiting for a player at 6 lives is lost.

## Giving a life

`/givelife <player>` moves one of your lives to another player, online or offline, with or without a session running.

- You can give one life every 24 real hours. The wait keeps running while the server is paused or off.
- You need 2+ lives (you can't give your last one), you can't give to yourself, and nobody can go above 6.
- A Bogeyman can't give a life until they're cured, they fail, or the session ends. Only they are told why.
- An eliminated player comes back red with 1 life, on solid ground. If they're offline, that happens when they next join.
- Only the two players are told, and the giver's name is shown to the receiver. If the receiver is offline, they're told when they next join. The server console logs who gave a life to whom.
- A refused transfer changes nothing and doesn't use up the day.

The command name, the wait, the lives needed and the Bogeyman rule are constants at the top of `Transfer.java`.

## Sessions and the Bogeyman

- An op starts each play session with `/exchangelife session start [minutes]`. With minutes, the session has a timer: chat warns at 30, 10, 5 and 1 minutes left, the last 10 seconds count down on screen, and the session ends by itself. Without minutes, an op ends it with `/exchangelife session end`. Ops can pause and resume the timer for breaks. Anyone can check the time left with `/session`.
- 10 seconds after the start, random online players with 2+ lives are secretly made Bogeymen. It's one per session unless an op sets more with `/exchangelife bogeymen <count>`. Everyone else with 2+ lives sees "You are NOT the Bogeyman."
- A Bogeyman must kill a non-red player (2+ lives) before the session ends. That kill cures them; killing a red player doesn't count.
- When the session ends, every Bogeyman who wasn't cured drops to 1 life (red), and the server is told who failed. A Bogeyman who has to leave early can run `/bogeyman fail` to take the penalty right away.

## Commands

| Command | Who | What |
|---|---|---|
| `/lives` | Anyone | Shows your own lives, in your name colour. Only you see it |
| `/session` | Anyone | Shows the time left in the session |
| `/bogeyman fail` | A Bogeyman | Gives up now: drops you to 1 life, for when you have to leave before the session ends |
| `/market` | 1 to 5 lives | Opens the Exchange GUI; click the life to buy it |
| `/givelife <player>` | 2+ lives | Gives one of your lives to that player, once every 24 hours |
| `/claim` | Anyone | Collects payment still owed for a life sold before 1.2.0 |
| `/exchangelife lives` | Op level 2 | Lists every player's lives, including offline players |
| `/exchangelife setlives <player> <0-6>` | Op level 2 | Works for offline players by name |
| `/exchangelife addlives <player> <amount>` | Op level 2 | Adds lives, up to 6 |
| `/exchangelife removelives <player> <amount>` | Op level 2 | Removes lives; at 0 the player becomes a spectator |
| `/exchangelife randomizelives` | Op level 2 | Rolls 2–6 lives for every player, revives eliminated ones, and removes the life for sale. Meant for the start of the season |
| `/exchangelife bogeymen <count>` | Op level 2 | How many Bogeymen each session picks (default 1) |
| `/exchangelife session start [minutes]` | Op level 2 | Starts a session, with a timer if minutes are given; picks the Bogeymen after a 10-second countdown |
| `/exchangelife session pause` | Op level 2 | Pauses the session timer; run again to resume |
| `/exchangelife session end` | Op level 2 | Ends the session; uncured Bogeymen drop to 1 life |
| `/exchangelife clearmarket` | Op level 2 | Removes the life for sale. The next one goes up at the usual time |

Data is stored in `<world>/exchangelife.json`.

## Build

1. Install a full JDK 25, not just the runtime (on Fedora: `java-25-openjdk-devel`), and set `JAVA_HOME`.
2. Run `./gradlew build` (on Windows: `gradlew.bat build`). The first run downloads Minecraft and takes a few minutes.
3. Put `build/libs/exchange-life-1.2.0.jar` (not the `-sources` jar) in the server's `mods/` folder, together with Fabric API 0.169.4+26.4.

## Make a release

1. Set `mod_version` in `gradle.properties` (for example `1.2.1`), update the jar name under Build, then commit and push.
2. Tag that commit with the same version and push the tag: `git tag v1.2.1 && git push origin v1.2.1`.

GitHub then checks that the tag matches `mod_version`, runs the tests, builds the jar and publishes a release with only `exchange-life-1.2.1.jar` attached. If a check fails, there is no release. The tests also run on every push.

## License

[MIT](LICENSE)
