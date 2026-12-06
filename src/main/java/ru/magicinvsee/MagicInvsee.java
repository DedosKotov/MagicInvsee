package ru.magicinvsee;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class MagicInvsee extends JavaPlugin implements Listener {
    enum Kind { MAIN, HP, FOOD, XP, WARPS, ENDER, REGIONS }

    record WarpInfo(String name, boolean isPublic, String world, double x, double y, double z, String icon) { }

    record RegionInfo(String id, String world, boolean owner, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) { }

    static final class Menu implements InventoryHolder {
        final Kind kind;
        final UUID target;
        final Map<Integer, String> warps = new HashMap<>();
        final Map<Integer, RegionInfo> regions = new HashMap<>();
        Inventory inv;

        Menu(Kind kind, UUID target) {
            this.kind = kind;
            this.target = target;
        }

        void init(int size, Component title) {
            inv = Bukkit.createInventory(this, size, title);
        }

        void initHopper(Component title) {
            inv = Bukkit.createInventory(this, InventoryType.HOPPER, title);
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("invsee")).setExecutor(this);
    }

    private static Component text(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static void say(CommandSender to, String s, NamedTextColor c) {
        to.sendMessage(Component.text(s, c));
    }

    private static ItemStack icon(Material type, String name, NamedTextColor color, String... lore) {
        ItemStack item = new ItemStack(type);
        item.editMeta(meta -> {
            meta.displayName(text(name, color));
            if (lore.length > 0) {
                List<Component> lines = new ArrayList<>();
                for (String l : lore) lines.add(text(l, NamedTextColor.GRAY));
                meta.lore(lines);
            }
        });
        return item;
    }

    private static ItemStack pane() {
        ItemStack item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        item.editMeta(meta -> meta.displayName(Component.text(" ").decoration(TextDecoration.ITALIC, false)));
        return item;
    }

    private static ItemStack backButton() {
        return icon(Material.BARRIER, "Назад", NamedTextColor.RED, "Вернуться в главное меню");
    }

    // ---------- Команда ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            say(sender, "Команда только для игрока.", NamedTextColor.RED);
            return true;
        }
        if (args.length != 1) {
            say(player, "Использование: /invsee <игрок>", NamedTextColor.YELLOW);
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            say(player, "Игрок не в сети.", NamedTextColor.RED);
            return true;
        }
        openMain(player, target);
        return true;
    }

    // ---------- Главное меню ----------
    private void openMain(Player viewer, Player target) {
        Menu m = new Menu(Kind.MAIN, target.getUniqueId());
        m.init(54, Component.text("MagicInvsee"));
        fillMain(m, target);
        viewer.openInventory(m.inv);
    }

    private void fillMain(Menu m, Player t) {
        Inventory in = m.inv;
        PlayerInventory pi = t.getInventory();
        for (int i = 0; i < 27; i++) in.setItem(i, pi.getItem(i + 9));
        for (int i = 0; i < 9; i++) in.setItem(27 + i, pi.getItem(i));
        in.setItem(36, pi.getHelmet());
        in.setItem(37, pi.getChestplate());
        in.setItem(38, pi.getLeggings());
        in.setItem(39, pi.getBoots());
        in.setItem(40, pi.getItemInOffHand());
        for (int i = 41; i < 45; i++) in.setItem(i, pane());
        for (int i = 45; i < 54; i++) in.setItem(i, pane());
        in.setItem(45, icon(Material.GOLDEN_APPLE, "Уровень HP", NamedTextColor.GOLD, "Нажми, чтобы изменить здоровье"));
        in.setItem(46, icon(Material.COOKED_BEEF, "Уровень сытости", NamedTextColor.GOLD, "Нажми, чтобы изменить сытость"));
        in.setItem(48, icon(Material.BLAZE_ROD, "Варпы игрока", NamedTextColor.GOLD, "Варпы из плагина WarpMc"));
        in.setItem(50, icon(Material.ARROW, "Регионы игрока", NamedTextColor.GOLD, "Регионы из WorldGuard"));
        in.setItem(52, icon(Material.EXPERIENCE_BOTTLE, "Уровень опыта", NamedTextColor.GOLD, "Нажми, чтобы изменить опыт"));
        in.setItem(53, icon(Material.ENDER_CHEST, "Эндер-сундук", NamedTextColor.GOLD, "Содержимое эндер-сундука"));
    }

    private void syncToTarget(Menu m) {
        Player t = Bukkit.getPlayer(m.target);
        if (t == null || m.inv == null) return;
        PlayerInventory pi = t.getInventory();
        Inventory in = m.inv;
        for (int i = 0; i < 27; i++) pi.setItem(i + 9, in.getItem(i));
        for (int i = 0; i < 9; i++) pi.setItem(i, in.getItem(27 + i));
        pi.setHelmet(in.getItem(36));
        pi.setChestplate(in.getItem(37));
        pi.setLeggings(in.getItem(38));
        pi.setBoots(in.getItem(39));
        pi.setItemInOffHand(in.getItem(40) == null ? new ItemStack(Material.AIR) : in.getItem(40));
    }

    // ---------- Эндер-сундук ----------
    private void openEnder(Player viewer, Player t) {
        Menu m = new Menu(Kind.ENDER, t.getUniqueId());
        m.init(36, Component.text("MagicInvsee: эндер-сундук " + t.getName()));
        Inventory ec = t.getEnderChest();
        for (int i = 0; i < 27; i++) m.inv.setItem(i, ec.getItem(i));
        for (int i = 27; i < 35; i++) m.inv.setItem(i, pane());
        m.inv.setItem(35, backButton());
        viewer.openInventory(m.inv);
    }

    private void syncEnder(Menu m) {
        Player t = Bukkit.getPlayer(m.target);
        if (t == null || m.inv == null) return;
        Inventory ec = t.getEnderChest();
        for (int i = 0; i < 27; i++) ec.setItem(i, m.inv.getItem(i));
    }

    // ---------- Меню HP / сытость / опыт ----------
    private void openAdjust(Player viewer, Player t, Kind kind) {
        Menu m = new Menu(kind, t.getUniqueId());
        m.initHopper(Component.text("MagicInvsee: " + t.getName()));
        fillAdjust(m, t);
        viewer.openInventory(m.inv);
    }

    private void fillAdjust(Menu m, Player t) {
        Inventory in = m.inv;
        in.setItem(0, pane());
        in.setItem(4, backButton());
        int shift = getConfig().getInt("shift-multiplier", 5);
        if (m.kind == Kind.HP) {
            int step = getConfig().getInt("steps.hp", 2);
            AttributeInstance a = t.getAttribute(Attribute.MAX_HEALTH);
            double max = a == null ? 20.0 : a.getValue();
            in.setItem(1, icon(Material.LIME_DYE, "Добавить HP", NamedTextColor.GREEN,
                    "ЛКМ: +" + step, "Shift: +" + step * shift));
            in.setItem(2, icon(Material.GOLDEN_APPLE, "Уровень HP", NamedTextColor.GOLD,
                    String.format(Locale.ROOT, "Здоровье: %.1f / %.1f", t.getHealth(), max)));
            in.setItem(3, icon(Material.RED_DYE, "Понизить HP", NamedTextColor.RED,
                    "ЛКМ: -" + step, "Shift: -" + step * shift));
        } else if (m.kind == Kind.FOOD) {
            int step = getConfig().getInt("steps.food", 2);
            in.setItem(1, icon(Material.LIME_DYE, "Добавить сытость", NamedTextColor.GREEN,
                    "ЛКМ: +" + step, "Shift: +" + step * shift));
            in.setItem(2, icon(Material.COOKED_BEEF, "Уровень сытости", NamedTextColor.GOLD,
                    "Сытость: " + t.getFoodLevel() + " / 20"));
            in.setItem(3, icon(Material.RED_DYE, "Понизить сытость", NamedTextColor.RED,
                    "ЛКМ: -" + step, "Shift: -" + step * shift));
        } else {
            int step = getConfig().getInt("steps.xp", 1);
            in.setItem(1, icon(Material.LIME_DYE, "Добавить опыт", NamedTextColor.GREEN,
                    "ЛКМ: +" + step + " ур.", "Shift: +" + step * shift + " ур."));
            in.setItem(2, icon(Material.EXPERIENCE_BOTTLE, "Уровень опыта", NamedTextColor.GOLD,
                    "Уровень: " + t.getLevel(), "Всего очков: " + t.getTotalExperience()));
            in.setItem(3, icon(Material.RED_DYE, "Понизить опыт", NamedTextColor.RED,
                    "ЛКМ: -" + step + " ур.", "Shift: -" + step * shift + " ур."));
        }
    }

    private void adjust(Kind kind, Player t, int dir, int mult) {
        switch (kind) {
            case HP -> {
                AttributeInstance a = t.getAttribute(Attribute.MAX_HEALTH);
                double max = a == null ? 20.0 : a.getValue();
                double v = t.getHealth() + dir * mult * getConfig().getInt("steps.hp", 2);
                t.setHealth(Math.max(1.0, Math.min(max, v)));
            }
            case FOOD -> {
                int v = t.getFoodLevel() + dir * mult * getConfig().getInt("steps.food", 2);
                t.setFoodLevel(Math.max(0, Math.min(20, v)));
            }
            case XP -> {
                int v = t.getLevel() + dir * mult * getConfig().getInt("steps.xp", 1);
                t.setLevel(Math.max(0, v));
            }
            default -> { }
        }
    }

    // ---------- Варпы (WarpMc) ----------
    private List<WarpInfo> loadWarpMcWarps(Plugin warpMc, UUID owner) throws ReflectiveOperationException {
        Object manager = warpMc.getClass().getMethod("getWarpManager").invoke(warpMc);
        List<?> raw = (List<?>) manager.getClass().getMethod("getWarpsOfOwner", UUID.class).invoke(manager, owner);
        List<WarpInfo> result = new ArrayList<>();
        for (Object w : raw) {
            Class<?> c = w.getClass();
            String name = (String) c.getMethod("getName").invoke(w);
            Object status = c.getMethod("getStatus").invoke(w);
            boolean isPublic = status != null && status.toString().equals("PUBLIC");
            String world = (String) c.getMethod("getWorldName").invoke(w);
            double x = (double) c.getMethod("getX").invoke(w);
            double y = (double) c.getMethod("getY").invoke(w);
            double z = (double) c.getMethod("getZ").invoke(w);
            String icon = (String) c.getMethod("getIconMaterialName").invoke(w);
            result.add(new WarpInfo(name, isPublic, world, x, y, z, icon));
        }
        result.sort(Comparator.comparing(WarpInfo::name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private void openWarps(Player viewer, Player t) {
        Plugin warpMc = Bukkit.getPluginManager().getPlugin("WarpMc");
        if (warpMc == null || !warpMc.isEnabled()) {
            say(viewer, "Плагин WarpMc не установлен или отключён.", NamedTextColor.RED);
            return;
        }
        List<WarpInfo> warps;
        try {
            warps = loadWarpMcWarps(warpMc, t.getUniqueId());
        } catch (ReflectiveOperationException | ClassCastException ex) {
            getLogger().warning("Не удалось получить варпы из WarpMc: " + ex);
            say(viewer, "Не удалось получить варпы из WarpMc. Подробности в консоли.", NamedTextColor.RED);
            return;
        }

        Menu m = new Menu(Kind.WARPS, t.getUniqueId());
        m.init(54, Component.text("MagicInvsee: варпы " + t.getName()));
        int slot = 0;
        for (WarpInfo w : warps) {
            if (slot >= 45) break;
            Material mat = null;
            if (w.icon() != null && !w.icon().isBlank()) mat = Material.matchMaterial(w.icon());
            if (mat == null || mat.isAir() || !mat.isItem()) {
                mat = w.isPublic() ? Material.ENDER_PEARL : Material.ENDER_EYE;
            }
            m.warps.put(slot, w.name());
            m.inv.setItem(slot++, icon(mat, w.name(),
                    w.isPublic() ? NamedTextColor.AQUA : NamedTextColor.RED,
                    w.isPublic() ? "Публичный" : "Приватный",
                    String.format(Locale.ROOT, "%s: %.0f, %.0f, %.0f", w.world(), w.x(), w.y(), w.z()),
                    "Нажми, чтобы телепортироваться"));
        }
        if (warps.isEmpty()) m.inv.setItem(22, icon(Material.PAPER, "Варпов нет", NamedTextColor.GRAY));
        for (int i = 45; i < 53; i++) m.inv.setItem(i, pane());
        m.inv.setItem(53, backButton());
        viewer.openInventory(m.inv);
    }

    // ---------- Регионы (WorldGuard) ----------
    private static Object call(Object target, Class<?> type, String name, Object... args) throws ReflectiveOperationException {
        for (java.lang.reflect.Method m : type.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            Class<?>[] pt = m.getParameterTypes();
            boolean ok = true;
            for (int i = 0; i < pt.length; i++) {
                if (args[i] != null && !pt[i].isInstance(args[i])) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            m.setAccessible(true);
            return m.invoke(target, args);
        }
        throw new NoSuchMethodException(type.getName() + "#" + name);
    }

    private List<RegionInfo> loadRegions(Plugin wgPlugin, UUID playerId) throws ReflectiveOperationException {
        ClassLoader cl = wgPlugin.getClass().getClassLoader();
        Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard", true, cl);
        Class<?> adapter = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter", true, cl);
        Object wg = call(null, wgClass, "getInstance");
        Object platform = call(wg, wg.getClass(), "getPlatform");
        Object container = call(platform, platform.getClass(), "getRegionContainer");
        List<RegionInfo> result = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            Object weWorld = call(null, adapter, "adapt", world);
            Object manager = call(container, container.getClass(), "get", weWorld);
            if (manager == null) continue;
            Map<?, ?> regions = (Map<?, ?>) call(manager, manager.getClass(), "getRegions");
            for (Object region : regions.values()) {
                Class<?> rc = region.getClass();
                String id = (String) call(region, rc, "getId");
                if (id.equals("__global__")) continue;
                Object owners = call(region, rc, "getOwners");
                Object members = call(region, rc, "getMembers");
                boolean owner = (boolean) call(owners, owners.getClass(), "contains", playerId);
                boolean member = !owner && (boolean) call(members, members.getClass(), "contains", playerId);
                if (!owner && !member) continue;
                Object min = call(region, rc, "getMinimumPoint");
                Object max = call(region, rc, "getMaximumPoint");
                result.add(new RegionInfo(id, world.getName(), owner,
                        ((Number) call(min, min.getClass(), "getBlockX")).intValue(),
                        ((Number) call(min, min.getClass(), "getBlockY")).intValue(),
                        ((Number) call(min, min.getClass(), "getBlockZ")).intValue(),
                        ((Number) call(max, max.getClass(), "getBlockX")).intValue(),
                        ((Number) call(max, max.getClass(), "getBlockY")).intValue(),
                        ((Number) call(max, max.getClass(), "getBlockZ")).intValue()));
            }
        }
        result.sort(Comparator.comparing(RegionInfo::id, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private void openRegions(Player viewer, Player t) {
        Plugin wg = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) {
            say(viewer, "Плагин WorldGuard не установлен или отключён.", NamedTextColor.RED);
            return;
        }
        List<RegionInfo> regions;
        try {
            regions = loadRegions(wg, t.getUniqueId());
        } catch (ReflectiveOperationException | ClassCastException ex) {
            getLogger().warning("Не удалось получить регионы из WorldGuard: " + ex);
            say(viewer, "Не удалось получить регионы из WorldGuard. Подробности в консоли.", NamedTextColor.RED);
            return;
        }

        Menu m = new Menu(Kind.REGIONS, t.getUniqueId());
        m.init(54, Component.text("MagicInvsee: регионы " + t.getName()));
        int slot = 0;
        for (RegionInfo r : regions) {
            if (slot >= 45) break;
            m.regions.put(slot, r);
            m.inv.setItem(slot++, icon(r.owner() ? Material.GRASS_BLOCK : Material.DIRT, r.id(),
                    r.owner() ? NamedTextColor.GREEN : NamedTextColor.YELLOW,
                    r.owner() ? "Владелец" : "Участник",
                    "Мир: " + r.world(),
                    String.format(Locale.ROOT, "От %d, %d, %d до %d, %d, %d",
                            r.minX(), r.minY(), r.minZ(), r.maxX(), r.maxY(), r.maxZ()),
                    "Нажми, чтобы телепортироваться"));
        }
        if (regions.isEmpty()) m.inv.setItem(22, icon(Material.PAPER, "Регионов нет", NamedTextColor.GRAY));
        for (int i = 45; i < 53; i++) m.inv.setItem(i, pane());
        m.inv.setItem(53, backButton());
        viewer.openInventory(m.inv);
    }

    // ---------- События ----------
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof Menu m)) return;
        if (!(e.getWhoClicked() instanceof Player viewer)) return;
        boolean inTop = e.getClickedInventory() == top;

        if (m.kind == Kind.MAIN) {
            if (e.getClick() == ClickType.DOUBLE_CLICK) {
                e.setCancelled(true);
                return;
            }
            if (!inTop) {
                if (e.isShiftClick()) e.setCancelled(true);
                return;
            }
            int raw = e.getRawSlot();
            if (raw < 41) {
                if (!viewer.hasPermission("magicinvsee.edit")) {
                    e.setCancelled(true);
                    return;
                }
                Bukkit.getScheduler().runTask(this, () -> syncToTarget(m));
                return;
            }
            e.setCancelled(true);
            Player t = Bukkit.getPlayer(m.target);
            if (t == null) {
                viewer.closeInventory();
                say(viewer, "Игрок вышел из игры.", NamedTextColor.RED);
                return;
            }
            switch (raw) {
                case 45 -> openAdjust(viewer, t, Kind.HP);
                case 46 -> openAdjust(viewer, t, Kind.FOOD);
                case 48 -> openWarps(viewer, t);
                case 50 -> openRegions(viewer, t);
                case 52 -> openAdjust(viewer, t, Kind.XP);
                case 53 -> openEnder(viewer, t);
                default -> { }
            }
            return;
        }

        if (m.kind == Kind.ENDER) {
            if (e.getClick() == ClickType.DOUBLE_CLICK) {
                e.setCancelled(true);
                return;
            }
            if (!inTop) {
                if (e.isShiftClick()) e.setCancelled(true);
                return;
            }
            int raw = e.getRawSlot();
            if (raw < 27) {
                if (!viewer.hasPermission("magicinvsee.edit")) {
                    e.setCancelled(true);
                    return;
                }
                Bukkit.getScheduler().runTask(this, () -> syncEnder(m));
                return;
            }
            e.setCancelled(true);
            if (raw == 35) {
                Player t = Bukkit.getPlayer(m.target);
                if (t == null) {
                    viewer.closeInventory();
                    say(viewer, "Игрок вышел из игры.", NamedTextColor.RED);
                    return;
                }
                openMain(viewer, t);
            }
            return;
        }

        e.setCancelled(true);
        if (!inTop) return;
        Player t = Bukkit.getPlayer(m.target);
        if (t == null) {
            viewer.closeInventory();
            say(viewer, "Игрок вышел из игры.", NamedTextColor.RED);
            return;
        }
        int raw = e.getRawSlot();
        if (m.kind == Kind.WARPS) {
            if (raw == 53) {
                openMain(viewer, t);
            } else {
                String key = m.warps.get(raw);
                if (key != null) {
                    viewer.closeInventory();
                    Bukkit.getScheduler().runTask(this, () -> viewer.performCommand("warp " + key));
                }
            }
            return;
        }
        if (m.kind == Kind.REGIONS) {
            if (raw == 53) {
                openMain(viewer, t);
            } else {
                RegionInfo r = m.regions.get(raw);
                World w = r == null ? null : Bukkit.getWorld(r.world());
                if (r != null && w != null) {
                    double cx = (r.minX() + r.maxX() + 1) / 2.0;
                    double cz = (r.minZ() + r.maxZ() + 1) / 2.0;
                    int y = w.getHighestBlockYAt((int) Math.floor(cx), (int) Math.floor(cz)) + 1;
                    viewer.closeInventory();
                    viewer.teleport(new Location(w, cx, y, cz));
                    say(viewer, "Телепорт в регион " + r.id() + ".", NamedTextColor.GREEN);
                }
            }
            return;
        }
        if (raw == 4) {
            openMain(viewer, t);
            return;
        }
        int mult = e.isShiftClick() ? getConfig().getInt("shift-multiplier", 5) : 1;
        if (raw == 1) adjust(m.kind, t, 1, mult);
        else if (raw == 3) adjust(m.kind, t, -1, mult);
        else return;
        fillAdjust(m, t);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
        if (m.kind != Kind.MAIN && m.kind != Kind.ENDER) {
            e.setCancelled(true);
            return;
        }
        int limit = m.kind == Kind.MAIN ? 41 : 27;
        int size = m.kind == Kind.MAIN ? 54 : 36;
        boolean touchesControls = false;
        for (int raw : e.getRawSlots()) {
            if (raw >= limit && raw < size) touchesControls = true;
        }
        if (touchesControls || !e.getWhoClicked().hasPermission("magicinvsee.edit")) {
            e.setCancelled(true);
            return;
        }
        if (m.kind == Kind.MAIN) Bukkit.getScheduler().runTask(this, () -> syncToTarget(m));
        else Bukkit.getScheduler().runTask(this, () -> syncEnder(m));
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Menu m)) return;
        if (!e.getPlayer().hasPermission("magicinvsee.edit")) return;
        if (m.kind == Kind.MAIN) syncToTarget(m);
        else if (m.kind == Kind.ENDER) syncEnder(m);
    }
}
