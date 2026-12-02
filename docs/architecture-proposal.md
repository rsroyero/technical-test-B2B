# Propuesta de arquitectura — Plataforma confiable de pedidos B2B

**Para qué sirve este documento:** describe cómo se construirá la solución y por qué, **antes** de
escribir código, como pide el enunciado (página 12). Los cambios que surjan durante la implementación
no se reflejan aquí: se registran en [implementation-notes.md](implementation-notes.md).

**Cómo leerlo:**
- Cada sección empieza con un resumen y luego entra en el detalle técnico.
- Lo que el enunciado no dice y asumimos está en la sección 2 y se cita como *S1*, *S2*, etc.
- Las dos decisiones de mayor impacto tienen su propio registro:
  - [ADR-001](adr/ADR-001-modelo-concurrencia.md): modelo de concurrencia.
  - [ADR-002](adr/ADR-002-consistencia-persistencia-publicacion.md): consistencia entre base de datos y Kafka.

## Términos usados

| Término | Significado |
|---|---|
| Evento | Mensaje que avisa que algo ocurrió; por ejemplo, "se creó un pedido" |
| Tópico | Canal de Kafka donde se publican los eventos de un mismo tipo |
| Partición | Subdivisión de un tópico. Los eventos de un mismo pedido caen en la misma partición y se leen en orden |
| Offset | Posición de lectura dentro de una partición. *Confirmar el offset* es marcar un mensaje como procesado |
| Entrega *at-least-once* | Kafka garantiza que todo mensaje llega, pero puede llegar más de una vez |
| Idempotencia | Procesar el mismo mensaje varias veces tiene el mismo efecto que procesarlo una vez |
| Revisión del pedido | Número (`eventVersion`) que aumenta cada vez que se corrige un pedido (supuesto S1) |
| DLT (*Dead Letter Topic*) | Tópico donde se dejan los mensajes que no se pudieron procesar, para revisarlos |
| Outbox | Técnica para no perder eventos: el evento se guarda junto con el resultado y se publica después |

---

## 1. Entendimiento del problema

**En resumen:** distribuidores de México, Colombia y Perú envían pedidos. order-processor debe
convertir cada pedido en **un único resultado**, que puede ser:
- **aprobado**, con sus importes;
- **rechazado**, con sus motivos;
- **fallo técnico**, cuando un problema técnico impide decidir.

Para eso consulta los datos del cliente y de los productos en dos servicios internos, guarda el
resultado y lo publica.

Lo difícil no es el cálculo, sino que el resultado sea **confiable** aunque fallen partes del sistema:

| Lo que puede pasar | Lo que exige al diseño |
|---|---|
| Kafka entrega el mismo pedido más de una vez | Procesarlo dos veces no debe duplicar el resultado. La protección la da la base de datos, no una verificación previa del tipo "¿ya existe?" |
| Un pedido llega en varias revisiones, incluso en desorden | Una revisión vieja nunca reemplaza a una más nueva |
| Los servicios de clientes o productos fallan o tardan | Distinguir un fallo temporal (se reintenta) de uno definitivo (no se reintenta) y de un rechazo de negocio |
| La base de datos (MongoDB) y Kafka no se pueden actualizar en una sola operación | El evento de salida se guarda junto con el resultado (outbox) para no perderlo |
| Importes con impuestos, descuentos y redondeos | Decimales exactos (`BigDecimal`), redondeo HALF_UP en cada importe y totales como suma de importes ya redondeados |
| Tres tecnologías distintas (Java, Go, NestJS) | Contratos explícitos y versionados, y un formato de error común |

### Verificación del ejemplo del enunciado

El enunciado aclara que su ejemplo de salida *"no constituye un resultado esperado"*. Aun así, si el
cliente es mayorista (`WHOLESALE`) con régimen `GENERAL` en México y ambos productos son `STANDARD`, el
pedido de entrada produce **exactamente** la salida de ejemplo:

| Línea | Bruto | Descuento | Neto | Impuesto (16 %) | Total |
|---|---|---|---|---|---|
| PRD-001: 24 × 35.50 | 852.00 | 25.56 (3 %, porque son 20 unidades o más) | 826.44 | 132.23 | 958.67 |
| PRD-008: 12 × 82.00 | 984.00 | 0.00 | 984.00 | 157.44 | 1141.44 |
| **Pedido** | **1836.00** | **25.56** | **1810.44** | **289.67** | **2100.11** |

