package com.skylegacy.chafery;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 灵材属性（traits）。
 *
 * <p>「灵材」= 带<b>属性</b>的材料。普通材料只给数值（伤害/护甲/耐久…），
 * 灵材额外挂一条<b>属性</b>：东西穿着/拿在手上时它会自动生效。属性有两种触发方式：</p>
 *
 * <ul>
 *   <li><b>potion（周期型）</b>：每隔 {@code interval-seconds} 秒补一次、每次给
 *       {@code duration-seconds} 秒的指定药水效果。例：岩浆膏 = 每 60 秒给 61 秒抗火（首尾搭上，等于常驻）。</li>
 *   <li><b>totem（图腾型）</b>：受到致命伤时自动保命一次（照原版不死图腾处理：
 *       血量拉回 1、附赠再生II/伤害吸收II/抗火），触发后才开始转 {@code cooldown-seconds} 冷却。
 *       冷却不叠加、也不会被"续杯"——只有真的触发过才会开始下一轮。</li>
 * </ul>
 *
 * <p>属性只认 Chafery 自己的成品（{@code kind=gear}）且**没损坏**；
 * 同一件东西上同一条属性只算一次，两件东西带同一条属性也不会叠成两条。</p>
 */
public final class Traits implements Listener {

    /** 周期型：每隔一会儿补一层药水效果。 */
    public static final String KIND_POTION = "potion";
    /** 图腾型：致命伤保命一次，触发后进冷却。 */
    public static final String KIND_TOTEM = "totem";
    /** 受击闪避传送；找不到安全点就免伤一次（有冷却）。 */
    public static final String KIND_TELEPORT = "teleport";
    /** 受到伤害按比例反弹给攻击者。 */
    public static final String KIND_REFLECT = "reflect";
    /** 摔落减伤。 */
    public static final String KIND_FALL_GUARD = "fall_guard";
    /** 火焰/岩浆减伤。 */
    public static final String KIND_FIRE_GUARD = "fire_guard";
    /** 受击时把攻击者推开（自己免击退）。 */
    public static final String KIND_KNOCKBACK = "knockback";
    /** 攻击时给目标发光标记。 */
    public static final String KIND_MARK = "mark";
    /** 攻击时给目标挂一个药水效果。 */
    public static final String KIND_BREATH = "breath";
    /** 雨天增伤。 */
    public static final String KIND_RAIN_BONUS = "rain_bonus";
    /** 【2026-12-05】定点回血（蜜脾）：每 interval-seconds 秒回 hearts 颗心，满血不回。 */
    public static final String KIND_HEAL = "heal";
    /** 【2026-12-05】命中目标时与其互换位置（末影珍珠）。 */
    public static final String KIND_SWAP = "swap";
    /** 【2026-12-05】彻底免疫摔落伤害（粘液球）。原二段跳（double_jump）已下线。 */
    public static final String KIND_FALL_IMMUNITY = "fall_immunity";
    /** 【2026-12-05】爆炸减伤（黑曜石套）。 */
    public static final String KIND_BLAST_GUARD = "blast_guard";
    /**
     * 【2026-12-05】赌博型（腐肉）：命中时掷一次骰子，
     * {@code good-chance} 概率给自己 {@code effect}，否则给自己 {@code effect2}，然后进 CD。
     */
    public static final String KIND_GAMBLE = "gamble";
    /**
     * 【2026-12-05】生命上限（蜜脾）：{@code value} = 加多少点生命上限。
     * <p>真正生效的是写在<b>装备</b>上的 {@code generic.max_health} 属性修饰符，
     * 由 HealthFix 收走记账（它每 5 秒扫背包，把物品上这条属性搬进自己的 bonus）。
     * 这里只负责 lore 说明，不做任何周期效果。</p>
     */
    public static final String KIND_MAX_HEALTH = "max_health";
    /**
     * 【2026-12-09】二段跳（粘液块）：空中再按一次空格往上顶一下。
     * <p>实现走原版「允许飞行 → 取消切换 → 给速度」那一套：
     * 玩家落地时由我们打开 {@code allowFlight}，真的按空格时收到
     * {@link org.bukkit.event.player.PlayerToggleFlightEvent}，取消它并把人往上推。
     * 只对生存/冒险模式生效，创造/旁观，以及"本来就会飞"（别的插件给的飞行）一律不碰。</p>
     */
    public static final String KIND_DOUBLE_JUMP = "double_jump";

    private static final Set<String> KINDS = new HashSet<String>(java.util.Arrays.asList(
            KIND_POTION, KIND_TOTEM, KIND_TELEPORT, KIND_REFLECT, KIND_FALL_GUARD,
            KIND_FIRE_GUARD, KIND_KNOCKBACK, KIND_MARK, KIND_BREATH, KIND_RAIN_BONUS,
            KIND_HEAL, KIND_SWAP, KIND_FALL_IMMUNITY, KIND_BLAST_GUARD, KIND_GAMBLE,
            KIND_MAX_HEALTH, KIND_DOUBLE_JUMP));

    // ---- 【2026-12-09】灵材按装备部位分类（硬限制：镀错部位铁砧直接拒）----
    /** 头盔 */
    public static final String SLOT_HEAD = "head";
    /** 胸甲 */
    public static final String SLOT_CHEST = "chest";
    /** 护腿 */
    public static final String SLOT_LEGS = "legs";
    /** 靴子 */
    public static final String SLOT_FEET = "feet";
    /** 剑 */
    public static final String SLOT_SWORD = "sword";
    /** 通用：护甲任意部位（不含剑） */
    public static final String SLOT_ANY = "any";

    private static final Set<String> SLOTS = new HashSet<String>(java.util.Arrays.asList(
            SLOT_HEAD, SLOT_CHEST, SLOT_LEGS, SLOT_FEET, SLOT_SWORD, SLOT_ANY));

    /** 铁砧部位 id（helmet/chestplate/…）→ 灵材分类。 */
    public static String slotOfGear(String gearSlot) {
        if (gearSlot == null) {
            return null;
        }
        switch (gearSlot.toLowerCase(Locale.ROOT)) {
            case "helmet":
                return SLOT_HEAD;
            case "chestplate":
                return SLOT_CHEST;
            case "leggings":
                return SLOT_LEGS;
            case "boots":
                return SLOT_FEET;
            case "sword":
                return SLOT_SWORD;
            default:
                return null;
        }
    }

    /** 分类的中文名。 */
    public static String slotName(String slot) {
        if (slot == null) {
            return "任意";
        }
        switch (slot.toLowerCase(Locale.ROOT)) {
            case SLOT_HEAD:
                return "头盔";
            case SLOT_CHEST:
                return "胸甲";
            case SLOT_LEGS:
                return "护腿";
            case SLOT_FEET:
                return "靴子";
            case SLOT_SWORD:
                return "剑";
            default:
                return "任意部位";
        }
    }

