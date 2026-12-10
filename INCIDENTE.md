# Incidente del 3 de noviembre de 2026

## Resumen

La degradación de «Mis CDT» y de apertura duró 39 minutos, desde que el servicio se vio inestable poco después de las 08:00 COT hasta la mitigación a las 08:40 COT. La causa raíz fue el patrón de llamadas de la API 2.7 al servicio de calendario: una consulta por cada CDT, ejecutada sin límite efectivo de concurrencia en paralelo, reintentada hasta tres veces, más el refresco de la pantalla cada 30 segundos. La carga concentrada del primer día hábil tras festivo saturó tanto el pool HTTP compartido como el cupo del calendario.

## Cronología

Las horas del extracto están en UTC; se convierten a hora de Colombia restando cinco horas.

| UTC | COT | Evidencia y efecto |
|---|---|---|
| 13:00:04 | 08:00:04 | Línea 01: empieza el lote de vencimientos, 21.406 CDT de 31-oct, 01-nov y 02-nov. |
| 13:00:52 | 08:00:52 | Línea 02: termina en 48 s; 17.950 renovados, 3.456 abonados, 0 errores. |
| 13:01:10 | 08:01:10 | Línea 03: consulta de persona P-1001 responde en 61 ms. |
| 13:01:12–13:01:14 | 08:01:12–08:01:14 | Líneas 04–08: empieza consulta E-7001; el pool llega a 50/50 conexiones y 100/100 en espera; aparecen 8.904 errores de cola llena, reintentos y 429 del calendario. |
| 13:01:18–13:01:22 | 08:01:18–08:01:22 | Líneas 09–11: la pantalla E-7001 sigue cargando y refresca cada 30 s; una apertura falla por calendario; la consulta E-7001 responde en 9.146 ms con 21 MB. |
| 13:01:30 | 08:01:30 | Línea 12: calendario al 94 % CPU con 3 réplicas. |
| 13:01:41–13:01:45 | 08:01:41–08:01:45 | Líneas 13–17: nuevas consultas E-* y otra apertura responden con 503; RUM registra error en Abrir CDT. |
| 13:02:03 | 08:02:03 | Línea 19: base R2DBC solo 6/20 conexiones activas y consulta más lenta de 38 ms. |
| 13:03:00 | 08:03:00 | Línea 23: se amplía el cupo calendario 400→1.200 rps y réplicas 3→9. |
| 13:03:41–13:06:40 | 08:03:41–08:06:40 | Líneas 24–27: siguen los 429 y los 503. La ampliación no elimina el patrón que multiplica solicitudes. |
| 13:04:10 | 08:04:10 | Línea 26: caché de 5 min para GET de Mis CDT. No corrige las aperturas ni el trabajo ya disparado y permite datos temporalmente obsoletos. |
| 13:40:00 | 08:40:00 | Línea 29: se desactiva el refresco automático y se suspende Mis CDT para clientes E-*; el servicio vuelve a estabilidad. |
| 13:40:31 | 08:40:31 | Línea 30: una apertura vuelve a responder 201 en 142 ms. |

## Causa raíz y capa

En la API 2.7, `GET /v1/cdts?cliente=...` consulta el calendario corporativo para cada CDT y calcula valor causado en el servidor. Al lanzar el trabajo con `flatMap` sin concurrencia acotada, una tesorería E-* con mediana de 2.900 CDT y máximo de 14.812 provoca miles de solicitudes al calendario. La pantalla «Mis CDT» vuelve a pedir la colección cada 30 segundos, lo que repite la expansión; los reintentos hasta tres veces multiplican la presión durante los 429. Apertura usa el mismo cliente HTTP/cupo de calendario, por eso también queda afectada.

La capa raíz es el diseño de integración en servidor (fan-out por registro, reintentos y pool/cupo compartidos); el cliente amplifica el problema con el sondeo automático y la respuesta monolítica de 21 MB aumenta latencia y transferencia. No hay evidencia de que el lote de vencimientos haya fallado: terminó sin errores antes del inicio de la cascada.

## Hipótesis descartadas

- **Base de datos saturada:** línea 19 informa solo 6/20 conexiones activas y consulta más lenta de 38 ms; no coincide con el cuello de botella observado.
- **Heap o pausas de GC:** línea 18 reporta heap al 58 % y pausa de 42 ms, insuficiente para explicar 39 minutos de 429 y cola HTTP llena.
- **Batch de vencimientos fallido:** línea 02 informa fin, 21.406 procesados y cero errores.
- **Fallo únicamente visual:** línea 17 refleja el 503, pero líneas 05–08, 12, 15 y 21 muestran saturación y rechazos en la dependencia corporativa desde el servidor.
- **Un pico aislado resuelto al duplicar réplicas/cupo:** líneas 24–25 muestran 15.930 respuestas 429 y 503 después del cambio de 13:03; el ajuste no elimina el fan-out, reintentos ni polling.

## Corrección

**Inmediata aplicada según registros:** aumentar cupo y réplicas; añadir caché de cinco minutos en GET; a las 08:40, apagar refresco automático y deshabilitar temporalmente Mis CDT para E-*. Esta última medida estabiliza el sistema, a costa de disponibilidad para ese segmento.

**Permanente recomendada:** eliminar la consulta de calendario por CDT; precalcular el valor causado una vez al día o usar una API de calendario por lote/cache de rango; paginar Mis CDT por cursor con proyección mínima; acotar concurrencia del trabajo que quede; aplicar backoff exponencial con jitter y respetar `Retry-After`; un circuit breaker y cuotas/pools separados por tipo de operación; limitar tamaño/respuesta; retirar polling frecuente en pantalla y refrescar bajo demanda o con intervalo con backoff y pausa al ocultar; añadir métricas de fan-out, cola, latencia, 429, tamaño y segmentar alertas P-/E-.

## Cómo este corte reduce la repetición

Cotización/constitución calcula vencimiento con una lista de festivos local, sin llamar a un calendario corporativo por solicitud. Las escrituras R2DBC son acotadas y atómicas, no hay endpoints que hagan fan-out ni la pantalla encuesta una lista cada 30 s. Al agregar Mis CDT, se debe seguir `GUIA-EXTENSION.md` para paginar y evitar una llamada por elemento. El corte no prueba por sí solo escalado multi-instancia ni una carga productiva; H2 es una base local de revisión.