Esto confirma que el impuesto se redondea **por línea** y luego se suma. Usaremos este caso como
prueba de aceptación del cálculo.

---

## 2. Supuestos

**En resumen:** son puntos que el enunciado no define y que necesitamos fijar para avanzar. Cada uno
indica qué cambiaría si resultara falso.

| # | Supuesto | Si resultara falso… |
|---|---|---|
| S1 | **`eventVersion` es el número de revisión del pedido**: aumenta cada vez que se corrige el mismo `orderId`. La versión del *formato* del mensaje ya está en el nombre del tópico (`.v1`). Es la única lectura en la que los casos del enunciado *"mismo `orderId` y `eventVersion`"* y *"versión menor después de una mayor"* tienen sentido. | Se usaría la fecha `occurredAt` para decidir qué revisión es más nueva. |
| S2 | Quien publica los pedidos usa `orderId` como clave del mensaje (lo recomienda el enunciado). Así, todas las revisiones de un pedido caen en la misma partición y llegan en orden. **La corrección no depende de esto**: la garantiza la base de datos. | Habría más conflictos que resolver en la base de datos, con el mismo resultado final. |
| S3 | **El precio unitario que trae el pedido (`unitPrice`) es el precio válido.** Products API no informa precios. Products API aporta si el producto existe, su estado, nombre, SKU y categoría fiscal. | Se agregaría el precio a Products API y una regla para resolver diferencias. |
| S4 | Los productos se consultan **por mercado**. Un producto que no se vende en el mercado del pedido se trata como inexistente (`404`). | — |
| S5 | Un cliente o producto inexistente (`404`) es un **rechazo de negocio**, no un fallo técnico: reintentar no cambia el resultado. | — |
| S6 | Si **cualquier** consulta falla técnicamente (tras los reintentos), el pedido queda en **fallo técnico**, aunque otra consulta ya muestre un motivo de rechazo. Un rechazo debe basarse en información completa, y un fallo técnico se puede reprocesar. | — |
| S7 | Un rechazo informa **todos** los motivos encontrados, no solo el primero, para que el distribuidor corrija todo en un solo intento. | — |
| S8 | Un mensaje que no cumple el contrato no se guarda como pedido (lo exige el enunciado) y va directo a la DLT, **sin reintentos**. | — |
| S9 | En `orders.processed.v1` solo se publican pedidos **aprobados y rechazados**, como indica el enunciado. Los fallos técnicos se guardan y van a la DLT, pero no generan evento de negocio. | Se agregaría ese estado al contrato de salida (cambio compatible). |
| S10 | El campo `channel` es opcional e informativo: no participa en ninguna regla. | — |
| S11 | Quienes consumen `orders.processed.v1` **descartan duplicados** usando el identificador del evento (`eventId`). | — |
| S12 | Una nueva revisión de un pedido ya aprobado **reemplaza** el resultado anterior: es una corrección del mismo pedido, no un segundo pedido. El historial queda guardado. | Si el negocio exigiera que un pedido aprobado no cambie, la revisión se rechazaría con un motivo explícito. |

---

## 3. Responsabilidades y límites de cada componente

**En resumen:** cada servicio tiene una responsabilidad clara y las dependencias van en un solo
sentido. order-processor consulta a los demás; ninguno lo consulta a él.

```
                       ┌──────────────────────────────┐
 orders.created.v1 ──▶ │        order-processor        │ ──▶ orders.processed.v1
      (Kafka)          │  Java 21 · Spring Boot 3.x    │ ──▶ orders.processing.dlt
                       └───┬──────────┬───────────┬───┘
                 HTTP/JSON │          │ HTTP/JSON │
                           ▼          ▼           ▼
                   clients-api   products-api   MongoDB (orders)
                    (NestJS)        (Go)
```

| Componente | Es responsable de | No hace | Puede depender de |
|---|---|---|---|
| **order-processor** | Las reglas de elegibilidad, impuestos, descuentos y redondeo; el resultado de cada pedido; los contratos de salida y de la DLT | No es dueño de los datos de clientes ni productos: guarda solo una copia de lo que usó para decidir | Kafka, MongoDB, clients-api, products-api |
| **products-api** | El catálogo de productos por mercado | No conoce pedidos, precios ni tasas de impuesto: solo la *categoría* fiscal del producto | Nada (datos de ejemplo en memoria) |
| **clients-api** | Los datos comerciales del cliente | No conoce pedidos ni reglas de descuento | Nada (datos de ejemplo en memoria) |
| **MongoDB (colección `orders`)** | Guardar los resultados | Solo order-processor escribe en ella. Otros sistemas se enteran por el evento de salida | — |