    /** 这条灵材能不能镀在某个部位的装备上。 */
    public static boolean slotFits(String traitSlot, String gearSlot) {
        if (traitSlot == null || SLOT_ANY.equals(traitSlot)) {
            return true;
        }
        String gear = slotOfGear(gearSlot);
        return gear != null && traitSlot.equals(gear);
    }

    /** 一条属性定义（config.yml 的 traits 段）。 */
    public static final class Def {
        public final String id;
        public final String name;
        public final String kind;
        /** potion / breath / mark 用；配置写错就是 null，加载时会被丢掉 */
        public final PotionEffectType effect;
        public final int intervalSeconds;
        public final int durationSeconds;
        public final int amplifier;
        public final int cooldownSeconds;
        /** 触发概率 0~1（不写就是 1 = 必触发） */
        public final double chance;
        /** 数值：减伤比例 / 反弹比例 / 增伤比例 / 击退力度 */
        public final double value;
        /** 传送距离 */
        public final double distance;
        /** 【2026-12-05】heal 用：一次回几颗心 */
        public final double hearts;
        public final String desc;
        /** 【2026-12-04】只在雨天生效（潮涌能量这种） */
        public final boolean rainOnly;
        /** 【2026-12-05】gamble 用：坏结果那个药水效果 */
        public final PotionEffectType effect2;
        /** 【2026-12-05】gamble 用：出好结果的概率（0~1） */
        public final double goodChance;
        /** 【2026-12-09】这条属性属于哪个部位：head / chest / legs / feet / sword / any */
        public final String slot;

        Def(String id, String name, String kind, PotionEffectType effect,
            int intervalSeconds, int durationSeconds, int amplifier, int cooldownSeconds,
            double chance, double value, double distance, double hearts, String desc, boolean rainOnly) {
            this(id, name, kind, effect, intervalSeconds, durationSeconds, amplifier, cooldownSeconds,
                    chance, value, distance, hearts, desc, rainOnly, null, 1.0D, SLOT_ANY);
        }

        Def(String id, String name, String kind, PotionEffectType effect,
            int intervalSeconds, int durationSeconds, int amplifier, int cooldownSeconds,
            double chance, double value, double distance, double hearts, String desc, boolean rainOnly,
            PotionEffectType effect2, double goodChance) {
            this(id, name, kind, effect, intervalSeconds, durationSeconds, amplifier, cooldownSeconds,
                    chance, value, distance, hearts, desc, rainOnly, effect2, goodChance, SLOT_ANY);
        }

        Def(String id, String name, String kind, PotionEffectType effect,
            int intervalSeconds, int durationSeconds, int amplifier, int cooldownSeconds,
            double chance, double value, double distance, double hearts, String desc, boolean rainOnly,
            PotionEffectType effect2, double goodChance, String slot) {
            this.id = id.toLowerCase(Locale.ROOT);
            this.name = name;
            this.kind = kind;
            this.effect = effect;
            this.intervalSeconds = intervalSeconds;
            this.durationSeconds = durationSeconds;
            this.amplifier = amplifier;
            this.cooldownSeconds = cooldownSeconds;
            this.chance = chance;
            this.value = value;
            this.distance = distance;
            this.hearts = hearts;
            this.desc = desc;
            this.rainOnly = rainOnly;
            this.effect2 = effect2;
            this.goodChance = goodChance;
            this.slot = slot == null || !SLOTS.contains(slot.toLowerCase(Locale.ROOT))
                    ? SLOT_ANY : slot.toLowerCase(Locale.ROOT);
        }

        public String display() {
            return "§d" + name;
        }

        public boolean isPotion() {
            return KIND_POTION.equals(kind) && effect != null;
        }

        public boolean isTotem() {
            return KIND_TOTEM.equals(kind);
        }

        /** lore 上用的一句话说明（配置里写了 desc 就用配置的）。 */
        public String brief() {
            if (desc != null && !desc.trim().isEmpty()) {
                return desc.trim();
            }
            switch (kind) {
                case KIND_TOTEM:
                    return "§8致命伤时保命一次 · 触发后冷却 §f" + minutes(cooldownSeconds);
                case KIND_POTION:
                    return (rainOnly ? "§8雨天每 §f" : "§8每 §f") + intervalSeconds
                            + "§8 秒给 §f" + durationSeconds
                            + "§8 秒 §7" + cn(effect) + roman(amplifier);
                case KIND_TELEPORT:
                    return "§8受伤 §f" + pct(chance) + "§8 闪到安全点；没处闪则免伤一次（§f"
                            + minutes(cooldownSeconds) + "§8 冷却）";
                case KIND_REFLECT:
                    return "§8受伤 §f" + pct(chance) + "§8 把 §f" + pct(value) + "§8 伤害反弹给攻击者";
                case KIND_FALL_GUARD:
                    return "§8摔落伤害 §f-" + pct(value);
                case KIND_FIRE_GUARD:
                    return "§8火焰/岩浆伤害 §f-" + pct(value);
                case KIND_KNOCKBACK:
                    return "§8挨打时把攻击者推开";
                case KIND_MARK:
                    return "§8攻击让目标发光 §f" + secondsText(durationSeconds);
                case KIND_BREATH:
                    return "§8攻击 §f" + pct(chance) + "§8 给目标挂 §7" + cn(effect) + roman(amplifier)
                            + " §8" + secondsText(durationSeconds);
                case KIND_RAIN_BONUS:
                    return "§8雨天伤害 §f+" + pct(value);
                case KIND_HEAL:
                    return "§8每 §f" + intervalSeconds + "§8 秒回 §f" + hearts
                            + "§8 颗心（满血不回）";
                case KIND_SWAP:
                    return "§8命中 §f" + pct(chance) + "§8 与目标互换位置（§f"
                            + minutes(cooldownSeconds) + "§8 冷却）";
                case KIND_FALL_IMMUNITY:
                    return "§8彻底免疫摔落伤害";
                case KIND_BLAST_GUARD:
                    return "§8爆炸伤害 §f-" + pct(value);
                case KIND_GAMBLE:
                    return "§8命中时 §f" + pct(goodChance) + "§8 得 §7" + cn(effect) + roman(amplifier)
                            + " §8" + secondsText(durationSeconds)
                            + "§8，否则 §7" + cn(effect2) + roman(amplifier)
                            + " §8" + secondsText(durationSeconds)
                            + "（§f" + minutes(cooldownSeconds) + "§8 一次）";
                case KIND_MAX_HEALTH:
                    return "§8生命上限 §f+" + (int) Math.round(value) + " §8（由血量系统结算）";
                case KIND_DOUBLE_JUMP:
                    return "§8空中再按一次 §f空格 §8二段跳（落地回充）";
                default:
                    return "§8（配置有误）";
            }
        }

        /** 给聊天栏看的完整参数。 */
        public String full() {
            return "§d" + name + " §8[" + kind + "] " + brief();
        }
    }

