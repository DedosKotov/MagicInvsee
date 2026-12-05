package ru.magicinvsee;

import java.io.File;
import java.io.IOException;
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
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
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
import org.bukkit.plugin.java.JavaPlugin;

public final class MagicInvsee extends JavaPlugin implements Listener {
    enum Kind { MAIN, HP, FOOD, XP, WARPS, ENDER }

    static final class Menu implements InventoryHolder {
        final Kind kind;
        final UUID target;
        final Map<Integer, String> warps = new HashMap<>();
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

    private File warpFile;
    private YamlConfiguration warpData;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        warpFile = new File(getDataFolder(), "warps.yml");
        warpData = YamlConfiguration.loadConfiguration(warpFile);
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("invsee")).setExecutor(this);
        Objects.requireNonNull(getCommand("mwarp")).setExecutor(this);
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

    // ---------- Команды ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            say(sender, "Команда только для игрока.", NamedTextColor.RED);
            return true;
        }
        if (command.getName().equalsIgnoreCase("invsee")) {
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
        return warpCommand(player, args);
    }

    private boolean warpCommand(Player player, String[] args) {
        if (args.length == 0) {
            say(player, "Использование: /mwarp <set|del|list|имя>", NamedTextColor.YELLOW);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        boolean admin = player.hasPermission("magicinvsee.use");
        switch (sub) {
            case "set" -> {
                if (args.length < 2 || !args[1].matches("[A-Za-z0-9_-]{1,24}")) {
                    say(player, "Использование: /mwarp set <имя> [private]. Имя: латиница, цифры, _ и -.", NamedTextColor.YELLOW);
                    return true;
                }
                String key = args[1].toLowerCase(Locale.ROOT);
                String p = "warps." + key;
                String owner = warpData.getString(p + ".owner");
                if (owner != null && !owner.equals(player.getUniqueId().toString()) && !admin) {
                    say(player, "Этот варп принадлежит другому игроку.", NamedTextColor.RED);
                    return true;
                }
                Location l = player.getLocation();
                warpData.set(p + ".owner", player.getUniqueId().toString());
                warpData.set(p + ".private", args.length > 2 && args[2].equalsIgnoreCase("private"));
                warpData.set(p + ".world", l.getWorld().getName());
                warpData.set(p + ".x", l.getX());
                warpData.set(p + ".y", l.getY());
                warpData.set(p + ".z", l.getZ());
                warpData.set(p + ".yaw", (double) l.getYaw());
                warpData.set(p + ".pitch", (double) l.getPitch());
                saveWarps();
                say(player, "Варп «" + key + "» сохранён.", NamedTextColor.GREEN);
            }
            case "del" -> {
                if (args.length < 2) {
                    say(player, "Использование: /mwarp del <имя>", NamedTextColor.YELLOW);
                    return true;
                }
                String key = args[1].toLowerCase(Locale.ROOT);
                String owner = warpData.getString("warps." + key + ".owner");
                if (owner == null) {
                    say(player, "Такого варпа нет.", NamedTextColor.RED);
                } else if (!owner.equals(player.getUniqueId().toString()) && !admin) {
                    say(player, "Это не твой варп.", NamedTextColor.RED);
                } else {
                    warpData.set("warps." + key, null);
                    saveWarps();
                    say(player, "Варп удалён.", NamedTextColor.GREEN);
                }
            }
            case "list" -> {
                List<String> mine = warpsOf(player.getUniqueId());
                say(player, mine.isEmpty() ? "У тебя нет варпов." : "Твои варпы: " + String.join(", ", mine), NamedTextColor.YELLOW);
            }
            default -> teleportToWarp(player, sub);
        }
        return true;
    }

    private void teleportToWarp(Player player, String key) {
        String p = "warps." + key;
        String owner = warpData.getString(p + ".owner");
        if (owner == null) {
            say(player, "Такого варпа нет.", NamedTextColor.RED);
            return;
        }
        boolean mine = owner.equals(player.getUniqueId().toString());
        if (warpData.getBoolean(p + ".private") && !mine && !player.hasPermission("magicinvsee.use")) {
            say(player, "Это приватный варп.", NamedTextColor.RED);
            return;
        }
        World world = Bukkit.getWorld(warpData.getString(p + ".world", ""));
        if (world == null) {
            say(player, "Мир варпа не загружен.", NamedTextColor.RED);
            return;
        }
        Location loc = new Location(world, warpData.getDouble(p + ".x"), warpData.getDouble(p + ".y"),
                warpData.getDouble(p + ".z"), (float) warpData.getDouble(p + ".yaw"), (float) warpData.getDouble(p + ".pitch"));
        player.teleportAsync(loc);
        say(player, "Телепортация на варп «" + key + "».", NamedTextColor.GREEN);
    }

    private List<String> warpsOf(UUID id) {
        List<String> result = new ArrayList<>();
        ConfigurationSection sec = warpData.getConfigurationSection("warps");
        if (sec == null) return result;
        for (String k : sec.getKeys(false)) {
            if (id.toString().equals(sec.getString(k + ".owner"))) result.add(k);
        }
        Collections.sort(result);
        return result;
    }

    private void saveWarps() {
        try {
            warpData.save(warpFile);
        } catch (IOException ex) {
            getLogger().severe("Не удалось сохранить warps.yml: " + ex.getMessage());
        }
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
        in.setItem(48, icon(Material.BLAZE_ROD, "Варпы игрока", NamedTextColor.GOLD, "Публичные и приватные варпы"));
        in.setItem(50, icon(Material.ARROW, "Регионы игрока", NamedTextColor.GOLD, "Регионы игрока"));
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

    // ---------- Варпы ----------
    private void openWarps(Player viewer, Player t) {
        Menu m = new Menu(Kind.WARPS, t.getUniqueId());
        m.init(54, Component.text("MagicInvsee: варпы " + t.getName()));
        List<String> keys = warpsOf(t.getUniqueId());
        int slot = 0;
        for (String key : keys) {
            if (slot >= 45) break;
            String p = "warps." + key;
            boolean priv = warpData.getBoolean(p + ".private");
            m.warps.put(slot, key);
            m.inv.setItem(slot++, icon(priv ? Material.ENDER_EYE : Material.ENDER_PEARL, key,
                    priv ? NamedTextColor.RED : NamedTextColor.AQUA,
                    priv ? "Приватный" : "Публичный",
                    String.format(Locale.ROOT, "%s: %.0f, %.0f, %.0f", warpData.getString(p + ".world"),
                            warpData.getDouble(p + ".x"), warpData.getDouble(p + ".y"), warpData.getDouble(p + ".z")),
                    "Нажми, чтобы телепортироваться"));
        }
        if (keys.isEmpty()) m.inv.setItem(22, icon(Material.PAPER, "Варпов нет", NamedTextColor.GRAY));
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
                case 50 -> say(viewer, "Регионы: плагин регионов пока не подключён.", NamedTextColor.YELLOW);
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
                    teleportToWarp(viewer, key);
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
