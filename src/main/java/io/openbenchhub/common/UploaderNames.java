package io.openbenchhub.common;

import io.openbenchhub.auth.Users;
import org.springframework.stereotype.Service;

/** Public attribution uses the current display name; login IDs are never a fallback. */
@Service
public class UploaderNames {
    private final Users users;
    public UploaderNames(Users users) { this.users = users; }
    public String displayName(String id) {
        return users.findById(id).map(u -> u.displayName)
            .filter(name -> name != null && !name.isBlank()).orElse("用户");
    }
}
