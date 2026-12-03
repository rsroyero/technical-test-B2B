# Notas de implementación

**Para qué sirve este documento:** registra en qué se apartó la implementación de la
[propuesta inicial](architecture-proposal.md) y por qué, además de la deuda técnica asumida, lo que
quedó pendiente y lo que haríamos con más tiempo. Se actualiza al terminar cada paso.

La estructura sigue los seis puntos que pide el enunciado para este documento (página 13).

---

## 1. Diferencias entre la propuesta y la implementación

### 1.1 Dónde viven los contratos

| | |
|---|---|
| **Propuesta (sección 8.1)** | Todos los contratos en una carpeta central `contracts/` |
| **Implementación** | Cada contrato vive en la carpeta de su servicio dueño. Un índice general está en [contracts.md](contracts.md) |
| **Por qué** | La propuesta buscaba dejar claro quién es dueño de cada contrato. Con la carpeta central, eso dependía de una configuración aparte (`CODEOWNERS`). Con cada contrato en su servicio, la propia estructura del repositorio lo muestra. |

### 1.2 Formato común de errores

| | |
|---|---|
| **Propuesta (sección 8.1)** | Un archivo compartido con el formato de error, usado por todas las APIs |
| **Implementación** | Una **convención** documentada (estándar RFC 9457). Cada API la declara en su propio contrato |
| **Por qué** | Lo que debe ser común es la regla, no un archivo. Un archivo compartido ata a los tres servicios a un mismo artefacto; la regla documentada logra lo mismo sin esa dependencia. |

### 1.3 Validación de contratos en CI

| | |
|---|---|
| **Propuesta (sección 8.2)** | Revisión automática de los archivos de contrato y comparación contra la versión anterior en CI |
| **Implementación** | Cada servicio comprueba su parte del contrato con sus propias pruebas. La comparación automática queda como opcional |
| **Por qué** | El enunciado pide *definir* cómo se validan los contratos en CI, y pone las pruebas de contrato automáticas entre las funcionalidades opcionales (sección 18). Una herramienta dedicada (un comparador de esquemas y de OpenAPI) habría sumado otra dependencia al CI solo para esto. |

### 1.4 Healthcheck de clients-api

| | |
|---|---|
| **Contrato inicial** | `/health` responde `503 DOWN` cuando el servicio inicia un apagado controlado |
| **Implementación** | clients-api no implementa apagado controlado, así que `/health` siempre responde `200 UP`. El contrato conserva `503` como reservado |
| **Por qué** | El enunciado exige apagado controlado solo para products-api. En clients-api se decidió no agregarlo para mantener el servicio mínimo. Conservar `503` en el contrato permite agregarlo después sin un cambio incompatible |

### 1.5 Envío a la DLT

| | |
|---|---|
| **Propuesta (sección 4)** | Un puerto `DeadLetterPublisher` que el caso de uso llama para enviar un mensaje a la DLT |
| **Implementación** | El caso de uso solo **decide** y devuelve el resultado (`ProcessingOutcome`). El manejador de errores de Spring Kafka es el **único** componente que escribe en la DLT |
| **Por qué** | La DLT debe guardar el mensaje original sin cambios, y solo el adaptador de Kafka lo tiene. Con un único punto de escritura, un fallo al enviar a la DLT se resuelve igual que cualquier otro error: el mensaje no se confirma y se vuelve a procesar |

### 1.6 Nueva categoría de error `UNEXPECTED`

| | |
|---|---|
| **Contrato inicial** | Seis categorías de error en la DLT |
| **Implementación** | Se agrega `UNEXPECTED`, para errores no previstos (por ejemplo, un defecto del propio servicio) que persisten después de los reintentos |
| **Por qué** | Todo mensaje que llega a la DLT debe tener una categoría. Etiquetar un defecto como `PERSISTENCE` o `EXTERNAL_PERMANENT` llevaría a soporte a investigar en el lugar equivocado. Agregar una categoría es un cambio compatible del contrato |

### 1.7 Un fallo técnico no reemplaza el evento pendiente

| | |
|---|---|
| **Propuesta (ADR-002)** | Cada escritura guarda el resultado y su evento de salida |
| **Implementación** | Un resultado `TECHNICAL_FAILURE` no genera evento (S9) y **no toca** el evento pendiente que hubiera dejado una revisión anterior |
| **Por qué** | Si la revisión *v1* quedó aprobada pero sin publicar y la *v2* falla técnicamente, borrar el evento de *v1* dejaría a los consumidores sin el último resultado de negocio real. Conservarlo publica *v1*; cuando *v2* se reprocese desde la DLT, su resultado reemplaza al anterior |

### 1.8 Dónde viven `ProcessedOrder` y `OrderStatus`

