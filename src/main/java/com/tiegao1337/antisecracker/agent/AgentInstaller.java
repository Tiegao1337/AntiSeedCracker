package com.tiegao1337.antisecracker.agent;

import com.tiegao1337.antisecracker.AntiSeedCrackerPlugin;
import com.tiegao1337.antisecracker.agent.advice.DecorationContextAdvice;
import com.tiegao1337.antisecracker.agent.advice.CreateStructuresContextAdvice;
import com.tiegao1337.antisecracker.agent.advice.GenerationContextAdvice;
import com.tiegao1337.antisecracker.agent.advice.RandomSourceCreateAdvice;
import com.tiegao1337.antisecracker.agent.advice.RingContextAdvice;
import com.tiegao1337.antisecracker.agent.advice.SeedSlimeChunkAdvice;
import com.tiegao1337.antisecracker.agent.advice.ServerLevelCreatedAdvice;
import com.tiegao1337.antisecracker.agent.advice.SetDecorationSeedAdvice;
import com.tiegao1337.antisecracker.agent.advice.SetFeatureSeedAdvice;
import com.tiegao1337.antisecracker.agent.advice.SetLargeFeatureSeedAdvice;
import com.tiegao1337.antisecracker.agent.advice.SetLargeFeatureWithSaltAdvice;
import com.tiegao1337.antisecracker.agent.advice.WorldgenRandomInitAdvice;
import com.tiegao1337.antisecracker.nms.WorldAccess;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.logging.Level;

/**
 * agent 模式安装器:
 * <ol>
 *   <li>通过 ByteBuddyAgent 自挂载取得 Instrumentation;</li>
 *   <li>把加密核心与桥接器注入 bootstrap 类加载器 (全局可见);</li>
 *   <li>把 RandomSource 实现注入服务端类加载器;</li>
 *   <li>用 Advice 重转换 WorldgenRandom 等原版类 (等价于 Leaf/Matter 的 mixin);</li>
 * </ol>
 * 所有注入均为方法体级修改, 不改变类结构, 可通过 retransformation 安全完成.
 */
public final class AgentInstaller {

    private static final String PKG = "com.tiegao1337.antisecracker.";
    private static final String[] BOOTSTRAP_CLASSES = {
        PKG + "crypto.Blake2b",
        PKG + "crypto.SaltType",
        PKG + "crypto.CryptoRandomEngine",
        PKG + "bridge.VeilBridge",
        PKG + "bridge.VeilBridge$Context",
        PKG + "bridge.VeilBridge$Entry",
    };
    private static final String[] SERVER_CLASSES = {
        PKG + "bridge.CryptoRandomSource",
        PKG + "bridge.CryptoPositionalFactory",
    };

    private final AntiSeedCrackerPlugin plugin;
    private final Instrumentation instrumentation;
    private final ClassLoader serverClassLoader;
    private final Class<?> bridgeClass;
    private final Class<?> engineClass;
    private final Constructor<?> cryptoSourceCtor;
    private volatile Boolean ringsHookOk;

    private AgentInstaller(AntiSeedCrackerPlugin plugin, Instrumentation instrumentation,
                           ClassLoader serverClassLoader, Class<?> bridgeClass,
                           Class<?> engineClass, Constructor<?> cryptoSourceCtor) {
        this.plugin = plugin;
        this.instrumentation = instrumentation;
        this.serverClassLoader = serverClassLoader;
        this.bridgeClass = bridgeClass;
        this.engineClass = engineClass;
        this.cryptoSourceCtor = cryptoSourceCtor;
    }

