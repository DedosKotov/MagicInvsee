package ru.magicinvsee;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import ru.magicinvsee.NbtIO.Tag;

/**
 * Цель просмотра: игрок в сети (работаем с Player) или игрок не в сети (работаем с файлом players/data/UUID.dat).
 * Номера слотов как у PlayerInventory: 0-35 хранилище, 36 ботинки, 37 поножи, 38 нагрудник, 39 шлем, 40 левая рука.
 */
abstract class Target {
    private static final int EQUIPMENT_DATA_VERSION = 4325; // 1.21.5: броня и левая рука переехали в тег equipment
    private static final String[] EQUIPMENT_KEYS = {"feet", "legs", "chest", "head", "offhand"};
    private static File playerDir;

    abstract UUID id();

    abstract String name();

    abstract boolean isOnline();

    /** Цель ещё доступна для правок: онлайн-игрок жив и в сети, либо оффлайн-игрок не зашёл на сервер. */
    abstract boolean valid();

    abstract ItemStack getItem(int slot);

    abstract boolean setItem(int slot, ItemStack item);

    abstract ItemStack getEnder(int slot);

    abstract boolean setEnder(int slot, ItemStack item);

    abstract int capacity();

    abstract double health();

    abstract double maxHealth();

    abstract boolean setHealth(double value);

    abstract int food();

    abstract boolean setFood(int value);

    abstract int level();

    abstract int totalXp();

    abstract boolean setLevel(int level);

    static Target online(Player player) {
        return new OnlineTarget(player);
    }

