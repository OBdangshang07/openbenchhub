package io.openbenchhub.auth;

import io.openbenchhub.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class AccountRules {
    private AccountRules() {}
    public static String login(String input) {
        if(input==null || !input.matches("[A-Za-z0-9][A-Za-z0-9_-]{2,63}")) throw ApiException.bad("Account ID must be 3–64 ASCII letters, digits, underscores or hyphens; start with a letter or digit");
        return input.toLowerCase(Locale.ROOT);
    }
    public static String displayName(String input) {
        if(input==null) throw ApiException.bad("Display name is required");
        String value=input.strip();int length=value.codePointCount(0,value.length());
        if(length<1||length>40||value.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||Character.getType(c)==Character.SURROGATE)) throw ApiException.bad("Display name must contain 1–40 characters without control characters");
        return value;
    }
    public static void password(String value) {
        if(value==null || value.codePointCount(0,value.length())<6 || value.getBytes(StandardCharsets.UTF_8).length>72)
            throw ApiException.bad("Password must contain at least 6 characters and at most 72 UTF-8 bytes");
    }
}
