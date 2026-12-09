package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 全部可调数值 + 成品/零件/配方定义。改 config.yml 后 /chafery reload 即可。 */
public final class ChaferyConfig {

    // ---- 锤子 ----
    public static final class HammerTier {
        public final String name;
        /** 品质表给的次数（原版耐久条摊成多少次） */
        public final int uses;
        public final double bonus;
        /** 材质档 id（iron / gold / diamond / alloy / netherite），决定"附加次数" */
        public final String material;

        HammerTier(String name, int uses, double bonus, String material) {
            this.name = name;
            this.uses = uses;
            this.bonus = bonus;
            this.material = material == null || material.trim().isEmpty()
                    ? "iron" : material.trim().toLowerCase(java.util.Locale.ROOT);
        }

        /** 品质次数 + 材质附加次数 = 这把锤子实际能敲几下 */
        public int totalUses(int extra) {
            return Math.max(1, uses) + Math.max(0, extra);
        }
    }

    // ---- 材质档位（铁 / 金 / 钻石 / 合金 / 下界合金）----
    public static final class TierDef {
        public final String id;
        public final String name;
        /** 对应 materials 里的 id（这个档位的"锭"） */
        public final String materialId;
        public final double attackBonus;
        public final double armorBonus;
        public final double toughnessBonus;
        public final double moveSpeed;
        public final int extraDurability;
        /** special tier: skip generic-recipes expansion */
        public final boolean special;
        /** 【2026-12-05】这一档走通用配方时的锻造成功率（< 0 = 用全局 forge.cast-base-rate） */
        public final double forgeRate;

        TierDef(String id, String name, String materialId, double attackBonus, double armorBonus,
                double toughnessBonus, double moveSpeed, int extraDurability, boolean special) {
            this(id, name, materialId, attackBonus, armorBonus, toughnessBonus, moveSpeed,
                    extraDurability, special, -1.0D);
        }

        TierDef(String id, String name, String materialId, double attackBonus, double armorBonus,
                double toughnessBonus, double moveSpeed, int extraDurability, boolean special,
                double forgeRate) {
            this.id = id;
            this.name = name;
            this.materialId = materialId;
            this.attackBonus = attackBonus;
            this.armorBonus = armorBonus;
            this.toughnessBonus = toughnessBonus;
            this.moveSpeed = moveSpeed;
            this.extraDurability = extraDurability;
            this.special = special;
            this.forgeRate = forgeRate;
        }
    }

    // ---- 成品定义：一件"形状"，各档位只差数值和底子物品 ----
    public static final class GearDef {
        public final String slot;
        public final String name;
        /** 铁档基准数值；其它档 = 基准 + 档位加成 */
        public final double damage;
        public final double armor;
        public final double toughness;
        public final int durability;
        /** 档位 id -> 底子物品（外观） */
        public final Map<String, Material> items;

        GearDef(String slot, String name, double damage, double armor,
                double toughness, int durability, Map<String, Material> items) {
            this.slot = slot;
            this.name = name;
            this.damage = damage;
            this.armor = armor;
            this.toughness = toughness;
            this.durability = durability;
            this.items = items;
        }

        /** 这个档位的外观底子；没配就退回第一个。 */
        public Material baseItem(String tierId) {
            Material item = tierId == null ? null : items.get(tierId.toLowerCase(java.util.Locale.ROOT));
            if (item != null) {
                return item;
            }
            return items.isEmpty() ? Material.IRON_INGOT : items.values().iterator().next();
        }
    }

    // ---- 零件定义 ----
    public static final class PartDef {
        public final String id;
        public final String name;
        public final String color;
        public final Material item;
        public final String materialId;

        PartDef(String id, String name, String color, Material item, String materialId) {
            this.id = id;
            this.name = name;
            this.color = color;
            this.item = item;
            this.materialId = materialId;
        }
    }

