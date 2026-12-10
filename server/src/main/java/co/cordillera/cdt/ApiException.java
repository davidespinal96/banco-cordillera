package co.cordillera.cdt;

import org.springframework.http.HttpStatus;
import java.util.List;
import java.util.Map;

class ApiException extends RuntimeException {
  final HttpStatus status; final ApiError body;
  ApiException(HttpStatus s, String c, String m, List<Map<String,String>> f) { super(m); status=s; body=new ApiError(c,m,f); }
}
