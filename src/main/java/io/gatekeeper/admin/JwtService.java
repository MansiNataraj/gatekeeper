package io.gatekeeper.admin;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Service;

import io.gatekeeper.config.GatekeeperProperties;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/** Issues and checks the HS256 tokens that protect the admin API. */
@Service
public class JwtService {

    private final SecretKey key;
    private final long ttlSeconds;

    public JwtService(GatekeeperProperties properties) {
        String secret = properties.getAdmin().getJwtSecret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "gatekeeper.admin.jwt-secret must be set to at least 32 characters (env GATEKEEPER_JWT_SECRET)");
        }
        if (properties.getAdmin().getPassword() == null || properties.getAdmin().getPassword().isBlank()) {
            throw new IllegalStateException("gatekeeper.admin.password must be set (env GATEKEEPER_ADMIN_PASSWORD)");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlSeconds = properties.getAdmin().getTokenTtlSeconds();
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    public String issue(String username) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(username)
                .issuedAt(new Date(now))
                .expiration(new Date(now + ttlSeconds * 1000))
                .signWith(key)
                .compact();
    }

    /** @return the token's subject if the signature and expiry are valid, otherwise empty */
    public Optional<String> verify(String token) {
        try {
            return Optional.ofNullable(Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
