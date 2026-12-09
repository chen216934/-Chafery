package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 物品构造 / 数值计算 / lore 渲染。整套 Chafery 的物品都从这里出。 */
public final class Items {

    public static final String KIND_HAMMER = "hammer";
    public static final String KIND_MATERIAL = "material";
    public static final String KIND_PART = "part";
    public static final String KIND_GEAR = "gear";

    /*
     * 【重要】属性修饰符的 UUID 必须"每件装备都不一样"，否则同属性会互相顶掉——
     * 之前四件盔甲共用一个 UUID，结果只有一件生效（护甲条只加了 1 件）。
     * 这里按 属性+材质 生成稳定的 name-based UUID：同一件东西反复刷新不会重复叠加，
     * 不同材质/不同部位的装备互不干扰。
     */
    private static final String UUID_NS = "chafery:";

    private static UUID uuid(String attribute, Material material) {
        String key = UUID_NS + attribute + ":" + (material == null ? "none" : material.name());
        return UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private Items() {
    }

    /** 一件成品的最终数值。 */
    public static final class Stats {
        public double damage;
        public double armor;
        public double toughness;
        public double moveSpeed;
        public double thorns;

        public boolean empty() {
            return damage == 0.0D && armor == 0.0D && toughness == 0.0D
                    && moveSpeed == 0.0D && thorns == 0.0D;
        }
    }

    // ================================================================== 锤子

    public static ItemStack hammer(ChaferyPlugin plugin, int quality) {
        ChaferyConfig.HammerTier tier = plugin.settings().hammerTier(quality);
        ItemStack item = new ItemStack(Material.IRON_AXE);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.getPersistentDataContainer().set(plugin.keys().kind, PersistentDataType.STRING, KIND_HAMMER);
        meta.getPersistentDataContainer().set(plugin.keys().quality, PersistentDataType.INTEGER, quality);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        refreshHammer(plugin, item);
        return item;
    }

    public static void refreshHammer(ChaferyPlugin plugin, ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        int quality = intOf(plugin, item, plugin.keys().quality, 1);
        int max = Math.max(1, item.getType().getMaxDurability());
        int damage = meta instanceof org.bukkit.inventory.meta.Damageable
                ? ((org.bukkit.inventory.meta.Damageable) meta).getDamage() : 0;
        int left = Math.max(0, max - damage);
        int loss = lossPerHit(plugin, quality, max);
        int leftHits = left / Math.max(1, loss);
        ChaferyConfig.HammerTier tier = plugin.settings().hammerTier(quality);
        int extra = plugin.settings().hammerExtraUses(tier.material);
        int totalHits = tier.totalUses(extra);
        meta.setDisplayName(tier.name);
        List<String> lore = new ArrayList<String>();
        lore.add("§7把它敲在铁砧上的东西上");
        lore.add("§7耐久 §f" + left + " §7/ §f" + max + " §8（还能敲 §f" + leftHits + " §8次）");
        lore.add("§8总次数 §f" + totalHits + " §8= 品质 §f" + tier.uses
                + (extra > 0 ? " §8+ 材质 §f+" + extra + " §8(" + materialWord2(tier.material) + ")" : ""));
        lore.add("");
        lore.add("§8右键铁砧放料 · 左键铁砧敲击");
        lore.add("§8成功率加成 §f" + signed(tier.bonus * 100.0D) + "%");
        if (left <= 0) {
            lore.add("§c已经敲碎了");
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
    }

    // ================================================================== 材料 / 零件

    public static ItemStack material(ChaferyPlugin plugin, Materials.Def def, boolean heated) {
        ItemStack item = new ItemStack(def.item);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.getPersistentDataContainer().set(plugin.keys().kind, PersistentDataType.STRING, KIND_MATERIAL);
        meta.getPersistentDataContainer().set(plugin.keys().mat, PersistentDataType.STRING, def.id);
        // 不需要烧制的材料（木棍等）永远保持"未烧制"，避免出现"烧制的木棍"
        boolean hot = heated && def.heated;
        meta.getPersistentDataContainer().set(plugin.keys().heated, PersistentDataType.INTEGER, hot ? 1 : 0);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.setDisplayName(def.display());
        List<String> lore = new ArrayList<String>();
        lore.add("§8材料" + (hot ? " · 已烧制" : (def.heated ? " · 未烧制" : "")));
        for (Materials.Effect e : def.effects) {
            String shown = "move_speed".equals(e.type) ? signed(e.value * 100.0D) + "%" : signed(e.value);
            lore.add("§8· §7" + effectName(e.type) + " " + shown);
        }
        // 灵材：这块材料带的属性（敲进成品后按属性规则生效）
        if (def.isTrait()) {
            lore.add("§8——— 灵材 · 属性 ———");
            java.util.Set<String> slotWords = new java.util.LinkedHashSet<String>();
            for (String traitId : def.traits) {
                Traits.Def trait = plugin.traits() == null ? null : plugin.traits().byId(traitId);
                if (trait == null) {
                    lore.add("§8· §c" + traitId + " §8（属性没配）");
                    continue;
                }
                lore.add("§8· " + trait.display() + " " + trait.brief());
                slotWords.add(Traits.slotName(trait.slot));
            }
            if (!slotWords.isEmpty()) {
                // 【2026-12-09】灵材按部位分类：写清楚只能镀在哪，免得玩家白跑一趟
                lore.add("§8只能镀在：§f" + String.join("§8 / §f", slotWords));
            }
        }
        lore.add("");
        lore.add(heated ? "§7右键铁砧：当材料放上去" : "§7先拿去营火上烧制");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack part(ChaferyPlugin plugin, ChaferyConfig.PartDef def) {
        ItemStack item = new ItemStack(def.item);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.getPersistentDataContainer().set(plugin.keys().kind, PersistentDataType.STRING, KIND_PART);
        meta.getPersistentDataContainer().set(plugin.keys().part, PersistentDataType.STRING, def.id);
        meta.getPersistentDataContainer().set(plugin.keys().mat, PersistentDataType.STRING, def.materialId);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.setDisplayName(def.color + def.name);
        meta.setLore(Arrays.asList("§8零件 · 铸甲的料", "§7右键铁砧：当材料放上去"));
        item.setItemMeta(meta);
        // 【2026-12-05】背包 / 护符槽 / 护符：挂上各自的行为数据与详细说明
        Containers.decorate(plugin, def.id, item);
        return item;
    }

    // ================================================================== 成品

    /**
     * 铸一件成品。
     *
     * @param tierId 材质档位（iron / gold / diamond / alloy / netherite），决定外观底子和档位数值
     */
    public static ItemStack gear(ChaferyPlugin plugin, ChaferyConfig.GearDef def, String tierId) {
        String tier = tierId == null || tierId.trim().isEmpty()
                ? "iron" : tierId.trim().toLowerCase(java.util.Locale.ROOT);
        ItemStack item = new ItemStack(def.baseItem(tier));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(plugin.keys().kind, PersistentDataType.STRING, KIND_GEAR);
        pdc.set(plugin.keys().slot, PersistentDataType.STRING, def.slot);
        pdc.set(plugin.keys().crafted, PersistentDataType.INTEGER, 1);
        pdc.set(plugin.keys().forged, PersistentDataType.INTEGER, 1);
        pdc.set(plugin.keys().slots, PersistentDataType.INTEGER, plugin.settings().slots);
        pdc.set(plugin.keys().broken, PersistentDataType.INTEGER, 0);
        if (tier != null && !tier.isEmpty()) {
            pdc.set(plugin.keys().applied, PersistentDataType.STRING, tier);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        refreshGear(plugin, item);
        return item;
    }

    // ================================================================== 寒霜满级外观

    /**
     * 名字前缀：材料 id → 材料名；材料表里没有但档位表里有（天外玄铁 ti）→ 档位名；
     * 都没有才退回原版物品名。
     *
     * <p>【2026-12-04 修】天外玄铁只是 tiers 里的档，materials 里没有 ti 这一条，
     * 原来就退回"下界合金"（底子是 NETHERITE_SWORD），于是玄铁剑铸出来叫"下界合金剑"。</p>
     */
    private static String namePrefix(ChaferyPlugin plugin, ItemStack item, String mainId) {
        if (mainId != null) {
            Materials.Def main = plugin.materials().byId(mainId);
            if (main != null) {
                return main.display();
            }
            ChaferyConfig.TierDef tier = plugin.settings().tier(mainId);
            if (tier != null) {
                return tier.name;
            }
        }
        return materialWord(item.getType());
    }

    /**
     * 已镀材料 id 列表（<b>保留重复</b>）。
     *
     * <p>【服主要求】重复叠加同一种材料也要占槽 —— 所以这里**不去重**，
     * 镀两次仙人掌就是两条记录、占 2 槽、尖刺叠两次。
     * 基底材料永远是第 0 个。</p>
     */
    public static List<String> applied(ChaferyPlugin plugin, ItemStack item) {
        List<String> out = new ArrayList<String>();
        String raw = str(plugin, item, plugin.keys().applied);
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        for (String part : raw.split(",")) {
            String id = part.trim();
            if (!id.isEmpty()) {
                out.add(id);
            }
        }
        return out;
    }

    public static void setApplied(ChaferyPlugin plugin, ItemStack item, List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (id == null || id.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        setStr(plugin, item, plugin.keys().applied, sb.toString());
    }

    /** 重新算数值、写回属性修饰符和 lore。 */
    public static void refreshGear(ChaferyPlugin plugin, ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        // 【2026-12-05】外来装备（青龙套这种）：只去隐，绝不改名 / 不重算数值。
        // 以前会把「傲视青龙盔」改名成普通头盔、还把护甲从 20 改来改去。
        if (isForeign(plugin, item)) {
            unhideAttributes(item);
            return;
        }
        // 【2026-12-09】星落系（keep_look）：同样是"外观归别人管"，只去隐。
        // 不加这一条的话，星落件第一次镀灵材就会被改名成「钻石头盔」。
        if (keepLook(plugin, item)) {
            unhideAttributes(item);
            return;
        }
        String slot = str(plugin, item, plugin.keys().slot);
        ChaferyConfig.GearDef def = plugin.settings().gear(slot);
        if (def == null) {
            return;
        }
        boolean broken = intOf(plugin, item, plugin.keys().broken, 0) > 0;
        int temper = intOf(plugin, item, plugin.keys().temper, 0);
        // 未淬火 = 属性暂不生效（和已损毁同等对待），淬完自动恢复
        boolean inert = broken;
        Stats stats = stats(plugin, item);

        // ---- 名字 ----
        List<String> applied = applied(plugin, item);
        String mainId = applied.isEmpty() ? null : applied.get(0);
        String prefix = namePrefix(plugin, item, mainId);
        String frostName = intOf(plugin, item, plugin.keys().frost, 0) > 0
                ? "§b寒霜月华剑" : prefix + def.name;
        meta.setDisplayName((broken ? "§8[已损毁] " : (inert ? "§7[未淬火] " : "§f")) + frostName);

        // ---- 属性修饰符（加法原则，只动自己那份）----
        // 【坑】物品只要带了 AttributeModifiers 标签，原版自带的属性就整体失效，
        // 所以"最终值"必须显式写出来（不能只写个增量就指望原版底子还在）。
        // 但**别人写的修饰符一个都不能删**：服主服务器上有一堆超越原版数值的东西，
        // 上铁砧不能被我们压回设计值。所以分两种情况：
        //   · 这件属性上没有别人的修饰符 → 写"最终总值"（原版底子 + 我们的增量）
        //   · 已经有别人的修饰符         → 只写"我们的增量"，别人那部分原样留着
        Multimap<Attribute, AttributeModifier> old = meta.getAttributeModifiers();
        Multimap<Attribute, AttributeModifier> rebuilt = LinkedHashMultimap.create();
        if (old != null) {
            for (Map.Entry<Attribute, AttributeModifier> entry : old.entries()) {
                if (!ours(entry.getValue())) {
                    rebuilt.put(entry.getKey(), entry.getValue());
                }
            }
        }
        boolean foreignDamage = hasForeignFor(meta, Attribute.GENERIC_ATTACK_DAMAGE);
        boolean foreignArmor = hasForeignFor(meta, Attribute.GENERIC_ARMOR);
        boolean foreignToughness = hasForeignFor(meta, Attribute.GENERIC_ARMOR_TOUGHNESS);
        if (!inert) {
            if (stats.damage > 0.0D) {
                putNumber(rebuilt, Attribute.GENERIC_ATTACK_DAMAGE, "chafery.damage",
                        uuid("damage", item.getType()), EquipmentSlot.HAND,
                        foreignDamage ? stats.damage - foreignSum(meta, Attribute.GENERIC_ATTACK_DAMAGE)
                                : stats.damage);
            }
            if (stats.armor > 0.0D) {
                putNumber(rebuilt, Attribute.GENERIC_ARMOR, "chafery.armor",
                        uuid("armor", item.getType()), armorSlot(item.getType()),
                        foreignArmor ? stats.armor - foreignSum(meta, Attribute.GENERIC_ARMOR)
                                : stats.armor);
            }
            if (stats.toughness != 0.0D) {
                putNumber(rebuilt, Attribute.GENERIC_ARMOR_TOUGHNESS, "chafery.toughness",
                        uuid("toughness", item.getType()), armorSlot(item.getType()),
                        foreignToughness ? stats.toughness - foreignSum(meta, Attribute.GENERIC_ARMOR_TOUGHNESS)
                                : stats.toughness);
            }
            if (stats.moveSpeed != 0.0D) {
                rebuilt.put(Attribute.GENERIC_MOVEMENT_SPEED, new AttributeModifier(
                        uuid("speed", item.getType()), "chafery.speed", stats.moveSpeed,
                        AttributeModifier.Operation.ADD_SCALAR, armorSlot(item.getType())));
            }
        } else {
            // 损毁：总数必须归零。没有别人的修饰符就写 0（顺便顶掉原版默认，这就是 v22 那个坑）；
            // 有别人的就写"-别人的合计"把它们也抵消掉 —— 但别人的数据原样留着，修好就恢复。
            putNumber(rebuilt, Attribute.GENERIC_ATTACK_DAMAGE, "chafery.damage",
                    uuid("damage", item.getType()), EquipmentSlot.HAND,
                    -foreignSum(meta, Attribute.GENERIC_ATTACK_DAMAGE));
            putNumber(rebuilt, Attribute.GENERIC_ARMOR, "chafery.armor",
                    uuid("armor", item.getType()), armorSlot(item.getType()),
                    -foreignSum(meta, Attribute.GENERIC_ARMOR));
            putNumber(rebuilt, Attribute.GENERIC_ARMOR_TOUGHNESS, "chafery.toughness",
                    uuid("toughness", item.getType()), armorSlot(item.getType()),
                    -foreignSum(meta, Attribute.GENERIC_ARMOR_TOUGHNESS));
        }
        // 【2026-12-05】蜜脾改成常驻型「生命提升」药水（60 秒补 61 秒），
        // 不再往装备上写 max_health 属性修饰符 —— 那样会撞上 HealthFix 的记账，
        // 四件护甲还会被它求和成 +80。
        meta.setAttributeModifiers(rebuilt);
        meta.getPersistentDataContainer().set(plugin.keys().thorns, PersistentDataType.DOUBLE,
                inert ? 0.0D : stats.thorns);

        // ---- lore ----
        List<String> lore = new ArrayList<String>();
        lore.add("§8Chafery · 自制成品");
        if (def.damage > 0.0D) {
            lore.add("§7攻击伤害 §f" + one(stats.damage));
        }
        if (def.armor > 0.0D) {
            lore.add("§7护甲 §f" + one(stats.armor)
                    + (stats.toughness != 0.0D ? " §8/ §7韧性 §f" + one(stats.toughness) : ""));
        }
        if (stats.moveSpeed != 0.0D) {
            lore.add("§7移动速度 §f" + signed(stats.moveSpeed * 100.0D) + "%");
        }
        if (stats.thorns > 0.0D) {
            lore.add("§7尖刺 §f" + one(stats.thorns) + " §8（被攻击时反伤）");
        }
        // 额外耐久：材料给的这一层，先扣光它才扣原版耐久
        int extraMax = extraMax(plugin, item);
        int extra = intOf(plugin, item, plugin.keys().extra, -1);
        if (extra < 0 || extra > extraMax) {
            extra = extraMax;
        }
        meta.getPersistentDataContainer().set(plugin.keys().extra, PersistentDataType.INTEGER, extra);
        meta.getPersistentDataContainer().set(plugin.keys().extraMax, PersistentDataType.INTEGER, extraMax);
        if (extraMax > 0) {
            lore.add("§7额外耐久 §f" + extra + "§7/§f" + extraMax + " §8（先掉这层）");
        }

        int cap = slotCap(plugin, item);
        // 基底材料自带的那份属性不占槽；扩容材料（slot_bonus）也不占槽
        int infused = slotUsed(plugin, item);
        lore.add("");
        lore.add("§8——— 属性 " + Math.min(infused, cap) + "/" + cap + " ———");
        if (applied.isEmpty()) {
            lore.add("§8（还没有镀过材料）");
        }
        for (int i = 0; i < applied.size(); i++) {
            String appliedId = applied.get(i);
            Materials.Def def2 = plugin.materials().byId(appliedId);
            String appliedName;
            if (def2 != null) {
                appliedName = def2.display();
            } else {
                // 天外玄铁这种"只有档位、没有材料"的，用档位名，别把内部 id 露给玩家
                ChaferyConfig.TierDef tier2 = plugin.settings().tier(appliedId);
                appliedName = tier2 == null ? appliedId : tier2.name;
            }
            lore.add("§8· " + appliedName
                    + traitTag(plugin, def2) + (i == 0 ? " §8（基底）" : ""));
        }
        List<String> traitLines = traitLore(plugin, applied);
        if (!traitLines.isEmpty()) {
            lore.add("");
            lore.add("§8——— 灵材属性 ———");
            lore.addAll(traitLines);
        }
        lore.add("");
        if (broken) {
            lore.add("§c耐久耗尽：属性临时不生效");
        } else {
            lore.add("§8耐久耗尽时属性临时不生效，修好就恢复；不会碎");
        }
        if (temper == 2) {
            lore.add("§c未淬火：拿它右键 §f炼药锅（水）§c 淬一下才能用");
        }
        lore.add("§8修耐久：放砧上 + 基底材料敲，敲完还要水淬");
        meta.setLore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
    }

    /**
     * 成品最终数值 = <b>这件东西现有的底子</b> + 我们的增量。
     *
     * <p>【加法原则】增量 = 设计值 − 原版底子，然后加在物品"现有的底子"上。
     * 现有的底子指：这件属性上有别的插件写的修饰符就用它的合计，没有才按原版默认算。
     * 所以服主那些本来就比原版高的东西，上砧只会更猛，不会被压回设计值。</p>
     */
    public static Stats stats(ChaferyPlugin plugin, ItemStack item) {
        Stats stats = new Stats();
        String slot = str(plugin, item, plugin.keys().slot);
        ChaferyConfig.GearDef def = plugin.settings().gear(slot);
        if (def == null) {
            return stats;
        }
        ItemMeta meta = item.getItemMeta();
        double vanillaD = vanillaDamage(item.getType());
        double vanillaA = vanillaArmor(item.getType());
        double vanillaT = vanillaToughness(item.getType());

        // ---- 档位：基底材料决定档位，档位给"自带属性"（不占槽）----
        ChaferyConfig.TierDef tier = plugin.settings().tierOrIron(baseMaterialId(plugin, item));

        // ---- 设计值：用配置里的基准 + 档位加成（不跟原版取 max，否则下界合金会被原版底子顶高）----
        double designD = def.damage + tier.attackBonus;
        double designA = def.armor + tier.armorBonus;
        double designT = def.toughness + tier.toughnessBonus;
        // 同材质下"锻造出来的"比"原版直接做"更好
        if (intOf(plugin, item, plugin.keys().forged, 0) > 0) {
            designD += plugin.settings().forgedBonusDamage;
            if (def.armor > 0.0D) {
                designA += plugin.settings().forgedBonusArmor;
            }
        }
        // 每镀一次材料，全面属性保底 +1（不写死成下一档材质）
        List<String> matIds = applied(plugin, item);
        int infusions = Math.max(0, matIds.size() - 1);
        // 【2026-12-04】护甲那份保底：仙人掌这类 noFlatBonus 材料不算
        // （服主要求：仙人掌不再提供护甲值/护甲韧性；伤害那份还是照给）
        int armorInfusions = 0;
        for (int i = 1; i < matIds.size(); i++) {
            Materials.Def infDef = plugin.materials().byId(matIds.get(i));
            if (infDef == null || infDef.noFlatBonus) {
                continue;
            }
            armorInfusions++;
        }
        designD += infusions * plugin.settings().infuseFlatBonus;
        designA += armorInfusions * plugin.settings().infuseFlatBonus;
        // 基底材料（matIds[0]）的数值**不叠加**：它的属性已经由"档位"统一给过了，
        // 只有后面镀上去的材料才把数值加进来。
        for (int i = 0; i < matIds.size(); i++) {
            Materials.Def material = plugin.materials().byId(matIds.get(i));
            if (material == null) {
                continue;
            }
            designD += Materials.sum(material.effects, "damage");
            designA += Materials.sum(material.effects, "armor");
            designT += Materials.sum(material.effects, "toughness");
            stats.moveSpeed += Materials.sum(material.effects, "move_speed");
            stats.thorns += Materials.sum(material.effects, "thorns");
        }
        // 【移速只算一份】档位（tiers.*.move-speed）和材料（materials.*.effects.move_speed）
        // 如果都写了，会叠成双倍 —— 老配置里 tiers.iron.move-speed = -0.02 再加上
        // 材料 iron 的 -0.02，铁套就成了单件 -4%。这里只认材料那份，档位那份丢掉。
        double tierSpeed = tier.moveSpeed;
        if (tierSpeed != 0.0D) {
            Materials.Def baseDef = plugin.materials().byId(baseMaterialId(plugin, item));
            if (baseDef != null && Materials.sum(baseDef.effects, "move_speed") != 0.0D) {
                tierSpeed = 0.0D;
            }
        }
        stats.moveSpeed += tierSpeed;

        // 【2026-12-05】轻行扣：敲过之后这件装备的减速词条彻底作废（含材料那份）
        if (intOf(plugin, item, plugin.keys().weightless, 0) > 0) {
            stats.moveSpeed = 0.0D;
        }

        // ---- 加法：Δ = 设计值 − 原版底子，再落到物品现有底子上 ----
        double baseD = hasForeignFor(meta, Attribute.GENERIC_ATTACK_DAMAGE)
                ? foreignSum(meta, Attribute.GENERIC_ATTACK_DAMAGE) : vanillaD;
        double baseA = hasForeignFor(meta, Attribute.GENERIC_ARMOR)
                ? foreignSum(meta, Attribute.GENERIC_ARMOR) : vanillaA;
        double baseT = hasForeignFor(meta, Attribute.GENERIC_ARMOR_TOUGHNESS)
                ? foreignSum(meta, Attribute.GENERIC_ARMOR_TOUGHNESS) : vanillaT;
        stats.damage = baseD + (designD - vanillaD);
        stats.armor = baseA + (designA - vanillaA);
        stats.toughness = baseT + (designT - vanillaT);
        return stats;
    }

    // ================================================================== 属性修饰符小工具（加法原则）

    /** 我们自己写的修饰符（按名字前缀认），刷新时可以放心替换。 */
    private static boolean ours(AttributeModifier modifier) {
        String name = modifier == null ? null : modifier.getName();
        return name != null && name.startsWith("chafery.");
    }

    /** 这条属性上有没有别人（别的插件 / 原版底子之外）写的修饰符。 */
    private static boolean hasForeignFor(ItemMeta meta, Attribute attribute) {
        Multimap<Attribute, AttributeModifier> mods = meta.getAttributeModifiers();
        if (mods == null || mods.isEmpty()) {
            return false;
        }
        for (AttributeModifier modifier : mods.get(attribute)) {
            if (!ours(modifier)) {
                return true;
            }
        }
        return false;
    }

    /** 别人在这条属性上的合计量（只算 ADD_NUMBER，其它运算没法简单折算）。 */
    private static double foreignSum(ItemMeta meta, Attribute attribute) {
        Multimap<Attribute, AttributeModifier> mods = meta.getAttributeModifiers();
        if (mods == null) {
            return 0.0D;
        }
        double sum = 0.0D;
        for (AttributeModifier modifier : mods.get(attribute)) {
            if (!ours(modifier) && modifier.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                sum += modifier.getAmount();
            }
        }
        return sum;
    }

    private static void putNumber(Multimap<Attribute, AttributeModifier> into, Attribute attribute,
                                  String name, UUID id, EquipmentSlot slot, double amount) {
        into.put(attribute, new AttributeModifier(id, name, amount,
                AttributeModifier.Operation.ADD_NUMBER, slot));
    }

    // ================================================================== PDC 小工具

    public static String kind(ChaferyPlugin plugin, ItemStack item) {
        return str(plugin, item, plugin.keys().kind);
    }

    public static boolean is(ChaferyPlugin plugin, ItemStack item, String kind) {
        return kind.equals(kind(plugin, item));
    }

    public static String str(ChaferyPlugin plugin, ItemStack item, NamespacedKey key) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    public static void setStr(ChaferyPlugin plugin, ItemStack item, NamespacedKey key, String value) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, value);
        item.setItemMeta(meta);
    }

    public static int intOf(ChaferyPlugin plugin, ItemStack item, NamespacedKey key, int def) {
        if (item == null || item.getType() == Material.AIR) {
            return def;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return def;
        }
        Integer value = meta.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        return value == null ? def : value.intValue();
    }

    public static void setInt(ChaferyPlugin plugin, ItemStack item, NamespacedKey key, int value) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, value);
        item.setItemMeta(meta);
    }

    public static double doubleOf(ChaferyPlugin plugin, ItemStack item, NamespacedKey key, double def) {
        if (item == null || item.getType() == Material.AIR) {
            return def;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return def;
        }
        Double value = meta.getPersistentDataContainer().get(key, PersistentDataType.DOUBLE);
        return value == null ? def : value.doubleValue();
    }

    // ================================================================== 杂项

    /** 锤子每敲一下掉多少耐久（按最大耐久的比例，品质越高掉得越少）。
     *  次数 = 品质表次数 + 材质附加次数（铁 10 / 金 10 / 钻石 50 / 合金 50）。 */
    public static int lossPerHit(ChaferyPlugin plugin, int quality, int maxDurability) {
        int hits = Math.max(1, plugin.settings().hammerTotalUses(quality));
        return Math.max(1, Math.round(maxDurability / (float) hits));
    }

    /** 原版材质自带的近战伤害（我们的修饰符要减掉它）。 */
    public static double vanillaDamage(Material material) {
        if (material == null) {
            return 0.0D;
        }
        switch (material) {
            case WOODEN_SWORD: return 4.0D;
            case STONE_SWORD: return 5.0D;
            case IRON_SWORD: return 6.0D;
            case GOLDEN_SWORD: return 4.0D;
            case DIAMOND_SWORD: return 7.0D;
            case NETHERITE_SWORD: return 8.0D;
            default: return 0.0D;
        }
    }

    /** 原版材质自带的护甲值。 */
    public static double vanillaArmor(Material material) {
        if (material == null) {
            return 0.0D;
        }
        switch (material) {
            case IRON_HELMET: return 2.0D;
            case IRON_CHESTPLATE: return 6.0D;
            case IRON_LEGGINGS: return 5.0D;
            case IRON_BOOTS: return 2.0D;
            case DIAMOND_HELMET: return 3.0D;
            case DIAMOND_CHESTPLATE: return 8.0D;
            case DIAMOND_LEGGINGS: return 6.0D;
            case DIAMOND_BOOTS: return 3.0D;
            case NETHERITE_HELMET: return 3.0D;
            case NETHERITE_CHESTPLATE: return 8.0D;
            case NETHERITE_LEGGINGS: return 6.0D;
            case NETHERITE_BOOTS: return 3.0D;
            default: return 0.0D;
        }
    }

    /**
     * 这件东西的<b>基底材料</b> id —— 做它用的主要材料。
     *
     * <p>取值顺序：已镀材料列表的第一个（铸造时写进去的）；列表空着（原版物品直接上砧）
     * 就按物品本体反推（铁剑→iron、钻石甲→diamond）。</p>
     *
     * <p>基底材料有两个特权：① 只能用来修，不能给自己加属性；
     * ② 它自带的那份属性<b>不占属性槽</b>。</p>
     */
    public static String baseMaterialId(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        // 【2026-12-09】外来装备的 applied 里存的是玩家镀上去的灵材，第一条<b>不是</b>基底。
        // 服主定的口径：外来装备的基底永远按它本体的材质判（钻石甲 = diamond、铁甲 = iron），
        // 只用来判"能不能用这块料修"，<b>不写进 lore、不给它加基底属性</b>。
        if (isForeign(plugin, item)) {
            String byType = inferMaterialId(item.getType());
            return byType != null && plugin.materials().byId(byType) != null ? byType : null;
        }
        List<String> applied = applied(plugin, item);
        if (!applied.isEmpty()) {
            return applied.get(0);
        }
        String inferred = inferMaterialId(item.getType());
        return inferred != null && plugin.materials().byId(inferred) != null ? inferred : null;
    }

    /** 按物品本体反推材质（认不出的返回 null）。 */
    private static String inferMaterialId(Material material) {
        String name = material == null ? "" : material.name();
        if (name.startsWith("DIAMOND_")) {
            return "diamond";
        }
        if (name.startsWith("NETHERITE_")) {
            return "netherite";
        }
        if (name.startsWith("IRON_")) {
            return "iron";
        }
        if (name.startsWith("GOLDEN_")) {
            return "gold";
        }
        if (name.startsWith("LEATHER_")) {
            return "leather";
        }
        if (name.startsWith("CHAINMAIL_")) {
            return "chainmail";
        }
        if (name.startsWith("STONE_")) {
            return "stone";
        }
        if (name.startsWith("WOODEN_")) {
            return "wood";
        }
        return null;
    }

    /** 这件东西的基底材料（Def 版，认不出就 null）。 */
    public static Materials.Def baseMaterial(ChaferyPlugin plugin, ItemStack item) {
        return plugin.materials().byId(baseMaterialId(plugin, item));
    }

    /** 原版材质自带的护甲韧性（只有胸甲有）。 */
    public static double vanillaToughness(Material material) {
        if (material == null) {
            return 0.0D;
        }
        switch (material) {
            case DIAMOND_CHESTPLATE: return 2.0D;
            case NETHERITE_CHESTPLATE: return 3.0D;
            default: return 0.0D;
        }
    }

    private static EquipmentSlot armorSlot(Material material) {
        String name = material == null ? "" : material.name();
        if (name.endsWith("_HELMET")) {
            return EquipmentSlot.HEAD;
        }
        if (name.endsWith("_CHESTPLATE")) {
            return EquipmentSlot.CHEST;
        }
        if (name.endsWith("_LEGGINGS")) {
            return EquipmentSlot.LEGS;
        }
        if (name.endsWith("_BOOTS")) {
            return EquipmentSlot.FEET;
        }
        return EquipmentSlot.HAND;
    }

    /**
     * 额外耐久上限 = 档位自带的那层 + 后镀材料给的 durability。
     * 基底材料自己的 durability 不重复算（它就是档位那层）。
     *
     * <p>满级寒霜剑外观换成钻石剑后，原版底子耐久从 2031 掉到 1561，
     * 这里补 470 回去，数值不掉。</p>
     */
    public static int extraMax(ChaferyPlugin plugin, ItemStack item) {
        // 【2026-12-05】外来装备没有"额外耐久"这层：它们大多本来就是不可损坏的，
        // 再叠一层额外耐久只会让数字乱掉。
        if (isForeign(plugin, item)) {
            return 0;
        }
        ChaferyConfig.TierDef tier = plugin.settings().tierOrIron(baseMaterialId(plugin, item));
        double sum = tier.extraDurability;
        List<String> matIds = applied(plugin, item);
        for (int i = 1; i < matIds.size(); i++) {
            Materials.Def material = plugin.materials().byId(matIds.get(i));
            if (material != null) {
                sum += Materials.sum(material.effects, "durability");
            }
        }
        return Math.max(0, (int) Math.round(sum));
    }

    /** 把额外耐久充满（刚镀完材料时用）。 */
    public static void refillExtra(ChaferyPlugin plugin, ItemStack item) {
        setInt(plugin, item, plugin.keys().extra, extraMax(plugin, item));
    }

    // ================================================================== 属性槽

    /** 材质档 id 的中文名（给锤子 lore 用）。 */
    public static String materialWord2(String tierId) {
        if (tierId == null) {
            return "铁";
        }
        switch (tierId.toLowerCase(java.util.Locale.ROOT)) {
            case "gold": return "金";
            case "diamond": return "钻石";
            case "alloy": return "合金";
            case "netherite": return "下界合金";
            case "ti": return "天外玄铁";
            default: return "铁";
        }
    }

    /** 唯一能扩属性槽的零件 id（玄龙之冠）。 */
    public static final String CROWN_MATERIAL = "dragon_crown";

    // ================================================================== 【2026-12-05】外来装备（青龙套等）

    /** 这件东西是不是"别人的装备"（青龙套之类）：上了砧只许去隐，不许改名改数值。 */
    public static boolean isForeign(ChaferyPlugin plugin, ItemStack item) {
        return item != null && intOf(plugin, item, plugin.keys().foreign, 0) > 0;
    }

    /**
     * 【2026-12-09】这件东西是不是"外观归别人管"的成品（星落 / 蚀星 / 焰火套）。
     *
     * <p>和 {@link #isForeign} 的区别：它<b>算本系统的</b>（kind=gear、属性槽、灵材、
     * 修复、禁金属都按我们的规则走），只是名字 / lore / 属性数值由 SkyStarfall 自己负责，
     * 所以 {@link #refreshGear} 见到这个标记就只去隐、不重写外观。</p>
     */
    public static boolean keepLook(ChaferyPlugin plugin, ItemStack item) {
        return item != null && intOf(plugin, item, plugin.keys().keepLook, 0) > 0;
    }

    /** 有没有非本系统的属性修饰符（青龙套那种超大数值就是这么写的）。 */
    public static boolean hasForeignModifiers(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        Multimap<Attribute, AttributeModifier> mods = item.getItemMeta() == null
                ? null : item.getItemMeta().getAttributeModifiers();
        if (mods == null) {
            return false;
        }
        for (AttributeModifier mod : mods.values()) {
            if (!ours(mod)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 【2026-12-05】去隐：把"隐藏属性"这一类标记清掉，让护甲/伤害这些在物品说明里显示出来。
     * 只动 {@code HIDE_ATTRIBUTES}，附魔隐藏、不可破坏隐藏这些不碰。
     */
    public static boolean unhideAttributes(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        boolean changed = false;
        if (meta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)) {
            meta.removeItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            changed = true;
        }
        // 原版还有一层"HideFlags"整包隐藏，PDC/API 里就是上面这个 flag，
        // 但老物品常常是用 NBT HideFlags 写的，这里用 removeItemFlags 之后再兜底一次。
        item.setItemMeta(meta);
        return changed;
    }

    /**
     * 【2026-12-05】不占属性槽的只有"扩容件"本身（玄龙之冠），
     * 其余材料 —— 包括历史上当扩容材料用的下界之星 / 龙息 —— <b>全都占一格</b>。
     * 也就是说：那两样现在只是普通镀层，还照样吃格子。
     */
    private static final java.util.Set<String> FREE_SLOT = new java.util.HashSet<String>(
            java.util.Arrays.asList(CROWN_MATERIAL));

    /**
     * 【2026-12-05】回收时<b>不砍</b>的材料：月髓。
     *
     * <p>月髓是敲天外玄铁剑时锻造自带的，不是玩家主动镀的，砍掉它玩家也没法"少镀一次"。
     * 它<b>照样占一格</b>，只是回收时优先砍别的。</p>
     */
    private static final java.util.Set<String> NEVER_TRIM = new java.util.HashSet<String>(
            java.util.Arrays.asList("moonsoul"));

    /** 回收时能不能砍这条。 */
    private static boolean trimmable(String id) {
        String key = id == null ? "" : id.toLowerCase(java.util.Locale.ROOT);
        return !NEVER_TRIM.contains(key) && !FREE_SLOT.contains(key);
    }

    /** 这个材料占不占属性槽。 */
    private static boolean takesSlot(String id) {
        return !FREE_SLOT.contains(id == null ? "" : id.toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 【2026-12-05】"金属系列"材料：铁 / 金 / 钻石 / 合金 / 下界合金，以及它们做的板。
     *
     * <p>服主要求：月华剑和星落系套装<b>不能被升级成合金系列</b>
     * （否则一把月华剑会被镀成全套合金数据，数值体系就乱了）。</p>
     */
    public static final java.util.Set<String> METAL_MATERIALS = new java.util.HashSet<String>(
            java.util.Arrays.asList("iron", "gold", "diamond", "alloy", "netherite"));

    /** 这个材料 id 属不属于金属系列。 */
    public static boolean isMetalMaterial(ChaferyPlugin plugin, String materialId) {
        if (materialId == null) {
            return false;
        }
        String id = materialId.toLowerCase(java.util.Locale.ROOT);
        if (METAL_MATERIALS.contains(id)) {
            return true;
        }
        // 板这类零件的 material 字段指回金属，也算
        ChaferyConfig.PartDef part = plugin.settings().part(id);
        return part != null && part.materialId != null
                && METAL_MATERIALS.contains(part.materialId.toLowerCase(java.util.Locale.ROOT));
    }

    /** 这件装备是否禁止再吃金属材料（月华剑 / 打过禁金属标记的星落系）。 */
    public static boolean lockedFromMetal(ChaferyPlugin plugin, ItemStack item) {
        if (item == null) {
            return false;
        }
        if (intOf(plugin, item, plugin.keys().noMetal, 0) > 0) {
            return true;
        }
        // 月华剑：基底是天外玄铁（ti）
        return "ti".equalsIgnoreCase(baseMaterialId(plugin, item));
    }

    /**
     * 是不是「剑」类成品（长剑 + 天外玄铁剑）。剑不允许扩容属性槽。
     */
    public static boolean isSword(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        String slot = str(plugin, item, plugin.keys().slot);
        if ("sword".equalsIgnoreCase(slot)) {
            return true;
        }
        return item.getType().name().endsWith("_SWORD");
    }

    /**
     * 【2026-12-05】这件装备是不是已经用玄龙之冠扩过槽了。
     * <p>老版本靠「下界之星 / 龙息」自己带的 slot_bonus 扩容（已废）。
     * 现在只看 PDC 上的 {@code expanded} 标记 + 玄龙之冠那条材料记录。</p>
     */
    public static boolean expanded(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        if (intOf(plugin, item, plugin.keys().expanded, 0) > 0) {
            return true;
        }
        List<String> ids = applied(plugin, item);
        for (int i = 1; i < ids.size(); i++) {
            if (CROWN_MATERIAL.equalsIgnoreCase(ids.get(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 装备上"扩容"类材料给的额外属性槽。
     *
     * <p>【2026-12-05 服主要求】扩容只剩一条路：<b>玄龙之冠</b>，而且每件装备<b>只能扩一次</b>。
     * 以前下界之星 / 龙息各自 +1 的 {@code slot_bonus} 已经删了，这里不再认它。</p>
     */
    public static int slotBonus(ChaferyPlugin plugin, ItemStack item) {
        if (expanded(plugin, item)) {
            return 1;
        }
        return 0;
    }

    /** 真正占槽的材料数：基底不算、扩容/历史扩容材料（玄龙之冠 / 下界之星 / 龙息）也不算。 */
    public static int slotUsed(ChaferyPlugin plugin, ItemStack item) {

        List<String> ids = applied(plugin, item);
        int used = 0;
        // 外来装备没有"基底材料"这一条，所有记录都算占格
        int from = isForeign(plugin, item) ? 0 : 1;

        for (int i = from; i < ids.size(); i++) {
            if (takesSlot(ids.get(i))) {
                used++;
            }
        }

        return used;
    }

    /**
     * 【2026-12-05】把"超格"的装备收回到上限以内，返回被收走的材料 id（没动过就是空表）。
     *
     * <p>新规属性槽固定 3 格（玄龙之冠 +1，且剑不能扩）。历史上靠下界之星 / 龙息
     * 堆到 4~5 格的存量装备会超界，这里统一处理：</p>
     * <ul>
     *   <li>只从<b>末尾</b>倒着收（先镀进去的留下，后镀的收走），保证结果可预测；</li>
     *   <li>下界之星 / 龙息 / 玄龙之冠这类"不给格子"的材料本身不占格，不会被收；</li>
     *   <li>收完立刻 {@code refreshGear}，lore 和属性一起刷新。</li>
     * </ul>
     */
    public static List<String> sanitize(ChaferyPlugin plugin, ItemStack item) {
        List<String> taken = new ArrayList<String>();
        if (item == null || item.getType() == Material.AIR) {
            return taken;
        }
        if (!is(plugin, item, KIND_GEAR)) {
            return taken;
        }
        List<String> ids = applied(plugin, item);
        if (ids.size() <= 1) {
            return taken;
        }
        int cap = Math.max(0, slotCap(plugin, item));
        if (slotUsed(plugin, item) <= cap) {
            return taken;
        }
        // 从末尾往前收"真正占格"的材料，收够为止
        List<String> kept = new ArrayList<String>(ids);
        int real = 0;
        for (int i = 1; i < kept.size(); i++) {
            if (takesSlot(kept.get(i))) {
                real++;
            }
        }
        for (int i = kept.size() - 1; i >= 1 && real > cap; i--) {
            if (!takesSlot(kept.get(i))) {
                continue;   // 不占格的（玄龙之冠）保留
            }
            if (!trimmable(kept.get(i))) {
                continue;   // 月髓：占格但不当被砍对象
            }
            taken.add(0, kept.remove(i));
            real--;
        }
        if (taken.isEmpty()) {
            return taken;
        }
        setApplied(plugin, item, kept);
        refreshGear(plugin, item);
        return taken;
    }

    /**
     * 【2026-12-09】去魔石：把「除基底以外」的灵材记录全部洗掉。
     *
     * <ul>
     *   <li>本系统成品：保留 {@code applied[0]}（基底材料），其余删掉；</li>
     *   <li>外来装备（没有基底这一说）：{@code applied} 全清；</li>
     *   <li>星落系（keep_look）：保留基底，其余清掉（名字/lore 本来就不归我们管，不会动）；</li>
     *   <li>附魔、display、其他 NBT 一律不碰；{@code expanded}（玄龙之冠扩出来的格子）<b>不回收</b>。</li>
     * </ul>
     *
     * @return 被洗掉的材料 id（空表 = 本来就没东西可洗，调用方该提示玩家）
     */
    public static List<String> dispel(ChaferyPlugin plugin, ItemStack item) {
        List<String> removed = new ArrayList<String>();
        if (item == null || item.getType() == Material.AIR) {
            return removed;
        }
        List<String> applied = applied(plugin, item);
        int keep = isForeign(plugin, item) ? 0 : 1;
        if (applied.size() <= keep) {
            return removed;
        }
        removed.addAll(new ArrayList<String>(applied.subList(keep, applied.size())));
        setApplied(plugin, item, new ArrayList<String>(applied.subList(0, keep)));
        refreshGear(plugin, item);
        return removed;
    }

    /** 槽位上限 = 基础(+存在物品上的) + 扩容，封顶 {@code infuse.max-slots}。 */
    public static int slotCap(ChaferyPlugin plugin, ItemStack item) {
        int base = Math.max(
                intOf(plugin, item, plugin.keys().slots, plugin.settings().slots),
                plugin.settings().slots);

        return Math.min(plugin.settings().maxSlots, base + slotBonus(plugin, item));
    }

    /** 原版材质对应的中文前缀（把原版装备放上砧时用来起名字）。 */
    public static String materialWord(Material material) {
        String name = material == null ? "" : material.name();
        if (name.startsWith("NETHERITE")) {
            return "下界合金";
        }
        if (name.startsWith("DIAMOND")) {
            return "钻石";
        }
        if (name.startsWith("GOLDEN")) {
            return "金";
        }
        if (name.startsWith("CHAINMAIL")) {
            return "锁链";
        }
        if (name.startsWith("IRON")) {
            return "铁";
        }
        if (name.startsWith("STONE")) {
            return "石";
        }
        if (name.startsWith("WOODEN")) {
            return "木";
        }
        if (name.startsWith("LEATHER")) {
            return "皮革";
        }
        return "";
    }

    /** 材料后面挂的属性标记，例： §8[§d不死§8] */
    public static String traitTag(ChaferyPlugin plugin, Materials.Def def) {
        if (def == null || def.traits.isEmpty() || plugin.traits() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" §8[");
        int i = 0;
        for (String id : def.traits) {
            Traits.Def trait = plugin.traits().byId(id);
            if (i++ > 0) {
                sb.append("§8, ");
            }
            sb.append(trait == null ? "§c" + id : trait.display());
        }
        return sb.append("§8]").toString();
    }

    /** 已镀材料里带的全部属性（去重），每条一行说明。 */
    public static List<String> traitLore(ChaferyPlugin plugin, List<String> applied) {
        List<String> out = new ArrayList<String>();
        if (plugin.traits() == null) {
            return out;
        }
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String id : applied) {
            Materials.Def mat = plugin.materials().byId(id);
            if (mat == null) {
                continue;
            }
            for (String traitId : mat.traits) {
                if (!seen.add(traitId)) {
                    continue;
                }
                Traits.Def trait = plugin.traits().byId(traitId);
                out.add("§8· " + (trait == null ? "§c" + traitId : trait.display() + " " + trait.brief()));
            }
        }
        return out;
    }

    public static String effectName(String type) {        switch (type) {
            case "damage": return "伤害";
            case "armor": return "护甲";
            case "toughness": return "韧性";
            case "move_speed": return "移速";
            case "thorns": return "尖刺";
            case "durability": return "耐久";
            case "slot_bonus": return "属性槽";
            default: return type;
        }
    }

    public static String signed(double value) {
        String text = Math.abs(value - Math.rint(value)) < 0.0001D
                ? String.valueOf((long) Math.rint(value))
                : String.format("%.1f", value);
        return (value >= 0.0D ? "+" : "") + text;
    }

    public static String one(double value) {
        return String.format("%.1f", value);
    }
}
