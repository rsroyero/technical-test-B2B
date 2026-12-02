# Propuesta de arquitectura — Plataforma confiable de pedidos B2B

> Documento escrito **antes** de iniciar la implementación. Las diferencias que surjan durante la
> implementación se registran en [`implementation-notes.md`](implementation-notes.md), no aquí.
> Decisiones con mayor impacto: [ADR-001](adr/ADR-001-modelo-concurrencia.md) y
> [ADR-002](adr/ADR-002-consistencia-persistencia-publicacion.md).

---

## 1. Entendimiento del problema

Distribuidores de MX, CO y PE envían pedidos que llegan como eventos a Kafka (`orders.created.v1`).
`order-processor` debe convertir cada evento en **exactamente un resultado de negocio** por pedido y
revisión (`APPROVED`, `REJECTED` o `TECHNICAL_FAILURE`), persistirlo en MongoDB y comunicarlo en
`orders.processed.v1`, enriqueciendo el pedido con datos de dos servicios internos:
`clients-api` (NestJS) y `products-api` (Go).

El reto no es el cálculo, es la **confiabilidad** en un entorno con entrega *at-least-once*:

| Fuerza                                   | Consecuencia de diseño                                              |
|------------------------------------------|---------------------------------------------------------------------|
| Kafka puede redeliver mensajes           | Idempotencia basada en restricciones de la BD, no en `exists+save`  |
| Mismo pedido puede llegar en revisiones  | Control de versión: un evento obsoleto nunca pisa uno más nuevo     |
| Dos dependencias HTTP pueden fallar      | Clasificación explícita transitorio / definitivo / negocio          |
| MongoDB y Kafka no comparten transacción | Outbox: el evento de salida se persiste junto al resultado          |
| Reglas monetarias con redondeo           | `BigDecimal`, HALF_UP por importe, totales = suma de redondeados    |
| Tres stacks distintos                    | Contratos explícitos y versionados, estándar de error común         |

**Verificación del ejemplo del enunciado.** Con cliente `WHOLESALE`/`GENERAL` en MX y ambos productos
`STANDARD`, la entrada de ejemplo produce exactamente la salida de ejemplo
(1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11): la línea 1 (24 u.) recibe 3 % de descuento y la línea
2 (12 u.) no; el impuesto se redondea por línea (132.23 + 157.44 = 289.67). Este caso se usará como
prueba de aceptación del cálculo.

---

## 2. Supuestos

Cada supuesto es una decisión revisable; si el negocio lo contradice, se indica qué cambiaría.

| #   | Supuesto | Si fuera falso… |
|-----|----------|-----------------|
| S1  | **`eventVersion` es la revisión del pedido**, monotónica por `orderId`. La versión del *esquema* va en el nombre del tópico (`.v1`). Es la única lectura en la que los casos "mismo `orderId`+`eventVersion`" y "versión menor tras una mayor" tienen sentido. | Si fuera versión de esquema, el control de obsolescencia pasaría a `occurredAt` y el `eventVersion` solo seleccionaría el *deserializador*. |
| S2  | El productor publica con **key = `orderId`**, por lo que todas las revisiones de un pedido caen en la misma partición y llegan en orden *dentro* de ella. La corrección **no depende** de esto (la garantía la da MongoDB), solo la eficiencia. | Más conflictos resueltos en la BD; mismo resultado final. |
| S3  | **`unitPrice` del evento es la fuente de verdad** del precio (Products API no expone precio). Products API aporta existencia, estado, nombre/SKU y `taxCategory`. | Se agregaría precio al contrato de Products API y una regla de discrepancia. |
| S4  | Un producto se consulta **por mercado**: un producto que no está disponible en el mercado del pedido responde `404` y se trata como inexistente. | — |
| S5  | Cliente o producto inexistente (`404`) es un **rechazo de negocio** (`REJECTED`), no un fallo técnico: es definitivo y reintentar no cambia el resultado. | — |
| S6  | Si **cualquier** consulta de enriquecimiento falla técnicamente (tras reintentos), el pedido queda `TECHNICAL_FAILURE`, aunque otra consulta ya muestre un motivo de rechazo. Un rechazo debe basarse en información completa, y un `TECHNICAL_FAILURE` es re-procesable. | — |
| S7  | Un pedido rechazado reporta **todas** las razones de rechazo encontradas (no solo la primera), para que el distribuidor corrija en un solo intento. | — |
| S8  | Un mensaje inválido (contrato) no se persiste como pedido: va a la DLT sin reintentos. | — |
| S9  | `orders.processed.v1` se publica solo para `APPROVED` y `REJECTED` (como indica el enunciado). `TECHNICAL_FAILURE` se persiste y va a la DLT, pero no emite evento de negocio. | Se agregaría el estado al contrato de salida (cambio aditivo). |
| S10 | `channel` es opcional e informativo; no participa en reglas. | — |
| S11 | Los consumidores de `orders.processed.v1` **deduplican por `eventId`** (contrato *at-least-once* documentado). | — |
| S12 | Una revisión nueva de un pedido ya `APPROVED` **reemplaza** el resultado vigente (es una corrección del pedido, no un segundo pedido). El historial queda en el documento. | Si el negocio exigiera inmutabilidad tras aprobar, la regla de versión rechazaría la revisión con una razón explícita. |

