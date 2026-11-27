package com.travelplanner.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelplanner.api.validation.Fields;

/** Body of {@code POST /auth/register} ({@code UserCreate} in backend/app/schemas/user.py). */
public record UserCreate(String email, String password, String fullName) {

    public static UserCreate parse(JsonNode body) {
        Fields f = new Fields(body);
        String email = f.email("email");
        String password = f.string("password", 8, 100);
        String fullName = f.optionalString("full_name", 255);
        f.throwIfInvalid();
        return new UserCreate(email, password, fullName);
    }
}
