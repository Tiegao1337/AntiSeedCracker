package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.bytebuddy.asm.Advice;

/** WorldgenRandom.setFeatureSeed(long, int, int) → DECORATION 盐重设密钥. */
public final class SetFeatureSeedAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    static boolean enter(@Advice.This Object self,
                         @Advice.Argument(0) long packedXZ,
                         @Advice.Argument(1) int index,
                         @Advice.Argument(2) int step) {
        CryptoRandomEngine engine = VeilBridge.engineOf(self);
        if (engine == null) {
            return false;
        }
        VeilBridge.rekeyFeature(engine, packedXZ, index, step);
        return true;
    }
}
