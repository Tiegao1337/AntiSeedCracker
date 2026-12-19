package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;

/** WorldgenRandom 构造完成 → 替换内部随机源为加密随机源. */
public final class WorldgenRandomInitAdvice {

    @Advice.OnMethodExit
    static void exit(@Advice.This Object self) {
        VeilBridge.onRandomCreated(self);
    }
}
