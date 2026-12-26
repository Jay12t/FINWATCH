package com.finwatch.identity.application;

/** A short name such as "Chrome on Windows". A browser can claim to be another, so this is a hint, not proof. */
final class DeviceName {
    private static final String UNKNOWN = "Unknown device";

    private DeviceName() {
    }

    static String from(String userAgent) {
        if (userAgent == null) {
            return UNKNOWN;
        }
        String browser = browser(userAgent);
        String system = system(userAgent);
        if (browser == null) {
            return system == null ? UNKNOWN : system;
        }
        return system == null ? browser : browser + " on " + system;
    }

    /** Most browsers also name the ones they are built on, so the most particular names come first. */
    private static String browser(String agent) {
        if (agent.contains("Edg")) return "Edge";
        if (agent.contains("OPR/") || agent.contains("OPiOS/") || agent.contains("Opera")) return "Opera";
        if (agent.contains("SamsungBrowser/")) return "Samsung Internet";
        if (agent.contains("Firefox/") || agent.contains("FxiOS/")) return "Firefox";
        if (agent.contains("Chrome/") || agent.contains("CriOS/")) return "Chrome";
        return agent.contains("Safari/") ? "Safari" : null;
    }

    private static String system(String agent) {
        if (agent.contains("iPhone")) return "iPhone";
        if (agent.contains("iPad")) return "iPad";
        if (agent.contains("Android")) return "Android";
        if (agent.contains("Windows")) return "Windows";
        if (agent.contains("Mac OS X") || agent.contains("Macintosh")) return "Mac";
        if (agent.contains("CrOS")) return "Chromebook";
        return agent.contains("Linux") ? "Linux" : null;
    }
}
