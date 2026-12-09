package com.skylegacy.chafery;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Chafery —— 自由锻造（铁砧体系）。
 *
 * <p>和 Quench 的分工：Quench 是"领炉子赚钱"的玩法；Chafery 是"自己搭场地、自己造锤子、
 * 想敲什么敲什么"的通用加工体系。两者共用同一套材料思维，但数据互不干扰（PDC 命名空间不同）。</p>
 */
public final class ChaferyPlugin extends JavaPlugin implements CommandExecutor {

    private ChaferyKeys keys;
    private Materials materials;
    private ChaferyConfig settings;
    private Traits traits;
    private AnvilStation station;
    /** 【2026-12-05】护符（防护护符抵伤 / 恢复） */
    private Charms charms;
    /** 护符耐久恢复任务（每 60 秒） */
    private org.bukkit.scheduler.BukkitTask charmTask;
    /** 每秒刷新任务（重载时先取消旧的，避免叠加） */
    private org.bukkit.scheduler.BukkitTask tickTask;

    public ChaferyKeys keys() {
        return keys;
    }

    public Materials materials() {
        return materials;
    }

    public ChaferyConfig settings() {
        return settings;
    }

    /** 灵材属性表（见 {@link Traits}）。 */
    public Traits traits() {
        return traits;
    }


    public AnvilStation station() {
        return station;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        keys = new ChaferyKeys(this);
        materials = new Materials();
        settings = new ChaferyConfig();
        traits = new Traits(this);
        loadAll();

        station = new AnvilStation(this);
        Bukkit.getPluginManager().registerEvents(station, this);
        Bukkit.getPluginManager().registerEvents(new GearGuard(this), this);
        Bukkit.getPluginManager().registerEvents(new CampfireHeat(this), this);
        Bukkit.getPluginManager().registerEvents(new TemperFlow(this), this);
        Bukkit.getPluginManager().registerEvents(traits, this);
        // 【2026-12-05】便携容器（背包 / 护符槽）与护符
        Bukkit.getPluginManager().registerEvents(new Containers(this), this);
        charms = new Charms(this);
        Bukkit.getPluginManager().registerEvents(charms, this);
        Bukkit.getPluginManager().registerEvents(new DisplayGuard(this), this);

        registerHammerRecipe();
        startTickTask();
        startCharmTask();

        if (getCommand("chafery") != null) {
            getCommand("chafery").setExecutor(this);
        }

        getLogger().info("Chafery " + getDescription().getVersion() + " enabled（材料 "
                + materials.size() + " 种 · 灵材 " + traitMaterialCount() + " 种 · 属性 "
                + traits.size() + " 条 · 配方 " + settings.recipes.size()
                + " 个 · 属性槽 " + settings.slots + " 起）");
    }