---

## 3. Responsabilidades y límites de cada componente

```
                       ┌──────────────────────────────┐
 orders.created.v1 ──▶ │        order-processor        │ ──▶ orders.processed.v1
      (Kafka)          │  Java 21 · Spring Boot 3.x    │ ──▶ orders.processing.dlt
                       └───┬──────────┬───────────┬───┘
                 HTTP/JSON │          │ HTTP/JSON │ driver
                           ▼          ▼           ▼
                   clients-api   products-api   MongoDB (orders)
                    (NestJS)        (Go)
```

| Componente | Es dueño de | NO hace | Dependencias permitidas |
|---|---|---|---|
| **order-processor** | Reglas de elegibilidad, impuestos, descuentos y redondeo; estado del pedido procesado; contratos `orders.processed.v1` y formato de la DLT | No es dueño de datos de clientes ni productos (solo guarda una *instantánea* en el resultado) | Kafka, MongoDB, clients-api, products-api |
| **products-api** | Catálogo de productos por mercado; contrato `GET /products/{id}?market=` | No conoce pedidos, precios ni impuestos (solo la *categoría* fiscal) | Ninguna (datos semilla en memoria) |
| **clients-api** | Datos comerciales del cliente; contrato `GET /clients/{id}` | No conoce pedidos ni reglas de descuento | Ninguna (datos semilla en memoria) |
| **MongoDB `orders`** | Propiedad exclusiva de order-processor | Nadie más escribe; lectores externos usarían un API o el evento de salida | — |

Las APIs no llaman a otros servicios: las dependencias van en un solo sentido, sin ciclos.

---

## 4. Capas, puertos y adaptadores (order-processor)

Arquitectura hexagonal **pragmática**: un solo módulo Maven con paquetes separados y una prueba de
**ArchUnit** que hace cumplir las dependencias en CI (invariante verificable, no convención).

```
com.b2b.orders
├── domain                ← Java puro. Sin Spring, Kafka, Mongo, Jackson ni HTTP.
│   ├── model             Order, OrderLine, Market, Money, ClientSnapshot, ProductSnapshot,
│   │                     ProcessedOrder, OrderStatus, RejectionReason
│   ├── validation        OrderValidator  → List<Violation>
│   ├── eligibility       EligibilityPolicy → List<RejectionReason>
│   └── pricing           TaxPolicy, DiscountPolicy, OrderPricer (BigDecimal, HALF_UP)
├── application           Orquestación (casos de uso) + puertos
│   ├── ProcessOrderUseCase
│   ├── port.in           ProcessOrderCommand (lo que entra al caso de uso)
│   └── port.out          ClientCatalog, ProductCatalog, OrderRepository,
│                         ProcessedOrderPublisher, DeadLetterPublisher, Clock
└── infrastructure        Adaptadores + configuración técnica
    ├── kafka             Listener, DTOs de entrada/salida, mappers, DLT publisher, outbox relay
    ├── http              RestClient de clients/products, DTOs externos, mappers, retry
    ├── mongo             OrderDocument (modelo de persistencia), mapper, índices
    └── config            Beans, propiedades tipadas, executors, observabilidad
```

**Tres representaciones, mapeos explícitos.** DTO externo (Kafka/HTTP) ↔ modelo de dominio ↔
documento Mongo. Así un cambio en el contrato HTTP de clients-api o en el esquema de Mongo no toca el
dominio. Los mapeos se escriben a mano: son pocos y explícitos, y una librería de mapeo no aporta
nada a esta escala.

