package com.capstone.platform.service.mobsf;

import com.capstone.platform.model.SecurityFinding;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts a MobSF static-analysis JSON report into normalized {@link SecurityFinding}s.
 *
 * Covers the manifest, code, network-security-config and certificate sections, plus the
 * list of possible hardcoded secrets. Items MobSF marks as "secure"/"good" are skipped.
 * Tolerates both the v3.x and v4.x report layouts.
 */
public final class MobSfReportParser {

    private static final Pattern CWE_PATTERN = Pattern.compile("CWE-\\d+");
    private static final Pattern TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern SECRET_KEY_PATTERN = Pattern.compile("^\\s*\"?([^\"]+?)\"?\\s*:");

    private MobSfReportParser() {
    }

    public static List<SecurityFinding> parse(JsonNode report, String scanId) {
        List<SecurityFinding> findings = new ArrayList<>();
        parseManifest(report.path("manifest_analysis"), scanId, findings);
        parseCode(report.path("code_analysis"), scanId, findings);
        parseNetwork(report.path("network_security"), scanId, findings);
        parseCertificate(report.path("certificate_analysis"), scanId, findings);
        parseSecrets(report.path("secrets"), scanId, findings);
        return findings;
    }

    /** Package name, version name and version code reported by MobSF, any of which may be null. */
    public record AppInfo(String packageName, String versionName, String versionCode, String scannerVersion) {
    }

    public static AppInfo appInfo(JsonNode report) {
        return new AppInfo(text(report, "package_name"), text(report, "version_name"),
                text(report, "version_code"), text(report, "version"));
    }

    // ---- sections ---------------------------------------------------------------------------