---

## 4. Capas, puertos y adaptadores (order-processor)

**En resumen:** las reglas de negocio se escriben en un núcleo que **no depende de ninguna
tecnología** (Kafka, MongoDB, HTTP ni Spring). Las tecnologías se conectan al núcleo a través de
**puertos**, que son interfaces definidas por el propio núcleo. Así:
- una regla se prueba sin levantar infraestructura;
- cambiar una tecnología no obliga a tocar las reglas.

| Capa | Qué contiene | Ejemplo |
|---|---|---|
| **Dominio** | Reglas de negocio puras: validación, elegibilidad, impuestos, descuentos, redondeo | `OrderPricer` calcula los importes de un pedido |
| **Aplicación** | El caso de uso que coordina los pasos, y los puertos | `ProcessOrderUseCase`: validar → consultar → decidir → guardar → publicar |
| **Infraestructura** | Los adaptadores de cada tecnología y la configuración | El receptor de Kafka, los clientes HTTP, el repositorio de MongoDB |

```
com.b2b.orders
├── domain                ← Java puro. Sin Spring, Kafka, Mongo, Jackson ni HTTP.
│   ├── model             Order, OrderLine, Market, Money, ClientSnapshot, ProductSnapshot,
│   │                     ProcessedOrder, OrderStatus, RejectionReason
│   ├── validation        OrderValidator
│   ├── eligibility       EligibilityPolicy
│   └── pricing           TaxPolicy, DiscountPolicy, OrderPricer
├── application
│   ├── ProcessOrderUseCase
│   ├── port.in           ProcessOrderCommand
│   └── port.out          ClientCatalog, ProductCatalog, OrderRepository,
│                         ProcessedOrderPublisher, DeadLetterPublisher, Clock
└── infrastructure
    ├── kafka             Receptor, formatos de mensaje, envío a DLT, reenvío del outbox
    ├── http              Clientes de clients-api y products-api, reintentos
    ├── mongo             Formato del documento guardado, índices
    └── config            Configuración, hilos, observabilidad
```

**Regla de dependencias:** infraestructura → aplicación → dominio. El dominio no conoce a nadie. Es un
solo módulo Maven, y una prueba automática (**ArchUnit**) falla si el dominio importa una tecnología.
La regla se verifica, no depende de la buena voluntad.

**Tres representaciones de un mismo dato, con traducción explícita entre ellas:**
- el formato del mensaje (Kafka/HTTP);
- el modelo de dominio;
- el documento guardado en MongoDB.

Si cambia el formato de un servicio externo o de la base de datos, el dominio no se toca. Las
traducciones se escriben a mano: son pocas, y una librería no aportaría nada a esta escala.

**Puertos de salida:**

| Puerto | Qué hace | Qué responde |
|---|---|---|
| `ClientCatalog.find(clientId)` | Consulta un cliente | Encontrado (con sus datos) o no encontrado. Si hay un error técnico, lo informa como temporal o definitivo |
| `ProductCatalog.find(productId, market)` | Consulta un producto en un mercado | Igual que el anterior |
| `OrderRepository.saveIfNewer(resultado)` | Guarda el resultado solo si es una revisión más nueva, en una sola operación | Guardado, duplicado, obsoleto o conflicto de revisión |
| `ProcessedOrderPublisher.publish(evento)` | Publica el resultado | Espera la confirmación de Kafka (con tiempo límite) |
| `DeadLetterPublisher.send(original, fallo)` | Envía el mensaje a la DLT | Conserva el mensaje original y agrega el diagnóstico |

---

## 5. Flujo principal y flujos de error

### 5.1 Flujo principal

**En resumen:** recibir → validar → evitar trabajo repetido → consultar → decidir → guardar →
publicar → confirmar.

1. **Recibir** el pedido desde Kafka. A partir de aquí, cada registro de log incluye `orderId` y
   `eventId`.
2. **Leer** el mensaje. Si no es un JSON válido, se envía a la DLT (`DESERIALIZATION`).
3. **Validar** el contrato. Si no lo cumple, se envía a la DLT (`VALIDATION`) y no se guarda.
4. **Verificación previa** en la base de datos. Solo sirve para ahorrar consultas; **no es la
   garantía** (esa está en el paso 7):
   - mismo evento ya procesado → **duplicado**. Si su evento de salida quedó pendiente, se reintenta
     publicarlo;
   - ya existe una revisión más nueva → **obsoleto**, se ignora;
   - misma revisión con otro evento → **conflicto**, se envía a la DLT.
