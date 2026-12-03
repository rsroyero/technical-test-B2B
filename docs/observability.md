# Observabilidad

**Para qué sirve este documento:** explica cómo se sabe qué le pasó a cada pedido. Cubre qué dejan
registrado los servicios, qué métricas se proponen y cómo se investiga en producción un pedido que
"no aparece". Responde a la sección 13 del enunciado.

**Cómo leerlo:** lo que **está implementado** se distingue de lo que es **propuesta**. Lo que
asumimos sin que lo diga el enunciado se marca como **Supuesto**.

---

## 1. Logs (implementado)

Los tres servicios escriben **un JSON por línea** en la salida estándar. order-processor usa el formato
ECS (*Elastic Common Schema*), que las plataformas de logs habituales leen sin configuración extra.

**Correlación:** mientras se procesa un pedido, cada línea de order-processor lleva los campos `orderId`
y `eventId`. Esto incluye las consultas HTTP, que corren en otros hilos. Para reconstruir la historia
de un pedido basta con filtrar por `orderId`.

**Una línea por cada transición:**

| Transición | Nivel | Mensaje |
|---|---|---|
| Se recibe el pedido | INFO | `Order received (partition 1, offset 0)` |
| Una consulta a una API falla y se reintenta | WARN | `products-api responded 503; retrying in 1000 ms (attempt 1 of 3)` |
| Se publica el evento de salida | INFO | `Event 3541270d-… of order ORD-CO-000032 published` |
| No se pudo publicar: queda pendiente para el reenvío | WARN | `Could not publish event … of order …; it stays pending for the outbox relay` |
| Resultado final, con la duración | INFO | `Order processed: REJECTED in 369 ms` |
| Evento repetido o revisión antigua | INFO | `Duplicate event ignored` / `Stale revision ignored; revision 2 is already stored` |
| El pedido va a la DLT | WARN | `Order sent to the DLT: EXTERNAL_TRANSIENT - products-api responded 503 (3 attempts)` |
| El reenvío periódico publica eventos pendientes | INFO | `Outbox relay published 1 pending event(s)` |

**Qué no se registra:** el contenido completo del pedido, ni datos del cliente más allá de su
identificador. Los errores no incluyen trazas internas en los mensajes de la DLT.

**Además de los logs**, MongoDB guarda la evidencia de cada pedido: su estado actual, las últimas 20
revisiones procesadas (`history`) y el estado de publicación de su evento (`outbox`). La DLT guarda el
mensaje original con encabezados que explican el fallo.

---

## 2. Métricas (propuesta)

**No están implementadas.** Implementarlas con Actuator y Micrometer es opcional según la sección 18, y se
priorizó el alcance obligatorio. Esta es la propuesta concreta.

Casi todas se miden en **un solo lugar**: el punto de `OrderCreatedListener` donde ya se decide qué
hacer con el resultado. Así no se reparte código de métricas por el dominio.

| Métrica | Tipo | Etiquetas | Qué responde |
|---|---|---|---|
| `orders.processed` | Contador | `status`: `APPROVED`, `REJECTED` | ¿Cuántos pedidos se resuelven y en qué proporción se rechazan? |
| `orders.duplicates` | Contador | `kind`: `duplicate`, `stale` | ¿Cuánto se repite el envío? Si sube de golpe, el emisor tiene un problema |
| `orders.dead_letter` | Contador | `category`: las 7 categorías de la DLT | ¿Qué está fallando y de quién es el problema? |
| `catalog.lookup.retries` | Contador | `service`, `cause`: `5xx`, `429`, `timeout` | ¿Qué API está degradada antes de que los pedidos fallen? |
| `orders.processing.duration` | Histograma | `status` | Latencia de punta a punta, en p50, p95 y p99 |
| `outbox.pending` | Medidor | — | Eventos guardados pero sin publicar, más viejos que `min-age`. Si crece, Kafka no está recibiendo |
| Retraso del consumidor (*lag*) | Medidor | `partition` | ¿Se procesa al ritmo en que llegan los pedidos? Kafka lo expone con Micrometer sin código propio |

