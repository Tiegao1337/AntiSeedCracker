package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;

/** ChunkGenerator.createStructures(RegistryAccess, state, StructureManager, ChunkAccess, ...) → 上下文. */
public final class CreateStructuresContextAdvice {

    @Advice.OnMethodEnter
    static void enter(@Advice.Argument(0) Object a0,
                      @Advice.Argument(1) Object a1,
                      @Advice.Argument(2) Object a2,
                      @Advice.Argument(3) Object a3) {
        VeilBridge.enterGeneration(new Object[]{a0, a1, a2, a3});
    }

    @Advice.OnMethodExit
    static void exit() {
        VeilBridge.exitChunkStep();
    }
}