5. **Consultar** el cliente y los productos **en paralelo**, cada consulta con tiempo límite y
   reintentos.
6. **Decidir** con las reglas de negocio:
   - si hay motivos de rechazo → **REJECTED**, con todos los motivos;
   - si no los hay → se calculan los importes → **APPROVED**.
7. **Guardar** el resultado junto con el evento de salida pendiente, en **una sola operación atómica**
   (sección 6). Si otro proceso se adelantó, se clasifica como en el paso 4.
8. **Publicar** en `orders.processed.v1` y marcar el evento como publicado. Si la publicación falla,
   el evento queda pendiente y un proceso periódico lo reintenta (sección 7).
9. **Confirmar** a Kafka que el mensaje se procesó (*commit* del offset).

### 5.2 Clasificación de errores

| Tipo de error | Ejemplos | ¿Se reintenta? | Estado del pedido | Destino |
|---|---|---|---|---|
| Mensaje ilegible | JSON dañado | No | No se guarda | DLT `DESERIALIZATION` |
| Mensaje inválido | Faltan las líneas, cantidad en cero, moneda que no corresponde al mercado | No | No se guarda | DLT `VALIDATION` |
| Rechazo de negocio | Cliente bloqueado, mercado distinto, producto descontinuado | No | `REJECTED` | `orders.processed.v1` |
| Cliente o producto inexistente | `404` | No | `REJECTED` | `orders.processed.v1` |
| Fallo externo temporal | `429`, `500`, `502`, `503`, tiempo agotado, conexión rechazada | **Sí** | `TECHNICAL_FAILURE` si se agotan los intentos | DLT `EXTERNAL_TRANSIENT` |
| Fallo externo definitivo | `400`, `401`, `403` u otro `4xx`; respuesta que no cumple el contrato | No | `TECHNICAL_FAILURE` | DLT `EXTERNAL_PERMANENT` |
| Conflicto de revisión | Mismo `orderId` y `eventVersion` con distinto `eventId` | No | Sin cambios (se conserva el primero) | DLT `VERSION_CONFLICT` |
| Base de datos no disponible | MongoDB caído o sin respuesta | **Sí**, con esperas crecientes, sin avanzar al siguiente mensaje | — | DLT `PERSISTENCE` si se agotan los intentos |
| No se pudo publicar el resultado | Kafka no confirma `orders.processed.v1` | Sí, mediante el outbox | Sin cambios (ya está guardado) | Queda pendiente de publicar |
| No se pudo enviar a la DLT | Kafka no confirma la DLT | Sí, se reprocesa el mensaje completo (es seguro, por idempotencia) | — | — |

### 5.3 Política de llamadas HTTP

| Parámetro | Valor inicial (configurable) | Por qué |
|---|---|---|
| Tiempo máximo para conectar | 500 ms | Es red interna: si no conecta rápido, el servicio está caído |
| Tiempo máximo de respuesta | 2 s | Margen amplio sobre una respuesta normal de pocos cientos de milisegundos |
| Intentos máximos | 3 (1 + 2 reintentos) | Absorbe fallas breves sin alargar demasiado el procesamiento |
| Espera entre intentos | Empieza en 200 ms y se duplica, con una variación aleatoria | Evita que muchos procesos reintenten al mismo tiempo |
| `429` con `Retry-After` | Se respeta la espera indicada, hasta 2 s | Si no alcanza, se agotan los intentos y el pedido queda en fallo técnico |
| Tiempo máximo por pedido | ≈ 10 s en el peor caso | Muy por debajo del límite de Kafka (5 min), que si se supera reasigna el trabajo a otra instancia |

**Nunca se reintentan:** mensajes inválidos, rechazos de negocio, `404`, otros `4xx`, respuestas que
no cumplen el contrato ni conflictos de revisión.

**Si una consulta falla a mitad de camino:**
- Las consultas de productos van en paralelo. Si una falla técnicamente, se cancelan las demás y el
  pedido completo queda en fallo técnico. **Nunca se guarda un pedido con información a medias.**
- Si el proceso se detiene en medio de un pedido, el mensaje no se confirmó y Kafka lo vuelve a
  entregar. La idempotencia (sección 6) evita que se duplique.
- En un apagado controlado, el servicio deja de recibir mensajes y termina el que está procesando.

