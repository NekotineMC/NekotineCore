# Bots for your Nekotine minigame

`bots` adds fake players to your game: to fill a lobby, or to play whole games with nobody online as a test.

A bot is a **real player with no client behind it**. It is in `getOnlinePlayers()`, fires `PlayerJoinEvent` and `PlayerQuitEvent`, and all it does reaches the server as the packets a client sends. Your game code treats it as a human, with no `if (isBot)`.

The library gives you a body and ways to move and fight with it. What a bot wants is up to you: you write its *brain*. Commands are yours too, the library ships none.

This guide shows how the parts fit together. The Javadoc of each class has the exact rules.

1. [Setup](#1-setup)
2. [The smallest bot](#2-the-smallest-bot)
3. [A bot with a brain](#3-a-bot-with-a-brain)
4. [Roster: spawn, remove, wipe](#4-roster-spawn-remove-wipe)
5. [Tick and controls](#5-tick-and-controls)
6. [Control port and priority](#6-control-port-and-priority)
7. [Finding a path](#7-finding-a-path)
8. [Walking](#8-walking)
9. [Melee](#9-melee)
10. [When something fails](#10-when-something-fails)
11. [Testing](#11-testing)
12. [What bots do not do well](#12-what-bots-do-not-do-well)

| Package | Gradle module | Holds |
|---|---|---|
| `fr.nekotine.core.bot` | `bots` | `BotRoster`, `Bot`, `BotTickEvent`, `BotWipe`, `BotState`, `BotsUnavailableException` |
| `fr.nekotine.core.navigation` | `core` | `Body`, `BodyControls`, `ControlPriority`, `MovementKeys`, `PathFinder`, `PathRule`, `BlockView`, `Passage`, `PathWalker`, `WalkStatus`, `Pace` |
| `fr.nekotine.core.navigation.astar` | `core` | `AStarPathFinder` |
| `fr.nekotine.core.combat` | `core` | `MeleeController`, `MeleePositioning` |
| `fr.nekotine.core.util` | `core` | `MathUtil` |

`core` only uses the Paper API. `bots` uses the server's internals, so it works with **one Minecraft version**: the one of `paper-devbundle` in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml). Run your server on that version.

## 1. Setup

You need JDK 25, Gradle 9.4.1 (copy NekotineCore's wrapper) and, on the server, a [ProtocolLib](https://github.com/dmulloy2/ProtocolLib) build for that Minecraft version.

NekotineCore is not published: add it as a git submodule. `bots` is on the branch `bot` until that branch is merged into `dev`. The second command also fetches the test harness, a submodule of NekotineCore.

```sh
git submodule add -b bot https://github.com/NekotineMC/NekotineCore.git
git submodule update --init --recursive
```

`settings.gradle.kts` builds NekotineCore with your plugin, and reuses its version catalog, so that your Paper version is always the one of `bots`:

```kotlin
pluginManagement {
    includeBuild("NekotineCore/paper-junit-server") // for tests, see "Testing"
}

rootProject.name = "MyGame"
includeBuild("NekotineCore")
includeBuild("NekotineCore/paper-junit-server")

dependencyResolutionManagement {
    versionCatalogs {
        create("nekotine") { from(files("NekotineCore/gradle/libs.versions.toml")) }
    }
}
```

`build.gradle.kts`:

```kotlin
plugins {
    java
    alias(nekotine.plugins.paperweight.userdev)
    alias(nekotine.plugins.shadow)
    id("fr.xxgoldenbluexx.paper-junit-server") // for tests
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.org/repository/maven-public/") // CommandAPI
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(25)) }
}

dependencies {
    paperweight.paperDevBundle(nekotine.versions.paper.devbundle.get())
    implementation("fr.nekotine:core")
    implementation("fr.nekotine:bots")
}

tasks.shadowJar {
    archiveClassifier = ""
    relocate("dev.jorel.commandapi", "fr.nekotine.core.commandapi")
}

tasks.jar {
    archiveClassifier = "noshadow"
}

// for tests
paperJunitServer {
    targetPlugin = "MyGame"
    pluginJar = tasks.shadowJar.flatMap { it.archiveFile }
    bundle = layout.projectDirectory.dir("test-bundle")
}
```

`core` and `bots` are plain jars. **Your plugin shades both**, once, and leaves their packages as they are; only CommandAPI, which `core` brings, moves. Keep your own classes out of `fr.nekotine.core`, which `core` scans for its modules.

`src/main/resources/paper-plugin.yml` (a Paper plugin, not a `plugin.yml`):

```yaml
name: MyGame
version: 1.0.0
api-version: '26.2'
main: com.example.mygame.MyGame
dependencies:
  server:
    ProtocolLib:
      load: BEFORE
      required: true
      join-classpath: true
```

ProtocolLib is required even if you never use it: `core` does not load without it.

Build with `gradlew shadowJar`. If `:paperweightUserdevSetup` fails on a file named `lock`, run it again. This is common on the first build: two projects prepare the same Paper bundle at once.

Whoever clones your game needs `git clone --recursive`.

## 2. The smallest bot

```java
package com.example.mygame;

import fr.nekotine.core.NekotinePlugin;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.BotTickEvent;
import fr.nekotine.core.ioc.Ioc;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

public class MyGame extends NekotinePlugin implements Listener {

	@Override
	public void onEnable() {
		super.onEnable();
		var roster = Ioc.resolve(BotRoster.class); // runs the self-test
		getServer().getPluginManager().registerEvents(this, this);
		getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
				event -> event.registrar().register("addbot", (source, args) -> {
					if (source.getSender().isOp() && args.length == 1) {
						roster.spawn(args[0], source.getLocation());
					}
				}));
	}

	@EventHandler
	public void onBotTick(BotTickEvent event) {
		event.getBot().setForward(true);
	}
}
```

As an operator, run `/addbot Bot_Alice`: it joins where you stand and walks straight on, into walls and off cliffs. Three things to keep:

- **Extend `NekotinePlugin`** and call `super` in `onLoad`, `onEnable` and `onDisable` if you override them. `onDisable` is what removes the bots.
- **Resolve `BotRoster` in `onEnable`.** `core` loads modules on first use, and creating the roster runs its [self-test](#10-when-something-fails).
- **Use Bukkit's main thread** for everything in this guide. The rest throws `IllegalStateException`. Only a `PathRule` also runs elsewhere.

`NekotinePlugin` registers CommandAPI under the namespace `vi6`, whatever your plugin is. Commands registered through Paper, as above, get your plugin's own.

## 3. A bot with a brain

A brain is a plain object, one per bot, ticked from `BotTickEvent`. This one fights the players who come near its post, and walks back to it. Imports of the library are left out from here on; the table above has the packages.

```java
/** Fights the players that come near its post, and walks back to it. */
public final class HunterBrain {

	private static final double SIGHT = 12;
	private static final Set<GameMode> FIGHTING = Set.of(GameMode.SURVIVAL, GameMode.ADVENTURE);

	private final Bot bot;
	private final Location post;
	private final PathFinder finder;
	private final PathWalker walker;
	private final MeleeController melee;

	public HunterBrain(Bot bot, Location post, PathFinder finder) {
		this.bot = bot;
		this.post = post;
		this.finder = finder;
		walker = new PathWalker(bot.body());
		walker.setPace(Pace.FASTEST);
		melee = new MeleeController(bot.body(), walker, finder, PathRule.ANY);
	}

	public Bot bot() {
		return bot;
	}

	public void tick() {
		if (bot.player().isDead()) {
			melee.disengage();
			walker.stop();
			bot.respawn();
			return;
		}
		var target = melee.getTarget();
		if (target != null && !visible((Player) target)) {
			melee.disengage(); // also stops the walker
		}
		if (!melee.isEngaged()) {
			bot.player().getWorld().getPlayers().stream().filter(this::visible).findAny().ifPresent(melee::engage);
		}
		if (melee.isEngaged()) {
			bot.setSlot(0); // the sword
		} else if (walker.getStatus() != WalkStatus.WALKING && awayFromPost()) {
			walker.walkTo(post, finder, PathRule.ANY);
		}
		melee.tick(); // before the walker: it moves the walker's goal
		walker.tick();
	}

	/** False in another world, after a respawn say: no path leads there. */
	private boolean awayFromPost() {
		var at = bot.player().getLocation();
		return at.getWorld().equals(post.getWorld()) && at.distanceSquared(post) > 4;
	}

	private boolean visible(Player player) {
		var me = bot.player();
		return player != me && FIGHTING.contains(player.getGameMode()) && !player.isDead()
				&& player.getWorld().equals(me.getWorld())
				&& player.getLocation().distanceSquared(me.getLocation()) <= SIGHT * SIGHT && me.canSee(player)
				&& bot.body().hasLineOfSight(player);
	}
}
```

Other bots are players too, so two hunters fight each other: filter by team in your game. The sword is for your game to give.

One listener ticks all brains and guards them. `PlayerQuitEvent` fires however a bot leaves, so brains are forgotten there. The `Logger` is `org.slf4j.Logger`:

```java
public final class BotBrains implements Listener {

	private final BotRoster roster;
	private final Logger logger;
	private final Map<UUID, HunterBrain> brains = new HashMap<>();

	public BotBrains(BotRoster roster, Logger logger) {
		this.roster = roster;
		this.logger = logger;
	}

	public void add(HunterBrain brain) {
		brains.put(brain.bot().player().getUniqueId(), brain);
	}

	@EventHandler
	public void onBotTick(BotTickEvent event) {
		var bot = event.getBot();
		var brain = brains.get(bot.player().getUniqueId());
		if (brain == null) {
			return;
		}
		try {
			brain.tick();
		} catch (RuntimeException e) {
			logger.error("{}'s brain failed, the bot is removed", bot.name(), e);
			roster.remove(bot);
		}
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		brains.remove(event.getPlayer().getUniqueId());
	}
}
```

In `onEnable`, this replaces the listener and the command of section 2:

```java
var brains = new BotBrains(roster, getSLF4JLogger());
getServer().getPluginManager().registerEvents(brains, this);
var finder = new AStarPathFinder(this); // one is enough for every bot
getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
		event -> event.registrar().register("addbot", (source, args) -> {
			if (source.getSender().isOp() && args.length == 1) {
				var bot = roster.spawn(args[0], source.getLocation());
				brains.add(new HunterBrain(bot, source.getLocation(), finder));
			}
		}));
```

**Let the brain play like a human.** It reads your game as other code does, and acts only through controls and player commands. A brain that calls your game's own "join team" method skips what a player goes through, and a game played by such bots proves little.

As an example, the bots of Voleur Industriel 6 have one brain per phase. In the lobby it picks a team and readies up with player commands. In the game, guards roam, chase and hit thieves, and thieves roam, steal and flee.

## 4. Roster: spawn, remove, wipe

```java
Bot bot = roster.spawn("Bot_Alice", location);
Bot kept = roster.spawn("Bot_Bob", location, new BotWipe(true, false)); // keeps its statistics
roster.list(); // a snapshot, in spawn order
roster.remove(bot);
```

- **Names** are 1 to 16 of `A-Z a-z 0-9 _`. `spawn` throws `IllegalArgumentException` if the name is bad or already online. The UUID is the offline-mode one of the name, so the same name is always the same player.
- **Joining** skips what comes before `PlayerJoinEvent`: no login event, whitelist or player limit applies. The bot is in the world when `spawn` returns, in the server's default game mode.
- **Leaving** always goes through `PlayerQuitEvent`: `remove`, a kick, or your plugin being disabled. No bot survives a restart or `/reload`.
- **During `BotTickEvent`** you may spawn and remove. Both take full effect once all bots have ticked: a new bot is then listed, and gets its first tick on the next server tick; a removed bot is not ticked again, and leaves.

`BotWipe` says which files are deleted after the bot has left. The default is `BotWipe.ALL`.

| Flag | Deletes | If you keep it |
|---|---|---|
| `state` | player data: inventory, position, health | Useful only to look at the file: **no bot ever loads it**, every bot joins fresh |
| `statistics` | statistics and advancements | The next bot of that name goes on from them |

## 5. Tick and controls

`BotTickEvent` fires once per server tick for each bot. What you set inside it applies in that tick; set anywhere else, at the bot's next tick.

```java
bot.setMovement(MovementKeys.NONE.withHeading(yaw).withForward(true).withSprint(true));
bot.setJump(true); // the other keys stay held
bot.setLook(90, 0);
bot.setSlot(2);
bot.useItem(EquipmentSlot.HAND);
bot.sendCommand("team red");
```

- **State** persists until you change it: the movement keys, the look, the hotbar slot. `setMovement` replaces all keys and releases those you leave out. `setForward`, `setJump` and the like change one.
- **Heading and look are separate.** With `withHeading(yaw)` a bot runs one way and looks another. Without one it runs where it looks.
- **One-shots** are sent once, in call order: `useItem`, `useItemOn`, `leftClick`, `startBreaking`, `attack`, `interact`, `swapHands`, `sendCommand`, `sendChat`, `respawn`. The library does not check reach, the server does.
- **A dead bot stays dead** until you call `respawn()`.
- Sprinting needs more than 6 food, as for a player. Bots get hungry too.

Bots cannot teleport themselves. Your game may teleport them, as any player.

## 6. Control port and priority

The walker and the melee controller do not know about bots. They drive a `Body`, the bot's *control port*, which you get from `bot.body()`. It has the reads they need, and one writer for each `ControlPriority`: `WALKER` < `MELEE` < `BRAIN`.

Controls come in three groups: **movement**, **aim** and **hands**. In each group, each tick, only the writes of the highest priority count. So the walker keeps walking while the melee controller aims. Here the brain looks at a player while the walker walks:

```java
var to = player.getEyeLocation().subtract(bot.body().getEyeLocation()).toVector();
bot.body().controls(ControlPriority.BRAIN).setLook(MathUtil.yaw(to.getX(), to.getZ()),
		MathUtil.pitch(to.getY(), Math.hypot(to.getX(), to.getZ())));
```

- **A lower write is dropped, without a word.** The slot is in the hands group, with `attack` and the clicks. A brain that writes `setSlot` at `BRAIN` every tick drops every hit of the melee controller. That is why the hunter calls `bot.setSlot`.
- **The setters of `Bot` rank below the port.** A port write replaces what you set on `Bot` for the same control in that tick: all the keys, the look or the slot. One-shots called on `Bot` are always sent.
- **Write your group on every tick you want it.** When you stop, the keys you held stay held until someone writes again.

## 7. Finding a path

`AStarPathFinder` searches off the main thread and gives a Paper `PathResult` (`com.destroystokyo.paper.entity.Pathfinder.PathResult`). Mostly you let the walker call it (section 8). To search yourself:

```java
finder.find(bot.body().getLocation(), goal, rule, Pace.FASTEST, bot.body().getStepHeight())
		.thenAccept(path -> {
			if (path.canReachFinalPoint()) {
				walker.follow(path);
			}
		});
```

The future completes on the main thread, a tick or more later. An unreachable goal gives the path to the closest point found, with `canReachFinalPoint()` false. A search that fails is logged, and completes the future with the error. What your own callback throws is swallowed by the future: catch it there.

Pass the pace and the step height the bot will walk with: at `Pace.WALK` a path only has the jumps a walking body makes.

**A search sees loaded chunks only, in the box of its two ends plus 16 blocks.** A route that leaves the box is not found. `new AStarPathFinder(plugin, margin, nodeBudget)` widens it, at the price of longer searches.

### Your game's rules

The finder knows blocks. A `PathRule` adds what your game knows. `PathRule.ANY` adds nothing.

```java
/** Keeps a bot out of the enemy base, and lets it through its team's gates. */
public record TeamRule(BoundingBox enemyBase, Set<BlockVector> gates) implements PathRule {

	public TeamRule {
		enemyBase = enemyBase.clone(); // the search reads them off the main thread
		gates = Set.copyOf(gates);
	}

	@Override
	public boolean allows(BlockView view, int x, int y, int z) {
		return !enemyBase.contains(x + 0.5, y + 0.5, z + 0.5);
	}

	@Override
	public Passage passage(BlockView view, int x, int y, int z) {
		return gates.contains(new BlockVector(x, y, z)) ? Passage.OPEN : Passage.DEFAULT;
	}
}
```

- `allows` closes positions, `cost` (not used here) makes them dearer, 1 being the price of one walked block.
- `passage` changes what a block is, for this bot only. `OPEN` does not open anything: your game must open that gate for the bot.
- `allows` is also asked about blocks the body only passes through, in a jump or a drop. A rule that wants a floor under every position forbids all jumps and drops.
- **A rule runs on the search thread and, from the walker, on the main thread.** Keep it immutable: read blocks from the `BlockView`, never from the world, and copy what else you need when you build it. The same position must always get the same answer, so make a new rule when the game changes.

In Voleur Industriel 6, for example, a guard's rule closes the map's entrances and exits, and opens the forcefields that let guards through.

## 8. Walking

`PathWalker` follows a path with the moves of a player. Make one per bot and call `tick()` once in each of the bot's ticks: it has no task of its own.

| Call | Use |
|---|---|
| `walkTo(goal, finder, rule)` | Walk to a goal. Call it again to move the goal: a new search starts once it has moved 1 block |
| `rewalkTo(goal, finder, rule)` | Change the rule in the middle of a walk without stopping. Call it once per change |
| `follow(path)` | Follow a path you already have, also one of a mob |
| `setPace(pace)` | `WALK` (default), `SPRINT`, or `FASTEST`, which sprint-jumps where it can |
| `stop()` | Release the keys and forget the goal |

`tick()` returns a `WalkStatus`:

- `IDLE`: nothing to do.
- `WALKING`: on its way, or waiting for its first path.
- `ARRIVED`: at the goal.
- `STUCK`: no progress for 40 ticks, no path, or the end of a path that does not reach the goal.

After `ARRIVED` or `STUCK` the walker writes nothing until you give it a goal. **`STUCK` is normal: decide what happens then.** Pick another goal, try another pace, or give up. If you always retry the same goal, as the hunter does, you search again and again for as long as it is out of reach.

`walkTo` throws if the goal is in another world. After a respawn or a teleport, check the world first, as the hunter does.

## 9. Melee

`MeleeController` fights one target. It aims, hits when the attack is ready and the target is in reach and in sight, and moves the walker's goal. Each tick, call `melee.tick()`, then `walker.tick()`.

Your brain picks the target, the weapon's slot, the walker's pace, and the moment to give up. The controller lets go only when the target dies, leaves the server or changes world. `disengage()` also stops the walker.

`setStandoff` sets a distance to keep. A `MeleePositioning` decides where to stand; the default is `MeleePositioning.closeIn()`:

```java
melee.setPositioning(MeleePositioning.cutRetreat(exit)); // stand between the target and the exit
melee.setPositioning((self, target, standoff) -> target.getLocation().add(0, 0, standoff)); // your own
```

`cutRetreat` throws if the target is in another world than the point.

Hits are normal hits: your game's PvP rules apply to bots as to players. In Voleur Industriel 6, for example, only guards engage, and thieves run.

It does not strafe, block, shoot or time critical hits.

## 10. When something fails

**The self-test.** When the roster is created, it checks that every server internal it uses exists, and logs `Bots self-test passed`. After a Paper update it may fail instead. The log then names what is missing, `roster.isAvailable()` is false, and `spawn`, `remove` and `list` throw `BotsUnavailableException`. Your plugin and the server go on: check `isAvailable()` in your commands and tell the operator. A warning of the self-test names something missing that bots can live without.

**A bot fails.** If the library throws while it ticks a bot, it logs the error once and sets the bot to `BotState.FAILED`. The bot stays online, does nothing more and gets no `BotTickEvent`. The others go on. There is no event for this: look at `bot.state()` from a task of yours, and `remove` the bot.

**Your brain fails.** An exception in your listener does not fail the bot. The server logs it, on each tick, and the bot keeps its last keys. So catch it, as `BotBrains` does.

**The server refuses a move.** One warning in the log, starting with the bot's name. The bot goes on.

To move to a new Minecraft version, change `paper-devbundle` in NekotineCore, build, run its integration tests, and read the self-test's line at the first start.

## 11. Testing

**Your game.** `gradlew integrationTest` starts a real Paper server with your plugin inside the test process, and tests use your classes directly. The setup of section 1 already has it. Put the server it starts from in `test-bundle/`: `eula.txt`, `server.properties` with `online-mode=false` and `spawn-protection=0`, `plugins/ProtocolLib.jar`. Keep the folder out of git. Tests go in `src/integrationTest/java`; `PaperServer` is `fr.xxgoldenbluexx.paperjunitserver.PaperServer`:

```java
class HunterIT {

	@Test
	void aHunterWalksToItsPost() throws Exception {
		var roster = PaperServer.onMain(() -> Ioc.resolve(BotRoster.class));
		var post = PaperServer.onMain(() -> {
			var at = Bukkit.getWorlds().getFirst().getSpawnLocation();
			at.setY(200);
			for (int x = -2; x <= 12; x++) {
				for (int z = -2; z <= 2; z++) {
					at.clone().add(x, -1, z).getBlock().setType(Material.STONE);
				}
			}
			return at.add(10.5, 0, 0.5);
		});
		var bot = PaperServer.onMain(() -> {
			var plugin = PaperServer.plugin();
			var brains = new BotBrains(roster, plugin.getSLF4JLogger());
			Bukkit.getPluginManager().registerEvents(brains, plugin);
			var spawned = roster.spawn("Bot_Test", post.clone().add(-10, 0, 0));
			brains.add(new HunterBrain(spawned, post, new AStarPathFinder(plugin)));
			return spawned;
		});
		try {
			PaperServer.awaitUntil(() -> bot.player().getLocation().distance(post) < 1, 400);
		} finally {
			PaperServer.onMain(() -> {
				roster.remove(bot);
				return null;
			});
		}
	}
}
```

- Tests run off the main thread: use `PaperServer.onMain` to touch the server.
- Classes your tests use must be `public`, even in the same package: another class loader loads the tests.
- Remove your bots at the end of a test. All tests share one server.
- `tickRate = 1000f` in `paperJunitServer` runs the server as fast as it can. Count ticks, not seconds, and leave room: a path search then takes many ticks.

**The library.** `bots-test-host` is the small plugin that runs NekotineCore's own integration tests, with the same command in NekotineCore. A change to `core` or `bots` is tested there, not in your game. It is also a second example of a host. NekotineCore's `AGENTS.md` says when to run what.

## 12. What bots do not do well

**Not possible today**

- Shoot a bow or lower a shield: `useItem` starts using an item, nothing releases it.
- Break blocks that take time: `startBreaking` only breaks what breaks at once.
- Click in inventories, drop items, answer dialogs, or fly in creative mode.
- Send signed commands and chat, such as `/msg`, to a server that enforces secure profiles.

**Movement**

- Paths are searched for a normal player with the step height you give. The walker then drives the body it has: it reads its size, gravity and step height on each tick, so they may change on the way. A small or light body therefore gets nearly everywhere a normal one does, but it still misses some jumps, takes longer on full blocks, and never uses what only it could do: a higher or longer jump, a low opening. This is tested with size, gravity and step height all halved. A body bigger than a player gets paths it does not fit through. Other speeds and jump strengths are not taken into account.
- A few jumps are offered and then missed: some three-block gaps under a low ceiling, some hops around a pillar, onto an open trapdoor, or beside a fence or wall. The bot falls, and looks for a new path or ends `STUCK`. Walk your map with bots before you count on them.
- At `FASTEST` a bot slides a little past its goal, and may slide off a single block.
- Only wooden doors are opened. Buttons, levers and fence gates are for your brain.
- With no fall damage in the world, paths drop up to 16 blocks, else 3.
- A bot stands still while its first path is searched.

**By design**

- No skins, no difficulty levels, and no attempt to pass as human.
