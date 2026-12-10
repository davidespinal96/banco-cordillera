package co.cordillera.cdt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

@SpringBootApplication
public class CdtApplication {
  public static void main(String[] args) { SpringApplication.run(CdtApplication.class, args); }
  @Bean CdtService cdtService(DatabaseClient db, TransactionalOperator tx) { return new CdtService(db, tx, Clock.systemUTC()); }
}

record QuoteRequest(String cuentaOrigen, Long monto, Integer plazoDias, String pagoAlVencimiento) {}
record ConstitutionResult(Map<String,Object> body, boolean created) {}
record ApiError(String codigo, String mensaje, List<Map<String,String>> campos) {}
record CdtRow(String id,String clienteId,String cuenta,long monto,int plazo,String tasa,LocalDate apertura,
              LocalDate vencimiento,int dias,long bruto,long retencion,long neto,String pago,Instant creado,
              String estado,String certificado,Instant constituido) {
  Map<String,Object> response() {
    Map<String,Object> m=new LinkedHashMap<>(); m.put("id",id);m.put("estado",estado);m.put("cuentaOrigen","XXXXXX"+cuenta.substring(cuenta.length()-4));
    m.put("monto",monto);m.put("plazoDias",plazo);m.put("tasaEA",tasa);m.put("fechaApertura",apertura.toString());m.put("fechaVencimiento",vencimiento.toString());
    m.put("diasEfectivos",dias);m.put("rendimientoBruto",bruto);m.put("retencion",retencion);m.put("valorNetoVencimiento",neto);m.put("pagoAlVencimiento",pago);
    m.put("vigenteHasta",creado.plusSeconds(600).toString());if(certificado!=null)m.put("numeroCertificado",certificado);if(constituido!=null)m.put("constituidoEn",constituido.toString());return m;
  }
}
class ApiException extends RuntimeException {
  final HttpStatus status; final ApiError body;
  ApiException(HttpStatus s,String c,String m,List<Map<String,String>> f){super(m);status=s;body=new ApiError(c,m,f);}
}

class CdtService {
  private static final ZoneOffset COLOMBIA=ZoneOffset.ofHours(-5);
  private static final Set<LocalDate> HOLIDAYS=Set.of(
    LocalDate.parse("2026-12-08"),LocalDate.parse("2026-12-25"),LocalDate.parse("2027-01-01"),LocalDate.parse("2027-01-11"),LocalDate.parse("2027-03-22"),LocalDate.parse("2027-03-25"),LocalDate.parse("2027-03-26"),LocalDate.parse("2027-05-01"),LocalDate.parse("2027-05-10"),LocalDate.parse("2027-05-31"),LocalDate.parse("2027-06-07"),LocalDate.parse("2027-07-05"),LocalDate.parse("2027-07-20"),LocalDate.parse("2027-08-07"),LocalDate.parse("2027-08-16"),LocalDate.parse("2027-10-18"),LocalDate.parse("2027-11-01"),LocalDate.parse("2027-11-15"),LocalDate.parse("2027-12-08"),LocalDate.parse("2027-12-25"),LocalDate.parse("2028-01-01"),LocalDate.parse("2028-01-10"),LocalDate.parse("2028-03-20"),LocalDate.parse("2028-04-13"),LocalDate.parse("2028-04-14"),LocalDate.parse("2028-05-01"),LocalDate.parse("2028-05-29"),LocalDate.parse("2028-06-19"),LocalDate.parse("2028-06-26"),LocalDate.parse("2028-07-03"),LocalDate.parse("2028-07-20"));
  private final DatabaseClient db; private final TransactionalOperator tx; private final Clock clock;
  CdtService(DatabaseClient db,TransactionalOperator tx,Clock clock){this.db=db;this.tx=tx;this.clock=clock;}

