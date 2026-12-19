package com.tiegao1337.antisecracker.nms;

import com.tiegao1337.antisecracker.AntiSeedCrackerPlugin;
import com.tiegao1337.antisecracker.crypto.Blake2b;
import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * swap 降级模式: 把"生成可见"的世界种子替换为 1024 位特征种子派生的 64 位秘密种子.
 *
 * <p>原理: 地形/生物群系的噪声随机源 (RandomState) 在世界加载时已用原始种子构建完毕,
 * 之后修改 WorldOptions.seed 只影响装饰(矿物)、结构状态、史莱姆区块、晶洞等
 * 运行时读取种子的逻辑 —— 与 Leaf 的保护范围一致, 但派生种子是 64 位,
 * 理论上可被 seedcracker 从结构位置反推 (反推结果不等于原始世界种子).</p>
 *
 * <p>同时提供 agent 模式下的要塞环兜底: 当 RandomSource.create() 劫持不可用时,
 * 用派生种子重设要塞环.</p>
 */
public final class SeedSwapper {

    /** 已应用 swap 的世界: name -> 恢复信息. */
    private static final Map<String, RestoreInfo> APPLIED = new LinkedHashMap<>();

    private static final class RestoreInfo {
        Object worldOptions;
        Field seedField;
        long originalSeed;
        Object structureState;
        Field stateSeedField;
        long originalStateSeed;
        Field ringsSeedField;
        long originalRingsSeed;
    }

    private SeedSwapper() {
    }

    /** 由 1024 位特征种子派生 64 位秘密种子. */
    public static long deriveSwapSeed(long[] featureSeed) {
        byte[] material = Blake2b.longsToBytes(featureSeed);
        byte[] marker = "antisecracker-swap-v1".getBytes(StandardCharsets.US_ASCII);
        byte[] combined = new byte[material.length + marker.length];
        System.arraycopy(material, 0, combined, 0, material.length);
        System.arraycopy(marker, 0, combined, material.length, marker.length);
        byte[] hash = Blake2b.digest(combined, 64);
        long[] longs = Blake2b.bytesToLongs(hash, 0, 64);
        return longs[0];
    }

    /** 兼容 1.21 (serverLevelData.worldGenOptions) 与 26.x (worldGenSettings.options / PaperLevelOverrides). */
    private static Object findWorldOptions(Object level) throws ReflectiveOperationException {
        // 26.x: ServerLevel.worldGenSettings.options()
        try {
            Object wgs = Reflect.get(Reflect.field(level.getClass(), "worldGenSettings"), level);
            if (wgs != null) {
                return Reflect.method(wgs.getClass(), "options").invoke(wgs);
            }
        } catch (Throwable ignored) {
        }
        // 1.21: serverLevelData / getLevelData() -> worldGenOptions()
        Object levelData;
        try {
            levelData = Reflect.get(Reflect.field(level.getClass(), "serverLevelData"), level);
        } catch (Throwable t) {
            levelData = Reflect.method(level.getClass(), "getLevelData").invoke(level);
        }
        // 26.x 的 getLevelData 可能返回 PaperLevelOverrides 包装, 解包 rootData
        try {
            Object root = Reflect.get(Reflect.field(levelData.getClass(), "rootData"), levelData);
            if (root != null) {
                levelData = root;
            }
        } catch (Throwable ignored) {
        }
        return Reflect.method(levelData.getClass(), "worldGenOptions").invoke(levelData);
    }

    /** 应用 swap 保护, 返回描述. */
    public static synchronized String apply(AntiSeedCrackerPlugin plugin, World world, Object level, long[] featureSeed)
        throws ReflectiveOperationException {
        long swapSeed = deriveSwapSeed(featureSeed);
        StringBuilder detail = new StringBuilder();

        // 1. WorldOptions.seed
        Object worldOptions = findWorldOptions(level);
        Field seedField = Reflect.field(worldOptions.getClass(), "seed");
        long originalSeed = seedField.getLong(worldOptions);
        Reflect.setLong(seedField, worldOptions, swapSeed);
        detail.append("生成种子已替换");

        RestoreInfo info = new RestoreInfo();
        info.worldOptions = worldOptions;
        info.seedField = seedField;
        info.originalSeed = originalSeed;

        // 2. 结构状态种子 + 要塞环
        try {
            secureStructures(plugin, level, swapSeed, info);
            detail.append(", 结构/要塞环已重设");
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "重设结构种子失败 (结构可能仍用原种子): " + world.getName(), t);
        }