    // ---- 配方 ----
    public static final class RecipeDef {
        public final String id;
        /** part / gear */
        public final String kind;
        public final String partId;
        public final String slot;
        /** key（mat:iron / part:iron_plate） -> 数量 */
        public final Map<String, Integer> need;
        /** 输出锤子时的品质（kind=hammer 用） */
        public final int quality;
        /** 输出属于哪个材质档（kind=gear / part 用） */
        public final String tier;
        /** 这条配方单独的成功率（< 0 = 用全局 forge.cast-base-rate） */
        public final double rate;
        /** 这条配方单独要成功几次（<= 0 = 用全局 forge.cast-hits） */
        public final int hits;

        RecipeDef(String id, String kind, String partId, String slot, Map<String, Integer> need,
                  int quality, String tier, double rate, int hits) {
            this.id = id;
            this.kind = kind;
            this.partId = partId;
            this.slot = slot;
            this.need = need;
            this.quality = quality;
            this.tier = tier;
            this.rate = rate;
            this.hits = hits;
        }
    }

    public final Map<Integer, HammerTier> hammerTiers = new LinkedHashMap<Integer, HammerTier>();
    public int hammerDefaultUses = 50;
    /** 材质档 → 附加次数（hammer.extra-uses） */
    public final Map<String, Integer> hammerExtraUses = new LinkedHashMap<String, Integer>();

    public int hitIntervalMs = 500;
    public int castHits = 3;
    public double castBaseRate = 0.75D;
    public double rateDropPerHit = 0.05D;
    public double shatterChance = 0.08D;

    public int repairHits = 3;
    public double repairRestore = 0.20D;
    public double repairSuccess = 0.80D;
    public double repairFailDamage = 0.10D;
    public double repairFailShatter = 0.10D;
    public int xpSaveLevels = 5;

    public int infuseHits = 2;
    public double infuseSuccess = 0.75D;
    public double infuseFailShatter = 0.10D;
    public int slots = 3;
    public int maxSlots = 5;

    // ---- 砧上视觉（和 Quench 的 display.yml 同一套参数）----
    public double displayOffsetX = 0.10D;
    public double displayOffsetY = 0.0D;
    public double displayOffsetZ = 0.0D;
    public double displayYaw = 150.0D;
    public double displayPoseX = 90.0D;
    public double displayPoseY = 0.0D;
    public double displayPoseZ = 90.0D;
    public double displayCenterX = -0.68D;
    public double displayCenterZ = -0.49D;
    public double displayPitch = 0.0D;
    /** 铁砧朝向换算后的整体微调（度），实测用 -90 校正 */
    public double anvilYawOffset = 180.0D;
    /** 世界坐标系偏移：不跟着铁砧朝向转，直接加在世界坐标上 */
    /** 绝对朝向：设了就无视"玩家放下去时的朝向 + yaw + 180"，直接用它 */
    public Double worldYaw = null;
    public double worldX = 0.0D;
    public double worldY = 0.0D;
    public double worldZ = 0.0D;

    /** 某个部位的显示参数（没配就退回 display 默认）。 */
    public DisplayParams displayFor(String slot) {
        DisplayParams base = new DisplayParams(displayOffsetX, displayOffsetY, displayOffsetZ,
                displayYaw, displayPitch, displayPoseX, displayPoseY, displayPoseZ,
                displayCenterX, displayCenterZ);
        return slotOverrides.containsKey(slot) ? base.merge(slotOverrides.get(slot)) : base;
    }

    public final Map<String, DisplayParams> slotOverrides = new LinkedHashMap<String, DisplayParams>();

    public double forgedBonusDamage = 1.0D;
    public double forgedBonusArmor = 1.0D;
    public double infuseFlatBonus = 1.0D;

    /** 一组显示参数（可空值 = 用默认）。 */
    public static final class DisplayParams {
        public Double x, y, z, yaw, pitch, poseX, poseY, poseZ, centerX, centerZ;

        public DisplayParams(Double x, Double y, Double z, Double yaw, Double pitch,
                             Double poseX, Double poseY, Double poseZ, Double centerX, Double centerZ) {
            this.x = x; this.y = y; this.z = z; this.yaw = yaw; this.pitch = pitch;
            this.poseX = poseX; this.poseY = poseY; this.poseZ = poseZ;
            this.centerX = centerX; this.centerZ = centerZ;
        }

