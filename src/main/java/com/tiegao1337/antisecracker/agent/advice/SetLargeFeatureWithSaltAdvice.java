package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.bytebuddy.asm.Advice;

/** WorldgenRandom.setLargeFeatureWithSalt(long, int, int, int) → STRUCTURE_SPREAD 盐. */
public final class SetLargeFeatureWithSaltAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    static boolean enter(@Advice.This Object self,
                         @Advice.Argument(1) int x,
                         @Advice.Argument(2) int z,
                         @Advice.Argument(3) int salt) {
        CryptoRandomEngine engine = VeilBridge.engineOf(self);
        if (engine == null) {
            return false;
        }
        VeilBridge.rekeyLargeFeatureWithSalt(engine, x, z, salt);
        return true;
    }
}
