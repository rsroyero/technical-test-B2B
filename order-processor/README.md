# order-processor

**Qué es:** el servicio que convierte cada pedido recibido por Kafka en **un único resultado**:
aprobado (con sus importes), rechazado (con sus motivos) o fallo técnico. Es el núcleo de negocio de
la plataforma.

- **Contratos que publica y consume:** [`contracts/`](contracts/README.md)
- **Diseño completo:** [`docs/architecture-proposal.md`](../docs/architecture-proposal.md)

> **Estado actual:** están implementados el dominio, el caso de uso y los adaptadores de Kafka, MongoDB y
> HTTP. Se ejecuta con el resto de la plataforma desde el [`docker-compose.yml`](../README.md) de la raíz.

## Cómo probarlo

Requisito: Java 21. Maven no hace falta: el proyecto trae su propio lanzador (`mvnw`).

```bash
./mvnw verify        # Linux / macOS / Git Bash
mvnw.cmd verify      # Windows (cmd o PowerShell)
```

El código se compila con todas las advertencias activadas, y **cualquier advertencia hace fallar el
build**.

| Qué se prueba | Dónde |
|---|---|
| El ejemplo del enunciado produce exactamente su salida de ejemplo (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11) | `OrderPricerTest.StatementExampleAcceptance` |
| Impuesto por mercado y categoría fiscal (las 9 combinaciones) | `TaxPolicyTest`, `OrderPricerTest.TaxByMarketAndCategory` |
| Exención por régimen del cliente | `TaxPolicyTest`, `OrderPricerTest.TaxByMarketAndCategory` |
| Descuento mayorista: 19, 20 y 21 unidades, por línea, nunca para minoristas | `DiscountPolicyTest`, `OrderPricerTest.WholesaleDiscount` |
| Redondeo HALF_UP en cada importe y totales como suma de líneas ya redondeadas | `MoneyTest`, `OrderPricerTest.Rounding` |
| Reglas de elegibilidad y reporte de todos los motivos | `EligibilityPolicyTest`, `OrderEvaluatorTest` |
| Validaciones del pedido de entrada y casos límite | `OrderValidatorTest` |
| Que el dominio no dependa de ninguna tecnología, y la aplicación solo del dominio | `LayerDependenciesTest` (ArchUnit) |
| Caso de uso: aprobado, rechazado, fallo técnico, duplicado, revisión antigua, conflicto, carrera entre instancias y outbox | `ProcessOrderUseCaseTest` |
| Varias instancias procesando el mismo pedido contra **MongoDB real**: el mismo evento produce un solo efecto, revisiones simultáneas conservan la más nueva, una revisión antigua se ignora. Necesita Docker; sin él se salta | `ConcurrentProcessingTest` (Testcontainers) |
| Consultas en paralelo, límite de concurrencia, tiempo máximo por pedido y cancelación ante el primer fallo | `CatalogLoaderTest` |
| Llamadas HTTP: reintentos ante `5xx`, `429` con `Retry-After`, tiempos límite, `404` de negocio frente a otros `404`, respuestas que no cumplen el contrato | `CatalogHttpClientsTest` (WireMock) |
| El pedido de ejemplo del contrato produce **exactamente** el evento de ejemplo del contrato de salida; todos los ejemplos inválidos se rechazan | `OrderMessageJsonTest` |
| Encabezados de la DLT por categoría de error | `DeadLetterHeadersTest` |

## Cómo está organizado el dominio

```
com.b2b.orders.domain
├── OrderEvaluator      Punto de entrada de las reglas: decide aprobar o rechazar
├── OrderDecision       El resultado de negocio: Approved (con importes) o Rejected (con motivos)
├── validation          OrderValidator: del mensaje recibido a un pedido válido, o la lista de errores
├── eligibility         EligibilityPolicy: cliente activo, del mismo mercado, productos activos
├── pricing             TaxPolicy, DiscountPolicy, OrderPricer: el cálculo de importes
└── model               Order, OrderItem, Market, Money, ClientSnapshot, ProductSnapshot,
                        CatalogData, RejectionReason, Violation
```

