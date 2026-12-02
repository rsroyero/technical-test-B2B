# clients-api

**Qué es:** el servicio que responde los datos comerciales de un cliente B2B: si está activo o
bloqueado, su segmento, su régimen fiscal y su mercado. order-processor lo consulta una vez por
pedido.

- **Contrato:** [`api/openapi.yaml`](api/openapi.yaml)
- **Convenciones comunes** (errores, identificadores, versionado): [`docs/contracts.md`](../docs/contracts.md)

## Cómo ejecutarlo

Requisito: Node.js 22.

```bash
npm ci
npm run start:dev                              # escucha en http://localhost:8082
curl "http://localhost:8082/clients/CLI-99821"
curl "http://localhost:8082/health"
```

Con Docker:

```bash
docker build -t clients-api .
docker run --rm -p 8082:8082 clients-api
```

## Cómo probarlo

```bash
npm test             # pruebas unitarias
npm run test:e2e     # pruebas del endpoint con la aplicación completa
npm run lint         # análisis estático; falla ante cualquier advertencia
npm run typecheck    # verificación de tipos
```

| Qué se prueba | Dónde |
|---|---|
| Cliente encontrado o no; una falla del almacenamiento no se confunde con "no existe" | `src/clients/clients.service.spec.ts` |
| Datos de ejemplo: al menos 6 clientes, 3 mercados, todos los estados, segmentos y regímenes | `src/clients/in-memory/*.spec.ts` |
| Regla del identificador y reporte de todos los errores de entrada a la vez | `src/validation/zod-validation.pipe.spec.ts` |
| Configuración: valores por defecto y reporte de todos los valores inválidos | `src/config/config.spec.ts` |
| Que `CLI-SLOW` deje de esperar si el cliente cierra la conexión | `src/faults/faults.middleware.spec.ts` |
| Respuestas HTTP según el contrato: `200`, `400`, `404`, `500`, formato de error, healthcheck y simulación de fallos | `test/clients.e2e-spec.ts` |

Las pruebas del endpoint levantan **la misma aplicación que producción** (mismo módulo, mismos
filtros y *middlewares*). Solo reemplazan el almacenamiento cuando necesitan provocar una falla.

## Configuración

Por variables de entorno. Todas tienen un valor por defecto.

| Variable | Por defecto | Para qué sirve |
|---|---|---|
| `PORT` | `8082` | Puerto HTTP |
| `FAULT_INJECTION_ENABLED` | `false` | Activa la simulación de fallos (ver abajo). **Nunca en producción** |
| `FAULT_SLOW_DELAY_MS` | `5000` | Cuántos milisegundos tarda en responder `CLI-SLOW` |
| `LOG_LEVEL` | `info` | `debug`, `info`, `warn` o `error` |

Si alguna variable tiene un valor inválido, el servicio no arranca e informa **todos** los errores
juntos.

## Cómo está organizado

La regla central es la misma que en products-api: **las reglas del cliente no dependen de ninguna
tecnología**. HTTP y el almacenamiento dependen de ellas, nunca al revés. En NestJS eso se expresa con
un módulo por responsabilidad.

```
src/
  clients/                 Módulo de clientes
    client.ts              Qué es un cliente y sus valores posibles. Sin NestJS ni HTTP
    clients.repository.ts  Lo que el caso de uso necesita del almacenamiento (puerto)
    clients.service.ts     Caso de uso: obtener un cliente
    clients.controller.ts  Solo HTTP: recibe, delega y responde
    dto/                   Parámetros de entrada (esquema Zod) y respuesta del contrato
    in-memory/             Almacenamiento en memoria y datos de ejemplo
  validation/              Validación de entradas con Zod
  problem/                 Formato de error común (RFC 9457) y traducción de errores a HTTP
  health/                  Healthcheck
  faults/                  Simulación de fallos (opcional)
  observability/           Logs JSON y registro de cada petición
  config/                  Lectura y validación de variables de entorno
```

| Pieza | Responsabilidad | Equivalente en Clean Architecture |
|---|---|---|
| `client.ts` | Entidad, valores posibles, regla del identificador, error "no existe" | Entidades |
| `clients.service.ts` + `clients.repository.ts` | Caso de uso y el puerto que necesita | Casos de uso |
| `clients.controller.ts`, `dto/`, `problem/` | Traducción entre HTTP y el caso de uso | Adaptador de transporte |
| `in-memory/` | Datos de ejemplo | Adaptador de almacenamiento |
| `app.module.ts`, `main.ts` | Armado de las piezas y arranque | Punto de arranque |

### Decisiones que conviene conocer

- **El controller no tiene reglas.** Recibe parámetros ya validados, llama al caso de uso y traduce
  el resultado al contrato.
- **El dominio no conoce HTTP.** El caso de uso lanza `ClientNotFoundError`, y un único filtro global
  decide que eso es un `404 CLIENT_NOT_FOUND`. Así ningún error se traduce en dos lugares distintos.