### 5.4 Formato de la DLT (`orders.processing.dlt`)

- El **mensaje original se conserva sin cambios**, con su misma clave. Así se puede reprocesar
  publicándolo de nuevo.
- El diagnóstico viaja en los **encabezados** del mensaje:

| Encabezado | Contenido |
|---|---|
| `x-order-id`, `x-event-id` | Identificadores del pedido y del evento, si se pudieron leer |
| `x-error-category` | `DESERIALIZATION`, `VALIDATION`, `EXTERNAL_TRANSIENT`, `EXTERNAL_PERMANENT`, `VERSION_CONFLICT` o `PERSISTENCE` |
| `x-error-cause` | Causa resumida, sin trazas técnicas ni datos sensibles |
| `x-attempts` | Cantidad de intentos |
| `x-failed-at` | Fecha y hora del fallo (UTC) |
| `x-component` | `order-processor` |
| `kafka_dlt-original-topic`, `-partition`, `-offset` | Ubicación del mensaje original (los agrega Spring Kafka) |

No se registran secretos, respuestas completas de otros servicios ni datos personales.

---

## 6. Estrategia de idempotencia y concurrencia

**En resumen:** cada pedido tiene **un único documento** en la base de datos, identificado por su
`orderId`. Toda escritura es **una sola operación** que solo tiene efecto si trae una revisión más
nueva. Por eso, aunque el mismo pedido llegue varias veces o se procese en paralelo, solo una
escritura tiene efecto.

### 6.1 Modelo de concurrencia (detalle en ADR-001)

- Kafka reparte los pedidos en particiones, y el servicio procesa varias particiones en paralelo.
- **Dentro de una partición, los pedidos se procesan de a uno**, en orden. Así se respeta el orden de
  las revisiones de un mismo pedido (S2).
- Las consultas de un pedido (cliente y productos) se hacen en paralelo con **virtual threads**
  (Java 21): hilos livianos que permiten escribir código simple y secuencial sin perder rendimiento.

### 6.2 La garantía: un documento por pedido y una escritura condicional atómica

El identificador del documento es el `orderId`, y la base de datos no permite dos documentos con el
mismo identificador. La escritura es **una sola operación** de MongoDB:

```js
updateOne(
  { _id: orderId,
    $or: [ { eventVersion: { $lt: incomingVersion } },                    // revisión más nueva
           { eventVersion: incomingVersion, eventId: incomingEventId,     // reproceso del mismo evento
             status: "TECHNICAL_FAILURE" } ] },                           //   después de un fallo técnico
  { $set: { ...resultado, outbox: {...PENDING} }, $push: { history: {$each:[...], $slice:-20} } },
  { upsert: true })
```

Cómo se comporta:

- **El pedido no existe:** se crea.
- **El pedido existe y la escritura trae una revisión más nueva:** se actualiza.
- **El pedido existe y la escritura no cumple la condición:** MongoDB intenta crear otro documento con
  el mismo identificador y lo rechaza (`DuplicateKey`). Eso significa *"no hubo ningún efecto"*.
  Entonces se lee el documento vigente para saber si fue un duplicado, un obsoleto o un conflicto.
- **Dos procesos escriben el mismo pedido al mismo tiempo:** la base de datos aplica las escrituras de
  a una, así que no pueden ganar ambos.

> El enunciado advierte que *"verificar si existe y luego guardar"* no basta cuando hay concurrencia.
> La verificación previa del paso 4 solo ahorra consultas. **La garantía depende únicamente de esta
> escritura condicional.**

### 6.3 Los tres casos del enunciado

| Caso | Resultado | Qué pasa |
|---|---|---|
| 1. El mismo `eventId` llega repetido | **Duplicado** | No se genera ningún efecto nuevo. Si su evento de salida quedó pendiente, se publica **el mismo** evento (con el mismo `eventId`). Se registra en métricas. |
| 2. Mismo `orderId` y `eventVersion`, pero distinto `eventId` | **Conflicto de revisión** | Se conserva el primero que se guardó. El segundo va a la DLT: es un error de quien publica los pedidos y alguien debe investigarlo. |
| 3. Llega una revisión menor después de una mayor | **Obsoleto** | Se ignora y se registra. Nunca reemplaza al resultado más nuevo. |
| Reproceso desde la DLT de un pedido en fallo técnico | Permitido | Mismo `eventId` y misma revisión: la condición de escritura lo admite y lleva el pedido a su resultado final. |

### 6.4 Cuándo se confirma un mensaje a Kafka