        APPLIED.put(world.getName(), info);
        return detail.toString();
    }

    /** 仅重设要塞环 (agent 模式兜底). */
    public static synchronized void secureRingsOnly(AntiSeedCrackerPlugin plugin, Object level, long[] featureSeed) {
        try {
            long swapSeed = deriveSwapSeed(featureSeed) ^ 0x5DEECE66DL;
            Object state = findStructureState(level);
            if (state == null) {
                return;
            }
            Field ringsSeed = findLongField(state, "concentricRingsSeed", "seed");
            if (ringsSeed != null) {
                Reflect.setLong(ringsSeed, state, swapSeed);
                invalidateRingCache(state);
                plugin.getLogger().info("要塞环已用派生种子重设 (兜底).");
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "要塞环兜底重设失败", t);
        }
    }

    private static void secureStructures(AntiSeedCrackerPlugin plugin, Object level, long swapSeed, RestoreInfo info)
        throws ReflectiveOperationException {
        Object state = findStructureState(level);
        if (state == null) {
            plugin.getLogger().warning("未找到 ChunkGeneratorStructureState, 跳过结构重设.");
            return;
        }
        Field stateSeed = findLongField(state, "levelSeed", "seed");
        if (stateSeed != null) {
            info.structureState = state;
            info.stateSeedField = stateSeed;
            info.originalStateSeed = stateSeed.getLong(state);
            Reflect.setLong(stateSeed, state, swapSeed);
        }
        Field ringsSeed = findLongField(state, "concentricRingsSeed");
        if (ringsSeed != null) {
            info.ringsSeedField = ringsSeed;
            info.originalRingsSeed = ringsSeed.getLong(state);
            Reflect.setLong(ringsSeed, state, swapSeed);
        }
        invalidateRingCache(state);

        // StructureCheck 若持有独立种子字段, 一并重设
        try {
            Object chunkSource = Reflect.method(level.getClass(), "getChunkSource").invoke(level);
            Field chunkMapField = Reflect.fieldByType(chunkSource.getClass(),
                Reflect.classForName("net.minecraft.server.level.ChunkMap"));
            Object chunkMap = Reflect.get(chunkMapField, chunkSource);
            Field scField = Reflect.fieldByType(chunkMap.getClass(),
                Reflect.classForName("net.minecraft.world.level.levelgen.structure.StructureCheck"));
            Object structureCheck = Reflect.get(scField, chunkMap);
            for (Field f : Reflect.fieldsByType(structureCheck.getClass(), long.class)) {
                // 只替换与原始世界种子相同的 long 字段, 避免误伤
                if (f.getLong(structureCheck) == info.originalSeed) {
                    Reflect.setLong(f, structureCheck, swapSeed);
                }
            }
        } catch (Throwable ignored) {
            // StructureCheck 无独立种子字段时忽略
        }
    }

    /** 查找 ChunkGeneratorStructureState (沿 ChunkMap/StructureCheck/ChunkGenerator 的字段类型搜索). */
    public static Object findStructureState(Object level) {
        try {
            Class<?> stateClass = Reflect.classForName("net.minecraft.world.level.chunk.ChunkGeneratorStructureState");
            Object chunkSource = Reflect.method(level.getClass(), "getChunkSource").invoke(level);
            // 最快路径: ServerChunkCache.getGeneratorState()
            try {
                Object state = Reflect.method(chunkSource.getClass(), "getGeneratorState").invoke(chunkSource);
                if (stateClass.isInstance(state)) {
                    return state;
                }
            } catch (Throwable ignored) {
            }
            // 快速路径: ServerChunkCache.chunkMap.chunkGeneratorState
            try {
                Field chunkMapField = Reflect.field(chunkSource.getClass(), "chunkMap");
                Object chunkMap = Reflect.get(chunkMapField, chunkSource);
                Field stateField = Reflect.field(chunkMap.getClass(), "chunkGeneratorState");
                Object state = Reflect.get(stateField, chunkMap);
                if (stateClass.isInstance(state)) {
                    return state;
                }
            } catch (Throwable ignored) {
            }
            // 深度优先搜索字段图 (限 3 层, 避免遍历整个世界)
            Object found = searchField(chunkSource, stateClass, 3);
            if (found != null) {
                return found;
            }
            Object generator = Reflect.method(chunkSource.getClass(), "getGenerator").invoke(chunkSource);
            return searchField(generator, stateClass, 2);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object searchField(Object root, Class<?> target, int depth) {
        if (root == null || depth < 0) {
            return null;
        }
        if (target.isInstance(root)) {
            return root;
        }
        Class<?> c = root.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (target.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object v = Reflect.get(f, root);
                    if (v != null) {
                        return v;
                    }
                }
            }
            c = c.getSuperclass();
        }
        if (depth > 0) {
            c = root.getClass();
            while (c != null && c != Object.class) {
                for (Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    String tn = f.getType().getName();
                    if (f.getType().isPrimitive() || tn.startsWith("java.") || tn.startsWith("it.unimi.")
                        || tn.startsWith("com.mojang.datafixers")) {
                        continue;
                    }
                    f.setAccessible(true);
                    Object v = Reflect.get(f, root);
                    if (v != null && v != root) {
                        Object found = searchField(v, target, depth - 1);
                        if (found != null) {
                            return found;
                        }
                    }
                }
                c = c.getSuperclass();
            }
        }
        return null;
    }

    private static Field findLongField(Object obj, String... names) {
        for (String name : names) {
            try {
                Field f = Reflect.field(obj.getClass(), name);
                if (f.getType() == long.class) {
                    return f;
                }
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /** 失效要塞环缓存, 让原版用新种子惰性重算 (兼容 Map/List 两种缓存形态). */
    public static void invalidateRingCache(Object state) {
        try {
            Field flag = findBooleanField(state, "hasGeneratedPositions");
            if (flag != null) {
                flag.setBoolean(state, false);
            }
            for (Field f : Reflect.fieldsByType(state.getClass(), Map.class)) {
                if (f.getName().toLowerCase().contains("ring")) {
                    Object v = Reflect.get(f, state);
                    if (v instanceof Map<?, ?> map) {
                        map.clear();
                    }
                }
            }
            for (Field f : Reflect.fieldsByType(state.getClass(), List.class)) {
                if (f.getName().toLowerCase().contains("ring")) {
                    Object v = Reflect.get(f, state);
                    if (v instanceof List<?> list) {
                        list.clear();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Field findBooleanField(Object obj, String name) {
        try {
            Field f = Reflect.field(obj.getClass(), name);
            if (f.getType() == boolean.class) {
                return f;
            }
        } catch (NoSuchFieldException ignored) {
        }
        return null;
    }

    /** 恢复所有 swap 修改. */
    public static synchronized void restoreAll(AntiSeedCrackerPlugin plugin) {
        for (Map.Entry<String, RestoreInfo> e : APPLIED.entrySet()) {
            RestoreInfo info = e.getValue();
            try {
                Reflect.setLong(info.seedField, info.worldOptions, info.originalSeed);
                if (info.structureState != null && info.stateSeedField != null) {
                    Reflect.setLong(info.stateSeedField, info.structureState, info.originalStateSeed);
                }
                if (info.structureState != null && info.ringsSeedField != null) {
                    Reflect.setLong(info.ringsSeedField, info.structureState, info.originalRingsSeed);
                    invalidateRingCache(info.structureState);
                }
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "恢复世界种子失败: " + e.getKey(), t);
            }
        }
        APPLIED.clear();
    }
}
