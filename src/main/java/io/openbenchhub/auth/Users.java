package io.openbenchhub.auth;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Users extends JpaRepository<UserAccount, String> {
    Optional<UserAccount> findByLogin(String login);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select u from UserAccount u where u.login=:login")
    Optional<UserAccount> lockByLogin(@org.springframework.data.repository.query.Param("login") String login);
}