    private static void parseManifest(JsonNode section, String scanId, List<SecurityFinding> out) {
        // v3.9+/v4: {"manifest_findings": [...]}; older: a bare array
        JsonNode items = section.has("manifest_findings") ? section.path("manifest_findings") : section;
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            String rawSeverity = firstNonBlank(text(item, "severity"), text(item, "stat"));
            String severity = mapSeverity(rawSeverity, null);
            if (severity == null) {
                continue;
            }
            String rule = firstNonBlank(text(item, "rule"), text(item, "name"), "manifest_issue");
            String title = clean(firstNonBlank(text(item, "title"), rule));
            String description = clean(firstNonBlank(text(item, "description"), text(item, "desc"), title));
            List<String> components = new ArrayList<>();
            item.path("component").forEach(c -> components.add(c.asText()));
            String location = components.isEmpty() ? "AndroidManifest.xml"
                    : "AndroidManifest.xml (" + String.join(", ", components) + ")";

            out.add(base(scanId, "MOBSF-MANIFEST-" + rule, title, description, severity)
                    .category(categoryFor(rule + " " + title, "CODE_QUALITY"))
                    .location(location)
                    .cweId(cweFor(rule))
                    .confidence(1.0)
                    .remediation(defaultRemediation(null))
                    .deduplicationKey("manifest:" + rule + ":" + location)
                    .build());
        }
    }

    private static void parseCode(JsonNode section, String scanId, List<SecurityFinding> out) {
        // v3.x+: {"findings": {rule: {...}}}; older: {rule: {...}}
        JsonNode rules = section.has("findings") ? section.path("findings") : section;
        if (!rules.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = rules.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            String rule = entry.getKey();
            JsonNode node = entry.getValue();
            JsonNode meta = node.has("metadata") ? node.path("metadata") : node;
            Double cvss = meta.has("cvss") ? meta.path("cvss").asDouble() : null;
            String severity = mapSeverity(firstNonBlank(text(meta, "severity"), text(meta, "level")), cvss);
            if (severity == null) {
                continue;
            }

            JsonNode files = node.path("files");
            List<String> paths = new ArrayList<>();
            files.fieldNames().forEachRemaining(paths::add);
            String location = paths.isEmpty() ? null : paths.get(0);
            Integer line = paths.isEmpty() ? null : firstLine(files.path(paths.get(0)).asText(""));

            String description = clean(firstNonBlank(text(meta, "description"), text(meta, "desc"), rule));
            if (paths.size() > 1) {
                description += " (also found in " + (paths.size() - 1) + " other file"
                        + (paths.size() > 2 ? "s" : "") + ")";
            }
            String cwe = cweFor(text(meta, "cwe"));

            out.add(base(scanId, "MOBSF-CODE-" + rule, titleFrom(description, rule), description, severity)
                    .category(categoryFor(rule + " " + description, "CODE_QUALITY"))
                    .location(location)
                    .lineNumber(line)
                    .cweId(cwe)
                    .owasp(firstNonBlank(text(meta, "masvs"), text(meta, "owasp-mobile")))
                    .confidence(0.8)
                    .remediation(defaultRemediation(text(meta, "ref")))
                    .deduplicationKey("code:" + rule)
                    .build());
        }
    }

    private static void parseNetwork(JsonNode section, String scanId, List<SecurityFinding> out) {
        JsonNode items = section.has("network_findings") ? section.path("network_findings") : section;
        if (!items.isArray()) {
            return;
        }
        int i = 0;
        for (JsonNode item : items) {
            i++;
            String severity = mapSeverity(text(item, "severity"), null);
            if (severity == null) {
                continue;
            }
            List<String> scope = new ArrayList<>();
            item.path("scope").forEach(s -> scope.add(s.asText()));
            String description = clean(firstNonBlank(text(item, "description"), "Network security configuration issue"));
            String location = "network_security_config" + (scope.isEmpty() ? "" : " (" + String.join(", ", scope) + ")");

            out.add(base(scanId, "MOBSF-NETWORK-" + i, titleFrom(description, "Network security configuration issue"),
                    description, severity)
                    .category("NETWORK")
                    .location(location)
                    .cweId(isCleartext(description) ? "CWE-319" : "CWE-295")
                    .confidence(1.0)
                    .remediation(defaultRemediation(null))
                    .deduplicationKey("network:" + description)
                    .build());
        }
    }

    private static void parseCertificate(JsonNode section, String scanId, List<SecurityFinding> out) {
        JsonNode items = section.path("certificate_findings");
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            // Each entry is [severity, description, title]
            if (!item.isArray() || item.size() < 2) {
                continue;
            }
            String severity = mapSeverity(item.get(0).asText(), null);
            if (severity == null) {
                continue;
            }
            String description = clean(item.get(1).asText());
            String title = item.size() > 2 ? clean(item.get(2).asText()) : titleFrom(description, "Signing certificate issue");

            out.add(base(scanId, "MOBSF-CERT-" + slug(title), title, description, severity)
                    .category("CRYPTO")
                    .location("APK signing certificate")
                    .cweId("INFO".equals(severity) ? null
                            : description.toLowerCase(Locale.ROOT).contains("debug") ? "CWE-489" : "CWE-327")
                    .confidence(1.0)
                    .remediation(defaultRemediation(null))
                    .deduplicationKey("cert:" + title)
                    .build());
        }
    }

    private static void parseSecrets(JsonNode secrets, String scanId, List<SecurityFinding> out) {
        if (!secrets.isArray() || secrets.isEmpty()) {
            return;
        }
        // Report the key names only, never the secret values themselves.
        List<String> keys = new ArrayList<>();
        for (JsonNode s : secrets) {
            Matcher m = SECRET_KEY_PATTERN.matcher(s.asText());
            keys.add(m.find() ? m.group(1).trim() : "unnamed value");
        }
        List<String> shown = keys.subList(0, Math.min(10, keys.size()));
        String description = "MobSF flagged " + keys.size() + " possible hardcoded secret"
                + (keys.size() > 1 ? "s" : "") + " in the APK resources or code: " + String.join(", ", shown)
                + (keys.size() > shown.size() ? ", ..." : "") + ". Values are omitted here; see the raw MobSF report.";

        out.add(base(scanId, "MOBSF-SECRETS", "Possible hardcoded secrets", description, "HIGH")
                .category("AUTH")
                .location("APK resources / code")
                .cweId("CWE-798")
                .confidence(0.6)
                .validationStatus("NEEDS_REVIEW")
                .remediation("Move credentials out of the APK: fetch them from your backend at runtime or keep them "
                        + "in the Android Keystore, and rotate any key that has shipped.")
                .deduplicationKey("secrets")
                .build());
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static SecurityFinding.SecurityFindingBuilder base(String scanId, String ruleId, String title,
                                                               String description, String severity) {
        return SecurityFinding.builder()
                .scanId(scanId)
                .ruleId(ruleId)
                .title(title)
                .description(description)
                .severity(severity)
                .validationStatus("UNVALIDATED");
    }

    /**
     * MobSF levels: high, warning, info, hotspot, secure/good. MobSF has no "critical", so a high
     * finding with CVSS >= 9.0 is promoted to CRITICAL. Returns null for items that should be skipped.
     */
    static String mapSeverity(String raw, Double cvss) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "high", "dangerous", "critical" -> (cvss != null && cvss >= 9.0) ? "CRITICAL" : "HIGH";
            case "warning", "medium" -> "MEDIUM";
            case "hotspot", "low" -> "LOW";
            case "info" -> "INFO";
            default -> null; // secure, good, normal, etc.
        };
    }

    private static String categoryFor(String text, String fallback) {
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("crypto") || t.contains("cipher") || t.contains("hash") || t.contains("md5")
                || t.contains("sha1") || t.contains("random") || t.contains("ecb")) return "CRYPTO";
        if (isCleartext(t) || t.contains("ssl") || t.contains("tls") || t.contains("network")
                || t.contains("certificate pin") || t.contains("webview")) return "NETWORK";
        if (t.contains("storage") || t.contains("sqlite") || t.contains("sql") || t.contains("external")
                || t.contains("backup") || t.contains("log") || t.contains("clipboard") || t.contains("file")) return "STORAGE";
        if (t.contains("secret") || t.contains("password") || t.contains("key") || t.contains("credential")
                || t.contains("auth") || t.contains("permission") || t.contains("exported")) return "AUTH";
        return fallback;
    }

    private static String cweFor(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = CWE_PATTERN.matcher(text);
        if (m.find()) {
            return m.group();
        }
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("debuggable")) return "CWE-489";
        if (isCleartext(t)) return "CWE-319";
        if (t.contains("backup")) return "CWE-530";
        if (t.contains("exported") || t.contains("permission")) return "CWE-926";
        return null;
    }

    private static boolean isCleartext(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("cleartext") || t.contains("clear text") || t.contains("clear-text");
    }

    private static String defaultRemediation(String ref) {
        String base = "Review the flagged location and apply the secure alternative described by MobSF.";
        return (ref != null && !ref.isBlank()) ? base + " Reference: " + ref : base;
    }

    private static Integer firstLine(String lines) {
        for (String part : lines.split(",")) {
            try {
                return Integer.parseInt(part.trim());
            } catch (NumberFormatException ignored) {
                // keep looking
            }
        }
        return null;
    }

    private static String titleFrom(String description, String fallback) {
        if (description == null || description.isBlank()) {
            return fallback;
        }
        String first = description.split("(?<=[.!?])\\s+|\\n", 2)[0].trim();
        if (first.length() > 120) {
            first = first.substring(0, 117).trim() + "...";
        }
        return first.isEmpty() ? fallback : first;
    }

    private static String clean(String s) {
        if (s == null) {
            return null;
        }
        String noTags = TAG_PATTERN.matcher(s.replace("<br>", " ").replace("<br/>", " ")).replaceAll("");
        return noTags.replace("&quot;", "\"").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("\\s+", " ").trim();
    }

    private static String slug(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asText();
        return s.isBlank() ? null : s;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
