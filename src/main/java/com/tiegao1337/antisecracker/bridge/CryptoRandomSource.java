package com.tiegao1337.antisecracker.bridge;

import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.BitRandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

/**
 * 实现 NMS RandomSource 的加密随机源.
 * 本类被注入到服务端类加载器 (与 RandomSource 同一可见域).
 */
public final class CryptoRandomSource implements BitRandomSource {

    /** 公开字段: 供 VeilBridge 反射取回引擎. */
    public final CryptoRandomEngine engine;

    public CryptoRandomSource(CryptoRandomEngine engine) {
        this.engine = engine;
    }

    @Override
    public RandomSource fork() {
        return new CryptoRandomSource(engine.fork());
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return new CryptoPositionalFactory(engine);
    }

    @Override
    public void setSeed(long seed) {
        engine.setSeed(seed);
    }

    @Override
    public void consumeCount(int count) {
        engine.consumeCount(count);
    }

    @Override
    public int next(int bits) {
        return engine.next(bits);
    }

    @Override
    public int nextInt() {
        return engine.nextInt();
    }

    @Override
    public int nextInt(int bound) {
        return engine.nextInt(bound);
    }

    @Override
    public long nextLong() {
        return engine.nextLong();
    }

    @Override
    public boolean nextBoolean() {
        return engine.nextBoolean();
    }

    @Override
    public float nextFloat() {
        return engine.nextFloat();
    }

    @Override
    public double nextDouble() {
        return engine.nextDouble();
    }

    @Override
    public double nextGaussian() {
        return engine.nextGaussian();
    }
}
