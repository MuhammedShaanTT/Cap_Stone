package com.capstone.platform.runner.execution;

import io.appium.java_client.AppiumBy;
import org.openqa.selenium.By;

/**
 * A step target such as {@code id=login_btn}, {@code xpath=//android.widget.Button},
 * {@code accessibilityId=Login}, {@code text=Sign in}, {@code class=android.widget.EditText}
 * or {@code uiautomator=new UiSelector()...}.
 *
 * <p>Shorthands: a bare value is a resource id (UiAutomator2 adds the app package when it is
 * missing), a value starting with {@code //} or {@code (} is XPath, and {@code ~Label} is an
 * accessibility id.
 */
public record Locator(String strategy, String value) {

    public static Locator parse(String raw) {
        String target = raw.trim();
        if (target.startsWith("//") || target.startsWith("(")) {
            return new Locator("xpath", target);
        }
        if (target.startsWith("~")) {
            return new Locator("accessibilityId", target.substring(1));
        }
        int eq = target.indexOf('=');
        if (eq > 0) {
            String prefix = target.substring(0, eq).trim().toLowerCase();
            String rest = target.substring(eq + 1).trim();
            String strategy = switch (prefix) {
                case "id", "resource-id" -> "id";
                case "xpath" -> "xpath";
                case "accessibilityid", "accessibility-id", "aid", "content-desc" -> "accessibilityId";
                case "text" -> "text";
                case "class", "classname" -> "className";
                case "uiautomator" -> "uiautomator";
                default -> null;
            };
            if (strategy != null) {
                if (rest.isEmpty()) {
                    throw StepFailure.invalidStep("Locator '" + raw + "' has an empty value");
                }
                return new Locator(strategy, rest);
            }
        }
        return new Locator("id", target);
    }

    public By toBy() {
        return switch (strategy) {
            case "xpath" -> AppiumBy.xpath(value);
            case "accessibilityId" -> AppiumBy.accessibilityId(value);
            case "text" -> AppiumBy.androidUIAutomator("new UiSelector().text(\"" + value.replace("\"", "\\\"") + "\")");
            case "className" -> AppiumBy.className(value);
            case "uiautomator" -> AppiumBy.androidUIAutomator(value);
            default -> AppiumBy.id(value);
        };
    }

    @Override
    public String toString() {
        return strategy + "=" + value;
    }
}