    /**
     * Открывает сохранение игрока для правок. Возвращает null, если редактировать безопасно нельзя:
     * файл не читается или записан в другой версии игры (тогда остаётся режим просмотра).
     */
    static Target offline(UUID id, String name, Logger log) {
        try {
            File file = new File(playerDir(), id + ".dat");
            if (!file.isFile()) return null;
            NbtIO.Root root = NbtIO.read(file);
            Number dv = NbtIO.num(root.map.get("DataVersion"));
            if (dv == null || dv.intValue() != currentDataVersion()) return null;
            return new OfflineTarget(id, name, file, root, log);
        } catch (IOException | ReflectiveOperationException | LinkageError | RuntimeException ex) {
            log.warning("Редактирование оффлайн-игрока недоступно, открываю режим просмотра: " + ex);
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static int currentDataVersion() {
        return Bukkit.getUnsafe().getDataVersion();
    }

    private static synchronized File playerDir() throws ReflectiveOperationException {
        if (playerDir != null) return playerDir;
        Object craftServer = Bukkit.getServer();
        Object server = craftServer.getClass().getMethod("getServer").invoke(craftServer);
        Object playerList = server.getClass().getMethod("getPlayerList").invoke(server);
        Object storage = playerList.getClass().getField("playerIo").get(playerList);
        playerDir = (File) storage.getClass().getMethod("getPlayerDir").invoke(storage);
        return playerDir;
    }

    // ---------- Игрок в сети ----------
    private static final class OnlineTarget extends Target {
        private final Player player;

        OnlineTarget(Player player) {
            this.player = player;
        }

        UUID id() { return player.getUniqueId(); }

        String name() { return player.getName(); }

        boolean isOnline() { return true; }

        boolean valid() { return player.isOnline() && !player.isDead() && Bukkit.getPlayer(player.getUniqueId()) == player; }

        ItemStack getItem(int slot) { return player.getInventory().getItem(slot); }

        boolean setItem(int slot, ItemStack item) {
            player.getInventory().setItem(slot, item);
            return true;
        }

        ItemStack getEnder(int slot) { return player.getEnderChest().getItem(slot); }

        boolean setEnder(int slot, ItemStack item) {
            player.getEnderChest().setItem(slot, item);
            return true;
        }

        int capacity() { return player.getInventory().getMaxStackSize(); }

        double health() { return player.getHealth(); }

        double maxHealth() {
            AttributeInstance a = player.getAttribute(Attribute.MAX_HEALTH);
            return a == null ? 20.0 : a.getValue();
        }

        boolean setHealth(double value) {
            player.setHealth(value);
            return true;
        }

        int food() { return player.getFoodLevel(); }

        boolean setFood(int value) {
            player.setFoodLevel(value);
            return true;
        }

        int level() { return player.getLevel(); }

        int totalXp() { return player.getTotalExperience(); }

        boolean setLevel(int level) {
            player.setLevel(level);
            return true;
        }
    }

    // ---------- Игрок не в сети: правим файл сохранения ----------
    private static final class OfflineTarget extends Target {
        private final UUID id;
        private final String name;
        private final File file;
        private final NbtIO.Root root;
        private final Logger log;
        private final int fileVersion;
        private final ItemStack[] inventory = new ItemStack[41];
        private final ItemStack[] ender = new ItemStack[27];
        private final List<Map<String, Tag>> unmanaged = new ArrayList<>();
        private final Map<Integer, Map<String, Tag>> unreadableInv = new HashMap<>();
        private final Map<Integer, Map<String, Tag>> unreadableEnder = new HashMap<>();
        private boolean backedUp;

        OfflineTarget(UUID id, String name, File file, NbtIO.Root root, Logger log) {
            this.id = id;
            this.name = name;
            this.file = file;
            this.root = root;
            this.log = log;
            this.fileVersion = NbtIO.num(root.map.get("DataVersion")).intValue();
            load();
        }

        UUID id() { return id; }

        String name() { return name; }

        boolean isOnline() { return false; }

        boolean valid() { return Bukkit.getPlayer(id) == null; }

        ItemStack getItem(int slot) { return inventory[slot]; }

        boolean setItem(int slot, ItemStack item) {
            ItemStack old = inventory[slot];
            inventory[slot] = SlotEdit.copy(item);
            if (saveItems()) return true;
            inventory[slot] = old;
            return false;
        }

        ItemStack getEnder(int slot) { return ender[slot]; }

        boolean setEnder(int slot, ItemStack item) {
            ItemStack old = ender[slot];
            ender[slot] = SlotEdit.copy(item);
            if (saveItems()) return true;
            ender[slot] = old;
            return false;
        }

        int capacity() { return 64; }

        double health() {
            Number n = NbtIO.num(root.map.get("Health"));
            return n == null ? 20.0 : n.doubleValue();
        }

        double maxHealth() {
            for (String key : new String[] {"attributes", "Attributes"}) {
                List<Tag> list = NbtIO.asList(root.map.get(key));
                if (list == null) continue;
                for (Tag t : list) {
                    Map<String, Tag> c = NbtIO.asCompound(t);
                    if (c == null) continue;
                    String attr = NbtIO.str(c.get("id"));
                    if (attr == null) attr = NbtIO.str(c.get("Name"));
                    if (attr == null || !attr.endsWith("max_health")) continue;
                    Number base = NbtIO.num(c.get("base"));
                    if (base == null) base = NbtIO.num(c.get("Base"));
                    if (base != null) return base.doubleValue();
                }
            }
            return 20.0;
        }

        boolean setHealth(double value) {
            return put("Health", NbtIO.floatTag((float) value));
        }

        int food() {
            Number n = NbtIO.num(root.map.get("foodLevel"));
            return n == null ? 20 : n.intValue();
        }

        boolean setFood(int value) {
            return put("foodLevel", NbtIO.intTag(value));
        }

        int level() {
            Number n = NbtIO.num(root.map.get("XpLevel"));
            return n == null ? 0 : n.intValue();
        }

        int totalXp() {
            Number n = NbtIO.num(root.map.get("XpTotal"));
            return n == null ? 0 : n.intValue();
        }

        boolean setLevel(int level) {
            root.map.put("XpLevel", NbtIO.intTag(level));
            root.map.put("XpP", NbtIO.floatTag(0f));
            root.map.put("XpTotal", NbtIO.intTag(totalForLevel(level)));
            return flush();
        }

        private boolean put(String key, Tag tag) {
            root.map.put(key, tag);
            return flush();
        }

        private static int totalForLevel(int l) {
            double t;
            if (l <= 16) t = l * (double) l + 6.0 * l;
            else if (l <= 31) t = 2.5 * l * l - 40.5 * l + 360.0;
            else t = 4.5 * l * l - 162.5 * l + 2220.0;
            return (int) Math.round(t);
        }

        // ----- Чтение предметов из NBT -----
        private static int indexForSlot(int slot) {
            if (slot >= 0 && slot <= 35) return slot;
            return switch (slot) {
                case 100 -> 36;
                case 101 -> 37;
                case 102 -> 38;
                case 103 -> 39;
                case -106 -> 40;
                default -> -1;
            };
        }

        private static int slotForIndex(int idx) {
            if (idx <= 35) return idx;
            return switch (idx) {
                case 36 -> 100;
                case 37 -> 101;
                case 38 -> 102;
                case 39 -> 103;
                default -> -106;
            };
        }

        private void load() {
            List<Tag> inv = NbtIO.asList(root.map.get("Inventory"));
            if (inv != null) {
                for (Tag t : inv) {
                    Map<String, Tag> c = NbtIO.asCompound(t);
                    Number slot = c == null ? null : NbtIO.num(c.get("Slot"));
                    if (slot == null) continue;
                    int idx = indexForSlot(slot.intValue());
                    if (idx < 0) {
                        unmanaged.add(c);
                        continue;
                    }
                    ItemStack item = toItem(c);
                    if (item == null) unreadableInv.put(idx, c);
                    else inventory[idx] = item;
                }
            }
            Map<String, Tag> eq = NbtIO.asCompound(root.map.get("equipment"));
            if (eq != null) {
                for (int i = 0; i < EQUIPMENT_KEYS.length; i++) {
                    Map<String, Tag> c = NbtIO.asCompound(eq.get(EQUIPMENT_KEYS[i]));
                    if (c == null || inventory[36 + i] != null) continue;
                    inventory[36 + i] = toItem(c);
                }
            }
            List<Tag> ec = NbtIO.asList(root.map.get("EnderItems"));
            if (ec != null) {
                for (Tag t : ec) {
                    Map<String, Tag> c = NbtIO.asCompound(t);
                    Number slot = c == null ? null : NbtIO.num(c.get("Slot"));
                    if (slot == null || slot.intValue() < 0 || slot.intValue() > 26) continue;
                    ItemStack item = toItem(c);
                    if (item == null) unreadableEnder.put(slot.intValue(), c);
                    else ender[slot.intValue()] = item;
                }
            }
        }

        // ----- Запись предметов в NBT -----
        private boolean saveItems() {
            boolean eqMode = root.map.containsKey("equipment") || fileVersion >= EQUIPMENT_DATA_VERSION;
            Map<String, Tag> eq = NbtIO.asCompound(root.map.get("equipment"));
            boolean eqCreated = false;
            if (eq == null && eqMode) {
                eq = new LinkedHashMap<>();
                eqCreated = true;
            }
            List<Tag> inv = new ArrayList<>();
            for (Map<String, Tag> c : unmanaged) inv.add(NbtIO.compoundTag(c));
            for (int i = 0; i < inventory.length; i++) {
                boolean gear = i >= 36;
                Map<String, Tag> c = fromItem(inventory[i]);
                if (c == null) {
                    Map<String, Tag> kept = unreadableInv.get(i);
                    if (kept != null) {
                        if (!gear || !eqMode) inv.add(NbtIO.compoundTag(kept));
                    } else if (gear && eqMode) {
                        eq.remove(EQUIPMENT_KEYS[i - 36]);
                    }
                    continue;
                }
                if (gear && eqMode) {
                    eq.put(EQUIPMENT_KEYS[i - 36], NbtIO.compoundTag(c));
                } else {
                    c.put("Slot", NbtIO.byteTag(slotForIndex(i)));
                    inv.add(NbtIO.compoundTag(c));
                }
            }
            root.map.put("Inventory", NbtIO.listTag(NbtIO.COMPOUND, inv));
            if (eq != null && (!eqCreated || !eq.isEmpty())) root.map.put("equipment", NbtIO.compoundTag(eq));

            List<Tag> ec = new ArrayList<>();
            for (int i = 0; i < ender.length; i++) {
                Map<String, Tag> c = fromItem(ender[i]);
                if (c == null) {
                    Map<String, Tag> kept = unreadableEnder.get(i);
                    if (kept != null) ec.add(NbtIO.compoundTag(kept));
                    continue;
                }
                c.put("Slot", NbtIO.byteTag(i));
                ec.add(NbtIO.compoundTag(c));
            }
            root.map.put("EnderItems", NbtIO.listTag(NbtIO.COMPOUND, ec));
            return flush();
        }

        private ItemStack toItem(Map<String, Tag> c) {
            try {
                Map<String, Tag> copy = new LinkedHashMap<>(c);
                copy.remove("Slot");
                copy.put("DataVersion", NbtIO.intTag(fileVersion));
                ItemStack item = ItemStack.deserializeBytes(NbtIO.toBytes(copy));
                return item.isEmpty() ? null : item;
            } catch (IOException | RuntimeException ex) {
                log.warning("Не удалось прочитать предмет игрока " + name + ": " + ex);
                return null;
            }
        }

        private Map<String, Tag> fromItem(ItemStack item) {
            if (item == null || item.isEmpty()) return null;
            try {
                Map<String, Tag> m = NbtIO.fromBytes(item.serializeAsBytes());
                m.remove("DataVersion");
                return m;
            } catch (IOException | RuntimeException ex) {
                log.warning("Не удалось сохранить предмет игрока " + name + ": " + ex);
                return null;
            }
        }

        private boolean flush() {
            try {
                if (!backedUp) {
                    File bak = new File(file.getParentFile(), file.getName() + ".magicinvsee.bak");
                    Files.copy(file.toPath(), bak.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    backedUp = true;
                }
                NbtIO.write(file, root);
                return true;
            } catch (IOException ex) {
                log.severe("Не удалось сохранить данные игрока " + name + " (" + file + "): " + ex.getMessage());
                return false;
            }
        }
    }
}
