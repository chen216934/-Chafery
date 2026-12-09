package com.skylegacy.chafery;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 砧上 / 火上的视觉摆放：仅使用 1.20.1 原生隐形盔甲架。
 *
 * <p>所有工件统一放在右手中，只有右臂参与姿态变换；实体 yaw 负责水平朝向，
 * pose-x/y/z 负责手臂姿态，x/y/z 与 center-x/z 负责位置校准。
 * 不再用实体 pitch 或身体/头部/左臂叠加旋转，避免多个旋转中心互相干扰。</p>
 */
public final class Display {

    private static final double SHOULDER = 1.375D;
    public static final double CAMPFIRE_TOP = 0.4375D;
    public static final double BLOCK_TOP = 1.0D;

    private final ChaferyPlugin plugin;
    private final Map<UUID, java.util.List<ArmorStand>> stands = new HashMap<UUID, java.util.List<ArmorStand>>();

    public Display(ChaferyPlugin plugin) {
        this.plugin = plugin;
    }

    // ================================================================== 对外

    public void show(Player player, Block block, ItemStack item, float baseYaw) {
        show(player, block, item, baseYaw, 1);
    }

    /**
     * @param stack 砧上这一类材料累计放了几件：>=2 时整体抬高 0.1（不逐件累加）
     */
    public void show(Player player, Block block, ItemStack item, float baseYaw, int stack) {
        hide(player);
        float base = displayBase(player, block, baseYaw);
        int count = Math.max(1, Math.min(10, stack));
        java.util.List<ArmorStand> list = new java.util.ArrayList<ArmorStand>();
        for (int i = 0; i < count; i++) {
            ArmorStand stand = spawn(block, restY(block), base, item, i * 0.05D);
            if (stand != null) {
                list.add(stand);
            }
        }
        stands.put(player.getUniqueId(), list);
    }

    /** 工件数据变了（耐久、属性…）：重新穿一遍。 */
    public void update(Player player, ItemStack item) {
        java.util.List<ArmorStand> list = stands.get(player.getUniqueId());
        if (list == null || list.isEmpty()) {
            return;
        }
        // 只刷最底层（底座本体）；上面的材料不能跟着变，否则修剑时铁锭会变成第二把剑
        ArmorStand base = list.get(0);
        if (base != null && base.isValid()) {
            equip(base, item);
        }
    }

    /** 分层显示：第一个在最下面，之后每件 +0.1（底座剑/甲 + 上面放的材料）。 */
    public void showLayered(Player player, Block block, java.util.List<ItemStack> items, float baseYaw) {
        hide(player);
        if (items == null || items.isEmpty()) {
            return;
        }
        float base = displayBase(player, block, baseYaw);
        java.util.List<ArmorStand> list = new java.util.ArrayList<ArmorStand>();
        int index = 0;
        for (ItemStack item : items) {
            if (item == null || item.getType() == Material.AIR) {
                continue;
            }
            ArmorStand stand = spawn(block, restY(block), base, item, index * 0.05D);
            if (stand != null) {
                list.add(stand);
            }
            index++;
            // 【2026-12-05 修】这里原来写死 3，导致砧上最多只摆 3 件材料
            // （做背包要 2 皮革 + 1 线 + 1 铁共 4 件，第 4 件就看不见了）。
            // 和 AnvilStation 那边保持一致：最多 10 层。
            if (index >= 10) {
                break;
            }
        }
        if (!list.isEmpty()) {
            stands.put(player.getUniqueId(), list);
        }
    }

    public void hide(Player player) {
        java.util.List<ArmorStand> list = stands.remove(player.getUniqueId());
        if (list != null) {
            for (ArmorStand stand : list) {
                remove(stand);
            }
        }
    }

    public ArmorStand showTemp(Block block, ItemStack item, float baseYaw) {
        return spawn(block, restY(block), baseYaw, item, 0.0D);
    }

    public void hideAll() {
        for (java.util.List<ArmorStand> list : stands.values()) {
            for (ArmorStand stand : list) {
                remove(stand);
            }
        }
        stands.clear();
    }

    // ================================================================== 内部

