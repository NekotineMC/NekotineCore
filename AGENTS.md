<!-- bmad:context -->
<!-- Verified 2026-09-24 against 696d57f. Managed by bmad-project-context; edits inside this block are replaced on refresh. Keep anything you want preserved outside the markers. -->

## NekotineCore

Utility library for PaperMC plugins (French README and Javadoc), consumed as source — Vi6Clean pulls it in as a git submodule plus a Gradle composite build. Java 25, Gradle 9.4.1 wrapper, Kotlin DSL. Multi-module build, coordinates `fr.nekotine:<module>`:

- `core` — all general-purpose code; `paper-api` is compileOnly, no paperweight, so it stays usable on any Paper version. Never depends on `bots`.
- `bots` — NMS module (fake players, package `fr.nekotine.core.bot`): paperweight userdev on the dev bundle pinned in `gradle/libs.versions.toml` (`paper-devbundle`), `api(project(":core"))`. It must match the host's locked dev bundle — bump both together.
- `bots-test-host` — tiny Paper plugin (`BotsTestHost`, package `fr.nekotine.botstesthost`, outside `fr.nekotine.core` so Core's module scan never sees it) that exists only to run the library's integration tests. No NMS code of its own; paperweight userdev on the same `paper-devbundle` because the harness needs it. Its shadow jar holds exactly one `core` and one `bots`, unrelocated, and relocates CommandAPI to `fr.nekotine.core.commandapi`; `verifyShadowJarLayout` (on `check`) guards that.

`core` and `bots` build plain jars and never shade. The host plugin (Vi6Clean, `bots-test-host`) shades exactly one copy of each and relocates CommandAPI itself (`core` only declares it as `implementation`). Nothing is published; distribution is the repository itself.

## Policy

- Never push to `dev` directly — branch, push, open a PR. Agents may push their own branches and open PRs, but never merge one; a human reviews first.
- Commit messages follow the [Conventional Commits](https://www.conventionalcommits.org/) specification: `type(scope): short subject`, `!` before the colon for breaking changes.

## Where things are

- Own repository: `github.com/NekotineMC/NekotineCore`, default branch `dev`.
- Dependency injection: `fr.nekotine.core.ioc.Ioc.resolve(...)`; `NekotinePlugin.setupModules()` reflects over `fr.nekotine.core` for `IPluginModule` implementations, so adding one auto-registers it — there is no wiring file to edit.
- README.md is the module inventory with status marks; `.github/` holds French issue templates and no workflows — there is no CI, so verify locally.
- Sources live under `core/src/`, `bots/src/` and `bots-test-host/src/`; shared conventions (group, version, repositories, toolchain, Spotless, locking) sit in the root `build.gradle.kts` `subprojects {}` block.
- `paper-junit-server/` is a git submodule and its own repository (in-process Paper test harness, Gradle plugin `fr.xxgoldenbluexx.paper-junit-server`) — read `paper-junit-server/AGENTS.md` before editing it. `settings.gradle.kts` includes it twice (`pluginManagement` and plain `includeBuild`), so the build compiles its working tree; commit its gitlink with any change to it. Clone with `git clone --recursive` or run `git submodule update --init --recursive`.
- Vi6Clean (the parent) reaches the harness through this nested submodule (`NekotineCore/paper-junit-server`) and keeps no copy of its own; it depends on `fr.nekotine:core` and `fr.nekotine:bots` (substituted by `includeBuild`), shades both unrelocated under `fr.nekotine.core` and relocates CommandAPI to `fr.nekotine.core.commandapi` — package moves break the consumer at compile time.

## Running and verifying

- Build requires JDK 25 — toolchain is fixed at 25 and no toolchain resolver is configured; use the wrapper (`./gradlew`, `gradlew.bat` on Windows). Bare `gradlew` runs `out` = `spotlessApply` + each module's `jar`.
- `gradlew build` runs `check`, which includes `spotlessCheck` on every module — formatting drift and wildcard imports fail it.
- `gradlew integrationTest` stages `bots-test-host/test-bundle/` plus the fresh `bots-test-host` shadow jar into `bots-test-host/build/it-server/` and boots one in-process Paper server with BotsTestHost and ProtocolLib; tests live in `bots-test-host/src/integrationTest/java` and use Core/bots types directly (`PaperServer.onMain(...)`). `build` and `check` never run it. `test-bundle/` is gitignored except its `README.md`, which lists what to put in (`server.properties` with `spawn-protection=0` and `online-mode=false`, `eula.txt`, `plugins/ProtocolLib.jar`); fill it locally. Library tests go there, never in Vi6Clean.
- The integration server ticks at 1000 TPS, as fast as it can (`paperJunitServer { tickRate }` in `bots-test-host/build.gradle.kts`; `-Pnekotine.itTickRate=20` for the vanilla pace). Measure game time in ticks, never wall clock. Async work (path searches, chunk loads) spans far more ticks than on a real server, like a slow machine would: a test's result must not depend on how long it takes, and a tick timeout around async work must leave room for it.
- `gradlew test` runs `core`'s plain JUnit 5 suite (`core/src/test`): pure-logic tests with no running server, which may load Paper API types. The older `ioc` and `map` test files there are still fully commented out — revive one rather than assuming that area is covered.
- Dependency locking is on, one `gradle.lockfile` per module: after changing dependencies, update only what changed (`gradlew :<module>:dependencies --update-locks <group>:*`) and review the diff — a full `--write-locks` also moves `paper-api` (`26.2.build.+`) and CommandAPI (`11.2.+`).

## Conventions that differ from defaults

- Spotless also runs `removeUnusedImports()` here, unlike the parent repository.
- French and English are used interchangeably — either is fine; don't translate existing text.

<!-- /bmad:context -->

## Code style

- Keep the number of hops low: a reader follows a behaviour from top to bottom in one place, starting at its entry point (event handler, tick, command). Guard clauses with early return first, then the action inline.
- Don't extract a function that is called only once; write the code where it is used, with a short `// SECTION` label if the method gets long. Extract only when at least two places call it, when its name is a game or domain concept that other classes use (e.g. `thiefLeaveMap`), or when a framework or API requires it (overrides, hooks, callbacks).
- Exception: when one tick chooses between several distinct behaviours (walk, gap jump, climb, swim), give each its own method, even if called once. Each must read top to bottom.
- No interface with a single implementation, no wrapper that only forwards calls and no dispatch layer, unless there is a concrete need today.
- Choose names good enough that the code needs no documentation. Comment only what the code cannot say: an external fact or measured value, a workaround and its link, a threading or ordering constraint, the reason behind a surprising choice.
- Apply this to the code you write or modify; don't refactor unrelated existing code. Before finishing, reread your diff: inline the single-use private functions it adds that don't meet these criteria, and delete the comments it adds that repeat the code.

## How often to run the tests

- Full checks run once per story, on the final code, after the review fixes: `gradlew build` and the full `integrationTest` in each repository the story changes.
- The measurements of Minecraft's physics only run with `-Pnekotine.measurePhysics`. Run `ParkourReachIT` (about 4 minutes) once when `PathWalker`, the path search, bot physics or the Paper version changes; the table of `SneakHopIT` (sneaking in the air, about 2 minutes) and the swim measurements of `SwimReachIT` (a few seconds) when bot physics or the Paper version changes.
- New or changed test classes run 3 times in a row, those classes only (`--tests '*ClassIT'`). While working, run only the classes a change touches.
- A failure is never dismissed by a green rerun: run it alone and explain it, or record it in Vi6Clean's `_bmad-output/implementation-artifacts/deferred-work.md`.
- A finding which says a test may pass or fail wrongly is settled when it is found, never deferred.
- Vi6Clean runs everything 3 times in a row once per epic, in its last story.
