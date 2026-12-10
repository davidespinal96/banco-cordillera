package co.cordillera.cdt;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrors {
  @ExceptionHandler(ApiException.class) ResponseEntity<ApiError> handle(ApiException e){return ResponseEntity.status(e.status).body(e.body);}
}
