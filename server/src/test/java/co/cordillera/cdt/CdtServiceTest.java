package co.cordillera.cdt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@TestPropertySource(properties={"spring.r2dbc.url=r2dbc:h2:mem:///cdttest;DB_CLOSE_DELAY=-1","spring.sql.init.mode=always","spring.r2dbc.pool.initial-size=10","spring.r2dbc.pool.max-size=50"})
class CdtServiceTest {
  @Autowired WebTestClient http;
  @Autowired DatabaseClient db;
  @LocalServerPort int port;
  private WebTestClient.ResponseSpec quote(String client,String account,long amount,int days){
    return http.post().uri("/v1/cdts/cotizaciones").header("X-Cliente-Id",client)
      .bodyValue(Map.of("cuentaOrigen",account,"monto",amount,"plazoDias",days,"pagoAlVencimiento","ABONO_CUENTA")).exchange();
  }

  @Test void cotizacionExponeCondicionesYEnmascaraCuenta(){
    var result=quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();
    assertNotNull(result);assertEquals("XXXXXX4417",result.get("cuentaOrigen"));assertEquals("9.20",result.get("tasaEA"));assertEquals("COTIZADO",result.get("estado"));assertTrue(((Number)result.get("diasEfectivos")).intValue()>=120);
    assertFalse(result.toString().contains("3201004417"));
  }

  @Test void referenciasVersionadasSeCarganDeTablasYQuedanAsociadasAlCdt(){
    Long rates=db.sql("SELECT COUNT(*) AS total FROM tasa_cdt WHERE version='TES-20261209-0800'").map((r,m)->r.get("total",Long.class)).one().block(Duration.ofSeconds(3));
    Long holidays=db.sql("SELECT COUNT(*) AS total FROM festivo WHERE version='CO-NAC-2026-2028-v1'").map((r,m)->r.get("total",Long.class)).one().block(Duration.ofSeconds(3));
    assertEquals(8L,rates);assertEquals(31L,holidays);
    var quote=quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id=(String)quote.get("id");
    Map.Entry<String,String> versions=db.sql("SELECT tasa_publicacion_version,calendario_version FROM cdt WHERE id=:id").bind("id",id).map((r,m)->Map.entry(r.get("tasa_publicacion_version",String.class),r.get("calendario_version",String.class))).one().block(Duration.ofSeconds(3));
    assertNotNull(versions);assertEquals("TES-20261209-0800",versions.getKey());assertEquals("CO-NAC-2026-2028-v1",versions.getValue());
  }

  @Test void authorizationValidationAndAvailabilityAreEnforced(){
    quote("P-3003","3201004417",5_000_000,120).expectStatus().isForbidden().expectBody().jsonPath("$.codigo").isEqualTo("CUENTA_NO_AUTORIZADA");
    quote("P-2002","3201012260",5_000_000,120).expectStatus().isEqualTo(422).expectBody().jsonPath("$.codigo").isEqualTo("CUENTA_NO_DISPONIBLE");
    http.post().uri("/v1/cdts/cotizaciones").header("X-Cliente-Id","P-1001").bodyValue(Map.of("cuentaOrigen","3201004417","monto",10,"plazoDias",20,"pagoAlVencimiento","MALO")).exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
  }

  @Test void constitutionDebitsAndIsIdempotent(){
    var quoted=quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id=(String)quoted.get("id");
    http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectStatus().isCreated().expectBody().jsonPath("$.estado").isEqualTo("ACTIVO").jsonPath("$.numeroCertificado").exists();
    http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectStatus().isOk().expectBody().jsonPath("$.estado").isEqualTo("ACTIVO");
  }

