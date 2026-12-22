package pl.diabetes.calculator.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

@Slf4j
@ControllerAdvice
public class ExceptionHandlerAdvice {

    @ExceptionHandler(value = RuntimeException.class)
    public ResponseEntity<String> runtimeException(RuntimeException e) {
        log.error("Request failed", e);
        Throwable rootCause = NestedExceptionUtils.getMostSpecificCause(e);
        if (rootCause == e || rootCause.getMessage() == null) {
            return ResponseEntity.ok(e.getMessage());
        }
        return ResponseEntity.ok(e.getMessage() + " Reason: " + rootCause);
    }
}
