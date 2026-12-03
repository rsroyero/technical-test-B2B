# ADR-002 — Consistencia entre persistencia (MongoDB) y publicación (Kafka)

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Alcance:** order-processor

**Decisión en una línea:** el evento de salida se guarda **dentro del mismo documento del pedido**,
en la misma escritura que el resultado, y se publica después. Si la publicación falla, un proceso
periódico la reintenta (patrón *outbox*).

## Contexto

Por cada pedido procesado hay que hacer dos cosas:
1. guardar el resultado en MongoDB;
2. publicarlo en `orders.processed.v1` (Kafka).

No existe una operación que actualice ambos sistemas a la vez: si el proceso se detiene entre una y
otra, el sistema queda a medias. El enunciado pide evitar tres situaciones:

- un pedido guardado sin su evento de salida;
- un evento publicado sin el pedido guardado;
- más de un efecto de negocio para el mismo pedido.

Además, Kafka puede entregar el mismo mensaje más de una vez, y el proceso puede detenerse en
cualquier momento.

## Alternativas consideradas

| Alternativa | A favor | En contra |
|---|---|---|
| **A. Guardar y después publicar, sin más** | Lo más simple | Si el proceso se detiene entre ambos pasos, el pedido queda guardado sin evento **para siempre** |
| **B. Publicar y después guardar** | — | Puede quedar un evento publicado sin pedido guardado. Es peor que A |
| **C. Transacción de Kafka encadenada con la de la base de datos** | Herramienta conocida de Spring | No es atómica de verdad: MongoDB y Kafka siguen confirmando por separado, y el problema de A persiste |
| **D. Outbox en una colección separada, con transacción de MongoDB** | Patrón clásico; conserva cada revisión | Requiere configurar MongoDB en *replica set*, usar transacciones y mantener dos colecciones. Más piezas que operar |
| **E. Outbox dentro del documento del pedido, con proceso de reenvío** | Atomicidad con **una sola escritura de un solo documento**, algo que MongoDB garantiza de forma nativa. No necesita transacciones | Solo guarda el **último** evento pendiente de cada pedido |
| **F. Captura de cambios de la base de datos (Debezium o *change streams*)** | Separa por completo la publicación del procesamiento | Infraestructura desproporcionada para el alcance |

## Decisión

**E. Outbox dentro del documento del pedido**, con este funcionamiento:

1. **Guardar juntos.** La escritura condicional (propuesta, sección 6.2) guarda en el mismo documento el
   resultado y el evento pendiente: `outbox = { eventId, payload, status: PENDING, attempts, createdAt }`.
2. **Publicar enseguida.** Después de guardar, se publica en `orders.processed.v1` con clave
   `orderId`, esperando la confirmación de Kafka (`acks=all`, productor idempotente).
3. **Marcar como publicado.** Si Kafka confirma, se marca `outbox.status = PUBLISHED`. La marca solo
   se aplica si el evento guardado sigue siendo el mismo (`{_id, "outbox.eventId": X}`); así no se
   marca uno que una revisión más nueva ya reemplazó.
4. **Si la publicación falla**, el evento queda `PENDING` y el mensaje de entrada se confirma igual,
   porque el resultado ya está guardado de forma segura.
5. **Reenvío periódico.** Un proceso programado (`@Scheduled`, cada *N* segundos) busca eventos
   `PENDING` con más de cierta antigüedad y los publica. Usa un índice que contiene solo los
   documentos pendientes, para que la búsqueda sea barata.
6. **Identificador estable.** El `eventId` de salida se calcula siempre igual a partir del evento de
   entrada (un UUID derivado de `sourceEventId`). Toda publicación repetida del mismo resultado lleva
   el mismo identificador.

**Lo que deben saber los consumidores:** un resultado puede llegar más de una vez, siempre con el
mismo `eventId`. Deben descartar los repetidos usando ese identificador.

## Consecuencias

**Positivas**
- **Nunca hay un evento sin pedido guardado:** solo se publica lo que MongoDB ya confirmó.
- **Nunca queda un pedido sin evento de forma permanente:** el evento pendiente queda guardado y el
  reenvío periódico lo publica. La demora máxima es el intervalo de ese proceso.
- No requiere transacciones de MongoDB ni componentes adicionales.

**Negativas, y cómo se controlan**
- **Puede haber publicaciones repetidas;** por ejemplo, si se publica y el proceso se detiene antes
  de marcarlo. Se controla con el identificador estable: el consumidor descarta la repetida.
- **Se puede perder una revisión intermedia.** Si la revisión *v2* llega antes de que se publique la
  *v1*, el evento de *v1* se reemplaza y nunca se publica. Los consumidores reciben el **estado
  vigente** del pedido, no cada revisión. Es aceptable porque el evento representa el estado del
  pedido.
- **Con varias instancias, dos procesos de reenvío podrían publicar el mismo evento pendiente.** No
  causa daño, gracias al identificador estable. Si molestara, se agrega una reserva temporal del
  documento (`outbox.lockedUntil`, tomada con `findAndModify`).

## Cuándo revisar esta decisión

- Si el negocio necesita que los consumidores vean **cada revisión** del pedido: pasar a la
  alternativa D (colección outbox separada con transacción).
- Si los eventos pendientes se acumulan o el reenvío compite con el procesamiento normal: pasar a la
  alternativa F (captura de cambios).
- Si la organización adopta un estándar de outbox común a todos los servicios.