    public static AgentInstaller install(AntiSeedCrackerPlugin plugin) throws Exception {
        System.setProperty("net.bytebuddy.experimental", "true");
        // 允许自挂载, 避免 ByteBuddy 走外部进程 attach (中文路径下外部进程会因编码问题失败)
        System.setProperty("jdk.attach.allowAttachSelf", "true");
        System.setProperty("net.bytebuddy.agent.attacher.dump",
            new File(plugin.getDataFolder(), "attach-dump.txt").getAbsolutePath());
        Instrumentation inst = attachInstrumentation(plugin);
        if (!inst.isRetransformClassesSupported()) {
            throw new IllegalStateException("JVM 不支持类重转换");
        }

        Class<?> worldgenRandom = Class.forName("net.minecraft.world.level.levelgen.WorldgenRandom",
            false, AgentInstaller.class.getClassLoader());
        ClassLoader serverCl = worldgenRandom.getClassLoader();

        // 1. bootstrap 注入
        injectBootstrap(plugin, inst);
        Class<?> bridge = Class.forName(PKG + "bridge.VeilBridge", true, null);
        Class<?> engine = Class.forName(PKG + "crypto.CryptoRandomEngine", true, null);

        // 2. 服务端类加载器注入
        for (String name : SERVER_CLASSES) {
            defineInServer(plugin, serverCl, name);
        }
        Class<?> cryptoSource = Class.forName(PKG + "bridge.CryptoRandomSource", true, serverCl);
        Constructor<?> ctor = cryptoSource.getConstructor(engine);

        AgentInstaller installer = new AgentInstaller(plugin, inst, serverCl, bridge, engine, ctor);

        // 3. 工厂: engine -> CryptoRandomSource (供 bootstrap 桥接器回调)
        Method setFactory = bridge.getMethod("setRandomSourceFactory", java.util.function.Function.class);
        setFactory.invoke(null, (java.util.function.Function<Object, Object>) eng -> {
            try {
                return ctor.newInstance(eng);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });

        // 4. Advice 重转换
        installer.installAdvice();
        return installer;
    }

    /** 取得 Instrumentation: 优先 ByteBuddy 快速路径, 失败则用全 ASCII 临时路径的外部子进程 attach. */
    private static Instrumentation attachInstrumentation(AntiSeedCrackerPlugin plugin) throws Exception {
        try {
            return ByteBuddyAgent.install();
        } catch (Throwable first) {
            plugin.getLogger().warning("ByteBuddy 直接挂载失败 (" + first.getMessage() + "), 尝试 ASCII 临时路径外部挂载...");
            return attachViaChildProcess(plugin, first);
        }
    }

    private static Instrumentation attachViaChildProcess(AntiSeedCrackerPlugin plugin, Throwable first) throws Exception {
        // 1. 从类资源重建最小 agent jar 到 ASCII 临时路径 (不依赖代码源 URL 形态)
        File agentTmp = File.createTempFile("antisecracker-agent-", ".jar");
        agentTmp.deleteOnExit();
        java.util.jar.Manifest mf = new java.util.jar.Manifest();
        mf.getMainAttributes().putValue("Manifest-Version", "1.0");
        mf.getMainAttributes().putValue("Agent-Class", "net.bytebuddy.agent.Installer");
        mf.getMainAttributes().putValue("Can-Retransform-Classes", "true");
        mf.getMainAttributes().putValue("Can-Redefine-Classes", "true");
        ClassLoader libCl = ByteBuddyAgent.class.getClassLoader();
        try (JarOutputStream out = new JarOutputStream(new java.io.FileOutputStream(agentTmp), mf)) {
            for (String res : new String[]{
                "net/bytebuddy/agent/Installer.class",
                "net/bytebuddy/agent/utility/nullability/AlwaysNull.class",
                "net/bytebuddy/agent/utility/nullability/MaybeNull.class",
                "net/bytebuddy/agent/utility/nullability/NeverNull.class",
                "net/bytebuddy/agent/utility/nullability/UnknownNull.class"}) {
                try (InputStream in = libCl.getResourceAsStream(res)) {
                    if (in == null) {
                        if (res.endsWith("Installer.class")) {
                            throw new IllegalStateException("无法读取 agent 类资源: " + res);
                        }
                        continue;
                    }
                    out.putNextEntry(new JarEntry(res));
                    in.transferTo(out);
                    out.closeEntry();
                }
            }
        }

        // 2. 构造只含 AttachMain 的临时 jar (避免子进程 classpath 出现中文路径)
        File mainTmp = File.createTempFile("antisecracker-attach-", ".jar");
        mainTmp.deleteOnExit();
        try (JarOutputStream out = new JarOutputStream(new java.io.FileOutputStream(mainTmp))) {
            for (String res : new String[]{
                "com/tiegao1337/antisecracker/agent/AttachMain.class"}) {
                out.putNextEntry(new JarEntry(res));
                out.write(readResource(plugin, res));
                out.closeEntry();
            }
        }

        // 3. 启动子进程 attach 回父进程
        String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        String pid = Long.toString(ProcessHandle.current().pid());
        ProcessBuilder pb = new ProcessBuilder(javaBin, "-cp", mainTmp.getAbsolutePath(),
            "com.tiegao1337.antisecracker.agent.AttachMain", pid, agentTmp.getAbsolutePath());
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        String output;
        try (InputStream in = proc.getInputStream()) {
            output = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        boolean finished = proc.waitFor(90, java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            proc.destroyForcibly();
            throw new IllegalStateException("外部 attach 子进程超时", first);
        }
        if (proc.exitValue() != 0) {
            throw new IllegalStateException("外部 attach 失败 (exit=" + proc.exitValue() + "): " + output, first);
        }

        // 4. 取回 Instrumentation
        // agent 的 Installer 由系统类加载器加载 (与库加载器中的副本不同)
        Class<?> installer = Class.forName("net.bytebuddy.agent.Installer", true, ClassLoader.getSystemClassLoader());
        Instrumentation inst = (Instrumentation) installer.getMethod("getInstrumentation").invoke(null);
        if (inst == null) {
            throw new IllegalStateException("外部 attach 后未取得 Instrumentation: " + output, first);
        }
        plugin.getLogger().info("已通过外部子进程完成 agent 挂载.");
        return inst;
    }

    private void installAdvice() {
        AgentBuilder.Listener listener = new AgentBuilder.Listener.Adapter() {
            @Override
            public void onError(String typeName, ClassLoader classLoader, JavaModule module, boolean loaded, Throwable throwable) {
                plugin.getLogger().log(Level.WARNING, "[AntiSeedCracker] 注入 " + typeName + " 失败", throwable);
            }
        };
        new AgentBuilder.Default()
            .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
            .with(AgentBuilder.InitializationStrategy.NoOp.INSTANCE)
            .with(AgentBuilder.TypeStrategy.Default.REDEFINE)
            .disableClassFormatChanges()
            .ignore(ElementMatchers.none())
            .with(listener)
            .type(ElementMatchers.named("net.minecraft.world.level.levelgen.WorldgenRandom"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(WorldgenRandomInitAdvice.class).on(ElementMatchers.isConstructor()))
                .visit(Advice.to(SetDecorationSeedAdvice.class).on(ElementMatchers.named("setDecorationSeed")))
                .visit(Advice.to(SetFeatureSeedAdvice.class).on(ElementMatchers.named("setFeatureSeed")))
                .visit(Advice.to(SetLargeFeatureSeedAdvice.class).on(ElementMatchers.named("setLargeFeatureSeed")))
                .visit(Advice.to(SetLargeFeatureWithSaltAdvice.class).on(ElementMatchers.named("setLargeFeatureWithSalt")))
                .visit(Advice.to(SeedSlimeChunkAdvice.class).on(ElementMatchers.named("seedSlimeChunk"))))
            .type(ElementMatchers.named("net.minecraft.world.level.chunk.ChunkGeneratorStructureState"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(RingContextAdvice.class).on(ElementMatchers.named("generateRingPositions"))))
            .type(ElementMatchers.named("net.minecraft.util.RandomSource"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(RandomSourceCreateAdvice.class)
                    .on(ElementMatchers.named("create").and(ElementMatchers.takesArguments(0)))))
            .type(ElementMatchers.named("net.minecraft.world.level.chunk.status.ChunkStep"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(GenerationContextAdvice.class).on(ElementMatchers.named("apply"))))
            .type(ElementMatchers.named("net.minecraft.world.level.chunk.ChunkGenerator"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(DecorationContextAdvice.class).on(ElementMatchers.named("applyBiomeDecoration")))
                .visit(Advice.to(CreateStructuresContextAdvice.class).on(ElementMatchers.named("createStructures"))))
            .type(ElementMatchers.named("net.minecraft.server.level.ServerLevel"))
            .transform((builder, type, cl, module, pd) -> builder
                .visit(Advice.to(ServerLevelCreatedAdvice.class).on(ElementMatchers.isConstructor())))
            .installOn(instrumentation);
    }

    // ================= 注入工具 =================

    private static void injectBootstrap(AntiSeedCrackerPlugin plugin, Instrumentation inst) throws Exception {
        File jar = new File(plugin.getDataFolder(), "runtime-bootstrap.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            for (String name : BOOTSTRAP_CLASSES) {
                String path = name.replace('.', '/') + ".class";
                byte[] bytes = readResource(plugin, path);
                out.putNextEntry(new JarEntry(path));
                out.write(bytes);
                out.closeEntry();
            }
        }
        inst.appendToBootstrapClassLoaderSearch(new JarFile(jar));
    }

    private static void defineInServer(AntiSeedCrackerPlugin plugin, ClassLoader serverCl, String name) throws Exception {
        try {
            Class.forName(name, false, serverCl);
            return; // 已注入过 (插件重载), 直接复用
        } catch (ClassNotFoundException ignored) {
        }
        byte[] bytes = readResource(plugin, name.replace('.', '/') + ".class");
        try {
            Method define = ClassLoader.class.getDeclaredMethod("defineClass",
               String.class, byte[].class, int.class, int.class);
            define.setAccessible(true);
            define.invoke(serverCl, name, bytes, 0, bytes.length);
            return;
        } catch (Throwable t) {
            // Paper 默认未开放 java.base/java.lang, 属预期情况, 走 addOpens 兜底
            plugin.getLogger().fine("defineClass 直接注入受限, 使用模块开放兜底: " + t);
        }
        addOpensJavaLang();
        Method define = ClassLoader.class.getDeclaredMethod("defineClass",
            String.class, byte[].class, int.class, int.class);
        define.setAccessible(true);
        define.invoke(serverCl, name, bytes, 0, bytes.length);
    }

    /** 通过受信任 Lookup 打开 java.base/java.lang (Paper 通常已自带 Add-Opens, 此处为兜底). */
    private static void addOpensJavaLang() throws Exception {
        Field theUnsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) theUnsafe.get(null);
        Field implLookupField = java.lang.invoke.MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
        Object base = unsafe.staticFieldBase(implLookupField);
        long offset = unsafe.staticFieldOffset(implLookupField);
        java.lang.invoke.MethodHandles.Lookup lookup =
            (java.lang.invoke.MethodHandles.Lookup) unsafe.getObject(base, offset);
        Method implAddOpens = Module.class.getDeclaredMethod("implAddOpens", String.class, Module.class);
        try {
            lookup.unreflect(implAddOpens).invoke(Object.class.getModule(), "java.lang", AgentInstaller.class.getModule());
        } catch (Throwable t) {
            throw new IllegalStateException("无法打开 java.base/java.lang 模块", t);
        }
    }

