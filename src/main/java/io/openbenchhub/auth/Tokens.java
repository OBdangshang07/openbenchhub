package io.openbenchhub.auth;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Tokens extends JpaRepository<AuthToken, String> {
    void deleteByExpiresAtBefore(Instant before);
}
