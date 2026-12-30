package com.nakshatra.auth.service;

import java.net.URI;
import java.util.Locale;

public final class NotificationOrigin {
    private NotificationOrigin() {}

    public static URI trusted(String input, String feature) {
        try {
            var uri = URI.create(input);
            var host = uri.getHost();
            if ("https".equalsIgnoreCase(uri.getScheme()) && host != null && host.contains(".")
                    && !host.endsWith(".") && !host.toLowerCase(Locale.ROOT).endsWith(".localhost")
                    && !host.matches("[0-9.]+") && !host.startsWith("[")
                    && uri.getPort()!=0 && uri.getPort()<=65535 && uri.getRawUserInfo()==null
                    && uri.getQuery()==null && uri.getFragment()==null
                    && (uri.getPath().isEmpty() || uri.getPath().equals("/"))) return uri;
        } catch (IllegalArgumentException ignored) {
            // Do not echo untrusted configuration.
        }
        throw new IllegalArgumentException("Configure a trusted HTTPS frontend origin for " + feature + " email");
    }
}