**Regla:** el dominio solo usa Java. No conoce Spring, Kafka, MongoDB, HTTP ni Jackson. La prueba
`LayerDependenciesTest` **hace fallar el build** si alguna clase del dominio importa otra cosa.

### Cómo se decide un pedido

```
mensaje recibido ──▶ OrderValidator ──▶ Order válido ──▶ (consultas a clients-api y products-api) ──▶ CatalogData
                          │                                                                         │
                          ▼                                                                         ▼
                 InvalidOrderException                                                   OrderEvaluator
                 (todos los errores → DLT)                                     ┌──────────────┴──────────────┐
                                                                     EligibilityPolicy             OrderPricer
                                                                     ¿hay motivos? → Rejected      → Approved
```

Las consultas a las APIs no son parte del dominio. Si alguna falla técnicamente, el pedido no llega a
`OrderEvaluator`: queda en fallo técnico, porque un rechazo debe basarse en información completa
(supuesto S6). Por eso el dominio solo conoce dos resultados, aprobado y rechazado.

### Decisiones que conviene conocer

- **`Money` redondea al crearse.** Todo importe se redondea a dos decimales con HALF_UP en el momento
  en que se calcula. Así "redondear cada importe" lo garantiza el tipo y no depende de que alguien lo
  recuerde.
- **Los totales se suman, nunca se recalculan.** Cada total del pedido es la suma de los importes de
  las líneas, ya redondeados. Hay una prueba que muestra que recalcular sobre el total daría otro
  resultado (0.49 en vez de 0.48).
- **El precio unitario no se redondea.** Se respeta tal como lo envió el distribuidor, porque es la
  fuente de verdad del precio (supuesto S3). Se redondea el subtotal de la línea.
- **El mensaje se valida completo y se informan todos los errores.** `OrderSubmission` representa el
  pedido tal como llegó: cualquier campo puede faltar o venir mal. Los números se leen como decimales
  exactos para que, por ejemplo, una cantidad `1.5` llegue al validador y se informe como inválida, en
  lugar de truncarse en silencio al leer el mensaje.
- **El rechazo informa todos los motivos** (supuesto S7), siempre en el mismo orden: primero los del
  cliente y luego los de cada producto, en el orden de las líneas.
- **El modelo se protege solo.** Aunque alguien se salte el validador, no se puede crear un `Order`
  sin líneas ni un `OrderItem` con cantidad cero.
- **Sin interfaces innecesarias.** Las políticas de impuestos y descuentos son clases concretas: hay
  una sola implementación de cada una y las reglas vienen fijas en el enunciado. Una interfaz no
  resolvería ningún problema actual.

### Reglas de negocio implementadas

| Regla | Dónde |
|---|---|
| Campos obligatorios; al menos una línea; producto sin repetir; cantidad entera mayor que cero; precio mayor o igual a cero | `OrderValidator` |
| Solo MX, CO y PE; la moneda debe corresponder al mercado (MXN, COP, PEN) | `OrderValidator` |
| `eventVersion` obligatorio (D1); formato de identificadores (D5) | `OrderValidator` |
| Cliente existente y `ACTIVE`; mismo mercado que el pedido; productos existentes en el mercado (D6) y `ACTIVE` | `EligibilityPolicy` |
| Impuesto por mercado y categoría; 0 % si el cliente es `EXEMPT` | `TaxPolicy` |
| 3 % de descuento para `WHOLESALE` en líneas de 20 unidades o más | `DiscountPolicy` |
| Orden de cálculo, redondeo HALF_UP por importe, totales como suma de líneas | `OrderPricer`, `Money`, `Totals` |

## Cómo se procesa un pedido de punta a punta

