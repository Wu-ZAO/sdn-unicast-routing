package edu.sdn.routing.web;

import edu.sdn.routing.onos.OnosException;
import edu.sdn.routing.topology.RouteException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.Map;

@RestControllerAdvice
class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler({MethodArgumentNotValidException.class, HandlerMethodValidationException.class,
            HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid() {
        return Map.of("status", "error", "message", "Invalid request fields or JSON");
    }

    @ExceptionHandler(RouteException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    Map<String, String> noRoute(RouteException e) {
        return Map.of("status", "error", "message", e.getMessage());
    }

    @ExceptionHandler(OnosException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    Map<String, String> upstream(OnosException e) {
        log.warn("ONOS operation failed: {}", e.getMessage());
        return Map.of("status", "error", "message", e.getMessage());
    }
}