| | |
|---|---|
| **Propuesta (sección 4)** | En el dominio (`domain.model`) |
| **Implementación** | En la capa de aplicación |
| **Por qué** | El fallo técnico no es una regla de negocio: lo decide la aplicación cuando falla una consulta. El dominio solo conoce aprobado y rechazado (`OrderDecision`) |

### 1.9 Dos revisiones que crean el mismo pedido a la vez

| | |
|---|---|
| **Propuesta (ADR-002)** | Si la escritura condicional choca con la clave del documento ("clave duplicada"), ya hay guardada una revisión igual o más nueva, y el mensaje no tiene efecto |
| **Evidencia** | La prueba de concurrencia contra MongoDB real (`ConcurrentProcessingTest`) mostró un caso que no se cumple. Cuando el pedido todavía no existe y llegan dos revisiones juntas, puede crearlo primero la **más vieja**. La más nueva choca con ella y terminaba en la DLT como `UNEXPECTED`. Fallaba de forma reproducible; las pruebas en memoria no podían mostrarlo |
| **Implementación** | Si la escritura no se aplica pero lo guardado es más viejo, se intenta de nuevo, hasta 3 veces. Con el documento ya creado, la escritura condicional funciona normalmente |

### 1.10 Puertos más simples que en la propuesta

| | |
|---|---|
| **Propuesta (sección 4)** | Un puerto de entrada (`ProcessOrderCommand`), un puerto `Clock` propio, y un `saveIfNewer` que responde *guardado, duplicado, obsoleto o conflicto* |
| **Implementación** | El receptor de Kafka llama directo a `ProcessOrderUseCase` con un `OrderSubmission`. Se usa el `java.time.Clock` estándar. `saveIfNewer` solo responde *aplicado* o *no aplicado, con lo que hay guardado*, y la clasificación la hace `RevisionCheck` en la aplicación |
| **Por qué** | Hay un solo adaptador de entrada: una interfaz para él no resolvería ningún problema actual (sección 12 del enunciado: evitar abstracciones sin un problema concreto). `java.time.Clock` ya es una abstracción que se reemplaza en las pruebas. Clasificar en la aplicación deja la regla de revisiones en **un solo lugar**: la usan la verificación previa y la que sigue a una escritura no aplicada, y el repositorio queda reducido a la escritura atómica |

---

## 2. Nueva evidencia o restricciones encontradas