```
com.b2b.orders
├── domain           Reglas de negocio (sección anterior)
├── application      ProcessOrderUseCase, CatalogLoader, OutboxDelivery, OutboxRelay y los puertos
│   └── port         ClientCatalog, ProductCatalog, OrderRepository, ProcessedOrderPublisher
└── infrastructure
    ├── kafka        Receptor, lectura y escritura de JSON, publicador, encabezados de la DLT, reenvío del outbox
    ├── http         Clientes de clients-api y products-api, con reintentos
    ├── mongo        Escritura condicional y formato del documento
    └── config       Configuración de Spring, Kafka y propiedades
```

1. `OrderCreatedListener` recibe el mensaje y lo lee con `OrderMessageJson`. Si no es JSON válido →
   DLT `DESERIALIZATION`.
2. `ProcessOrderUseCase` valida el pedido (DLT `VALIDATION`) y hace la **verificación previa** en
   MongoDB: duplicado, revisión antigua o conflicto. Solo ahorra trabajo; no es la garantía.
3. `CatalogLoader` consulta el cliente y los productos **en paralelo**, con virtual threads (ADR-001).
4. El dominio decide. Si una consulta falló técnicamente, el pedido queda en `TECHNICAL_FAILURE`.
5. `MongoOrderRepository.saveIfNewer` guarda el resultado y el evento pendiente en **una sola
   escritura condicional** (propuesta, sección 6.2). **Esta es la garantía** contra duplicados y desorden. Si
   no se aplica, el caso de uso vuelve a leer el pedido y lo clasifica. Si lo guardado resulta más viejo
   (dos revisiones crearon el pedido a la vez), reintenta la escritura
   ([notas, sección 1.9](../docs/implementation-notes.md#19-dos-revisiones-que-crean-el-mismo-pedido-a-la-vez)).
6. `OutboxDelivery` publica el evento y lo marca como publicado. Si Kafka falla, el evento queda
   pendiente y `OutboxRelay` lo reintenta cada pocos segundos (ADR-002).
7. Si el resultado debe ir a la DLT, el receptor lanza `DeadLetterException`. El manejador de errores
   de Kafka es el único que escribe en la DLT: conserva el mensaje original y agrega el diagnóstico
   en encabezados.

### Cómo se clasifica cada error

| Situación | Reintentos | Resultado |
|---|---|---|
| clients-api o products-api responden `429` o `5xx`, o no responden a tiempo | 3 intentos, con esperas crecientes y aleatorias. `Retry-After` se respeta hasta 2 s | `TECHNICAL_FAILURE` y DLT `EXTERNAL_TRANSIENT` |
| Responden `400` u otro `4xx`, un `404` sin el código de negocio o una respuesta que no cumple su contrato | Ninguno | `TECHNICAL_FAILURE` y DLT `EXTERNAL_PERMANENT` |
| `404` con `CLIENT_NOT_FOUND` o `PRODUCT_NOT_FOUND` | Ninguno | `REJECTED` (S5) |
| Misma revisión del pedido con otro `eventId` | Ninguno | Se conserva la primera; DLT `VERSION_CONFLICT` |
| MongoDB no responde | 5 intentos con esperas crecientes, **sin avanzar** al siguiente mensaje de la partición | DLT `PERSISTENCE` |
| Cualquier otro error no previsto | Igual que MongoDB: 5 intentos sin avanzar | DLT `UNEXPECTED` |
| Kafka no confirma el evento de salida | Lo reintenta el reenvío periódico del outbox | El pedido ya está guardado; el evento queda pendiente |

### Configuración

Todo se configura en `src/main/resources/application.yml`. Las variables de entorno principales:

| Variable | Valor por defecto |
|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `MONGODB_URI` | `mongodb://localhost:27017/orders` (con tiempos límite cortos) |
| `CLIENTS_API_URL` | `http://localhost:8082` |
| `PRODUCTS_API_URL` | `http://localhost:8081` |
| `LISTENER_CONCURRENCY` | `3` (un hilo de consumo por partición) |
| `LOG_FORMAT` | `ecs` (logs JSON con `orderId` y `eventId` en cada línea) |
