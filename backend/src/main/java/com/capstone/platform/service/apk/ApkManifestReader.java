package com.capstone.platform.service.apk;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the package name, version and launcher activity from an APK's compiled (binary XML)
 * AndroidManifest.xml, without the Android SDK. Returns empty for anything that is not a real APK,
 * such as the placeholder ZIPs in test-data.
 */
public final class ApkManifestReader {

    /** What the platform needs to know about an APK. Any field may be null. */
    public record ApkInfo(String packageName, String versionCode, String versionName,
                          Integer minSdk, Integer targetSdk, String launcherActivity) {}

    private static final int CHUNK_STRING_POOL = 0x0001;
    private static final int CHUNK_START_ELEMENT = 0x0102;
    private static final int CHUNK_END_ELEMENT = 0x0103;
    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT_BOOLEAN = 0x12;
    private static final int MAX_MANIFEST_BYTES = 8 * 1024 * 1024;

    private ApkManifestReader() {}

    public static Optional<ApkInfo> read(Path apk) {
        try (ZipFile zip = new ZipFile(apk.toFile())) {
            ZipEntry entry = zip.getEntry("AndroidManifest.xml");
            if (entry == null) {
                return Optional.empty();
            }
            try (InputStream in = zip.getInputStream(entry)) {
                byte[] bytes = in.readNBytes(MAX_MANIFEST_BYTES);
                return parse(bytes);
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Parses compiled manifest bytes; empty when they are not Android binary XML. */
    public static Optional<ApkInfo> parse(byte[] data) {
        if (data == null || data.length < 8) {
            return Optional.empty();
        }
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getShort(0) != 0x0003) {
            return Optional.empty(); // not binary XML (e.g. a plain-text manifest)
        }

        List<String> strings = new ArrayList<>();
        Deque<Element> stack = new ArrayDeque<>();
        String pkg = null, versionCode = null, versionName = null, launcher = null;
        Integer minSdk = null, targetSdk = null;

        int pos = 8;
        while (pos + 8 <= data.length) {
            int type = buf.getShort(pos) & 0xffff;
            int size = buf.getInt(pos + 4);
            if (size < 8 || pos + size > data.length) {
                break;
            }
            if (type == CHUNK_STRING_POOL) {
                strings = readStringPool(buf, pos);
            } else if (type == CHUNK_START_ELEMENT) {
                Element el = readElement(buf, pos, strings);
                stack.push(el);
                switch (el.name) {
                    case "manifest" -> {
                        pkg = el.attr("package");
                        versionCode = el.attr("versionCode");
                        versionName = el.attr("versionName");
                    }
                    case "uses-sdk" -> {
                        minSdk = toInt(el.attr("minSdkVersion"));
                        targetSdk = toInt(el.attr("targetSdkVersion"));
                    }
                    case "category" -> {
                        if (launcher == null && "android.intent.category.LAUNCHER".equals(el.attr("name"))) {
                            launcher = enclosingActivity(stack);
                        }
                    }
                    default -> { }
                }
            } else if (type == CHUNK_END_ELEMENT && !stack.isEmpty()) {
                stack.pop();
            }
            pos += size;
        }
        if (pkg == null) {
            return Optional.empty();
        }
        if (launcher != null && launcher.startsWith(".")) {
            launcher = pkg + launcher;
        } else if (launcher != null && !launcher.contains(".")) {
            launcher = pkg + "." + launcher;
        }
        return Optional.of(new ApkInfo(pkg, versionCode, versionName, minSdk, targetSdk, launcher));
    }

    private static String enclosingActivity(Deque<Element> stack) {
        for (Element el : stack) { // iterates from the innermost element outwards
            if ("activity-alias".equals(el.name)) {
                String target = el.attr("targetActivity");
                return target != null ? target : el.attr("name");
            }
            if ("activity".equals(el.name)) {
                return el.attr("name");
            }
        }
        return null;
    }

    private static List<String> readStringPool(ByteBuffer buf, int chunk) {
        int count = buf.getInt(chunk + 8);
        int flags = buf.getInt(chunk + 16);
        int stringsStart = buf.getInt(chunk + 20);
        boolean utf8 = (flags & (1 << 8)) != 0;
        int headerSize = buf.getShort(chunk + 2) & 0xffff;
        List<String> out = new ArrayList<>(Math.max(0, count));
        for (int i = 0; i < count; i++) {
            int offset = buf.getInt(chunk + headerSize + i * 4);
            int p = chunk + stringsStart + offset;
            try {
                out.add(utf8 ? readUtf8(buf, p) : readUtf16(buf, p));
            } catch (RuntimeException e) {
                out.add("");
            }
        }
        return out;
    }

    private static String readUtf8(ByteBuffer buf, int p) {
        // UTF-16 length (skipped), then UTF-8 byte length, each 1 or 2 bytes
        p += (buf.get(p) & 0x80) != 0 ? 2 : 1;
        int len = buf.get(p) & 0xff;
        if ((len & 0x80) != 0) {
            len = ((len & 0x7f) << 8) | (buf.get(p + 1) & 0xff);
            p += 2;
        } else {
            p += 1;
        }
        byte[] b = new byte[len];
        buf.get(p, b);
        return new String(b, StandardCharsets.UTF_8);
    }

    private static String readUtf16(ByteBuffer buf, int p) {
        int len = buf.getShort(p) & 0xffff;
        p += 2;
        if ((len & 0x8000) != 0) {
            len = ((len & 0x7fff) << 16) | (buf.getShort(p) & 0xffff);
            p += 2;
        }
        byte[] b = new byte[len * 2];
        buf.get(p, b);
        return new String(b, StandardCharsets.UTF_16LE);
    }

    private static Element readElement(ByteBuffer buf, int chunk, List<String> strings) {
        // ResXMLTree_node header (16 bytes) then ResXMLTree_attrExt
        int ext = chunk + 16;
        String name = str(strings, buf.getInt(ext + 4));
        int attrStart = buf.getShort(ext + 8) & 0xffff;
        int attrSize = buf.getShort(ext + 10) & 0xffff;
        int attrCount = buf.getShort(ext + 12) & 0xffff;
        Map<String, String> attrs = new HashMap<>();
        for (int i = 0; i < attrCount; i++) {
            int a = ext + attrStart + i * attrSize;
            String attrName = str(strings, buf.getInt(a + 4));
            int rawValue = buf.getInt(a + 8);
            int dataType = buf.get(a + 15) & 0xff;
            int dataValue = buf.getInt(a + 16);
            String value;
            if (rawValue != -1) {
                value = str(strings, rawValue);
            } else if (dataType == TYPE_STRING) {
                value = str(strings, dataValue);
            } else if (dataType == TYPE_INT_BOOLEAN) {
                value = String.valueOf(dataValue != 0);
            } else {
                value = String.valueOf(dataValue);
            }
            if (attrName != null) {
                attrs.put(attrName, value);
            }
        }
        return new Element(name, attrs);
    }

    private static String str(List<String> strings, int index) {
        return index >= 0 && index < strings.size() ? strings.get(index) : null;
    }

    private static Integer toInt(String s) {
        if (s == null) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record Element(String name, Map<String, String> attrs) {
        String attr(String key) {
            return attrs.get(key);
        }
    }
}
