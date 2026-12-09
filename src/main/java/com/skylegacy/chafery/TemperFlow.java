package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * 修复流程的后半段：<b>水淬</b> + <b>没淬火不许用</b>。
 *
 * <p>完整链路（服主定的）：</p>
 * <ol>
 *   <li>坏掉的剑/甲 <b>右键营火</b>烤 → temper = 1（烤过，待敲，见 {@link CampfireHeat}）；</li>
 *   <li>上砧 + 基底材料敲 → 敲完 temper = 2（敲好了，待水淬，见 {@link AnvilStation#repairHit}）；</li>
 *   <li>右键<b>炼药锅（水）</b>淬火 → temper = 0，可以用了。</li>
 * </ol>
 *
 * <p>temper = 2 的时候：穿不上（右键拦）、属性按 0 算（{@link Items#refreshGear} 里当"惰性"处理），
 * 而且水淬<b>不给词条</b> —— 淬火只是收尾，不产生任何属性。</p>
 */
public final class TemperFlow implements Listener {

    /** 正常可用 */
    public static final int NORMAL = 0;
    /** 营火烤过，等着上砧敲 */
    public static final int HEATED = 1;
    /** 敲完了，等着水淬（这期间不能用） */
    public static final int NEEDS_QUENCH = 2;

    private final ChaferyPlugin plugin;

    public TemperFlow(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    /** 右键炼药锅（有水）→ 淬火。 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onQuench(PlayerInteractEvent event) {

        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Block block = event.getClickedBlock();

        if (block == null || block.getType() != Material.WATER_CAULDRON) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();

        if (hand == null || hand.getType() == Material.AIR) {
            return;
        }

        if (!Items.is(plugin, hand, Items.KIND_GEAR)) {
            return;
        }

        if (Items.intOf(plugin, hand, plugin.keys().temper, NORMAL) != NEEDS_QUENCH) {
            return;
        }

        event.setCancelled(true);

        Items.setInt(plugin, hand, plugin.keys().temper, NORMAL);
        Items.refreshGear(plugin, hand);
        player.getInventory().setItemInMainHand(hand);

        player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1.0F, 1.4F);
        player.sendMessage("§b[Chafery] 淬火完成，这件东西可以用了。§8（水淬不给词条）");
    }

    /** 没淬火的装备：右键穿不上。 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWear(PlayerInteractEvent event) {

        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();

        if (hand == null || hand.getType() == Material.AIR) {
            return;
        }

        if (!Items.is(plugin, hand, Items.KIND_GEAR)) {
            return;
        }

        // 只有"能穿的"才管；剑/镐这种拿在手上的不算
        if (AnvilStation.equipmentSlot(hand.getType()) == null) {
            return;
        }

        if (Items.intOf(plugin, hand, plugin.keys().temper, NORMAL) != NEEDS_QUENCH) {
            return;
        }

        event.setCancelled(true);
        player.sendMessage("§c[Chafery] 这件还没淬火，穿不了。§7拿它右键 §f炼药锅（水）§7 淬一下。");
    }
}
