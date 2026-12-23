package com.nakshatra.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.nakshatra.auth.entity.User;
import com.nakshatra.common.exception.UnauthorizedException;
import java.util.List;
import java.util.UUID;

public record LoginResponse(UUID userId, String role, List<String> roles,
        @JsonIgnore long sessionVersion, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean isNewUser) {

    public static LoginResponse from(User user, Boolean isNewUser) {
        var roles = user.getRoles().stream().map(Enum::name).sorted().toList();
        if (roles.isEmpty()) {
            throw new UnauthorizedException("Authentication required");
        }
        return new LoginResponse(user.getId(), roles.getFirst(), roles, user.getSessionVersion(), isNewUser);
    }
}
