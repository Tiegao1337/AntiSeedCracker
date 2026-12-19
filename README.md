**English** | [简体中文](README_zh.md)

# AntiSeedCracker — Anti Seed-Cracking Plugin for Paper (1024-bit Secure Seed)

**Author: Tiegao1337**

> When secure seed is enabled, all ores and structures are generated from a **1024-bit** seed — uncrackable.

AntiSeedCracker brings the `secure-seed` feature of the [Leaf](https://github.com/Winds-Studio/Leaf)
server core (based on the crypto-RNG approach of [Matter](https://github.com/plasmoapp/matter) /
[SecureSeed-Reborn](https://github.com/HaHaWTH/SecureSeed-Reborn)) to **plain Paper as a plugin** —
no server fork required.

- Supports **Minecraft Java Edition, Paper 1.21 – 26.4** (1.21.x requires Java 21+, 26.x requires Java 25)
- Verified on **Paper 1.21.4 (build 232)**, **Paper 26.3 (build 277)** and **Paper 26.4 (build 71, ALPHA)**
  with Temurin Java 25 (agent mode, every injection point confirmed live)
- Terrain & biomes keep **vanilla generation**; ores, structures, stronghold rings, slime chunks and
  geodes are derived from the 1024-bit seed instead
- The per-world 1024-bit feature seed is generated automatically and **persisted**
  (world PDC + `seeds.yml`, dual backup)

---

## 1. How It Works

### How seed cracking happens

Vanilla Minecraft world seeds are only **64 bits**. Ore distribution and structure positions are
derived from the world seed through `WorldgenRandom` (a linear congruential generator). Tools such as
SeedCrackerX recover the 64-bit seed from exposed structure positions (villages, strongholds,
monuments, …) and can then predict diamonds, ancient debris and structure coordinates **world-wide**.

### The Leaf / AntiSeedCracker countermeasure

A **1024-bit feature seed** (16 longs, generated with `SecureRandom`), **completely independent** of
the world seed:

```
random bit stream = BLAKE2b( BLAKE2b(1024-bit feature seed), coords ‖ dimension ‖ salt type ‖ salt ‖ counter )
```

- Every (coords, purpose, counter) combination is derived **one-way** from the 1024-bit seed;
- There is **no 64-bit intermediate seed** to reverse — brute-forcing 1024 bits is computationally infeasible;
- Different purposes (ores / structures / stronghold rings / slime chunks / geodes) use different
  **salt types**, so there is **no derivable correlation** between them (diamond patterns reveal
  nothing about village positions);
- The terrain noise source (`RandomState`) is built from the original seed at world load and is
  **untouched**, so terrain / biomes stay exactly vanilla.

### Implementation (agent mode)

During `onLoad` (before any world is created) the plugin self-attaches ByteBuddy to obtain
`Instrumentation`, then retransforms the following vanilla classes with **method-body-level Advice**
(the mixin-equivalent used by Leaf/Matter; class schemas are not changed):

| Injection point | Effect |
|-----------------|--------|
| `WorldgenRandom.<init>` | Replaces the internal random source with the 1024-bit crypto source |
| `WorldgenRandom.setDecorationSeed / setFeatureSeed` | Re-keys ore/decoration streams per chunk coordinates |
| `WorldgenRandom.setLargeFeatureSeed / setLargeFeatureWithSalt` | Re-keys structure generation / candidate positions / frequency reduction |
| `WorldgenRandom.seedSlimeChunk` | Slime chunks use the crypto source |
| `RandomSource.create()` | Crypto source inside stronghold-ring generation (with call-stack detection fallback) |
| `ChunkGenerator.applyBiomeDecoration / createStructures`, `ChunkStep.apply` | Maintain world/coordinate context |
| `ServerLevel.<init>` | Registers protection as soon as a world is created (spawn chunks are protected too) |

After registration the **stronghold-ring cache is invalidated**, so rings cached early during world
construction are replaced by crypto-derived ones.

### Two operating modes

| Mode | Implementation | Protection strength |
|------|----------------|---------------------|
| **agent** (preferred default) | Runtime injection of the crypto RNG (table above) | Same as Leaf: uncrackable |
| **swap** (automatic fallback) | Replaces the generation-visible world seed with a 64-bit secret derived from the 1024-bit seed, and re-keys structure state / stronghold rings | The original world seed is protected, but the derived 64-bit seed is theoretically reversible (reversing it only predicts ores/structures — still not the original seed) |

`mode: auto` (default) tries agent first; if the JVM forbids dynamic attach (e.g. JRE-only or restricted
containers) it falls back to swap with an explicit console warning. You can also force
`mode: agent` or `mode: swap`.

> **Test results** (same seed 12345, side-by-side):
> - Vanilla village `[-144, -832]` → agent-mode villages are completely different (and random per new world);
> - Vanilla stronghold `[1760, 368]` → agent-mode stronghold rings fully reshuffled;
> - `/antisecracker probe` confirms the inner source of `WorldgenRandom` is `CryptoRandomSource`;
> - **Structure density is normal**: in the same 1024×1024-block area (4096 chunks), vanilla generated
>   3 villages and agent mode generated 2, at completely different positions — encryption changes
>   positions, not density;
> - **Post-generation install verified**: after installing on an already-generated vanilla world and
>   deleting the region files near spawn to force regeneration, village positions immediately switched
>   to the crypto distribution (the vanilla `[-144,-832]` village disappeared); untouched old chunks
>   stayed exactly as they were.

### Can SeedCrackerX still crack it?

SeedCrackerX-style tools collect exposed **structure positions** (villages / strongholds / temples /
outposts …), slime chunks, geodes and decoration patterns to reverse the 64-bit world seed. In agent
mode **all** of these RNG streams are derived one-way from the 1024-bit feature seed via BLAKE2b:

- There is **no algebraic relation** between structure positions and the 64-bit world seed — nothing to reverse;
- Stronghold rings (SeedCrackerX's primary attack vector) are encrypted too, so triangulation fails;
- Even if an attacker learns the original world seed by other means, they **cannot predict** ores or
  structures in new chunks (the feature seed is stored separately in PDC / `seeds.yml` and does not
  leak with the world seed).

Same protection surface and strength as Leaf. Boundaries worth stating (identical in Leaf):
terrain / biomes are still generated from the original seed (a deliberate trade-off); if an attacker
can read `level.dat` / `seeds.yml` directly or has `/seed` permission, that is a server access-control
problem no seed scheme can defend against. The swap fallback is weaker (its derived 64-bit seed is
theoretically reversible) — make sure agent mode is active (`/antisecracker status`).

### Every OpenSeed / SeedCrackerX cracking module, checked

[OpenSeed](https://github.com/wsryyds/OpenOpenSeed) is a **paid, closed-source cash-grab seed-cracking
mod** — open-source community work repackaged, encrypted and sold. Its release package has been
**fully decompiled / cracked** and republished as OpenOpenSeed (Fabric/Forge/NeoForge 1.21.1–26.3,
47 build targets). The decompiled sources show exactly which open-source projects it uses:

| Upstream project | License | How OpenSeed uses it |
|------------------|---------|----------------------|
| [SeedCrackerX](https://github.com/19MisterX98/SeedcrackerX) (19MisterX98's fork of KaptainWutax's SeedCracker) | MIT | **The entire cracking core.** The package `kaptainwutax.seedcrackerX` is kept verbatim; `fabric.mod.json` still credits KaptainWutax / 19MisterX98 as authors and points at SeedcrackerX's issue tracker |
| KaptainWutax's mc_* seed-cracking libraries (mc_seed / mc_math / mc_noise / mc_feature / mc_biome / mc_terrain / mc_reversal / mc_core) and Latticg | MIT | Bundled verbatim as nested jars in `META-INF/jars/` — the LCG-reversal / lattice-attack math core |
| [Cloth Config](https://github.com/shedaniel/cloth-config) (shedaniel) | Apache-2.0 | Config UI; the cloth-config jar is bundled inside and declared as a hard dependency |
| [Baritone](https://github.com/cabaletta/baritone) | LGPL-3.0 | Auto-mining pathfinding (`BaritoneBridge` calls `BaritoneAPI` directly) |
| [ModMenu](https://github.com/TerraformersMC/ModMenu) | Apache-2.0 | Mod menu / config entry integration |
| [Fabric API](https://github.com/FabricMC/fabric) | Apache-2.0 | Command, rendering and event modules |

On top of that code, OpenSeed's author added paid extras: auto-mining, ore x-ray, guidance, fly, buffs
and a seed database. In other words, the cracking power of this "paid miracle tool" comes **entirely
from the open-source projects above**.

As for these add-on features, **this plugin's author suspects they are AI-generated or further copied
(unverified)**: the decompiled code carries no comments, swallows exceptions in empty catch blocks, and
is full of repetitive branches — while its core cracking capability is confirmed to come entirely from
the open-source projects listed above.

Module by module against this plugin's protection:

| Cracking module | Principle | Under agent mode |
|-----------------|-----------|------------------|
| Structure finders (village / stronghold / temple / outpost / shipwreck / trial chambers, 10+ types) | Reverse seed from structure positions | ✅ Defeated (positions derived from the 1024-bit seed) |
| Decorators (dungeon / emerald ore / warped fungus / deepslate dungeon) | Reverse seed from decoration features | ✅ Defeated (decoration streams encrypted) |
| Slime chunks / geodes | Same | ✅ Defeated |
| **BedrockCracker (bedrock pattern)** | Bedrock is terrain, uses the original seed | ⚠️ Can still reverse the **64-bit original world seed** (same as Leaf) |
| **PillarData (end pillar heights)** | `RandomSource.create(worldSeed)` | ⚠️ Same — can leak the original world seed |
| Database (common-seed dictionary) | Weak-seed lookup | ✅ Feature seed is a random 1024 bits, regardless of how common the world seed is |
| Xray / AutoMine / Guidance | Locate ores via the cracked seed | ✅ Ores unpredictable → auto-mining fails; counter x-ray with Paper's anti-xray |

**Key takeaway**: bedrock / end pillars only leak the 64-bit **original world seed**, which predicts
terrain / biomes (already visible to players) and large ore-vein noise. Diamonds, ancient debris,
emeralds and **all structures** depend on the independent 1024-bit feature seed — knowing the original
seed does not predict them. This is exactly Leaf secure-seed's design boundary, and this plugin
matches it. Hiding the original seed as well would require redoing terrain generation (breaking
consistency with vanilla / old chunks), which is beyond the Leaf approach.

---

## 2. Installation

1. Drop `AntiSeedCracker-1.0.0.jar` into `plugins/`.
   ByteBuddy is downloaded automatically from Maven Central via Paper's `libraries` mechanism
   (internet needed on first start; cached in the server's `libraries/` folder afterwards).
2. **Strongly recommended: install before the world is first generated** (see "Important Notes" below).
3. Start the server; the console shows:
   ```
   [AntiSeedCracker] agent 模式已就绪: 矿物/结构将由 1024 位加密随机数生成 (与 Leaf 同等强度).
   [AntiSeedCracker] 世界 world 已受安全种子保护 [AGENT] 1024-bit 加密随机数 (BLAKE2b)
   ```
   (In-game messages are currently Chinese; an English locale may be added later.)
4. Run `/antisecracker status` — every world should show `✔` — and `/antisecracker probe` to confirm
   injection is live.

### Configuration (`plugins/AntiSeedCracker/config.yml`)

```yaml
secure-seed:
  enabled: true        # master switch
  mode: auto           # auto / agent / swap
  feature-level-seed: ""   # optional: manual 1024-bit binary string (Leaf-compatible format)
  secret: ""           # optional: server secret for deterministic multi-server derivation
  worlds: {}           # per-world overrides
debug: false
```

(The shipped file uses Chinese comments; the keys are identical.)

### Commands & permissions

| Command | Description | Permission |
|---------|-------------|------------|
| `/antisecracker status` | Show protection status | `antisecracker.admin` |
| `/antisecracker reload` | Reload configuration | `antisecracker.admin` |
| `/antisecracker seed [world]` | Show the **original** world seed | `antisecracker.admin` |
| `/antisecracker featureseed [world]` | Show the 1024-bit feature seed (**secret!**) | `antisecracker.secret` |
| `/antisecracker probe` | Diagnose runtime injection | `antisecracker.admin` |

Aliases: `/asc`, `/noseedcracker`. Permissions default to OP only.

---

## 3. Important Notes

1. **Install before the world generates.** Already-generated chunks are never retroactively modified.
   Enabling mid-world causes different ore/structure distributions between old and new chunks
   (same as Leaf). AntiSeedCracker installs its injection during `onLoad` and registers protection at
   world creation, so **spawn chunks are normally protected too**.
   **Installing on an existing world also works**: every chunk generated afterwards is protected
   immediately (verified). Two caveats: ① structures already exposed in old chunks can still be used
   to reverse the **original world seed** (which then only predicts old chunks — new chunks remain
   unpredictable); ② old/new distributions differ. If that bothers you, reset unexplored regions with
   a chunk-reset tool or start a fresh world.
2. **The feature seed is the real secret.** It lives in the world PDC and
   `plugins/AntiSeedCracker/seeds.yml`. If it leaks, attackers can predict ores and structures —
   never share it, and be careful with `/antisecracker featureseed`.
3. **Back up `seeds.yml`.** Losing it makes newly generated chunks inconsistent with old ones.
   The world PDC travels with the world folder; the two back each other up.
4. `/seed`: in agent mode it still shows the original world seed (same as Leaf); in swap mode it shows
   the derived seed — use `/antisecracker seed` for the original.
5. This plugin **does not modify** terrain/biomes or existing chunks; it stacks fine with anti-xray
   plugins (enabling Paper's built-in anti-xray is recommended).
6. **Folia is not supported** (regionized multithreading is incompatible with the injection context).
7. Generation is **not guaranteed bit-identical to Leaf** (the message layout is an independent
   implementation), but the security properties are the same. `feature-level-seed` accepts Leaf's
   1024-bit binary format.
8. You may see the JVM warning "A Java agent has been loaded dynamically" at startup — that is normal
   for dynamic attach; add `-XX:+EnableDynamicAgentLoading` to silence it. Windows servers under
   non-ASCII (e.g. Chinese) paths are supported (the plugin automatically attaches via an ASCII temp
   path).
9. Protection scope matches Leaf: ores (decoration features), structures, stronghold rings, slime
   chunks, geodes, etc. Large ore veins and aquifer noise belong to the terrain RNG and stay vanilla,
   exactly as in Leaf.

---

## 4. Building from Source

Requires JDK 21+ and Maven 3.9+:

```bash
mvn package
# artifact: target/AntiSeedCracker-1.0.0.jar
```

Compile-time dependencies:
- `io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT` (Paper public API)
- `libs/paper-1.21.4-server.jar` (Mojang-mapped server classes, used only for bridge-class signatures;
  not distributed with this repo — obtain it either way and place it in `libs/`:
  ① if you have built Paper plugins with paperweight-userdev, copy
  `io/papermc/paper/paper-server/1.21.4-R0.1-SNAPSHOT/paper-server-1.21.4-R0.1-SNAPSHOT-mojang-mapped.jar`
  from your local Maven repository;
  ② or download any Paper 1.21.4 server, start it once, and copy the generated
  `versions/1.21.4/paper-1.21.4.jar`)
- ByteBuddy 1.18.17 (loaded at runtime via plugin.yml `libraries`, not bundled into the plugin jar)

At runtime everything adapts to 1.21 – 26.x through reflection / runtime injection (NMS signatures
verified identical across 1.21.4 / 1.21.11 / 26.3 / 26.4, and live-tested on 1.21.4 / 26.3 / 26.4).

## 5. Credits & License

- Concept & crypto-RNG design: the `secure-seed` feature of [Leaf](https://github.com/Winds-Studio/Leaf)
  (Winds-Studio), originating from [Matter](https://github.com/plasmoapp/matter) (GPL-3.0) and
  [SecureSeed-Reborn](https://github.com/HaHaWTH/SecureSeed-Reborn).
- BLAKE2b is an independent implementation per RFC 7693 (verified against the official test vectors).
- Released under **GPL-3.0** (respecting upstream Matter's license). Author: **Tiegao1337**.
