package edu.sdn.routing.onos;

public class OnosException extends RuntimeException {
    public OnosException(String message) {
        super(message);
    }

    public OnosException(String message, Throwable cause) {
        super(message, cause);
    }
}
