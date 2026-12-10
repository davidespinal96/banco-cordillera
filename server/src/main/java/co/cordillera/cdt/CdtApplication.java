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
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@SpringBootApplication
public class CdtApplication {
  public static void main(String[] args) { SpringApplication.run(CdtApplication.class, args); }
  @Bean CdtService cdtService(DatabaseClient db, TransactionalOperator tx) { return new CdtService(db, tx, Clock.systemUTC()); }
}

record QuoteRequest(String cuentaOrigen, Long monto, Integer plazoDias, String pagoAlVencimiento) {}
record ConstitutionResult(Map<String,Object> body, boolean created) {}
record ApiError(String codigo, String mensaje, List<Map<String,String>> campos) {}
record CdtRow(String id, String clienteId, String cuenta, long monto, int plazo, String tasa,
               LocalDate apertura, LocalDate vencimiento, int dias, long bruto, long retencion,
               long neto, String pago, String tasaVersion, String calendarioVersion, Instant creado,
               String estado, String certificado, Instant constituido) {
  Map<String,Object> response() {
    Map<String,Object> m = new LinkedHashMap<>();
    m.put("id", id); m.put("estado", estado);
    m.put("cuentaOrigen", "XXXXXX" + cuenta.substring(cuenta.length()-4));
    m.put("monto", monto); m.put("plazoDias", plazo); m.put("tasaEA", tasa);
    m.put("fechaApertura", apertura.toString()); m.put("fechaVencimiento", vencimiento.toString());
    m.put("diasEfectivos", dias); m.put("rendimientoBruto", bruto); m.put("retencion", retencion);
    m.put("valorNetoVencimiento", neto); m.put("pagoAlVencimiento", pago);
    m.put("vigenteHasta", creado.plusSeconds(600).toString());
    if (certificado != null) m.put("numeroCertificado", certificado);
    if (constituido != null) m.put("constituidoEn", constituido.toString());
    return m;
  }
}
class ApiException extends RuntimeException {
  final HttpStatus status; final ApiError body;
  ApiException(HttpStatus s, String c, String m, List<Map<String,String>> f) { super(m); status=s; body=new ApiError(c,m,f); }
}

class CdtService {
  private static final ZoneOffset COLOMBIA = ZoneOffset.ofHours(-5);
  private final DatabaseClient db;
  private final TransactionalOperator tx;
  private final Clock clock;
  private final Map<String,Mono<CalendarSnapshot>> calendarCache = new ConcurrentHashMap<>();

  private record QuoteContext(String estado, long id, BigDecimal tasa, String tasaVersion, String calendarioVersion) {}
  private record CalendarRange(LocalDate desde, LocalDate hasta) {}
  private record CalendarSnapshot(LocalDate desde, LocalDate hasta, Set<LocalDate> festivos) {}

  CdtService(DatabaseClient db, TransactionalOperator tx, Clock clock) { this.db=db; this.tx=tx; this.clock=clock; }

