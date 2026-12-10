# Abrir CDT digital

Corte vertical del flujo de cotización y constitución del CDT para Banco Cordillera. Requiere Java 17+, Node.js 20+ y npm. Maven Wrapper descarga Maven 3.10.2 la primera vez si no está instalado.

## Ejecutar localmente

En una terminal: `.\mvnw.cmd -f server\pom.xml spring-boot:run`.

En otra terminal: `npm --prefix client ci` (primera vez) y `npm --prefix client start`. La API queda en `http://localhost:8080`; la pantalla en `http://localhost:4200`. Angular reenvía `/v1` a la API usando `client/proxy.conf.json`. H2 usa archivo local bajo `server/data` y carga las cuentas y CDT del enunciado solo si aún no existen.

Sesión simulada de interfaz: `P-1001`, con las dos cuentas autorizadas. La API exige el encabezado `X-Cliente-Id`.

## Pruebas

Instalar una vez dependencias Angular con `npm --prefix client ci`. Ejecutar toda la suite con un comando: `.\test-all.cmd`. Las tasas y festivos están en tablas versionadas de H2; cada CDT conserva las versiones usadas. Incluye pruebas Spring/H2 y pruebas Angular con ChromeHeadless y axe-core. El servidor mide p50/p95/máximo con 50 solicitudes concurrentes: cotización 70,6/92,4/99,8 ms (objetivo 150 ms) y constitución 55,3/97,6/105,2 ms (objetivo 300 ms). La pantalla se revisó visualmente en Chrome y Edge; Firefox no se pudo revisar con la herramienta disponible. axe-core cubre formulario inicial, cotizado y certificado en ChromeHeadless.

Para producción, `npm --prefix client run build` genera los estáticos. El proyecto no se ha desplegado.

## API

- `POST /v1/cdts/cotizaciones` valida, autoriza, persiste una cotización y devuelve las condiciones fijadas por el servidor.
- `POST /v1/cdts/{id}/constitucion` debita saldo y cambia el estado dentro de una transacción; repetir una constitución devuelve el mismo certificado sin volver a debitar.

Ejemplo de cotización: `{"cuentaOrigen":"3201004417","monto":5000000,"plazoDias":120,"pagoAlVencimiento":"ABONO_CUENTA"}`. Las respuestas enmascaran el número de cuenta; no se guardan CDT en almacenamiento web ni se registran montos o cuentas.

## Límites conocidos

Mis CDT paginado queda para el siguiente corte y está descrito en `GUIA-EXTENSION.md`. H2 es una base local de revisión, no una base gestionada de producción. La sesión del encabezado solo sirve para esta simulación. La medición p95 local no sustituye carga en el hardware y motor de producción; las limitaciones están registradas en `DECISIONES.md` y `RIESGOS.md`.

