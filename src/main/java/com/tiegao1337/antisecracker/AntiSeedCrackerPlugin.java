package com.tiegao1337.antisecracker;

import com.tiegao1337.antisecracker.agent.AgentInstaller;
import com.tiegao1337.antisecracker.command.AntiSeedCrackerCommand;
import com.tiegao1337.antisecracker.nms.Reflect;
import com.tiegao1337.antisecracker.nms.SeedSwapper;
import com.tiegao1337.antisecracker.nms.WorldAccess;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;

/**
 * AntiSeedCracker - 安全种子 (反种子破解).
 *
 * <p>Leaf 核心 secure-seed 功能的 Paper 插件实现:
 * 矿物与结构使用 1024 位种子生成, 无法被破解. 作者: Tiegao1337.</p>
 */
public final class AntiSeedCrackerPlugin extends JavaPlugin implements Listener {

    /** 实际生效的保护模式. */
    public enum ActiveMode { NONE, AGENT, SWAP }

    private final VeilConfig config = new VeilConfig();
    private FeatureSeedStore seedStore;
    private volatile ActiveMode activeMode = ActiveMode.NONE;
    private AgentInstaller agentInstaller;
    private final Map<String, ProtectedWorld> protectedWorlds = new LinkedHashMap<>();

    /** 每个世界的保护记录. */
    public static final class ProtectedWorld {
        public final String name;
        public final long originalSeed;
        public final long[] featureSeed;
        public final ActiveMode mode;
        public final String detail;

        ProtectedWorld(String name, long originalSeed, long[] featureSeed, ActiveMode mode, String detail) {
            this.name = name;
            this.originalSeed = originalSeed;
            this.featureSeed = featureSeed;
            this.mode = mode;
            this.detail = detail;
        }
    }

