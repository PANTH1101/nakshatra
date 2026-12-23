package com.nakshatra.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class SessionCsrfFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void allowsConfiguredLocalhostAndLanOriginsForLoginAndLogout() throws Exception {
        var filter = new SessionCsrfFilter(
                objectMapper,
                List.of("http://localhost:5173", "http://127.0.0.1:5173", "http://192.168.1.7:5173"));

        for (String uri : List.of("/api/v1/auth/login", "/api/v1/auth/logout")) {
            for (String origin : List.of("http://localhost:5173", "http://127.0.0.1:5173", "http://192.168.1.7:5173")) {
                var request = postRequest(uri, "same-origin", origin);
                var response = new MockHttpServletResponse();
                var chain = mock(FilterChain.class);

                filter.doFilter(request, response, chain);

                verify(chain, times(1)).doFilter(request, response);
                assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
            }
        }
    }

    @Test
    void rejectsUnknownMalformedAndWildcardConfiguredOrigins() throws Exception {
        var filter = new SessionCsrfFilter(
                objectMapper,
                List.of("*", "http://localhost:5173"));

        // Unknown origin
        var unknownReq = postRequest("/api/v1/auth/login", "same-origin", "https://attacker.example.com");
        var unknownRes = new MockHttpServletResponse();
        var chain1 = mock(FilterChain.class);
        filter.doFilter(unknownReq, unknownRes, chain1);
        verify(chain1, never()).doFilter(unknownReq, unknownRes);
        assertThat(unknownRes.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        // Wildcard entry in config must not allow arbitrary origin on logout
        var wildcardReq = postRequest("/api/v1/auth/logout", null, "http://evil.local:5173");
        var wildcardRes = new MockHttpServletResponse();
        var chain2 = mock(FilterChain.class);
        filter.doFilter(wildcardReq, wildcardRes, chain2);
        verify(chain2, never()).doFilter(wildcardReq, wildcardRes);
        assertThat(wildcardRes.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        // Malformed origin
        var malformedReq = postRequest("/api/v1/auth/login", null, "not a valid uri");
        var malformedRes = new MockHttpServletResponse();
        var chain3 = mock(FilterChain.class);
        filter.doFilter(malformedReq, malformedRes, chain3);
        verify(chain3, never()).doFilter(malformedReq, malformedRes);
        assertThat(malformedRes.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        // same-site with missing Origin
        var missingOriginReq = postRequest("/api/v1/auth/login", "same-site", null);
        var missingOriginRes = new MockHttpServletResponse();
        var chain4 = mock(FilterChain.class);
        filter.doFilter(missingOriginReq, missingOriginRes, chain4);
        verify(chain4, never()).doFilter(missingOriginReq, missingOriginRes);
        assertThat(missingOriginRes.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    private static MockHttpServletRequest postRequest(String uri, String secFetchSite, String origin) {
        var request = new MockHttpServletRequest("POST", uri);
        request.addHeader("X-Requested-With", "XMLHttpRequest");
        request.setScheme("http");
        request.setServerName("localhost");
        request.setServerPort(8080);
        if (secFetchSite != null) {
            request.addHeader("Sec-Fetch-Site", secFetchSite);
        }
        if (origin != null) {
            request.addHeader(HttpHeaders.ORIGIN, origin);
        }
        return request;
    }
}