  Mono<Map<String,Object>> quote(String client, QuoteRequest q) {
    List<Map<String,String>> errors=validate(q);
    if (!errors.isEmpty()) return Mono.error(new ApiException(HttpStatus.BAD_REQUEST,"DATOS_INVALIDOS","Revise los datos ingresados.",errors));
    Instant now=clock.instant();
    return db.sql("""
        SELECT c.estado, NEXT VALUE FOR CDT_SEQ AS seqval,
               r.tasa_ea, r.version AS tasa_version, cp.version AS calendario_version
        FROM cuenta c
        LEFT JOIN tasa_publicacion tp
          ON tp.publicada_en=(SELECT MAX(p.publicada_en) FROM tasa_publicacion p WHERE p.publicada_en<=:ahora)
        LEFT JOIN tasa_cdt r ON r.version=tp.version
          AND :plazo BETWEEN r.plazo_desde AND r.plazo_hasta
          AND :monto BETWEEN r.monto_desde AND r.monto_hasta
        LEFT JOIN calendario_publicacion cp
          ON cp.publicada_en=(SELECT MAX(p.publicada_en) FROM calendario_publicacion p WHERE p.publicada_en<=:ahora)
        WHERE c.numero=:numero AND c.cliente_id=:cliente
        ORDER BY r.id DESC LIMIT 1
        """)
      .bind("ahora", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
      .bind("plazo", q.plazoDias()).bind("monto", q.monto())
      .bind("numero", q.cuentaOrigen()).bind("cliente", client)
      .map((row,meta)->new QuoteContext(row.get("estado",String.class), row.get("seqval",Long.class),
          row.get("tasa_ea",BigDecimal.class), row.get("tasa_version",String.class), row.get("calendario_version",String.class)))
      .one()
      .switchIfEmpty(Mono.error(error(HttpStatus.FORBIDDEN,"CUENTA_NO_AUTORIZADA","La cuenta no pertenece al cliente.")))
      .flatMap(context->{
        if (!"ACTIVA".equals(context.estado())) return Mono.error(error(HttpStatus.UNPROCESSABLE_ENTITY,"CUENTA_NO_DISPONIBLE","La cuenta no está activa."));
        if (context.tasa()==null || context.tasaVersion()==null) return Mono.error(error(HttpStatus.SERVICE_UNAVAILABLE,"TASA_NO_DISPONIBLE","No hay una tabla de tasas vigente para estos datos."));
        if (context.calendarioVersion()==null) return Mono.error(error(HttpStatus.SERVICE_UNAVAILABLE,"CALENDARIO_NO_DISPONIBLE","No hay un calendario vigente."));
        return calendar(context.calendarioVersion()).flatMap(cal->{
          CdtRow c=calculate(context,cal,client,q,now);
          return insert(c).thenReturn(c.response());
        });
      });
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

  private Mono<CalendarSnapshot> calendar(String version) {
    return calendarCache.computeIfAbsent(version, v ->
      db.sql("SELECT vigente_desde,vigente_hasta FROM calendario_publicacion WHERE version=:version")
        .bind("version",v).map((r,m)->new CalendarRange(r.get("vigente_desde",LocalDate.class),r.get("vigente_hasta",LocalDate.class))).one()
        .switchIfEmpty(Mono.error(error(HttpStatus.SERVICE_UNAVAILABLE,"CALENDARIO_NO_DISPONIBLE","No existe la versión de calendario.")))
        .flatMap(range->db.sql("SELECT fecha FROM festivo WHERE version=:version").bind("version",v)
          .map((r,m)->r.get("fecha",LocalDate.class)).all().collect(Collectors.toUnmodifiableSet())
          .map(dates->new CalendarSnapshot(range.desde(),range.hasta(),dates)))
        .cache());
  }

  private Mono<String> allocateCertificate() { return db.sql("SELECT NEXT VALUE FOR CERT_SEQ AS seqval").map((r,m)->"CB-2026-%07d".formatted(r.get("seqval",Long.class))).one(); }
  private CdtRow calculate(QuoteContext context,CalendarSnapshot calendar,String client,QuoteRequest q,Instant created) {
    LocalDate open=LocalDate.ofInstant(created,COLOMBIA), baseDue=open.plusDays(q.plazoDias());
    if (open.isBefore(calendar.desde()) || baseDue.isAfter(calendar.hasta())) throw error(HttpStatus.SERVICE_UNAVAILABLE,"CALENDARIO_FUERA_DE_VIGENCIA","El plazo sale de la cobertura del calendario vigente.");
    LocalDate due=baseDue; while(!businessDay(due,calendar.festivos())) due=due.plusDays(1);
    if(due.isAfter(calendar.hasta())) throw error(HttpStatus.SERVICE_UNAVAILABLE,"CALENDARIO_FUERA_DE_VIGENCIA","El vencimiento sale de la cobertura del calendario vigente.");
    int days=(int)(due.toEpochDay()-open.toEpochDay());
    String rate=context.tasa().setScale(2,RoundingMode.UNNECESSARY).toPlainString();
    double factor=Math.pow(1+Double.parseDouble(rate)/100,days/365d)-1;
    long gross=BigDecimal.valueOf(q.monto()).multiply(BigDecimal.valueOf(factor)).setScale(0,RoundingMode.DOWN).longValueExact();
    long tax=BigDecimal.valueOf(gross).multiply(new BigDecimal("0.04")).setScale(0,RoundingMode.DOWN).longValueExact();
    return new CdtRow("CDT-%06d".formatted(context.id()),client,q.cuentaOrigen(),q.monto(),q.plazoDias(),rate,open,due,days,gross,tax,q.monto()+gross-tax,q.pagoAlVencimiento(),context.tasaVersion(),context.calendarioVersion(),created,"COTIZADO",null,null);
  }
  private Mono<Long> insert(CdtRow c) {
    return db.sql("INSERT INTO cdt(id,cliente_id,cuenta_origen,monto,plazo_dias,tasa_ea,fecha_apertura,fecha_vencimiento,dias_efectivos,rendimiento_bruto,retencion,valor_neto,pago,tasa_publicacion_version,calendario_version,creado_en,estado) VALUES(:id,:client,:acct,:amount,:term,:rate,:open,:due,:days,:gross,:tax,:net,:pay,:rateVersion,:calendarVersion,:created,:state)")
      .bind("id",c.id()).bind("client",c.clienteId()).bind("acct",c.cuenta()).bind("amount",c.monto()).bind("term",c.plazo()).bind("rate",c.tasa()).bind("open",c.apertura()).bind("due",c.vencimiento()).bind("days",c.dias()).bind("gross",c.bruto()).bind("tax",c.retencion()).bind("net",c.neto()).bind("pay",c.pago()).bind("rateVersion",c.tasaVersion()).bind("calendarVersion",c.calendarioVersion()).bind("created",OffsetDateTime.ofInstant(c.creado(),ZoneOffset.UTC)).bind("state",c.estado()).fetch().rowsUpdated();
  }
  private Mono<CdtRow> findCdt(String id,String client){return db.sql("SELECT * FROM cdt WHERE id=:id AND cliente_id=:client").bind("id",id).bind("client",client).map((r,m)->mapRow(r)).one();}
  private Mono<Boolean> exists(String id){return db.sql("SELECT id FROM cdt WHERE id=:id").bind("id",id).map((r,m)->true).one().defaultIfEmpty(false);}
  private Mono<Boolean> activate(CdtRow c){return db.sql("UPDATE cdt SET estado='ACTIVO' WHERE id=:id AND estado='COTIZADO'").bind("id",c.id()).fetch().rowsUpdated().map(n->n==1);}
  private Mono<Long> debit(CdtRow c){return db.sql("UPDATE cuenta SET saldo=saldo-:amount WHERE numero=:acct AND cliente_id=:client AND estado='ACTIVA' AND saldo>=:amount").bind("amount",c.monto()).bind("acct",c.cuenta()).bind("client",c.clienteId()).fetch().rowsUpdated();}
  private Mono<String> accountStatus(CdtRow c){return db.sql("SELECT estado FROM cuenta WHERE numero=:acct AND cliente_id=:client").bind("acct",c.cuenta()).bind("client",c.clienteId()).map((r,m)->r.get("estado",String.class)).one().defaultIfEmpty("INACTIVA");}
  private CdtRow mapRow(io.r2dbc.spi.Row r){return new CdtRow(r.get("id",String.class),r.get("cliente_id",String.class),r.get("cuenta_origen",String.class),r.get("monto",Long.class),r.get("plazo_dias",Integer.class),r.get("tasa_ea",String.class),r.get("fecha_apertura",LocalDate.class),r.get("fecha_vencimiento",LocalDate.class),r.get("dias_efectivos",Integer.class),r.get("rendimiento_bruto",Long.class),r.get("retencion",Long.class),r.get("valor_neto",Long.class),r.get("pago",String.class),r.get("tasa_publicacion_version",String.class),r.get("calendario_version",String.class),r.get("creado_en",OffsetDateTime.class).toInstant(),r.get("estado",String.class),r.get("numero_certificado",String.class),Optional.ofNullable(r.get("constituido_en",OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null));}
  private List<Map<String,String>> validate(QuoteRequest q){List<Map<String,String>> e=new ArrayList<>();if(q==null){e.add(field("body","es obligatorio"));return e;}if(q.cuentaOrigen()==null||q.cuentaOrigen().isBlank())e.add(field("cuentaOrigen","es obligatoria"));if(q.monto()==null||q.monto()<1_000_000||q.monto()>500_000_000)e.add(field("monto","debe estar entre 1000000 y 500000000"));if(q.plazoDias()==null||q.plazoDias()<30||q.plazoDias()>540)e.add(field("plazoDias","debe estar entre 30 y 540"));if(!Set.of("ABONO_CUENTA","RENOVACION_AUTOMATICA").contains(Objects.toString(q.pagoAlVencimiento(),"")))e.add(field("pagoAlVencimiento","opción inválida"));return e;}
  private boolean businessDay(LocalDate d,Set<LocalDate> holidays){return d.getDayOfWeek().getValue()<6&&!holidays.contains(d);}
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
