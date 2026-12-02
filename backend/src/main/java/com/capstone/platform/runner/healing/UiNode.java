package com.capstone.platform.runner.healing;

/**
 * One element from an Appium UiAutomator2 page source dump.
 *
 * @param index position of this node in document order, used to build an indexed XPath fallback
 */
public record UiNode(
        int index,
        String className,
        String resourceId,
        String text,
        String contentDesc,
        String bounds,
        boolean clickable,
        boolean enabled,
        boolean displayed
) {
    /** The part of a resource id after {@code :id/}, e.g. {@code btn_login} for {@code com.app:id/btn_login}. */
    public String resourceIdLocalName() {
        if (resourceId == null) return null;
        int slash = resourceId.indexOf(":id/");
        return slash >= 0 ? resourceId.substring(slash + 4) : resourceId;
    }

    public boolean isTextInput() {
        return className != null && (className.endsWith("EditText") || className.endsWith("AutoCompleteTextView"));
    }

    /** Short description for logs and audit records. */
    public String describe() {
        StringBuilder sb = new StringBuilder(className != null ? simpleClass() : "node");
        if (resourceId != null) sb.append(" id=").append(resourceIdLocalName());
        if (text != null) sb.append(" text='").append(text).append('\'');
        if (contentDesc != null) sb.append(" desc='").append(contentDesc).append('\'');
        if (bounds != null) sb.append(' ').append(bounds);
        return sb.toString();
    }

    public String simpleClass() {
        if (className == null) return "";
        int dot = className.lastIndexOf('.');
        return dot >= 0 ? className.substring(dot + 1) : className;
    }
}