    private final ChaferyPlugin plugin;
    private final Map<String, Def> byId = new LinkedHashMap<String, Def>();
    private final Map<String, NamespacedKey> cooldownKeys = new LinkedHashMap<String, NamespacedKey>();

    public Traits(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== 加载

    public void load(FileConfiguration config) {
        byId.clear();
        // 【2026-12-05】先把"代码内置"的一套灌进去。
        // 服主说过可能会直接删掉 plugins/Chafery/config.yml，所以数值不能只活在配置文件里：
        // 配置里有的以配置为准（下面会覆盖），配置里没有的用这里的内置值。
        seedBuiltins();
        ConfigurationSection section = config.getConfigurationSection("traits");
        if (section == null) {
            plugin.getLogger().warning("[灵材] config.yml 里没有 traits 段，"
                    + "已使用内置默认值（" + byId.size() + " 条属性）");
            return;
        }
        for (String rawId : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(rawId);
            if (s == null) {
                continue;
            }
            String id = rawId.toLowerCase(Locale.ROOT);
            String kind = s.getString("kind", KIND_POTION).trim().toLowerCase(Locale.ROOT);
            // 【2026-12-09】二段跳重新上线（粘液块）。
            // 老配置里如果还写着 double_jump，现在就是真的二段跳了；
            // 想要"免疫摔落"的那一份请用 slime_jump（落地缓冲）。
            if (!KINDS.contains(kind)) {
                plugin.getLogger().warning("[灵材] " + id + " 的 kind 不认识：" + kind + "（已跳过）");
                continue;
            }
            PotionEffectType effect = null;
            PotionEffectType effect2 = null;
            if (KIND_POTION.equals(kind) || KIND_BREATH.equals(kind) || KIND_GAMBLE.equals(kind)) {
                String effectName = s.getString("effect", "");
                effect = potion(effectName);
                if (effect == null) {
                    plugin.getLogger().warning("[灵材] " + id + " 的 effect 写错了：" + effectName + "（已跳过）");
                    continue;
                }
                if (KIND_GAMBLE.equals(kind)) {
                    String badName = s.getString("effect2", "");
                    effect2 = potion(badName);
                    if (effect2 == null) {
                        plugin.getLogger().warning("[灵材] " + id + " 的 effect2 写错了：" + badName + "（已跳过）");
                        continue;
                    }
                }
            }
            int interval = Math.max(1, s.getInt("interval-seconds", 60));
            int duration = Math.max(1, s.getInt("duration-seconds", interval));
            int amplifier = Math.max(0, s.getInt("amplifier", 0));
            int cooldown = Math.max(0, s.getInt("cooldown-seconds", 300));
            double chance = Math.max(0.0D, Math.min(1.0D, s.getDouble("chance", 1.0D)));
            double value = s.getDouble("value", 0.0D);
            double distance = Math.max(1.0D, s.getDouble("distance", 8.0D));
            double hearts = Math.max(0.5D, s.getDouble("hearts", 5.0D));
            byId.put(id, new Def(id,
                    text(s.getString("name"), rawId),
                    kind,
                    effect,
                    interval,
                    duration,
                    amplifier,
                    cooldown,
                    chance,
                    value,
                    distance,
                    hearts,
                    s.getString("desc"),
                    s.getBoolean("rain-only", false),
                    effect2,
                    Math.max(0.0D, Math.min(1.0D, s.getDouble("good-chance", 0.5D))),
                    s.getString("slot", SLOT_ANY)));
        }
    }

    public Def byId(String id) {
        return id == null ? null : byId.get(id.toLowerCase(Locale.ROOT));
    }

    // ================================================================== 代码内置的一套（配置缺项时的兜底）

    private void seedBuiltins() {
        // 图腾 / 保命
        put(blt("undying", "不死", KIND_TOTEM).cd(300).slot(SLOT_CHEST));
        // 常驻型
        put(blt("fire_ward", "抗火", KIND_POTION).fx("FIRE_RESISTANCE").t(60, 61).slot(SLOT_LEGS));
        put(blt("water_breath", "水息", KIND_POTION).fx("WATER_BREATHING").t(60, 61).slot(SLOT_HEAD));
        put(blt("night_eye", "夜视", KIND_POTION).fx("NIGHT_VISION").t(60, 61).slot(SLOT_HEAD));
        // 周期型（【2026-12-05】regen / swift / aegis / star_light 生效时长 30 秒）
        put(blt("regen", "再生", KIND_POTION).fx("REGENERATION").t(180, 30).slot(SLOT_LEGS));
        put(blt("feather_fall", "缓降", KIND_POTION).fx("SLOW_FALLING").t(180, 60).slot(SLOT_FEET));
        put(blt("leaping", "轻身", KIND_POTION).fx("JUMP").t(180, 60).amp(1).slot(SLOT_FEET));
        put(blt("swift", "迅捷", KIND_POTION).fx("SPEED").t(180, 30).amp(1).slot(SLOT_FEET));
        put(blt("aegis", "护盾", KIND_POTION).fx("DAMAGE_RESISTANCE").t(180, 30).slot(SLOT_CHEST));
        put(blt("haste", "急迫", KIND_POTION).fx("HASTE").t(180, 60).amp(1).slot(SLOT_HEAD));
        put(blt("phasing", "隐匿", KIND_POTION).fx("INVISIBILITY").t(180, 10).slot(SLOT_ANY));
        put(blt("star_light", "星辉", KIND_POTION).fx("ABSORPTION").t(180, 30).amp(2).slot(SLOT_CHEST));
        put(blt("god_heal", "神愈", KIND_POTION).fx("REGENERATION").t(120, 10).amp(1).slot(SLOT_LEGS));
        put(blt("tide_breath", "潮息", KIND_POTION).fx("WATER_BREATHING").t(180, 60).slot(SLOT_HEAD));
        put(blt("void_step", "浮空", KIND_POTION).fx("SLOW_FALLING").t(180, 60).slot(SLOT_FEET));
        put(blt("tide_conduit", "潮涌能量", KIND_POTION).fx("CONDUIT_POWER").t(5, 6).rain().slot(SLOT_ANY));
        // 【2026-12-05】蜜脾：每 60 秒回 5 颗心，满血不回（抗性提升已拿掉）
        put(blt("honey_guard", "蜜护", KIND_HEAL).hearts(5.0D).t(60, 60).slot(SLOT_CHEST));
        // 受击 / 防御
        put(blt("ender_shift", "闪烁", KIND_SWAP).chance(0.25D).cd(10).slot(SLOT_SWORD));
        put(blt("chorus_step", "虚空闪现", KIND_TELEPORT).chance(0.30D).dist(6.0D).cd(10).slot(SLOT_FEET));
        put(blt("crystal_wall", "晶壁", KIND_REFLECT).chance(0.20D).value(0.30D).slot(SLOT_LEGS));
        put(blt("light_step", "轻盈", KIND_FALL_GUARD).value(0.50D).slot(SLOT_FEET));
        put(blt("frost_guard", "冰甲", KIND_FIRE_GUARD).value(0.30D).slot(SLOT_CHEST));
        put(blt("blast_charge", "爆冲", KIND_KNOCKBACK).value(0.9D).slot(SLOT_CHEST));
        // 攻击型
        put(blt("glow_mark", "标记", KIND_MARK).dur(5).slot(SLOT_SWORD));
        put(blt("dragon_breath", "龙威", KIND_BREATH).fx("WITHER").dur(5).chance(0.30D).slot(SLOT_SWORD));
        put(blt("tide_rain", "潮涌", KIND_RAIN_BONUS).value(0.10D).slot(SLOT_ANY));
        // 【2026-12-05】腐肉：命中 50% 再生 I 10s / 50% 饥饿 I 10s，60 秒一次
        put(blt("rotten", "腐化", KIND_GAMBLE)
                .fx("REGENERATION").gamble("HUNGER", 0.50D).dur(10).cd(60).slot(SLOT_SWORD));
        // 机动
        put(blt("slime_jump", "落地缓冲", KIND_FALL_IMMUNITY).slot(SLOT_FEET));
        // 【2026-12-09】粘液块：真正的二段跳（落地回充）
        put(blt("double_jump", "二段跳", KIND_DOUBLE_JUMP).slot(SLOT_LEGS));
    }

    private void put(Blt b) {
        byId.put(b.id, b.build());
    }

    private static Blt blt(String id, String name, String kind) {
        return new Blt(id, name, kind);
    }

    /** 内置属性的小建造器，省得写一长串构造参数。 */
    private static final class Blt {
        final String id;
        final String name;
        final String kind;
        String effect;
        int interval = 60;
        int duration = 60;
        int amp;
        int cd = 300;
        double chance = 1.0D;
        double value;
        double dist = 8.0D;
        double hearts = 5.0D;
        boolean rain;
        /** gamble 用 */
        String effect2;
        double goodChance = 0.5D;
        /** 【2026-12-09】部位分类 */
        String slot = SLOT_ANY;

        Blt(String id, String name, String kind) {
            this.id = id;
            this.name = name;
            this.kind = kind;
        }

        /** 【2026-12-09】这条属性属于哪个部位。 */
        Blt slot(String s) {
            this.slot = s;
            return this;
        }

        Blt fx(String e) {
            effect = e;
            return this;
        }

        Blt t(int interval, int duration) {
            this.interval = interval;
            this.duration = duration;
            return this;
        }

        Blt dur(int d) {
            this.duration = d;
            return this;
        }

        Blt amp(int a) {
            this.amp = a;
            return this;
        }

        Blt cd(int c) {
            this.cd = c;
            return this;
        }

        Blt chance(double c) {
            this.chance = c;
            return this;
        }

        Blt value(double v) {
            this.value = v;
            return this;
        }

        Blt dist(double d) {
            this.dist = d;
            return this;
        }

        Blt hearts(double h) {
            this.hearts = h;
            return this;
        }

        Blt rain() {
            this.rain = true;
            return this;
        }

        /** 【2026-12-05】gamble：坏结果效果 + 好结果概率 */
        Blt gamble(String badEffect, double goodChance) {
            this.effect2 = badEffect;
            this.goodChance = goodChance;
            return this;
        }

        Def build() {
            return new Def(id, name, kind, effect == null ? null : potion(effect),
                    interval, duration, amp, cd, chance, value, dist, hearts, null, rain,
                    effect2 == null ? null : potion(effect2), goodChance, slot);
        }
    }

    public Collection<Def> all() {
        return new ArrayList<Def>(byId.values());
    }

    public int size() {
        return byId.size();
    }

    // ================================================================== 查询：一件东西上有哪些属性

    /** 一件装备上的全部属性（只认 Chafery 成品、且没损坏）。 */
    public List<Def> of(ItemStack item) {
        List<Def> out = new ArrayList<Def>();
        if (item == null || item.getType() == Material.AIR) {
            return out;
        }
        if (!Items.is(plugin, item, Items.KIND_GEAR)) {
            return out;
        }
        if (Items.intOf(plugin, item, plugin.keys().broken, 0) > 0) {
            return out;
        }
        Set<String> seen = new HashSet<String>();
        for (String matId : Items.applied(plugin, item)) {
            Materials.Def mat = plugin.materials().byId(matId);
            if (mat == null) {
                continue;
            }
            for (String traitId : mat.traits) {
                Def def = byId(traitId);
                if (def != null && seen.add(def.id)) {
                    out.add(def);
                }
            }
        }
        return out;
    }

    /**
     * 玩家身上（头/胸/腿/靴/主手/副手）全部生效的属性。
     * <p>【2026-12-05 服主要求】同一条属性<b>不叠加</b>：头盔有尖刺、护甲也有尖刺，
     * 只按<b>最强的那一件</b>算（以前是"先穿上的那件"说了算）。
     * 比较顺序：概率 → 时长 → 数值 → 回血颗数。</p>
     */
    public List<Def> active(Player player) {
        Map<String, Def> best = new LinkedHashMap<String, Def>();
        for (ItemStack item : equipped(player)) {
            for (Def def : of(item)) {
                Def seen = best.get(def.id);
                if (seen == null || strongerThan(def, seen)) {
                    best.put(def.id, def);
                }
            }
        }
        return new ArrayList<Def>(best.values());
    }

    /** a 是否比 b 强（同一条属性的多份里挑最强的那份）。 */
    private static boolean strongerThan(Def a, Def b) {
        if (a.chance != b.chance) {
            return a.chance > b.chance;
        }
        if (a.durationSeconds != b.durationSeconds) {
            return a.durationSeconds > b.durationSeconds;
        }
        if (a.value != b.value) {
            return a.value > b.value;
        }
        return a.hearts > b.hearts;
    }

    private static List<ItemStack> equipped(Player player) {
        List<ItemStack> items = new ArrayList<ItemStack>();
        PlayerInventory inv = player.getInventory();
        items.add(inv.getHelmet());
        items.add(inv.getChestplate());
        items.add(inv.getLeggings());
        items.add(inv.getBoots());
        items.add(inv.getItemInMainHand());
        items.add(inv.getItemInOffHand());
        return items;
    }

    // ================================================================== 周期型：每秒补药水 / 回血

    /**
     * 由主循环调（1 秒一次）。只处理「按秒生效」的属性：
     * 周期补药水 + 蜜脾回血。受击/攻击类全都走事件，不在这里扫。
     */
    public void tick() {
        if (byId.isEmpty()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            // 【2026-12-09】二段跳要先跑：它管的是"能不能飞"的权限，和补药互不影响
            if (hasDoubleJump(player)) {
                tickDoubleJump(player);
            } else if (doubleJumpGranted.contains(player.getUniqueId())) {
                tickDoubleJump(player);   // 装备被摘了 / 打坏了 → 把飞行权限收回去
            }
            // 身上一件会"按秒生效"的装备都没有，就整人跳过（省得每秒遍历背包）
            if (!hasPulseTrait(player)) {
                continue;
            }
            for (Def def : active(player)) {
                if (def.isPotion()) {
                    // 【2026-12-04】rain-only 的灵材（潮涌能量）只在雨天生效
                    if (def.rainOnly && (player.getWorld() == null
                            || !player.getWorld().hasStorm())) {
                        continue;
                    }
                    // 【2026-12-05 修】常驻型和爆发型必须分开处理，见 applyPotionIfReady
                    applyPotionIfReady(player, def);
                } else if (KIND_HEAL.equals(def.kind)) {
                    // 【2026-12-05】蜜脾：每 interval-seconds 秒回 hearts 颗心，满血不回
                    heal(player, def);
                }
            }
        }
    }

    /**
     * 【2026-12-05 修】药水型属性的"补药"节奏。
     *
     * <p>以前只有一个 {@code refreshAt = (时长-间隔)*20} 的阈值：
     * 对常驻型（60 秒补 61 秒，间隔 &lt; 时长）没问题，
     * 但对爆发型（180 秒间隔、30 秒时长）算出来是 0 →
     * <b>药水一消失就立刻补上，CD 形同虚设，等于常驻</b>。
     * 神愈（附魔金苹果）这种"应该 180 秒才给一次"的属性全是常驻，是真 bug。</p>
     *
     * <p>现在按两类分开：</p>
     * <ul>
     *   <li><b>常驻型</b>（时长 &ge; 间隔）：还按剩余时间补，首尾搭上；</li>
     *   <li><b>爆发型</b>（时长 &lt; 间隔）：记"上次发放时间"，
     *       必须等满 {@code interval-seconds} 才发下一次，期间不补。</li>
     * </ul>
     */
    private void applyPotionIfReady(Player player, Def def) {
        if (isPermanentPotion(def)) {
            applyPotion(player, def);
            return;
        }
        Map<String, Long> mine = potionAt.get(player.getUniqueId());
        Long last = mine == null ? null : mine.get(def.id);
        long now = System.currentTimeMillis() / 1000L;
        PotionEffect current = def.effect == null ? null : player.getPotionEffect(def.effect);
        long since = last == null ? -1L : now - last.longValue();
        if (!shouldApplyPotion(def, current != null, since)) {
            return;   // CD 没到、或者还在生效
        }
        applyPotion(player, def);
        if (mine == null) {
            mine = new HashMap<String, Long>();
            potionAt.put(player.getUniqueId(), mine);
        }
        mine.put(def.id, Long.valueOf(now));
    }

    /**
     * 【2026-12-05】爆发型药水属性"这一秒该不该发"的纯判定（抽出来方便自测）。
     *
     * @param def          属性
     * @param hasEffect    玩家身上现在是否已经有这个效果
     * @param sinceSeconds 距离上次发放过了多少秒（-1 = 从来没发过）
     */
    public static boolean shouldApplyPotion(Def def, boolean hasEffect, long sinceSeconds) {
        if (def == null || def.effect == null) {
            return false;
        }
        if (isPermanentPotion(def)) {
            return true;   // 常驻型：交给剩余时间阈值去判断
        }
        if (hasEffect) {
            return false;  // 爆发型：还在生效就不补
        }
        if (sinceSeconds < 0L) {
            return true;   // 第一次，直接给
        }
        return sinceSeconds >= def.intervalSeconds;
    }

    /** 爆发型药水属性：玩家 → 属性 id → 上次发放的 epoch 秒。 */
    private final Map<java.util.UUID, Map<String, Long>> potionAt =
            new HashMap<java.util.UUID, Map<String, Long>>();

    /**
     * 【2026-12-05】这条药水属性是"常驻型"还是"爆发型"。
     * 时长 &ge; 间隔 = 常驻（首尾搭上）；时长 &lt; 间隔 = 爆发（要等 CD）。
     */
    public static boolean isPermanentPotion(Def def) {
        return def != null && def.durationSeconds >= def.intervalSeconds;
    }

    @EventHandler
    public void onQuitCleanup(org.bukkit.event.player.PlayerQuitEvent event) {
        java.util.UUID id = event.getPlayer().getUniqueId();
        potionAt.remove(id);
        healAt.remove(id);
        // 【2026-12-09】下线前必须把"二段跳临时给的飞行权限"收回去，
        // 否则 mayfly 会跟着玩家数据存盘 —— 下次上线就能真飞了。
        releaseDoubleJump(event.getPlayer());
        doubleJumpUsed.remove(id);
        doubleJumpGranted.remove(id);
    }

    /**
     * 【2026-12-09】上线时校正飞行权限：
     * 穿着二段跳装备 → 认领那份 allowFlight（可能是上次残留）；
     * 没穿却还挂着 → 收回（防止"脱了装备还能飞"）。
     */
    @EventHandler
    public void onJoinFixFlight(org.bukkit.event.player.PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!canGrantFlight(player)) {
            return;
        }
        if (hasDoubleJump(player)) {
            doubleJumpGranted.add(player.getUniqueId());
            return;
        }
        if (player.getAllowFlight() && !player.isFlying()) {
            player.setAllowFlight(false);
        }
    }