- Un mensaje se confirma **solo cuando terminó su procesamiento**: guardado, o enviado a la DLT.
  La confirmación automática de Kafka está desactivada.
- Resultado: si el proceso se interrumpe, el mensaje se vuelve a entregar (*at-least-once*). Es seguro
  gracias a la escritura condicional (6.2).
- Si la base de datos no está disponible, el mensaje se reintenta con esperas crecientes **sin avanzar
  al siguiente** de esa partición, para no romper el orden. Si se agotan los intentos, va a la DLT y
  se confirma.

---

## 7. Consistencia entre MongoDB y Kafka (detalle en ADR-002)

**En resumen:** MongoDB y Kafka no se pueden actualizar en una misma operación, así que "guardar y
publicar" podría quedar a medias. Para evitarlo, el evento de salida se guarda **dentro del mismo
documento del pedido**, en la misma escritura, y se publica después. Si la publicación falla, el
evento sigue guardado y un proceso periódico lo vuelve a intentar.

Cómo funciona:

1. El resultado y el evento pendiente se guardan juntos en **una sola escritura** (sección 6.2). No
   hacen falta transacciones de base de datos.
2. Después se publica el evento y se marca como `PUBLISHED`. La marca solo se aplica si el evento
   guardado sigue siendo el mismo; así no se marca uno que una revisión más nueva ya reemplazó.
3. Un **proceso periódico** busca eventos pendientes con más de *N* segundos de antigüedad y los
   publica.
4. El identificador del evento de salida se **calcula siempre igual** a partir del evento de entrada.
   Si un evento se publica dos veces, ambas copias tienen el mismo identificador y el consumidor
   descarta la repetida (S11).

| Situación que el enunciado pide evitar | Cómo se evita |
|---|---|
| Pedido guardado sin evento de salida | No puede quedar así de forma permanente: el evento queda guardado como pendiente hasta publicarse. La demora máxima es el intervalo del proceso periódico. |
| Evento publicado sin pedido guardado | Imposible: solo se publica **después** de confirmar la escritura. |
| Más de un efecto de negocio para el mismo pedido | Un único documento por pedido y escritura condicional. Las publicaciones repetidas tienen el mismo identificador. |

**Costo aceptado:** si llega la revisión *v2* antes de que se publique la *v1*, el evento de *v1* se
reemplaza y nunca se publica. Los consumidores reciben el **estado vigente** del pedido, no cada
revisión intermedia. Es aceptable porque el evento representa el estado del pedido. Si el negocio
necesitara cada revisión, el outbox pasaría a una colección propia con transacciones (sección 11).

---

## 8. Compatibilidad y evolución de contratos

**En resumen:** cada contrato tiene un dueño. Los cambios compatibles se publican sin afectar a nadie,
y los incompatibles se publican como una versión nueva que convive con la anterior.

### 8.1 Quién es dueño de cada contrato

| Contrato | Dueño | Quién lo usa | Ubicación propuesta |
|---|---|---|---|
| `orders.created.v1` | El sistema que publica los pedidos (**supuesto**: el enunciado no lo identifica) | order-processor | `contracts/events/orders.created.v1.schema.json` |
| `orders.processed.v1` | order-processor | Sistemas posteriores | `contracts/events/orders.processed.v1.schema.json` |
| DLT (`orders.processing.dlt`) | order-processor | Soporte / operación | `contracts/events/orders.processing.dlt.md` |
| `GET /products/{id}?market=` | products-api | order-processor | `contracts/http/products-api.openapi.yaml` |
| `GET /clients/{id}` | clients-api | order-processor | `contracts/http/clients-api.openapi.yaml` |
| Formato de error HTTP | Estándar común de la plataforma | Todas las APIs | Estándar RFC 9457 (*Problem Details*) con un campo `code` adicional |

### 8.2 Cómo evolucionan

- **Cambios compatibles** (agregar un dato opcional, agregar un valor solo informativo): se publican
  en la misma versión. Los consumidores ignoran los datos que no conocen.
- **Un valor nuevo con significado de negocio** (por ejemplo, un nuevo segmento de cliente) **se
  considera incompatible**, porque el consumidor necesita saber qué hacer con él. Mientras no lo
  sepa, lo trata como una respuesta que no cumple el contrato, sin adivinar.
- **Cambios incompatibles:**
  - en eventos, un tópico nuevo (`orders.created.v2`), con publicación en ambas versiones hasta
    retirar la anterior de forma coordinada;
  - en APIs, una ruta nueva con prefijo `/v2`;
  - nunca se cambia el significado de un dato existente.
