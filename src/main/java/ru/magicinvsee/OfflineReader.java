package ru.magicinvsee;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;

/**
 * Reads Paper 26.2 player saves without creating a player entity or changing the save on disk.
 * The NBT work uses a detached copy of the saved data and can run off the server thread.
 */
final class OfflineReader {
    private static final long NBT_LIMIT = 64L * 1024 * 1024;
    private static final int STORAGE_SIZE = 36;
    private static final String[] EQUIPMENT = {"feet", "legs", "chest", "head", "offhand"};

    record Snapshot(ItemStack[] inventory, ItemStack[] enderChest, boolean backup) { }

    private final Path directory;
    private final Access access;
    private final Object fixer;

    OfflineReader(Path directory, ClassLoader loader, int version, Object fixer) throws ReflectiveOperationException {
        this.directory = directory;
        this.access = new Access(loader, version);
        this.fixer = fixer;
    }

    static OfflineReader create() throws IOException {
        try {
            Object craftServer = Bukkit.getServer();
            Object server = craftServer.getClass().getMethod("getServer").invoke(craftServer);
            Object playerList = server.getClass().getMethod("getPlayerList").invoke(server);
            Object storage = playerList.getClass().getField("playerIo").get(playerList);
            File directory = (File) storage.getClass().getMethod("getPlayerDir").invoke(storage);
            return new OfflineReader(directory.toPath(), craftServer.getClass().getClassLoader(),
                    Bukkit.getUnsafe().getDataVersion(), server.getClass().getMethod("getFixerUpper").invoke(server));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            throw new IOException("Несовместимая версия Paper", ex);
        }
    }

    // Only file I/O and data conversion run on the worker thread.
    Loaded read(UUID playerId) throws IOException {
        try {
            Loaded loaded = load(access, directory.resolve(playerId + ".dat"));
            return new Loaded(access.migrate(fixer, loaded.tag()), loaded.backup());
        } catch (ReflectiveOperationException ex) {
            throw new IOException("Ошибка чтения сохранения " + playerId, ex);
        }
    }

    Snapshot decode(Loaded loaded) throws IOException {
        try {
            Object data = loaded.tag();
            ItemStack[] inventory = new ItemStack[STORAGE_SIZE + EQUIPMENT.length];
            ItemStack[] enderChest = new ItemStack[27];
            access.readSlots(data, "Inventory", inventory, STORAGE_SIZE);
            access.readSlots(data, "EnderItems", enderChest, enderChest.length);
            Object equipment = access.getTag.invoke(data, "equipment");
            if (equipment != null) {
                access.requireCompound(equipment, "equipment");
                for (int i = 0; i < EQUIPMENT.length; i++) {
                    Object item = access.getTag.invoke(equipment, EQUIPMENT[i]);
                    if (item != null) inventory[STORAGE_SIZE + i] = access.readItem(item);
                }
            }
            return new Snapshot(inventory, enderChest, loaded.backup());
        } catch (InvocationTargetException ex) {
            throw new IOException("Не удалось разобрать инвентарь игрока", ex.getCause());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            throw new IOException("Не удалось прочитать сохранение Paper", ex);
        }
    }

    record Loaded(Object tag, boolean backup) { }

    private static Loaded load(Access access, Path file) throws IOException, ReflectiveOperationException {
        try {
            return new Loaded(access.readTag(file), false);
        } catch (IOException primary) {
            Path backup = file.resolveSibling(file.getFileName() + "_old");
            try {
                return new Loaded(access.readTag(backup), true);
            } catch (IOException secondary) {
                if (primary instanceof NoSuchFileException && secondary instanceof NoSuchFileException) {
                    throw new FileNotFoundException(file.toString());
                }
                primary.addSuppressed(secondary);
                throw primary;
            }
        }
    }

    // Bukkit has no offline inventory API. Keep Paper internals behind this adapter.
    private static final class Access {
        private final Class<?> compoundTag;
        private final Class<?> listTag;
        private final Method createAccounter;
        private final Method readCompressed;
        private final Method getTag;
        private final Method getIntOr;
        private final Method putInt;
        private final Method getDataVersion;
        private final Method fixPlayer;
        private final Object playerFix;
        private final Method deserializeItem;

        private final int current;

        private Access(ClassLoader loader, int current) throws ReflectiveOperationException {
            this.current = current;
            compoundTag = loader.loadClass("net.minecraft.nbt.CompoundTag");
            listTag = loader.loadClass("net.minecraft.nbt.ListTag");
            Class<?> accounter = loader.loadClass("net.minecraft.nbt.NbtAccounter");
            Class<?> io = loader.loadClass("net.minecraft.nbt.NbtIo");
            Class<?> nbtUtils = loader.loadClass("net.minecraft.nbt.NbtUtils");
            Class<?> fixTypes = loader.loadClass("net.minecraft.util.datafix.DataFixTypes");
            Class<?> fixer = loader.loadClass("com.mojang.datafixers.DataFixer");
            Class<?> mcUtil = loader.loadClass("io.papermc.paper.util.MCUtil");

            createAccounter = accounter.getMethod("create", long.class);
            readCompressed = io.getMethod("readCompressed", Path.class, accounter);
            getTag = compoundTag.getMethod("get", String.class);
            getIntOr = compoundTag.getMethod("getIntOr", String.class, int.class);
            putInt = compoundTag.getMethod("putInt", String.class, int.class);
            getDataVersion = nbtUtils.getMethod("getDataVersion", compoundTag);
            fixPlayer = fixTypes.getMethod("updateToCurrentVersion", fixer, compoundTag, int.class);
            playerFix = fixTypes.getField("PLAYER").get(null);
            deserializeItem = mcUtil.getMethod("deserializeItem", compoundTag);
        }

        private Object readTag(Path file) throws IOException, ReflectiveOperationException {
            try {
                return readCompressed.invoke(null, file, createAccounter.invoke(null, NBT_LIMIT));
            } catch (InvocationTargetException ex) {
                if (ex.getCause() instanceof IOException io) throw io;
                throw new IOException("Некорректный файл сохранения " + file, ex.getCause());
            }
        }

        private Object migrate(Object fixer, Object data) throws IOException, ReflectiveOperationException {
            int version = (int) getDataVersion.invoke(null, data);
            if (version > current) throw new IOException("Файл сохранения создан более новой версией Minecraft.");
            if (version == current) return data;
            return fixPlayer.invoke(playerFix, fixer, data, version);
        }

        private void readSlots(Object data, String key, ItemStack[] contents, int size)
                throws IOException, ReflectiveOperationException {
            Object saved = getTag.invoke(data, key);
            if (saved == null) return;
            if (!listTag.isInstance(saved)) throw new IOException("Некорректный список NBT " + key);
            for (Object tag : (Iterable<?>) saved) {
                requireCompound(tag, key);
                int slot = (int) getIntOr.invoke(tag, "Slot", 0);
                if (slot >= 0 && slot < size) contents[slot] = readItem(tag);
            }
        }

        private ItemStack readItem(Object tag) throws IOException, ReflectiveOperationException {
            requireCompound(tag, "предмет");
            // The player data fixer has already migrated all item fields in this detached tag.
            putInt.invoke(tag, "DataVersion", current);
            ItemStack item = (ItemStack) deserializeItem.invoke(null, tag);
            return item.isEmpty() ? null : item;
        }

        private void requireCompound(Object tag, String name) throws IOException {
            if (!compoundTag.isInstance(tag)) throw new IOException("Некорректный тег NBT " + name);
        }
    }
}
