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
 * 营火烧制：拿着原版材料右键营火 → 2 秒后变成"已烧制"的材料（能上砧）。
 */
public final class CampfireHeat implements Listener {

    /** 每口火正在烧的那个材料到什么时候（毫秒时间戳）：同时只烧一个 */
    private static final java.util.Map<String, Long> BUSY = new java.util.concurrent.ConcurrentHashMap<String, Long>();

    private final ChaferyPlugin plugin;

    public CampfireHeat(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    private static String fireKey(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHeat(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getType() != Material.CAMPFIRE
                && clicked.getType() != Material.SOUL_CAMPFIRE) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            return;
        }
        if (Items.KIND_MATERIAL.equals(Items.kind(plugin, hand))) {
            event.setCancelled(true);
            player.sendMessage("§7[Chafery] 这块已经烧过了。");
            return;
        }
        Materials.Def def = plugin.materials().primaryByItem(hand.getType());
        if (def == null || !def.heated) {
            return;
        }
        // 同一口火同时只烧一个（只拦我们自己的材料，原版烤肉/烹饪完全不受影响）
        String key = fireKey(clicked);
        Long until = BUSY.get(key);
        long now = System.currentTimeMillis();
        if (until != null && until.longValue() > now) {
            event.setCancelled(true);
            player.sendMessage("§7[Chafery] 这口火正在烧别的东西，等它烧完（同时只能烧一个）。");
            return;
        }
        BUSY.put(key, Long.valueOf(now + 2200L));
        event.setCancelled(true);

        final ItemStack one = hand.clone();
        one.setAmount(1);
        if (hand.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            player.getInventory().setItemInMainHand(hand);
        }
        final Block fire = clicked;
        player.sendMessage("§7[Chafery] " + def.display() + " 放进火里了，等它烧透……");
        fire.getWorld().playSound(fire.getLocation(), Sound.BLOCK_LAVA_EXTINGUISH, 0.8F, 1.2F);

        // 和 Quench 一样：烧的时候材料就平躺在火上
        final org.bukkit.entity.ArmorStand stand = plugin.station() == null ? null
                : plugin.station().display().showTemp(fire, Items.material(plugin, def, true),
                        player.getLocation().getYaw());

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            BUSY.remove(key);
            if (stand != null && stand.isValid()) {
                stand.remove();
            }
            ItemStack heated = Items.material(plugin, def, true);
            heated.setAmount(one.getAmount());
            if (!player.isOnline()) {
                return;
            }
            player.getInventory().addItem(heated);
            player.sendMessage("§6[Chafery] §r" + def.display() + " §7烧好了，可以上砧。");
        }, 40L);
    }
}
