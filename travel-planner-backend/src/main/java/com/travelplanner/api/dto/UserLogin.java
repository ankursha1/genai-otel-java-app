package com.travelplanner.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelplanner.api.validation.Fields;

/** Body of {@code POST /auth/login} ({@code UserLogin} in backend/app/schemas/user.py). */
public record UserLogin(String email, String password) {

    public static UserLogin parse(JsonNode body) {
        Fields f = new Fields(body);
        String email = f.email("email");
        String password = f.string("password", 0, null);
        f.throwIfInvalid();
        return new UserLogin(email, password);
    }
}
