package com.tiegao1337.antisecracker.crypto;

import java.util.Arrays;

/**
 * 1024 位加密随机数引擎 (纯 Java, 不依赖 NMS).
 *
 * <p>原理与 Leaf/Matter 的 WorldgenCryptoRandom 相同:
 * 随机比特流 = BLAKE2b( BLAKE2b(1024位特征种子), 坐标 || 维度 || 盐 || 计数器 ).
 * 每个 (坐标, 盐类型, 盐, 计数器) 组合的比特流都直接由 1024 位种子单向派生,
 * 不存在可供 seedcracker 反推的 64 位线性同余/异或中间种子.</p>
 *
 * <p>本类为独立实现 (消息布局与 Matter 不完全相同, 不保证与 Leaf 生成结果逐位一致),
 * 但安全性质一致: 地形不变, 矿物/结构等全部不可破解.</p>
 */
public final class CryptoRandomEngine {

    public static final int SEED_LONGS = 16;
    public static final int SEED_BITS = SEED_LONGS * 64;
    private static final int BITS_PER_BLOCK = 512;

    private final long[] hashedSeed;
    private final int dimension;
    private final long[] message = new long[16];
    private final long[] bits = new long[8];
    private int bitIndex = BITS_PER_BLOCK;
    private long counter;
    private boolean haveNextNextGaussian;
    private double nextNextGaussian;

    public CryptoRandomEngine(long[] featureSeed, int dimension) {
        if (featureSeed.length != SEED_LONGS) {
            throw new IllegalArgumentException("feature seed must be " + SEED_BITS + "-bit");
        }
        this.hashedSeed = Blake2b.bytesToLongs(
            Blake2b.digest(Blake2b.longsToBytes(featureSeed), 64), 0, 64);
        this.dimension = dimension;
        rekey(0, 0, SaltType.DEFAULT, 0L);
    }

    private CryptoRandomEngine(CryptoRandomEngine other) {
        this.hashedSeed = other.hashedSeed;
        this.dimension = other.dimension;
        System.arraycopy(other.message, 0, this.message, 0, 16);
        System.arraycopy(other.bits, 0, this.bits, 0, 8);
        this.bitIndex = other.bitIndex;
        this.counter = other.counter;
        this.haveNextNextGaussian = other.haveNextNextGaussian;
        this.nextNextGaussian = other.nextNextGaussian;
    }

    /** 重新设定密钥上下文 (坐标 + 盐类型 + 盐). */
    public void rekey(int x, int z, SaltType type, long salt) {
        message[0] = packXZ(x, z);
        message[1] = ((long) dimension << 32) | (salt & 0xffffffffL);
        message[2] = type.ordinal();
        message[3] = 0L;
        Arrays.fill(message, 4, 16, 0L);
        counter = 0L;
        bitIndex = BITS_PER_BLOCK;
        haveNextNextGaussian = false;
    }

    public static long packXZ(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    public static int unpackX(long packed) {
        return (int) (packed >> 32);
    }

    public static int unpackZ(long packed) {
        return (int) packed;
    }

    private void refill() {
        message[3] = counter++;
        System.arraycopy(hashedSeed, 0, bits, 0, 8);
        Blake2b.compress(bits, message, 128L, true);
    }

    private static long mask(int n) {
        return n >= 64 ? -1L : (1L << n) - 1L;
    }

    private long getBits(int count) {
        if (bitIndex >= BITS_PER_BLOCK) {
            refill();
            bitIndex = 0;
        }
        int idx = bitIndex >>> 6;
        int off = bitIndex & 63;
        if (off + count <= 64) {
            long r = (bits[idx] >>> off) & mask(count);
            bitIndex += count;
            return r;
        }
        int first = 64 - off;
        long r = (bits[idx] >>> off) & mask(first);
        bitIndex += first;
        if (bitIndex >= BITS_PER_BLOCK) {
            refill();
            bitIndex = 0;
        }
        int second = count - first;
        r = (r << second) | (bits[bitIndex >>> 6] & mask(second));
        bitIndex += second;
        return r;
    }

    // ---- java.util.Random 风格 API ----

    public int next(int bits) {
        return (int) getBits(bits);
    }

    public int nextInt() {
        return (int) getBits(32);
    }

    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive");
        }
        if ((bound & -bound) == bound) { // 2 的幂
            return (int) ((bound * (long) getBits(31)) >> 31);
        }
        int bits = 32 - Integer.numberOfLeadingZeros(bound - 1);
        int r;
        do {
            r = (int) getBits(bits);
        } while (r >= bound);
        return r;
    }

    public long nextLong() {
        return getBits(64);
    }

    public boolean nextBoolean() {
        return getBits(1) != 0;
    }

    public float nextFloat() {
        return getBits(24) * 0x1.0p-24f;
    }

    public double nextDouble() {
        return getBits(53) * 0x1.0p-53;
    }

    public double nextGaussian() {
        if (haveNextNextGaussian) {
            haveNextNextGaussian = false;
            return nextNextGaussian;
        }
        double v1, v2, s;
        do {
            v1 = 2 * nextDouble() - 1;
            v2 = 2 * nextDouble() - 1;
            s = v1 * v1 + v2 * v2;
        } while (s >= 1 || s == 0);
        double multiplier = StrictMath.sqrt(-2 * StrictMath.log(s) / s);
        nextNextGaussian = v2 * multiplier;
        haveNextNextGaussian = true;
        return v1 * multiplier;
    }

    /** 原版播种调用对加密流无效 (密钥只由 1024 位种子与上下文决定). */
    public void setSeed(long seed) {
        // no-op
    }

    /** 跳过 count 个随机调用 (与 RandomSource.consumeCount 对应). */
    public void consumeCount(int count) {
        if (count <= 0) {
            return;
        }
        bitIndex += count;
        while (bitIndex >= BITS_PER_BLOCK) {
            bitIndex -= BITS_PER_BLOCK;
            refill();
        }
    }

    /** 派生一个独立但相关的子流 (与 RandomSource.fork 对应). */
    public CryptoRandomEngine fork() {
        CryptoRandomEngine fork = new CryptoRandomEngine(this);
        fork.nextLong(); // 去相关
        return fork;
    }

    /** 位置派生子流 (与 PositionalRandomFactory.at 对应). */
    public CryptoRandomEngine at(int x, int y, int z) {
        CryptoRandomEngine fork = new CryptoRandomEngine(this);
        fork.rekey(x, z, SaltType.DEFAULT, ((long) y << 32) | 0x9E3779B9L);
        return fork;
    }

    /** 种子派生子流 (与 PositionalRandomFactory.fromSeed 对应). */
    public CryptoRandomEngine fromSeed(long seed) {
        CryptoRandomEngine fork = new CryptoRandomEngine(this);
        fork.rekey(0, 0, SaltType.DEFAULT, seed);
        return fork;
    }
}
