package ru.magicinvsee;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Минимальный NBT-ридер/писатель без потери типов тегов (нужен для файлов игроков оффлайн). */
final class NbtIO {
    private NbtIO() { }

    static final byte END = 0, BYTE = 1, SHORT = 2, INT = 3, LONG = 4, FLOAT = 5, DOUBLE = 6,
            BYTE_ARRAY = 7, STRING = 8, LIST = 9, COMPOUND = 10, INT_ARRAY = 11, LONG_ARRAY = 12;

    static final class Tag {
        final byte type;
        final Object value;

        Tag(byte type, Object value) {
            this.type = type;
            this.value = value;
        }
    }

    static final class ListValue {
        final byte elementType;
        final List<Tag> items;

        ListValue(byte elementType, List<Tag> items) {
            this.elementType = elementType;
            this.items = items;
        }
    }

    static final class Root {
        final String name;
        final Map<String, Tag> map;

        Root(String name, Map<String, Tag> map) {
            this.name = name;
            this.map = map;
        }
    }

    // ---------- Конструкторы и геттеры тегов ----------
    static Tag byteTag(int v) { return new Tag(BYTE, (byte) v); }

    static Tag intTag(int v) { return new Tag(INT, v); }

    static Tag floatTag(float v) { return new Tag(FLOAT, v); }

    static Tag compoundTag(Map<String, Tag> m) { return new Tag(COMPOUND, m); }

    static Tag listTag(byte elementType, List<Tag> items) { return new Tag(LIST, new ListValue(elementType, items)); }

    @SuppressWarnings("unchecked")
    static Map<String, Tag> asCompound(Tag t) {
        return t != null && t.type == COMPOUND ? (Map<String, Tag>) t.value : null;
    }

    static List<Tag> asList(Tag t) {
        return t != null && t.type == LIST ? ((ListValue) t.value).items : null;
    }

    static Number num(Tag t) {
        return t != null && t.value instanceof Number n ? n : null;
    }

    static String str(Tag t) {
        return t != null && t.type == STRING ? (String) t.value : null;
    }

    // ---------- Чтение ----------
    static Root read(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readStream(in);
        }
    }

    static Root readStream(InputStream raw) throws IOException {
        BufferedInputStream in = raw instanceof BufferedInputStream b ? b : new BufferedInputStream(raw);
        in.mark(2);
        int b1 = in.read();
        int b2 = in.read();
        in.reset();
        InputStream src = (b1 == 0x1f && b2 == 0x8b) ? new GZIPInputStream(in) : in;
        DataInputStream data = new DataInputStream(src);
        byte type = data.readByte();
        if (type != COMPOUND) throw new IOException("Корневой тег NBT не является compound");
        String name = data.readUTF();
        return new Root(name, readCompound(data));
    }

    static Map<String, Tag> fromBytes(byte[] bytes) throws IOException {
        return readStream(new ByteArrayInputStream(bytes)).map;
    }

    private static Map<String, Tag> readCompound(DataInput in) throws IOException {
        Map<String, Tag> map = new LinkedHashMap<>();
        while (true) {
            byte type = in.readByte();
            if (type == END) break;
            String name = in.readUTF();
            map.put(name, new Tag(type, readPayload(type, in)));
        }
        return map;
    }

    private static Object readPayload(byte type, DataInput in) throws IOException {
        switch (type) {
            case BYTE: return in.readByte();
            case SHORT: return in.readShort();
            case INT: return in.readInt();
            case LONG: return in.readLong();
            case FLOAT: return in.readFloat();
            case DOUBLE: return in.readDouble();
            case BYTE_ARRAY: {
                byte[] arr = new byte[checkLen(in.readInt())];
                in.readFully(arr);
                return arr;
            }
            case STRING: return in.readUTF();
            case LIST: {
                byte et = in.readByte();
                int len = in.readInt();
                if (len < 0 || (et == END && len > 0)) throw new IOException("Некорректный список NBT");
                List<Tag> items = new ArrayList<>(Math.min(len, 1024));
                for (int i = 0; i < len; i++) items.add(new Tag(et, readPayload(et, in)));
                return new ListValue(et, items);
            }
            case COMPOUND: return readCompound(in);
            case INT_ARRAY: {
                int[] arr = new int[checkLen(in.readInt())];
                for (int i = 0; i < arr.length; i++) arr[i] = in.readInt();
                return arr;
            }
            case LONG_ARRAY: {
                long[] arr = new long[checkLen(in.readInt())];
                for (int i = 0; i < arr.length; i++) arr[i] = in.readLong();
                return arr;
            }
            default: throw new IOException("Неизвестный тип NBT: " + type);
        }
    }

    private static int checkLen(int len) throws IOException {
        if (len < 0) throw new IOException("Отрицательная длина массива NBT");
        return len;
    }

    // ---------- Запись ----------
    static void write(File file, Root root) throws IOException {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(new FileOutputStream(tmp))))) {
            out.writeByte(COMPOUND);
            out.writeUTF(root.name);
            writeCompound(root.map, out);
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static byte[] toBytes(Map<String, Tag> compound) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeByte(COMPOUND);
            out.writeUTF("");
            writeCompound(compound, out);
        }
        return bytes.toByteArray();
    }

    private static void writeCompound(Map<String, Tag> map, DataOutput out) throws IOException {
        for (Map.Entry<String, Tag> e : map.entrySet()) {
            out.writeByte(e.getValue().type);
            out.writeUTF(e.getKey());
            writePayload(e.getValue(), out);
        }
        out.writeByte(END);
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(Tag t, DataOutput out) throws IOException {
        switch (t.type) {
            case BYTE: out.writeByte((Byte) t.value); break;
            case SHORT: out.writeShort((Short) t.value); break;
            case INT: out.writeInt((Integer) t.value); break;
            case LONG: out.writeLong((Long) t.value); break;
            case FLOAT: out.writeFloat((Float) t.value); break;
            case DOUBLE: out.writeDouble((Double) t.value); break;
            case BYTE_ARRAY: {
                byte[] arr = (byte[]) t.value;
                out.writeInt(arr.length);
                out.write(arr);
                break;
            }
            case STRING: out.writeUTF((String) t.value); break;
            case LIST: {
                ListValue lv = (ListValue) t.value;
                byte et = lv.items.isEmpty() ? lv.elementType : lv.items.get(0).type;
                out.writeByte(et);
                out.writeInt(lv.items.size());
                for (Tag item : lv.items) writePayload(item, out);
                break;
            }
            case COMPOUND: writeCompound((Map<String, Tag>) t.value, out); break;
            case INT_ARRAY: {
                int[] arr = (int[]) t.value;
                out.writeInt(arr.length);
                for (int v : arr) out.writeInt(v);
                break;
            }
            case LONG_ARRAY: {
                long[] arr = (long[]) t.value;
                out.writeInt(arr.length);
                for (long v : arr) out.writeLong(v);
                break;
            }
            default: throw new IOException("Неизвестный тип NBT: " + t.type);
        }
    }
}
