package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/**
 * 成品保护 + 尖刺反伤。
 *
 * <ul>
 *   <li>Chafery 铸造出来的东西<b>不会因为耐久耗尽而碎</b>：耐久见底就停在"已损毁"（不提供属性）；</li>
 *   <li>尖刺：穿着带尖刺的护甲被打时，反伤攻击者。</li>
 * </ul>
 */
public final class GearGuard implements Listener {

    private final ChaferyPlugin plugin;

    public GearGuard(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    /** 耐久耗尽不碎，转为"已损毁"。 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWear(PlayerItemDamageEvent event) {
        ItemStack item = event.getItem();
        if (!Items.is(plugin, item, Items.KIND_GEAR)) {
            return;
        }
        // 【2026-12-05】外来装备（青龙套 / 指令装备）不吃这套保护：
        // 它们有自己的体系，掉耐久就按原版规则来。
        if (Items.isForeign(plugin, item)) {
            return;
        }
        // 不可损坏（Unbreakable NBT）的东西本来就不掉耐久，别去动它
        if (item.getItemMeta() != null && item.getItemMeta().isUnbreakable()) {
            return;
        }
        if (Items.intOf(plugin, item, plugin.keys().crafted, 0) <= 0) {
            return;   // 原版物品照原版规则碎
        }
        // 额外耐久先挡：这一层没了才动原版耐久
        int extra = Items.intOf(plugin, item, plugin.keys().extra, 0);
        if (extra > 0) {
            int take = Math.min(extra, event.getDamage());
            Items.setInt(plugin, item, plugin.keys().extra, extra - take);
            Items.refreshGear(plugin, item);
            int remain = event.getDamage() - take;
            if (remain <= 0) {
                event.setCancelled(true);
                return;
            }
            event.setDamage(remain);
        }
        int max = Math.max(1, item.getType().getMaxDurability());
        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof Damageable)) {
            return;
        }
        int current = ((Damageable) meta).getDamage();
        if (current + event.getDamage() < max) {
            return;   // 这一下还碎不了，走正常的耐久
        }
        event.setCancelled(true);
        // 停在最后 1 点耐久（进度条见底），标记为已损毁
        ((Damageable) meta).setDamage(max - 1);
        item.setItemMeta(meta);
        boolean alreadyBroken = Items.intOf(plugin, item, plugin.keys().broken, 0) > 0;
        Items.setInt(plugin, item, plugin.keys().broken, 1);
        Items.refreshGear(plugin, item);
        Player player = event.getPlayer();
        player.updateInventory();
        if (!alreadyBroken) {
            player.sendMessage("§e[Chafery] 这件东西耐久见底了：不会碎，但也不再提供属性。");
            player.sendMessage("§7把它放到铁砧上 + 铁锭敲一敲就能修回来。");
        }
    }

    /** 尖刺反伤。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamaged(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Entity damager = event.getDamager();
        if (!(damager instanceof LivingEntity) || damager instanceof Player) {
            return;
        }
        Player player = (Player) event.getEntity();
        // 【2026-12-04】同一属性在多件装备上只算一份（服主要求）：
        // 以前是各件相加，头盔叠 3 层 + 胸甲叠 3 层就能左脚踩右脚，反伤直接翻四倍。
        // 现在取"单件最高"，多件穿一起不会叠加。
        double thorns = 0.0D;
        for (ItemStack armor : player.getInventory().getArmorContents()) {
            if (armor == null || armor.getType() == Material.AIR) {
                continue;
            }
            if (!Items.is(plugin, armor, Items.KIND_GEAR)) {
                continue;
            }
            thorns = Math.max(thorns, Items.doubleOf(plugin, armor, plugin.keys().thorns, 0.0D));
        }
        if (thorns <= 0.0D) {
            return;
        }
        // 不给伤害来源：给 null 源 = CUSTOM 伤害，SkySkill 那边就当成"不是玩家普攻"，
        // 不会再触发重击叠层/回血（以前给 player 当源，荆棘反伤被当成一次普攻）。
        ((LivingEntity) damager).damage(thorns);
    }

    // ================================================================== 【2026-12-05】别把零件当原版材料吃掉

    /**
     * 天外玄铁 / 合金锭 / 合金板 / 各种板的底材都是 {@code NETHERITE_INGOT}，
     * 原版铁砧（给下界合金装升级）和原版合成台（做下界合金锭）只认物品类型、不认 PDC，
     * 所以会把它们当成普通下界合金锭消耗掉。
     *
     * <p>这里只拦"原版铁砧维修 / 原版合成台"这两条路，Chafery 自己的砧上流程走 BlockInteract、不经过这两个事件。</p>
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepareAnvil(org.bukkit.event.inventory.PrepareAnvilEvent event) {
        org.bukkit.inventory.Inventory inv = event.getInventory();
        if (!(inv instanceof org.bukkit.inventory.AnvilInventory)) {
            return;
        }
        ItemStack second = inv.getItem(1);
        if (!isOurPart(second)) {
            return;
        }
        event.setResult(null);
        Player viewer = (Player) event.getView().getPlayer();
        if (viewer != null) {
            viewer.sendMessage("§c[Chafery] 这不是原版下界合金锭，不能放进原版铁砧。"
                    + "（§f" + partName(second) + "§c 请拿到锻造砧那边用）");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepareCraft(org.bukkit.event.inventory.PrepareItemCraftEvent event) {
        boolean hasPart = false;
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (isOurPart(item)) {
                hasPart = true;
                break;
            }
        }
        if (!hasPart) {
            return;
        }
        // 只有"结果会把这锭吃掉"的原版配方才拦（下界合金锭 / 下界合金锭合成块之类）
        ItemStack result = event.getInventory().getResult();
        if (result != null && result.getType() == Material.NETHERITE_INGOT) {
            event.getInventory().setResult(null);
        } else if (result != null && result.getType() == Material.NETHERITE_BLOCK) {
            event.getInventory().setResult(null);
        }
    }

    /** 是不是 Chafery 的零件（PDC kind=part）。 */
    private boolean isOurPart(ItemStack item) {
        return item != null && item.getType() != Material.AIR
                && item.hasItemMeta()
                && Items.KIND_PART.equals(Items.kind(plugin, item));
    }

    private String partName(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.getDisplayName() != null) {
            return org.bukkit.ChatColor.stripColor(meta.getDisplayName());
        }
        return item.getType().name();
    }

