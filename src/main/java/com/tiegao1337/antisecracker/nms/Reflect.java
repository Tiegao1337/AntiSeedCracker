package com.tiegao1337.antisecracker.nms;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 反射工具: 按名称/类型查找字段与方法, 支持 final 字段写入. */
public final class Reflect {

    private static final sun.misc.Unsafe UNSAFE;

    static {
        sun.misc.Unsafe u = null;
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            u = (sun.misc.Unsafe) f.get(null);
        } catch (Throwable ignored) {
        }
        UNSAFE = u;
    }

    private Reflect() {
    }

    public static Class<?> classForName(String name) throws ClassNotFoundException {
        return Class.forName(name, true, Reflect.class.getClassLoader());
    }

    /** 沿继承链查找字段. */
    public static Field field(Class<?> clazz, String name) throws NoSuchFieldException {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(clazz.getName() + "#" + name);
    }

    /** 沿继承链按类型查找字段 (返回第一个匹配). */
    public static Field fieldByType(Class<?> clazz, Class<?> type) throws NoSuchFieldException {
        List<Field> all = fieldsByType(clazz, type);
        if (all.isEmpty()) {
            throw new NoSuchFieldException(clazz.getName() + " has no field of type " + type.getName());
        }
        return all.get(0);
    }

    public static List<Field> fieldsByType(Class<?> clazz, Class<?> type) {
        List<Field> out = new ArrayList<>();
        Class<?> c = clazz;
        while (c != null) {
            for (Field f : c.getDeclaredFields()) {
                if (type.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    out.add(f);
                }
            }
            c = c.getSuperclass();
        }
        return out;
    }

    public static Method method(Class<?> clazz, String name, Class<?>... params) throws NoSuchMethodException {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchMethodException(clazz.getName() + "#" + name);
    }

    /** 按名称查找方法 (不限参数, 取第一个). */
    public static Method methodByName(Class<?> clazz, String name) throws NoSuchMethodException {
        Class<?> c = clazz;
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name)) {
                    m.setAccessible(true);
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        throw new NoSuchMethodException(clazz.getName() + "#" + name);
    }

    public static Object get(Field f, Object target) {
        try {
            return f.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 写入字段, 对 final 字段逐级降级: 普通反射 -> Unsafe. */
    public static void set(Field f, Object target, Object value) {
        try {
            f.set(target, value);
            return;
        } catch (IllegalAccessException | IllegalArgumentException ignored) {
        }
        if (UNSAFE != null) {
            if (target == null) {
                Object base = UNSAFE.staticFieldBase(f);
                long offset = UNSAFE.staticFieldOffset(f);
                UNSAFE.putObject(base, offset, value);
            } else {
                long offset = UNSAFE.objectFieldOffset(f);
                UNSAFE.putObject(target, offset, value);
            }
            return;
        }
        throw new IllegalStateException("cannot set field " + f);
    }

    public static void setLong(Field f, Object target, long value) {
        try {
            f.setLong(target, value);
            return;
        } catch (IllegalAccessException | IllegalArgumentException ignored) {
        }
        if (UNSAFE != null) {
            if (target == null) {
                Object base = UNSAFE.staticFieldBase(f);
                long offset = UNSAFE.staticFieldOffset(f);
                UNSAFE.putLong(base, offset, value);
            } else {
                long offset = UNSAFE.objectFieldOffset(f);
                UNSAFE.putLong(target, offset, value);
            }
            return;
        }
        throw new IllegalStateException("cannot set long field " + f);
    }

    public static Object invoke(Method m, Object target, Object... args) {
        try {
            return m.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(cause);
        }
    }
}