- **La regla del identificador está en un solo lugar.** Vive en `client.ts`, y el esquema de
  validación la reutiliza.
- **La respuesta es un tipo distinto de la entidad.** Un campo interno nuevo del cliente no se publica
  por accidente; publicarlo exige cambiar `client.response.ts` a propósito.
- **El repositorio es una clase abstracta, no una `interface`.** Las interfaces de TypeScript no
  existen al ejecutar, y NestJS necesita algo real para saber qué inyectar.
- **Zod para validar.** Un mismo esquema valida y genera el tipo de TypeScript, así que no pueden
  quedar desalineados. Se usa también para validar la configuración.
- **TypeScript estricto.** `strict` más `noUncheckedIndexedAccess`, `exactOptionalPropertyTypes` y
  `noImplicitOverride`, sin `any`. El lint usa las reglas estrictas con verificación de tipos.

### Cómo se reemplazaría la memoria por una base de datos

1. Crear una clase que extienda `ClientsRepository`, por ejemplo `MongoClientsRepository`, con un solo
   método: `findById`.
2. Cambiar una línea en `clients.module.ts`: el proveedor de `ClientsRepository`.

No cambian el caso de uso, el controller ni el contrato, así que los consumidores no se enteran.

## Comportamiento

### Datos de ejemplo

| Cliente | Mercado | Estado | Segmento | Régimen fiscal | Para qué sirve |
|---|---|---|---|---|---|
| CLI-99821 | MX | ACTIVE | WHOLESALE | GENERAL | El ejemplo del enunciado |
| CLI-10234 | MX | ACTIVE | RETAIL | SIMPLIFIED | Cliente minorista |
| CLI-10877 | MX | ACTIVE | WHOLESALE | EXEMPT | Exención de impuestos por régimen |
| CLI-20417 | CO | BLOCKED | WHOLESALE | GENERAL | El ejemplo de rechazo de los contratos |
| CLI-20501 | CO | ACTIVE | RETAIL | GENERAL | Pedido normal en Colombia |
| CLI-30112 | PE | ACTIVE | WHOLESALE | GENERAL | Pedido normal en Perú |
| CLI-30245 | PE | ACTIVE | RETAIL | SIMPLIFIED | Cliente minorista |
| CLI-30390 | PE | BLOCKED | RETAIL | EXEMPT | Bloqueado en otro mercado |

Los nombres son ficticios. El rechazo por "mercado distinto" se prueba con un cliente de un mercado
en un pedido de otro, por ejemplo CLI-99821 (MX) en un pedido de CO.

Un cliente bloqueado **no es un error** para este servicio: responde `200` con `status: BLOCKED`.
Decidir que eso rechaza el pedido es una regla de order-processor.

### Errores

Todos los errores usan el formato común de [`docs/contracts.md`](../docs/contracts.md) (RFC 9457).

| Situación | Respuesta |
|---|---|
| Identificador con formato inválido | `400 INVALID_PARAMETER`, con la lista de parámetros inválidos en `errors` |
| El cliente no existe | `404 CLIENT_NOT_FOUND` |
| Una ruta que no es parte de la API | `404 NOT_FOUND` |
| Falla inesperada | `500 INTERNAL_ERROR`. El detalle técnico va al log y **nunca** al consumidor |

### Healthcheck

`/health` responde `200 UP` mientras el proceso atiende peticiones. El servicio no tiene dependencias
que revisar (los datos están en memoria) ni apagado controlado, así que no tiene un estado `DOWN`. El
contrato reserva `503` para cuando se agregue.

### Simulación de fallos

Con `FAULT_INJECTION_ENABLED=true`, estos identificadores provocan fallos. Sirven para demostrar los
reintentos, el fallo técnico y la DLT de order-processor con un pedido real:

| Identificador | Respuesta |
|---|---|
| `CLI-FAIL-500` | `500 INTERNAL_ERROR` |
| `CLI-FAIL-503` | `503 SERVICE_UNAVAILABLE` con `Retry-After: 1` |
| `CLI-FAIL-429` | `429 RATE_LIMITED` con `Retry-After: 1` |
| `CLI-SLOW` | Tarda `FAULT_SLOW_DELAY_MS` en responder (más que el tiempo límite de order-processor) |

La simulación es un *middleware* que solo se registra si está activada. El módulo de clientes no sabe
que existe.

**Limitación conocida:** el servicio no tiene un límite real de peticiones. El `429` solo aparece
con la simulación. El enunciado indica que la API *puede* responder `429`, no que deba limitar.

### Logs

Una línea JSON por evento, con el logger incluido en NestJS. Cada petición registra método, URL,
status y duración. `completed: false` indica que el cliente cerró la conexión antes de recibir la
respuesta.
