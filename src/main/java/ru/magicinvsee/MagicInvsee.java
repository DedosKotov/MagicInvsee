package ru.magicinvsee;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import java.io.IOException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class MagicInvsee extends JavaPlugin implements Listener {
    enum Kind { MAIN, HP, FOOD, XP, WARPS, ENDER, REGIONS }

    record WarpInfo(String name, boolean isPublic, String world, double x, double y, double z, String icon) { }

    record RegionInfo(String id, String world, boolean owner, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) { }

    static final class Menu implements InventoryHolder {
        final Kind kind;
        final UUID target;
        /** Цель для правок: игрок в сети или оффлайн-игрок с файлом той же версии. Null в режиме только просмотра. */
        final Target subject;
        OfflineReader.Snapshot snapshot;
        String name;
        final Map<Integer, String> warps = new HashMap<>();
        final Map<Integer, RegionInfo> regions = new HashMap<>();
        Inventory inv;

        Menu(Kind kind, UUID target) {
            this.kind = kind;
            this.target = target;
            this.subject = null;
        }

        Menu(Kind kind, Target subject) {
            this.kind = kind;
            this.target = subject.id();
            this.subject = subject;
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
        if (pending.containsKey(player.getUniqueId())) {
            say(player, "Дождитесь загрузки предыдущего инвентаря.", NamedTextColor.YELLOW);
            return true;
        }
        if (!cursorFree(player)) return true;
        String name = args[0];
        OfflinePlayer target = name.isBlank() ? null : Bukkit.getOfflinePlayerIfCached(name);
        if (target == null && name.length() == 36) {
            try {
                target = Bukkit.getOfflinePlayer(UUID.fromString(name));
            } catch (IllegalArgumentException ignored) {
                // Invalid UUID, report as unknown below.
            }
        }
        if (target == null && !Bukkit.getOnlineMode() && name.matches("[a-zA-Z0-9_]{1,16}")) {
            target = Bukkit.getOfflinePlayer(UUID.nameUUIDFromBytes(
                    ("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        if (target == null) {
            say(player, "Игрок не найден в кэше сервера. Укажите UUID.", NamedTextColor.RED);
        } else if (target.getPlayer() != null) {
            openMain(player, Target.online(target.getPlayer()));
        } else {
            loadOffline(player, target, name);
        }
        return true;
    }

    private final Map<UUID, Object> pending = new HashMap<>();

    private OfflineReader reader;

    private void loadOffline(Player viewer, OfflinePlayer target, String name) {
        try {
            if (reader == null) reader = OfflineReader.create();
        } catch (IOException ex) {
            reportFailure(viewer, ex);
            return;
        }
        UUID id = viewer.getUniqueId();
        UUID targetId = target.getUniqueId();
        String shown = target.getName() != null ? target.getName() : name;
        Object request = new Object();
        pending.put(id, request);
        Inventory previous = viewer.getOpenInventory().getTopInventory();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            OfflineReader.Loaded result = null;
            Throwable error = null;
            try {
                result = reader.read(targetId);
            } catch (IOException | RuntimeException | LinkageError ex) {
                error = ex;
            }
            OfflineReader.Loaded data = result;
            Throwable failure = error;
            if (!isEnabled()) return;
            Bukkit.getScheduler().runTask(this, () -> {
                if (!pending.remove(id, request) || !viewer.isOnline() || !viewer.hasPermission("magicinvsee.use")
                        || viewer.getOpenInventory().getTopInventory() != previous) return;
                if (!cursorFree(viewer)) return;
                Player online = Bukkit.getPlayer(targetId);
                if (online != null) {
                    openMain(viewer, Target.online(online));
                } else if (failure instanceof java.io.FileNotFoundException) {
                    say(viewer, "Сохранение игрока не найдено. Проверьте ник или UUID.", NamedTextColor.RED);
                } else if (failure != null) {
                    reportFailure(viewer, failure);
                } else {
                    try {
                        // Полный доступ: основной файл читается и записан этой же версией игры.
                        Target editable = viewer.hasPermission("magicinvsee.edit") && !data.backup()
                                ? Target.offline(targetId, shown, getLogger()) : null;
                        if (editable != null) openMain(viewer, editable);
                        else openOffline(viewer, targetId, shown, reader.decode(data), Kind.MAIN);
                    } catch (IOException | RuntimeException | LinkageError ex) {
                        reportFailure(viewer, ex);
                    }
                }
            });
        });
    }

    private void reportFailure(Player viewer, Throwable ex) {
        getLogger().log(java.util.logging.Level.WARNING, "Ошибка чтения инвентаря", ex);
        say(viewer, "Не удалось прочитать инвентарь. Подробности в консоли.", NamedTextColor.RED);
    }

    // Режим только просмотра: сохранение в другой версии игры или копия .dat_old, либо нет права magicinvsee.edit.
    private void openOffline(Player viewer, UUID target, String name, OfflineReader.Snapshot data, Kind kind) {
        Menu m = new Menu(kind, target);
        m.snapshot = data;
        m.name = name;
        boolean main = kind == Kind.MAIN;
        m.init(main ? 54 : 36, Component.text((main ? "Инвентарь" : "Эндер-сундук") + (data.backup() ? " • офлайн, копия .dat_old • " : " • офлайн • ") + name));
        for (int i = 0; i < (main ? 41 : 27); i++) {
            m.inv.setItem(i, SlotEdit.copy(main ? data.inventory()[SlotEdit.playerSlot(i)] : data.enderChest()[i]));
        }
        for (int i = main ? 41 : 27; i < m.inv.getSize() - 1; i++) m.inv.setItem(i, pane());
        m.inv.setItem(main ? 53 : 35, main
                ? icon(Material.ENDER_CHEST, "Эндер-сундук", NamedTextColor.GOLD, "Только просмотр") : backButton());
        viewer.openInventory(m.inv);
    }

    // ---------- Главное меню ----------
    private void openMain(Player viewer, Target target) {
        Menu m = new Menu(Kind.MAIN, target);
        m.init(54, Component.text("MagicInvsee: " + target.name() + (target.isOnline() ? "" : " • офлайн")));
        fillMain(m, target);
        viewer.openInventory(m.inv);
    }

    private void fillMain(Menu m, Target t) {
        Inventory in = m.inv;
        for (int i = 0; i < 41; i++) in.setItem(i, SlotEdit.copy(t.getItem(SlotEdit.playerSlot(i))));
        for (int i = 41; i < 45; i++) in.setItem(i, pane());
        for (int i = 45; i < 54; i++) in.setItem(i, pane());
        in.setItem(45, icon(Material.GOLDEN_APPLE, "Уровень HP", NamedTextColor.GOLD, "Нажми, чтобы изменить здоровье"));
        in.setItem(46, icon(Material.COOKED_BEEF, "Уровень сытости", NamedTextColor.GOLD, "Нажми, чтобы изменить сытость"));
        in.setItem(48, icon(Material.BLAZE_ROD, "Варпы игрока", NamedTextColor.GOLD, "Варпы из плагина WarpMc"));
        in.setItem(50, icon(Material.ARROW, "Регионы игрока", NamedTextColor.GOLD, "Регионы из WorldGuard"));
        in.setItem(52, icon(Material.EXPERIENCE_BOTTLE, "Уровень опыта", NamedTextColor.GOLD, "Нажми, чтобы изменить опыт"));
        in.setItem(53, icon(Material.ENDER_CHEST, "Эндер-сундук", NamedTextColor.GOLD, "Содержимое эндер-сундука"));
    }

    // ---------- Эндер-сундук ----------
    private void openEnder(Player viewer, Target t) {
        Menu m = new Menu(Kind.ENDER, t);
        m.init(36, Component.text("MagicInvsee: эндер-сундук " + t.name()));
        for (int i = 0; i < 27; i++) m.inv.setItem(i, SlotEdit.copy(t.getEnder(i)));
        for (int i = 27; i < 35; i++) m.inv.setItem(i, pane());
        m.inv.setItem(35, backButton());
        viewer.openInventory(m.inv);
    }

    // ---------- Меню HP / сытость / опыт ----------
    private void openAdjust(Player viewer, Target t, Kind kind) {
        Menu m = new Menu(kind, t);
        m.initHopper(Component.text("MagicInvsee: " + t.name()));
        fillAdjust(m, t);
        viewer.openInventory(m.inv);
    }

    private void fillAdjust(Menu m, Target t) {
        Inventory in = m.inv;
        in.setItem(0, pane());
        in.setItem(4, backButton());
        int shift = getConfig().getInt("shift-multiplier", 5);
        if (m.kind == Kind.HP) {
            int step = getConfig().getInt("steps.hp", 2);
            in.setItem(1, icon(Material.LIME_DYE, "Добавить HP", NamedTextColor.GREEN,
                    "ЛКМ: +" + step, "Shift: +" + step * shift));
            in.setItem(2, icon(Material.GOLDEN_APPLE, "Уровень HP", NamedTextColor.GOLD,
                    String.format(Locale.ROOT, "Здоровье: %.1f / %.1f", t.health(), t.maxHealth())));
            in.setItem(3, icon(Material.RED_DYE, "Понизить HP", NamedTextColor.RED,
                    "ЛКМ: -" + step, "Shift: -" + step * shift));
        } else if (m.kind == Kind.FOOD) {
            int step = getConfig().getInt("steps.food", 2);
            in.setItem(1, icon(Material.LIME_DYE, "Добавить сытость", NamedTextColor.GREEN,
                    "ЛКМ: +" + step, "Shift: +" + step * shift));
            in.setItem(2, icon(Material.COOKED_BEEF, "Уровень сытости", NamedTextColor.GOLD,
                    "Сытость: " + t.food() + " / 20"));
            in.setItem(3, icon(Material.RED_DYE, "Понизить сытость", NamedTextColor.RED,
                    "ЛКМ: -" + step, "Shift: -" + step * shift));
        } else {
            int step = getConfig().getInt("steps.xp", 1);
            in.setItem(1, icon(Material.LIME_DYE, "Добавить опыт", NamedTextColor.GREEN,
                    "ЛКМ: +" + step + " ур.", "Shift: +" + step * shift + " ур."));
            in.setItem(2, icon(Material.EXPERIENCE_BOTTLE, "Уровень опыта", NamedTextColor.GOLD,
                    "Уровень: " + t.level(), "Всего очков: " + t.totalXp()));
            in.setItem(3, icon(Material.RED_DYE, "Понизить опыт", NamedTextColor.RED,
                    "ЛКМ: -" + step + " ур.", "Shift: -" + step * shift + " ур."));
        }
    }

    private boolean adjust(Kind kind, Target t, int dir, int mult) {
        switch (kind) {
            case HP -> {
                double v = t.health() + dir * mult * getConfig().getInt("steps.hp", 2);
                return t.setHealth(Math.max(1.0, Math.min(t.maxHealth(), v)));
            }
            case FOOD -> {
                int v = t.food() + dir * mult * getConfig().getInt("steps.food", 2);
                return t.setFood(Math.max(0, Math.min(20, v)));
            }
            case XP -> {
                int v = t.level() + dir * mult * getConfig().getInt("steps.xp", 1);
                return t.setLevel(Math.max(0, v));
            }
            default -> {
                return true;
            }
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

    private void openWarps(Player viewer, Target t) {
        Plugin warpMc = Bukkit.getPluginManager().getPlugin("WarpMc");
        if (warpMc == null || !warpMc.isEnabled()) {
            say(viewer, "Плагин WarpMc не установлен или отключён.", NamedTextColor.RED);
            return;
        }
        List<WarpInfo> warps;
        try {
            warps = loadWarpMcWarps(warpMc, t.id());
        } catch (ReflectiveOperationException | ClassCastException ex) {
            getLogger().warning("Не удалось получить варпы из WarpMc: " + ex);
            say(viewer, "Не удалось получить варпы из WarpMc. Подробности в консоли.", NamedTextColor.RED);
            return;
        }

        Menu m = new Menu(Kind.WARPS, t);
        m.init(54, Component.text("MagicInvsee: варпы " + t.name()));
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

    private void openRegions(Player viewer, Target t) {
        Plugin wg = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) {
            say(viewer, "Плагин WorldGuard не установлен или отключён.", NamedTextColor.RED);
            return;
        }
        List<RegionInfo> regions;
        try {
            regions = loadRegions(wg, t.id());
        } catch (ReflectiveOperationException | ClassCastException ex) {
            getLogger().warning("Не удалось получить регионы из WorldGuard: " + ex);
            say(viewer, "Не удалось получить регионы из WorldGuard. Подробности в консоли.", NamedTextColor.RED);
            return;
        }

        Menu m = new Menu(Kind.REGIONS, t);
        m.init(54, Component.text("MagicInvsee: регионы " + t.name()));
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
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof Menu m)) return;
        int raw = e.getRawSlot();
        boolean ordinary = e.getClick() == ClickType.LEFT || e.getClick() == ClickType.RIGHT;
        if (raw >= top.getSize() && ordinary) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player viewer) || !viewer.hasPermission("magicinvsee.use")
                || raw < 0 || raw >= top.getSize()) return;
        int limit = m.kind == Kind.MAIN ? 41 : m.kind == Kind.ENDER ? 27 : 0;
        if (raw < limit) {
            if (ordinary && m.snapshot == null && viewer.hasPermission("magicinvsee.edit")
                    && active(m)) editSlot(viewer, m, raw, e.isRightClick());
            return;
        }
        if (!ordinary && !e.isShiftClick()) return;
        boolean shift = e.isShiftClick();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!viewer.isOnline() || viewer.getOpenInventory().getTopInventory().getHolder(false) != m
                    || !viewer.hasPermission("magicinvsee.use")) return;
            if (!cursorFree(viewer)) return;
            if (m.snapshot != null) {
                if (Bukkit.getPlayer(m.target) != null) viewer.closeInventory();
                else if (m.kind == Kind.MAIN && raw == 53)
                    openOffline(viewer, m.target, m.name, m.snapshot, Kind.ENDER);
                else if (m.kind == Kind.ENDER && raw == 35)
                    openOffline(viewer, m.target, m.name, m.snapshot, Kind.MAIN);
            } else if (active(m)) navigate(viewer, m, raw, shift);
            else viewer.closeInventory();
        });
    }

    private static boolean cursorFree(Player viewer) {
        if (viewer.getItemOnCursor().isEmpty()) return true;
        say(viewer, "Сначала положите предмет с курсора в инвентарь.", NamedTextColor.YELLOW);
        return false;
    }

    private static boolean active(Menu m) {
        return m.subject != null && m.subject.valid();
    }

    private void editSlot(Player viewer, Menu m, int raw, boolean right) {
        boolean main = m.kind == Kind.MAIN;
        Target t = m.subject;
        int slot = main ? SlotEdit.playerSlot(raw) : raw;
        ItemStack live = main ? t.getItem(slot) : t.getEnder(slot);
        SlotEdit edit = SlotEdit.plan(m.inv.getItem(raw), live, viewer.getItemOnCursor(), right, t.capacity());
        if (edit == null) {
            m.inv.setItem(raw, SlotEdit.copy(live));
            say(viewer, "Перенос отменён. Проверьте содержимое и лимит слота.", NamedTextColor.YELLOW);
            return;
        }
        if (main && raw >= 36 && raw <= 39 && edit.slot() != null) {
            EquipmentSlot expected = switch (raw) {
                case 36 -> EquipmentSlot.HEAD;
                case 37 -> EquipmentSlot.CHEST;
                case 38 -> EquipmentSlot.LEGS;
                default -> EquipmentSlot.FEET;
            };
            var gear = edit.slot().getData(io.papermc.paper.datacomponent.DataComponentTypes.EQUIPPABLE);
            if (gear == null || gear.slot() != expected || edit.slot().getAmount() != 1) return;
        }
        boolean saved = main ? t.setItem(slot, edit.slot()) : t.setEnder(slot, edit.slot());
        if (!saved) {
            m.inv.setItem(raw, SlotEdit.copy(live));
            say(viewer, "Не удалось сохранить данные игрока. Подробности в консоли.", NamedTextColor.RED);
            return;
        }
        viewer.setItemOnCursor(edit.cursor());
        m.inv.setItem(raw, SlotEdit.copy(main ? t.getItem(slot) : t.getEnder(slot)));
    }

    private void navigate(Player viewer, Menu m, int raw, boolean shift) {
        Target t = m.subject;
        if (m.kind == Kind.MAIN) {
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
            if (raw == 35) openMain(viewer, t);
            return;
        }
        if (m.kind == Kind.WARPS) {
            if (raw == 53) {
                openMain(viewer, t);
            } else {
                String key = m.warps.get(raw);
                if (key != null) {
                    viewer.closeInventory();
                    viewer.performCommand("warp " + key);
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
                if (r != null && !viewer.hasPermission("magicinvsee.teleport")) {
                    say(viewer, "Нет права на телепортацию.", NamedTextColor.RED);
                    return;
                }
                if (r != null && w != null) {
                    double cx = (r.minX() + r.maxX() + 1) / 2.0;
                    double cz = (r.minZ() + r.maxZ() + 1) / 2.0;
                    int y = w.getHighestBlockYAt((int) Math.floor(cx), (int) Math.floor(cz)) + 1;
                    viewer.closeInventory();
                    if (viewer.teleport(new Location(w, cx, y, cz))) {
                        say(viewer, "Телепорт в регион " + r.id() + ".", NamedTextColor.GREEN);
                    } else {
                        say(viewer, "Телепортация отменена.", NamedTextColor.RED);
                    }
                }
            }
            return;
        }
        if (raw == 4) {
            openMain(viewer, t);
            return;
        }
        if (!viewer.hasPermission("magicinvsee.edit")) {
            say(viewer, "Недостаточно прав для изменения.", NamedTextColor.RED);
            return;
        }
        int mult = shift ? getConfig().getInt("shift-multiplier", 5) : 1;
        boolean changed;
        if (raw == 1) changed = adjust(m.kind, t, 1, mult);
        else if (raw == 3) changed = adjust(m.kind, t, -1, mult);
        else return;
        if (!changed) say(viewer, "Не удалось сохранить данные игрока. Подробности в консоли.", NamedTextColor.RED);
        fillAdjust(m, t);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
        if (e.getRawSlots().stream().anyMatch(slot -> slot < m.inv.getSize())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
        closeMenus(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        closeMenus(event.getPlayer().getUniqueId());
    }

    private void closeMenus(UUID target) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu m
                    && (target == null || m.target.equals(target))) viewer.closeInventory();
        }
    }

    @Override
    public void onDisable() {
        pending.clear();
        closeMenus(null);
    }
}
