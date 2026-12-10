package co.cordillera.cdt;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