  private record QuoteSequence(String estado,long id) {}
  Mono<Map<String,Object>> quote(String client,QuoteRequest q) {
    List<Map<String,String>> errors=validate(q); if(!errors.isEmpty())return Mono.error(new ApiException(HttpStatus.BAD_REQUEST,"DATOS_INVALIDOS","Revise los datos ingresados.",errors));
    return db.sql("SELECT estado, NEXT VALUE FOR CDT_SEQ AS seqval FROM cuenta WHERE numero=:n AND cliente_id=:c").bind("n",q.cuentaOrigen()).bind("c",client)
      .map((row,meta)->new QuoteSequence(row.get("estado",String.class),row.get("seqval",Long.class))).one()
      .switchIfEmpty(Mono.error(new ApiException(HttpStatus.FORBIDDEN,"CUENTA_NO_AUTORIZADA","La cuenta no pertenece al cliente.",List.of())))
      .flatMap(info->{if(!"ACTIVA".equals(info.estado()))return Mono.error(error(HttpStatus.UNPROCESSABLE_ENTITY,"CUENTA_NO_DISPONIBLE","La cuenta no está activa."));CdtRow c=calculate(info.id(),client,q);return insert(c).thenReturn(c.response());});
  }
  Mono<ConstitutionResult> constitute(String client,String id) {
    return findCdt(id,client).switchIfEmpty(Mono.defer(()->exists(id).flatMap(exists->Mono.error(exists?error(HttpStatus.FORBIDDEN,"CDT_NO_AUTORIZADO","El CDT no pertenece al cliente."):error(HttpStatus.NOT_FOUND,"CDT_NO_ENCONTRADO","No existe el CDT.")))))
      .flatMap(c->{if("ACTIVO".equals(c.estado()))return Mono.just(new ConstitutionResult(c.response(),false));
        if(clock.instant().isAfter(c.creado().plusSeconds(600)))return Mono.error(error(HttpStatus.CONFLICT,"COTIZACION_VENCIDA","La cotización venció."));
        return activate(c).flatMap(changed->{if(!changed)return findCdt(id,client).filter(a->"ACTIVO".equals(a.estado())).map(a->new ConstitutionResult(a.response(),false)).switchIfEmpty(Mono.error(error(HttpStatus.CONFLICT,"CONSTITUCION_EN_CURSO","No fue posible completar la constitución.")));
          return debit(c).flatMap(rows->{if(rows==0)return accountStatus(c).flatMap(status->Mono.error(status.equals("ACTIVA")?error(HttpStatus.UNPROCESSABLE_ENTITY,"SALDO_INSUFICIENTE","Saldo insuficiente."):error(HttpStatus.UNPROCESSABLE_ENTITY,"CUENTA_NO_DISPONIBLE","La cuenta no está activa.")));
            return allocateCertificate().flatMap(cert->db.sql("UPDATE cdt SET numero_certificado=:cert, constituido_en=:now WHERE id=:id")
              .bind("cert",cert).bind("now",OffsetDateTime.ofInstant(clock.instant(),ZoneOffset.UTC)).bind("id",id).fetch().rowsUpdated())
              .then(findCdt(id,client)).map(a->new ConstitutionResult(a.response(),true));});});})
      .as(tx::transactional);
  }

