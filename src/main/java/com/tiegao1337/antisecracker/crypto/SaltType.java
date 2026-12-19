package com.tiegao1337.antisecracker.crypto;

/**
 * 加密随机数的"域分隔盐类型".
 *
 * <p>不同用途的随机数流使用不同的盐类型, 保证彼此之间不存在可推导的关联
 * (例如钻石分布与村庄位置互不相关), 与 Leaf/Matter 的 Salt 枚举思路一致.</p>
 */
public enum SaltType {
    /** 未指定 (构造时的默认键). */
    DEFAULT,
    /** 区块装饰 (矿物/植被等地物). */
    POPULATION,
    /** 装饰步骤内的单个地物. */
    DECORATION,
    /** 结构候选位置 (random spread). */
    STRUCTURE_SPREAD,
    /** 结构概率裁剪. */
    STRUCTURE_PROBABILITY,
    /** 结构生成 (Structure.makeRandom / 结构选择). */
    STRUCTURE_GENERATE,
    /** 要塞环形分布. */
    STRONGHOLD_RINGS,
    /** 史莱姆区块. */
    SLIME_CHUNK,
    /** 晶洞. */
    GEODE,
    /** 拼图结构放置. */
    JIGSAW
}