**Regla de dependencia:** `infrastructure → application → domain`. El dominio no conoce a nadie.

Puertos de salida y su semántica:

| Puerto | Contrato hacia la aplicación |
|---|---|
| `ClientCatalog.find(clientId)` | `Found(ClientSnapshot)` \| `NotFound` · lanza `TransientDependencyException` / `PermanentDependencyException` |
| `ProductCatalog.find(productId, market)` | Igual que el anterior, por producto |
| `OrderRepository.saveIfNewer(ProcessedOrder)` | Escritura condicional atómica → `Saved` \| `Duplicate` \| `Obsolete` \| `VersionConflict` |
| `ProcessedOrderPublisher.publish(OutboxEvent)` | Publica y espera *ack* de Kafka (con timeout) |
| `DeadLetterPublisher.send(original, failure)` | Preserva el mensaje original y agrega metadata |

---

## 5. Flujo principal y flujos de error

### 5.1 Flujo principal

```
1. Listener recibe el record (key=orderId). MDC ← orderId, eventId, partition, offset.
2. Deserialización (ErrorHandlingDeserializer). JSON ilegible  → DLT(DESERIALIZATION), ack.
3. Mapeo DTO → ProcessOrderCommand; OrderValidator.
                                       Inválido → DLT(VALIDATION), ack. No se persiste.
4. Pre-chequeo de idempotencia (lectura barata, NO es la garantía):
      mismo eventId ya final            → DUPLICATE: re-dispara outbox si quedó PENDING; ack.
      versión almacenada > entrante     → OBSOLETE: ack.
      misma versión, otro eventId       → VERSION_CONFLICT: DLT; ack.
5. Enriquecimiento: cliente + N productos en paralelo (virtual threads), cada llamada con timeout y retry.
6. Dominio: EligibilityPolicy → REJECTED(razones) | OrderPricer → APPROVED(líneas, totales).
7. OrderRepository.saveIfNewer(resultado + outbox PENDING)   ← garantía atómica (ver §6)
      perdió la carrera → reclasificar como en el paso 4; ack.
8. Publicar orders.processed.v1 (espera ack) → marcar outbox PUBLISHED.
      falla la publicación → queda PENDING; el relay la reintenta. Se hace ack igualmente.
9. Commit del offset (AckMode RECORD, auto-commit deshabilitado).
```

### 5.2 Clasificación de errores

| Categoría | Ejemplos | ¿Reintenta? | Estado del pedido | Destino |
|---|---|---|---|---|
| Deserialización | JSON corrupto | No | — (no se persiste) | DLT `DESERIALIZATION` |
| Validación | falta `items`, `quantity ≤ 0`, moneda ≠ mercado | No | — (no se persiste) | DLT `VALIDATION` |
| Rechazo de negocio | cliente `BLOCKED`, mercado distinto, producto `DISCONTINUED` | No | `REJECTED` | `orders.processed.v1` |
| Recurso externo inexistente | `404` de cliente o producto | No | `REJECTED` (`CLIENT_NOT_FOUND` / `PRODUCT_NOT_FOUND`) | `orders.processed.v1` |
| Externo transitorio | `429`, `500`, `502`, `503`, timeout, conexión rechazada | **Sí**, in-process | `TECHNICAL_FAILURE` si se agotan los intentos | DLT `EXTERNAL_TRANSIENT` |
| Externo definitivo | `400`/`401`/`403`/otros 4xx, respuesta que viola el contrato | No | `TECHNICAL_FAILURE` | DLT `EXTERNAL_PERMANENT` |
| Conflicto de versión | mismo `orderId`+`eventVersion`, distinto `eventId` | No | sin cambios (gana el primero) | DLT `VERSION_CONFLICT` |
| Persistencia | MongoDB caído / timeout | **Sí**, error handler del contenedor con backoff (bloquea la partición) | — | DLT `PERSISTENCE` al agotar intentos |
| Publicación de salida | Kafka no confirma `orders.processed.v1` | Sí, vía relay de outbox | sin cambios (ya persistido) | — (queda `PENDING`) |
| Publicación a la DLT | Kafka no confirma la DLT | Sí, el contenedor reintenta el record completo (idempotente) | — | — |

### 5.3 Política HTTP