**Alertas propuestas:**

| Condición | Por qué importa |
|---|---|
| Cualquier pedido en la DLT por `VALIDATION`, `DESERIALIZATION` o `VERSION_CONFLICT` | El emisor está enviando datos que no cumplen el contrato |
| `EXTERNAL_TRANSIENT` sostenido durante más de 5 minutos | Una API está caída; los pedidos se acumulan en la DLT para reprocesarlos |
| `outbox.pending` mayor que 0 durante más de 2 minutos | Hay resultados guardados que los consumidores no reciben |
| El *lag* crece durante 10 minutos | Los pedidos llegan más rápido de lo que se procesan |
| p99 de `orders.processing.duration` mayor que 10 s | Ese es el peor caso por diseño. Si se supera, algo no respeta sus tiempos límite |

**Supuesto:** los umbrales son valores iniciales razonables. Se ajustan con el tráfico real.

---

## 3. Cómo investigar un pedido que "no aparece"

**El caso:** un distribuidor afirma que envió `ORD-MX-000147`, pero no figura como aprobado ni como
rechazado.

Se recorre el camino del pedido desde el final hacia el principio. Cada paso descarta una parte del
sistema.

### Paso 1: ¿Está en MongoDB?

```bash
db.orders.findOne({ _id: "ORD-MX-000147" })
```

| Qué se encuentra | Qué significa | Qué hacer |
|---|---|---|
| `status: APPROVED/REJECTED` y `outbox.status: PUBLISHED` | Se procesó y se publicó | El problema está después: buscar el evento en `orders.processed.v1` (la clave es el `orderId`) y revisar el sistema que lo consume |
| `outbox.status: PENDING` | Se procesó, pero el evento no salió | Kafka no aceptó la publicación. Revisar `outbox.attempts`, `outbox.lastFailureAt` y los logs del reenvío. Se publicará solo cuando Kafka se recupere |
| `status: TECHNICAL_FAILURE` | No se pudo consultar una API | Está en la DLT. Reprocesarlo cuando la API se recupere |
| Un `eventVersion` distinto del que dice el distribuidor | Llegó otra revisión | Revisar `history`: quizá su revisión se ignoró por ser antigua, o la reemplazó una más nueva |
| No existe | Nunca se guardó | Seguir con el paso 2 |

### Paso 2: ¿Qué dicen los logs?

Filtrar por `orderId: ORD-MX-000147` en la plataforma de logs. **Supuesto:** en producción, los logs
JSON se centralizan en una plataforma de búsqueda.

| Qué se encuentra | Qué significa |
|---|---|
| `Order received` seguido de `Order sent to the DLT` | Se rechazó por un error técnico o de contrato. La categoría lo dice; seguir con el paso 3 |
| `Order received` sin nada después | El proceso se interrumpió en medio. Kafka vuelve a entregar el mensaje porque no se confirmó; revisar reinicios del servicio a esa hora |
| Ninguna línea | El pedido no llegó a order-processor. Seguir con el paso 4 |

### Paso 3: ¿Está en la DLT?

Buscar en `orders.processing.dlt` por el encabezado `x-order-id`. Los encabezados dicen la categoría,
la causa, los intentos y la hora. Si el JSON llegó dañado (`DESERIALIZATION`), puede no haber
`orderId` en los encabezados: entonces hay que buscar el texto en el mensaje original, que se conserva
sin cambios.

### Paso 4: ¿Llegó a Kafka?

```bash
kafka-consumer-groups.sh --bootstrap-server … --describe --group order-processor
kafka-console-consumer.sh --bootstrap-server … --topic orders.created.v1 --from-beginning --property print.key=true | grep ORD-MX-000147
```

- **Está en el tópico y hay *lag* alto:** el pedido está en cola; el servicio va atrasado.
- **No está en el tópico:** el pedido nunca se publicó. El problema está en el sistema que recibe los
  pedidos de los distribuidores, que es el dueño de `orders.created.v1`.

### Cierre

Se le informa al distribuidor el estado real y la causa. Si el caso no estaba cubierto por una
métrica o una alerta, se agrega.
