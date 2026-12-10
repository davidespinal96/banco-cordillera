# Registro de decisiones — DS-FS-20261209-lyhv
Inicio: 2026-12-10 13:31:13 -05:00 · Fin de la Parte 1: 2026-12-10 13:55:11 -05:00 · Fin: 2026-12-10 14:10:42 -05:00

## Supuestos
| # | Supuesto | Por qué lo asumí | Qué cambiaría si es falso |
|---|---|---|---|
| S-01 | La sesión se representa únicamente con el encabezado X-Cliente-Id y en Angular es P-1001. | El enunciado define una sesión simulada y no solicita proveedor de autenticación. | Sustituir el encabezado confiable por el principal emitido por el componente de autenticación. |
| S-02 | Los saldos, CDT y tasas del enunciado son datos de demostración y no representan reglas adicionales. | Son los únicos insumos permitidos. | Cargar datos y reglas de la fuente institucional al integrar el banco real. |
| S-03 | La cuenta puede cotizar aunque el saldo actual sea insuficiente; el saldo se valida y debita al constituir. | El contrato describe explícitamente el error de saldo en constitución y exige no alterar saldos ante rechazos. | Bloquear antes la cotización si negocio exige saldo disponible al simular. |
| S-04 | Los campos de rendimiento de CDT iniciales se derivan con la fórmula dada y las fechas publicadas. | El ejemplo no incluye esos valores, pero el esquema necesita guardarlos para la consulta futura. | Reemplazarlos por los valores certificados de la fuente original si difieren. |

## Decisiones
### D-01 Stack reactivo
- **Tema:** stack
- **Contexto:** El servidor debe ser Spring Boot 3 con Spring WebFlux, Java 17+; el cliente Angular 17+.
- **Alternativas consideradas:** Spring MVC simplifica el modelo tradicional pero incumple la restricción reactiva; Node unifica el lenguaje pero incumple Java/Spring; WebFlux con R2DBC cumple contrato y no bloquea el event loop con acceso JDBC.
- **Decisión:** Java 17 como release, Spring Boot 3.5.16, WebFlux, Reactor y Angular 19 con TypeScript.
- **Por qué:** Las rutas HTTP devuelven Mono y la base se accede mediante R2DBC; Angular es el marco obligatorio y el cliente usa formularios reactivos.
- **Consecuencias y trade-offs:** Se aumenta el costo de aprendizaje frente a MVC, y se gana una cadena no bloqueante acorde al requisito. La versión de Java observada fue 21.0.12.
- **Dónde se ve:** `server/pom.xml`, `server/src/main/java/co/cordillera/cdt/CdtApplication.java`, `client/`.

### D-02 Persistencia local
- **Tema:** datos
- **Contexto:** Las cuentas y CDT deben sobrevivir reinicios locales y las escrituras deben ser transaccionales.
- **Alternativas consideradas:** Mapas son rápidos pero pierden datos al reiniciar y no coordinan varias instancias; PostgreSQL da una base más cercana a producción pero obliga a levantar un contenedor; H2 en archivo funciona localmente con un solo comando y R2DBC.
- **Decisión:** H2 file en `server/data/cdt`, inicializado desde `schema.sql` y `data.sql`; semilla idempotente que no reinicia saldos existentes.
- **Por qué:** Reduce instalación y permite persistencia local verificable sin quitar la interfaz reactiva de base.
- **Consecuencias y trade-offs:** H2 es de un solo nodo y no sustituye PostgreSQL para producción; los insumos de prueba se cargan una vez por base nueva.
- **Dónde se ve:** `server/src/main/resources/application.properties`, `schema.sql`, `data.sql`.

### D-03 Débito y concurrencia
- **Tema:** patrón | seguridad
- **Contexto:** Dos CDT pueden competir por una cuenta; la misma cotización puede recibir constituciones simultáneas.
- **Alternativas consideradas:** leer-modificar-escribir en Java puede perder actualizaciones; `synchronized` solo coordina una JVM; una transacción con actualización condicional del saldo y transición condicional de estado protege las filas en la base.
- **Decisión:** `TransactionalOperator`; el estado cotizado cambia con `WHERE estado='COTIZADO'`; el débito usa `saldo >= monto` y `estado='ACTIVA'`. Un fallo lanza error para revertir estado y saldo. La segunda solicitud del mismo ID devuelve el certificado ya creado.
- **Por qué:** La base arbitra el saldo compartido y la cotización solo pasa una vez a activa. No se hace ninguna escritura antes de las validaciones de identidad y vigencia.
- **Consecuencias y trade-offs:** La contención la gestiona H2; se configura un pool máximo de 50 para el escenario de prueba. Un escenario multi-nodo real requiere probar aislamiento y pool en el motor de producción.
- **Dónde se ve:** `CdtService.constitute`, `activate`, `debit` y pruebas de carrera.