| Parámetro | Valor inicial (configurable) | Razón |
|---|---|---|
| Connect timeout | 500 ms | Red interna; si no conecta rápido, está caído |
| Read timeout | 2 s | Holgura sobre un p99 esperado de pocos cientos de ms |
| Intentos máximos | 3 (1 + 2 reintentos) | Absorbe blips sin multiplicar latencia |
| Backoff | exponencial 200 ms → ×2, con *jitter* | Evita reintentos sincronizados (*thundering herd*) |
| `429` con `Retry-After` | Se respeta, con tope de 2 s | Si el tope no alcanza, se agota y va a `TECHNICAL_FAILURE` |
| Presupuesto por mensaje | ≈ 10 s en el peor caso | Muy por debajo de `max.poll.interval.ms` (5 min) → no hay rebalanceo por lentitud |

**Nunca se reintentan:** validación, rechazos de negocio, `404`, otros `4xx`, violaciones de contrato
ni conflictos de versión.

**Respuesta parcial o interrupción:**
- Las consultas a productos corren en paralelo. Si una falla técnicamente, se cancelan las restantes y
  el pedido completo queda `TECHNICAL_FAILURE`: nunca se persiste un pedido con líneas parcialmente
  enriquecidas.
- Si el proceso muere a mitad de camino, el offset no se confirmó y Kafka re-entrega el mensaje. La
  idempotencia (§6) absorbe la re-entrega.
- En apagado controlado, el contenedor deja de consumir y termina el record en curso antes de cerrar.

### 5.4 Formato de la DLT (`orders.processing.dlt`)

- El **valor original se preserva byte a byte** y la key se mantiene (`orderId`, si existía).
- La metadata viaja en **headers**, para no alterar el mensaje y permitir re-inyectarlo tal cual:

| Header | Contenido |
|---|---|
| `x-order-id`, `x-event-id` | Si pudieron obtenerse |
| `x-error-category` | `DESERIALIZATION`, `VALIDATION`, `EXTERNAL_TRANSIENT`, `EXTERNAL_PERMANENT`, `VERSION_CONFLICT`, `PERSISTENCE` |
| `x-error-cause` | Resumen corto, sin trazas completas ni datos sensibles |
| `x-attempts` | Cantidad de intentos |
| `x-failed-at` | Timestamp ISO-8601 UTC |
| `x-component` | `order-processor` |
| `kafka_dlt-original-topic`, `-partition`, `-offset` | Headers estándar de Spring Kafka |

No se registran secretos, cuerpos HTTP completos ni datos personales.

---

## 6. Estrategia de idempotencia y concurrencia

### 6.1 Modelo de concurrencia (detalle en ADR-001)

- Listener **imperativo** de Spring Kafka. `concurrency` = número de particiones asignadas.
- Dentro de una partición el procesamiento es **secuencial**, lo que preserva el orden por `orderId` (S2).
- El *fan-out* de consultas HTTP de un pedido usa **virtual threads** (Java 21): llamadas bloqueantes
  simples, baratas y en paralelo, sin WebFlux.

### 6.2 Garantía: un documento por pedido + escritura condicional atómica

Colección `orders` con `_id = orderId`. La unicidad del `_id` es la restricción que garantiza que no
existan dos resultados para el mismo pedido. La escritura es **una sola operación atómica** de MongoDB:

```js
updateOne(
  { _id: orderId,
    $or: [ { eventVersion: { $lt: incomingVersion } },                    // revisión más nueva
           { eventVersion: incomingVersion, eventId: incomingEventId,     // re-proceso del mismo
             status: "TECHNICAL_FAILURE" } ] },                           //   evento tras fallo técnico
  { $set: { ...resultado, outbox: {...PENDING} }, $push: { history: {$each:[...], $slice:-20} } },
  { upsert: true })
```

- Si el documento **no existe**, el upsert lo inserta.
- Si existe y **no cumple** el filtro, el upsert intenta insertar otro con el mismo `_id`: MongoDB lanza
  `DuplicateKey`. Eso significa *"no aplicaste ningún efecto"*. Se lee el documento vigente y se
  clasifica el caso.
- Dos hilos o instancias compitiendo por el mismo pedido no pueden ganar ambos: el motor serializa
  las escrituras sobre un mismo documento.

> El pre-chequeo del paso 4 solo evita llamadas HTTP innecesarias. **La corrección depende únicamente
> de la escritura condicional**; por eso el pre-chequeo no constituye un `exists + save`.

### 6.3 Comportamiento en los tres casos del enunciado