    private static byte[] readResource(AntiSeedCrackerPlugin plugin, String path) throws Exception {
        try (InputStream in = plugin.getResource(path)) {
            if (in == null) {
                throw new IllegalStateException("插件 jar 中缺少 " + path);
            }
            return in.readAllBytes();
        }
    }

    // ================= 插件侧操作 (全部经反射访问注入后的桥接器) =================

    public void activate() {
        invokeBridge("setEnabled", boolean.class, true);
    }

    public void deactivate() {
        invokeBridge("setEnabled", boolean.class, false);
    }

    public void setEnabled(boolean enabled) {
        invokeBridge("setEnabled", boolean.class, enabled);
    }

    public void registerWorld(Object level, long[] featureSeed) {
        int dim = WorldAccess.dimensionKey(level).hashCode();
        invokeBridge("registerWorld", new Class<?>[]{Object.class, long[].class, int.class},
            level, featureSeed, dim);
    }

    public void unregisterWorld(Object level) {
        invokeBridge("unregisterWorld", new Class<?>[]{Object.class}, level);
    }

    public void clearWorlds() {
        invokeBridge("clearWorlds", new Class<?>[0]);
    }

    /** 设置世界创建回调 (ServerLevel 构造完成时立即注册保护, 早于出生点区块生成). */
    public void setLevelCreatedCallback(java.util.function.Consumer<Object> callback) {
        invokeBridge("setLevelCreatedCallback", new Class<?>[]{java.util.function.Consumer.class}, callback);
    }

