package com.capstone.platform.runner.healing;

import com.capstone.platform.runner.execution.Locator;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The screen's UI tree, parsed from Appium's {@code driver.getPageSource()} (UiAutomator2 XML).
 * Used to find replacement candidates when a step's locator no longer matches anything.
 */
public final class UiHierarchy {

    private final List<UiNode> nodes;

    private UiHierarchy(List<UiNode> nodes) {
        this.nodes = List.copyOf(nodes);
    }

    public static UiHierarchy of(List<UiNode> nodes) {
        return new UiHierarchy(nodes);
    }

    /** Parses a UiAutomator2 page source. Throws IllegalArgumentException on malformed XML. */
    public static UiHierarchy parse(String xml) {
        if (xml == null || xml.isBlank()) {
            return new UiHierarchy(List.of());
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            // Page source comes from the app under test: never resolve DTDs or external entities.
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            Document doc = b.parse(new InputSource(new StringReader(xml)));
            List<UiNode> out = new ArrayList<>();
            collect(doc.getDocumentElement(), out);
            return new UiHierarchy(out);
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not parse page source: " + e.getMessage(), e);
        }
    }

    private static void collect(Element el, List<UiNode> out) {
        // The root is <hierarchy>; every other element is a view. UiAutomator2 uses the class name as
        // the tag and also sets a "class" attribute.
        if (!"hierarchy".equals(el.getTagName())) {
            String cls = attr(el, "class");
            out.add(new UiNode(out.size(),
                    cls != null ? cls : el.getTagName(),
                    attr(el, "resource-id"),
                    attr(el, "text"),
                    attr(el, "content-desc"),
                    attr(el, "bounds"),
                    "true".equals(el.getAttribute("clickable")),
                    !"false".equals(el.getAttribute("enabled")),
                    !"false".equals(el.getAttribute("displayed"))));
        }
        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            if (c instanceof Element child) {
                collect(child, out);
            }
        }
    }

    private static String attr(Element el, String name) {
        String v = el.getAttribute(name);
        return v == null || v.isEmpty() ? null : v;
    }

    public List<UiNode> nodes() {
        return nodes;
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    /**
     * Number of nodes a simple locator would match, or -1 when the strategy cannot be evaluated
     * offline (XPath, UiAutomator). Resource ids match with or without the package prefix, like
     * UiAutomator2 does.
     */
    public int count(Locator locator) {
        return switch (locator.strategy()) {
            case "id" -> (int) nodes.stream().filter(n -> idMatches(n, locator.value())).count();
            case "accessibilityId" -> (int) nodes.stream().filter(n -> locator.value().equals(n.contentDesc())).count();
            case "text" -> (int) nodes.stream().filter(n -> locator.value().equals(n.text())).count();
            case "className" -> (int) nodes.stream().filter(n -> locator.value().equals(n.className())).count();
            default -> -1;
        };
    }

    static boolean idMatches(UiNode n, String id) {
        if (n.resourceId() == null) return false;
        return id.contains(":id/") ? id.equals(n.resourceId()) : Objects.equals(id, n.resourceIdLocalName());
    }
}