    // ================================================================== 二段跳（粘液块）

    /** 二段跳的上升速度（原版平地跳是 0.42）。 */
    private static final double DOUBLE_JUMP_POWER = 0.62D;

    /** 这一跳用掉了没有（落地清零）。 */
    private final Set<java.util.UUID> doubleJumpUsed = new HashSet<java.util.UUID>();
    /** allowFlight 是<b>我们</b>开的（用来抓"空中按空格"），不是别人的飞行权限。 */
    private final Set<java.util.UUID> doubleJumpGranted = new HashSet<java.util.UUID>();

    /** 这件装备上有没有二段跳（给自测用）。 */
    public boolean hasDoubleJump(Player player) {
        for (Def def : active(player)) {
            if (KIND_DOUBLE_JUMP.equals(def.kind)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 每秒跑一次：落地 → 回充；穿着二段跳装备的生存玩家 → 把 {@code allowFlight} 打开。
     *
     * <p>只有"本来就不能飞"的玩家才会被我们打开飞行权限；创造/旁观、
     * 以及在飞行区（别的插件已经给了飞行）的人一律不碰。</p>
     */
    private void tickDoubleJump(Player player) {
        java.util.UUID id = player.getUniqueId();
        boolean has = hasDoubleJump(player);
        if (!has) {
            if (doubleJumpGranted.remove(id) && !player.isFlying()) {
                player.setAllowFlight(false);
            }
            doubleJumpUsed.remove(id);
            return;
        }
        if (player.isOnGround()) {
            doubleJumpUsed.remove(id);   // 落地回充
        }
        // 这一跳已经用过了：等落地再给权限，防止"一直悬空一直跳"
        if (doubleJumpUsed.contains(id)) {
            return;
        }
        // 不要求"站在地上"才给权限：服务端的 isOnGround 有时候会抖，
        // 一旦抖动玩家就会觉得"二段跳失灵了"。这里只要不是本来就会飞，就先开着。
        if (!player.getAllowFlight() && !player.isFlying() && canGrantFlight(player)) {
            player.setAllowFlight(true);
            doubleJumpGranted.add(id);
        }
    }

    /** 能不能由我们临时打开飞行权限（只给生存/冒险）。 */
    private static boolean canGrantFlight(Player player) {
        org.bukkit.GameMode mode = player.getGameMode();
        return mode == org.bukkit.GameMode.SURVIVAL || mode == org.bukkit.GameMode.ADVENTURE;
    }

    /**
     * 空中按空格：原版会把它当成"切换飞行"。我们只拦<b>自己开的那份</b>权限，
     * 拦下来以后给人往上一顶，然后立刻把权限还回去。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onToggleFlight(org.bukkit.event.player.PlayerToggleFlightEvent event) {
        Player player = event.getPlayer();
        java.util.UUID id = player.getUniqueId();
        if (!doubleJumpGranted.contains(id)) {
            return;   // 不是我们开的（创造模式 / 飞行区），放行
        }
        event.setCancelled(true);
        player.setAllowFlight(false);
        doubleJumpGranted.remove(id);
        if (player.isOnGround() || doubleJumpUsed.contains(id)) {
            return;   // 站在地上按的 / 这一跳已经用过了
        }
        doubleJumpUsed.add(id);
        org.bukkit.util.Vector velocity = player.getVelocity();
        player.setVelocity(velocity.setY(DOUBLE_JUMP_POWER));
        player.getWorld().playSound(player.getLocation(),
                org.bukkit.Sound.ENTITY_SLIME_JUMP, 1.0F, 1.25F);
        player.getWorld().spawnParticle(org.bukkit.Particle.CLOUD,
                player.getLocation(), 8, 0.25D, 0.05D, 0.25D, 0.02D);
    }

    /** 下线 / 卸下装备时把飞行权限还回去（防止"脱了装备还能飞"）。 */
    public void releaseDoubleJump(Player player) {
        java.util.UUID id = player.getUniqueId();
        if (doubleJumpGranted.remove(id) && !player.isFlying()) {
            player.setAllowFlight(false);
        }
        doubleJumpUsed.remove(id);
    }

    /** 这个爆发型属性离下次能发还有几秒（0 = 现在就能发）。 */
    public int potionCooldownLeft(Player player, Def def) {
        if (isPermanentPotion(def)) {
            return 0;
        }
        Map<String, Long> mine = potionAt.get(player.getUniqueId());
        Long last = mine == null ? null : mine.get(def.id);
        if (last == null) {
            return 0;
        }
        long passed = System.currentTimeMillis() / 1000L - last.longValue();
        return (int) Math.max(0L, def.intervalSeconds - passed);
    }

    /** 这件装备上有没有"按秒生效"的属性（potion / heal）。 */
    private boolean hasPulseTrait(Player player) {
        for (ItemStack item : equipped(player)) {
            for (Def def : of(item)) {
                if (def.isPotion() || KIND_HEAL.equals(def.kind)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 上一次回血的秒数（玩家 → epoch 秒），满血清掉。 */
    private final Map<java.util.UUID, Long> healAt = new HashMap<java.util.UUID, Long>();

    /**
     * 定点回血：每 {@code interval-seconds} 秒回 {@code hearts} 颗心，满血不回。
     * <p>主循环本身就是 1 秒一次（{@code startTickTask} 的 20L），
     * 这里只做时间戳比对，<b>不按 tick 计数</b>。</p>
     */
    private void heal(Player player, Def def) {
        double max = player.getMaxHealth();
        double now = player.getHealth();
        if (now >= max - 0.0001D) {
            healAt.remove(player.getUniqueId());
            return;
        }
        long epoch = System.currentTimeMillis() / 1000L;
        Long last = healAt.get(player.getUniqueId());
        if (last != null && epoch - last.longValue() < Math.max(1, def.intervalSeconds)) {
            return;
        }
        double after = Math.min(max, now + def.hearts * 2.0D);
        if (after > now) {
            player.setHealth(after);
            player.getWorld().spawnParticle(org.bukkit.Particle.HEART,
                    player.getLocation().add(0.0D, 1.2D, 0.0D), 1, 0.2D, 0.2D, 0.2D, 0.0D);
        }
        healAt.put(player.getUniqueId(), Long.valueOf(epoch));
    }

    private void applyPotion(Player player, Def def) {
        if (def.effect == null) {
            return;
        }
        int ticks = def.durationSeconds * 20;
        // 剩余时间掉到"间隔之外"才补：duration 61 / interval 60 → 剩 20 tick 时补，首尾搭上
        int refreshAt = Math.max(0, (def.durationSeconds - def.intervalSeconds) * 20);
        PotionEffect current = player.getPotionEffect(def.effect);
        if (current != null && current.getAmplifier() >= def.amplifier && current.getDuration() > refreshAt) {
            return;
        }
        // 不加 force：玩家自己喝的更长的药水不会被我们顶掉
        player.addPotionEffect(new PotionEffect(def.effect, ticks, def.amplifier, false, false, true));
    }

    // ================================================================== 图腾型：致命伤保命

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLethalDamage(EntityDamageEvent event) {
        if (byId.isEmpty() || !(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (player.getHealth() <= 0.0D) {
            return;
        }
        // 掉虚空是图腾也救不回来的，按原版规矩不触发
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            return;
        }
        if (player.getHealth() - event.getFinalDamage() > 0.0D) {
            return;
        }
        for (Def def : active(player)) {
            if (!def.isTotem() || !ready(player, def)) {
                continue;
            }
            trigger(player, def, event);
            return;
        }
    }

    private void trigger(Player player, Def def, EntityDamageEvent event) {
        event.setCancelled(true);
        player.setHealth(1.0D);
        // 原版不死图腾那一套：再生II 45s / 伤害吸收II 5s / 抗火 40s
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1, false, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1, false, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0, false, true, true));

        long until = System.currentTimeMillis() + def.cooldownSeconds * 1000L;
        player.getPersistentDataContainer().set(cooldownKey(def), PersistentDataType.LONG,
                Long.valueOf(until));

        player.getWorld().playSound(player.getLocation(), org.bukkit.Sound.ITEM_TOTEM_USE, 1.0F, 1.0F);
        try {
            player.getWorld().spawnParticle(org.bukkit.Particle.TOTEM,
                    player.getLocation().add(0.0D, 1.0D, 0.0D), 60, 0.5D, 0.8D, 0.5D, 0.35D);
        } catch (Throwable ignored) {
        }
        player.sendMessage("§d[灵材] §f" + def.name + " §7发动：这一下扛住了。§8（冷却 "
                + minutes(def.cooldownSeconds) + "）");
    }

    /** 这条属性现在是不是可以触发（没在冷却里）。 */
    public boolean ready(Player player, Def def) {
        Long until = player.getPersistentDataContainer().get(cooldownKey(def), PersistentDataType.LONG);
        return until == null || until.longValue() <= System.currentTimeMillis();
    }

    /** 还要等几秒才能再触发（0 = 现在就能）。 */
    public int cooldownLeft(Player player, Def def) {
        Long until = player.getPersistentDataContainer().get(cooldownKey(def), PersistentDataType.LONG);
        if (until == null) {
            return 0;
        }
        long left = until.longValue() - System.currentTimeMillis();
        return left <= 0L ? 0 : (int) Math.ceil(left / 1000.0D);
    }

    private NamespacedKey cooldownKey(Def def) {
        NamespacedKey key = cooldownKeys.get(def.id);
        if (key == null) {
            key = new NamespacedKey(plugin, "trait_" + def.id + "_ready");
            cooldownKeys.put(def.id, key);
        }
        return key;
    }

    // ================================================================== 小工具

    // ================================================================== 受击类：减伤 / 反弹 / 传送 / 击退

    private final java.util.Random random = new java.util.Random();

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent event) {
        if (byId.isEmpty() || !(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        for (Def def : active(player)) {
            switch (def.kind) {
                // 【2026-12-05】粘液球：彻底免疫摔落伤害
                case KIND_FALL_IMMUNITY:
                    if (event.getCause() == EntityDamageEvent.DamageCause.FALL) {
                        event.setCancelled(true);
                    }
                    break;
                case KIND_FALL_GUARD:
                    if (event.getCause() == EntityDamageEvent.DamageCause.FALL) {
                        event.setDamage(event.getDamage() * (1.0D - def.value));
                    }
                    break;
                // 【2026-12-05】黑曜石套：爆炸伤害 -80%
                case KIND_BLAST_GUARD:
                    if (isExplosion(event.getCause())) {
                        event.setDamage(event.getDamage() * (1.0D - def.value));
                    }
                    break;
                case KIND_FIRE_GUARD:
                    if (isFire(event.getCause())) {
                        event.setDamage(event.getDamage() * (1.0D - def.value));
                    }
                    break;
                case KIND_REFLECT:
                    if (event instanceof org.bukkit.event.entity.EntityDamageByEntityEvent
                            && random.nextDouble() < def.chance) {
                        org.bukkit.entity.Entity damager =
                                ((org.bukkit.event.entity.EntityDamageByEntityEvent) event).getDamager();
                        if (damager instanceof org.bukkit.entity.LivingEntity && !(damager instanceof Player)) {
                            ((org.bukkit.entity.LivingEntity) damager)
                                    .damage(event.getFinalDamage() * def.value, player);
                        }
                    }
                    break;
                case KIND_KNOCKBACK:
                    if (event instanceof org.bukkit.event.entity.EntityDamageByEntityEvent) {
                        pushAway(((org.bukkit.event.entity.EntityDamageByEntityEvent) event).getDamager(),
                                player, def.value);
                    }
                    break;
                case KIND_TELEPORT:
                    if (random.nextDouble() >= def.chance) {
                        break;
                    }
                    org.bukkit.Location safe = safeSpot(player, def.distance);
                    if (safe != null) {
                        event.setCancelled(true);
                        player.teleport(safe);
                        player.getWorld().playSound(player.getLocation(),
                                org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.2F);
                        player.sendMessage("§d[灵材] §f" + def.name + " §7发动：闪开了。");
                    } else if (ready(player, def)) {
                        event.setCancelled(true);
                        startCooldown(player, def);
                        player.sendMessage("§d[灵材] §f" + def.name + " §7：没地方闪，硬吃下这一下。");
                    }
                    break;
                default:
                    break;
            }
        }
    }

    // ================================================================== 攻击类：标记 / 附毒 / 雨天增伤

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (byId.isEmpty() || !(event.getDamager() instanceof Player)) {
            return;
        }
        if (!(event.getEntity() instanceof org.bukkit.entity.LivingEntity)) {
            return;
        }
        Player player = (Player) event.getDamager();
        org.bukkit.entity.LivingEntity target = (org.bukkit.entity.LivingEntity) event.getEntity();
        for (Def def : active(player)) {
            switch (def.kind) {
                // 【2026-12-05】末影珍珠：命中目标时按概率与目标互换位置
                case KIND_SWAP:
                    if (!ready(player, def) || random.nextDouble() >= def.chance) {
                        break;
                    }
                    startCooldown(player, def);
                    swapPlaces(player, target, def);
                    break;
                case KIND_MARK:
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING,
                            Math.max(20, def.durationSeconds * 20), 0, false, false, true));
                    break;
                case KIND_BREATH:
                    if (def.effect != null && random.nextDouble() < def.chance) {
                        target.addPotionEffect(new PotionEffect(def.effect,
                                Math.max(20, def.durationSeconds * 20), def.amplifier, false, true, true));
                    }
                    break;
                case KIND_RAIN_BONUS:
                    if (player.getWorld().hasStorm() && player.getWorld().getHighestBlockYAt(player.getLocation())
                            <= player.getLocation().getBlockY()) {
                        event.setDamage(event.getDamage() * (1.0D + def.value));
                    }
                    break;
                // 【2026-12-05】腐肉：命中时掷骰子，好结果 / 坏结果各一半，然后进 CD
                case KIND_GAMBLE:
                    if (!ready(player, def)) {
                        break;
                    }
                    startCooldown(player, def);
                    boolean good = random.nextDouble() < def.goodChance;
                    PotionEffectType pick = good ? def.effect : def.effect2;
                    if (pick == null) {
                        break;
                    }
                    player.addPotionEffect(new PotionEffect(pick,
                            Math.max(20, def.durationSeconds * 20), def.amplifier,
                            false, true, true));
                    player.sendMessage("§d[灵材] §f" + def.name + " §7："
                            + (good ? "§a走运了" : "§c倒霉") + " §7· §f"
                            + cn(pick) + roman(def.amplifier) + " §7" + def.durationSeconds + " 秒");
                    break;
                default:
                    break;
            }
        }
    }

    // ================================================================== 位置互换（末影珍珠）

    /**
     * 【2026-12-05】把玩家和目标的位置对调。
     * <p>跨世界 / 目标已死 / 目标在别的世界时不换。落点保留各自的朝向。</p>
     */
    private void swapPlaces(Player player, org.bukkit.entity.LivingEntity target, Def def) {
        if (target == null || !target.isValid() || target.isDead()) {
            return;
        }
        org.bukkit.Location mine = player.getLocation();
        org.bukkit.Location theirs = target.getLocation();
        if (mine.getWorld() == null || theirs.getWorld() == null
                || !mine.getWorld().equals(theirs.getWorld())) {
            return;
        }
        org.bukkit.Location toTheirs = theirs.clone();
        toTheirs.setYaw(mine.getYaw());
        toTheirs.setPitch(mine.getPitch());
        org.bukkit.Location toMine = mine.clone();
        toMine.setYaw(theirs.getYaw());
        toMine.setPitch(theirs.getPitch());
        player.teleport(toTheirs);
        target.teleport(toMine);
        player.getWorld().playSound(mine, org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.4F);
        player.getWorld().playSound(theirs, org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 0.8F);
        player.sendMessage("§d[灵材] §f" + def.name + " §7发动：和它换了位置。");
    }

    // ================================================================== 小工具

    private static boolean isFire(EntityDamageEvent.DamageCause cause) {
        return cause == EntityDamageEvent.DamageCause.FIRE
                || cause == EntityDamageEvent.DamageCause.FIRE_TICK
                || cause == EntityDamageEvent.DamageCause.LAVA
                || cause == EntityDamageEvent.DamageCause.HOT_FLOOR;
    }

    /** 【2026-12-05】爆炸类伤害（黑曜石套用）。 */
    private static boolean isExplosion(EntityDamageEvent.DamageCause cause) {
        return cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || cause.name().startsWith("ENTITY_EXPLOSION")
                || cause.name().startsWith("BLOCK_EXPLOSION");
    }

    /** 找一个能站的附近点（找不到返回 null）。 */
    private org.bukkit.Location safeSpot(Player player, double distance) {
        org.bukkit.World world = player.getWorld();
        for (int i = 0; i < 24; i++) {
            double angle = random.nextDouble() * Math.PI * 2.0D;
            double radius = 1.0D + random.nextDouble() * distance;
            int x = (int) Math.round(player.getLocation().getX() + Math.cos(angle) * radius);
            int z = (int) Math.round(player.getLocation().getZ() + Math.sin(angle) * radius);
            int y = player.getLocation().getBlockY();
            for (int dy = 1; dy >= -3; dy--) {
                org.bukkit.block.Block feet = world.getBlockAt(x, y + dy, z);
                org.bukkit.block.Block head = world.getBlockAt(x, y + dy + 1, z);
                org.bukkit.block.Block floor = world.getBlockAt(x, y + dy - 1, z);
                if (feet.isPassable() && head.isPassable() && !floor.isPassable() && !floor.isLiquid()) {
                    return new org.bukkit.Location(world, x + 0.5D, y + dy, z + 0.5D,
                            player.getLocation().getYaw(), player.getLocation().getPitch());
                }
            }
        }
        return null;
    }

    /** 把攻击者推开（自己这边天然免击退，因为击退由这次伤害触发，我们只推对方）。 */
    private static void pushAway(org.bukkit.entity.Entity damager, Player player, double power) {
        if (damager == null || !(damager instanceof org.bukkit.entity.LivingEntity)) {
            return;
        }
        org.bukkit.util.Vector away = damager.getLocation().toVector()
                .subtract(player.getLocation().toVector());
        if (away.lengthSquared() < 0.0001D) {
            away = new org.bukkit.util.Vector(0, 1, 0);
        }
        away = away.normalize().multiply(power > 0 ? power : 0.8D).setY(0.35D);
        damager.setVelocity(away);
    }

    private void startCooldown(Player player, Def def) {
        long until = System.currentTimeMillis() + def.cooldownSeconds * 1000L;
        player.getPersistentDataContainer().set(cooldownKey(def), PersistentDataType.LONG, Long.valueOf(until));
    }

    private static PotionEffectType potion(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        String key = name.trim().toUpperCase(Locale.ROOT);
        try {
            PotionEffectType direct = PotionEffectType.getByName(key);
            if (direct != null) {
                return direct;
            }
        } catch (Throwable ignored) {
        }
        // 1.20.1 的 Bukkit 常量名和 1.20.5+ 改过一轮，这边两套写法都认
        switch (key) {
            case "HASTE":
                key = "FAST_DIGGING";
                break;
            case "JUMP_BOOST":
                key = "JUMP";
                break;
            case "RESISTANCE":
                key = "DAMAGE_RESISTANCE";
                break;
            case "SLOWNESS":
                key = "SLOW";
                break;
            case "MINING_FATIGUE":
                key = "SLOW_DIGGING";
                break;
            case "INSTANT_HEALTH":
                key = "HEAL";
                break;
            case "INSTANT_DAMAGE":
                key = "HARM";
                break;
            default:
                return null;
        }
        try {
            return PotionEffectType.getByName(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 药水效果中文名。 */
    public static String cn(PotionEffectType type) {
        if (type == null) {
            return "?";
        }
        switch (type.getName().toUpperCase(Locale.ROOT)) {
            case "FIRE_RESISTANCE": return "抗火";
            case "WATER_BREATHING": return "水下呼吸";
            case "REGENERATION": return "生命恢复";
            case "SLOW_FALLING": return "缓降";
            case "JUMP": return "跳跃提升";
            case "SPEED": return "迅捷";
            case "NIGHT_VISION": return "夜视";
            case "INVISIBILITY": return "隐身";
            case "DAMAGE_RESISTANCE": return "抗性提升";
            case "ABSORPTION": return "伤害吸收";
            case "HASTE": return "急迫";
            case "FAST_DIGGING": return "急迫";
            case "STRENGTH": return "力量";
            case "HEALTH_BOOST": return "生命提升";
            case "DOLPHINS_GRACE": return "海豚的恩惠";
            case "CONDUIT_POWER": return "潮涌能量";
            case "LUCK": return "幸运";
            case "HUNGER": return "饥饿";
            case "WITHER": return "凋零";
            case "POISON": return "中毒";
            case "SATURATION": return "饱和";
            default: return type.getName().toLowerCase(Locale.ROOT);
        }
    }

    /** 1 / II / III …（amplifier 0 = I 不显示）。 */
    private static String roman(int amplifier) {
        if (amplifier <= 0) {
            return "";
        }
        String[] numerals = {"", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return " " + (amplifier < numerals.length ? numerals[amplifier] : String.valueOf(amplifier + 1));
    }

    private static String pct(double ratio) {
        return String.format("%.0f%%", ratio * 100.0D);
    }

    private static String secondsText(int seconds) {
        return seconds % 60 == 0 ? (seconds / 60) + " 分钟" : seconds + " 秒";
    }

    private static String minutes(int seconds) {
        if (seconds <= 0) {
            return "无";
        }
        if (seconds % 60 == 0) {
            return (seconds / 60) + " 分钟";
        }
        return seconds + " 秒";
    }

    private static String text(String value, String def) {
        return value == null || value.trim().isEmpty() ? def : value.trim();
    }
}
