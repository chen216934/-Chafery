package com.skylegacy.chafery;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 便携容器：小背包 / 大背包 / 护符槽。
 *
 * <p>内容物<b>存在物品自己的 PDC 里</b>（{@code chafery:bag} 字节数组），
 * 所以丢不掉、也不会因为服务器重启丢东西；不落任何额外文件。</p>
 *
 * <p>右键（对空气或方块都行）打开；关闭时写回。</p>
 */
public final class Containers implements Listener {

    /** 小背包零件 id */
    public static final String PART_SMALL = "small_backpack";
    /** 大背包零件 id */
    public static final String PART_LARGE = "large_backpack";
    /** 护符槽零件 id */
    public static final String PART_CHARM_SLOT = "charm_slot";
    /** 防护护符零件 id */
    public static final String PART_GUARD_CHARM = "charm_guard";

    /** 小背包格数 */
    public static final int SMALL_SIZE = 27;
    /** 大背包格数 */
    public static final int LARGE_SIZE = 54;
    /** 护符槽格数 */
    public static final int CHARM_SLOT_SIZE = 27;

    private final ChaferyPlugin plugin;

    public Containers(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== 物品识别

    /** 背包格数（0 = 不是背包）。 */
    public static int bagSize(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return 0;
        }
        return Math.max(0, Items.intOf(plugin, item, plugin.keys().bagSize, 0));
    }

    /** 是不是护符槽。 */
    public static boolean isCharmSlot(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        return Items.intOf(plugin, item, plugin.keys().charmSlot, 0) > 0;
    }

    /** 是不是护符。 */
    public static boolean isCharm(ChaferyPlugin plugin, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        String id = Items.str(plugin, item, plugin.keys().charm);
        return id != null && !id.trim().isEmpty();
    }

    /** 护符 id（不是护符就是 null）。 */
    public static String charmId(ChaferyPlugin plugin, ItemStack item) {
        return isCharm(plugin, item) ? Items.str(plugin, item, plugin.keys().charm) : null;
    }

    // ================================================================== 造物品（由 Items.part 调用）

    /**
     * 给零件挂上"容器 / 护符"的行为数据。
     * 没有这一步，背包就只是个普通箱子零件。
     */
    public static void decorate(ChaferyPlugin plugin, String partId, ItemStack item) {
        if (item == null || item.getType() == Material.AIR || partId == null) {
            return;
        }
        String id = partId.toLowerCase(java.util.Locale.ROOT);
        if (PART_SMALL.equals(id)) {
            Items.setInt(plugin, item, plugin.keys().bagSize, SMALL_SIZE);
            appendLore(item, Arrays.asList(
                    "§8——— 便携储物 ———",
                    "§7右键打开 §f" + SMALL_SIZE + " §7格",
                    "§8东西存在背包里，跟着物品走"));
        } else if (PART_LARGE.equals(id)) {
            Items.setInt(plugin, item, plugin.keys().bagSize, LARGE_SIZE);
            appendLore(item, Arrays.asList(
                    "§8——— 便携储物 ———",
                    "§7右键打开 §f" + LARGE_SIZE + " §7格",
                    "§8东西存在背包里，跟着物品走"));
        } else if (PART_CHARM_SLOT.equals(id)) {
            Items.setInt(plugin, item, plugin.keys().charmSlot, 1);
            appendLore(item, Arrays.asList(
                    "§8——— 护符槽 ———",
                    "§7右键打开 §f" + CHARM_SLOT_SIZE + " §7格，§c只能放护符",
                    "§8同一个护符重复放也只算一个"));
        } else if (PART_GUARD_CHARM.equals(id)) {
            Items.setStr(plugin, item, plugin.keys().charm, Charms.GUARD);
            Items.setInt(plugin, item, plugin.keys().charmUses, Charms.MAX_USES);
            appendLore(item, Arrays.asList(
                    "§8——— 护符 ———",
                    "§7受到的伤害 §f先扣 " + Charms.ABSORB_CAP + " 点§7，再算护甲",
                    "§7耐久 §f" + Charms.MAX_USES + "§7：1 点耐久抵 1 点伤害",
                    "§7每 §f" + Charms.REGEN_SECONDS + " §7秒恢复 1 点",
                    "§8放进护符槽才生效；同款只算一个"));
        }
    }