Al escribir los contratos aparecieron puntos que la propuesta no fijaba. Se resolvieron así (detalle
en [contracts.md, sección 2](contracts.md#2-qué-viene-del-enunciado-y-qué-decidimos)):

| # | Punto abierto | Cómo se resolvió |
|---|---|---|
| D1 | ¿El número de revisión del pedido es obligatorio? El enunciado no lo incluye entre los campos obligatorios | Sí, es obligatorio. Sin él no se puede proteger el pedido contra datos viejos |
| D2 | ¿Cómo se informa un rechazo? El ejemplo del enunciado solo muestra `"reason": null` | Con todos los motivos, cada uno con un código |
| D3 | ¿Un rechazo lleva importes? | No: puede faltar información para calcularlos |
| D4 | ¿El resultado incluye más que el mínimo del enunciado? | Solo el identificador del cliente. El detalle de cada línea se guarda, pero no se publica |
| D5 | ¿Qué formato tienen los identificadores? | Letras, números, guion y guion bajo; máximo 64 caracteres (**supuesto** basado en los ejemplos del enunciado) |
| D6 | ¿Qué pasa con un producto que no se vende en el mercado del pedido? | Se responde como no encontrado |
| D7 | ¿Cómo se calcula exactamente el identificador estable del evento de salida? | UUID versión 5 del `sourceEventId`. El espacio de nombres es el UUID versión 5 del `$id` del esquema. Está escrito en el contrato, así que cualquier equipo puede recalcularlo. Los ejemplos del contrato usan ahora los valores reales |
| D8 | ¿Un 404 de las APIs es siempre "no encontrado"? | Solo si trae el código `CLIENT_NOT_FOUND` o `PRODUCT_NOT_FOUND`. Cualquier otro 404 (por ejemplo, una ruta mal configurada) es un fallo técnico definitivo: tratarlo como rechazo de negocio escondería un error de configuración |
| D9 | ¿Un número que llega como texto (`"quantity": "24"`) es válido? | No. El contrato define tipos, y convertirlos en silencio escondería errores de quien publica. Se rechaza como `VALIDATION` |

---

## 3. Deuda técnica consciente

| Deuda | Riesgo que deja | Cómo se mitiga hoy |
|---|---|---|
| No hay comparación automática del contrato nuevo contra el anterior | Un cambio incompatible podría pasar sin detectarse | Las pruebas de cada servicio y la aprobación obligatoria del consumidor en cada cambio de contrato |
| No hay autenticación entre servicios | Cualquiera dentro de la red podría consultar las APIs | **Supuesto:** red interna protegida. Fuera del alcance del enunciado |
| Los errores de tipo en el JSON de entrada se informan de a uno | Si un mensaje trae varios campos con el tipo equivocado, la DLT solo menciona el primero | Los errores de contenido (campos faltantes, valores fuera de rango) sí se informan todos |
| order-processor crea los tópicos al arrancar | En producción, la cantidad de particiones y réplicas la debería definir la infraestructura, no el servicio | Útil para la ejecución local. Si el tópico ya existe, no lo modifica |
| No hay *circuit breaker* | Si una API cae por mucho tiempo, cada pedido agota sus reintentos antes de quedar en fallo técnico | Tiempos límite cortos y reintentos acotados (unos 10 s por pedido en el peor caso). Previsto como mejora (propuesta, sección 11) |

---

## 4. Funcionalidades no terminadas

| Funcionalidad | Estado | Qué hay en su lugar |
|---|---|---|
| Métricas reales (Actuator y Micrometer) | No implementadas; opcionales según la sección 18 | Una propuesta concreta, con alertas, en [observability.md, sección 2](observability.md#2-métricas-propuesta). Los logs registran cada transición con su duración |
| CI y `CODEOWNERS` | No configurados | Las mismas comprobaciones se ejecutan en local con `verify-all`. El plan está en [technical-leadership.md, sección 5](technical-leadership.md#5-controles-mínimos-de-ci) |
| Herramienta para reprocesar la DLT | No existe | Se republica a mano el mensaje original en `orders.created.v1`. Al tener el mismo `eventId`, un pedido en `TECHNICAL_FAILURE` se procesa de nuevo; uno ya resuelto se ignora como duplicado |
| Pruebas automáticas con Kafka real | No existen | Las cubre la prueba de humo (`smoke-test`): DLT, encabezados, outbox y caída de MongoDB. Las pruebas automáticas con contenedores cubren MongoDB |
| Otras opcionales de la sección 18 (caché de productos, *schema registry*, prueba de carga, *backpressure*) | No implementadas | — |
| Extensión Flutter y `GET /orders/{orderId}` | Fuera de alcance por decisión | — |

## 5. Riesgos residuales

| Riesgo | Cuándo ocurre | Por qué se acepta |
|---|---|---|
| **Un mismo evento puede publicarse más de una vez** | El reenvío del outbox o un duplicado publican un evento que otra instancia ya estaba publicando | Siempre lleva el **mismo** `eventId`, y el contrato pide a los consumidores descartar repetidos. Es el costo de no perder eventos |
| **Una revisión vieja puede publicarse después de una nueva** | Dos instancias guardan *v1* y *v2* casi a la vez y la de *v1* tarda más en publicar | MongoDB siempre queda con *v2*. El contrato ya pide a los consumidores ignorar un `eventVersion` menor al último que procesaron |
| **Una revisión intermedia puede no publicarse nunca** | *v1* queda pendiente y *v2* la reemplaza antes de publicarse | Es la consecuencia aceptada en ADR-002: los consumidores reciben siempre el último resultado de negocio |
| **Una caída larga de una API llena la DLT** | products-api o clients-api caídas por mucho tiempo | Cada pedido termina en `EXTERNAL_TRANSIENT` y se reprocesa a mano. Un *circuit breaker* y el reproceso automático lo reducirían |
| **La carrera al crear un pedido podría agotar los 3 intentos** | Muchas revisiones del mismo pedido nuevo a la vez (sección 1.9) | Muy improbable. Si ocurre, el pedido va a la DLT como `UNEXPECTED` y se puede reprocesar |
| **El historial guarda solo 20 revisiones** | Un pedido corregido más de 20 veces | Evita que el documento crezca sin límite; el detalle completo está en los logs |

## 6. Siguiente cambio con más tiempo

**Implementar las métricas y alertas** de [observability.md, sección 2](observability.md#2-métricas-propuesta).

Es lo primero porque la mayoría de los riesgos residuales hoy **no se ven** hasta que alguien los
reporta. Por ejemplo, un outbox con eventos pendientes o una DLT que crece solo aparecen si alguien
revisa los logs. Con las métricas, cada riesgo de la tabla anterior tiene una alerta que lo detecta.
Además, es un cambio acotado: casi todo se mide en el punto de `OrderCreatedListener` donde ya se
clasifica el resultado.

Después, en este orden:
1. CI con las comprobaciones de `verify-all`.
2. Reprocesamiento de la DLT con un comando, en lugar de a mano.
3. *Circuit breaker* hacia las APIs.
