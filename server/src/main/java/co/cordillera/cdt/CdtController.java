package co.cordillera.cdt;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import java.util.List;
import java.util.Map;

@RestController @RequestMapping("/v1/cdts")
class CdtController {
  private final CdtService service; CdtController(CdtService service){this.service=service;}
  @PostMapping("/cotizaciones") Mono<ResponseEntity<Map<String,Object>>> quote(@RequestHeader("X-Cliente-Id") String client,@RequestBody(required=false) QuoteRequest q){return service.quote(client,q).map(b->ResponseEntity.status(HttpStatus.CREATED).body(b));}
  @PostMapping("/{id}/constitucion") Mono<ResponseEntity<Map<String,Object>>> constitute(@RequestHeader("X-Cliente-Id") String client,@PathVariable String id){return service.constitute(client,id).map(r->ResponseEntity.status(r.created()?HttpStatus.CREATED:HttpStatus.OK).body(r.body()));}
}
