package com.tiegao1337.antisecracker.nms;

import org.bukkit.World;

/** 通过反射访问 NMS ServerLevel (兼容 1.21 ~ 26.x, Paper 运行时为 Mojang 映射). */
public final class WorldAccess {

    private WorldAccess() {
    }

    /** CraftWorld.getHandle() -> net.minecraft.server.level.ServerLevel */
    public static Object serverLevel(World world) throws ReflectiveOperationException {
        return Reflect.method(world.getClass(), "getHandle").invoke(world);
    }

    /** ServerLevel.getSeed() */
    public static long levelSeed(Object serverLevel) throws ReflectiveOperationException {
        return (long) Reflect.method(serverLevel.getClass(), "getSeed").invoke(serverLevel);
    }

    /** ServerLevel.dimension().location().toString() (维度标识, 用于派生维度盐). */
    public static String dimensionKey(Object serverLevel) {
        try {
            Object key = Reflect.method(serverLevel.getClass(), "dimension").invoke(serverLevel);
            Object loc = Reflect.method(key.getClass(), "location").invoke(key);
            return loc.toString();
        } catch (Throwable t) {
            return "unknown";
        }
    }
}
