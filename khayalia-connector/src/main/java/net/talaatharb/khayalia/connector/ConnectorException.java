package net.talaatharb.khayalia.connector;

import net.talaatharb.khayalia.dto.ApiDtos.ApiError;

public class ConnectorException extends RuntimeException {
    private final int status;
    private final ApiError error;

    public ConnectorException(int status, ApiError error) {
        super(error != null ? error.code() + ": " + error.message() : "HTTP " + status);
        this.status = status;
        this.error = error;
    }

    public int status() {
        return status;
    }

    public ApiError error() {
        return error;
    }
}
