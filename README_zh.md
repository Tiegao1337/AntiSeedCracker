**简体中文** | [English](README.md)

# AntiSeedCracker — Paper 反种子破解插件（1024 位安全种子）

**作者：Tiegao1337**

> 安全种子开启后，所有矿物与结构都将使用 **1024 位**的种子进行生成，无法被破解。

AntiSeedCracker 把 [Leaf](https://github.com/Winds-Studio/Leaf) 核心的 `secure-seed` 功能
（源自 [Matter](https://github.com/plasmoapp/matter) / [SecureSeed-Reborn](https://github.com/HaHaWTH/SecureSeed-Reborn) 的加密随机数思路）
以**纯 Paper 插件**的形式实现，无需更换服务端核心。

- 适用：**Minecraft Java 版 Paper 1.21 ~ 26.4**（1.21.x 需 Java 21+，26.x 需 Java 25）
- 已在 **Paper 1.21.4 (build 232)**、**Paper 26.3 (build 277)**、**Paper 26.4 (build 71, ALPHA)**
  + Temurin Java 25 实测通过（agent 模式，全部注入点验证生效）
- 地形、生物群系保持**原版生成逻辑不变**；矿物、结构、要塞环、史莱姆区块、晶洞等改由 1024 位种子派生
- 每个世界的 1024 位特征种子自动生成并**持久化保存**（世界 PDC + `seeds.yml` 双备份）

---

## 一、原理

### 种子破解是如何发生的？

原版 Minecraft 的世界种子只有 **64 位**。矿物分布、结构位置都由世界种子经
`WorldgenRandom`（线性同余）派生。攻击者用 seedcracker 等工具，
通过已暴露的结构位置（村庄、要塞、海底神殿……）反推出 64 位世界种子，
之后就能预测**全图**的钻石、远古残骸、结构坐标。

### Leaf / AntiSeedCracker 的对策

引入一个与世界种子**完全无关**的 **1024 位特征种子**（16 个 long，`SecureRandom` 生成）：

```
随机比特流 = BLAKE2b( BLAKE2b(1024位特征种子), 坐标 ‖ 维度 ‖ 盐类型 ‖ 盐 ‖ 计数器 )
```

- 每个（坐标, 用途, 计数器）组合的随机数都直接由 1024 位种子**单向哈希**派生；
- 不存在可供反推的 64 位中间种子 —— 暴力破解 1024 位在计算上不可行；
- 不同用途（矿物 / 结构 / 要塞环 / 史莱姆区块 / 晶洞）使用不同"盐类型"，
  彼此之间**没有可推导的关联**（钻石分布推不出村庄位置）；
- 地形噪声随机源（`RandomState`）在世界加载时已用原始种子构建，**不受影响**，
  因此地形 / 生物群系与原版完全一致。

### 实现方式（agent 模式）

插件在 `onLoad` 阶段（世界创建之前）通过 ByteBuddy 自挂载取得 `Instrumentation`，
以**方法体级 Advice**（等价于 Leaf/Matter 的 mixin 补丁，不改变类结构）重转换以下原版类：

| 注入点 | 作用 |
|--------|------|
| `WorldgenRandom.<init>` | 把内部随机源替换为 1024 位加密随机源 |
| `WorldgenRandom.setDecorationSeed / setFeatureSeed` | 矿物/地物装饰流按区块坐标重设密钥 |
| `WorldgenRandom.setLargeFeatureSeed / setLargeFeatureWithSalt` | 结构生成/候选位置/概率裁剪重设密钥 |
| `WorldgenRandom.seedSlimeChunk` | 史莱姆区块改用加密随机源 |
| `RandomSource.create()` | 要塞环生成上下文内改用加密随机源（含调用栈识别兜底） |
| `ChunkGenerator.applyBiomeDecoration / createStructures`、`ChunkStep.apply` | 维护世界/坐标上下文 |
| `ServerLevel.<init>` | 世界创建即注册保护（出生点区块也受保护） |

注册保护后还会**失效要塞环缓存**，确保世界构造早期缓存的原版环被加密环取代。

### 两种工作模式

| 模式 | 实现方式 | 保护强度 |
|------|----------|----------|
| **agent**（默认优先） | 运行时注入加密随机数发生器（如上表） | 与 Leaf 相同：不可破解 |
| **swap**（自动降级） | 把生成可见的世界种子替换为 1024 位种子派生的 64 位秘密种子，并重设结构状态/要塞环 | 原始世界种子受保护；但派生种子理论上可被反推（反推后仅能预测矿物/结构，仍得不到原始种子） |

`mode: auto`（默认）优先尝试 agent；若 JVM 不允许动态挂载（如纯 JRE、受限容器），
自动降级为 swap 并在控制台给出明确警告。也可强制 `mode: agent` 或 `mode: swap`。

> **实测结论**（同种子 12345 对照）：
> - 原版村庄 `[-144, -832]` → agent 模式村庄完全不同（且每次新世界随机）；
> - 原版要塞 `[1760, 368]` → agent 模式要塞环全部重排；
> - `/antisecracker probe` 确认 `WorldgenRandom` 内部随机源为 `CryptoRandomSource`；
> - **结构密度正常**：同一 1024×1024 方块区域（4096 区块），原版生成 3 个村庄、
>   agent 模式生成 2 个村庄，位置完全不同 —— 加密只改变位置，不降低结构密度；
> - **老世界补装实测**：在已生成的原版世界上安装插件后，删除出生点附近区块文件让其重生成，
>   村庄位置立即变为加密分布（原版 `[-144,-832]` 消失），未删除的老区块保持原样。

### SeedCrackerX 还能破解吗？

SeedCrackerX 一类工具的破解路径是：收集已暴露的**结构位置**（村庄/要塞/神殿/前哨站…）、
史莱姆区块、晶洞、地物装饰 pattern，反推 64 位世界种子。agent 模式下这些随机源
**全部**由 1024 位特征种子经 BLAKE2b 单向派生：

- 结构位置与 64 位世界种子之间**不存在任何代数关系**，反推无从下手；
- 要塞环（SeedCrackerX 的主力攻击向量）同样加密，三角定位失效；
- 即使攻击者通过其他途径得知原始世界种子，也**无法预测**新区块的矿物与结构
  （特征种子独立保存于 PDC/seeds.yml，不随世界种子泄露）。

与 Leaf 完全相同的防护面与强度。需要说明的边界（Leaf 同样存在）：
地形/生物群系仍由原始种子生成（这是设计取舍，地形反推种子在计算上不可行）；
若攻击者能直接读取 `level.dat`/`seeds.yml` 或拥有 `/seed` 权限，属于服务器访问控制问题，
任何种子方案都无法防御。swap 降级模式强度较弱（派生 64 位种子理论上可被反推），
请尽量保证 agent 模式生效（`/antisecracker status` 查看）。

### 对照 OpenSeed / SeedCrackerX 的全部破解模块

[OpenSeed](https://github.com/wsryyds/OpenOpenSeed) 是一个**付费闭源的圈钱种子破解模组**——把开源社区的
成果打包加密后售卖。其发布包已被**完全反编译/破解**，并以 OpenOpenSeed 之名公开还原
（Fabric/Forge/NeoForge 1.21.1~26.3，共 47 个构建目标）。反编译源码清楚地显示它直接使用了以下开源项目：

| 来源项目 | 许可证 | 在 OpenSeed 中的用途 |
|----------|--------|----------------------|
| [SeedCrackerX](https://github.com/19MisterX98/SeedcrackerX)（19MisterX98 对 KaptainWutax SeedCracker 的 fork） | MIT | **全部核心破解代码**。包名 `kaptainwutax.seedcrackerX` 原样保留，`fabric.mod.json` 的作者栏仍署名 KaptainWutax / 19MisterX98，issue 地址仍指向 SeedcrackerX 上游 |
| KaptainWutax 的 mc_* 种子破解库（mc_seed / mc_math / mc_noise / mc_feature / mc_biome / mc_terrain / mc_reversal / mc_core）与 Latticg | MIT | 以嵌套 jar 形式直接打包进 `META-INF/jars/`，提供 LCG 反推、格攻击等数学核心 |
| [Cloth Config](https://github.com/shedaniel/cloth-config)（shedaniel） | Apache-2.0 | 配置界面；cloth-config jar 直接内置且列为硬依赖 |
| [Baritone](https://github.com/cabaletta/baritone) | LGPL-3.0 | 自动挖矿寻路（`BaritoneBridge` 直接调用 `BaritoneAPI`） |
| [ModMenu](https://github.com/TerraformersMC/ModMenu) | Apache-2.0 | 模组菜单 / 配置入口集成 |
| [Fabric API](https://github.com/FabricMC/fabric) | Apache-2.0 | 命令、渲染、事件等基础模块 |

OpenSeed 作者在这些开源代码之上添加了自动挖矿、矿物透视、导航、飞行、Buff、种子数据库等付费功能。
换言之，所谓"付费破解神器"的核心破解能力**全部来自上述开源项目**。

至于这些自加功能，**本插件作者怀疑其为 AI 生成或再次抄袭所得（未经证实）**：反编译后的代码无任何注释、
大量空异常吞掉与重复分支，质量粗糙；而其核心破解能力已确证全部来自上文所列开源项目。

逐模块对照本插件的防护：

| 破解模块 | 原理 | agent 模式下 |
|----------|------|--------------|
| 结构 Finders（村庄/要塞/神殿/前哨站/沉船/试炼密室等十余种） | 结构位置反推种子 | ✅ 失效（位置由 1024 位种子派生） |
| Decorator（地牢/绿宝石矿/诡异菌/深板岩地牢） | 装饰特征反推种子 | ✅ 失效（装饰流加密） |
| 史莱姆区块 / 晶洞 | 同上 | ✅ 失效 |
| **BedrockCracker（基岩图案）** | 基岩属地形，用原始种子 | ⚠️ 仍可反推出 **64 位原始世界种子**（Leaf 同样如此） |
| **PillarData（末地石柱高度）** | `RandomSource.create(worldSeed)` | ⚠️ 同上，可泄露原始世界种子 |
| Database（常见种子库碰撞） | 弱种子字典 | ✅ 特征种子为随机 1024 位，与世界种子是否常见无关 |
| Xray / AutoMine / Guidance | 依赖破解出的种子定位矿物 | ✅ 矿物不可预测 → 自动挖矿失效；透视请用 Paper anti-xray 对抗 |

**关键结论**：基岩/末地石柱泄露的只是 64 位**原始世界种子**，它只能预测地形/生物群系
（玩家本来就看得见）以及大型矿脉噪声；而钻石、远古残骸、绿宝石等**矿物**与**全部结构**
由独立的 1024 位特征种子决定 —— 拿到原始种子也预测不了。这正是 Leaf secure-seed 的设计边界，
本插件与 Leaf 完全一致。若连原始种子都不想泄露，需要重做地形生成（会破坏与原版/老区块的一致性），
超出 Leaf 方案范畴。

---

## 二、安装

1. 将 `AntiSeedCracker-1.0.0.jar` 放入 `plugins/` 目录。
   插件通过 Paper 的 `libraries` 机制自动从 Maven Central 下载 ByteBuddy（首次启动需联网，
   之后缓存在服务端 `libraries/` 目录）。
2. **强烈建议在世界首次生成前安装并启动**（见下方"重要注意事项"）。
3. 启动服务器，控制台出现：
   ```
   [AntiSeedCracker] agent 模式已就绪: 矿物/结构将由 1024 位加密随机数生成 (与 Leaf 同等强度).
   [AntiSeedCracker] 世界 world 已受安全种子保护 [AGENT] 1024-bit 加密随机数 (BLAKE2b)
   ```
4. 用 `/antisecracker status` 确认每个世界都显示 `✔`，`/antisecracker probe` 确认注入生效。

### 配置（`plugins/AntiSeedCracker/config.yml`）

```yaml
secure-seed:
  enabled: true        # 安全种子总开关
  mode: auto           # auto / agent / swap
  feature-level-seed: ""   # 可选: 手动指定 1024 位二进制字符串(与 Leaf 格式兼容)
  secret: ""           # 可选: 服务器密钥, 用于多服同步派生
  worlds: {}           # 按世界覆盖开关
debug: false
```

### 命令与权限

| 命令 | 说明 | 权限 |
|------|------|------|
| `/antisecracker status` | 查看保护状态 | `antisecracker.admin` |
| `/antisecracker reload` | 重载配置 | `antisecracker.admin` |
| `/antisecracker seed [世界]` | 查看**原始**世界种子 | `antisecracker.admin` |
| `/antisecracker featureseed [世界]` | 查看 1024 位特征种子（**机密！**） | `antisecracker.secret` |
| `/antisecracker probe` | 诊断运行时注入是否生效 | `antisecracker.admin` |

别名：`/asc`、`/noseedcracker`。权限默认仅 OP 拥有。

---

## 三、重要注意事项

1. **先开插件，再让世界生成。** 已生成的区块不会被追溯修改。
   在已探索过的世界中途开启，会导致新旧区块的矿物/结构分布不一致
   （Leaf 同样如此）。AntiSeedCracker 在 `onLoad` 阶段即安装注入并在世界创建时注册保护，
   正常情况下**出生点区块也受保护**。
   **世界已生成后补装同样有效**：此后所有新生成的区块立即受保护（已实测验证）；
   但注意两点 —— ① 老区块里已暴露的结构仍可能被用来反推**原始世界种子**
   （反推后也只能预测老区块，新区块仍不可预测）；② 新旧区块矿物/结构分布不一致。
   介意的话可配合区块重置工具重置未探索区域，或直接开新图。
2. **特征种子是核心机密。** 它保存在世界 PDC 与 `plugins/AntiSeedCracker/seeds.yml`。
   泄露后攻击者即可预测矿物与结构 —— 不要把它发给不可信的人，
   也不要随意使用 `/antisecracker featureseed`。
3. **备份 `seeds.yml`。** 丢失后新生成的区块将与旧区块不一致。
   世界 PDC 随世界文件夹迁移，二者互为备份。
4. `/seed` 命令：agent 模式下仍显示原始世界种子（与 Leaf 一致）；
   swap 模式下显示的是派生种子，原始种子请用 `/antisecracker seed` 查看。
5. 本插件**不修改**地形/生物群系，也不影响已生成区块；
   与 Anti-Xray 等插件可叠加使用（推荐同时开启 Paper 自带 anti-xray）。
6. Folia **不支持**（区域化多线程与注入上下文不兼容）。
7. 与 Leaf 的生成结果**不保证逐位一致**（消息布局为独立实现），
   但安全性质相同。`feature-level-seed` 兼容 Leaf 的 1024 位二进制格式。
8. 启动时可能看到 JVM 警告 "A Java agent has been loaded dynamically"，
   这是动态挂载的正常提示；可加 `-XX:+EnableDynamicAgentLoading` 消除。
   中文路径的 Windows 服务端也已兼容（插件自动走 ASCII 临时路径外部挂载）。
9. 保护范围与 Leaf 一致：矿物（装饰特征）、结构、要塞环、史莱姆区块、晶洞等；
   大型矿脉（ore veins）与含水层噪声属于地形随机源，与 Leaf 一样保持原版。

---

## 四、从源码构建

需要 JDK 21+ 与 Maven 3.9+：

```bash
mvn package
# 产物: target/AntiSeedCracker-1.0.0.jar
```

编译期依赖：
- `io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT`（Paper 公共 API）
- `libs/paper-1.21.4-server.jar`（Mojang 映射服务端类，仅用于桥接类签名；
  未随仓库分发，任选其一获取后放入 `libs/`：
  ① 用 paperweight-userdev 构建过 Paper 插件的话，直接复制本地 Maven 仓库中的
  `io/papermc/paper/paper-server/1.21.4-R0.1-SNAPSHOT/paper-server-1.21.4-R0.1-SNAPSHOT-mojang-mapped.jar`；
  ② 或下载任意 Paper 1.21.4 服务端启动一次，复制生成的 `versions/1.21.4/paper-1.21.4.jar`）
- ByteBuddy 1.18.17（运行时经 plugin.yml `libraries` 加载，不打进插件 jar）

运行期全部通过反射/运行时注入适配 1.21 ~ 26.x（已核对 1.21.4 / 1.21.11 / 26.3 / 26.4 的 NMS 签名一致，
并在 1.21.4 / 26.3 / 26.4 实机验证）。

## 五、致谢与许可

- 思路与加密随机数设计：[Leaf](https://github.com/Winds-Studio/Leaf)（Winds-Studio）的
  `secure-seed`，源自 [Matter](https://github.com/plasmoapp/matter)（GPL-3.0）与
  [SecureSeed-Reborn](https://github.com/HaHaWTH/SecureSeed-Reborn)。
- BLAKE2b 为按 RFC 7693 的独立实现（已通过官方测试向量验证）。
- 本插件以 **GPL-3.0** 发布（尊重上游 Matter 的许可），作者 **Tiegao1337**。
