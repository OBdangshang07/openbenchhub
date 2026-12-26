package io.openbenchhub.common;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    public final HttpStatus status;
    public final String code;
    public final Long retryAfterSeconds;
    public ApiException(HttpStatus status, String code, String message) {
        this(status,code,message,null);
    }
    private ApiException(HttpStatus status,String code,String message,Long retryAfterSeconds) {
        super(message); this.status = status; this.code = code; this.retryAfterSeconds=retryAfterSeconds;
    }
    public static ApiException rateLimited(long seconds) { return new ApiException(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Too many requests; retry after the indicated delay",Math.max(1,seconds)); }
    public static ApiException budgetLimited(){return new ApiException(HttpStatus.TOO_MANY_REQUESTS,"ACCOUNT_BUDGET_EXCEEDED","已达到当前账户24小时操作额度，请稍后重试或联系管理员核验账户。",3600L);}
    public static ApiException bad(String message) { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message); }
    public static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found"); }
    public static ApiException forbidden() { return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operation is not permitted"); }
    public static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, "CONFLICT", message); }
}