- **Validación en CI:**
  - revisión automática del formato de los contratos;
  - cada proveedor comprueba en sus pruebas que sus respuestas reales cumplen su contrato;
  - el consumidor comprueba con el mismo contrato las respuestas simuladas que usa en sus pruebas;
  - detección automática de cambios incompatibles contra la rama principal.
- **Coordinación entre equipos:**
  1. El proveedor propone el cambio del contrato **antes** que el código.
  2. El equipo consumidor debe aprobarlo; sin esa aprobación no se integra.
  3. Después, cada equipo implementa en paralelo contra el contrato aprobado.

### 8.3 Información que no debe salir de cada servicio

- **products-api** expone solo lo que el pedido necesita para decidir. El resto de la información del
  catálogo queda dentro del servicio.
- **clients-api** expone solo los datos comerciales que usan las reglas. El resto de la información
  del cliente queda dentro del servicio.
- **order-processor** guarda una copia mínima del cliente (identificador, nombre, segmento, régimen
  y mercado). El evento de salida publica **solo** estado, importes y motivos, sin datos fiscales del
  cliente.
- **Los errores HTTP** nunca muestran trazas técnicas ni detalles internos.

---

## 9. Riesgos y posibles regresiones

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Quien publica los pedidos no usa `orderId` como clave | Las revisiones de un pedido llegan en desorden | La escritura condicional garantiza el resultado correcto igualmente. La recomendación queda documentada en el contrato |
| Un servicio de consulta cae por mucho tiempo | Muchos pedidos en fallo técnico y una DLT llena | Reproceso seguro desde la DLT. Siguiente paso: un *circuit breaker* que deje de llamar a un servicio caído |
| MongoDB cae | Los pedidos se detienen en su partición (por diseño) y se acumulan | Alerta por acumulación de mensajes pendientes; reintentos acotados y luego DLT |
| Error en el redondeo o en una regla fiscal | Importes incorrectos | Pruebas por mercado, categoría fiscal y régimen; el ejemplo del enunciado como prueba de aceptación |
| Un servicio agrega un valor nuevo a una lista (por ejemplo, un segmento) | Pedidos en fallo técnico | Contrato versionado y CI; métrica por tipo de error |
| Se pierde una revisión intermedia en el outbox (sección 7) | El consumidor no ve la *v1* | Costo aceptado y documentado |
| Precios leídos como números de punto flotante | Errores de centavos | Los importes se leen como decimales exactos desde la entrada del mensaje |
| El dominio empieza a depender de una tecnología | Se pierde el aislamiento de las reglas | Prueba automática de arquitectura (ArchUnit) en CI |

---

## 10. Estrategia de pruebas

**En resumen:** las reglas de negocio se prueban en detalle y sin infraestructura. Los casos difíciles
(duplicados, concurrencia y fallos) se prueban con infraestructura real en contenedores.

| Nivel | Qué prueba | Herramientas |
|---|---|---|
| Dominio | Cálculo por mercado y categoría fiscal; exención por régimen; descuento mayorista (19, 20 y 21 unidades); redondeo y totales; elegibilidad; validaciones y casos límite; el ejemplo del enunciado | JUnit 5, pruebas parametrizadas, AssertJ |
| Aplicación | Coordinación con servicios simulados: rechazo frente a fallo técnico, clasificación de errores, duplicados y obsoletos | JUnit 5 |
| Arquitectura | Que el dominio no dependa de Spring, Kafka, MongoDB ni Jackson | ArchUnit |
| Llamadas HTTP | Tiempos límite; reintentos ante `429` y `5xx`; ningún reintento ante `404` o `400`; `Retry-After`; respuestas inválidas | WireMock |
| Base de datos | Escritura condicional: duplicado, obsoleto, conflicto, y **N procesos con el mismo evento al mismo tiempo producen exactamente un efecto** | Testcontainers (MongoDB) |
| Integración completa | Publicar en Kafka y verificar el documento y el evento de salida; duplicado sin doble efecto; mensaje inválido a la DLT; fallo temporal a fallo técnico y DLT; falla de publicación recuperada por el outbox | Testcontainers (Kafka y MongoDB), WireMock |
| products-api | Casos de la consulta y del handler: `200`, `400`, `404`, formato de error, cancelación | `testing`, `httptest` |
| clients-api | Servicio y endpoint: `200`, `400`, `404`, formato de error | Jest, Supertest |

