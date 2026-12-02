package com.capstone.platform.service.apk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ApkManifestReaderTest {

    @TempDir
    Path dir;

    @Test
    void readsPackageVersionsAndLauncherFromBinaryManifest() {
        byte[] manifest = AxmlBuilder.manifest("com.optimesoftware.tictactoe.free", 21, "1.60",
                "com.optimesoftware.tictactoe.free.SplashActivity");

        ApkManifestReader.ApkInfo info = ApkManifestReader.parse(manifest).orElseThrow();

        assertEquals("com.optimesoftware.tictactoe.free", info.packageName());
        assertEquals("21", info.versionCode());
        assertEquals("1.60", info.versionName());
        assertEquals(21, info.minSdk());
        assertEquals(34, info.targetSdk());
        assertEquals("com.optimesoftware.tictactoe.free.SplashActivity", info.launcherActivity());
    }

    @Test
    void relativeLauncherNamesGetThePackage() {
        byte[] manifest = AxmlBuilder.manifest("com.example.shop", 7, "2.0", ".ui.StartActivity");

        assertEquals("com.example.shop.ui.StartActivity",
                ApkManifestReader.parse(manifest).orElseThrow().launcherActivity());
    }

    @Test
    void activityAliasPointsAtItsTarget() {
        AxmlBuilder x = new AxmlBuilder();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("package", "com.example.alias");
        x.start("manifest", m).start("application", null);
        x.start("activity", Map.of("name", ".RealActivity")).end("activity");
        Map<String, Object> alias = new LinkedHashMap<>();
        alias.put("name", ".Launcher");
        alias.put("targetActivity", ".RealActivity");
        x.start("activity-alias", alias).start("intent-filter", null);
        x.start("category", Map.of("name", "android.intent.category.LAUNCHER")).end("category");
        x.end("intent-filter").end("activity-alias").end("application").end("manifest");

        assertEquals("com.example.alias.RealActivity",
                ApkManifestReader.parse(x.build()).orElseThrow().launcherActivity());
    }

    @Test
    void readsTheManifestInsideAnApk() throws IOException {
        Path apk = AxmlBuilder.apk(dir, AxmlBuilder.manifest("com.example.calc", 3, "1.2", ".Main"));

        ApkManifestReader.ApkInfo info = ApkManifestReader.read(apk).orElseThrow();

        assertEquals("com.example.calc", info.packageName());
        assertEquals("3", info.versionCode());
    }

    @Test
    void placeholderZipsAndOtherFilesAreNotApks() throws IOException {
        Path textManifest = dir.resolve("fake.apk");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(textManifest))) {
            zip.putNextEntry(new ZipEntry("AndroidManifest.xml"));
            zip.write("<manifest package=\"com.example.calculator\"/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path notZip = Files.writeString(dir.resolve("notes.apk"), "hello");

        assertTrue(ApkManifestReader.read(textManifest).isEmpty());
        assertTrue(ApkManifestReader.read(notZip).isEmpty());
        assertTrue(ApkManifestReader.parse(new byte[]{3, 0, 8, 0}).isEmpty());
        assertTrue(ApkManifestReader.parse(null).isEmpty());
    }
}
