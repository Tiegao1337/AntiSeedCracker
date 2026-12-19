package com.tiegao1337.antisecracker.bridge;

import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import com.tiegao1337.antisecracker.crypto.SaltType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 运行时桥接器. 本类与加密核心一起被注入到 bootstrap/服务端类加载器,
 * 供注入到原版 WorldgenRandom 等类中的 Advice 代码调用.
 *
 * <p>注意: 本类不能直接引用任何 NMS 类型 (bootstrap 可见性),
 * 对 NMS 的访问全部通过字符串反射完成.</p>
 */
public final class VeilBridge {

    private static volatile boolean enabled;
    private static final Map<Object, Entry> WORLDS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Deque<Context>> CONTEXT = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Boolean> IN_RINGS = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** 诊断计数: create() 劫持调用次数 / 命中次数 / 环上下文进入次数. */
    public static volatile int ringCreateCalls;
    public static volatile int ringCreateHits;
    public static volatile int ringContextEnters;

    /** engine -> RandomSource 实现实例 的工厂 (由安装器注入, 避免 bootstrap 引用 NMS). */
    private static volatile Function<CryptoRandomEngine, Object> randomSourceFactory;

    /** ServerLevel 构造完成回调 (由插件设置, 用于在世界创建时立即注册保护). */
    private static volatile java.util.function.Consumer<Object> levelCreatedCallback;

    /** WorldgenRandom 内部 RandomSource 字段 (按类型名查找, 缓存). */
    private static volatile Field innerSourceField;
    private static volatile Class<?> innerSourceFieldOwner;
    /** CryptoRandomSource.engine 字段 (缓存). */
    private static volatile Field engineField;
    private static volatile Class<?> engineFieldOwner;

    private static final Object UNSAFE;
    private static final java.lang.reflect.Method UNSAFE_PUT_OBJECT;
    private static final java.lang.reflect.Method UNSAFE_OFFSET;

