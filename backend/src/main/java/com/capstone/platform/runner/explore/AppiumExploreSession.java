package com.capstone.platform.runner.explore;

import com.capstone.platform.runner.execution.Locator;
import io.appium.java_client.android.AndroidDriver;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.time.Duration;
import java.util.Map;

/** {@link ExploreSession} over a real Appium UiAutomator2 session. */
public class AppiumExploreSession implements ExploreSession {

    private final AndroidDriver driver;

    public AppiumExploreSession(AndroidDriver driver) {
        this.driver = driver;
    }

    @Override
    public String pageSource() {
        return driver.getPageSource();
    }

    @Override
    public byte[] screenshot() {
        try {
            return driver.getScreenshotAs(OutputType.BYTES);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String currentPackage() {
        try {
            Object pkg = driver.executeScript("mobile: getCurrentPackage");
            return pkg != null ? pkg.toString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String currentActivity() {
        try {
            Object act = driver.executeScript("mobile: getCurrentActivity");
            return act != null ? act.toString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void tap(String target) {
        new WebDriverWait(driver, Duration.ofSeconds(5))
                .until(ExpectedConditions.elementToBeClickable(Locator.parse(target).toBy()))
                .click();
    }

    @Override
    public void back() {
        driver.navigate().back();
    }

    @Override
    public void relaunch(String packageName) {
        try {
            driver.executeScript("mobile: terminateApp", Map.of("appId", packageName));
        } catch (RuntimeException ignored) {
            // not running is fine
        }
        driver.executeScript("mobile: activateApp", Map.of("appId", packageName));
    }

    @Override
    public String appPackage() {
        return cap("appPackage");
    }

    @Override
    public String launchActivity() {
        return cap("appActivity");
    }

    @Override
    public String device() {
        String model = cap("deviceModel");
        String version = cap("platformVersion");
        String udid = cap("deviceUDID");
        StringBuilder sb = new StringBuilder(model != null ? model : "Android device");
        if (version != null) sb.append(" Android ").append(version);
        if (udid != null) sb.append(" (").append(udid).append(')');
        return sb.toString();
    }

    private String cap(String name) {
        try {
            Map<String, Object> caps = driver.getCapabilities().asMap();
            Object v = caps.getOrDefault(name, caps.get("appium:" + name));
            return v != null ? v.toString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void close() {
        try {
            driver.quit();
        } catch (RuntimeException ignored) {
            // session already gone
        }
    }
}
