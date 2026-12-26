package com.example.candidates.controller.auth;

import com.example.candidates.dto.auth.LoginRequest;
import com.example.candidates.dto.auth.TokenResponse;
import com.example.candidates.service.auth.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Exchange configured credentials for a stateless JWT Bearer token")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/token")
    @SecurityRequirements
    @Operation(summary = "Issue a stateless JWT Bearer token using configured username and password")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.issueToken(request);
    }
}