### D-04 Cotización inmutable
- **Tema:** arquitectura | datos
- **Contexto:** El certificado debe repetir exactamente lo aceptado aunque cambie la tabla de tasas después.
- **Alternativas consideradas:** recalcular al constituir puede cambiar tasa/valores; almacenar solo el monto reduce filas pero pierde evidencia; persistir tasa, plazo, fechas, rendimiento, retención, neto y pago permite reproducir condiciones.
- **Decisión:** La cotización guarda todos los valores calculados y se constituye desde esos campos durante diez minutos, una sola vez.
- **Por qué:** Las condiciones y el tiempo de vigencia vienen del contrato del endpoint.
- **Consecuencias y trade-offs:** Cada simulación válida crea una fila COTIZADO aunque el cliente luego edite; las cotizaciones vencidas necesitan política de retención/limpieza fuera de este corte.
- **Dónde se ve:** tabla `cdt`, cotización y constitución en `CdtService`.

### D-05 Tasas, fechas y truncamiento
- **Tema:** datos | otro
- **Contexto:** La tasa depende del plazo y del tramo de monto; vencimientos no hábiles avanzan al siguiente día hábil colombiano.
- **Alternativas consideradas:** consultar calendario externo por cotización agrega latencia y dependencia; descargar tasas al navegador reproduce el incidente de discrepancia; tablas locales permiten responder desde la versión publicada cargada.
- **Decisión:** Las publicaciones de tasas y calendarios se guardan en tablas versionadas (tasa_publicacion, tasa_cdt, calendario_publicacion, festivo). La cotización selecciona la publicación vigente a su instante de creación, calcula fechas en UTC−5 y trunca rendimiento y retención al peso.
- **Por qué:** El banco entrega una única fuente de verdad al usuario y no necesita una llamada externa para el calendario.
- **Consecuencias y trade-offs:** El CDT guarda las versiones de tasa y calendario utilizadas para reproducir la decisión. La cobertura del calendario semilla llega hasta julio de 2028; al extenderla se debe cargar una nueva versión con sus fechas de vigencia. Las referencias se cargan en data.sql; todavía no hay interfaz administrativa para publicar cambios.
- **Dónde se ve:** schema.sql, data.sql, CdtService.quote, calendar y columnas de versión en cdt.

### D-06 Identidad y datos sensibles
- **Tema:** seguridad
- **Contexto:** El cliente se simula por X-Cliente-Id; el número de cuenta y montos no deben aparecer en logs o en almacenamiento web.
- **Alternativas consideradas:** aceptar el cliente del cuerpo permite suplantación; tomarlo del encabezado permite probar el principal simulado; ofuscar la cuenta solo en pantalla no protege respuestas.
- **Decisión:** La cuenta se consulta por cliente y estado en servidor, el CDT por propietario, el JSON responde solo últimos cuatro dígitos, y Angular no usa localStorage/sessionStorage. No se agregan logs de cuerpo.
- **Por qué:** La autorización se aplica en el límite de servicio y la respuesta HTTP ya está enmascarada.
- **Consecuencias y trade-offs:** El encabezado es manipulable y solo es seguro para este simulador; la autenticación real debe validar un token y asociar el principal en middleware.
- **Dónde se ve:** consultas SQL por `cliente_id`, `CdtRow.response`, `client/src/app/app.component.ts`.

### D-07 Previsualización del cliente
- **Tema:** diseño | rendimiento
- **Contexto:** Se deben mostrar condiciones en vivo, pero la cotización oficial debe provenir de API.
- **Alternativas consideradas:** duplicar el cálculo en TypeScript puede divergir de la tasa del banco; esperar a enviar el formulario impide previsualizar mientras escribe; usar cotización remota con espera reduce el riesgo de divergencia.
- **Decisión:** Formularios reactivos envían una cotización al servidor tras 450 ms de pausa y muestran la respuesta canónica; aceptar constituye ese ID.
- **Por qué:** La misma respuesta que ve el cliente es la que luego se certifica.
- **Consecuencias y trade-offs:** Cambios válidos generan cotizaciones huérfanas y consumen escrituras. Para producción conviene separar simulación sin persistir y emitir la cotización solo al confirmar, o cancelar/expirar la anterior.
- **Dónde se ve:** `client/src/app/app.component.ts`.

