package com.capstone.platform.service.mobsf;

import com.capstone.platform.model.SecurityFinding;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MobSfReportParserTest {

    private JsonNode report;

    @BeforeEach
    void loadReport() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/mobsf/sample-report.json")) {
            report = new ObjectMapper().readTree(in);
        }
    }

    private Map<String, SecurityFinding> parseByRule() {
        List<SecurityFinding> findings = MobSfReportParser.parse(report, "scan-1");
        return findings.stream().collect(Collectors.toMap(SecurityFinding::getRuleId, Function.identity()));
    }

    @Test
    void skipsSecureItemsAndKeepsEverythingElse() {
        Map<String, SecurityFinding> byRule = parseByRule();

        assertEquals(9, byRule.size(), "unexpected rules: " + byRule.keySet());
        assertFalse(byRule.containsKey("MOBSF-MANIFEST-app_is_secure"));
        assertFalse(byRule.containsKey("MOBSF-CODE-android_safetynet"));
        assertTrue(byRule.values().stream().allMatch(f -> "scan-1".equals(f.getScanId())));
    }

    @Test
    void mapsManifestFindings() {
        SecurityFinding debuggable = parseByRule().get("MOBSF-MANIFEST-android_debuggable");
        assertEquals("HIGH", debuggable.getSeverity());
        assertEquals("CWE-489", debuggable.getCweId());
        assertEquals("Debug Enabled For App [android:debuggable=true]", debuggable.getTitle());
        assertEquals("AndroidManifest.xml", debuggable.getLocation());

        SecurityFinding exported = parseByRule().get("MOBSF-MANIFEST-exported_activity");
        assertEquals("MEDIUM", exported.getSeverity());
        assertEquals("CWE-926", exported.getCweId());
        assertFalse(exported.getTitle().contains("<strong>"));
        assertTrue(exported.getLocation().contains("ExportDataActivity"));
    }

    @Test
    void mapsCodeFindingsWithFileLineCweAndCriticalPromotion() {
        Map<String, SecurityFinding> byRule = parseByRule();

        SecurityFinding md5 = byRule.get("MOBSF-CODE-android_md5");
        assertEquals("MEDIUM", md5.getSeverity());
        assertEquals("CWE-327", md5.getCweId());
        assertEquals("CRYPTO", md5.getCategory());
        assertEquals("com/example/calculator/util/HashUtil.java", md5.getLocation());
        assertEquals(42, md5.getLineNumber());
        assertTrue(md5.getDescription().contains("1 other file"));
        assertTrue(md5.getRemediation().contains("owasp-mstg"));

        SecurityFinding key = byRule.get("MOBSF-CODE-android_hardcoded_key");
        assertEquals("CRITICAL", key.getSeverity(), "high with CVSS >= 9 should become CRITICAL");
        assertEquals("CWE-798", key.getCweId());

        assertEquals("INFO", byRule.get("MOBSF-CODE-android_logging").getSeverity());
    }

    @Test
    void mapsNetworkCertificateAndSecretsWithoutLeakingValues() {
        Map<String, SecurityFinding> byRule = parseByRule();

        SecurityFinding cleartext = byRule.get("MOBSF-NETWORK-1");
        assertEquals("HIGH", cleartext.getSeverity());
        assertEquals("CWE-319", cleartext.getCweId());
        assertEquals("NETWORK", cleartext.getCategory());

        SecurityFinding janus = byRule.get("MOBSF-CERT-application_vulnerable_to_janus_vulnerability");
        assertEquals("MEDIUM", janus.getSeverity());
        assertEquals("INFO", byRule.get("MOBSF-CERT-signed_application").getSeverity());
        assertNull(byRule.get("MOBSF-CERT-signed_application").getCweId());

        SecurityFinding secrets = byRule.get("MOBSF-SECRETS");
        assertEquals("CWE-798", secrets.getCweId());
        assertTrue(secrets.getDescription().contains("google_api_key"));
        assertFalse(secrets.getDescription().contains("AIzaSy"), "secret values must not be copied into findings");
    }

    @Test
    void readsAppInfo() {
        MobSfReportParser.AppInfo info = MobSfReportParser.appInfo(report);
        assertEquals("com.example.calculator", info.packageName());
        assertEquals("21", info.versionCode());
        assertEquals("v4.0.7", info.scannerVersion());
    }

    @Test
    void handlesOlderFlatLayoutAndEmptyReport() throws Exception {
        JsonNode legacy = new ObjectMapper().readTree("""
                {"manifest_analysis": [{"title": "Cleartext traffic", "stat": "high", "desc": "usesCleartextTraffic=true", "name": "cleartext"}],
                 "code_analysis": {"android_weak_random": {"files": {"A.java": "5"}, "metadata": {"severity": "warning", "cwe": "CWE-330"}}}}
                """);
        List<SecurityFinding> findings = MobSfReportParser.parse(legacy, "s");
        assertEquals(2, findings.size());

        assertTrue(MobSfReportParser.parse(new ObjectMapper().readTree("{}"), "s").isEmpty());
    }
}