        /** 用自己非空的项覆盖 base。 */
        public DisplayParams merge(DisplayParams over) {
            return new DisplayParams(
                    over.x != null ? over.x : x,
                    over.y != null ? over.y : y,
                    over.z != null ? over.z : z,
                    over.yaw != null ? over.yaw : yaw,
                    over.pitch != null ? over.pitch : pitch,
                    over.poseX != null ? over.poseX : poseX,
                    over.poseY != null ? over.poseY : poseY,
                    over.poseZ != null ? over.poseZ : poseZ,
                    over.centerX != null ? over.centerX : centerX,
                    over.centerZ != null ? over.centerZ : centerZ);
        }
    }

    public final Map<String, GearDef> gear = new LinkedHashMap<String, GearDef>();
    public final Map<String, PartDef> parts = new LinkedHashMap<String, PartDef>();
    public final List<RecipeDef> recipes = new ArrayList<RecipeDef>();
    public final Map<String, TierDef> tiers = new LinkedHashMap<String, TierDef>();

    public void load(FileConfiguration config) {
        hammerTiers.clear();
        gear.clear();
        parts.clear();
        recipes.clear();
        tiers.clear();

        ConfigurationSection tierSec = config.getConfigurationSection("tiers");
        if (tierSec != null) {
            for (String rawId : tierSec.getKeys(false)) {
                String id = rawId.toLowerCase(java.util.Locale.ROOT);
                String base = "tiers." + rawId + ".";
                tiers.put(id, new TierDef(id,
                        tierSec.getString(rawId + ".name", rawId),
                        tierSec.getString(rawId + ".material", id).toLowerCase(java.util.Locale.ROOT),
                        tierSec.getDouble(rawId + ".attack-bonus", 0.0D),
                        tierSec.getDouble(rawId + ".armor-bonus", 0.0D),
                        tierSec.getDouble(rawId + ".toughness-bonus", 0.0D),
                        tierSec.getDouble(rawId + ".move-speed", 0.0D),
                        tierSec.getInt(rawId + ".extra-durability", 0), tierSec.getBoolean(rawId + ".special", false),
                        tierSec.getDouble(rawId + ".forge-rate", -1.0D)));
            }
        }
        if (tiers.isEmpty()) {
            tiers.put("iron", new TierDef("iron", "铁", "iron", 1.0D, 0.0D, 0.0D, -0.02D, 50, false));
        }

        hammerDefaultUses = Math.max(1, config.getInt("hammer.uses", 50));

        // 材质附加次数：在 quality 表给的次数**之上**再加
        hammerExtraUses.clear();
        ConfigurationSection extraSec = config.getConfigurationSection("hammer.extra-uses");
        if (extraSec != null) {
            for (String key : extraSec.getKeys(false)) {
                int v = Math.max(0, extraSec.getInt(key, 0));
                if (v > 0) {
                    hammerExtraUses.put(key.trim().toLowerCase(java.util.Locale.ROOT), Integer.valueOf(v));
                }
            }
        }
        if (hammerExtraUses.isEmpty()) {
            hammerExtraUses.put("iron", Integer.valueOf(10));
            hammerExtraUses.put("gold", Integer.valueOf(10));
            hammerExtraUses.put("diamond", Integer.valueOf(50));
            hammerExtraUses.put("alloy", Integer.valueOf(50));
            hammerExtraUses.put("netherite", Integer.valueOf(50));
        }

        ConfigurationSection tiers = config.getConfigurationSection("hammer.qualities");
        if (tiers != null) {
            for (String key : tiers.getKeys(false)) {
                int q = parseInt(key, 0);
                hammerTiers.put(q, new HammerTier(
                        tiers.getString(key + ".name", "§f锻铁锤"),
                        Math.max(1, tiers.getInt(key + ".uses", hammerDefaultUses)),
                        tiers.getDouble(key + ".bonus", 0.0D),
                        tiers.getString(key + ".material", defaultHammerMaterial(q))));
            }
        }
        if (hammerTiers.isEmpty()) {
            hammerTiers.put(1, new HammerTier("§f锻铁锤", hammerDefaultUses, 0.0D, "iron"));
        }

        hitIntervalMs = Math.max(100, config.getInt("forge.hit-interval-ms", 500));
        castHits = Math.max(1, config.getInt("forge.cast-hits", 3));
        castBaseRate = clamp(config.getDouble("forge.cast-base-rate", 0.75D));
        rateDropPerHit = Math.max(0.0D, config.getDouble("forge.rate-drop-per-hit", 0.05D));
        shatterChance = clamp(config.getDouble("forge.shatter-chance", 0.08D));

        repairHits = Math.max(1, config.getInt("repair.hits", 3));
        repairRestore = clamp(config.getDouble("repair.restore", 0.20D));
        repairSuccess = clamp(config.getDouble("repair.success", 0.80D));
        repairFailDamage = clamp(config.getDouble("repair.fail-damage", 0.10D));
        repairFailShatter = clamp(config.getDouble("repair.fail-shatter", 0.10D));
        xpSaveLevels = Math.max(0, config.getInt("repair.xp-save-levels", 5));

        infuseHits = Math.max(1, config.getInt("infuse.hits", 2));
        infuseSuccess = clamp(config.getDouble("infuse.success", 0.75D));
        infuseFailShatter = clamp(config.getDouble("infuse.fail-shatter", 0.10D));
        slots = Math.max(0, config.getInt("infuse.slots", 3));
        maxSlots = Math.max(slots, config.getInt("infuse.max-slots", 5));

        displayOffsetX = config.getDouble("display.x", 0.10D);
        displayOffsetY = config.getDouble("display.y", 0.0D);
        displayOffsetZ = config.getDouble("display.z", 0.0D);
        displayYaw = config.getDouble("display.yaw", 150.0D);
        displayPoseX = config.getDouble("display.pose-x", 90.0D);
        displayPoseY = config.getDouble("display.pose-y", 0.0D);
        displayPoseZ = config.getDouble("display.pose-z", 90.0D);
        displayCenterX = config.getDouble("display.center-x", -0.68D);
        displayCenterZ = config.getDouble("display.center-z", -0.49D);
        displayPitch = config.getDouble("display.pitch", 0.0D);
        anvilYawOffset = config.getDouble("display.anvil-yaw-offset", 180.0D);
        worldYaw = config.isSet("display.world-yaw") ? Double.valueOf(config.getDouble("display.world-yaw")) : null;
        worldX = config.getDouble("display.world-x", 0.0D);
        worldY = config.getDouble("display.world-y", 0.0D);
        worldZ = config.getDouble("display.world-z", 0.0D);
        forgedBonusDamage = config.getDouble("forge.forged-bonus-damage", 1.0D);
        forgedBonusArmor = config.getDouble("forge.forged-bonus-armor", 1.0D);
        infuseFlatBonus = config.getDouble("infuse.flat-bonus", 1.0D);

        slotOverrides.clear();
        ConfigurationSection slotSec = config.getConfigurationSection("display.slots");
        if (slotSec != null) {
            for (String slot : slotSec.getKeys(false)) {
                String base = "display.slots." + slot + ".";
                slotOverrides.put(slot.toLowerCase(java.util.Locale.ROOT), new DisplayParams(
                        numOrNull(config, base + "x"),
                        numOrNull(config, base + "y"),
                        numOrNull(config, base + "z"),
                        numOrNull(config, base + "yaw"),
                        numOrNull(config, base + "pitch"),
                        numOrNull(config, base + "pose-x"),
                        numOrNull(config, base + "pose-y"),
                        numOrNull(config, base + "pose-z"),
                        numOrNull(config, base + "center-x"),
                        numOrNull(config, base + "center-z")));
            }
        }

        ConfigurationSection gearSec = config.getConfigurationSection("gear");
        if (gearSec != null) {
            for (String slot : gearSec.getKeys(false)) {
                Map<String, Material> items = new LinkedHashMap<String, Material>();
                ConfigurationSection itemSec = gearSec.getConfigurationSection(slot + ".items");
                if (itemSec != null) {
                    for (String tierId : itemSec.getKeys(false)) {
                        Material item = material(itemSec.getString(tierId), null);
                        if (item != null) {
                            items.put(tierId.toLowerCase(java.util.Locale.ROOT), item);
                        }
                    }
                }
                if (items.isEmpty()) {
                    // 老配置兼容：单个 base-item 就当铁档
                    Material legacy = material(gearSec.getString(slot + ".base-item"), null);
                    if (legacy == null) {
                        continue;
                    }
                    items.put("iron", legacy);
                }
                gear.put(slot.toLowerCase(java.util.Locale.ROOT), new GearDef(
                        slot.toLowerCase(java.util.Locale.ROOT),
                        gearSec.getString(slot + ".name", slot),
                        gearSec.getDouble(slot + ".damage", 0.0D),
                        gearSec.getDouble(slot + ".armor", 0.0D),
                        gearSec.getDouble(slot + ".toughness", 0.0D),
                        gearSec.getInt(slot + ".durability", 0),
                        items));
            }
        }

        ConfigurationSection partSec = config.getConfigurationSection("parts");
        if (partSec != null) {
            for (String id : partSec.getKeys(false)) {
                Material item = material(partSec.getString(id + ".item"), Material.IRON_INGOT);
                parts.put(id.toLowerCase(java.util.Locale.ROOT), new PartDef(
                        id.toLowerCase(java.util.Locale.ROOT),
                        partSec.getString(id + ".name", id),
                        partSec.getString(id + ".color", "§7"),
                        item == null ? Material.IRON_INGOT : item,
                        partSec.getString(id + ".material", "iron")));
            }
        }

        ConfigurationSection recipeSec = config.getConfigurationSection("recipes");
        if (recipeSec != null) {
            for (String id : recipeSec.getKeys(false)) {
                String kind = recipeSec.getString(id + ".output.kind", "gear").toLowerCase(java.util.Locale.ROOT);
                Map<String, Integer> need = new LinkedHashMap<String, Integer>();
                for (String line : recipeSec.getStringList(id + ".need")) {
                    String[] split = line.split("=");
                    if (split.length != 2) {
                        continue;
                    }
                    int count = parseInt(split[1].trim(), 0);
                    if (count > 0) {
                        need.put(split[0].trim().toLowerCase(java.util.Locale.ROOT), count);
                    }
                }
                if (need.isEmpty()) {
                    continue;
                }
                recipes.add(new RecipeDef(id.toLowerCase(java.util.Locale.ROOT), kind,
                        recipeSec.getString(id + ".output.id", "").toLowerCase(java.util.Locale.ROOT),
                        recipeSec.getString(id + ".output.slot", "").toLowerCase(java.util.Locale.ROOT),
                        need, recipeSec.getInt(id + ".output.quality", 2),
                        recipeSec.getString(id + ".output.tier", "iron").toLowerCase(java.util.Locale.ROOT),
                        recipeSec.getDouble(id + ".rate", -1.0D),
                        recipeSec.getInt(id + ".hits", 0)));
            }
        }
        // ---- 万能「板 + 锭」：按档位自动生成，不用逐档写 ----
        // 每个形状只写"要几块板、几个锭、几根木棍"，然后对每个档位各生成一条。
        ConfigurationSection generic = config.getConfigurationSection("generic-recipes");
        if (generic != null) {
            for (String shape : generic.getKeys(false)) {
                int plates = generic.getInt(shape + ".plates", 0);
                int ingots = generic.getInt(shape + ".ingots", 0);
                int sticks = generic.getInt(shape + ".sticks", 0);
                if (plates <= 0 && ingots <= 0) {
                    continue;
                }
                for (TierDef tier : this.tiers.values()) {
                    if (tier.special) {
                        continue;
                    }
                    Map<String, Integer> need = new LinkedHashMap<String, Integer>();
                    if (plates > 0) {
                        need.put("part:" + tier.id + "_plate", Integer.valueOf(plates));
                    }
                    if (ingots > 0) {
                        need.put(ingotKey(tier), Integer.valueOf(ingots));
                    }
                    if (sticks > 0) {
                        need.put("mat:stick", Integer.valueOf(sticks));
                    }
                    recipes.add(new RecipeDef(tier.id + "_" + shape, "gear", "", shape, need, 2, tier.id, tier.forgeRate, 0));
                }
            }
        }
    }

