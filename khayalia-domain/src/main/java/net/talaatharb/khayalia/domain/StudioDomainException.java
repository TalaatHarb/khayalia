package net.talaatharb.khayalia.domain;

import java.util.Map;

public class StudioDomainException extends RuntimeException {
    private final int httpStatus;
    private final String code;
    private final Map<String, Object> details;

    public StudioDomainException(int httpStatus, String code, String message) {
        this(httpStatus, code, message, null);
    }

    public StudioDomainException(int httpStatus, String code, String message, Map<String, Object> details) {
        super(message);
        this.httpStatus = httpStatus;
        this.code = code;
        this.details = details;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }

    public static StudioDomainException notFound(String code, String message) {
        return new StudioDomainException(404, code, message);
    }

    public static StudioDomainException conflict(String code, String message) {
        return new StudioDomainException(409, code, message);
    }

    public static StudioDomainException badRequest(String code, String message) {
        return new StudioDomainException(400, code, message);
    }

    public static StudioDomainException forbidden(String code, String message) {
        return new StudioDomainException(403, code, message);
    }
}
