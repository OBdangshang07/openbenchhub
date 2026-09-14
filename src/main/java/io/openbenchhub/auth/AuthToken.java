package io.openbenchhub.auth;

import jakarta.persistence.*;
import java.time.Instant;

@Entity @Table(name = "auth_tokens")
public class AuthToken {
    @Id @Column(length = 64) public String tokenHash;
    @Column(length = 36, nullable = false) public String userId;
    @Column(nullable = false) public Instant expiresAt;
}
