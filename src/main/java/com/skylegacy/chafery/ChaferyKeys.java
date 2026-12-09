package com.skylegacy.chafery;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

/** Chafery 全部 PDC 键（命名空间 chafery:，和 Quench 的 quench: 互不干扰）。 */
public final class ChaferyKeys {

    /** hammer / material / part / gear */
    public final NamespacedKey kind;
    /** 材料 id（material 用） */
    public final NamespacedKey mat;
    /** 零件 id（part 用） */
    public final NamespacedKey part;
    /** 烧制过 = 1 */
    public final NamespacedKey heated;
    /** 部位：sword / helmet / chestplate / leggings / boots */
    public final NamespacedKey slot;
    /** 已镀材料 id，逗号分隔 */
    public final NamespacedKey applied;
    /** 属性槽上限 */
    public final NamespacedKey slots;
    /** 锤子剩余次数 */
    public final NamespacedKey uses;
    public final NamespacedKey usesMax;
    /** 品质 0~3 */
    public final NamespacedKey quality;
    /** 本体系产出的成品（碎裂时不能用经验保住的那一类） */
    public final NamespacedKey crafted;
    /** 耐久耗尽 = 1（不碎，也不再提供属性） */
    public final NamespacedKey broken;
    /** 尖刺反伤值 */
    public final NamespacedKey thorns;
    /** 本体系铸造（享受锻造加成） */
    public final NamespacedKey forged;
    /** 额外耐久：当前 / 上限（先扣光它才扣原版耐久） */
    public final NamespacedKey extra;
    public final NamespacedKey extraMax;
    /** 修复流程状态：0 = 正常 / 1 = 烤过待敲 / 2 = 敲完待水淬（淬火前不能穿） */
    public final NamespacedKey temper;
    /** 寒霜等级 0~5（只有天外玄铁剑用） */
    public final NamespacedKey frost;
    /** frost_pending = 1：铁砧敲满了，等着去炼药锅淬火才算升级 */
    public final NamespacedKey frostPending;
    /** 【2026-12-05】expanded = 1：这件装备已经用玄龙之冠扩过一次属性槽（不能再扩） */
    public final NamespacedKey expanded;
    /** 【2026-12-05】weightless = 1：轻行扣敲过了，这件装备的减速词条被彻底去掉 */
    public final NamespacedKey weightless;
    /** 【2026-12-05】背包格数（0/没有 = 不是背包） */
    public final NamespacedKey bagSize;
    /** 【2026-12-05】护符槽标记 = 1 */
    public final NamespacedKey charmSlot;
    /** 【2026-12-05】护符 id（guard …） */
    public final NamespacedKey charm;
    /** 【2026-12-05】护符剩余耐久 */
    public final NamespacedKey charmUses;
    /** 【2026-12-05】容器内容（序列化后的字节） */
    public final NamespacedKey bag;
    /**
     * 【2026-12-05】foreign = 1：这件装备不是本系统出品（青龙套之类），
     * 上砧只允许"去隐"，<b>绝不改名 / 不重算数值</b>。
     */
    public final NamespacedKey foreign;
    /** 【2026-12-05】展示用盔甲架的标记（不许右键交互） */
    public final NamespacedKey display;
    /** 【2026-12-05】蜜脾的生命上限已经写进装备属性了（只写一次，防 HealthFix 重复记账） */
    public final NamespacedKey honeyBonus;
    /** 【2026-12-05】no_metal = 1：这件装备不许再吃金属系列材料（月华剑 / 星落系） */
    public final NamespacedKey noMetal;
    /**
     * 【2026-12-09】keep_look = 1：这件是「本系统承认、但外观/数值归别的插件管」的成品
     * （星落 / 蚀星 / 焰火套）。Chafery 只给它登记数据（属性槽、灵材、禁金属），
     * <b>绝不重写名字 / lore / 属性</b> —— 和 foreign 的区别是：它算"我们的"，
     * 属性槽、灵材、修复照常按本系统规则算。
     */
    public final NamespacedKey keepLook;
    /** 【2026-12-09】starfall = set / eclipse / firework：这件是星落系的哪一套（铁砧判断用） */
    public final NamespacedKey starfall;

    public ChaferyKeys(Plugin plugin) {
        kind = new NamespacedKey(plugin, "kind");
        mat = new NamespacedKey(plugin, "mat");
        part = new NamespacedKey(plugin, "part");
        heated = new NamespacedKey(plugin, "heated");
        slot = new NamespacedKey(plugin, "slot");
        applied = new NamespacedKey(plugin, "applied");
        slots = new NamespacedKey(plugin, "slots");
        uses = new NamespacedKey(plugin, "uses");
        usesMax = new NamespacedKey(plugin, "uses_max");
        quality = new NamespacedKey(plugin, "quality");
        crafted = new NamespacedKey(plugin, "crafted");
        broken = new NamespacedKey(plugin, "broken");
        thorns = new NamespacedKey(plugin, "thorns");
        forged = new NamespacedKey(plugin, "forged");
        extra = new NamespacedKey(plugin, "extra");
        extraMax = new NamespacedKey(plugin, "extra_max");
        temper = new NamespacedKey(plugin, "temper");
        frost = new NamespacedKey(plugin, "frost");
        frostPending = new NamespacedKey(plugin, "frost_pending");
        expanded = new NamespacedKey(plugin, "expanded");
        weightless = new NamespacedKey(plugin, "weightless");
        bagSize = new NamespacedKey(plugin, "bag_size");
        charmSlot = new NamespacedKey(plugin, "charm_slot");
        charm = new NamespacedKey(plugin, "charm");
        charmUses = new NamespacedKey(plugin, "charm_uses");
        bag = new NamespacedKey(plugin, "bag");
        foreign = new NamespacedKey(plugin, "foreign");
        display = new NamespacedKey(plugin, "display");
        honeyBonus = new NamespacedKey(plugin, "honey_bonus");
        noMetal = new NamespacedKey(plugin, "no_metal");
        keepLook = new NamespacedKey(plugin, "keep_look");
        starfall = new NamespacedKey(plugin, "starfall");
    }
}
