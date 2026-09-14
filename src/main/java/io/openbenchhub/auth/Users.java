package io.openbenchhub.auth;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Users extends JpaRepository<UserAccount, String> {
    Optional<UserAccount> findByLogin(String login);
}
