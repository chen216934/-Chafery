package com.skylegacy.chafery;

import org.bukkit.entity.ArmorStand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;

/**
 * 【2026-12-05】砧上"展示用"盔甲架的防护。
 *
 * <p>展示架里放的是物品的<b>克隆</b>。原版盔甲架右键就能把装备取下来 / 挂上去，
 * 于是玩家能把展示品直接拿走（等于复制），或者往里面塞东西导致丢失。
 * 这里把对展示架的所有交互与伤害全部拦掉。</p>
 */
public final class DisplayGuard implements Listener {

    private final ChaferyPlugin plugin;

    public DisplayGuard(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isDisplay(org.bukkit.entity.Entity entity) {
        if (!(entity instanceof ArmorStand)) {
            return false;
        }
        return entity.getPersistentDataContainer()
                .has(plugin.keys().display, org.bukkit.persistence.PersistentDataType.INTEGER);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractAt(PlayerInteractAtEntityEvent event) {
        if (isDisplay(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (isDisplay(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (isDisplay(event.getEntity())) {
            event.setCancelled(true);
        }
    }
}
