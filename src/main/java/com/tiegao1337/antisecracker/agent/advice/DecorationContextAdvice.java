package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;

/** ChunkGenerator.applyBiomeDecoration(WorldGenLevel, ChunkAccess, StructureManager[, boolean]) → 上下文. */
public final class DecorationContextAdvice {

    @Advice.OnMethodEnter
    static void enter(@Advice.Argument(0) Object a0,
                      @Advice.Argument(1) Object a1,
                      @Advice.Argument(2) Object a2) {
        VeilBridge.enterGeneration(new Object[]{a0, a1, a2});
    }

    @Advice.OnMethodExit
    static void exit() {
        VeilBridge.exitChunkStep();
    }
}
