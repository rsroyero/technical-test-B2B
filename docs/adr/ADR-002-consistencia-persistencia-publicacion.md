# ADR-002 — Consistencia entre persistencia (MongoDB) y publicación (Kafka)

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Alcance:** order-processor

## Contexto

Por cada pedido procesado hay que (1) persistir el resultado en MongoDB y (2) publicar
`orders.processed.v1`. No existe una transacción que abarque ambos sistemas. Hay que evitar:

- pedido persistido sin evento de salida;
- evento publicado sin pedido persistido;
- más de un efecto de negocio para el mismo pedido.

Además, Kafka entrega *at-least-once* y el worker puede morir en cualquier punto.

## Alternativas consideradas

| Alternativa | A favor | En contra |
|---|---|---|
| **A. Persistir y luego publicar ("best effort")** | Trivial | Si el proceso muere entre ambos pasos, el pedido queda persistido sin evento de forma permanente |
| **B. Publicar y luego persistir** | — | Evento sin pedido persistido. Peor que A |
| **C. Transacción Kafka + "chained" transaction manager** | API conocida | No es atómica real. MongoDB y Kafka siguen confirmando por separado (*best-effort 1PC*) |
| **D. Outbox en colección separada + transacción multi-documento de MongoDB** | Patrón clásico; conserva cada revisión | Requiere *replica set*, transacciones y dos colecciones. Más piezas operativas |
| **E. Outbox embebido en el documento del pedido + relay** | Atomicidad con **una sola escritura de un documento** (garantía nativa de MongoDB). Sin transacciones | Solo guarda el *último* evento pendiente por pedido |
| **F. CDC (Debezium / change streams) sobre la colección** | Desacopla publicación | Infraestructura adicional desproporcionada para el alcance |

## Decisión

**E. Outbox embebido + relay**, con publicación síncrona optimista:

1. La escritura condicional atómica (ver propuesta §6.2) guarda **en el mismo documento** el
   resultado y un subdocumento `outbox`:
   `{ eventId, payload, status: PENDING, attempts, createdAt }`.
2. Inmediatamente después se publica en `orders.processed.v1` (key = `orderId`), esperando el *ack*
   del broker (`acks=all`, productor idempotente).
3. Si el *ack* llega, se marca `outbox.status = PUBLISHED` con un filtro condicional
   `{_id, "outbox.eventId": X}`, para no marcar un evento ya reemplazado.
4. Si la publicación falla, el documento queda `PENDING`. Se hace *commit* del offset igualmente:
   el resultado ya es durable.
5. Un **relay** (`@Scheduled`, cada *N* s) publica los `PENDING` con antigüedad > umbral, usando un
   índice parcial sobre `outbox.status`.
6. El `eventId` de salida es **determinístico** (UUID basado en nombre a partir de `sourceEventId`).
   Toda re-publicación del mismo resultado lleva el mismo `eventId`.

**Semántica para consumidores:** *at-least-once* con `eventId` estable. Deben deduplicar por `eventId`.

## Consecuencias

- ✅ Nunca hay evento sin pedido persistido: solo se publica lo que ya está confirmado en MongoDB.
- ✅ Nunca queda un pedido sin evento de forma permanente: el `PENDING` es durable y el relay lo
  drena. La ventana de inconsistencia está acotada por el intervalo del relay.
- ✅ No requiere transacciones de MongoDB ni componentes adicionales.
- ⚠️ Puede haber **duplicados** de salida (publicado, pero el proceso muere antes de marcar). Se
  mitiga con el `eventId` estable.
- ⚠️ Si llega la revisión *v2* antes de que el relay publique *v1*, el evento de *v1* se reemplaza y no
  se emite. Los consumidores reciben el **estado vigente** del pedido, no cada revisión intermedia.
- ⚠️ Con varias instancias, dos relays podrían publicar el mismo `PENDING`. Es inocuo por el `eventId`
  estable. Si molestara, se agrega un *lease* (`outbox.lockedUntil`) tomado con `findAndModify`.

## Cuándo revisar esta decisión

- Si el negocio exige que los consumidores vean **cada revisión** → alternativa D (colección outbox +
  transacción).
- Si el volumen de `PENDING` crece o el relay compite con la carga principal → alternativa F
  (change streams / CDC).
- Si la organización adopta un estándar de outbox compartido entre servicios.
