# Guía de extensión: «Mis CDT» paginado con valor causado

Esta guía supone que se mantiene el límite de un corte y que la consulta debe servir a clientes P- y E- sin procesar todos sus CDT a la vez.

## 1. Definir la consulta y el cursor

Agregar `GET /v1/cdts?limit=50&cursor=...`; el propietario sale siempre de `X-Cliente-Id`, nunca del parámetro `cliente`. Ordenar de forma estable por `(creado_en, id)` descendente. El cursor opaco contiene esos dos valores, se valida en servidor y se entrega como `nextCursor`; devolver `{items, nextCursor}`. Limitar `limit` (por ejemplo, máximo 100) y validar valores inválidos con formato de error común.

No usar `OFFSET` profundo: para E-7001 hay miles de CDT por persona. Crear un índice compuesto `(cliente_id, creado_en, id)` y comprobar con `EXPLAIN` que cada página busca por prefijo de propietario y posición del cursor.

## 2. Leer solo las columnas de pantalla

La query filtra por `cliente_id` del principal, toma `limit+1` para saber si hay próxima página y selecciona únicamente lo requerido en la tarjeta: id, estado, número enmascarado, monto, fechas, tasa y certificado. Nunca agregar en memoria una consulta por CDT. Resolver el calendario y valores causados en lote o en datos diarios ya precalculados, no con `flatMap` contra el servicio corporativo.

El valor causado según el glosario es el rendimiento bruto hasta el cierre del día anterior. Para cada CDT usar `días calendario = max(0, fechaLocalAyer - fechaApertura)` y la misma EA persistida al constituir. Guardar un snapshot diario (`fecha_valor`, `valor_causado`) reduce cálculo repetido y hace comparable el resultado; procesarlo en batch acotado, con reanudación y telemetría. No recalcular una tasa histórica con la tabla de hoy.

## 3. Mantener API no bloqueante y ligera

Usar R2DBC/Flux con `limit+1`, `map` puro y sin bloqueantes. Si el calendario sigue siendo externo, consultar un rango completo por lote y cachearlo por fecha/publicación, con timeout, breaker, backoff y concurrencia explícita. Respuesta comprimible y pequeña, headers de caché con clave `(cliente, página, fecha de causado)` solo si seguridad y caducidad quedan claras. No registrar cuenta, saldo, monto ni el cuerpo.

Crear DTO separado de la entidad; ocultar todos los dígitos de la cuenta excepto los últimos cuatro, y revisar que cada ID solicitado también tenga dueño actual. La autorización de página no reemplaza la autorización por ID.

## 4. Pantalla Angular

Crear una sección «Mis CDT» bajo el flujo existente con estado de carga, vacío y error accesibles. Renderizar solo `items`; botón «Cargar más» obtiene el cursor y agrega la página, evita llamadas por tarjeta y bloquea dobles clics. Usar `AbortController`/cancelación al salir; no usar polling de 30 segundos. Si se requiere actualización, botón manual y etiqueta de fecha/hora de causado. No persistir la respuesta en `localStorage` ni `sessionStorage`.

Todos los mensajes de error deben ser comprensibles y no exponer SQL ni excepciones. Mantener foco en el botón tras la carga, anunciar la cantidad añadida en `aria-live` y revisar teclado móvil.

## 5. Pruebas antes de integrar

- API: páginas primera, siguiente y vacía; cursores mal formados; límite máximo; aislamiento entre P-/E-; cuenta enmascarada; no se filtra el principal por query param.
- Cálculo: apertura hoy/ayer, vencimiento, años bisiestos y mismo valor bajo recalculo con idéntica fecha local; truncamiento del peso.
- Seguridad/concurrencia: prueba de que la petición de un cliente no devuelve el CDT de otro; dos solicitudes con cursor no alteran orden ni duplican elementos.
- Rendimiento: medir 50 clientes concurrentes, P-/E- por separado, page size típico y máximo; reportar p50/p95/p99, bytes y consultas. Criterio inicial p95 <=150 ms en desarrollo; investigar antes de subir pool/concurrencia.
- Cliente: prueba de carga de la siguiente página, cancelación, errores y accesibilidad axe en estados loading/loaded/empty/error; revisión manual con teclado, NVDA, Firefox y Edge.

## 6. Secuencia de implementación

1. Definir DTO/cursor e índice de DB.
2. Implementar consulta reactiva paginada y pruebas de autorización.
3. Añadir cálculo/snapshot diario con versión de tasa/calendario.
4. Crear cliente paginado sin polling ni almacenamiento local.
5. Medir P-/E-, ajustar tamaño de página y recién entonces abrir el endpoint para más tráfico.