    @Override
    public void onLoad() {
        saveDefaultConfig();
        config.load(getConfig());
        seedStore = new FeatureSeedStore(this);
        if (!config.enabled) {
            getLogger().info("secure-seed.enabled=false, 安全种子未启用.");
            return;
        }
        // 在 onLoad 阶段安装 agent: 早于世界创建, 出生点区块也能受到保护
        if (config.mode != VeilConfig.Mode.SWAP) {
            try {
                agentInstaller = AgentInstaller.install(this);
                activeMode = ActiveMode.AGENT;
                getLogger().info("agent 模式已就绪: 矿物/结构将由 1024 位加密随机数生成 (与 Leaf 同等强度).");
            } catch (Throwable t) {
                if (config.mode == VeilConfig.Mode.AGENT) {
                    getLogger().log(Level.SEVERE, "agent 模式安装失败 (mode=agent 不降级), 安全种子未生效!", t);
                    getLogger().severe("请确认使用完整 JDK 运行服务端, 或改用 mode: auto / swap.");
                } else {
                    getLogger().log(Level.WARNING, "agent 模式不可用, 自动降级为 swap 模式 (保护强度降低, 详见 README).", t);
                    activeMode = ActiveMode.SWAP;
                }
            }
        } else {
            activeMode = ActiveMode.SWAP;
        }
        if (activeMode == ActiveMode.SWAP) {
            getLogger().warning("swap 模式: 生成种子被替换为 1024 位种子派生的 64 位秘密种子; 原始世界种子受保护, 但矿物/结构分布理论上仍可被反推.");
        }
        // agent 模式: 挂接 ServerLevel 构造回调, 在世界创建时立即注册保护 (早于出生点区块生成)
        if (activeMode == ActiveMode.AGENT && agentInstaller != null) {
            agentInstaller.activate();
            agentInstaller.setLevelCreatedCallback(level -> {
                try {
                    org.bukkit.World world = (org.bukkit.World) Reflect.method(level.getClass(), "getWorld").invoke(level);
                    if (world != null) {
                        protect(world);
                    }
                } catch (Throwable t) {
                    getLogger().log(Level.WARNING, "世界创建回调失败", t);
                }
            });
            for (World world : Bukkit.getWorlds()) {
                protect(world);
            }
        }
    }

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        if (activeMode == ActiveMode.AGENT && agentInstaller != null) {
            agentInstaller.activate();
        }
        // 处理已加载的世界 (兼容 POSTWORLD 加载顺序/热重载插件)
        for (World world : Bukkit.getWorlds()) {
            protect(world);
        }
        AntiSeedCrackerCommand cmd = new AntiSeedCrackerCommand(this);
        getCommand("antisecracker").setExecutor(cmd);
        getCommand("antisecracker").setTabCompleter(cmd);
        getLogger().info("AntiSeedCracker v" + getDescription().getVersion() + " 已启用, 模式: " + activeMode
            + ", 已保护世界: " + protectedWorlds.size());
    }

    @Override
    public void onDisable() {
        if (activeMode == ActiveMode.AGENT && agentInstaller != null) {
            agentInstaller.deactivate();
        }
        if (activeMode == ActiveMode.SWAP) {
            SeedSwapper.restoreAll(this);
        }
        protectedWorlds.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorldLoad(WorldLoadEvent event) {
        protect(event.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldUnload(WorldUnloadEvent event) {
        unprotect(event.getWorld());
    }

    /** 对世界应用保护. */
    public synchronized void protect(World world) {
        if (activeMode == ActiveMode.NONE || !config.enabledFor(world)) {
            return;
        }
        if (protectedWorlds.containsKey(world.getName())) {
            return;
        }
        long originalSeed = world.getSeed();
        try {
            long[] featureSeed = seedStore.getOrCreate(world);
            Object level = WorldAccess.serverLevel(world);
            String detail;
            if (activeMode == ActiveMode.AGENT) {
                agentInstaller.registerWorld(level, featureSeed);
                detail = "1024-bit 加密随机数 (BLAKE2b)";
                // 世界构造期间可能已用原版随机源缓存了要塞环, 失效缓存让其以加密随机源重算
                try {
                    Object state = SeedSwapper.findStructureState(level);
                    if (state != null) {
                        SeedSwapper.invalidateRingCache(state);
                    }
                } catch (Throwable t) {
                    getLogger().log(Level.WARNING, "失效要塞环缓存失败: " + world.getName(), t);
                }
                if (!agentInstaller.ringsHookOk()) {
                    SeedSwapper.secureRingsOnly(this, level, featureSeed);
                    detail += " + 要塞环派生种子兜底";
                }
            } else {
                detail = SeedSwapper.apply(this, world, level, featureSeed);
            }
            protectedWorlds.put(world.getName(),
                new ProtectedWorld(world.getName(), originalSeed, featureSeed, activeMode, detail));
            getLogger().info("世界 " + world.getName() + " 已受安全种子保护 [" + activeMode + "] " + detail);
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "保护世界 " + world.getName() + " 失败!", t);
        }
    }

    /** 解除世界保护 (世界卸载时). */
    public synchronized void unprotect(World world) {
        ProtectedWorld pw = protectedWorlds.remove(world.getName());
        if (pw == null) {
            return;
        }
        try {
            if (pw.mode == ActiveMode.AGENT && agentInstaller != null) {
                agentInstaller.unregisterWorld(WorldAccess.serverLevel(world));
            }
        } catch (Throwable t) {
            getLogger().log(Level.WARNING, "解除世界保护失败: " + world.getName(), t);
        }
    }

    /** 重载配置. */
    public synchronized void reload() {
        reloadConfig();
        config.load(getConfig());
        if (activeMode == ActiveMode.SWAP) {
            SeedSwapper.restoreAll(this);
        }
        protectedWorlds.clear();
        if (activeMode == ActiveMode.AGENT && agentInstaller != null) {
            agentInstaller.clearWorlds();
            agentInstaller.setEnabled(config.enabled);
        }
        if (config.enabled) {
            for (World world : Bukkit.getWorlds()) {
                protect(world);
            }
        }
    }

    public VeilConfig veilConfig() {
        return config;
    }

    public ActiveMode activeMode() {
        return activeMode;
    }

    public Map<String, ProtectedWorld> protectedWorlds() {
        return protectedWorlds;
    }

    public FeatureSeedStore seedStore() {
        return seedStore;
    }

    public AgentInstaller agentInstaller() {
        return agentInstaller;
    }
}