    private ArmorStand spawn(Block block, double restY, float baseYaw, ItemStack item, double lift) {
        if (block == null || block.getWorld() == null) {
            return null;
        }

        // 分类展示：剑用 slots.sword 那套（Quench 风格，绕自身中心补偿），
        // 普通材料 / 盔甲用 display 默认那套。两套参数互不影响。
        final ChaferyConfig.DisplayParams params = plugin.settings().displayFor(isSword(item) ? "sword" : "default");
        try {
            // 【基准】以铁砧自身的朝向为准（不跟玩家站位走）：
            // 砧朝北→基准 180，朝南→0，朝东→270，朝西→90；营火等非朝向方块才退回玩家朝向
            Location at = standLocation(block, restY, baseYaw, params, lift, !isSword(item));
            final ItemStack show = item == null ? new ItemStack(Material.AIR) : item.clone();
            show.setAmount(1);
            return block.getWorld().spawn(at, ArmorStand.class, stand -> {
                stand.setVisible(false);
                stand.setMarker(false);
                stand.setGravity(false);
                stand.setInvulnerable(true);
                stand.setSilent(true);
                stand.setBasePlate(false);
                stand.setArms(true);
                stand.setSmall(false);
                stand.setPersistent(false);
                // 【2026-12-05】打标记：展示架不许右键交互（里面是克隆物品，能被拿走 = 复制）
                stand.getPersistentDataContainer().set(plugin.keys().display,
                        org.bukkit.persistence.PersistentDataType.INTEGER, 1);

                // 只旋转真正承载物品的右臂。
                // 旧实现把 pitch 同时加到实体 pitch、身体、头部、左臂和右臂，
                // 产生多个不同旋转中心；现在姿态只由 pose-x/y/z 决定。
                stand.setRightArmPose(new EulerAngle(
                        Math.toRadians(d(params.poseX, 90.0D)),
                        Math.toRadians(d(params.poseY, 0.0D)),
                        Math.toRadians(d(params.poseZ, 90.0D))));
                equip(stand, show);
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("摆放显示失败: " + t.getMessage());
            return null;
        }
    }

    /** 所有工件都作为手持物品显示，避免穿戴槽带来的另一套模型坐标。 */
    private static void equip(ArmorStand stand, ItemStack item) {
        try {
            if (stand.getEquipment() == null) {
                return;
            }
            ItemStack copy = item == null ? new ItemStack(Material.AIR) : item.clone();
            copy.setAmount(1);
            stand.getEquipment().setItemInMainHand(new ItemStack(Material.AIR));
            stand.getEquipment().setHelmet(null);
            stand.getEquipment().setChestplate(null);
            stand.getEquipment().setLeggings(null);
            stand.getEquipment().setBoots(null);
            // 统一作为手持物品展示；盔甲不进入穿戴槽。
            stand.getEquipment().setItemInMainHand(copy);
        } catch (Throwable ignored) {
        }
    }

    private static void remove(ArmorStand stand) {
        try {
            if (stand != null && stand.isValid()) {
                stand.remove();
            }
        } catch (Throwable ignored) {
        }
    }

    private static double restY(Block block) {
        Material type = block.getType();
        if (type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE) {
            return CAMPFIRE_TOP;
        }
        return BLOCK_TOP;
    }

    private Location standLocation(Block block, double restY, float baseYaw,
                                   ChaferyConfig.DisplayParams p, double lift, boolean snapToCardinal) {
        // 绝对朝向优先：设了 display.world-yaw 就不再跟着玩家站位转
        Double absolute = plugin.settings().worldYaw;
        double yaw = absolute != null ? absolute.doubleValue()
                : baseYaw + d(p.yaw, 150.0D) + 180.0D;
        // 【服主要求】只有材料/盔甲吸附到东/南/西/北四个角度；剑绝对不吸附（服主锁死）。
        if (snapToCardinal) {
            yaw = Math.round(yaw / 90.0D) * 90.0D;
        }
        double rad = Math.toRadians(yaw);

        double cx = d(p.centerX, -0.68D);
        double cz = d(p.centerZ, -0.49D);
        double rotX = cx * Math.cos(rad) - cz * Math.sin(rad);
        double rotZ = cx * Math.sin(rad) + cz * Math.cos(rad);

        double ox = d(p.x, 0.10D);
        double oz = d(p.z, 0.0D);
        double offX = ox * Math.cos(rad) - oz * Math.sin(rad);
        double offZ = ox * Math.sin(rad) + oz * Math.cos(rad);

        Location base = block.getLocation();
        double x = base.getX() + 0.5D + offX - rotX + plugin.settings().worldX;
        double y = base.getY() + restY - SHOULDER + d(p.y, 0.0D) + plugin.settings().worldY + lift;
        double z = base.getZ() + 0.5D + offZ - rotZ + plugin.settings().worldZ;

        Location at = new Location(block.getWorld(), x, y, z);
        at.setYaw((float) yaw);
        return at;
    }

    /**
     * 展示基准朝向：**只认铁砧的长轴**，因此每台砧只有两个朝向（前后），不会出现"四面八方"。
     *
     * <ul>
     *   <li>砧朝南/朝北 → 长轴沿 X，基准 90°；</li>
     *   <li>砧朝东/朝西 → 长轴沿 Z，基准 0°；</li>
     *   <li>玩家站在长轴的哪一侧，只决定翻不翻 180°。</li>
     * </ul>
     */
    /*
     * ============================================================
     *  ⚠️⚠️⚠️  死规定：下面这些朝向 / 偏移参数是服主一格一格试出来的  ⚠️⚠️⚠️
     *  要是敢乱碰这些参数，我就把你这条大肥鱼的鱼子酱挤出来。
     *  想改必须服主亲口说"改", 并且在游戏里用 tune 验证过再落代码。
     * ============================================================
     */    private float displayBase(Player player, Block block, float fallback) {
        // B：营火等不是铁砧的方块，优先找 4 格内最近的铁砧，按砧的长轴定朝向；
        // C：附近没有砧，就把玩家朝向吸附到最近的 90°，同样只取前后两态。
        Block ref = isAnvilBlock(block) ? block : nearestAnvil(block, 4);
        try {
            double axisYaw;
            double delta;
            if (ref != null && ref.getBlockData() instanceof org.bukkit.block.data.Directional) {
                org.bukkit.block.BlockFace face =
                        ((org.bukkit.block.data.Directional) ref.getBlockData()).getFacing();
                boolean alongX = face == org.bukkit.block.BlockFace.NORTH
                        || face == org.bukkit.block.BlockFace.SOUTH;
                axisYaw = alongX ? 270.0D : 0.0D;
                delta = alongX
                        ? player.getLocation().getX() - (ref.getX() + 0.5D)
                        : player.getLocation().getZ() - (ref.getZ() + 0.5D);
            } else {
                double rad = Math.toRadians(Math.round(player.getLocation().getYaw() / 90.0D) * 90.0D);
                boolean alongX = Math.abs(Math.cos(rad)) > Math.abs(Math.sin(rad));
                axisYaw = alongX ? 270.0D : 0.0D;
                delta = alongX ? -Math.sin(rad) : Math.cos(rad);
            }
            if (delta < 0.0D) {
                axisYaw += 180.0D;
            }
            return (float) (axisYaw + plugin.settings().anvilYawOffset);
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static boolean isAnvilBlock(Block block) {
        Material type = block == null ? null : block.getType();
        return type == Material.ANVIL || type == Material.CHIPPED_ANVIL || type == Material.DAMAGED_ANVIL;
    }

    /** 附近最近的铁砧（水平 4 格内，优先同一高度）。 */
    private static Block nearestAnvil(Block block, int radius) {
        Block best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    Block candidate = block.getRelative(dx, dy, dz);
                    if (!isAnvilBlock(candidate)) {
                        continue;
                    }
                    double dist = dx * dx + dz * dz + dy * dy * 4.0D;
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }    /** 是不是剑类（剑走独立的一套展示参数）。 */
    private static boolean isSword(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        if (item.getType().name().endsWith("_SWORD")) {
            return true;
        }
        // 木棍也用剑那套展示参数（服主要求），但不影响剑自身的参数
        String mat = com.skylegacy.chafery.Items.str(null, item,
                org.bukkit.NamespacedKey.fromString("chafery:mat"));
        return "stick".equals(mat);
    }

    private static double d(Double value, double def) {
        return value == null ? def : value.doubleValue();
    }
}
