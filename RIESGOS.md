# Riesgos técnicos del corte

| Riesgo | Probabilidad | Impacto | Mitigación propuesta |
|---|---|---|---|
| Encabezado `X-Cliente-Id` simulable por el usuario | Alta en producción; aceptada en demo | Crítico: consulta/constitución como otro cliente | Reemplazar por principal autenticado validado por middleware; no aceptar el cliente desde el cuerpo. |
| H2 local de un nodo | Media para demo, alta si se escala sin reemplazo | Alto: límites de disponibilidad, concurrencia y operación | Migrar a PostgreSQL gestionado; mantener transacciones, índices, backup y pruebas de carga/aislamiento. |
| Cotización por cambio del formulario genera filas huérfanas | Alta durante edición | Medio: crece la tabla y la secuencia; más I/O | Desacoplar simulación no persistente de emisión de cotización; limpiar vencidas con política auditable. |
| No existe flujo administrativo para publicar nuevas tasas o calendarios | Media | Alto: una actualización tardía puede dejar referencias vencidas | Definir carga controlada desde Tesorería y fuente oficial de festivos, validar rangos/cobertura antes de activar cada versión y auditar el cambio. |
| Cálculo con `Math.pow` en coma flotante | Baja para importes actuales, sube con mayor rango/plazo | Medio: desviación de un peso por precisión | Definir escala/método con Finanzas; implementar decimal de alta precisión y pruebas de límites con valores de referencia. |
| No hay expiración/limpieza automática de cotizaciones | Alta con uso continuo | Medio: tablas y referencias crecen | Job de retención que conserve eventos requeridos y borre/archiva vencidas según política. |
| Ausencia de mecanismo de idempotencia adicional del cliente | Baja en constitución dado ID persistido | Medio: timeout de respuesta puede dejar dudas de UX | Mantener constitución idempotente por ID; añadir clave de idempotencia y consulta de estado en canales distribuidos. |
| La medición p95 de constitución usa H2 de desarrollo, no el motor productivo | Media | Alto si la latencia cambia con el motor, pool o perfil de carga real | Repetir en staging con el motor productivo y mezcla de cuentas cuando exista ese entorno; observar p95/p99. |
| axe automático no sustituye evaluación humana WCAG | Media | Alto para algunas personas usuarias | Recorrer con teclado y lector de pantalla; verificar foco, zoom, contraste y Firefox/Edge con checklist WCAG 2.2 AA. |
| Sin telemetría/alertas de negocio y de DB | Alta fuera del laboratorio | Alto: detección tardía y difícil diagnóstico | Métricas de latencia/colas/errores sin PII, trazas con IDs técnicos, dashboards y alertas por tasa de 4xx/5xx. |
| Certificado se simula con secuencia local | Baja para prueba; alta en multi-instancia distribuida | Alto: colisión/reutilización tras restauración | Emisión desde secuencia compartida/servicio documental y prueba de recuperación de backup. |

| Variabilidad de la prueba p95 entre corridas | Media en equipos compartidos | Alto si se toma una muestra como garantía | El test calienta conexiones, mide latencias individuales y corre en el pipeline objetivo; observar p95 en varias corridas y en el motor productivo. |

