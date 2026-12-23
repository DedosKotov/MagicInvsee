package ru.magicinvsee;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NbtIOTest {
    @Test
    void roundTripKeepsTagTypesAndValues() throws IOException {
        Map<String, NbtIO.Tag> item = new LinkedHashMap<>();
        item.put("id", new NbtIO.Tag(NbtIO.STRING, "minecraft:stone"));
        item.put("count", NbtIO.intTag(64));
        item.put("Slot", NbtIO.byteTag(-106));

        List<NbtIO.Tag> list = new ArrayList<>();
        list.add(NbtIO.compoundTag(item));

        Map<String, NbtIO.Tag> root = new LinkedHashMap<>();
        root.put("Health", NbtIO.floatTag(12.5f));
        root.put("name", new NbtIO.Tag(NbtIO.STRING, "привет"));
        root.put("Inventory", NbtIO.listTag(NbtIO.COMPOUND, list));
        root.put("EnderItems", NbtIO.listTag(NbtIO.COMPOUND, new ArrayList<>()));

        Map<String, NbtIO.Tag> back = NbtIO.fromBytes(NbtIO.toBytes(root));

        assertEquals(NbtIO.FLOAT, back.get("Health").type);
        assertEquals(12.5f, NbtIO.num(back.get("Health")).floatValue());
        assertEquals("привет", NbtIO.str(back.get("name")));
        assertEquals(0, NbtIO.asList(back.get("EnderItems")).size());

        Map<String, NbtIO.Tag> first = NbtIO.asCompound(NbtIO.asList(back.get("Inventory")).get(0));
        assertEquals(NbtIO.BYTE, first.get("Slot").type);
        assertEquals(-106, NbtIO.num(first.get("Slot")).intValue());
        assertEquals(NbtIO.INT, first.get("count").type);
        assertEquals("minecraft:stone", NbtIO.str(first.get("id")));
    }
}
