package com.stockflow.identity.configuration;

import com.stockflow.identity.application.port.in.IdentityUseCase;
import com.stockflow.identity.application.port.out.IdentityRepository;
import com.stockflow.identity.application.port.out.Passwords;
import com.stockflow.identity.application.port.out.TokenIssuer;
import com.stockflow.identity.application.service.IdentityService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class IdentityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
    }

    @Bean
    IdentityUseCase identityService(IdentityRepository repository, PasswordEncoder encoder, TokenIssuer issuer) {
        Passwords passwords = new Passwords() {
            public String hash(String password) {
                return encoder.encode(password);
            }

            public boolean matches(String password, String hash) {
                return encoder.matches(password, hash);
            }
        };
        return new IdentityService(repository, passwords, issuer);
    }
}
