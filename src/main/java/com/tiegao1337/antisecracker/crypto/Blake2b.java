package com.tiegao1337.antisecracker.crypto;

/**
 * BLAKE2b-512 实现 (RFC 7693).
 *
 * <p>独立实现, 仅使用 RFC 公开常量. 用于把 1024 位特征种子与
 * (坐标, 维度, 盐, 计数器) 混合, 派生出不可逆的随机比特流.</p>
 */
public final class Blake2b {

    private static final long[] IV = {
        0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
        0x510e527fade682d1L, 0x9b05688c2b3e6c1fL, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L
    };

    private static final byte[][] SIGMA = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
        {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3},
        {11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4},
        {7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8},
        {9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13},
        {2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9},
        {12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11},
        {13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10},
        {6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5},
        {10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0},
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
        {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3}
    };

    private Blake2b() {
    }

    /** 标准 BLAKE2b 一次性摘要, outLen 取 1..64. */
    public static byte[] digest(byte[] input, int outLen) {
        if (outLen < 1 || outLen > 64) {
            throw new IllegalArgumentException("outLen must be 1..64");
        }
        long[] h = IV.clone();
        h[0] ^= 0x01010000L ^ outLen; // key_length=0, fanout=1, depth=1

        int fullBlocks = input.length / 128;
        int rem = input.length % 128;
        // 除最后一块外的所有满块
        for (int i = 0; i < fullBlocks; i++) {
            boolean last = (i == fullBlocks - 1) && rem == 0;
            long[] m = bytesToLongs(input, i * 128, 128);
            compress(h, m, (long) (i + 1) * 128, last);
        }
        // 最后一块 (不足 128 字节补零; 空输入也需一块)
        if (rem != 0 || fullBlocks == 0) {
            byte[] tail = new byte[128];
            System.arraycopy(input, fullBlocks * 128, tail, 0, rem);
            long[] m = bytesToLongs(tail, 0, 128);
            compress(h, m, (long) fullBlocks * 128 + rem, true);
        }
        byte[] out = new byte[outLen];
        for (int i = 0; i < outLen; i++) {
            out[i] = (byte) (h[i >>> 3] >>> (8 * (i & 7)));
        }
        return out;
    }

    /**
     * 以 chainValue(8 long) 为链接值, 对 128 字节消息块做一次压缩,
     * 结果写回 chainValue. 这是引擎派生随机比特流的核心原语.
     *
     * @param chainValue 8 个 long, 输入/输出
     * @param message    16 个 long (128 字节消息块)
     * @param counter    已处理字节计数 (低 64 位)
     * @param last       是否最终块
     */
    public static void compress(long[] chainValue, long[] message, long counter, boolean last) {
        long[] v = new long[16];
        System.arraycopy(chainValue, 0, v, 0, 8);
        System.arraycopy(IV, 0, v, 8, 8);
        v[12] ^= counter;
        // v[13] ^= counterHigh (0)
        if (last) {
            v[14] = ~v[14];
        }
        for (int round = 0; round < 12; round++) {
            byte[] s = SIGMA[round];
            g(v, 0, 4, 8, 12, message[s[0]], message[s[1]]);
            g(v, 1, 5, 9, 13, message[s[2]], message[s[3]]);
            g(v, 2, 6, 10, 14, message[s[4]], message[s[5]]);
            g(v, 3, 7, 11, 15, message[s[6]], message[s[7]]);
            g(v, 0, 5, 10, 15, message[s[8]], message[s[9]]);
            g(v, 1, 6, 11, 12, message[s[10]], message[s[11]]);
            g(v, 2, 7, 8, 13, message[s[12]], message[s[13]]);
            g(v, 3, 4, 9, 14, message[s[14]], message[s[15]]);
        }
        for (int i = 0; i < 8; i++) {
            chainValue[i] ^= v[i] ^ v[i + 8];
        }
    }

    private static void g(long[] v, int a, int b, int c, int d, long x, long y) {
        v[a] = v[a] + v[b] + x;
        v[d] = Long.rotateRight(v[d] ^ v[a], 32);
        v[c] = v[c] + v[d];
        v[b] = Long.rotateRight(v[b] ^ v[c], 24);
        v[a] = v[a] + v[b] + y;
        v[d] = Long.rotateRight(v[d] ^ v[a], 16);
        v[c] = v[c] + v[d];
        v[b] = Long.rotateRight(v[b] ^ v[c], 63);
    }

    /** 小端序把字节转成 long 数组. */
    public static long[] bytesToLongs(byte[] bytes, int offset, int length) {
        long[] out = new long[length / 8];
        for (int i = 0; i < out.length; i++) {
            long v = 0;
            for (int j = 7; j >= 0; j--) {
                v = (v << 8) | (bytes[offset + i * 8 + j] & 0xffL);
            }
            out[i] = v;
        }
        return out;
    }

    /** long 数组转小端序字节. */
    public static byte[] longsToBytes(long[] longs) {
        byte[] out = new byte[longs.length * 8];
        for (int i = 0; i < longs.length; i++) {
            long v = longs[i];
            for (int j = 0; j < 8; j++) {
                out[i * 8 + j] = (byte) (v >>> (8 * j));
            }
        }
        return out;
    }
}
