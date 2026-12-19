package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import net.bytebuddy.asm.Advice;

/** ServerLevel 构造完成 → 回调插件注册世界 (早于出生点区块生成). */
public final class ServerLevelCreatedAdvice {

    @Advice.OnMethodExit
    static void exit(@Advice.This Object self) {
        VeilBridge.onLevelCreated(self);
    }
}
