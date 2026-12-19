package com.tiegao1337.antisecracker.agent.advice;

import com.tiegao1337.antisecracker.bridge.VeilBridge;
import com.tiegao1337.antisecracker.crypto.CryptoRandomEngine;
import net.bytebuddy.asm.Advice;

/**
 * WorldgenRandom.setDecorationSeed(long, int, int)
 * 原版播种在加密源上是无害空操作; 退出时以 (区块坐标, POPULATION 盐) 重设密钥,
 * 并把返回值替换为打包坐标 (供 setFeatureSeed 使用, 与 Matter 语义一致).
 */
public final class SetDecorationSeedAdvice {

    @Advice.OnMethodExit
    static void exit(@Advice.This Object self,
                     @Advice.Argument(1) int x,
                     @Advice.Argument(2) int z,
                     @Advice.Return(readOnly = false) long ret) {
        CryptoRandomEngine engine = VeilBridge.engineOf(self);
        if (engine == null) {
            return;
        }
        VeilBridge.rekeyDecoration(engine, x, z);
        ret = CryptoRandomEngine.packXZ(x, z);
    }
}
