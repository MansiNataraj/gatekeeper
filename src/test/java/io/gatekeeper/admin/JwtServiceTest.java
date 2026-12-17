package io.gatekeeper.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import io.gatekeeper.config.GatekeeperProperties;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-that-is-at-least-32-chars";

    private static GatekeeperProperties properties(String secret, String password, long ttl) {
        GatekeeperProperties properties = new GatekeeperProperties();
        properties.getAdmin().setJwtSecret(secret);
        properties.getAdmin().setPassword(password);
        properties.getAdmin().setTokenTtlSeconds(ttl);
        return properties;
    }

    @Test
    void issuedTokenVerifiesAndCarriesTheSubject() {
        JwtService jwt = new JwtService(properties(SECRET, "pw", 60));

        assertThat(jwt.verify(jwt.issue("admin"))).contains("admin");
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtService other = new JwtService(properties("another-secret-that-is-also-32-chars-long", "pw", 60));
        JwtService jwt = new JwtService(properties(SECRET, "pw", 60));

        assertThat(jwt.verify(other.issue("admin"))).isEmpty();
    }

    @Test
    void tamperedTokenIsRejected() {
        JwtService jwt = new JwtService(properties(SECRET, "pw", 60));
        String token = jwt.issue("admin");

        assertThat(jwt.verify(token.substring(0, token.length() - 3) + "abc")).isEmpty();
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService jwt = new JwtService(properties(SECRET, "pw", -10));

        assertThat(jwt.verify(jwt.issue("admin"))).isEmpty();
    }

    @Test
    void garbageIsRejected() {
        JwtService jwt = new JwtService(properties(SECRET, "pw", 60));

        assertThat(jwt.verify("not-a-jwt")).isEmpty();
        assertThat(jwt.verify("")).isEmpty();
    }

    @Test
    void shortSecretFailsAtStartup() {
        assertThatThrownBy(() -> new JwtService(properties("too-short", "pw", 60)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingPasswordFailsAtStartup() {
        assertThatThrownBy(() -> new JwtService(properties(SECRET, "", 60)))
                .isInstanceOf(IllegalStateException.class);
    }
}
