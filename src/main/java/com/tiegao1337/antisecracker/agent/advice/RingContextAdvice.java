package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;

/** ChunkGeneratorStructureState.generateRingPositions 进入/退出 → 设置要塞环上下文. */
public final class RingContextAdvice {

    @Advice.OnMethodEnter
    static void enter() {
        VeilBridge.enterRings();
    }

    @Advice.OnMethodExit
    static void exit() {
        VeilBridge.exitRings();
    }
}
