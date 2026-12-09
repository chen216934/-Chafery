package com.skylegacy.chafery;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * 铁砧工位：右键放料 / 左键敲击。
 *
 * <p>三种模式（自动判断）：</p>
 * <ul>
 *   <li><b>铸造</b>：只放材料，凑齐配方 → 敲出成品（零件 / 装备）；</li>
 *   <li><b>修复</b>：放一件快坏的装备 + 铁锭 → 每锤恢复 20% 耐久，三锤后铁锭消失；</li>
 *   <li><b>镀层</b>：放一件成品 + 材料 → 把材料的属性镀上去（占用 1 个属性槽）。</li>
 * </ul>
 */
public final class AnvilStation implements Listener {

    private final ChaferyPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Work> works = new LinkedHashMap<UUID, Work>();

    private static final class Work {
        Location anvil;
        ItemStack base;
        final Map<String, Integer> added = new LinkedHashMap<String, Integer>();
        String mode = "cast";
        String infuseMat;
        boolean isHammer;
        float yaw;
        int hits;
        double rate;
        long lastHit;
    }

    private final Display display;

    public AnvilStation(ChaferyPlugin plugin) {
        this.plugin = plugin;
        this.display = new Display(plugin);
    }

    public Display display() {
        return display;
    }

    // ================================================================== 交互

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        if (!isAnvil(event.getClickedBlock() == null ? null : event.getClickedBlock().getType())) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();

        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            if (!Items.is(plugin, hand, Items.KIND_HAMMER)) {
                return;
            }
            event.setCancelled(true);
            hit(player, event.getClickedBlock().getLocation());
            return;
        }

        // ---- 右键 ----
        if (Items.is(plugin, hand, Items.KIND_HAMMER)) {
            event.setCancelled(true);
            player.sendMessage("§7[Chafery] 手里拿着锤子：§f左键§7铁砧开敲。");
            return;
        }

        Work work = workOf(player, event.getClickedBlock().getLocation());

        if (hand == null || hand.getType() == Material.AIR) {
            event.setCancelled(true);
            takeBack(player, work);
            return;
        }

        String kind = Items.kind(plugin, hand);
        if (Items.KIND_MATERIAL.equals(kind)) {
            event.setCancelled(true);
            MaterialAddition addition = new MaterialAddition("mat", Items.str(plugin, hand, plugin.keys().mat));
            addMaterial(player, work, event.getClickedBlock().getLocation(), hand, addition);
            return;
        }
        if (Items.KIND_PART.equals(kind)) {
            event.setCancelled(true);
            MaterialAddition addition = new MaterialAddition("part", Items.str(plugin, hand, plugin.keys().part));
            addMaterial(player, work, event.getClickedBlock().getLocation(), hand, addition);
            return;
        }
        if (Items.KIND_GEAR.equals(kind) || equipmentSlot(hand.getType()) != null) {
            event.setCancelled(true);
            placeBase(player, work, event.getClickedBlock().getLocation(), hand);
            return;
        }

        // 手里是原版材料：需要烧制的先劝去烧，木棍这种不用烧的直接放
        Materials.Def raw = plugin.materials().primaryByItem(hand.getType());
        if (raw != null) {
            event.setCancelled(true);
            if (raw.heated) {
                player.sendMessage("§7[Chafery] " + raw.display() + " §7要先用 §f营火 §7烧制一遍才能上砧。");
                return;
            }
            addMaterial(player, work, event.getClickedBlock().getLocation(), hand,
                    new MaterialAddition("mat", raw.id));
            return;
        }

        // 其它东西：如果砧上有工件，提示一下，否则放行给原版
        if (work != null) {
            event.setCancelled(true);
            player.sendMessage("§7[Chafery] 这个东西不能放上去。");
        }
    }

    /** 简单记录"这次放上砧的是什么"。 */
    private static final class MaterialAddition {
        final String prefix;
        final String id;

        MaterialAddition(String prefix, String id) {
            this.prefix = prefix;
            this.id = id;
        }

        String key() {
            return prefix + ":" + (id == null ? "" : id);
        }
    }

    // ================================================================== 放 / 取

    private void placeBase(Player player, Work work, Location anvil, ItemStack hand) {
        work = guardAnvil(player, work, anvil);
        if (work != null && work.base != null) {
            player.sendMessage("§7[Chafery] 砧上已经有一件东西了，空手右键先取下来。");
            return;
        }
        boolean hammerBase = Items.is(plugin, hand, Items.KIND_HAMMER);
        String slot = hammerBase ? "hammer" : equipmentSlot(hand.getType());
        if (slot == null) {
            player.sendMessage("§7[Chafery] 这个东西还不能上砧（这版支持剑/盔甲/锤子）。");
            return;
        }
        if (work != null && !work.added.isEmpty()) {
            player.sendMessage("§7[Chafery] 砧上还有没铸完的材料，先把它敲出来。");
            return;
        }

        ItemStack base = hand.clone();
        base.setAmount(1);
        // 【2026-12-05】记住放上砧之前"是不是本系统的东西"。
        // 服主定调：**高兼容 > 便利**。只要不是本系统出品（没有 chafery:kind=gear），
        // 就一律标记 foreign —— 只帮它去隐，**名字 / lore / 附魔 / 属性 / 任何 NBT 一个字都不动**。
        // 这样任何其他插件、任何活动、任何指令做出来的装备放上来都不会被改写。
        // （以前是"有 lore 或有外来修饰符"才判外来，没写 lore 的星落件会被当成原版钻石甲接管，
        //   服主反馈的"星落系列放上去变成普通的"就是这个。）
        boolean wasOurs = Items.is(plugin, base, Items.KIND_GEAR);
        boolean foreignGear = !wasOurs;
        ItemMeta meta = base.getItemMeta();
        if (meta != null) {
            if (Items.str(plugin, base, plugin.keys().slot) == null) {
                meta.getPersistentDataContainer().set(plugin.keys().slot,
                        org.bukkit.persistence.PersistentDataType.STRING, slot);
            }
            meta.getPersistentDataContainer().set(plugin.keys().kind,
                    org.bukkit.persistence.PersistentDataType.STRING, Items.KIND_GEAR);
            if (foreignGear) {
                meta.getPersistentDataContainer().set(plugin.keys().foreign,
                        org.bukkit.persistence.PersistentDataType.INTEGER, 1);
            }
            base.setItemMeta(meta);
        }
        if (hand.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            player.getInventory().setItemInMainHand(hand);
        }

        Work made = new Work();
        made.anvil = anvil;
        made.base = base;
        made.isHammer = hammerBase;
        made.yaw = player.getLocation().getYaw();
        made.mode = "idle";
        made.rate = plugin.settings().repairSuccess;
        works.put(player.getUniqueId(), made);

        Items.refreshGear(plugin, base);
        display.show(player, anvil.getBlock(), base, made.yaw);
        if (foreignGear) {
            // 外来装备：只去隐，名字和数值原样保留，别让玩家以为被改了
            player.sendMessage("§7[Chafery] 这件不是本系统的装备：只帮你把 §f隐藏的属性§7 显示出来，"
                    + "§7名字和数值都不动。空手右键取回。");
            return;
        }
        player.sendMessage("§7[Chafery] " + base.getItemMeta().getDisplayName()
                + " §7放上砧了。§8加 §f修复材料（铁锭）§8 或 §f材料§8，然后左键敲。");
    }

    private void takeBack(Player player, Work work) {
        if (work == null) {
            player.sendMessage("§7[Chafery] 砧上没有东西。");
            return;
        }
        works.remove(player.getUniqueId());
        display.hide(player);
        List<ItemStack> out = new ArrayList<ItemStack>();
        if (work.base != null) {
            out.add(work.base);
        }
        for (Map.Entry<String, Integer> e : work.added.entrySet()) {
            ItemStack refund = refundItem(work, e.getKey(), e.getValue());
            if (refund != null) {
                out.add(refund);
            }
        }
        for (ItemStack item : out) {
            give(player, item);
        }
        player.sendMessage("§7[Chafery] 把东西取下来了。");
    }

    private ItemStack refundItem(Work work, String key, int count) {
        String[] parts = key.split(":", 2);
        if (parts.length != 2) {
            return null;
        }
        if ("mat".equals(parts[0])) {
            Materials.Def def = plugin.materials().byId(parts[1]);
            if (def == null) {
                return null;
            }
            // 【服主要求】取回来必须是"普通原版物品"：不带 PDC/lore，
            // 否则会占一个独立格子、不和普通木棍叠加（"NBT 撕裂者"）。
            ItemStack plain = new ItemStack(def.item, Math.max(1, count));
            return plain;
        }
        if ("part".equals(parts[0])) {
            ChaferyConfig.PartDef def = plugin.settings().part(parts[1]);
            if (def == null) {
                return null;
            }
            ItemStack item = Items.part(plugin, def);
            item.setAmount(Math.max(1, count));
            return item;
        }
        return null;
    }

    // ================================================================== 加料

    private void addMaterial(Player player, Work work, Location anvil, ItemStack hand, MaterialAddition addition) {
        work = guardAnvil(player, work, anvil);
        // 【2026-12-05】装着东西的背包/护符槽不许上砧：
        // 砧上铸造会把物品吃掉重造，里面的东西会整包消失（玩家反馈的丢东西就是这个）。
        if (hasContents(hand)) {
            player.sendMessage("§c[Chafery] 这个" + (Containers.isCharmSlot(plugin, hand) ? "护符槽" : "背包")
                    + "里还有东西，不能放上铁砧——会被连内容一起销毁。先清空再来。");
            return;
        }
        // 【2026-12-05】月华剑 / 星落系：不许再吃金属系列材料（服主要求"不能升级成合金系列"）
        Materials.Def metalProbe = "mat".equals(addition.prefix)
                ? plugin.materials().byId(addition.id) : null;
        String metalId = metalProbe != null ? metalProbe.id : addition.id;
        if (work != null && work.base != null
                && Items.isMetalMaterial(plugin, metalId)
                && Items.lockedFromMetal(plugin, work.base)) {
            player.sendMessage("§c[Chafery] 这件装备不接受金属材料（铁/金/钻/合金/下界合金），"
                    + "它只能走自己的升级路线。");
            return;
        }
        // 【2026-12-05】外来装备（青龙套 / 指令装备 / 普通装备）：
        // 【2026-12-09 服主改口径】外来装备**也能修**：用"它本体的材质"那块料来修
        // （钻石甲 → 钻石、铁甲 → 铁锭），基底只按材质判、不写进 lore、不占属性槽。
        // 依然**不许加金属当属性**（金属只能当修复料，不能镀数值），灵材照旧能加。
        Materials.Def incoming = "mat".equals(addition.prefix)
                ? plugin.materials().byId(addition.id) : null;
        if (work != null && work.base != null && Items.isForeign(plugin, work.base)) {
            if (!foreignAccepts(plugin, work.base, incoming)) {
                String foreignBase = Items.baseMaterialId(plugin, work.base);
                player.sendMessage("§c[Chafery] 这件是外来装备：只能加 §f灵材§c，"
                        + "或者用它的基底材料（" + (foreignBase == null ? "认不出" : foreignBase)
                        + "）修复；金属不能当属性镀上去。");
                return;
            }
        }
        if (Items.KIND_MATERIAL.equals(Items.kind(plugin, hand))
                && Items.intOf(plugin, hand, plugin.keys().heated, 0) <= 0) {
            // 只有"需要烧制"的材料才拦下来；木棍、灵材（岩浆膏/不死图腾…）本来就不用烧
            Materials.Def rawDef = plugin.materials().byId(Items.str(plugin, hand, plugin.keys().mat));
            if (rawDef == null || rawDef.heated) {
                player.sendMessage("§7[Chafery] 这块材料还没烧制，先去 §f营火 §7上烧一下。");
                return;
            }
        }
        if (work == null) {
            work = new Work();
            work.anvil = anvil;
            work.yaw = player.getLocation().getYaw();
            works.put(player.getUniqueId(), work);
        }

        // ---- 砧上已有东西：修复 / 镀层 ----
        if (work.base != null) {
            Materials.Def def = "mat".equals(addition.prefix) ? plugin.materials().byId(addition.id) : null;
            boolean damaged = isDamaged(work.base);
            // 【2026-12-05】轻行扣：敲在装备上，把那件装备的减速词条直接去掉
            if ("part".equals(addition.prefix) && "light_buckle".equals(addition.id)
                    && Items.is(plugin, work.base, Items.KIND_GEAR)) {
                if (Items.intOf(plugin, work.base, plugin.keys().weightless, 0) > 0) {
                    player.sendMessage("§b[轻行扣] 这件装备已经没有负重了，不用再敲。");
                    return;
                }
                if (!damaged) {
                    player.sendMessage("§7[Chafery] 轻行扣只去减速词条，磨损与否都能敲。");
                }
                if (!work.added.isEmpty()) {
                    player.sendMessage("§7[Chafery] 上一份材料还没敲完，先敲完它。");
                    return;
                }
                work.mode = "weightless";
                work.rate = 0.85D;
                work.hits = 0;
                addOne(work, addition.key());
                consume(player, hand);
                ItemStack buckleShown = displayItem(addition);
                if (buckleShown != null) {
                    java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
                    layered.add(work.base);
                    layered.add(buckleShown);
                    display.showLayered(player, anvil.getBlock(), layered, work.yaw);
                }
                player.sendMessage("§b[轻行扣] 开始减重：敲 §f2 §b下，把减速彻底去掉。");
                return;
            }
            // 基底材料（做这东西的主要材料）只能拿来修；其它材料只能拿来镀属性。
            if (def != null && isBaseMaterial(work.base, def)) {
                if (!damaged) {
                    player.sendMessage("§7[Chafery] 这件东西没磨损，不用修（基底材料只能拿来修，加不了属性）。");
                    return;
                }

                if (!work.added.isEmpty()) {
                    player.sendMessage("§7[Chafery] 上一份材料还没敲完，先敲完它。");
                    return;
                }
                work.mode = "repair";
                work.rate = plugin.settings().repairSuccess;
                work.hits = 0;
                addOne(work, addition.key());
                consume(player, hand);
                ItemStack repairShown = displayItem(addition);
                if (repairShown != null) {
                    java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
                    layered.add(work.base);
                    layered.add(repairShown);
                    display.showLayered(player, anvil.getBlock(), layered, work.yaw);
                }
                player.sendMessage("§7[Chafery] 放上 §f" + def.display() + "§7，敲 §f"
                        + plugin.settings().repairHits + " §7下修复（成功率 "
                        + Math.round(plugin.settings().repairSuccess * 100) + "%）。");
                return;
            }
            if (def != null) {
                // 【2026-12-09】纯配方料（青金石之类）不许镀：它没效果也没灵材，镀上去只是白占一格
                if (def.noInfuse) {
                    player.sendMessage("§c[Chafery] §f" + def.display() + "§c 只能当配方原料，不能镀到装备上。");
                    return;
                }
                // 【2026-12-09】灵材按部位分类：镀错部位直接拒（老物件不动，只拦新的）
                if (def.isTrait() && !traitFitsBase(def, work.base)) {
                    player.sendMessage("§c[Chafery] §f" + def.display() + "§c 是 §f"
                            + allowedSlotText(def) + "§c 的灵材，只能镀在"
                            + allowedSlotText(def) + "上。");
                    return;
                }
                // 【2026-12-05】剑不能扩容属性槽（服主要求：剑无法获取拓展）
                boolean crown = Items.CROWN_MATERIAL.equalsIgnoreCase(def.id);
                if (crown && Items.isSword(plugin, work.base)) {
                    player.sendMessage("§c[Chafery] 剑不能扩容属性槽，玄龙之冠只对头盔/胸甲/护腿/靴子有用。");
                    return;
                }
                // 【2026-12-05】玄龙之冠每件装备只能用一次
                if (crown && Items.expanded(plugin, work.base)) {
                    player.sendMessage("§c[Chafery] 这件装备已经用玄龙之冠扩过一次了，不能再扩。");
                    return;
                }
                // 槽位上限 = 基础 + 玄龙之冠（只用一次），封顶 infuse.max-slots
                int slots = Items.slotCap(plugin, work.base);
                // 基底材料不占槽；玄龙之冠也不占槽
                int used = Items.slotUsed(plugin, work.base);
                // 玄龙之冠是"扩容件"，槽满了也照样能放（不然永远扩不上去）
                if (!crown && used >= slots) {
                    player.sendMessage("§c[Chafery] 属性槽满了（" + slots + "）。");
                    return;
                }
                if (!work.added.isEmpty()) {
                    player.sendMessage("§7[Chafery] 上一份材料还没镀完，先敲完。");
                    return;
                }
                work.mode = "infuse";
                work.infuseMat = def.id;
                work.rate = plugin.settings().infuseSuccess
                        + hammerBonus(plugin, player.getInventory().getItemInMainHand());
                work.hits = 0;
                addOne(work, addition.key());
                consume(player, hand);
                // 【2026-12-04】镀层也要在砧上摆出来（以前只改数值不给显示，
                // 玩家看到的就是"放了材料但什么都不显示"）
                ItemStack infuseShown = displayItem(addition);
                if (infuseShown != null) {
                    java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
                    layered.add(work.base);
                    layered.add(infuseShown);
                    display.showLayered(player, anvil.getBlock(), layered, work.yaw);
                }
                player.sendMessage("§7[Chafery] 放上 §f" + def.display() + "§7，敲 §f"
                        + plugin.settings().infuseHits + " §7下把它镀上去。");
                return;
            }
            player.sendMessage("§7[Chafery] 这件东西只能用材料镀层（或它自己的基底材料修复）。");
            return;
        }

        // ---- 砧上没东西：攒材料铸造 ----
        if ("mat".equals(addition.prefix) && "stick".equals(addition.id)) {
            Integer sticks = work.added.get(addition.key());
            if (sticks != null && sticks.intValue() >= 2) {
                player.sendMessage("§7[Chafery] 木棍最多放两根。");
                return;
            }
        }
        addOne(work, addition.key());
        consume(player, hand);
        ItemStack shown = displayItem(addition);
        if (shown != null) {
            if (work.base != null) {
                // 砧上已经放着剑/甲：底座留着，材料叠在上面一起显示
                java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
                layered.add(work.base);
                layered.add(shown);
                display.showLayered(player, anvil.getBlock(), layered, work.yaw);
            } else {
                // 铸造：把当前砧上所有材料分层显示（最多 10 层，服主要求从 3 提到 10），每加一种都能看见
                java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
                for (java.util.Map.Entry<String, Integer> entry : work.added.entrySet()) {
                    String[] parts = entry.getKey().split(":", 2);
                    if (parts.length != 2) {
                        continue;
                    }
                    ItemStack one = displayItem(new MaterialAddition(parts[0], parts[1]));
                    if (one == null) {
                        continue;
                    }
                    int count = Math.max(1, entry.getValue().intValue());
                    for (int i = 0; i < count && layered.size() < 10; i++) {
                        layered.add(one.clone());
                    }
                    if (layered.size() >= 10) {
                        break;
                    }
                }
                if (layered.isEmpty()) {
                    layered.add(shown);
                }
                display.showLayered(player, anvil.getBlock(), layered, work.yaw);
            }
        }
        ChaferyConfig.RecipeDef recipe = plugin.settings().match(work.added);
        if (recipe != null) {
            work.mode = "cast";
            // 配方可以自己带成功率（月髓 50% 起），没写就用全局
            work.rate = recipe.rate >= 0.0D
                    ? Math.min(0.98D, recipe.rate + hammerBonus(plugin, player.getInventory().getItemInMainHand()))
                    : castRate(player);
            work.hits = 0;
            player.sendMessage("§a[Chafery] 材料齐了（" + recipeName(recipe)
                    + "）：左键铁砧开始铸造；还想接着加料就继续右键。");
        } else if (!plugin.settings().partial(work.added)) {
            player.sendMessage("§c[Chafery] 这套材料凑不出任何配方。");
            takeBack(player, work);
        } else {
            player.sendMessage("§7[Chafery] 已放 §f" + describe(work.added) + "§7，还差点材料。");
        }
    }

    static boolean foreignAccepts(ChaferyPlugin plugin, ItemStack base, Materials.Def def) {
        if (base == null || def == null) {
            return false;
        }
        if (def.isTrait()) {
            return true;
        }
        String baseId = Items.baseMaterialId(plugin, base);
        return baseId != null && baseId.equalsIgnoreCase(def.id);
    }

    // ================================================================== 去魔石（2026-12-09）

    /** 去魔石零件 id。 */
    static final String DISPEL_PART = "dispel_stone";
    /** 去魔石敲几下。 */
    static final int DISPEL_HITS = 3;

    /**
     * 把去魔石放上砧：只洗灵材，不动附魔 / 名字 / 其它 NBT。
     *
     * <p>边界：外来装备 {@code applied} 全清；本系统成品与星落系保留第 0 条基底；
     * 玄龙之冠扩出来的格子保留（不回收）。</p>
     */
    private void handleDispel(Player player, Work work, Location anvil, ItemStack hand) {
        if (work == null || work.base == null) {
            player.sendMessage("§7[Chafery] 先把要洗的装备放上砧，再放去魔石。");
            return;
        }
        if (!Items.is(plugin, work.base, Items.KIND_GEAR)) {
            player.sendMessage("§7[Chafery] 去魔石只能洗装备。");
            return;
        }
        if (Items.applied(plugin, work.base).size() <= (Items.isForeign(plugin, work.base) ? 0 : 1)) {
            player.sendMessage("§7[Chafery] 这件装备上没有可去除的灵材。");
            return;
        }
        if (!work.added.isEmpty()) {
            player.sendMessage("§7[Chafery] 上一份材料还没敲完，先敲完它。");
            return;
        }
        work.mode = "dispel";
        work.hits = 0;
        work.rate = 0.85D;
        addOne(work, additionKey(DISPEL_PART));
        consume(player, hand);
        ItemStack shown = displayItem(new MaterialAddition("part", DISPEL_PART));
        if (shown != null) {
            java.util.List<ItemStack> layered = new java.util.ArrayList<ItemStack>();
            layered.add(work.base);
            layered.add(shown);
            display.showLayered(player, anvil.getBlock(), layered, work.yaw);
        }
        player.sendMessage("§b[去魔石] 敲 §f" + DISPEL_HITS + " §b下把灵材洗掉（成功率 §f85%§b）。"
                + "§8附魔、名字、耐久都不动，只清灵材属性。");
    }

    private static String additionKey(String partId) {
        return "part:" + partId;
    }

    private void dispelHit(Player player, Work work) {
        boolean success = random.nextDouble() < work.rate;
        if (success) {
            work.hits += 1;
            if (work.hits >= DISPEL_HITS) {
                java.util.List<String> removed = Items.dispel(plugin, work.base);
                works.remove(player.getUniqueId());
                display.hide(player);
                give(player, work.base);
                sound(player, Sound.BLOCK_ANVIL_USE, 1.0F, 1.5F);
                if (removed.isEmpty()) {
                    title(player, "§7本来就没东西可洗", "§7装备还给你");
                } else {
                    title(player, "§d§l洗干净了", "§7清掉了 §f" + removed.size() + " §7条灵材");
                }
                return;
            }
            bar(player, "§d清洗 " + work.hits + "/" + DISPEL_HITS + " §8· 成功率 " + pct(work.rate));
            hitSound(player, work);
            return;
        }
        work.rate = Math.max(0.05D, work.rate - 0.02D);
        bar(player, "§c这一锤没洗掉 §8· 成功率 " + pct(work.rate));
        hitSound(player, work);
    }

    /** 这块灵材能不能镀在砧上这件装备上（按 2026-12-09 的部位分类）。 */
    boolean traitFitsBase(Materials.Def def, ItemStack base) {
        if (def == null || def.traits.isEmpty() || plugin.traits() == null) {
            return true;
        }
        String gearSlot = Items.str(plugin, base, plugin.keys().slot);
        if (gearSlot == null) {
            gearSlot = equipmentSlot(base.getType());
        }
        for (String id : def.traits) {
            Traits.Def trait = plugin.traits().byId(id);
            if (trait != null && Traits.slotFits(trait.slot, gearSlot)) {
                return true;
            }
        }
        return false;
    }

    /** 这块料能镀在哪些部位（提示用）。 */
    String allowedSlotText(Materials.Def def) {
        if (def == null || plugin.traits() == null) {
            return "任意";
        }
        java.util.Set<String> words = new java.util.LinkedHashSet<String>();
        for (String id : def.traits) {
            Traits.Def trait = plugin.traits().byId(id);
            if (trait != null) {
                words.add(Traits.slotName(trait.slot));
            }
        }
        return words.isEmpty() ? "任意" : String.join("§c / §f", words);
    }

    /** 配方的中文名（给玩家看的）。 */
    private String recipeName(ChaferyConfig.RecipeDef recipe) {
        if ("hammer".equals(recipe.kind)) {
            ChaferyConfig.HammerTier hammerTier = plugin.settings().hammerTier(recipe.quality);
            return hammerTier == null ? "锤子" : hammerTier.name;
        }
        if ("part".equals(recipe.kind)) {
            ChaferyConfig.PartDef part = plugin.settings().part(recipe.partId);
            return part == null ? recipe.partId : part.color + part.name;
        }
        ChaferyConfig.GearDef def = plugin.settings().gear(recipe.slot);
        ChaferyConfig.TierDef tier = plugin.settings().tier(recipe.tier);
        String gearName = def == null ? recipe.slot : def.name;
        if (tier == null || tier.id == null) {
            return gearName;
        }
        return tier.name + gearName;
    }

    private String describe(Map<String, Integer> added) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : added.entrySet()) {
            if (sb.length() > 0) {
                sb.append(" §8+ ");
            }
            String[] parts = e.getKey().split(":", 2);
            String name = parts[1];
            if ("mat".equals(parts[0])) {
                Materials.Def def = plugin.materials().byId(parts[1]);
                name = def == null ? parts[1] : def.display();
            } else {
                ChaferyConfig.PartDef def = plugin.settings().part(parts[1]);
                name = def == null ? parts[1] : def.color + def.name;
            }
            sb.append(name).append("§8×§f").append(e.getValue());
        }
        return sb.toString();
    }

    /** 加料时摆在砧上的样子（材料/零件）。 */
    private ItemStack displayItem(MaterialAddition addition) {
        if ("mat".equals(addition.prefix)) {
            Materials.Def def = plugin.materials().byId(addition.id);
            return def == null ? null : Items.material(plugin, def, true);
        }
        ChaferyConfig.PartDef part = plugin.settings().part(addition.id);
        return part == null ? null : Items.part(plugin, part);
    }

    private void addOne(Work work, String key) {
        Integer count = work.added.get(key);
        work.added.put(key, count == null ? 1 : count + 1);
    }

    /** 【2026-12-05】背包 / 护符槽里还有没有东西。 */
    private boolean hasContents(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        boolean slot = Containers.isCharmSlot(plugin, item);
        int size = Containers.bagSize(plugin, item);
        if (!slot && size <= 0) {
            return false;
        }
        ItemStack[] contents = Containers.read(plugin, item,
                slot ? Containers.CHARM_SLOT_SIZE : size);
        for (ItemStack it : contents) {
            if (it != null && it.getType() != Material.AIR) {
                return true;
            }
        }
        return false;
    }

    // ================================================================== 敲击

    private void hit(Player player, Location anvil) {
        Work work = workOf(player, anvil);
        if (work == null) {
            player.sendMessage("§7[Chafery] 铁砧上没有东西。");
            return;
        }
        long now = System.currentTimeMillis();
        if (now - work.lastHit < plugin.settings().hitIntervalMs) {
            return;
        }
        work.lastHit = now;

        ItemStack hammer = player.getInventory().getItemInMainHand();
        if (!Items.is(plugin, hammer, Items.KIND_HAMMER)) {
            return;
        }

        switch (work.mode) {
            case "repair":
                repairHit(player, work);
                break;
            case "infuse":
                infuseHit(player, work);
                break;
            case "weightless":
                weightlessHit(player, work);
                break;
            case "cast":
                castHit(player, work);
                break;
            case "dispel":
                dispelHit(player, work);
                break;
            default:
                player.sendMessage("§7[Chafery] 先加材料（铁锭修复，或材料镀层）。");
                return;
        }

        // 消耗锤子耐久：按最大耐久的比例掉，掉完就碎
        int maxUses = Math.max(1, hammer.getType().getMaxDurability());
        int quality = Items.intOf(plugin, hammer, plugin.keys().quality, 1);
        int loss = Items.lossPerHit(plugin, quality, maxUses);
        ItemMeta hammerMeta = hammer.getItemMeta();
        if (hammerMeta instanceof Damageable) {
            int after = ((Damageable) hammerMeta).getDamage() + loss;
            if (after >= maxUses) {
                player.getInventory().setItemInMainHand(null);
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0F, 0.8F);
                player.sendMessage("§c[Chafery] 锤子敲碎了。");
            } else {
                ((Damageable) hammerMeta).setDamage(after);
                hammer.setItemMeta(hammerMeta);
                Items.refreshHammer(plugin, hammer);
                player.getInventory().setItemInMainHand(hammer);
            }
        }
    }

    private void castHit(Player player, Work work) {
        ChaferyConfig.RecipeDef recipe = plugin.settings().match(work.added);
        if (recipe == null) {
            player.sendMessage("§7[Chafery] 材料还凑不齐配方。");
            return;
        }
        int need = recipe.hits > 0 ? recipe.hits : plugin.settings().castHits;
        boolean success = random.nextDouble() < work.rate;
        if (success) {
            work.hits += 1;
            if (work.hits >= need) {
                finishCast(player, work, recipe);
                return;
            }
            work.rate = Math.max(0.05D, work.rate - plugin.settings().rateDropPerHit);
            bar(player, "§a成型 " + work.hits + "/" + need
                    + " §8· 下一锤成功率 " + pct(work.rate));
            hitSound(player, work);
            return;
        }
        // 失败
        if (random.nextDouble() < plugin.settings().shatterChance) {
            works.remove(player.getUniqueId());
            display.hide(player);
            title(player, "§4材料全裂了", "§7这一炉白费");
            sound(player, Sound.BLOCK_ANVIL_BREAK, 1.0F, 0.8F);
            return;
        }
        work.rate = Math.max(0.05D, work.rate - plugin.settings().rateDropPerHit * 2.0D);
        bar(player, "§c这一锤没成 §8· 成功率 " + pct(work.rate));
        hitSound(player, work);
    }

    private void finishCast(Player player, Work work, ChaferyConfig.RecipeDef recipe) {
        works.remove(player.getUniqueId());
        display.hide(player);
        ItemStack result;
        if ("hammer".equals(recipe.kind)) {
            result = Items.hammer(plugin, recipe.quality);
        } else if ("part".equals(recipe.kind)) {
            ChaferyConfig.PartDef part = plugin.settings().part(recipe.partId);
            if (part == null) {
                return;
            }
            result = Items.part(plugin, part);
        } else {
            ChaferyConfig.GearDef def = plugin.settings().gear(recipe.slot);
            if (def == null) {
                return;
            }
            result = Items.gear(plugin, def, recipe.tier);
        }
        give(player, result);
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0F, 0.6F);
        title(player, "§a§l铸成了", result.getItemMeta().getDisplayName());
    }

    private String dominantMaterial(ChaferyConfig.RecipeDef recipe) {
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : recipe.need.entrySet()) {
            String[] parts = e.getKey().split(":", 2);
            if (parts.length != 2) {
                continue;
            }
            if ("mat".equals(parts[0])) {
                Materials.Def def = plugin.materials().byId(parts[1]);
                if (def != null && e.getValue() > bestCount) {
                    best = def.id;
                    bestCount = e.getValue();
                }
            } else if ("part".equals(parts[0])) {
                // 板甲配方没有直接材料：用零件（铁板）的材质兜底
                ChaferyConfig.PartDef part = plugin.settings().part(parts[1]);
                if (part != null && part.materialId != null
                        && plugin.materials().byId(part.materialId) != null
                        && e.getValue() > bestCount) {
                    best = part.materialId;
                    bestCount = e.getValue();
                }
            }
        }
        return best;
    }

    /**
     * 【2026-12-05】轻行扣：敲 2 下成功就把这件装备的减速词条彻底去掉。
     * 成功率与镀层同源（85%），失败走现有的经验保逻辑。
     */
    private void weightlessHit(Player player, Work work) {
        ItemStack base = work.base;
        boolean success = random.nextDouble() < work.rate;
        if (success) {
            work.hits += 1;
            if (work.hits >= 2) {
                works.remove(player.getUniqueId());
                display.hide(player);
                Items.setInt(plugin, base, plugin.keys().weightless, 1);
                Items.refreshGear(plugin, base);
                give(player, base);
                sound(player, Sound.BLOCK_ANVIL_USE, 1.0F, 1.5F);
                player.sendMessage("§b[轻行扣] 减重完成，这件装备的减速词条已经彻底去掉了。");
                return;
            }
            bar(player, "§b减重 " + work.hits + "/2 §8· 成功率 " + pct(work.rate));
            hitSound(player, work);
            return;
        }
        if (shatter(player, base)) {
            works.remove(player.getUniqueId());
            display.hide(player);
            return;
        }
        bar(player, "§c这一锤没成 §8· 经验保住了，继续敲");
    }

    private void repairHit(Player player, Work work) {
        ItemStack base = work.base;
        Material material = base.getType();
        int max = Math.max(1, material.getMaxDurability());
        boolean success = random.nextDouble() < work.rate;
        if (success) {
            if (work.isHammer) {
                restoreHammer(base);
            } else {
                restore(base, (int) Math.max(1, Math.round(max * plugin.settings().repairRestore)));
            }
            playRepairSound(player);
            bar(player, "§a修复成功 §8· " + durabilityText(base));
        } else {
            double roll = random.nextDouble();
            double shatterRange = plugin.settings().repairFailShatter;
            double damageRange = shatterRange + plugin.settings().repairFailDamage;
            if (roll < shatterRange) {
                if (shatter(player, base)) {
                    works.remove(player.getUniqueId());
                    display.hide(player);
                    return;
                }
                player.sendMessage("§e[Chafery] 差点裂开……你花 §f"
                        + plugin.settings().xpSaveLevels + " §e级经验把它保住了。");
            } else if (roll < damageRange) {
                if (work.isHammer) {
                    damageHammer(base);
                } else {
                    damage(base, (int) Math.max(1, Math.round(max * 0.05D)));
                }
                playRepairSound(player);
                bar(player, "§c手滑了，又掉了点耐久 §8· " + durabilityText(base));
            } else {
                bar(player, "§7这一锤没修上，装备没事");
            }
        }
        work.hits += 1;
        work.rate = Math.max(0.05D, work.rate - 0.02D);
        display.update(player, base);
        if (work.hits >= plugin.settings().repairHits) {
            works.remove(player.getUniqueId());
            display.hide(player);
            give(player, base);
            player.sendMessage("§7[Chafery] 修复结束，材料没了，东西还给你。");
        }
    }

    private void infuseHit(Player player, Work work) {
        Materials.Def def = plugin.materials().byId(work.infuseMat);
        if (def == null) {
            works.remove(player.getUniqueId());
            return;
        }
        boolean success = random.nextDouble() < work.rate;
        if (success) {
            work.hits += 1;
            if (work.hits >= plugin.settings().infuseHits) {
                List<String> applied = Items.applied(plugin, work.base);
                applied.add(def.id);
                Items.setApplied(plugin, work.base, applied);
                // 【2026-12-05】玄龙之冠：记下"已扩容"，以后这件再敲它直接拒
                if (Items.CROWN_MATERIAL.equalsIgnoreCase(def.id)) {
                    Items.setInt(plugin, work.base, plugin.keys().expanded, 1);
                }
                Items.refreshGear(plugin, work.base);
                works.remove(player.getUniqueId());
                display.hide(player);
                give(player, work.base);
                player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0F, 1.4F);
                title(player, "§d§l镀上了", def.display() + " §7的属性");
                return;
            }
            bar(player, "§a附着 " + work.hits + "/" + plugin.settings().infuseHits);
            hitSound(player, work);
            return;
        }
        if (random.nextDouble() < plugin.settings().infuseFailShatter) {
            if (shatter(player, work.base)) {
                works.remove(player.getUniqueId());
                display.hide(player);
                return;
            }
        }
        bar(player, "§c这一锤没镀上，再来");
    }

    // ================================================================== 碎裂 / 耐久

    /**
     * 碎裂判定。
     *
     * @return true = 东西已经没了（调用方收尾）
     */
    /**
     * 碎裂判定：**先自动扣经验保住**，经验不够才真碎。
     *
     * @return true = 东西没了（调用方收尾）
     */
    private boolean shatter(Player player, ItemStack item) {
        // 【2026-12-05】不可损坏的物品（Unbreakable NBT）和外来装备：永远不会被敲碎。
        // 青龙套那种"无法损坏"的宝贝，如果因为一次失败就被删掉，是不可接受的。
        boolean unbreakable = false;
        try {
            unbreakable = item != null && item.getItemMeta() != null
                    && item.getItemMeta().isUnbreakable();
        } catch (Throwable ignored) {
        }
        if (unbreakable || Items.isForeign(plugin, item) || Items.keepLook(plugin, item)) {
            sound(player, Sound.BLOCK_ANVIL_LAND, 1.0F, 0.8F);
            title(player, "§e差一点", "§7这件是 §f无法损坏§7 的，不会碎");
            return false;
        }
        int need = plugin.settings().xpSaveLevels;
        if (need > 0 && player.getLevel() >= need) {
            player.setLevel(player.getLevel() - need);
            sound(player, Sound.ENTITY_ITEM_BREAK, 1.0F, 1.1F);
            title(player, "§e惊险保住", "§7自动消耗 §f" + need + " §7级经验");
            return false;
        }
        sound(player, Sound.ENTITY_ITEM_BREAK, 1.0F, 0.7F);
        breakParticles(player, item);
        title(player, "§4碎了", "§7经验不够，没能保住");
        return true;
    }

    /**
     * 这块材料是不是"做这件东西的主要材料"（基底材料）。
     *
     * <p>基底材料只能拿来修，加不了属性 —— 铁套加铁没属性、钻石甲加钻石也没属性。
     * 认不出基底的冷门物品退回配置里的 {@code repair} 静态标记，保底还能修。</p>
     */
    private boolean isBaseMaterial(ItemStack base, Materials.Def def) {
        String baseId = Items.baseMaterialId(plugin, base);
        return baseId != null ? baseId.equals(def.id) : def.repair;
    }

    private boolean isDamaged(ItemStack item) {
        // 【2026-12-05】"额外耐久"那一层也算磨损：以前只看原版 Damage，
        // 额外耐久掉光了也判成"没磨损"，于是修不了。
        int extraMax = Items.extraMax(plugin, item);
        if (extraMax > 0) {
            int extra = Items.intOf(plugin, item, plugin.keys().extra, extraMax);
            if (extra < extraMax) {
                return true;
            }
        }
        ItemMeta meta = item.getItemMeta();
        return meta instanceof Damageable && ((Damageable) meta).getDamage() > 0;
    }

    private String durabilityText(ItemStack item) {
        Material type = item.getType();
        int max = Math.max(1, type.getMaxDurability());
        ItemMeta meta = item.getItemMeta();
        int damage = meta instanceof Damageable ? ((Damageable) meta).getDamage() : 0;
        int extraMax = Items.extraMax(plugin, item);
        String extra = extraMax <= 0 ? ""
                : " §8+ §7额外 §f" + Items.intOf(plugin, item, plugin.keys().extra, 0) + "§8/§f" + extraMax;
        return "§f" + (max - damage) + "§8/§f" + max + extra;
    }

    /** 修锤子：按比例把"剩余次数"补回来。 */
    private void restoreHammer(ItemStack item) {
        int max = Math.max(1, Items.intOf(plugin, item, plugin.keys().usesMax, 1));
        int uses = Items.intOf(plugin, item, plugin.keys().uses, 0);
        int add = Math.max(1, (int) Math.round(max * plugin.settings().repairRestore));
        Items.setInt(plugin, item, plugin.keys().uses, Math.min(max, uses + add));
        Items.refreshHammer(plugin, item);
    }

    /** 修锤子失败：掉一点次数。 */
    private void damageHammer(ItemStack item) {
        int uses = Items.intOf(plugin, item, plugin.keys().uses, 0);
        Items.setInt(plugin, item, plugin.keys().uses, Math.max(0, uses - 1));
        Items.refreshHammer(plugin, item);
    }

    private void restore(ItemStack item, int amount) {
        // 先补"额外耐久"这层，再补原版耐久
        int extraMax = Items.extraMax(plugin, item);
        int extra = Items.intOf(plugin, item, plugin.keys().extra, 0);
        if (extra < extraMax) {
            int add = Math.min(amount, extraMax - extra);
            Items.setInt(plugin, item, plugin.keys().extra, extra + add);
            amount -= add;
            Items.refreshGear(plugin, item);
            if (amount <= 0) {
                return;
            }
        }
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof Damageable) {
            Damageable damageable = (Damageable) meta;
            int after = Math.max(0, damageable.getDamage() - amount);
            damageable.setDamage(after);
            item.setItemMeta(meta);
        }
        // 修回来就不再是"已损毁"：耐久没见底、额外耐久也补上了
        int maxDur = Math.max(1, item.getType().getMaxDurability());
        int now = 0;
        ItemMeta check = item.getItemMeta();
        if (check instanceof Damageable) {
            now = ((Damageable) check).getDamage();
        }
        if (now < maxDur - 1) {
            Items.setInt(plugin, item, plugin.keys().broken, 0);
        }
        Items.refreshGear(plugin, item);
    }

    private void damage(ItemStack item, int amount) {
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof Damageable) {
            Damageable damageable = (Damageable) meta;
            int max = Math.max(1, item.getType().getMaxDurability());
            // 不掉到"直接碎"的边界：留最后 1 点
            damageable.setDamage(Math.min(max - 1, damageable.getDamage() + amount));
            item.setItemMeta(meta);
        }
    }

    // ================================================================== 工具

    private double castRate(Player player) {
        return Math.max(0.05D, Math.min(0.98D,
                plugin.settings().castBaseRate + hammerBonus(plugin, player.getInventory().getItemInMainHand())));
    }

    private double hammerBonus(ChaferyPlugin plugin, ItemStack hammer) {
        if (!Items.is(plugin, hammer, Items.KIND_HAMMER)) {
            return 0.0D;
        }
        int quality = Items.intOf(plugin, hammer, plugin.keys().quality, 1);
        return plugin.settings().hammerTier(quality).bonus;
    }

    private void consume(Player player, ItemStack hand) {
        if (hand.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            player.getInventory().setItemInMainHand(hand);
        }
    }

    private void give(Player player, ItemStack item) {
        Map<Integer, ItemStack> left = player.getInventory().addItem(item);
        for (ItemStack rest : left.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rest);
        }
    }

    /** 屏幕中间（物品栏上方）的一行字。 */
    private void bar(Player player, String text) {
        player.sendActionBar(net.kyori.adventure.text.Component.text("§8[Chafery] " + text));
    }

    /** 屏幕正中的大字（铸造成功/炸炉这种大事）。 */
    private void title(Player player, String main, String sub) {
        player.showTitle(net.kyori.adventure.title.Title.title(
                net.kyori.adventure.text.Component.text(main),
                net.kyori.adventure.text.Component.text(sub),
                net.kyori.adventure.title.Title.Times.times(
                        java.time.Duration.ZERO,
                        java.time.Duration.ofMillis(900),
                        java.time.Duration.ofMillis(200))));
    }

    /** 每 tick 调一次：把当前成功率刷到物品栏上方。 */
    public void tick() {
        for (Map.Entry<UUID, Work> entry : works.entrySet()) {
            Player player = org.bukkit.Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                continue;
            }
            Work work = entry.getValue();
            String line = null;
            if ("cast".equals(work.mode)) {
                line = "§7铸造 §f" + work.hits + "/" + plugin.settings().castHits
                        + " §8· §7成功率 §a" + pct(work.rate);
            } else if ("repair".equals(work.mode)) {
                line = "§7修复 §f" + work.hits + "/" + plugin.settings().repairHits
                        + " §8· §7成功率 §a" + pct(work.rate);
            } else if ("infuse".equals(work.mode)) {
                line = "§7镀层 §f" + work.hits + "/" + plugin.settings().infuseHits
                        + " §8· §7成功率 §a" + pct(work.rate);
            } else if ("dispel".equals(work.mode)) {
                line = "§7清洗 §f" + work.hits + "/" + DISPEL_HITS
                        + " §8· §7成功率 §a" + pct(work.rate);
            }
            if (line != null) {
                player.sendActionBar(net.kyori.adventure.text.Component.text("§8[Chafery] " + line));
            }
        }
    }

    /** 碎裂粒子（和原版工具耐久耗尽碎掉时那种 ITEM_CRACK）。 */
    private void breakParticles(Player player, ItemStack item) {
        try {
            ItemStack data = item == null ? new ItemStack(org.bukkit.Material.IRON_INGOT) : item.clone();
            data.setAmount(1);
            player.getWorld().spawnParticle(org.bukkit.Particle.ITEM_CRACK,
                    player.getLocation().add(0.0D, 1.0D, 0.0D), 24, 0.3D, 0.4D, 0.3D, 0.08D, data);
        } catch (Throwable ignored) {
        }
    }
    private void sound(Player player, Sound sound, float volume, float pitch) {
        player.getWorld().playSound(player.getLocation(), sound, volume, pitch);
    }

    /**
     * 每敲一下的敲击声 —— 对齐 Quench 的手感（服主要求迁移）：
     * **在铁砧那个位置放一声** {@code BLOCK_ANVIL_LAND}，**音高随机 0.8~1.1**。
     *
     * <p>以前 Chafery 是固定音高、只放给玩家自己听，连敲几十下像复读机；
     * Quench 这套是"砧上响一声、周围都听得到、每下音高都不一样"，明显更有打击感。</p>
     */
    private void hitSound(Player player, Work work) {
        try {
            Location at = work != null && work.anvil != null
                    ? work.anvil.clone().add(0.5D, 0.9D, 0.5D)
                    : player.getLocation();

            if (at.getWorld() == null) {
                return;
            }

            at.getWorld().playSound(at, Sound.BLOCK_ANVIL_LAND, 0.8F, 0.8F + random.nextFloat() * 0.3F);
        } catch (Throwable ignored) {
        }
    }

    private void playRepairSound(Player player) {
        sound(player, Sound.BLOCK_ANVIL_LAND, 0.8F, 0.8F + random.nextFloat() * 0.3F);
    }

    private String pct(double rate) {
        return String.format("%.0f%%", rate * 100.0D);
    }

    private Work workOf(Player player, Location anvil) {
        Work work = works.get(player.getUniqueId());
        if (work == null || work.anvil == null || !sameAnvil(work.anvil, anvil)) {
            return null;
        }
        return work;
    }

    /** 换砧之前先把上一个砧上的东西还回去，避免东西消失。 */
    private Work guardAnvil(Player player, Work work, Location anvil) {
        Work existing = works.get(player.getUniqueId());
        if (existing == null) {
            return work;
        }
        if (existing.anvil != null && sameAnvil(existing.anvil, anvil)) {
            return existing;
        }
        takeBack(player, existing);
        return null;
    }

    private boolean sameAnvil(Location a, Location b) {
        return a != null && b != null && a.getWorld() != null && a.getWorld().equals(b.getWorld())
                && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY()
                && a.getBlockZ() == b.getBlockZ();
    }

    /** 玩家下线：砧上的东西还给他（在线的），免得丢。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        Work work = works.remove(event.getPlayer().getUniqueId());
        display.hide(event.getPlayer());
        if (work == null) {
            return;
        }
        List<ItemStack> out = new ArrayList<ItemStack>();
        if (work.base != null) {
            out.add(work.base);
        }
        for (Map.Entry<String, Integer> e : work.added.entrySet()) {
            ItemStack refund = refundItem(work, e.getKey(), e.getValue());
            if (refund != null) {
                out.add(refund);
            }
        }
        for (ItemStack item : out) {
            give(event.getPlayer(), item);
        }
    }

    private boolean isAnvil(Material material) {
        return material == Material.ANVIL || material == Material.CHIPPED_ANVIL
                || material == Material.DAMAGED_ANVIL;
    }

    /** 这个材质对应哪个部位（不是装备返回 null）。 */
    public static String equipmentSlot(Material material) {
        if (material == null) {
            return null;
        }
        String name = material.name();
        if (name.endsWith("_SWORD")) {
            return "sword";
        }
        if (name.endsWith("_HELMET")) {
            return "helmet";
        }
        if (name.endsWith("_CHESTPLATE")) {
            return "chestplate";
        }
        if (name.endsWith("_LEGGINGS")) {
            return "leggings";
        }
        if (name.endsWith("_BOOTS")) {
            return "boots";
        }
        return null;
    }

    /** 玩家下线 / 插件关闭时把东西还回去。 */
    public void release(Player player) {
        Work work = works.get(player.getUniqueId());
        if (work == null) {
            return;
        }
        takeBack(player, work);
    }

    /** /chafery tune 之后把砧上的东西按新参数重摆一次。 */
    public void refreshDisplay(Player player) {
        Work work = works.get(player.getUniqueId());
        if (work == null || work.anvil == null) {
            return;
        }
        ItemStack shown = work.base;
        int stack = 1;
        if (shown == null && !work.added.isEmpty()) {
            String key = work.added.keySet().iterator().next();
            String[] parts = key.split(":", 2);
            if (parts.length == 2) {
                shown = displayItem(new MaterialAddition(parts[0], parts[1]));
            }
            Integer count = work.added.get(key);
            stack = count == null ? 1 : count.intValue();
        }
        if (shown != null) {
            display.show(player, work.anvil.getBlock(), shown, work.yaw, stack);
        }
    }

    public void clear() {
        for (Work work : works.values()) {
            if (work.base != null) {
                // 离线玩家的东西放到世界会丢，直接放着不管；这里只清内存
            }
        }
        works.clear();
        display.hideAll();
    }
}
