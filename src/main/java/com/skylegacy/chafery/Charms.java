package com.skylegacy.chafery;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 护符系统（目前只有「防护护符」）。
 *
 * <p>生效条件：护符放在<b>护符槽</b>里，护符槽在玩家背包/副手即可（不用手持）。
 * 同一种护符<b>只算一个</b>（重复的第二个不生效）。</p>
 *
 * <p>防护护符的作用顺序：<b>先扣 {@link #ABSORB_CAP} 点伤害</b>，
 * 再把剩下的按原比例交给护甲和附魔 —— 也就是"最高优先级"。</p>
 */
public final class Charms implements Listener {

    /** 防护护符 id */
    public static final String GUARD = "guard";
    /** 单次最多吸收多少伤害 */
    public static final int ABSORB_CAP = 10;
    /** 满耐久 */
    public static final int MAX_USES = 10;
    /** 每多少秒恢复 1 点耐久 */
    public static final int REGEN_SECONDS = 60;

    private final ChaferyPlugin plugin;

    public Charms(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== 抵伤

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        double base = event.getDamage(EntityDamageEvent.DamageModifier.BASE);
        if (base <= 0.0D) {
            return;
        }
        double absorbed = absorb(player, base);
        if (absorbed <= 0.0D) {
            return;
        }
        double remain = Math.max(0.0D, base - absorbed);
        double ratio = remain / base;
        event.setDamage(EntityDamageEvent.DamageModifier.BASE, remain);
        // 护甲 / 附魔 / 抗性这些是在 BASE 之上加减的，按同样比例缩放，
        // 等价于"先把这 10 点吃掉，剩下的再进护甲计算"。
        for (EntityDamageEvent.DamageModifier modifier : EntityDamageEvent.DamageModifier.values()) {
            if (modifier == EntityDamageEvent.DamageModifier.BASE) {
                continue;
            }
            double value = event.getDamage(modifier);
            if (value != 0.0D) {
                event.setDamage(modifier, value * ratio);
            }
        }
        if (remain <= 0.0D) {
            event.setCancelled(true);
        }
    }

    /**
     * 让玩家身上第一个可用的防护护符吃伤害，返回实际吸收的点数。
     * 会同步把耐久写回护符槽里的那件护符。
     */
    private double absorb(Player player, double base) {
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack container = player.getInventory().getItem(slot);
            if (!Containers.isCharmSlot(plugin, container)) {
                continue;
            }
            ItemStack[] contents = Containers.read(plugin, container, Containers.CHARM_SLOT_SIZE);
            boolean changed = false;
            double taken = 0.0D;
            for (int i = 0; i < contents.length; i++) {
                ItemStack charm = contents[i];
                if (!GUARD.equals(Containers.charmId(plugin, charm))) {
                    continue;
                }
                int uses = Items.intOf(plugin, charm, plugin.keys().charmUses, 0);
                if (uses <= 0) {
                    continue;
                }
                int want = (int) Math.min(uses, Math.min(ABSORB_CAP, Math.floor(base)));
                if (want <= 0) {
                    continue;
                }
                Items.setInt(plugin, charm, plugin.keys().charmUses, uses - want);
                refreshUsesLore(charm, uses - want);
                contents[i] = charm;
                changed = true;
                taken = want;
                break;   // 同款护符只算一个
            }
            if (changed) {
                Containers.write(plugin, container, contents);
                player.getInventory().setItem(slot, container);
                player.updateInventory();
                player.getWorld().spawnParticle(org.bukkit.Particle.ELECTRIC_SPARK,
                        player.getLocation().add(0.0D, 1.0D, 0.0D), 6, 0.3D, 0.4D, 0.3D, 0.02D);
                return taken;
            }
        }
        return 0.0D;
    }

    private void refreshUsesLore(ItemStack charm, int uses) {
        // 简单起见：只改 lore 里"耐久"那一行
        org.bukkit.inventory.meta.ItemMeta meta = charm.getItemMeta();
        if (meta == null) {
            return;
        }
        List<String> lore = meta.getLore();
        if (lore == null) {
            return;
        }
        List<String> out = new ArrayList<String>(lore);
        for (int i = 0; i < out.size(); i++) {
            String line = org.bukkit.ChatColor.stripColor(out.get(i));
            if (line != null && line.startsWith("耐久 ")) {
                out.set(i, "§7耐久 §f" + uses + "§7/§f" + MAX_USES
                        + "§7：1 点耐久抵 1 点伤害");
                break;
            }
        }
        meta.setLore(out);
        charm.setItemMeta(meta);
    }

    // ================================================================== 恢复

    /** 由主循环每分钟调一次：每个防护护符 +1 耐久（上限 {@link #MAX_USES}）。 */
    public void regen() {
        for (Player player : org.bukkit.Bukkit.getOnlinePlayers()) {
            for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
                ItemStack container = player.getInventory().getItem(slot);
                if (!Containers.isCharmSlot(plugin, container)) {
                    continue;
                }
                ItemStack[] contents = Containers.read(plugin, container, Containers.CHARM_SLOT_SIZE);
                boolean changed = false;
                for (int i = 0; i < contents.length; i++) {
                    ItemStack charm = contents[i];
                    if (!GUARD.equals(Containers.charmId(plugin, charm))) {
                        continue;
                    }
                    int uses = Items.intOf(plugin, charm, plugin.keys().charmUses, 0);
                    if (uses >= MAX_USES) {
                        continue;
                    }
                    Items.setInt(plugin, charm, plugin.keys().charmUses, uses + 1);
                    refreshUsesLore(charm, uses + 1);
                    contents[i] = charm;
                    changed = true;
                }
                if (changed) {
                    Containers.write(plugin, container, contents);
                    player.getInventory().setItem(slot, container);
                    player.updateInventory();
                }
            }
        }
    }

    /** 玩家身上有几个可用的防护护符（自测/调试用）。 */
    public int countGuardCharms(Player player) {
        int count = 0;
        for (ItemStack container : player.getInventory().getContents()) {
            if (!Containers.isCharmSlot(plugin, container)) {
                continue;
            }
            for (ItemStack charm : Containers.read(plugin, container, Containers.CHARM_SLOT_SIZE)) {
                if (GUARD.equals(Containers.charmId(plugin, charm))) {
                    count++;
                }
            }
        }
        return count;
    }

    /** 造一个满耐久的防护护符（自测用，正常走铁砧配方）。 */
    public ItemStack newGuardCharm() {
        ChaferyConfig.PartDef def = plugin.settings().part(Containers.PART_GUARD_CHARM);
        if (def == null) {
            return new ItemStack(Material.GLOWSTONE_DUST);
        }
        return Items.part(plugin, def);
    }
}
