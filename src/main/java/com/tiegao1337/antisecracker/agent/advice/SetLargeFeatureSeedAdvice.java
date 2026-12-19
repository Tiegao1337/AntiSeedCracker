package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.bytebuddy.asm.Advice;

/** WorldgenRandom.setLargeFeatureSeed(long, int, int) → STRUCTURE_GENERATE 盐. */
public final class SetLargeFeatureSeedAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    static boolean enter(@Advice.This Object self,
                         @Advice.Argument(0) long seed,
                         @Advice.Argument(1) int x,
                         @Advice.Argument(2) int z) {
        CryptoRandomEngine engine = VeilBridge.engineOf(self);
        if (engine == null) {
            return false;
        }
        VeilBridge.rekeyLargeFeature(engine, seed, x, z);
        return true;
    }
}