### D-08 Accesibilidad
- **Tema:** diseño | pruebas
- **Contexto:** La pantalla debe alcanzar WCAG 2.2 AA y comunicar errores junto a los campos.
- **Alternativas consideradas:** diseño custom con muchos controles aumenta riesgo y tiempo; controles HTML nativos ofrecen teclado y semántica inicial; axe detecta fallos automáticos pero no reemplaza revisión manual.
- **Decisión:** Una pantalla de controles nativos con etiquetas explícitas, región de sesión que muestra P-1001, errores `aria-live`, alerta general `role=alert`, foco visible y `axe-core` en ChromeHeadless.
- **Por qué:** Conserva semántica y es verificable en los estados inicial, cotizado y certificado. Tras una constitución, vacía todos los controles y conserva aparte la divulgación aceptada y el certificado.
- **Consecuencias y trade-offs:** axe no certifica navegación completa, lectores de pantalla, zoom ni contraste percibido. El usuario confirmó que la app carga en Firefox; falta una revisión manual completa con NVDA/VoiceOver, zoom y contraste.
- **Dónde se ve:** `client/src/app/app.component.html`, `styles.css`, `app.component.spec.ts`.

### D-09 Verificación
- **Tema:** pruebas | rendimiento
- **Contexto:** Deben probarse reglas, seguridad, concurrencia, p95 y accesibilidad.
- **Alternativas consideradas:** pruebas solo de funciones no atraviesan HTTP/DB; prueba de integración con WebTestClient cubre el corte; carga con 50 llamadas dentro de la suite ofrece una señal reproducible, aunque no un benchmark de producción.
- **Decisión:** 9 pruebas de integración Spring; dos miden p95 de 50 cotizaciones y constituciones concurrentes; 6 pruebas Angular cubren sesión visible, validación, request y reintento, limpieza tras constitución, certificado y axe. Base de pruebas H2 en memoria, separada del archivo local.
- **Por qué:** Cubre reglas críticas con poco setup y un único comando raíz.
- **Consecuencias y trade-offs:** Las últimas mediciones en H2 con 50 solicitudes concurrentes y cinco calentamientos dieron cotización p50/p95/máximo 70,6/92,4/99,8 ms (objetivo 150 ms) y constitución 55,3/97,6/105,2 ms (objetivo 300 ms). Una corrida previa de cotización llegó a p95 211,7 ms; la variación puede depender de carga del equipo, sin aislamiento experimental. Son señales locales, no un benchmark del motor productivo.
- **Dónde se ve:** `server/src/test`, `client/src/app/app.component.spec.ts`, `test-all.cmd`.

## Lo que dejé fuera y por qué

- «Mis CDT» paginado con valor causado, por orden del enunciado; queda especificado en `GUIA-EXTENSION.md`.
- Una consulta no persistente de simulación para no crear filas por cada cambio; se acepta la consecuencia para mantener una respuesta canónica desde API.
- Seguridad productiva, observabilidad, limpieza de cotizaciones vencidas, publicación administrativa de tasas/festivos, despliegue cloud e integración real de calendario/auth, porque exceden el corte y el tiempo.
- Revisión visual en Chrome y Edge; el usuario confirmó que la app carga en Firefox. Falta una evaluación manual completa de accesibilidad con teclado y tecnología asistiva; axe automatizado pasó en ChromeHeadless.

## Si tuviera más tiempo

1. Separar la simulación no persistente de la emisión de la cotización aceptada para reducir filas huérfanas.
2. Añadir una interfaz/proceso operativo para publicar versiones de tasas y calendarios, con validación de cobertura y auditoría; añadir pruebas de expiración con reloj controlado y leer de nuevo la cuenta tras reinicio del proceso.
3. Ejecutar carga con p95/p99 y mezcla de constituciones, medir con H2 y PostgreSQL, y probar aislamiento.
4. Completar el examen manual WCAG con lector de pantalla, teclado, zoom y Firefox/Edge.
5. Añadir vencimiento/limpieza de cotizaciones huérfanas y una guía de operación.


## Seguimiento posterior a la prueba

### D-10 Separación de responsabilidades en Java
- **Tema:** arquitectura | mantenibilidad
- **Contexto:** El primer corte agrupó el arranque, modelos, servicio, controlador y errores en CdtApplication.java.
- **Alternativas consideradas:** Mantener un único archivo reduce navegación inicial pero mezcla responsabilidades y dificulta cambios; separar por responsabilidad añade archivos y facilita ubicar, revisar y probar cada parte.
- **Decisión:** Separar el arranque en CdtApplication.java, modelos en CdtModels.java, lógica en CdtService.java, endpoints en CdtController.java y errores en ApiException.java/ApiErrors.java.
- **Por qué:** La estructura por responsabilidad es más fácil de mantener y extender. La concentración original fue un atajo por tiempo, no una decisión técnica deliberada.
- **Consecuencias y trade-offs:** Aumenta el número de archivos sin cambiar el comportamiento observable; la compilación de fuentes y pruebas se verificó después del movimiento.
- **Dónde se ve:** server/src/main/java/co/cordillera/cdt/.