**Cómo se simulan fallos:**
- En las pruebas de order-processor, con WireMock.
- En la ejecución local (docker-compose), las APIs aceptan identificadores especiales que provocan
  fallos, solo si se activa `FAULT_INJECTION_ENABLED=true`. Por ejemplo:
  - `PRD-FAIL-503` responde `503`;
  - `PRD-SLOW` tarda más que el tiempo límite;
  - `CLI-FAIL-429` responde `429`.

  Así se pueden demostrar los reintentos, el fallo técnico y la DLT con un pedido real.

---

## 11. Decisiones descartadas y motivos

| Alternativa | Por qué se descartó |
|---|---|
| Programación reactiva (WebFlux / Reactor) | Más difícil de leer y depurar, sin beneficio real: el rendimiento lo limita el orden por partición, y los virtual threads dan paralelismo con código simple (ADR-001) |
| Reintentos mediante tópicos adicionales (`@RetryableTopic`) | Rompe el orden de las revisiones de un pedido y agrega tópicos. Para fallas breves bastan los reintentos dentro del proceso |
| Transacciones de Kafka (*exactly-once*) | No incluyen la escritura en MongoDB, así que no resuelven el problema real |
| Outbox en una colección separada con transacción | Requiere configurar MongoDB en *replica set* y más piezas. Guardar el evento en el mismo documento logra lo mismo con una sola escritura (ADR-002) |
| Captura de cambios de la base de datos (Debezium) | Infraestructura desproporcionada para el alcance |
| Colección aparte para registrar eventos procesados | Sería una segunda escritura que coordinar. El documento del pedido ya guarda el `eventId` y la revisión |
| Varios módulos Maven para aislar el dominio | Más estructura de la necesaria. La prueba de arquitectura (ArchUnit) da la misma garantía con menos esfuerzo |
| Avro con Schema Registry | Valioso a gran escala. Aquí alcanza con JSON y JSON Schema versionado (queda como opcional) |
| Framework web en Go (gin, echo) | Desde Go 1.22, la librería estándar ya enruta por método y ruta. Un solo endpoint no justifica una dependencia |
| Base de datos en las APIs | El enunciado no la exige. Los datos en memoria quedan detrás de una interfaz que se puede reemplazar |
| Caché de productos o Redis | No hay evidencia de que haga falta, y agrega estado e invalidación. Opcional si la latencia lo pidiera |
| *Circuit breaker* (Resilience4j) | Útil, pero no imprescindible en la primera versión. Queda como siguiente paso; solo se usan los reintentos |

---

## 12. Plan de implementación incremental

**En resumen:** primero los acuerdos (documentación y contratos), luego los servicios pequeños, luego
el núcleo de negocio y por último la integración. Cada paso deja el repositorio funcionando y con
pruebas en verde.

| # | Paso | Qué se puede verificar al terminar |
|---|---|---|
| 1 | Repositorio base, esta propuesta y los ADR-001 y 002 | Documentación revisada |
| 2 | Contratos | Formatos de los eventos y de ambas APIs, formato de error común y ejemplos |
| 3 | products-api (Go) | `go test ./...` en verde, healthcheck, apagado controlado, al menos 10 productos de ejemplo |
| 4 | clients-api (NestJS) | `npm test` y pruebas de endpoint en verde, healthcheck, al menos 6 clientes de ejemplo |
| 5 | order-processor: dominio | Pruebas de reglas y cálculo (incluido el ejemplo del enunciado) y prueba de arquitectura |
| 6 | order-processor: aplicación y adaptadores | Caso de uso, HTTP con reintentos, escritura condicional en MongoDB, Kafka, DLT y outbox |
| 7 | Integración | Pruebas con contenedores: flujo normal, duplicados, concurrencia, fallos y DLT |
| 8 | Ejecución local | `docker-compose.yml`, comandos para publicar un pedido y verificar el resultado, README |
| 9 | Observabilidad y documentos finales | Logs estructurados, métricas, guía para investigar un pedido, `implementation-notes.md`, `technical-leadership.md`, uso de IA |
| 10 | Opcionales (si hay tiempo) | Pruebas de contrato en CI, prueba de carga pequeña, *circuit breaker* |

**Si el tiempo no alcanza**, se recorta desde el final: primero el paso 10 completo, y del paso 9 solo
se conservan las métricas mínimas. Los pasos 5 a 7 **no se recortan**, porque concentran lo que más
se evalúa: reglas, idempotencia y pruebas.