    public boolean ringsHookOk() {
        Boolean v = ringsHookOk;
        if (v == null) {
            v = probeRingsHook();
            ringsHookOk = v;
            if (!v) {
                plugin.getLogger().warning("要塞环随机源劫持未生效, 将改用派生种子重设要塞环 (不影响其他保护).");
            }
        }
        return v;
    }

    private void invokeBridge(String method, Class<?> paramType, Object arg) {
        invokeBridge(method, new Class<?>[]{paramType}, arg);
    }

    private void invokeBridge(String method, Class<?>[] params, Object... args) {
        try {
            bridgeClass.getMethod(method, params).invoke(null, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("桥接器调用失败: " + method, e);
        }
    }

    // ================= 诊断 =================

    private boolean probeRingsHook() {
        try {
            Method m = bridgeClass.getMethod("probeRings", ClassLoader.class);
            String result = (String) m.invoke(null, serverClassLoader);
            return result != null && result.endsWith("CryptoRandomSource");
        } catch (Throwable t) {
            return false;
        }
    }

    public List<String> probe() {
        List<String> lines = new ArrayList<>();
        try {
            lines.add("bridge.enabled=" + bridgeClass.getMethod("isEnabled").invoke(null)
                + " registeredWorlds=" + bridgeClass.getMethod("registeredWorlds").invoke(null));
            lines.add("WorldgenRandom 注入: " + bridgeClass.getMethod("probeRandom", ClassLoader.class).invoke(null, serverClassLoader));
            lines.add("要塞环劫持: " + bridgeClass.getMethod("probeRings", ClassLoader.class).invoke(null, serverClassLoader));
            lines.add("环诊断: contextEnters=" + bridgeClass.getField("ringContextEnters").get(null)
                + " createCalls=" + bridgeClass.getField("ringCreateCalls").get(null)
                + " createHits=" + bridgeClass.getField("ringCreateHits").get(null));
            Object level = bridgeClass.getMethod("firstWorld").invoke(null);
            if (level != null) {
                Object chunkSource = com.tiegao1337.antisecracker.nms.Reflect.method(level.getClass(), "getChunkSource").invoke(level);
                Object state = com.tiegao1337.antisecracker.nms.Reflect.method(chunkSource.getClass(), "getGeneratorState").invoke(chunkSource);
                java.lang.reflect.Field rf = com.tiegao1337.antisecracker.nms.Reflect.field(state.getClass(), "ringPositions");
                Object map = com.tiegao1337.antisecracker.nms.Reflect.get(rf, state);
                if (map instanceof java.util.Map<?, ?> m && !m.isEmpty()) {
                    Object future = m.values().iterator().next();
                    Object list = future.getClass().getMethod("join").invoke(future);
                    if (list instanceof java.util.List<?> l) {
                        StringBuilder sb = new StringBuilder("状态环坐标(前3): ");
                        for (int i = 0; i < Math.min(3, l.size()); i++) {
                            sb.append(l.get(i)).append(' ');
                        }
                        lines.add(sb.toString());
                    }
                }
            }
        } catch (Throwable t) {
            lines.add("probe 异常: " + t);
        }
        return lines;
    }
}