    @Override
    public void onDisable() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (charmTask != null) {
            charmTask.cancel();
            charmTask = null;
        }
        if (station != null) {
            station.clear();
        }
        Bukkit.removeRecipe(new NamespacedKey(this, "chafery_hammer"));
    }

    private void loadAll() {
        reloadConfig();
        materials.load(getConfig());
        settings.load(getConfig());
        traits.load(getConfig());
        warnTierMoveSpeed();
    }

    /**
     * 档位和材料同时扣移速 → 会叠成双倍（铁套会变成单件 -4%）。
     *
     * <p>数值只认材料那一份（{@code materials.iron.effects.move_speed = -0.02}），
     * 档位那份在 {@link Items#stats} 里被忽略；这里在控制台点名，方便把老配置改干净。</p>
     */
    private void warnTierMoveSpeed() {
        for (ChaferyConfig.TierDef tier : settings.tiers.values()) {
            if (tier.moveSpeed == 0.0D) {
                continue;
            }
            Materials.Def material = materials.byId(tier.materialId);
            if (material == null || Materials.sum(material.effects, "move_speed") == 0.0D) {
                continue;
            }
            getLogger().warning("配置重复：tiers." + tier.id + ".move-speed = " + tier.moveSpeed
                    + "，而材料 " + material.id + " 本身已经扣了 "
                    + Materials.sum(material.effects, "move_speed")
                    + "，两个会叠成双倍。已只认材料那份；建议把 tiers."
                    + tier.id + ".move-speed 改成 0.0。");
        }
    }

    /** 每 20 tick（1 秒）刷一次：砧上的成功率 + 灵材属性的周期效果。 */
    private void startTickTask() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        tickTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (station != null) {
                station.tick();
            }
            if (traits != null) {
                traits.tick();
            }
        }, 20L, 20L);
    }

    /** 带属性的材料有几块。 */
    private int traitMaterialCount() {
        int count = 0;
        for (Materials.Def def : materials.all()) {
            if (def.isTrait()) {
                count++;
            }
        }
        return count;
    }

    /** 【2026-12-05】护符耐久恢复：每 60 秒给每个防护护符 +1。 */
    private void startCharmTask() {
        if (charmTask != null) {
            charmTask.cancel();
        }
        charmTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (charms != null) {
                charms.regen();
            }
        }, Charms.REGEN_SECONDS * 20L, Charms.REGEN_SECONDS * 20L);
    }

    // ================================================================== 便携容器自检（op）

    /** 找玩家身上的第一个背包所在格（没有返回 -1）。 */
    private int findBag(Player player) {
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            if (Containers.bagSize(this, player.getInventory().getItem(i)) > 0) {
                return i;
            }
        }
        return -1;
    }

    private boolean bagDebug(CommandSender sender, String sub, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§7用法: /chafery " + sub + " <玩家名> [small|large]");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage("§c找不到在线玩家：" + args[1]);
            return true;
        }
        if ("baggive".equals(sub)) {
            String which = args.length > 2 ? args[2].toLowerCase(java.util.Locale.ROOT) : "small";
            String partId = "large".equals(which) ? Containers.PART_LARGE : Containers.PART_SMALL;
            ChaferyConfig.PartDef def = settings.part(partId);
            if (def == null) {
                sender.sendMessage("§c零件没配：" + partId);
                return true;
            }
            target.getInventory().addItem(Items.part(this, def));
            sender.sendMessage("§a已给 " + target.getName() + " 发了一个"
                    + (def.name) + "（" + Containers.bagSize(this, Items.part(this, def)) + " 格）");
            return true;
        }
        int slot = findBag(target);
        if (slot < 0) {
            sender.sendMessage("§c" + target.getName() + " 身上没有背包。");
            return true;
        }
        ItemStack bag = target.getInventory().getItem(slot);
        int size = Containers.bagSize(this, bag);
        if ("bagfill".equals(sub)) {
            ItemStack[] contents = Containers.read(this, bag, size);
            contents[0] = new ItemStack(Material.DIAMOND, 5);
            contents[size - 1] = new ItemStack(Material.GOLDEN_APPLE, 2);
            Containers.write(this, bag, contents);
            target.getInventory().setItem(slot, bag);
            sender.sendMessage("§a已往 " + target.getName() + " 的背包里塞：钻石×5、金苹果×2");
            return true;
        }
        if ("bagread".equals(sub)) {
            ItemStack[] contents = Containers.read(this, bag, size);
            int used = 0;
            sender.sendMessage("§6[背包检查] §f" + target.getName() + " §7格数 §f" + size);
            for (int i = 0; i < contents.length; i++) {
                ItemStack it = contents[i];
                if (it == null || it.getType() == Material.AIR) {
                    continue;
                }
                used++;
                sender.sendMessage("§8 · §7[" + i + "] " + it.getType() + " x" + it.getAmount());
            }
            if (used == 0) {
                sender.sendMessage("§7 （空）");
            }
            return true;
        }
        if ("bagdrop".equals(sub)) {
            target.getInventory().setItem(slot, null);
            target.getWorld().dropItemNaturally(target.getLocation(), bag);
            target.updateInventory();
            sender.sendMessage("§a已把 " + target.getName() + " 的背包丢到地上。");
            return true;
        }
        return true;
    }

    /** 锤子配方：上两排铁锭 + 最下一排中间木棍。 */
    private void registerHammerRecipe() {
        NamespacedKey key = new NamespacedKey(this, "chafery_hammer");
        Bukkit.removeRecipe(key);
        ShapedRecipe recipe = new ShapedRecipe(key, Items.hammer(this, 1));
        recipe.shape("III", "III", " S ");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('S', Material.STICK);
        Bukkit.addRecipe(recipe);
    }

    /** 铁板 ×3 + 木棍 ×1 = 精钢锤（品质 2，可用次数更多、成功率衰减更慢）。 */
    private void registerPlateHammerRecipe() {
        NamespacedKey key = new NamespacedKey(this, "chafery_hammer_plates");
        Bukkit.removeRecipe(key);
        ChaferyConfig.PartDef plate = settings.part("iron_plate");
        if (plate == null) {
            return;
        }
        ItemStack plateItem = Items.part(this, plate);
        ShapedRecipe recipe = new ShapedRecipe(key, Items.hammer(this, 2));
        recipe.shape("PPP", " S ", "   ");
        recipe.setIngredient('P', new org.bukkit.inventory.RecipeChoice.ExactChoice(plateItem));
        recipe.setIngredient('S', Material.STICK);
        Bukkit.addRecipe(recipe);
    }

    // ================================================================== 命令

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(java.util.Locale.ROOT) : "";

        if ("reload".equals(sub)) {
            loadAll();
            registerHammerRecipe();
            startTickTask();
            startCharmTask();
            sender.sendMessage("§a[Chafery] 配置已重载：材料 " + materials.size()
                    + " 种（灵材 " + traitMaterialCount() + " 种）、属性 " + traits.size()
                    + " 条，配方 " + settings.recipes.size() + " 个。");
            return true;
        }

        // ---- 【2026-12-05】op 专用：便携容器自检（发/塞/看/丢）----
        if ("baggive".equals(sub) || "bagfill".equals(sub)
                || "bagread".equals(sub) || "bagdrop".equals(sub)) {
            if (!sender.hasPermission("chafery.admin")) {
                sender.sendMessage("§c[Chafery] 只有管理员能用。");
                return true;
            }
            return bagDebug(sender, sub, args);
        }

        if ("status".equals(sub) || "info".equals(sub)) {
            sender.sendMessage("§6§l[Chafery] §r§7自由锻造 v" + getDescription().getVersion());
            sender.sendMessage("§7 材料 §f" + materials.size() + " §8· §7灵材 §f" + traitMaterialCount()
                    + " §8· §7属性 §f" + traits.size()
                    + " §8· §7档位 §f" + settings.tiers.size()
                    + " §8· §7配方 §f" + settings.recipes.size()
                    + " §8· §7零件 §f" + settings.parts.size()
                    + " §8· §7成品 §f" + settings.gear.size());
            sender.sendMessage("§7 锤子 §f" + settings.hammerDefaultUses + " §7次 · 属性槽 §f"
                    + settings.slots + "§7~§f" + settings.maxSlots
                    + " §7· 修复成功率 §f" + Math.round(settings.repairSuccess * 100) + "%");
            return true;
        }

        if ("traits".equals(sub) || "trait".equals(sub)) {
            sender.sendMessage("§6§l[Chafery] §r§7灵材属性（共 " + traits.size() + " 条）");
            for (Traits.Def def : traits.all()) {
                sender.sendMessage("§8 · §7" + def.full());
            }
            if (sender instanceof Player) {
                Player player = (Player) sender;
                List<Traits.Def> active = traits.active(player);
                if (active.isEmpty()) {
                    sender.sendMessage("§7你身上没有生效的灵材属性。");
                } else {
                    List<String> bits = new ArrayList<String>();
                    for (Traits.Def def : active) {
                        int left = def.isTotem() ? traits.cooldownLeft(player, def) : 0;
                        if (left <= 0 && def.isPotion()) {
                            // 【2026-12-05】爆发型药水属性也显示 CD
                            left = traits.potionCooldownLeft(player, def);
                        }
                        bits.add(def.display() + (left > 0 ? " §c冷却 " + left + "s" : " §a就绪"));
                    }
                    sender.sendMessage("§7你身上生效：§f" + String.join(" §8| ", bits));
                }
            }
            return true;
        }

        if ("give".equals(sub)) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家能领取。");
                return true;
            }
            Player player = (Player) sender;
            String what = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "hammer";
            if ("hammer".equals(what)) {
                int quality = args.length > 2 ? parseInt(args[2], 1) : 1;
                player.getInventory().addItem(Items.hammer(this, quality));
                player.sendMessage("§a[Chafery] 拿到一把锤子（品质 " + quality + "）。");
                return true;
            }
            Materials.Def def = materials.byId(what);
            if (def == null) {
                player.sendMessage("§c没有这种材料：" + what);
                return true;
            }
            player.getInventory().addItem(Items.material(this, def, true));
            player.sendMessage("§a[Chafery] 拿到一块已烧制的 " + def.display() + "。");
            return true;
        }

        if ("tune".equals(sub)) {
            boolean sword = args.length > 1 && "sword".equalsIgnoreCase(args[1]);
            int need = sword ? 4 : 3;
            if (args.length < need) {
                sender.sendMessage("§6[Chafery] §7用法：§f/chafery tune [sword] <x|y|z|yaw|px|py|pz|cx|cz> <数值>");
                sender.sendMessage("§8不带 sword = 普通材料/盔甲 · 带 sword = 剑专用（两套参数互不影响）");
                return true;
            }
            String key = args[sword ? 2 : 1].toLowerCase(java.util.Locale.ROOT);
            String raw = args[sword ? 3 : 2];
            String path = tunePath(key, sword);
            if (path == null) {
                sender.sendMessage("§c只能是 x / y / z / yaw / px / py / pz / cx / cz");
                return true;
            }
            if (!sword && "auto".equalsIgnoreCase(raw.trim()) && "display.world-yaw".equals(path)) {
                getConfig().set(path, null);
                saveConfig();
                settings.load(getConfig());
                sender.sendMessage("§a[Chafery] 绝对朝向已取消（回到跟随玩家）。");
                return true;
            }
            double value;
            try {
                value = Double.parseDouble(raw.trim());
            } catch (Throwable t) {
                sender.sendMessage("§c要一个数字。");
                return true;
            }
            getConfig().set(path, value);
            saveConfig();
            settings.load(getConfig());
            if (sender instanceof Player) {
                station.refreshDisplay((Player) sender);
            }
            sender.sendMessage("§a[Chafery] " + path + " = §f" + value + "§a（已存盘）");
            return true;
        }

        if ("inspect".equals(sub)) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家能用。");
                return true;
            }
            Player player = (Player) sender;
            ItemStack hand = player.getInventory().getItemInMainHand();
            if (hand == null || hand.getType() == Material.AIR) {
                sender.sendMessage("§c手里没东西。");
                return true;
            }
            String slot = Items.str(this, hand, keys.slot);
            ChaferyConfig.GearDef def = settings.gear(slot);
            Items.Stats stats = Items.stats(this, hand);
            sender.sendMessage("§6[Chafery] inspect §7" + hand.getType() + " §8slot=" + slot
                    + " §8applied=" + Items.applied(this, hand));
            sender.sendMessage("§7 配置基础：伤害 " + (def == null ? "-" : def.damage)
                    + " / 护甲 " + (def == null ? "-" : def.armor)
                    + " §8| §7算出：伤害 §f" + Items.one(stats.damage)
                    + " §7护甲 §f" + Items.one(stats.armor)
                    + " §7韧性 §f" + Items.one(stats.toughness));
            sender.sendMessage("§7 原版底子：伤害 " + Items.vanillaDamage(hand.getType())
                    + " / 护甲 " + Items.vanillaArmor(hand.getType())
                    + " §8| §7额外耐久 §f" + Items.intOf(this, hand, keys.extra, 0)
                    + "§7/§f" + Items.extraMax(this, hand)
                    + " §8| 已损毁=" + Items.intOf(this, hand, keys.broken, 0));
            return true;
        }

        if ("selftest".equals(sub)) {
            selftest(sender);
            return true;
        }

        sender.sendMessage("§6[Chafery] §7用法：§f/chafery status§7 · §freload§7 · §ftraits§7 · §fgive hammer|材料id§7 · §fselftest");
        sender.sendMessage("§8摆放调参：§f/chafery tune <x|y|z|yaw|px|py|pz|cx|cz> <数值>");
        sender.sendMessage("§8玩法：营火烧料 → 右键铁砧放料 → 左键敲 → 铸成 / 修复 / 镀层");
        return true;
    }

    // ================================================================== 自测

    private int pass;
    private int fail;

    private void selftest(CommandSender sender) {
        pass = 0;
        fail = 0;
        List<String> lines = new ArrayList<String>();

        Materials.Def iron = materials.byId("iron");
        check(lines, "材料 iron 存在", iron != null);
        check(lines, "iron 伤害 +1", iron != null && Materials.sum(iron.effects, "damage") == 1.0D);
        check(lines, "材料数量 = 38（少一个说明配置里有写错的物品名）", materials.size() >= 38);
        check(lines, "原版物品能认出材料", materials.primaryByItem(Material.IRON_INGOT) != null);

        ChaferyConfig.GearDef sword = settings.gear("sword");
        check(lines, "成品 sword 配了", sword != null && sword.baseItem("iron") == Material.IRON_SWORD);
        check(lines, "锤子品质表", settings.hammerTier(1).uses == 50);

        // 材质附加次数：铁 10 / 金 10 / 钻石 50 / 合金 50，叠加在品质次数之上
        check(lines, "锤子材质附加：铁档 +10 次", settings.hammerExtraUses("iron") == 10);
        check(lines, "锤子材质附加：钻石档 +50 次", settings.hammerExtraUses("diamond") == 50);
        check(lines, "锻铁锤总次数 = 60（50 + 铁 10）", settings.hammerTotalUses(1) == 60);
        check(lines, "钻石锤总次数 = 250（200 + 钻 50）", settings.hammerTotalUses(4) == 250);
        check(lines, "合金锤总次数 = 310（260 + 合金 50）", settings.hammerTotalUses(5) == 310);

        // 【2026-12-05】属性槽扩容只剩玄龙之冠一条路，且每件只能用一次
        Materials.Def breathMat = materials.byId("dragon_breath");
        Materials.Def starMat = materials.byId("nether_star");
        check(lines, "龙息不再带 slot_bonus",
                breathMat != null && Materials.sum(breathMat.effects, "slot_bonus") == 0.0D);
        check(lines, "下界之星不再带 slot_bonus",
                starMat != null && Materials.sum(starMat.effects, "slot_bonus") == 0.0D);
        check(lines, "属性槽下限 = 3 / 上限 = 5", settings.slots == 3 && settings.maxSlots == 5);
        check(lines, "玄龙之冠已配（dragon_crown 零件）", settings.part("dragon_crown") != null);
        ChaferyConfig.RecipeDef crownRecipe = null;
        for (ChaferyConfig.RecipeDef def : settings.recipes) {
            if ("dragon_crown".equals(def.id)) {
                crownRecipe = def;
            }
        }
        check(lines, "玄龙之冠配方 = 龙头×8 + 下界之星×1",
                crownRecipe != null
                        && crownRecipe.need.get("mat:dragon_head") != null
                        && crownRecipe.need.get("mat:dragon_head").intValue() == 8
                        && crownRecipe.need.get("mat:nether_star") != null
                        && crownRecipe.need.get("mat:nether_star").intValue() == 1);

        // 属性槽扩容的**实际效果**（不是只查配置里有这行）
        ItemStack slotProbe = Items.gear(this, sword, "iron");
        Items.setApplied(this, slotProbe, java.util.Arrays.asList("iron", "dragon_breath"));
        check(lines, "属性槽：镀龙息不再扩容（上限仍是 3）", Items.slotCap(this, slotProbe) == 3);
        Items.setApplied(this, slotProbe,
                java.util.Arrays.asList("iron", "dragon_breath", "nether_star"));
        check(lines, "属性槽：龙息 + 下界之星也不再扩容（上限仍是 3）",
                Items.slotCap(this, slotProbe) == 3);
        ItemStack crownProbe = Items.gear(this, settings.gear("chestplate"), "iron");
        Items.setApplied(this, crownProbe, java.util.Arrays.asList("iron", "dragon_crown"));
        Items.setInt(this, crownProbe, keys.expanded, 1);
        check(lines, "属性槽：玄龙之冠 → 上限 4", Items.slotCap(this, crownProbe) == 4);
        check(lines, "属性槽：玄龙之冠自己不占槽", Items.slotUsed(this, crownProbe) == 0);
        Items.setApplied(this, crownProbe,
                java.util.Arrays.asList("iron", "dragon_crown", "dragon_crown"));
        check(lines, "属性槽：玄龙之冠敲两次也只 +1（上限仍是 4）",
                Items.slotCap(this, crownProbe) == 4);
        ItemStack swordProbe = Items.gear(this, sword, "iron");
        check(lines, "剑不允许扩容（isSword 认得长剑）", Items.isSword(this, swordProbe));

        // ---- 【2026-12-05】超格装备自动回收：拿线上那 3 把剑的真实数据验一遍 ----
        ItemStack overProbe = Items.gear(this, sword, "ti");
        Items.setApplied(this, overProbe, java.util.Arrays.asList(
                "ti", "nether_star", "dragon_breath", "chorus_fruit", "moonsoul",
                "enchanted_golden_apple", "heart_of_the_sea", "prismarine_shard"));
        java.util.List<String> taken = Items.sanitize(this, overProbe);
        check(lines, "回收：7 条超格 → 从末尾收回 4 条",
                taken.equals(java.util.Arrays.asList(
                        "chorus_fruit", "enchanted_golden_apple",
                        "heart_of_the_sea", "prismarine_shard")));
        check(lines, "回收：最后刚好剩 3 条",
                Items.slotUsed(this, overProbe) == 3);
        check(lines, "回收：月髓保留（敲击自带，但照样占一格）",
                Items.applied(this, overProbe).contains("moonsoul"));
        check(lines, "回收：下界之星 / 龙息保留（不再扩槽，但照样占格）",
                Items.applied(this, overProbe).contains("nether_star")
                        && Items.applied(this, overProbe).contains("dragon_breath"));
        check(lines, "回收：再收一次不动它（幂等）",
                Items.sanitize(this, overProbe).isEmpty());

        // ---- 【2026-12-05】10 套新装备 ----
        check(lines, "材质档 >= 15（原 6 + 新 10 - 天外玄铁）", settings.tiers.size() >= 15);
        String[][] newSets = {
                {"copper", "铜"}, {"stone", "石"}, {"obsidian", "黑曜石"},
                {"slime", "粘液"}, {"cactus", "仙人掌"}, {"amethyst", "紫晶"},
                {"blue_ice", "蓝冰"}, {"turtle", "海龟"}, {"flame", "烈焰"}, {"string", "蛛丝"}};
        boolean setsOk = true;
        StringBuilder setBad = new StringBuilder();
        for (String[] pair : newSets) {
            ChaferyConfig.TierDef def = settings.tier(pair[0]);
            if (def == null) {
                setsOk = false;
                setBad.append(pair[0]).append("(无档位)");
                continue;
            }
            for (String shape : new String[]{"helmet", "chestplate", "leggings", "boots", "sword", "pickaxe"}) {
                ChaferyConfig.GearDef gd = settings.gear(shape);
                if (gd == null || !gd.items.containsKey(pair[0])) {
                    setsOk = false;
                    setBad.append(pair[0]).append('.').append(shape);
                }
            }
        }
        check(lines, "10 套 × 6 形状都有外观配置 " + setBad, setsOk);
        // 铜：低于铁、但无负重
        ChaferyConfig.TierDef copper = settings.tier("copper");
        ChaferyConfig.TierDef ironTier = settings.tier("iron");
        check(lines, "铜档数值低于铁档",
                copper != null && ironTier != null
                        && copper.attackBonus < ironTier.attackBonus && copper.armorBonus < ironTier.armorBonus);
        ChaferyConfig.GearDef chestGear = settings.gear("chestplate");
        check(lines, "铜套没有负重（移速不扣）",
                chestGear != null && copper != null
                        && Math.abs(Items.stats(this, Items.gear(this, chestGear, "copper")).moveSpeed) < 0.0001D);
        // 石：锻造成功率很低
        ChaferyConfig.RecipeDef stoneHelmet = null;
        for (ChaferyConfig.RecipeDef rd : settings.recipes) {
            if ("stone_helmet".equals(rd.id)) {
                stoneHelmet = rd;
            }
        }
        check(lines, "石套锻造成功率 = 15%（很低）",
                stoneHelmet != null && Math.abs(stoneHelmet.rate - 0.15D) < 0.0001D);
        // 黑曜石：每件 -5% 移速 + 抗爆 80%
        check(lines, "黑曜石套每件 -5% 移速",
                chestGear != null && Math.abs(
                        Items.stats(this, Items.gear(this, chestGear, "obsidian")).moveSpeed + 0.05D) < 0.0001D);
        Traits.Def blast = traits.byId("blast_guard");
        check(lines, "黑曜石套 抗爆 80%",
                blast != null && Traits.KIND_BLAST_GUARD.equals(blast.kind)
                        && Math.abs(blast.value - 0.80D) < 0.0001D);
        // 轻行扣：去掉减速
        check(lines, "轻行扣是零件且配方 = 2 铁 + 1 线",
                settings.part("light_buckle") != null
                        && settings.recipes.stream().anyMatch(r -> "light_buckle".equals(r.id)
                        && r.need.containsKey("mat:iron") && r.need.containsKey("mat:string")));
        ItemStack heavy = Items.gear(this, chestGear, "obsidian");
        Items.setInt(this, heavy, keys.weightless, 1);
        Items.refreshGear(this, heavy);
        check(lines, "轻行扣：黑曜石胸甲减重后移速 = 0",
                Math.abs(Items.stats(this, heavy).moveSpeed) < 0.0001D);

        // ---- 【2026-12-05】背包 / 护符槽 / 防护护符 ----
        check(lines, "小背包零件存在", settings.part(Containers.PART_SMALL) != null);
        check(lines, "大背包零件存在", settings.part(Containers.PART_LARGE) != null);
        check(lines, "护符槽零件存在", settings.part(Containers.PART_CHARM_SLOT) != null);
        check(lines, "防护护符零件存在", settings.part(Containers.PART_GUARD_CHARM) != null);

        boolean bagRecipesOk = true;
        boolean slotRecipeOk = false;
        boolean charmRecipeOk = false;
        for (ChaferyConfig.RecipeDef rd : settings.recipes) {
            if ("small_backpack".equals(rd.id) && !rd.need.containsKey("mat:leather")) {
                bagRecipesOk = false;
            }
            if ("charm_slot".equals(rd.id)
                    && rd.need.containsKey("part:large_backpack")
                    && rd.need.containsKey("part:alloy_plate")) {
                slotRecipeOk = true;
            }
            if ("charm_guard".equals(rd.id)
                    && rd.need.containsKey("mat:glowstone_dust")
                    && rd.need.containsKey("part:alloy_ingot")) {
                charmRecipeOk = true;
            }
        }
        check(lines, "小背包配方含皮革", bagRecipesOk);
        check(lines, "护符槽配方 = 大背包 + 合金板", slotRecipeOk);
        check(lines, "防护护符配方 = 荧石粉 + 合金锭", charmRecipeOk);

        ItemStack smallBag = Items.part(this, settings.part(Containers.PART_SMALL));
        ItemStack largeBag = Items.part(this, settings.part(Containers.PART_LARGE));
        ItemStack slotItem = Items.part(this, settings.part(Containers.PART_CHARM_SLOT));
        ItemStack guard = Items.part(this, settings.part(Containers.PART_GUARD_CHARM));
        check(lines, "小背包 = 27 格", Containers.bagSize(this, smallBag) == 27);
        check(lines, "大背包 = 54 格", Containers.bagSize(this, largeBag) == 54);
        check(lines, "护符槽认得出", Containers.isCharmSlot(this, slotItem));
        check(lines, "防护护符 id = guard 且有 10 点耐久",
                Charms.GUARD.equals(Containers.charmId(this, guard))
                        && Items.intOf(this, guard, keys.charmUses, 0) == Charms.MAX_USES);
        check(lines, "防护护符外形是荧石粉",
                guard.getType() == Material.GLOWSTONE_DUST);

        // 序列化往返：放两样东西进去，存出来还能读回来
        ItemStack[] bagContent = new ItemStack[27];
        bagContent[0] = new ItemStack(Material.DIAMOND, 5);
        bagContent[26] = new ItemStack(Material.GOLDEN_APPLE, 2);
        Containers.write(this, smallBag, bagContent);
        ItemStack[] back = Containers.read(this, smallBag, 27);
        check(lines, "背包内容能存能读（序列化往返）",
                back[0] != null && back[0].getType() == Material.DIAMOND
                        && back[0].getAmount() == 5
                        && back[26] != null && back[26].getType() == Material.GOLDEN_APPLE
                        && back[26].getAmount() == 2);
        check(lines, "背包里没东西的格子读回来还是空",
                back[1] == null);

        check(lines, "修复恢复量 = 30%", Math.abs(settings.repairRestore - 0.30D) < 0.0001D);

        java.util.Map<String, Integer> need = new java.util.LinkedHashMap<String, Integer>();
        need.put("mat:iron", 2);
        need.put("mat:stick", 1);
        ChaferyConfig.RecipeDef recipe = settings.match(need);
        check(lines, "配方命中：铁剑", recipe != null && "gear".equals(recipe.kind)
                && "sword".equals(recipe.slot));

        java.util.Map<String, Integer> partial = new java.util.LinkedHashMap<String, Integer>();
        partial.put("mat:iron", 1);
        check(lines, "半成品算到一半", settings.partial(partial));

        java.util.Map<String, Integer> plate = new java.util.LinkedHashMap<String, Integer>();
        plate.put("mat:iron", 3);
        ChaferyConfig.RecipeDef plateRecipe = settings.match(plate);
        check(lines, "配方命中：铁板", plateRecipe != null && "part".equals(plateRecipe.kind));

        if (sword != null) {
            ItemStack gear = Items.gear(this, sword, "iron");
            Items.Stats stats = Items.stats(this, gear);
            check(lines, "铁剑伤害 = 9.0（基础7+锻造1+铁1）", Math.abs(stats.damage - 9.0D) < 0.0001D);
            check(lines, "铁剑额外耐久 = 50", Items.extraMax(this, gear) == 50);
            check(lines, "铁剑移速 = -2%", Math.abs(stats.moveSpeed + 0.02D) < 0.0001D);
            String name = gear.getItemMeta() == null ? "" : gear.getItemMeta().getDisplayName();
            check(lines, "铁剑名字含 铁长剑", name.contains("铁长剑"));

            List<String> applied = Items.applied(this, gear);
            applied.add("cactus");
            Items.setApplied(this, gear, applied);
            Items.refreshGear(this, gear);
            Items.Stats cactus = Items.stats(this, gear);
            check(lines, "镀仙人掌后伤害 = 11.0（再+保底1+尖刺1）", Math.abs(cactus.damage - 11.0D) < 0.0001D);
            check(lines, "镀仙人掌后尖刺 = 2.0", Math.abs(cactus.thorns - 2.0D) < 0.0001D);

            // ---- 重复材料也占槽（读数不去重、属性照叠）----
            ItemStack dupGear = Items.gear(this, sword, "iron");
            List<String> dupApplied = Items.applied(this, dupGear);
            dupApplied.add("cactus");
            dupApplied.add("cactus");
            Items.setApplied(this, dupGear, dupApplied);
            Items.refreshGear(this, dupGear);
            check(lines, "重复材料读回来不丢（基底+2 条仙人掌 = 3 条）",
                    Items.applied(this, dupGear).size() == 3);
            check(lines, "重复镀仙人掌属性叠加（尖刺 4）",
                    Math.abs(Items.stats(this, dupGear).thorns - 4.0D) < 0.0001D);
            String dupLore = dupGear.getItemMeta() == null || dupGear.getItemMeta().getLore() == null
                    ? "" : String.join("", dupGear.getItemMeta().getLore());
            check(lines, "lore 里槽位算 2/3（基底不占）", dupLore.contains("属性 2/3"));

            List<String> withTrait = Items.applied(this, gear);
            withTrait.add("magma_cream");
            Items.setApplied(this, gear, withTrait);
            Items.refreshGear(this, gear);
            List<String> traitLines = Items.traitLore(this, Items.applied(this, gear));
            check(lines, "镀灵材（岩浆膏）后算出 1 条属性", traitLines.size() == 1);
            check(lines, "属性说明写的是 抗火", !traitLines.isEmpty() && traitLines.get(0).contains("抗火"));

            Items.setInt(this, gear, keys.broken, 1);
            Items.refreshGear(this, gear);
            String brokenName = gear.getItemMeta().getDisplayName();
            check(lines, "损毁后名字带标记", brokenName.contains("已损毁"));
            check(lines, "损毁后尖刺 = 0", Items.doubleOf(this, gear, keys.thorns, 0.0D) == 0.0D);

            ItemStack hammer = Items.hammer(this, 1);
            int axeMax = Material.IRON_AXE.getMaxDurability();
            check(lines, "锻铁锤 60 下炸（250/60 ≈ 每下 4 点）", Items.lossPerHit(this, 1, axeMax) == 4);
            check(lines, "铁是基底材料（只能修）", iron != null && iron.repair);
            Materials.Def cactusDef = materials.byId("cactus");
            check(lines, "仙人掌不是基底材料（能镀）", cactusDef != null && !cactusDef.repair);
            int maxDur = Material.IRON_SWORD.getMaxDurability();
            check(lines, "修复一锤恢复 75 点（铁剑 250 的 30%）",
                    Math.round(maxDur * settings.repairRestore) == 75);
        }

        // ---- 加法原则：服主那些"超越原版"的数值不能被我们压回去 ----
        if (sword != null) {
            ItemStack custom = Items.gear(this, sword, "iron");
            org.bukkit.inventory.meta.ItemMeta cm = custom.getItemMeta();
            cm.addAttributeModifier(org.bukkit.attribute.Attribute.GENERIC_ATTACK_DAMAGE,
                    new org.bukkit.attribute.AttributeModifier(java.util.UUID.randomUUID(),
                            "other.plugin", 15.0D,
                            org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER,
                            org.bukkit.inventory.EquipmentSlot.HAND));
            custom.setItemMeta(cm);
            Items.Stats customStats = Items.stats(this, custom);
            check(lines, "别人给的 +15 伤害不被压回（15+增量3=18）",
                    Math.abs(customStats.damage - 18.0D) < 0.0001D);

            Items.refreshGear(this, custom);
            double totalDamage = 0.0D;
            boolean foreignKept = false;
            org.bukkit.inventory.meta.ItemMeta afterMeta = custom.getItemMeta();
            com.google.common.collect.Multimap<org.bukkit.attribute.Attribute,
                    org.bukkit.attribute.AttributeModifier> afterMods = afterMeta.getAttributeModifiers();
            if (afterMods != null) {
                for (org.bukkit.attribute.AttributeModifier m
                        : afterMods.get(org.bukkit.attribute.Attribute.GENERIC_ATTACK_DAMAGE)) {
                    totalDamage += m.getAmount();
                    if ("other.plugin".equals(m.getName())) {
                        foreignKept = true;
                    }
                }
            }
            check(lines, "别人的修饰符原样保留", foreignKept);
            check(lines, "刷新后最终伤害合计仍是 18", Math.abs(totalDamage - 18.0D) < 0.0001D);
        }

        // ---- 基底材料规则：基底只能修、自带属性不占槽 ----
        if (sword != null) {
            ItemStack ironSword2 = Items.gear(this, sword, "iron");
            check(lines, "基底材料认出 iron", "iron".equals(Items.baseMaterialId(this, ironSword2)));
            ItemStack rawDiamondSword = new ItemStack(Material.DIAMOND_SWORD);
            check(lines, "原版钻石剑反推出基底 diamond",
                    "diamond".equals(Items.baseMaterialId(this, rawDiamondSword)));
            String baseLore = ironSword2.getItemMeta() == null || ironSword2.getItemMeta().getLore() == null
                    ? "" : String.join("", ironSword2.getItemMeta().getLore());
            check(lines, "基底不占槽（刚铸出来是 0/3）", baseLore.contains("属性 0/3"));
            check(lines, "lore 里标了（基底）", baseLore.contains("（基底）"));
        }

        // ---- 材质档位：铁 → 钻石 +2 → 下界合金再 +2，合金 = 钻石档 ----
        if (sword != null) {
            check(lines, "档位表 >= 5 档", settings.tiers.size() >= 5);
            check(lines, "钻石剑伤害 = 13（铁 9 之上 +4）",
                    Math.abs(Items.stats(this, Items.gear(this, sword, "diamond")).damage - 13.0D) < 0.0001D);
            check(lines, "下界合金剑伤害 = 15（钻石之上 +2）",
                    Math.abs(Items.stats(this, Items.gear(this, sword, "netherite")).damage - 15.0D) < 0.0001D);
            check(lines, "合金剑伤害 = 13（和钻石一样）",
                    Math.abs(Items.stats(this, Items.gear(this, sword, "alloy")).damage - 13.0D) < 0.0001D);
            check(lines, "钻石档不扣移速",
                    Math.abs(Items.stats(this, Items.gear(this, sword, "diamond")).moveSpeed) < 0.0001D);
            check(lines, "合金更重（-4% 移速）",
                    Math.abs(Items.stats(this, Items.gear(this, sword, "alloy")).moveSpeed + 0.04D) < 0.0001D);
            check(lines, "钻石档额外耐久 = 200",
                    Items.extraMax(this, Items.gear(this, sword, "diamond")) == 200);
            check(lines, "钻石剑外观用 DIAMOND_SWORD",
                    Items.gear(this, sword, "diamond").getType() == Material.DIAMOND_SWORD);
            ChaferyConfig.GearDef chest = settings.gear("chestplate");
            check(lines, "钻石胸甲护甲 = 11（铁 7 之上 +4）",
                    chest != null && Math.abs(Items.stats(this, Items.gear(this, chest, "diamond")).armor - 11.0D) < 0.0001D);
            check(lines, "合金档已配", settings.tier("alloy") != null);
        }
        check(lines, "配方数 >= 30（五档全套）", settings.recipes.size() >= 30);
        // 【2026-12-05】锤子：6 个品质各一条配方
        int hammerRecipes = 0;
        for (ChaferyConfig.RecipeDef rd : settings.recipes) {
            if ("hammer".equals(rd.kind)) {
                hammerRecipes++;
            }
        }
        check(lines, "锤子配方 = 1 条（铁板×3 + 木棍×1）", hammerRecipes == 1);

        // 【2026-12-05】配方不能撞车：两条配方材料完全一样的话，后一条永远匹配不到
        java.util.Map<String, String> seenNeeds = new java.util.HashMap<String, String>();
        String dup = null;
        for (ChaferyConfig.RecipeDef rd : settings.recipes) {
            java.util.List<String> keys = new java.util.ArrayList<String>(rd.need.keySet());
            java.util.Collections.sort(keys);
            StringBuilder sig = new StringBuilder();
            for (String k : keys) {
                sig.append(k).append('=').append(rd.need.get(k)).append(';');
            }
            String prev = seenNeeds.put(sig.toString(), rd.id);
            if (prev != null && dup == null) {
                dup = prev + " / " + rd.id;
            }
        }
        check(lines, "配方没有重复材料表 " + (dup == null ? "" : "（重复：" + dup + "）"), dup == null);
        // 【2026-12-05】失败保护：锻级 / 修复 / 灵材 失败都要能花经验保住
        check(lines, "失败可用经验保住（xp-save-levels = " + settings.xpSaveLevels + "）",
                settings.xpSaveLevels > 0);

        // ---- 【2026-12-05 修】药水型灵材必须分清"常驻"和"爆发"，否则 CD 会失效 ----
        Traits.Def godHeal = traits.byId("god_heal");
        Traits.Def fireWardChk = traits.byId("fire_ward");
        Traits.Def regenTrait = traits.byId("regen");
        Traits.Def tideConduit = traits.byId("tide_conduit");
        check(lines, "神愈(附魔金苹果) = 爆发型（10s 时长 / 120s CD）",
                godHeal != null && !Traits.isPermanentPotion(godHeal)
                        && godHeal.durationSeconds == 10 && godHeal.intervalSeconds == 120);
        check(lines, "抗火 = 常驻型（61s 时长 / 60s 间隔）",
                fireWardChk != null && Traits.isPermanentPotion(fireWardChk));
        check(lines, "再生 = 爆发型（30s 时长 / 180s CD）",
                regenTrait != null && !Traits.isPermanentPotion(regenTrait));
        check(lines, "潮涌能量 = 常驻型（6s 时长 / 5s 间隔）",
                tideConduit != null && Traits.isPermanentPotion(tideConduit));
        // 爆发型必须满足"时长短于间隔"，否则 CD 无从谈起
        boolean burstOk = true;
        int burstCount = 0;
        for (Traits.Def def : traits.all()) {
            if (!def.isPotion()) {
                continue;
            }
            if (!Traits.isPermanentPotion(def)) {
                burstCount++;
                if (def.durationSeconds >= def.intervalSeconds || def.intervalSeconds <= 0) {
                    burstOk = false;
                }
            }
        }
        check(lines, "爆发型药水属性 " + burstCount + " 条，时长都短于间隔", burstOk && burstCount >= 5);
        // CD 判定（纯函数）：神愈 = 120s 间隔 / 10s 时长
        boolean cdOk = godHeal != null
                && Traits.shouldApplyPotion(godHeal, false, -1L)        // 第一次：给
                && !Traits.shouldApplyPotion(godHeal, false, 10L)       // 才过 10 秒：不给（这就是之前坏掉的地方）
                && !Traits.shouldApplyPotion(godHeal, false, 119L)      // 差 1 秒：不给
                && Traits.shouldApplyPotion(godHeal, false, 120L)       // 到点：给
                && !Traits.shouldApplyPotion(godHeal, true, 9999L);     // 还在生效：不给
        check(lines, "爆发型 CD 判定正确（10s/119s 不给，120s 才给）", cdOk);
        check(lines, "常驻型永远允许补（抗火）",
                fireWardChk != null && Traits.shouldApplyPotion(fireWardChk, true, 0L));

        // ---- 【2026-12-05】腐肉：赌博型（50% 再生 / 50% 饥饿，60 秒一次）----
        Traits.Def rotten = traits.byId("rotten");
        check(lines, "腐肉 = 灵材「腐化」（赌博型）",
                rotten != null && Traits.KIND_GAMBLE.equals(rotten.kind));
        check(lines, "腐化：好结果 再生 / 坏结果 饥饿",
                rotten != null
                        && org.bukkit.potion.PotionEffectType.REGENERATION.equals(rotten.effect)
                        && org.bukkit.potion.PotionEffectType.HUNGER.equals(rotten.effect2));
        check(lines, "腐化：50% / 10 秒 / CD 60 秒",
                rotten != null && Math.abs(rotten.goodChance - 0.5D) < 0.0001D
                        && rotten.durationSeconds == 10 && rotten.cooldownSeconds == 60);
        Materials.Def fleshMat = materials.byId("rotten_flesh");
        check(lines, "腐肉材料挂在「腐化」上",
                fleshMat != null && fleshMat.traits.contains("rotten"));

        // ---- 【2026-12-05】外来装备（青龙套）兼容：只去隐，不改名不改数值 ----
        ItemStack qing = new ItemStack(Material.DIAMOND_HELMET);
        ItemMeta qingMeta = qing.getItemMeta();
        qingMeta.setDisplayName("§b§l傲视青龙盔");
        qingMeta.setLore(java.util.Arrays.asList("§7傲视青龙套装", "§7属性:???"));
        qingMeta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
        qingMeta.addAttributeModifier(Attribute.GENERIC_ARMOR, new AttributeModifier(
                java.util.UUID.randomUUID(), "None", 20.0D,
                AttributeModifier.Operation.ADD_NUMBER,
                org.bukkit.inventory.EquipmentSlot.HEAD));
        qing.setItemMeta(qingMeta);
        check(lines, "认得出外来修饰符（青龙套那种 Name=None 的）",
                Items.hasForeignModifiers(this, qing));
        Items.unhideAttributes(qing);
        check(lines, "去隐：HIDE_ATTRIBUTES 被清掉",
                qing.getItemMeta() != null
                        && !qing.getItemMeta().hasItemFlag(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES));
        // 标记成外来 → refreshGear 必须一个字都不改
        Items.setInt(this, qing, keys.foreign, 1);
        Items.setStr(this, qing, keys.slot, "helmet");
        Items.setStr(this, qing, keys.kind, Items.KIND_GEAR);
        Items.refreshGear(this, qing);
        check(lines, "外来装备：名字不被覆盖",
                qing.getItemMeta() != null
                        && "§b§l傲视青龙盔".equals(qing.getItemMeta().getDisplayName()));
        double qingArmor = 0.0D;
        if (qing.getItemMeta() != null && qing.getItemMeta().getAttributeModifiers() != null) {
            for (AttributeModifier mod : qing.getItemMeta()
                    .getAttributeModifiers().get(Attribute.GENERIC_ARMOR)) {
                qingArmor += mod.getAmount();
            }
        }
        check(lines, "外来装备：护甲值不被改动（仍为 20）", Math.abs(qingArmor - 20.0D) < 0.0001D);
        check(lines, "外来装备：lore 不被重写",
                qing.getItemMeta() != null && qing.getItemMeta().getLore() != null
                        && qing.getItemMeta().getLore().size() == 2);
        // 外来装备：没有额外耐久这层
        check(lines, "外来装备：没有额外耐久（不可损坏的东西不叠这层）",
                Items.extraMax(this, qing) == 0);
        // 外来装备：灵材是"加法"——追加一个灵材后，原有护甲修饰符仍在
        Items.setApplied(this, qing, java.util.Arrays.asList("magma_cream"));
        Items.refreshGear(this, qing);
        double armorAfterInfuse = 0.0D;
        if (qing.getItemMeta() != null && qing.getItemMeta().getAttributeModifiers() != null) {
            for (AttributeModifier mod : qing.getItemMeta()
                    .getAttributeModifiers().get(Attribute.GENERIC_ARMOR)) {
                armorAfterInfuse += mod.getAmount();
            }
        }
        check(lines, "外来装备加灵材：原有护甲 20 不被覆盖", Math.abs(armorAfterInfuse - 20.0D) < 0.0001D);
        check(lines, "外来装备加灵材：灵材记在 applied 里（加法）",
                Items.applied(this, qing).contains("magma_cream"));
        check(lines, "外来装备加灵材：灵材真的生效（抗火）",
                traits.of(qing).size() == 1 && "fire_ward".equals(traits.of(qing).get(0).id));
        check(lines, "外来装备：占格从 0 算（无基底材料）",
                Items.slotUsed(this, qing) == 1);
        check(lines, "灵材 >= 26 种", traitMaterialCount() >= 26);

        // ---- 【2026-12-05】蜜脾：常驻型「生命提升」+20（等级 V，60 补 61）----
        Traits.Def honey = traits.byId("honey_guard");
        check(lines, "蜜护 = 生命提升 V（+20 上限），常驻型",
                honey != null && Traits.isPermanentPotion(honey)
                        && org.bukkit.potion.PotionEffectType.HEALTH_BOOST.equals(honey.effect)
                        && honey.amplifier == 4
                        && honey.intervalSeconds == 60 && honey.durationSeconds == 61);
        check(lines, "蜜护：只加血上限，不再回血（kind 不是 heal）",
                honey != null && !Traits.KIND_HEAL.equals(honey.kind));
        // 生命提升每级 +4 点：等级 V = amplifier 4 → +20
        check(lines, "蜜护：+4×(4+1) = 20 点生命上限",
                honey != null && (honey.amplifier + 1) * 4 == 20);

        // ---- 【2026-12-09】外来装备：能修（基底按本体材质判）、只吃灵材、不加金属 ----
        ItemStack foreignIron = new ItemStack(Material.IRON_CHESTPLATE);
        ItemMeta fiMeta = foreignIron.getItemMeta();
        fiMeta.setDisplayName("§b指令铁甲");
        fiMeta.setLore(java.util.Arrays.asList("§7别人给的", "§7属性:???"));
        foreignIron.setItemMeta(fiMeta);
        Items.setInt(this, foreignIron, keys.foreign, 1);
        Items.setStr(this, foreignIron, keys.kind, Items.KIND_GEAR);
        Items.setStr(this, foreignIron, keys.slot, "chestplate");
        check(lines, "外来铁甲：基底按本体材质判 = iron",
                "iron".equals(Items.baseMaterialId(this, foreignIron)));
        Items.setApplied(this, foreignIron, java.util.Arrays.asList("magma_cream"));
        check(lines, "外来铁甲镀灵材后：基底仍是 iron（灵材不冒充基底）",
                "iron".equals(Items.baseMaterialId(this, foreignIron)));
        check(lines, "外来铁甲：灵材照样生效（抗火）",
                traits.of(foreignIron).size() == 1
                        && "fire_ward".equals(traits.of(foreignIron).get(0).id));
        check(lines, "外来铁甲：仍然是外来（不会被当自锻件改名）",
                Items.isForeign(this, foreignIron));
        check(lines, "外来铁甲：能用基底料（铁锭）修",
                AnvilStation.foreignAccepts(this, foreignIron, materials.byId("iron")));
        check(lines, "外来铁甲：灵材照样能加",
                AnvilStation.foreignAccepts(this, foreignIron, materials.byId("magma_cream")));
        check(lines, "外来铁甲：钻石不能当属性镀上去",
                !AnvilStation.foreignAccepts(this, foreignIron, materials.byId("diamond")));

        // ---- 【2026-12-09】灵材部位分类（硬限制）+ 去魔石 + 二段跳 ----
        boolean allSlotted = true;
        for (Traits.Def def : traits.all()) {
            if (def.slot == null) {
                allSlotted = false;
            }
        }
        check(lines, "灵材全部带部位分类（" + traits.size() + " 条）",
                traits.size() >= 30 && allSlotted);
        check(lines, "分类：夜视 = 头盔", Traits.SLOT_HEAD.equals(traits.byId("night_eye").slot));
        check(lines, "分类：迅捷 = 靴子", Traits.SLOT_FEET.equals(traits.byId("swift").slot));
        check(lines, "分类：抗火 = 护腿（服主改）",
                Traits.SLOT_LEGS.equals(traits.byId("fire_ward").slot));
        check(lines, "分类：晶壁 = 护腿（服主改）",
                Traits.SLOT_LEGS.equals(traits.byId("crystal_wall").slot));
        check(lines, "分类：海洋之心两条 = 通用",
                Traits.SLOT_ANY.equals(traits.byId("tide_conduit").slot)
                        && Traits.SLOT_ANY.equals(traits.byId("tide_rain").slot));
        check(lines, "分类：二段跳 = 护腿", Traits.SLOT_LEGS.equals(traits.byId("double_jump").slot));

        Materials.Def sugar = materials.byId("sugar");
        Materials.Def amethyst = materials.byId("amethyst_shard");
        ItemStack chestProbe = Items.gear(this, settings.gear("chestplate"), "iron");
        ItemStack bootsProbe = Items.gear(this, settings.gear("boots"), "iron");
        ItemStack legsProbe = Items.gear(this, settings.gear("leggings"), "iron");
        ItemStack swordProbe2 = Items.gear(this, settings.gear("sword"), "iron");
        check(lines, "硬限制：糖（迅捷）不能镀胸甲", !station.traitFitsBase(sugar, chestProbe));
        check(lines, "硬限制：糖（迅捷）能镀靴子", station.traitFitsBase(sugar, bootsProbe));
        check(lines, "硬限制：紫水晶（晶壁）只能镀护腿",
                station.traitFitsBase(amethyst, legsProbe)
                        && !station.traitFitsBase(amethyst, chestProbe));
        check(lines, "硬限制：墨囊（隐匿 / 通用）哪都能镀",
                station.traitFitsBase(materials.byId("ink_sac"), chestProbe)
                        && station.traitFitsBase(materials.byId("ink_sac"), bootsProbe));
        check(lines, "硬限制：龙息（龙威）只能镀剑",
                station.traitFitsBase(materials.byId("dragon_breath"), swordProbe2)
                        && !station.traitFitsBase(materials.byId("dragon_breath"), chestProbe));

        check(lines, "新材料：粘液块带「二段跳」",
                materials.byId("slime_block") != null
                        && materials.byId("slime_block").traits.contains("double_jump"));
        check(lines, "二段跳 kind 正确",
                Traits.KIND_DOUBLE_JUMP.equals(traits.byId("double_jump").kind));
        check(lines, "青金石是纯配方料（no-infuse）",
                materials.byId("lapis") != null && materials.byId("lapis").noInfuse);

        check(lines, "去魔石零件存在", settings.part("dispel_stone") != null);
        ChaferyConfig.RecipeDef dispelRecipe = null;
        for (ChaferyConfig.RecipeDef def : settings.recipes) {
            if ("dispel_stone".equals(def.id)) {
                dispelRecipe = def;
            }
        }
        check(lines, "去魔石配方 = 青金石×3 + 紫水晶碎片×2",
                dispelRecipe != null
                        && dispelRecipe.need.get("mat:lapis") != null
                        && dispelRecipe.need.get("mat:lapis").intValue() == 3
                        && dispelRecipe.need.get("mat:amethyst_shard") != null
                        && dispelRecipe.need.get("mat:amethyst_shard").intValue() == 2);

        ItemStack dispelProbe = Items.gear(this, settings.gear("helmet"), "iron");
        Items.setApplied(this, dispelProbe,
                java.util.Arrays.asList("iron", "cactus", "magma_cream"));
        java.util.List<String> washed = Items.dispel(this, dispelProbe);
        check(lines, "去魔石：洗掉基底以外的 2 条，基底保留",
                washed.size() == 2 && Items.applied(this, dispelProbe).size() == 1
                        && "iron".equals(Items.applied(this, dispelProbe).get(0)));
        check(lines, "去魔石：没东西可洗时返回空表",
                Items.dispel(this, dispelProbe).isEmpty());
        ItemStack dispelForeign = new ItemStack(Material.DIAMOND_CHESTPLATE);
        Items.setStr(this, dispelForeign, keys.kind, Items.KIND_GEAR);
        Items.setInt(this, dispelForeign, keys.foreign, 1);
        Items.setApplied(this, dispelForeign,
                java.util.Arrays.asList("magma_cream", "cactus"));
        check(lines, "去魔石：外来装备全清（它没有基底）",
                Items.dispel(this, dispelForeign).size() == 2
                        && Items.applied(this, dispelForeign).isEmpty());

        // ---- 灵材属性 ----
        check(lines, "灵材属性表已加载", traits.size() >= 2);
        Materials.Def totemMat = materials.byId("totem_of_undying");
        check(lines, "不死图腾是灵材 · 属性 不死", totemMat != null && totemMat.traits.contains("undying"));
        Traits.Def undying = traits.byId("undying");
        check(lines, "属性「不死」= 图腾型 · 冷却 300 秒",
                undying != null && undying.isTotem() && undying.cooldownSeconds == 300);
        Materials.Def magmaMat = materials.byId("magma_cream");
        check(lines, "岩浆膏是灵材 · 属性 抗火", magmaMat != null && magmaMat.traits.contains("fire_ward"));
        Traits.Def fireWard = traits.byId("fire_ward");
        check(lines, "属性「抗火」= 每 60 秒给 61 秒",
                fireWard != null && fireWard.intervalSeconds == 60 && fireWard.durationSeconds == 61);

        ItemStack traitItem = magmaMat == null ? null : Items.material(this, magmaMat, true);
        String traitLoreText = traitItem == null || traitItem.getItemMeta() == null
                || traitItem.getItemMeta().getLore() == null
                ? "" : String.join("", traitItem.getItemMeta().getLore());
        check(lines, "灵材物品 lore 写明属性（抗火）", traitLoreText.contains("抗火"));
        check(lines, "灵材物品 lore 有「灵材 · 属性」小标题", traitLoreText.contains("灵材"));

        // 显示冒烟测试：真生成一个盔甲架再删掉，确认"摆出来"这条链路是通的
        org.bukkit.Location probe = null;
        if (sender instanceof Player) {
            probe = ((Player) sender).getLocation();
        } else if (!Bukkit.getWorlds().isEmpty()) {
            probe = Bukkit.getWorlds().get(0).getSpawnLocation();
        }
        if (probe != null) {
            org.bukkit.entity.ArmorStand stand = station.display().showTemp(
                    probe.getBlock(), new ItemStack(Material.IRON_SWORD), probe.getYaw());
            boolean ok = stand != null && stand.isValid();
            check(lines, "砧上显示能生成（隐形盔甲架）", ok);
            if (stand != null) {
                stand.remove();
            }
        } else {
            check(lines, "砧上显示能生成（没有世界可测）", false);
        }

        for (String line : lines) {
            sender.sendMessage(line);
        }
        getLogger().info("SELFTEST DONE pass=" + pass + " fail=" + fail);
    }

    private void check(List<String> lines, String name, boolean ok) {
        if (ok) {
            pass++;
        } else {
            fail++;
        }
        lines.add("§7[自测] " + (ok ? "§aPASS " : "§cFAIL ") + "§f" + name);
    }

    /** 调参键 -> config 路径（sword=true 时写 display.slots.sword.*）。 */
    private static String tunePath(String key, boolean sword) {
        String prefix = sword ? "display.slots.sword." : "display.";
        switch (key) {
            case "x": return prefix + "x";
            case "y": return prefix + "y";
            case "z": return prefix + "z";
            case "yaw": return prefix + "yaw";
            case "px": return prefix + "pose-x";
            case "py": return prefix + "pose-y";
            case "pz": return prefix + "pose-z";
            case "cx": return prefix + "center-x";
            case "cz": return prefix + "center-z";
            case "ayaw": return sword ? null : "display.anvil-yaw-offset";
            case "wyaw": return sword ? null : "display.world-yaw";
            case "wx": return sword ? null : "display.world-x";
            case "wy": return sword ? null : "display.world-y";
            case "wz": return sword ? null : "display.world-z";
            default: return null;
        }
    }

    private static int parseInt(String value, int def) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }
}
