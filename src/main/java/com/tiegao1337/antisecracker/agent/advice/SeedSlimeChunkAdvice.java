package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;
import net.minecraft.util.RandomSource;

/**
 * WorldgenRandom.seedSlimeChunk(int, int, long, long/int)
 * → 退出时把返回值替换为 SLIME_CHUNK 盐的加密随机源.
 * (静态方法不支持 enter 阶段改写返回值, 故在 exit 阶段替换; 原版创建的临时对象无害.)
 */
public final class SeedSlimeChunkAdvice {

    @Advice.OnMethodExit
    static void exit(@Advice.Argument(0) int x,
                     @Advice.Argument(1) int z,
                     @Advice.Argument(3) long salt,
                     @Advice.Return(readOnly = false) RandomSource ret) {
        Object crypto = VeilBridge.createSlimeRandom(x, z, salt);
        if (crypto != null) {
            ret = (RandomSource) crypto;
        }
    }
}