| Caso | Resultado | Efecto |
|---|---|---|
| 1. Mismo `eventId` repetido | `DUPLICATE` | Ninguno nuevo. Si su outbox quedó `PENDING`, se re-publica **el mismo** evento (mismo `eventId` de salida). Métrica `duplicate`. |
| 2. Mismo `orderId`+`eventVersion`, distinto `eventId` | `VERSION_CONFLICT` | Gana el primero que escribió. El segundo no tiene efecto y va a la DLT: es una violación del contrato del productor que alguien debe investigar. |
| 3. Versión menor tras una mayor | `OBSOLETE` | Se ignora con log y métrica. Nunca sobrescribe el resultado más nuevo. |
| Re-proceso desde DLT de un `TECHNICAL_FAILURE` | Permitido | Mismo `eventId` y misma versión: el filtro lo admite y lleva el pedido a su estado final. |

### 6.4 Política de commit de offsets

- `enable.auto.commit=false`, `AckMode.RECORD`: el offset se confirma solo cuando el record terminó
  (persistido, o enviado a la DLT).
- Semántica resultante: **at-least-once**. La re-entrega es segura por §6.2.
- Los errores no manejados (persistencia) los gestiona `DefaultErrorHandler`: backoff exponencial
  **bloqueando la partición** (preserva el orden). Al agotarse, el record va a la DLT y se confirma.

---

## 7. Consistencia entre MongoDB y Kafka (detalle en ADR-002)

**Problema:** MongoDB y Kafka no comparten transacción, así que "persistir y publicar" puede quedar a
medias.

**Decisión: outbox embebido en el mismo documento del pedido.**

- El resultado y el evento de salida pendiente se escriben en la **misma operación atómica** (§6.2),
  dentro de un solo documento. No requiere transacciones multi-documento ni réplica.
- Tras persistir, se publica de forma síncrona y se marca `outbox.status = PUBLISHED`. La marca es
  condicional al `outbox.eventId`, para no marcar un evento que una revisión más nueva ya reemplazó.
- Un **relay** programado busca `outbox.status = PENDING` con más de *N* segundos de antigüedad y los
  re-publica (índice parcial sobre ese campo).
- El `eventId` de salida es **determinístico**: UUID basado en nombre a partir de `sourceEventId`. Toda
  re-publicación del mismo resultado lleva el mismo `eventId`, y los consumidores deduplican (S11).

| Estado inconsistente del enunciado | Cómo se evita / maneja |
|---|---|
| Pedido persistido sin evento de salida | Imposible de forma permanente: el evento vive en el documento como `PENDING` hasta publicarse (relay). Ventana máxima ≈ intervalo del relay. |
| Evento publicado sin pedido persistido | Imposible: se publica solo **después** de que la escritura atómica fue confirmada. |
| Más de un efecto de negocio por pedido | Un documento por `orderId` + escritura condicional. Las re-publicaciones comparten `eventId` (efecto idempotente en consumidores). |

**Trade-off aceptado:** si la revisión *v2* llega antes de que el relay publique *v1*, el evento de
*v1* se reemplaza y nunca se emite. Los consumidores ven el último estado del pedido, no cada revisión
intermedia. Es aceptable porque el contrato representa *el estado del pedido*. Si el negocio exigiera
cada revisión, el outbox pasaría a una colección propia con transacción (ver §11).

---

## 8. Compatibilidad y evolución de contratos

### 8.1 Ownership

| Contrato | Dueño (productor) | Consumidores | Ubicación |
|---|---|---|---|
| `orders.created.v1` | Equipo de captura de pedidos (externo a esta prueba; supuesto) | order-processor | `contracts/events/orders.created.v1.schema.json` |
| `orders.processed.v1` | order-processor | Sistemas aguas abajo | `contracts/events/orders.processed.v1.schema.json` |
| DLT (`orders.processing.dlt`) | order-processor | Operación / soporte | `contracts/events/orders.processing.dlt.md` |
| `GET /products/{id}?market=` | products-api | order-processor | `contracts/http/products-api.openapi.yaml` |
| `GET /clients/{id}` | clients-api | order-processor | `contracts/http/clients-api.openapi.yaml` |
| Cuerpo de error HTTP | Estándar compartido de plataforma | Todos | RFC 9457 *Problem Details* + extensión `code` |

### 8.2 Reglas de evolución

