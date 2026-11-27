package com.travelplanner.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelplanner.api.dto.UserCreate;
import com.travelplanner.api.dto.UserLogin;
import com.travelplanner.api.validation.RequestBodies;
import com.travelplanner.domain.User;
import com.travelplanner.repository.UserRepository;
import com.travelplanner.security.JwtService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** {@code /auth/register} and {@code /auth/login} (port of backend/app/api/v1/endpoints/auth.py). */
@RestController
@RequestMapping("${app.api-v1-prefix}/auth")
public class AuthController {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthController(UserRepository users, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(HttpServletRequest request) {
        JsonNode body = RequestBodies.object(request);
        UserCreate data = UserCreate.parse(body);

        if (users.findByEmail(data.email()).isPresent()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Email already registered");
        }
        User user = users.saveAndFlush(new User(data.email(), data.fullName()));
        return token(HttpStatus.CREATED, user);
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(HttpServletRequest request) {
        JsonNode body = RequestBodies.object(request);
        UserLogin credentials = UserLogin.parse(body);

        User user = users.findByEmail(credentials.email()).orElse(null);
        if (user == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Incorrect email or password");
        }
        return token(HttpStatus.OK, user);
    }

    private ResponseEntity<Map<String, Object>> token(HttpStatus status, User user) {
        Map<String, Object> userBody = new LinkedHashMap<>();
        userBody.put("id", user.getId());
        userBody.put("email", user.getEmail());
        userBody.put("full_name", user.getFullName());
        userBody.put("created_at", PyDateTime.iso(user.getCreatedAt()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", jwtService.createAccessToken(Map.of("sub", String.valueOf(user.getId()))));
        body.put("token_type", "bearer");
        body.put("user", userBody);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