    /** 这一档的"锭"在配方里怎么写（合金锭是零件，其它档就是材料）。 */
    private static String ingotKey(TierDef tier) {
        String id = tier.materialId == null || tier.materialId.isEmpty() ? tier.id : tier.materialId;
        return "alloy".equals(id) ? "part:alloy_ingot" : "mat:" + id;
    }

    /** 这套材料正好对上哪个配方（要求数量完全一致）。 */
    public RecipeDef match(Map<String, Integer> have) {
        for (RecipeDef recipe : recipes) {
            if (matchExact(recipe.need, have)) {
                return recipe;
            }
        }
        return null;
    }

    /** 这些材料是不是"某个配方的一部分"（用来给玩家提示）。 */
    public boolean partial(Map<String, Integer> have) {
        for (RecipeDef recipe : recipes) {
            if (matchPartial(recipe.need, have)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchExact(Map<String, Integer> need, Map<String, Integer> have) {
        if (need.size() != have.size()) {
            return false;
        }
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            Integer got = have.get(e.getKey());
            if (got == null || !got.equals(e.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchPartial(Map<String, Integer> need, Map<String, Integer> have) {
        for (Map.Entry<String, Integer> e : have.entrySet()) {
            Integer wanted = need.get(e.getKey());
            if (wanted == null || e.getValue() > wanted) {
                return false;
            }
        }
        return true;
    }

    public GearDef gear(String slot) {
        return slot == null ? null : gear.get(slot.toLowerCase(java.util.Locale.ROOT));
    }

    /** 材质档位（材料 id 和档位 id 同名）。 */
    public TierDef tier(String id) {
        return id == null ? null : tiers.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    /** 找不到就退回铁档（再不行退回第一个）。 */
    public TierDef tierOrIron(String id) {
        TierDef found = tier(id);
        if (found != null) {
            return found;
        }
        TierDef iron = tier("iron");
        return iron != null ? iron : tiers.values().iterator().next();
    }

    public PartDef part(String id) {
        return id == null ? null : parts.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    /** 锤子品质；没配就退成最低那档。 */
    public HammerTier hammerTier(int quality) {
        HammerTier tier = hammerTiers.get(quality);
        if (tier != null) {
            return tier;
        }
        HammerTier lowest = null;
        for (HammerTier candidate : hammerTiers.values()) {
            if (lowest == null || candidate.uses < lowest.uses) {
                lowest = candidate;
            }
        }
        return lowest == null ? new HammerTier("§f锻铁锤", hammerDefaultUses, 0.0D, "iron") : lowest;
    }

    /** 某个材质档给锤子的附加次数（铁 10 / 金 10 / 钻石 50 / 合金 50）。 */
    public int hammerExtraUses(String material) {
        if (material == null) {
            return 0;
        }
        Integer value = hammerExtraUses.get(material.trim().toLowerCase(java.util.Locale.ROOT));
        return value == null ? 0 : value.intValue();
    }

    /** 这把锤子实际能敲几下 = 品质次数 + 材质附加。 */
    public int hammerTotalUses(int quality) {
        HammerTier tier = hammerTier(quality);
        return tier.totalUses(hammerExtraUses(tier.material));
    }

    /** 没写 material 时的默认归属：钻石锤=钻石、合金锤=合金，其余算铁。 */
    private static String defaultHammerMaterial(int quality) {
        if (quality >= 5) {
            return "alloy";
        }
        if (quality >= 3) {
            return "diamond";
        }
        return "iron";
    }

    // ================================================================== 小工具

    private static Double numOrNull(FileConfiguration config, String path) {
        return config.isSet(path) ? Double.valueOf(config.getDouble(path)) : null;
    }

    private static double clamp(double v) {
        return Math.max(0.0D, Math.min(1.0D, v));
    }

    private static int parseInt(String value, int def) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static Material material(String name, Material def) {
        if (name == null || name.trim().isEmpty()) {
            return def;
        }
        try {
            return Material.valueOf(name.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (Throwable ignored) {
            return def;
        }
    }
}