- **Cambios aditivos** (campo opcional nuevo, nuevo valor *informativo*) se publican en la misma
  versión. Los consumidores son *tolerant readers*: ignoran campos desconocidos
  (`FAIL_ON_UNKNOWN_PROPERTIES=false`).
- **Nuevo valor de enum con significado de negocio** (p. ej. `segment: DISTRIBUTOR`) **se considera
  rompiente**: el consumidor debe saber tratarlo. Mientras tanto, un valor desconocido se trata como
  violación de contrato (`EXTERNAL_PERMANENT`), no se adivina.
- **Cambios incompatibles:**
  - Eventos: tópico nuevo (`orders.created.v2`), con período de doble publicación y retiro
    coordinado de `v1`.
  - HTTP: prefijo de ruta `/v2`.
  - Nunca se cambia la semántica de un campo existente.
- **Validación en CI:**
  - Lint de OpenAPI y JSON Schema.
  - El proveedor valida sus respuestas reales contra su OpenAPI en sus tests.
  - El consumidor valida contra los mismos esquemas los *stubs* que usa en sus tests (WireMock).
  - Detección de cambios rompientes contra `main` (`oasdiff` / comparación de esquemas).
- **Coordinación entre equipos:** el proveedor abre el PR del contrato **primero**, con el equipo
  consumidor como *code owner* obligatorio de `contracts/`. Ese PR no se fusiona sin aprobación de
  ambas partes. Después, cada equipo implementa contra el contrato aprobado en paralelo.

### 8.3 Información que no debe filtrarse

- **products-api** no expone costos, proveedores, márgenes ni stock interno: solo lo que el consumidor
  necesita para decidir.
- **clients-api** no expone identificadores fiscales, contactos ni límites de crédito.
- **order-processor** guarda una *instantánea mínima* del cliente (id, nombre, segmento, régimen,
  mercado) y en el evento de salida publica **solo** importes y estado, sin datos fiscales del cliente.
- **Errores HTTP** no devuelven trazas de pila ni detalles internos.

---

## 9. Riesgos y posibles regresiones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Productor no usa `orderId` como key | Revisiones fuera de orden entre particiones | La corrección la da la escritura condicional; queda documentado en el contrato de entrada |
| Dependencia caída de forma prolongada | Muchos `TECHNICAL_FAILURE` + DLT inundada | Re-proceso idempotente desde la DLT. Siguiente paso: *circuit breaker* para fallar rápido |
| MongoDB caído | Partición bloqueada (por diseño) → lag | Alerta por lag del consumidor; backoff acotado y luego DLT |
| Error de redondeo / regla fiscal | Montos incorrectos facturados | Tests parametrizados por mercado × categoría × régimen; caso del enunciado como prueba de aceptación |
| Valor de enum nuevo en APIs | Pedidos en `TECHNICAL_FAILURE` | Contrato + CI de compatibilidad; métrica por categoría de error |
| Pérdida de revisión intermedia en outbox (§7) | Consumidor no ve *v1* | Trade-off documentado |
| `unitPrice` con `double` | Errores de precisión | Jackson con `USE_BIG_DECIMAL_FOR_FLOATS` desde la deserialización |
| Regresión de arquitectura (dominio importando Spring) | Pérdida de aislamiento | Test de ArchUnit en CI |

---

## 10. Estrategia de pruebas

| Nivel | Qué prueba | Herramientas |
|---|---|---|
| Dominio (unitarias) | Cálculo por mercado × categoría fiscal, exención por régimen, descuento mayorista (19/20/21 u.), redondeo y agregación, elegibilidad, validaciones y casos límite, **caso del enunciado** | JUnit 5, `@ParameterizedTest`, AssertJ |
| Aplicación | Orquestación con *fakes* de puertos: rechazo vs. fallo técnico, clasificación de errores, duplicados/obsoletos | JUnit 5 |
| Arquitectura | El dominio no depende de Spring/Kafka/Mongo/Jackson | ArchUnit |
| Adaptador HTTP | Timeouts, retry en 429/5xx, no-retry en 404/400, `Retry-After`, respuesta inválida | WireMock |
| Adaptador Mongo | Escritura condicional: duplicado, obsoleto, conflicto, **N hilos concurrentes con el mismo evento → exactamente un efecto** | Testcontainers (MongoDB) |
| Integración end-to-end | Publicar en Kafka → documento en Mongo + evento de salida; duplicado sin doble efecto; inválido a DLT; fallo transitorio → `TECHNICAL_FAILURE` + DLT; caída de publicación → relay | Testcontainers (Kafka + MongoDB) + WireMock |
| products-api | Servicio (tabla de casos) + handler (`httptest`): 200/400/404, cuerpo de error, cancelación por contexto | `testing`, `httptest` |
| clients-api | Servicio unitario + endpoint (e2e): 200/400/404, cuerpo de error | Jest, Supertest |

