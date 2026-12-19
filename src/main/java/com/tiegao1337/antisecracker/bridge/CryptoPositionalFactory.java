package com.tiegao1337.antisecracker.bridge;

import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

/** 位置派生随机源工厂 (RandomSource.forkPositional 的返回值). */
public final class CryptoPositionalFactory implements PositionalRandomFactory {

    private final CryptoRandomEngine base;

    public CryptoPositionalFactory(CryptoRandomEngine base) {
        this.base = base;
    }

    @Override
    public RandomSource at(int x, int y, int z) {
        return new CryptoRandomSource(base.at(x, y, z));
    }

    @Override
    public RandomSource fromHashOf(String name) {
        return new CryptoRandomSource(base.at(name.hashCode(), 0, name.length()));
    }

    @Override
    public RandomSource fromSeed(long seed) {
        return new CryptoRandomSource(base.fromSeed(seed));
    }

    @Override
    public void parityConfigString(StringBuilder sb) {
        sb.append("AntiSeedCracker CryptoPositionalFactory");
    }
}
