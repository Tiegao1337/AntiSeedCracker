package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;
import net.minecraft.util.RandomSource;

/**
 * RandomSource.create() (静态接口方法) — 仅在要塞环生成上下文中
 * 把返回值替换为 STRONGHOLD_RINGS 盐的加密随机源.
 * (静态接口方法不支持 enter 阶段改写返回值, 故在 exit 阶段替换.)
 */
public final class RandomSourceCreateAdvice {

    @Advice.OnMethodExit
    static void exit(@Advice.Return(readOnly = false) RandomSource ret) {
        Object crypto = VeilBridge.onCreateRandomSource();
        if (crypto != null) {
            ret = (RandomSource) crypto;
        }
    }
}