    private static void appendLore(ItemStack item, List<String> add) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        List<String> lore = meta.getLore();
        if (lore == null) {
            lore = new ArrayList<String>();
        } else {
            lore = new ArrayList<String>(lore);
        }
        lore.add("");
        lore.addAll(add);
        meta.setLore(lore);
        item.setItemMeta(meta);
    }

    // ================================================================== 打开

    @EventHandler(priority = EventPriority.HIGH)
    public void onRightClick(PlayerInteractEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        int size = bagSize(plugin, item);
        boolean slot = isCharmSlot(plugin, item);
        if (size <= 0 && !slot) {
            return;
        }
        // 点的是铁砧就让给锻造流程（不然"小背包 → 大背包"永远放不上去）
        org.bukkit.block.Block clicked = event.getClickedBlock();
        if (clicked != null && clicked.getType().name().endsWith("_ANVIL")) {
            return;
        }
        event.setCancelled(true);
        int held = player.getInventory().getHeldItemSlot();
        open(player, held, item, size, slot);
    }

    private void open(Player player, int heldSlot, ItemStack item, int size, boolean charmSlot) {
        int slots = charmSlot ? CHARM_SLOT_SIZE : size;
        if (slots <= 0 || slots % 9 != 0) {
            return;
        }
        Holder holder = new Holder(charmSlot, heldSlot, charmSlot ? PART_CHARM_SLOT : partOf(size));
        Inventory inv = Bukkit.createInventory(holder, slots,
                charmSlot ? "护符槽" : (size == LARGE_SIZE ? "大背包" : "小背包"));
        holder.inventory = inv;
        ItemStack[] saved = read(plugin, item, slots);
        inv.setContents(saved);
        player.openInventory(inv);
    }

    private static String partOf(int size) {
        return size >= LARGE_SIZE ? PART_LARGE : PART_SMALL;
    }

    // ================================================================== 关闭：写回

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        Inventory inv = event.getInventory();
        if (!(inv.getHolder() instanceof Holder)) {
            return;
        }
        Holder holder = (Holder) inv.getHolder();
        if (!(event.getPlayer() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getPlayer();
        ItemStack source = player.getInventory().getItem(holder.slot);
        // 源物品被换走了就不要再写，避免把数据写到别的物品/复制出去
        if (!sameContainer(plugin, source, holder)) {
            return;
        }
        ItemStack[] contents = inv.getContents();
        if (holder.charmSlot) {
            contents = filterCharms(player, contents);
        }
        write(plugin, source, contents);
        player.getInventory().setItem(holder.slot, source);
        player.updateInventory();
    }

    /** 护符槽只留护符；混进来的东西还给玩家（背包满了就丢在原地）。 */
    private ItemStack[] filterCharms(Player player, ItemStack[] contents) {
        ItemStack[] out = contents.clone();
        for (int i = 0; i < out.length; i++) {
            ItemStack it = out[i];
            if (it == null || it.getType() == Material.AIR) {
                continue;
            }
            if (isCharm(plugin, it)) {
                continue;
            }
            out[i] = null;
            java.util.HashMap<Integer, ItemStack> left = player.getInventory().addItem(it);
            for (ItemStack drop : left.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
            player.sendMessage("§7[护符槽] 只能放护符，§f" + plain(it) + " §7已还给你。");
        }
        return out;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof Holder)) {
            return;
        }
        Holder holder = (Holder) top.getHolder();
        // 容器不能塞进容器（防套娃 / 防复制）
        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        boolean clickedTop = event.getClickedInventory() != null
                && event.getClickedInventory().equals(top);
        if (clickedTop && isContainer(cursor)) {
            event.setCancelled(true);
            return;
        }
        if (!clickedTop && event.isShiftClick() && isContainer(current)) {
            event.setCancelled(true);
            return;
        }
        // 护符槽：光标上不是护符就别放
        if (holder.charmSlot && clickedTop && cursor != null
                && cursor.getType() != Material.AIR && !isCharm(plugin, cursor)) {
            event.setCancelled(true);
        }
    }

    private boolean isContainer(ItemStack item) {
        return bagSize(plugin, item) > 0 || isCharmSlot(plugin, item);
    }

    private boolean sameContainer(ChaferyPlugin plugin, ItemStack item, Holder holder) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        if (holder.charmSlot) {
            return isCharmSlot(plugin, item);
        }
        return bagSize(plugin, item) > 0;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // 关服/退出时如果正好开着，Bukkit 会先发 close 事件，这里不用额外做事
    }

    /**
     * 【2026-12-05】安全网：背包/护符槽掉落在地上、快要被系统刷掉时，
     * 把里面的东西<b>倒出来</b>，别让它连同内容一起蒸发。
     *
     * <p>原版掉落物 5 分钟没人捡就消失，数据在物品里 → 内容一起没。
     * 这里在消失瞬间把内容物撒在地上（玩家至少看得见、能捡）。</p>
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDespawn(org.bukkit.event.entity.ItemDespawnEvent event) {
        ItemStack dropped = event.getEntity() == null ? null : event.getEntity().getItemStack();
        int size = bagSize(plugin, dropped);
        boolean slot = isCharmSlot(plugin, dropped);
        if (size <= 0 && !slot) {
            return;
        }
        int slots = slot ? CHARM_SLOT_SIZE : size;
        ItemStack[] contents = read(plugin, dropped, slots);
        org.bukkit.Location at = event.getEntity().getLocation();
        int spilled = 0;
        for (ItemStack it : contents) {
            if (it == null || it.getType() == Material.AIR) {
                continue;
            }
            at.getWorld().dropItemNaturally(at, it);
            spilled++;
        }
        if (spilled > 0) {
            plugin.getLogger().warning("[容器] 地上的" + (slot ? "护符槽" : "背包")
                    + "即将消失，已把里面 " + spilled + " 样东西倒出来 @ "
                    + at.getWorld().getName() + " " + at.getBlockX() + "," + at.getBlockY()
                    + "," + at.getBlockZ());
        }
    }

    // ================================================================== 序列化

    public static ItemStack[] read(ChaferyPlugin plugin, ItemStack item, int size) {
        ItemStack[] out = new ItemStack[size];
        byte[] raw = item == null ? null
                : item.getItemMeta() == null ? null
                : item.getItemMeta().getPersistentDataContainer()
                .get(plugin.keys().bag, PersistentDataType.BYTE_ARRAY);
        if (raw == null || raw.length == 0) {
            return out;
        }
        try (ByteArrayInputStream bis = new ByteArrayInputStream(raw);
             BukkitObjectInputStream ois = new BukkitObjectInputStream(bis)) {
            int n = ois.readInt();
            for (int i = 0; i < n && i < size; i++) {
                Object o = ois.readObject();
                if (o instanceof ItemStack) {
                    out[i] = (ItemStack) o;
                }
            }
        } catch (Exception ignored) {
            // 数据坏了就当空背包，不要让玩家连开都开不了
        }
        return out;
    }

    public static void write(ChaferyPlugin plugin, ItemStack item, ItemStack[] contents) {
        if (item == null || item.getType() == Material.AIR) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             BukkitObjectOutputStream oos = new BukkitObjectOutputStream(bos)) {
            oos.writeInt(contents.length);
            for (ItemStack it : contents) {
                oos.writeObject(it);
            }
            oos.flush();
            meta.getPersistentDataContainer().set(plugin.keys().bag,
                    PersistentDataType.BYTE_ARRAY, bos.toByteArray());
            item.setItemMeta(meta);
        } catch (Exception ignored) {
            // 写不进去就保持原样，至少不丢原有数据
        }
    }

    private static String plain(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.getDisplayName() != null) {
            return org.bukkit.ChatColor.stripColor(meta.getDisplayName());
        }
        return item.getType().name();
    }

    // ================================================================== Holder

    static final class Holder implements InventoryHolder {
        final boolean charmSlot;
        final int slot;
        final String part;
        Inventory inventory;

        Holder(boolean charmSlot, int slot, String part) {
            this.charmSlot = charmSlot;
            this.slot = slot;
            this.part = part;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
