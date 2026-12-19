package com.tiegao1337.antisecracker;

import com.tiegao1337.antisecracker.crypto.Blake2b;
import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/**
 * 1024 位特征种子的生成与持久化.
 *
 * <p>存储位置 (双保险):
 * <ol>
 *   <li>世界 PDC (跟随世界文件夹迁移);</li>
 *   <li>plugins/AntiSeedCracker/seeds.yml (备份/恢复).</li>
 * </ol>
 * 读取顺序: 配置指定 &gt; 世界 PDC &gt; seeds.yml &gt; 新生成.</p>
 */
public final class FeatureSeedStore {

    private final AntiSeedCrackerPlugin plugin;
    private final NamespacedKey pdcKey;
    private final File file;
    private final SecureRandom secureRandom = new SecureRandom();

    public FeatureSeedStore(AntiSeedCrackerPlugin plugin) {
        this.plugin = plugin;
        this.pdcKey = new NamespacedKey(plugin, "feature_seed");
        this.file = new File(plugin.getDataFolder(), "seeds.yml");
    }

    /** 获取或创建世界的 1024 位特征种子. */
    public long[] getOrCreate(World world) {
        // 1. 配置手动指定 (Leaf 兼容的 1024 位二进制字符串)
        String configured = plugin.veilConfig().featureLevelSeed;
        if (!configured.isEmpty()) {
            long[] parsed = parseBinarySeed(configured);
            if (parsed != null) {
                return parsed;
            }
            plugin.getLogger().warning("feature-level-seed 不是合法的 1024 位二进制字符串, 改为自动生成.");
        }

        // 2. 世界 PDC
        try {
            PersistentDataContainer pdc = world.getPersistentDataContainer();
            long[] stored = pdc.get(pdcKey, PersistentDataType.LONG_ARRAY);
            if (stored != null && stored.length == CryptoRandomEngine.SEED_LONGS) {
                return stored;
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "读取世界 PDC 失败: " + world.getName(), t);
        }

        // 3. seeds.yml (按世界 UID 匹配, 其次按名称)
        YamlConfiguration yml = loadFile();
        String uid = world.getUID().toString();
        long[] fromFile = readSeed(yml, "worlds." + world.getName());
        if (fromFile != null) {
            String storedUid = yml.getString("worlds." + world.getName() + ".uid", "");
            if (storedUid.isEmpty() || storedUid.equals(uid)) {
                persist(world, fromFile);
                return fromFile;
            }
            plugin.getLogger().warning("世界 " + world.getName() + " 的 UID 与 seeds.yml 记录不一致, 重新生成种子.");
        }

        // 4. 新生成
        long[] seed = generate(world);
        persist(world, seed);
        plugin.getLogger().info("已为世界 " + world.getName() + " 生成新的 1024 位特征种子并保存.");
        return seed;
    }

    private long[] generate(World world) {
        String secret = plugin.veilConfig().secret;
        if (secret != null && !secret.isEmpty()) {
            // 确定性派生: 相同世界种子 + 相同密钥 => 相同特征种子 (便于多服同步)
            byte[] base = (world.getSeed() + "|" + world.getName() + "|" + secret).getBytes(StandardCharsets.UTF_8);
            byte[] h1 = Blake2b.digest(concat(base, new byte[]{1}), 64);
            byte[] h2 = Blake2b.digest(concat(base, new byte[]{2}), 64);
            long[] seed = new long[CryptoRandomEngine.SEED_LONGS];
            System.arraycopy(Blake2b.bytesToLongs(h1, 0, 64), 0, seed, 0, 8);
            System.arraycopy(Blake2b.bytesToLongs(h2, 0, 64), 0, seed, 8, 8);
            return seed;
        }
        long[] seed = new long[CryptoRandomEngine.SEED_LONGS];
        for (int i = 0; i < seed.length; i++) {
            seed[i] = secureRandom.nextLong();
        }
        return seed;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private void persist(World world, long[] seed) {
        try {
            world.getPersistentDataContainer().set(pdcKey, PersistentDataType.LONG_ARRAY, seed);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "写入世界 PDC 失败: " + world.getName(), t);
        }
        YamlConfiguration yml = loadFile();
        String path = "worlds." + world.getName();
        List<Long> list = new ArrayList<>(seed.length);
        for (long l : seed) {
            list.add(l);
        }
        yml.set(path + ".uid", world.getUID().toString());
        yml.set(path + ".seed", list);
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "无法保存 seeds.yml!", e);
        }
    }

    private YamlConfiguration loadFile() {
        if (!file.exists()) {
            return new YamlConfiguration();
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    private static long[] readSeed(YamlConfiguration yml, String path) {
        List<Long> list = yml.getLongList(path + ".seed");
        if (list.size() != CryptoRandomEngine.SEED_LONGS) {
            return null;
        }
        long[] seed = new long[list.size()];
        for (int i = 0; i < seed.length; i++) {
            seed[i] = list.get(i);
        }
        return seed;
    }

    /** 解析 Leaf 格式的 1024 位二进制字符串. */
    public static long[] parseBinarySeed(String str) {
        if (str.length() != CryptoRandomEngine.SEED_BITS) {
            return null;
        }
        long[] seed = new long[CryptoRandomEngine.SEED_LONGS];
        for (int i = 0; i < seed.length; i++) {
            long v = 0;
            for (int j = 0; j < 64; j++) {
                char c = str.charAt(i * 64 + j);
                if (c != '0' && c != '1') {
                    return null;
                }
                v = (v << 1) | (c - '0');
            }
            seed[i] = v;
        }
        return seed;
    }

    /** 1024 位种子 -> Leaf 格式二进制字符串. */
    public static String toBinaryString(long[] seed) {
        StringBuilder sb = new StringBuilder(CryptoRandomEngine.SEED_BITS);
        for (long l : seed) {
            String bin = Long.toBinaryString(l);
            sb.append("0".repeat(64 - bin.length())).append(bin);
        }
        return sb.toString();
    }
}
