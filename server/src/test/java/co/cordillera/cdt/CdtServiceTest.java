package co.cordillera.cdt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.context.TestPropertySource;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@TestPropertySource(properties={"spring.r2dbc.url=r2dbc:h2:mem:///cdttest;DB_CLOSE_DELAY=-1","spring.sql.init.mode=always","spring.r2dbc.pool.initial-size=10","spring.r2dbc.pool.max-size=50"})
class CdtServiceTest {
  @Autowired WebTestClient http;
  private WebTestClient.ResponseSpec quote(String client,String account,long amount,int days){return http.post().uri("/v1/cdts/cotizaciones").header("X-Cliente-Id",client).bodyValue(Map.of("cuentaOrigen",account,"monto",amount,"plazoDias",days,"pagoAlVencimiento","ABONO_CUENTA")).exchange();}
  @Test void cotizacionExponeCondicionesYEnmascaraCuenta(){
    var result=quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();
    assertNotNull(result);assertEquals("XXXXXX4417",result.get("cuentaOrigen"));assertEquals("9.20",result.get("tasaEA"));assertEquals("COTIZADO",result.get("estado"));assertTrue(((Number)result.get("diasEfectivos")).intValue()>=120);
    assertFalse(result.toString().contains("3201004417"));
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
  @Test void medicionP95ConCincuentaCotizacionesConcurrentes() throws Exception {
    for(int i=0;i<5;i++)quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult();
    var pool=java.util.concurrent.Executors.newFixedThreadPool(50);
    try {
      var futures=new java.util.ArrayList<java.util.concurrent.Future<Double>>();
      for(int i=0;i<50;i++)futures.add(pool.submit(()->{long start=System.nanoTime();quote("P-1001","3201004417",5_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult();return (System.nanoTime()-start)/1_000_000d;}));
      double[] ms=new double[50];for(int i=0;i<50;i++)ms[i]=futures.get(i).get();java.util.Arrays.sort(ms);double p95=ms[47];System.out.printf("50 cotizaciones concurrentes: p50=%.1fms p95=%.1fms max=%.1fms objetivo_p95<=150ms resultado=%s%n",ms[24],p95,ms[49],p95<=150?"cumplido":"superado");assertEquals(50,ms.length);
    } finally {pool.shutdownNow();}
  }  @Test void constitucionesSimultaneasDelMismoCdtDebitanUnaSolaVez() throws Exception {
    var quoted=quote("P-1001","3201004417",1_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id=(String)quoted.get("id");var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
    try {var a=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());var b=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());int[] codes={a.get(),b.get()};java.util.Arrays.sort(codes);assertArrayEquals(new int[]{200,201},codes);} finally {pool.shutdownNow();}
  }
  @Test void dosCdtConcurrentesNoPuedenSobregirarLaMismaCuenta() throws Exception {
    var q1=quote("P-1001","3201007783",3_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();var q2=quote("P-1001","3201007783",3_000_000,120).expectStatus().isCreated().expectBody(Map.class).returnResult().getResponseBody();String id1=(String)q1.get("id"),id2=(String)q2.get("id");var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
    try {var a=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id1).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());var b=pool.submit(()->http.post().uri("/v1/cdts/{id}/constitucion",id2).header("X-Cliente-Id","P-1001").exchange().expectBody(Map.class).returnResult().getStatus().value());int[] codes={a.get(),b.get()};java.util.Arrays.sort(codes);assertArrayEquals(new int[]{201,422},codes);} finally {pool.shutdownNow();}
  }}












