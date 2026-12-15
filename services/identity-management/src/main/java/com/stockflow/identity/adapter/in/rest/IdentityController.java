package com.stockflow.identity.adapter.in.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.stockflow.identity.application.port.in.IdentityUseCase;
import com.stockflow.identity.domain.model.Email;
import com.stockflow.identity.domain.model.Identity;
import com.stockflow.identity.domain.model.Role;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class IdentityController {
    private final IdentityUseCase service;
    private final RequestLimits limits;

    public IdentityController(IdentityUseCase service, RequestLimits limits) {
        this.service = service;
        this.limits = limits;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Profile register(@Valid @RequestBody Registration request, HttpServletRequest http) {
        limits.registration(http.getRemoteAddr());
        return Profile.from(service.register(new Email(request.email()), request.displayName(), request.password()));
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public IdentityUseCase.AccessToken login(@Valid @RequestBody Login request, HttpServletRequest http) {
        Email email = new Email(request.email());
        limits.login(http.getRemoteAddr(), email);
        return service.login(email, request.password());
    }

    @GetMapping("/me")
    @SecurityRequirement(name = "bearerAuth")
    public Profile current(@AuthenticationPrincipal Jwt jwt) {
        return Profile.from(service.current(UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString("tenant_id"))));
    }

    public record Registration(
            @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\p{Cntrl}]+") String displayName,
            @NotBlank @jakarta.validation.constraints.Email @Size(max = 254) String email,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
            @NotBlank @Size(min = 15, max = 128) String password
    ) {
        public Registration {
            if (email != null) email = email.strip();
        }

        @Override
        public String toString() {
            return "Registration[redacted]";
        }
    }

    public record Login(
            @NotBlank @jakarta.validation.constraints.Email @Size(max = 254) String email,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
            @NotBlank @Size(max = 128) String password
    ) {
        public Login {
            if (email != null) email = email.strip();
        }

        @Override
        public String toString() {
            return "Login[redacted]";
        }
    }

    public record Profile(UUID userId, String email, String displayName, UUID tenantId, Role role) {
        static Profile from(Identity identity) {
            return new Profile(identity.user().id(), identity.user().email().value(),
                    identity.user().displayName(), identity.membership().tenantId(),
                    identity.membership().role());
        }
    }
}