  @Test void insufficientFundsDoesNotConstitute(){
    var quoted=quote("P-1001","3201007783",4_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id=(String)quoted.get("id");
    http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectStatus().isEqualTo(422).expectBody().jsonPath("$.codigo").isEqualTo("SALDO_INSUFICIENTE");
  }

  @Test void medicionP95ConCincuentaCotizacionesConcurrentes() {
    WebClient client=WebClient.builder().baseUrl("http://127.0.0.1:"+port).defaultHeader("X-Cliente-Id","P-1001").build();
    for(int i=0;i<5;i++)timedQuote(client).block(Duration.ofSeconds(5));
    List<Double> measurements=Flux.range(0,50).flatMap(i->timedQuote(client),50).collectList().block(Duration.ofSeconds(30));
    assertNotNull(measurements);assertEquals(50,measurements.size());double[] ms=measurements.stream().mapToDouble(Double::doubleValue).toArray();Arrays.sort(ms);double p95=ms[47];
    System.out.printf("50 cotizaciones HTTP concurrentes (WebClient): p50=%.1fms p95=%.1fms max=%.1fms objetivo_p95<=150ms resultado=%s%n",ms[24],p95,ms[49],p95<=150?"cumplido":"superado");
  }
  private Mono<Double> timedQuote(WebClient client){
    long started=System.nanoTime();
    return client.post().uri("/v1/cdts/cotizaciones").bodyValue(Map.of("cuentaOrigen","3201004417","monto",5_000_000,"plazoDias",120,"pagoAlVencimiento","ABONO_CUENTA"))
      .retrieve().toBodilessEntity().map(response->{if(!response.getStatusCode().is2xxSuccessful())throw new IllegalStateException("HTTP "+response.getStatusCode());return (System.nanoTime()-started)/1_000_000d;});
  }

  @Test void medicionP95DeConstitucionConCincuentaSolicitudesConcurrentes() {
    db.sql("INSERT INTO cuenta(numero,cliente_id,tipo,estado,saldo) SELECT '9900000001','PERF-001','AHORROS','ACTIVA',100000000 WHERE NOT EXISTS (SELECT 1 FROM cuenta WHERE numero='9900000001')")
      .fetch().rowsUpdated().block(Duration.ofSeconds(3));
    WebClient client=WebClient.builder().baseUrl("http://127.0.0.1:"+port).defaultHeader("X-Cliente-Id","PERF-001").build();
    List<String> ids=new ArrayList<>();
    for(int i=0;i<55;i++){
      Map result=quote("PERF-001","9900000001",1_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();
      ids.add((String)result.get("id"));
    }
    for(int i=0;i<5;i++)timedConstitution(client,ids.get(i)).block(Duration.ofSeconds(5));
    List<Double> measurements=Flux.fromIterable(ids.subList(5,55)).flatMap(id->timedConstitution(client,id),50).collectList().block(Duration.ofSeconds(45));
    assertNotNull(measurements);assertEquals(50,measurements.size());
    double[] ms=measurements.stream().mapToDouble(Double::doubleValue).toArray();Arrays.sort(ms);double p95=ms[47];
    System.out.printf("50 constituciones HTTP concurrentes (WebClient): p50=%.1fms p95=%.1fms max=%.1fms objetivo_p95<=300ms resultado=%s%n",ms[24],p95,ms[49],p95<=300?"cumplido":"superado");
  }

  private Mono<Double> timedConstitution(WebClient client,String id){
    long started=System.nanoTime();
    return client.post().uri("/v1/cdts/{id}/constitucion",id).retrieve().toBodilessEntity()
      .map(response->{if(!response.getStatusCode().is2xxSuccessful())throw new IllegalStateException("HTTP "+response.getStatusCode());return (System.nanoTime()-started)/1_000_000d;});
  }
  @Test void constitucionesSimultaneasDelMismoCdtDebitanUnaSolaVez() throws Exception {
    var quoted=quote("P-1001","3201004417",1_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id=(String)quoted.get("id");var pool=Executors.newFixedThreadPool(2);
    try {var a=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());var b=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());int[] codes={a.get(),b.get()};Arrays.sort(codes);assertArrayEquals(new int[]{200,201},codes);} finally {pool.shutdownNow();}
  }

  @Test void dosCdtConcurrentesNoPuedenSobregirarLaMismaCuenta() throws Exception {
    var q1=quote("P-1001","3201007783",3_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();var q2=quote("P-1001","3201007783",3_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id1=(String)q1.get("id"),id2=(String)q2.get("id");var pool=Executors.newFixedThreadPool(2);
    try {var a=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id1).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());var b=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id2).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());int[] codes={a.get(),b.get()};Arrays.sort(codes);assertArrayEquals(new int[]{201,422},codes);} finally {pool.shutdownNow();}
  }
}

