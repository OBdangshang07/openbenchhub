package io.openbenchhub.auth;

import io.openbenchhub.common.ApiException;

public record Actor(String id, String login, String role) {
    public boolean admin() { return "ADMIN".equals(role); }
    public void requireAdmin() { if (!admin()) throw ApiException.forbidden(); }
    public void requireOwner(String ownerId) { if (!admin() && !id.equals(ownerId)) throw ApiException.forbidden(); }
}
