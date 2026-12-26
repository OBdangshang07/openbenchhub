package io.openbenchhub.auth;

import io.openbenchhub.common.ApiException;

public record Actor(String id, String login, String role, String displayName,
    @com.fasterxml.jackson.annotation.JsonIgnore @io.swagger.v3.oas.annotations.media.Schema(hidden = true) java.util.Set<String> agentScopes,
    @com.fasterxml.jackson.annotation.JsonIgnore @io.swagger.v3.oas.annotations.media.Schema(hidden = true) String agentGrantId) {
    public Actor(String id, String login, String role) { this(id, login, role, login, null, null); }
    public Actor(String id, String login, String role, String displayName) { this(id, login, role, displayName, null, null); }
    public Actor(String id, String login, String role, java.util.Set<String> scopes,String grant) { this(id,login,role,login,scopes,grant); }
    public boolean superAdmin() { return agentGrantId == null && "SUPER_ADMIN".equals(role); }
    public boolean admin() { return superAdmin() || agentGrantId == null && "ADMIN".equals(role); }
    public void requireSuperAdmin() { if (!superAdmin()) throw ApiException.forbidden(); }
    public void requireScope(String scope) { if (agentGrantId != null && !agentScopes.contains(scope)) throw ApiException.forbidden(); }
    public void requireAdmin() { if (!admin()) throw ApiException.forbidden(); }
    public void requireOwner(String ownerId) { if (!admin() && !id.equals(ownerId)) throw ApiException.forbidden(); }
}