**Simulación de fallos:**
- En las pruebas Java, con WireMock.
- En ejecución local (docker-compose), las APIs aceptan **IDs semilla de falla** solo si
  `FAULT_INJECTION_ENABLED=true`. Por ejemplo, `PRD-FAIL-503` devuelve 503, `PRD-SLOW` excede el
  timeout y `CLI-FAIL-429` devuelve 429.
- Así se demuestran retry, `TECHNICAL_FAILURE` y DLT publicando un evento real.

---

## 11. Decisiones descartadas y motivos

| Alternativa | Por qué se descartó |
|---|---|
| WebFlux / Reactor | Complejidad cognitiva y de depuración sin beneficio: el throughput lo limita la partición, y virtual threads dan concurrencia barata con código bloqueante simple (ADR-001) |
| `@RetryableTopic` (reintentos no bloqueantes por tópicos) | Rompe el orden por `orderId` y agrega tópicos. Para fallos cortos basta el retry in-process |
| Transacciones de Kafka / *exactly-once* | No cubren la escritura en MongoDB, así que no resuelven el problema real |
| Outbox en colección separada + transacción multi-documento | Requiere *replica set* y más piezas. El outbox embebido logra atomicidad con una sola escritura (ADR-002) |
| CDC (Debezium) para el outbox | Infraestructura desproporcionada para el alcance |
| Colección separada `processed_events` para dedupe | Segunda escritura a coordinar. El documento del pedido ya contiene `eventId` + versión |
| Multi-módulo Maven para aislar el dominio | Más ceremonia. ArchUnit logra la misma garantía verificable con menos estructura |
| Avro + Schema Registry | Valioso a escala. Aquí JSON + JSON Schema versionado es suficiente (queda como opcional) |
| Framework web en Go (gin/echo) | Go 1.22 ya enruta por método y patrón en `net/http`. Un endpoint no justifica una dependencia |
| Base de datos en las APIs | No requerida. El repositorio en memoria queda detrás de una interfaz reemplazable |
| Caché de productos / Redis | Sin evidencia de necesidad. Agrega invalidación y estado. Opcional si hubiera presión de latencia |
| Resilience4j *circuit breaker* | Útil, pero no imprescindible para la primera versión. Siguiente paso documentado. Solo se usa el módulo de retry |

---

## 12. Plan de implementación incremental

Cada paso deja el repositorio compilando y con pruebas en verde (un commit o más por paso).

| # | Paso | Entregable verificable |
|---|---|---|
| 1 | Base del repo + esta propuesta + ADR-001/002 | Documentación revisada |
| 2 | `contracts/` | JSON Schemas de eventos, OpenAPI de ambas APIs, error común, ejemplos |
| 3 | products-api (Go) | `go test ./...` verde, healthcheck, apagado controlado, ≥ 10 productos semilla |
| 4 | clients-api (NestJS) | `npm test` + e2e verdes, healthcheck, ≥ 6 clientes semilla |
| 5 | order-processor — dominio | Tests unitarios de reglas y cálculo (incluye el caso del enunciado) + ArchUnit |
| 6 | order-processor — aplicación + adaptadores | Caso de uso, HTTP con retry, Mongo condicional, Kafka, DLT, outbox/relay |
| 7 | Integración | Testcontainers: happy path, duplicados, concurrencia, fallos, DLT |
| 8 | Ejecución local | `docker-compose.yml`, scripts para publicar y verificar, README |
| 9 | Observabilidad y documentos finales | Logs estructurados, métricas, runbook de investigación, `implementation-notes.md`, `technical-leadership.md`, uso de IA |
| 10 | Opcionales (si hay tiempo) | Contract tests en CI, prueba de carga pequeña, circuit breaker |

**Si el tiempo no alcanza**, se recorta desde abajo: el 10 completo, y del 9 solo se conservan las
métricas mínimas. Los pasos 5–7 **no se recortan**: concentran la evaluación (reglas, idempotencia,
pruebas).