    static {
        Object u = null;
        java.lang.reflect.Method put = null;
        java.lang.reflect.Method off = null;
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            u = theUnsafe.get(null);
            put = unsafeClass.getMethod("putObject", Object.class, long.class, Object.class);
            off = unsafeClass.getMethod("objectFieldOffset", Field.class);
        } catch (Throwable ignored) {
        }
        UNSAFE = u;
        UNSAFE_PUT_OBJECT = put;
        UNSAFE_OFFSET = off;
    }

    private static final class Entry {
        final long[] seed;
        final int dimension;

        Entry(long[] seed, int dimension) {
            this.seed = seed;
            this.dimension = dimension;
        }
    }

    private static final class Context {
        final Object level;
        final int x;
        final int z;

        Context(Object level, int x, int z) {
            this.level = level;
            this.x = x;
            this.z = z;
        }
    }

    private VeilBridge() {
    }

    // ================= 插件侧 API (反射调用) =================

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setRandomSourceFactory(Function<CryptoRandomEngine, Object> factory) {
        randomSourceFactory = factory;
    }

    public static void setLevelCreatedCallback(java.util.function.Consumer<Object> callback) {
        levelCreatedCallback = callback;
    }

    /** ServerLevel 构造退出时由 Advice 调用. */
    public static void onLevelCreated(Object level) {
        java.util.function.Consumer<Object> cb = levelCreatedCallback;
        if (enabled && cb != null) {
            try {
                cb.accept(level);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void registerWorld(Object level, long[] seed, int dimension) {
        WORLDS.put(level, new Entry(seed.clone(), dimension));
    }

    public static void unregisterWorld(Object level) {
        WORLDS.remove(level);
    }

    public static void clearWorlds() {
        WORLDS.clear();
    }

    public static int registeredWorlds() {
        return WORLDS.size();
    }

    /** 诊断: 返回第一个注册的世界. */
    public static Object firstWorld() {
        return WORLDS.isEmpty() ? null : WORLDS.keySet().iterator().next();
    }

    // ================= Advice 侧 API =================

    public static boolean active() {
        return enabled && randomSourceFactory != null && !WORLDS.isEmpty();
    }

    /** WorldgenRandom 构造完成后调用: 把内部随机源替换为加密随机源. */
    public static void onRandomCreated(Object worldgenRandom) {
        if (!active()) {
            return;
        }
        try {
            Context ctx = CONTEXT.get().peek();
            Entry entry = null;
            int x = 0;
            int z = 0;
            if (ctx != null) {
                entry = WORLDS.get(ctx.level);
                x = ctx.x;
                z = ctx.z;
            }
            if (entry == null && WORLDS.size() == 1) {
                entry = WORLDS.values().iterator().next();
            }
            if (entry == null) {
                return;
            }
            CryptoRandomEngine engine = new CryptoRandomEngine(entry.seed, entry.dimension);
            engine.rekey(x, z, SaltType.DEFAULT, 0L);
            Object source = randomSourceFactory.apply(engine);
            Field f = innerField(worldgenRandom.getClass());
            if (f != null) {
                setFieldValue(f, worldgenRandom, source);
            }
        } catch (Throwable ignored) {
            // 注入失败时保持原版行为, 绝不崩服
        }
    }

    private static void setFieldValue(Field f, Object target, Object value) throws Exception {
        try {
            f.set(target, value);
        } catch (IllegalAccessException e) {
            if (UNSAFE != null) {
                long offset = (long) UNSAFE_OFFSET.invoke(UNSAFE, f);
                UNSAFE_PUT_OBJECT.invoke(UNSAFE, target, offset, value);
            } else {
                throw e;
            }
        }
    }

    /** 取出 WorldgenRandom 内部的加密引擎; 非加密实例返回 null. */
    public static CryptoRandomEngine engineOf(Object worldgenRandom) {
        if (!enabled) {
            return null;
        }
        try {
            Field f = innerField(worldgenRandom.getClass());
            if (f == null) {
                return null;
            }
            Object source = f.get(worldgenRandom);
            if (source == null) {
                return null;
            }
            Field ef = engineField(source.getClass());
            if (ef == null) {
                return null;
            }
            Object engine = ef.get(source);
            return engine instanceof CryptoRandomEngine cre ? cre : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static void rekeyDecoration(CryptoRandomEngine engine, int x, int z) {
        engine.rekey(x, z, SaltType.POPULATION, 0L);
    }

    public static void rekeyFeature(CryptoRandomEngine engine, long packedXZ, int index, int step) {
        engine.rekey(CryptoRandomEngine.unpackX(packedXZ), CryptoRandomEngine.unpackZ(packedXZ),
            SaltType.DECORATION, index + 10000L * step);
    }

    public static void rekeyLargeFeature(CryptoRandomEngine engine, long seed, int x, int z) {
        engine.rekey(x, z, SaltType.STRUCTURE_GENERATE, seed);
    }

    public static void rekeyLargeFeatureWithSalt(CryptoRandomEngine engine, int x, int z, int salt) {
        engine.rekey(x, z, SaltType.STRUCTURE_SPREAD, salt);
    }

    /** 史莱姆区块: 直接创建 SLIME_CHUNK 盐的加密随机源; 不可用时返回 null. */
    public static Object createSlimeRandom(int x, int z, long salt) {
        if (!active()) {
            return null;
        }
        Entry entry = soleEntry();
        if (entry == null) {
            return null;
        }
        CryptoRandomEngine engine = new CryptoRandomEngine(entry.seed, entry.dimension);
        engine.rekey(x, z, SaltType.SLIME_CHUNK, salt);
        return randomSourceFactory.apply(engine);
    }

    // ---- 上下文 (ChunkStep.apply / applyBiomeDecoration) ----

    public static void enterChunkStep(Object[] args) {
        enterGeneration(args);
    }

    public static void exitChunkStep() {
        Deque<Context> stack = CONTEXT.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void enterDecoration(Object[] args) {
        enterGeneration(args);
    }

    public static void exitDecoration() {
        exitChunkStep();
    }

    /** 通用生成上下文扫描: 从参数中提取 ServerLevel 与区块坐标. */
    public static void enterGeneration(Object[] args) {
        if (!enabled) {
            return;
        }
        try {
            Object level = null;
            int x = 0;
            int z = 0;
            boolean hasPos = false;
            for (Object arg : args) {
                if (arg == null) {
                    continue;
                }
                String cn = arg.getClass().getName();
                if (cn.endsWith("WorldGenContext") || cn.endsWith("ChunkGenerationTask")) {
                    Object lv = tryInvoke(arg, "level");
                    if (lv != null) {
                        level = normalizeLevel(lv);
                    }
                } else if (cn.endsWith("StructureManager")) {
                    Object lv = tryInvoke(arg, "level");
                    if (lv != null) {
                        level = normalizeLevel(lv);
                    }
                } else if (cn.endsWith("WorldGenRegion") || cn.endsWith("ServerLevel")) {
                    level = normalizeLevel(arg);
                } else if (cn.endsWith("ChunkAccess") || cn.endsWith("LevelChunk") || cn.endsWith("ProtoChunk")) {
                    Object pos = tryInvoke(arg, "getPos");
                    if (pos != null) {
                        Object minBlockX = tryInvoke(pos, "getMinBlockX");
                        Object minBlockZ = tryInvoke(pos, "getMinBlockZ");
                        if (minBlockX instanceof Number nx && minBlockZ instanceof Number nz) {
                            x = nx.intValue();
                            z = nz.intValue();
                            hasPos = true;
                        } else {
                            Object px = tryInvoke(pos, "x");
                            Object pz = tryInvoke(pos, "z");
                            if (px instanceof Number nx2 && pz instanceof Number nz2) {
                                x = nx2.intValue() << 4;
                                z = nz2.intValue() << 4;
                                hasPos = true;
                            }
                        }
                    }
                } else if (cn.endsWith("BlockPos")) {
                    Integer px = (Integer) tryInvoke(arg, "getX");
                    Integer pz = (Integer) tryInvoke(arg, "getZ");
                    if (px != null && pz != null) {
                        x = px;
                        z = pz;
                        hasPos = true;
                    }
                } else if (cn.endsWith("ChunkPos")) {
                    Object px = tryInvoke(arg, "x");
                    Object pz = tryInvoke(arg, "z");
                    if (px instanceof Number nx && pz instanceof Number nz) {
                        x = nx.intValue() << 4;
                        z = nz.intValue() << 4;
                        hasPos = true;
                    }
                }
            }
            Context prev = CONTEXT.get().peek();
            if (level == null && prev != null) {
                level = prev.level;
            }
            if (!hasPos && prev != null) {
                x = prev.x;
                z = prev.z;
            }
            CONTEXT.get().push(new Context(level, x, z));
        } catch (Throwable ignored) {
        }
    }

    // ---- 要塞环 ----

    public static void enterRings() {
        IN_RINGS.set(Boolean.TRUE);
        ringContextEnters++;
    }

    public static void exitRings() {
        IN_RINGS.set(Boolean.FALSE);
    }

    /** RandomSource.create() 被劫持时调用: 若在要塞环生成中则返回加密随机源, 否则 null. */
    public static Object onCreateRandomSource() {
        ringCreateCalls++;
        if (!active()) {
            return null;
        }
        boolean inRings = IN_RINGS.get();
        if (!inRings) {
            // 兜底: 直接检查调用栈 (某些版本/加载顺序下 generateRingPositions 的 Advice 可能未生效)
            inRings = StackWalker.getInstance().walk(frames -> frames.limit(10).anyMatch(f ->
                f.getClassName().equals("net.minecraft.world.level.chunk.ChunkGeneratorStructureState")
                    && f.getMethodName().equals("generateRingPositions")));
        }
        if (!inRings) {
            return null;
        }
        Entry entry = soleEntry();
        if (entry == null) {
            return null;
        }
        CryptoRandomEngine engine = new CryptoRandomEngine(entry.seed, entry.dimension);
        engine.rekey(0, 0, SaltType.STRONGHOLD_RINGS, 0L);
        ringCreateHits++;
        return randomSourceFactory.apply(engine);
    }

    private static Entry soleEntry() {
        Context ctx = CONTEXT.get().peek();
        if (ctx != null) {
            Entry e = WORLDS.get(ctx.level);
            if (e != null) {
                return e;
            }
        }
        if (WORLDS.size() == 1) {
            return WORLDS.values().iterator().next();
        }
        return null;
    }

    // ---- 诊断 ----

    /** 探测要塞环劫持是否生效: 返回创建出的随机源类名. */
    public static String probeRings(ClassLoader cl) {
        if (WORLDS.isEmpty()) {
            return "no registered worlds";
        }
        CONTEXT.get().push(new Context(WORLDS.keySet().iterator().next(), 0, 0));
        enterRings();
        try {
            Class<?> rs = Class.forName("net.minecraft.util.RandomSource", true, cl);
            Method create = rs.getMethod("create");
            Object result = create.invoke(null);
            return result == null ? "null" : result.getClass().getName();
        } catch (Throwable t) {
            return "error: " + t;
        } finally {
            exitRings();
            CONTEXT.get().pop();
        }
    }

    /** 探测 WorldgenRandom 构造注入: 在已知世界上下文中创建实例并检查内部随机源. */
    public static String probeRandom(ClassLoader cl) {
        if (WORLDS.isEmpty()) {
            return "no registered worlds";
        }
        Object level = WORLDS.keySet().iterator().next();
        CONTEXT.get().push(new Context(level, 0, 0));
        try {
            Class<?> rs = Class.forName("net.minecraft.util.RandomSource", true, cl);
            Class<?> lrs = Class.forName("net.minecraft.world.level.levelgen.LegacyRandomSource", true, cl);
            Class<?> wgr = Class.forName("net.minecraft.world.level.levelgen.WorldgenRandom", true, cl);
            Object legacy = lrs.getConstructor(long.class).newInstance(0L);
            Object random = wgr.getConstructor(rs).newInstance(legacy);
            Field inner = innerField(wgr);
            Object src = inner != null ? inner.get(random) : null;
            String name = src == null ? "null" : src.getClass().getName();
            if (src != null && name.endsWith("CryptoRandomSource")) {
                Method m = wgr.getMethod("setDecorationSeed", long.class, int.class, int.class);
                Object packed = m.invoke(random, 12345L, 64, -128);
                long expected = CryptoRandomEngine.packXZ(64, -128);
                name += " | setDecorationSeed=" + packed + (packed.equals(expected) ? " (OK)" : " (MISMATCH, expect " + expected + ")");
            }
            return name;
        } catch (Throwable t) {
            return "error: " + t;
        } finally {
            CONTEXT.get().pop();
        }
    }

    // ---- 内部工具 ----

    private static Object normalizeLevel(Object level) {
        // WorldGenRegion -> ServerLevel
        for (int i = 0; i < 4; i++) {
            if (level == null) {
                return null;
            }
            String cn = level.getClass().getName();
            if (cn.endsWith("ServerLevel")) {
                return level;
            }
            Object next = tryInvoke(level, "getLevel");
            if (next == null) {
                next = tryInvoke(level, "level");
            }
            if (next == null || next == level) {
                return level;
            }
            level = next;
        }
        return level;
    }

    private static Object tryInvoke(Object target, String method) {
        try {
            Method m = target.getClass().getMethod(method);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable t) {
            // 方法不存在时尝试同名字段 (如 ChunkGenerationTask.level)
            try {
                Field f = target.getClass().getField(method);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private static Field innerField(Class<?> clazz) {
        Field cached = innerSourceField;
        if (cached != null && innerSourceFieldOwner == clazz) {
            return cached;
        }
        Class<?> c = clazz;
        while (c != null) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getName().equals("net.minecraft.util.RandomSource")) {
                    f.setAccessible(true);
                    innerSourceField = f;
                    innerSourceFieldOwner = clazz;
                    return f;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Field engineField(Class<?> clazz) {
        Field cached = engineField;
        if (cached != null && engineFieldOwner == clazz) {
            return cached;
        }
        try {
            Field f = clazz.getField("engine");
            f.setAccessible(true);
            engineField = f;
            engineFieldOwner = clazz;
            return f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }
}