  private Mono<String> allocateCertificate(){return db.sql("SELECT NEXT VALUE FOR CERT_SEQ AS seqval").map((r,m)->"CB-2026-%07d".formatted(r.get("seqval",Long.class))).one();}
  private CdtRow calculate(long id,String client,QuoteRequest q){String tasa=rate(q.plazoDias(),q.monto());LocalDate open=LocalDate.ofInstant(clock.instant(),COLOMBIA),due=open.plusDays(q.plazoDias());while(!businessDay(due))due=due.plusDays(1);int days=(int)(due.toEpochDay()-open.toEpochDay());double factor=Math.pow(1+Double.parseDouble(tasa)/100,days/365d)-1;long gross=BigDecimal.valueOf(q.monto()).multiply(BigDecimal.valueOf(factor)).setScale(0,RoundingMode.DOWN).longValueExact();long tax=BigDecimal.valueOf(gross).multiply(new BigDecimal("0.04")).setScale(0,RoundingMode.DOWN).longValueExact();return new CdtRow("CDT-%06d".formatted(id),client,q.cuentaOrigen(),q.monto(),q.plazoDias(),tasa,open,due,days,gross,tax,q.monto()+gross-tax,q.pagoAlVencimiento(),clock.instant(),"COTIZADO",null,null);}
  private Mono<Long> insert(CdtRow c){return db.sql("INSERT INTO cdt(id,cliente_id,cuenta_origen,monto,plazo_dias,tasa_ea,fecha_apertura,fecha_vencimiento,dias_efectivos,rendimiento_bruto,retencion,valor_neto,pago,creado_en,estado) VALUES(:id,:client,:acct,:amount,:term,:rate,:open,:due,:days,:gross,:tax,:net,:pay,:created,:state)")
    .bind("id",c.id()).bind("client",c.clienteId()).bind("acct",c.cuenta()).bind("amount",c.monto()).bind("term",c.plazo()).bind("rate",c.tasa()).bind("open",c.apertura()).bind("due",c.vencimiento()).bind("days",c.dias()).bind("gross",c.bruto()).bind("tax",c.retencion()).bind("net",c.neto()).bind("pay",c.pago()).bind("created",OffsetDateTime.ofInstant(c.creado(),ZoneOffset.UTC)).bind("state",c.estado()).fetch().rowsUpdated();}
  private Mono<CdtRow> findCdt(String id,String client){return db.sql("SELECT * FROM cdt WHERE id=:id AND cliente_id=:client").bind("id",id).bind("client",client).map((r,m)->mapRow(r)).one();}
  private Mono<Boolean> exists(String id){return db.sql("SELECT id FROM cdt WHERE id=:id").bind("id",id).map((r,m)->true).one().defaultIfEmpty(false);}
  private Mono<Boolean> activate(CdtRow c){return db.sql("UPDATE cdt SET estado='ACTIVO' WHERE id=:id AND estado='COTIZADO'").bind("id",c.id()).fetch().rowsUpdated().map(n->n==1);}
  private Mono<Long> debit(CdtRow c){return db.sql("UPDATE cuenta SET saldo=saldo-:amount WHERE numero=:acct AND cliente_id=:client AND estado='ACTIVA' AND saldo>=:amount").bind("amount",c.monto()).bind("acct",c.cuenta()).bind("client",c.clienteId()).fetch().rowsUpdated();}
  private Mono<String> accountStatus(CdtRow c){return db.sql("SELECT estado FROM cuenta WHERE numero=:acct AND cliente_id=:client").bind("acct",c.cuenta()).bind("client",c.clienteId()).map((r,m)->r.get("estado",String.class)).one().defaultIfEmpty("INACTIVA");}
  private CdtRow mapRow(io.r2dbc.spi.Row r){return new CdtRow(r.get("id",String.class),r.get("cliente_id",String.class),r.get("cuenta_origen",String.class),r.get("monto",Long.class),r.get("plazo_dias",Integer.class),r.get("tasa_ea",String.class),r.get("fecha_apertura",LocalDate.class),r.get("fecha_vencimiento",LocalDate.class),r.get("dias_efectivos",Integer.class),r.get("rendimiento_bruto",Long.class),r.get("retencion",Long.class),r.get("valor_neto",Long.class),r.get("pago",String.class),r.get("creado_en",OffsetDateTime.class).toInstant(),r.get("estado",String.class),r.get("numero_certificado",String.class),Optional.ofNullable(r.get("constituido_en",OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null));}
  private List<Map<String,String>> validate(QuoteRequest q){List<Map<String,String>> e=new ArrayList<>();if(q==null){e.add(field("body","es obligatorio"));return e;}if(q.cuentaOrigen()==null||q.cuentaOrigen().isBlank())e.add(field("cuentaOrigen","es obligatoria"));if(q.monto()==null||q.monto()<1_000_000||q.monto()>500_000_000)e.add(field("monto","debe estar entre 1000000 y 500000000"));if(q.plazoDias()==null||q.plazoDias()<30||q.plazoDias()>540)e.add(field("plazoDias","debe estar entre 30 y 540"));if(!Set.of("ABONO_CUENTA","RENOVACION_AUTOMATICA").contains(Objects.toString(q.pagoAlVencimiento(),"")))e.add(field("pagoAlVencimiento","opción inválida"));return e;}
  private boolean businessDay(LocalDate d){return d.getDayOfWeek().getValue()<6&&!HOLIDAYS.contains(d);}
  private String rate(int d,long a){int row=d<90?0:d<180?1:d<360?2:3,band=a<50_000_000?0:1;String[][] rates={{"8.10","8.35"},{"9.20","9.45"},{"9.65","9.90"},{"10.05","10.30"}};return rates[row][band];}
  private Map<String,String> field(String f,String m){return Map.of("campo",f,"mensaje",m);}
  private ApiException error(HttpStatus s,String c,String m){return new ApiException(s,c,m,List.of());}
}

@RestController @RequestMapping("/v1/cdts")
class CdtController {
  private final CdtService service; CdtController(CdtService service){this.service=service;}
  @PostMapping("/cotizaciones") Mono<ResponseEntity<Map<String,Object>>> quote(@RequestHeader("X-Cliente-Id") String client,@RequestBody(required=false) QuoteRequest q){return service.quote(client,q).map(b->ResponseEntity.status(HttpStatus.CREATED).body(b));}
  @PostMapping("/{id}/constitucion") Mono<ResponseEntity<Map<String,Object>>> constitute(@RequestHeader("X-Cliente-Id") String client,@PathVariable String id){return service.constitute(client,id).map(r->ResponseEntity.status(r.created()?HttpStatus.CREATED:HttpStatus.OK).body(r.body()));}
}
@RestControllerAdvice
class ApiErrors {
  @ExceptionHandler(ApiException.class) ResponseEntity<ApiError> handle(ApiException e){return ResponseEntity.status(e.status).body(e.body);}
}


