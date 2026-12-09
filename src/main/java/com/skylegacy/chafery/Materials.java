package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 材料表：每种材料一组效果，玩家想怎么组合就怎么组合。
 *
 * <p>效果类型：damage（攻击伤害）/ armor（护甲）/ toughness（护甲韧性）/
 * move_speed（移动速度，1.0 = 100%）/ thorns（尖刺反伤）/ durability（耐久上限，见 README 的限制说明）。</p>
 */
public final class Materials {

    /** 一条数值效果。 */
    public static final class Effect {
        public final String type;
        public final double value;

        public Effect(String type, double value) {
            this.type = type;
            this.value = value;
        }
    }

    /** 一种材料。 */
    public static final class Def {
        public final String id;
        public final String name;
        public final String color;
        public final Material item;
        public final boolean heated;
        public final boolean repair;
        public final int quality;
        public final List<Effect> effects;
        /** 灵材属性 id（见 {@link Traits}）。普通材料这里是空表。 */
        public final List<String> traits;
        /** 【2026-12-04】true = 镀这个材料不吃 infuse.flat-bonus 的"全属性 +1"（仙人掌） */
        public final boolean noFlatBonus;
        /**
         * 【2026-12-09】true = 这块料<b>只能当配方原料</b>，不许镀到装备上。
         * <p>用于青金石这种"纯配方料"：它没有任何效果也没有灵材，
         * 玩家要是手滑镀上去，只会平白占掉一个属性槽。</p>
         */
        public final boolean noInfuse;

        Def(String id, String name, String color, Material item, boolean heated, boolean repair,
            int quality, List<Effect> effects, List<String> traits, boolean noFlatBonus,
            boolean noInfuse) {
            this.id = id;
            this.name = name;
            this.color = color;
            this.item = item;
            this.heated = heated;
            this.repair = repair;
            this.quality = quality;
            this.effects = effects;
            this.traits = traits;
            this.noFlatBonus = noFlatBonus;
            this.noInfuse = noInfuse;
        }

        /** 是不是灵材（带属性）。 */
        public boolean isTrait() {
            return !traits.isEmpty();
        }

        public String display() {
            return color + name;
        }
    }

    private final Map<String, Def> byId = new LinkedHashMap<String, Def>();
    private final Map<Material, List<Def>> byItem = new LinkedHashMap<Material, List<Def>>();

    public void load(FileConfiguration config) {
        byId.clear();
        byItem.clear();
        ConfigurationSection section = config.getConfigurationSection("materials");
        if (section == null) {
            return;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            Material item = material(s.getString("item"), id);
            if (item == null) {
                continue;
            }
            List<Effect> effects = new ArrayList<Effect>();
            for (Map<?, ?> raw : s.getMapList("effects")) {
                if (raw == null) {
                    continue;
                }
                String type = raw.get("type") == null ? "" : String.valueOf(raw.get("type")).trim();
                if (type.isEmpty()) {
                    continue;
                }
                double value = num(raw.get("value"));
                effects.add(new Effect(type.toLowerCase(java.util.Locale.ROOT), value));
            }
            Def def = new Def(id.toLowerCase(java.util.Locale.ROOT),
                    text(s.getString("name"), id),
                    text(s.getString("color"), ""),
                    item,
                    s.getBoolean("heated", true),
                    s.getBoolean("repair", false),
                    s.getInt("quality", 0),
                    effects,
                    traits(s),
                    !s.getBoolean("flat-bonus", true),
                    s.getBoolean("no-infuse", false));
            byId.put(def.id, def);
            List<Def> list = byItem.get(def.item);
            if (list == null) {
                list = new ArrayList<Def>();
                byItem.put(def.item, list);
            }
            list.add(def);
        }
    }

    public Def byId(String id) {
        return id == null ? null : byId.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    /** 这个原版物品对应哪些材料（多种材料共用同一物品时取第一个）。 */
    public List<Def> byItem(Material material) {
        List<Def> list = material == null ? null : byItem.get(material);
        return list == null ? new ArrayList<Def>() : list;
    }

    /** 最常见的那种（配置里先写的）。 */
    public Def primaryByItem(Material material) {
        List<Def> list = byItem(material);
        return list.isEmpty() ? null : list.get(0);
    }

    public Collection<Def> all() {
        return new ArrayList<Def>(byId.values());
    }

    public int size() {
        return byId.size();
    }

    /** 某条效果在整组材料里的合计。 */
    public static double sum(List<Effect> effects, String type) {
        double sum = 0.0D;
        for (Effect e : effects) {
            if (e.type.equals(type)) {
                sum += e.value;
            }
        }
        return sum;
    }

    /** 一件材料挂的属性：支持 {@code traits: [a, b]} 和 {@code trait: a} 两种写法。 */
    private static List<String> traits(ConfigurationSection s) {
        List<String> out = new ArrayList<String>();
        for (String raw : s.getStringList("traits")) {
            String id = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
            if (!id.isEmpty() && !out.contains(id)) {
                out.add(id);
            }
        }
        String single = s.getString("trait");
        if (single != null) {
            String id = single.trim().toLowerCase(java.util.Locale.ROOT);
            if (!id.isEmpty() && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static Material material(String name, String fallbackId) {
        String clean = name == null || name.trim().isEmpty() ? fallbackId : name.trim();
        try {
            return Material.valueOf(clean.toUpperCase(java.util.Locale.ROOT));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String text(String value, String def) {
        return value == null || value.trim().isEmpty() ? def : value.trim();
    }

    private static double num(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value == null) {
            return 0.0D;
        }
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0.0D;
        }
    }
}
