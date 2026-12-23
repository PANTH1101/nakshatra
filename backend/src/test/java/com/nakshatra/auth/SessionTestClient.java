package com.nakshatra.auth;

import java.util.List;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

public final class SessionTestClient {
    private SessionTestClient() {}

    public static void configure(TestRestTemplate client) {
        client.getRestTemplate().setClientHttpRequestInitializers(List.of(
                request -> request.getHeaders().set("X-Requested-With", "XMLHttpRequest")));
    }

    public static String cookie(ResponseEntity<?> response) {
        return response.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith("NAKSHATRA_SESSION="))
                .findFirst().orElseThrow().split(";", 2)[0];
    }
}
