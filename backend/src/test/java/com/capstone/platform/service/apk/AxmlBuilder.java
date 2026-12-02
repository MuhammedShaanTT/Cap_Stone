package com.capstone.platform.service.apk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes Android binary XML (the format of a compiled AndroidManifest.xml) for tests: a UTF-16
 * string pool followed by start/end element chunks.
 */
public class AxmlBuilder {

    private final List<String> strings = new ArrayList<>();
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();

    /** Attribute value: a string, or an Integer written as a typed int (like versionCode). */
    public AxmlBuilder start(String name, Map<String, Object> attrs) {
        Map<String, Object> a = attrs == null ? Map.of() : attrs;
        ByteBuffer b = le(16 + 20 + 20 * a.size());
        b.putShort((short) 0x0102).putShort((short) 16).putInt(16 + 20 + 20 * a.size());
        b.putInt(1).putInt(-1);                       // line number, comment
        b.putInt(-1).putInt(idx(name));               // namespace, name
        b.putShort((short) 20).putShort((short) 20).putShort((short) a.size());
        b.putShort((short) 0).putShort((short) 0).putShort((short) 0);
        for (Map.Entry<String, Object> e : a.entrySet()) {
            b.putInt(-1).putInt(idx(e.getKey()));
            if (e.getValue() instanceof Integer i) {
                b.putInt(-1).putShort((short) 8).put((byte) 0).put((byte) 0x10).putInt(i);
            } else {
                int s = idx(String.valueOf(e.getValue()));
                b.putInt(s).putShort((short) 8).put((byte) 0).put((byte) 0x03).putInt(s);
            }
        }
        body.writeBytes(b.array());
        return this;
    }

    public AxmlBuilder end(String name) {
        ByteBuffer b = le(24);
        b.putShort((short) 0x0103).putShort((short) 16).putInt(24);
        b.putInt(1).putInt(-1).putInt(-1).putInt(idx(name));
        body.writeBytes(b.array());
        return this;
    }

    public byte[] build() {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        for (String s : strings) {
            offsets.add(data.size());
            ByteBuffer len = le(2);
            len.putShort((short) s.length());
            data.writeBytes(len.array());
            data.writeBytes(s.getBytes(StandardCharsets.UTF_16LE));
            data.writeBytes(new byte[]{0, 0});
        }
        while (data.size() % 4 != 0) data.write(0);
        int header = 28;
        int stringsStart = header + 4 * strings.size();
        int poolSize = stringsStart + data.size();
        ByteBuffer pool = le(poolSize);
        pool.putShort((short) 0x0001).putShort((short) header).putInt(poolSize);
        pool.putInt(strings.size()).putInt(0).putInt(0).putInt(stringsStart).putInt(0);
        offsets.forEach(pool::putInt);
        pool.put(data.toByteArray());

        int total = 8 + poolSize + body.size();
        ByteBuffer out = le(total);
        out.putShort((short) 0x0003).putShort((short) 8).putInt(total);
        out.put(pool.array());
        out.put(body.toByteArray());
        return out.array();
    }

    /** A manifest like a real app's: package, versions, a splash launcher activity and another activity. */
    public static byte[] manifest(String pkg, int versionCode, String versionName, String launcher) {
        AxmlBuilder x = new AxmlBuilder();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("versionCode", versionCode);
        m.put("versionName", versionName);
        m.put("package", pkg);
        x.start("manifest", m);
        Map<String, Object> sdk = new LinkedHashMap<>();
        sdk.put("minSdkVersion", 21);
        sdk.put("targetSdkVersion", 34);
        x.start("uses-sdk", sdk).end("uses-sdk");
        x.start("application", Map.of("label", "Demo"));
        x.start("activity", Map.of("name", ".MainActivity")).end("activity");
        x.start("activity", Map.of("name", launcher));
        x.start("intent-filter", null);
        x.start("action", Map.of("name", "android.intent.action.MAIN")).end("action");
        x.start("category", Map.of("name", "android.intent.category.LAUNCHER")).end("category");
        x.end("intent-filter").end("activity").end("application").end("manifest");
        return x.build();
    }

    /** Writes an APK-shaped zip holding {@code manifest} as AndroidManifest.xml. */
    public static Path apk(Path dir, byte[] manifest) throws IOException {
        Path file = Files.createTempFile(dir, "app", ".apk");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("AndroidManifest.xml"));
            zip.write(manifest);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("classes.dex"));
            zip.write(new byte[]{'d', 'e', 'x', '\n'});
            zip.closeEntry();
        }
        return file;
    }

    private int idx(String s) {
        int i = strings.indexOf(s);
        if (i >= 0) return i;
        strings.add(s);
        return strings.size() - 1;
    }

    private static ByteBuffer le(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }
}