    // ================================================================== 【2026-12-05】超格装备自动回收

    /**
     * 属性槽新规固定 3 格（玄龙之冠 +1，剑不能扩），历史上靠下界之星 / 龙息堆到 4~5 格的
     * 存量装备会超界。这里在"进服扫背包""换手""打开容器"三个时机把它们收回到上限内，
     * 收走的材料从 <b>末尾</b> 倒着拿（先镀的留下）。
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoinSanitize(PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        // 等登录流程把背包放回来再扫
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                sanitizeAll(player.getInventory().getContents(), player, "背包");
                sanitizeAll(player.getEnderChest().getContents(), player, "末影箱");
                player.updateInventory();
            }
        }, 40L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHeldSanitize(PlayerItemHeldEvent event) {
        ItemStack item = event.getPlayer().getInventory().getItem(event.getNewSlot());
        Items.sanitize(plugin, item);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpenSanitize(org.bukkit.event.inventory.InventoryOpenEvent event) {
        // 容器里躺着的超格装备：谁开箱谁触发
        ItemStack[] contents = event.getInventory().getContents();
        if (contents == null || contents.length == 0) {
            return;
        }
        Player who = event.getPlayer() instanceof Player ? (Player) event.getPlayer() : null;
        sanitizeAll(contents, who, "容器");
    }

    private void sanitizeAll(ItemStack[] contents, Player who, String where) {
        if (contents == null) {
            return;
        }
        for (int i = 0; i < contents.length; i++) {
            List<String> taken = Items.sanitize(plugin, contents[i]);
            if (taken.isEmpty()) {
                continue;
            }
            String names = "";
            for (String id : taken) {
                Materials.Def def = plugin.materials().byId(id);
                names += (names.isEmpty() ? "" : "、") + (def == null ? id : def.display());
            }
            plugin.getLogger().info("[回收] " + (who == null ? "?" : who.getName())
                    + " 的" + where + "第 " + i + " 格装备超格，已收回：" + names);
            if (who != null) {
                who.sendMessage("§c[Chafery] §7这件装备的属性槽超出上限（现在最多 "
                        + plugin.settings().slots + " 格），已收回归还：§f" + names);
            }
        }
    }
}
