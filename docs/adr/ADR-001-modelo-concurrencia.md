# ADR-001 — Modelo de concurrencia y procesamiento del worker

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Alcance:** order-processor

## Contexto

order-processor consume `orders.created.v1`. Por cada pedido hace 1 llamada a clients-api y *N*
llamadas a products-api (una por línea), aplica reglas puras de CPU, escribe un documento en MongoDB
y publica en Kafka. El trabajo está dominado por **I/O**, no por CPU.

Restricciones:
- Las revisiones de un mismo pedido deben procesarse en orden (key = `orderId`).
- El equipo debe poder razonar y depurar el código con facilidad (prueba de Tech Lead: coherencia y
  mantenibilidad sobre sofisticación).
- El tiempo total por mensaje debe quedar acotado y muy por debajo de `max.poll.interval.ms`.

## Alternativas consideradas

| Alternativa | A favor | En contra |
|---|---|---|
| **A. Imperativo clásico con pool de hilos de plataforma** | Simple, conocido | El *fan-out* de N productos necesita un pool dimensionado a mano; hilos caros si N crece |
| **B. Reactivo (WebFlux + Reactor Kafka)** | Máxima eficiencia de I/O, backpressure nativo | Curva de aprendizaje, *stack traces* difíciles, contexto (MDC) frágil, Reactor Kafka con soporte limitado. El throughput igual lo limita el orden por partición |
| **C. Imperativo + virtual threads (Java 21)** | Código bloqueante legible, *fan-out* barato, MDC y depuración normales | Requiere evitar *pinning* (bloques `synchronized` largos con I/O); librerías deben ser compatibles |
| **D. Procesamiento paralelo de records dentro de una partición** | Más throughput por partición | Rompe el orden por `orderId` y complica el commit de offsets |

## Decisión

**C. Imperativo + virtual threads**, con este modelo:

1. **Entre particiones:** paralelismo vía `ConcurrentKafkaListenerContainerFactory.concurrency`
   (≤ número de particiones). Escalar horizontalmente = más instancias / particiones.
2. **Dentro de una partición:** procesamiento **secuencial**, un record a la vez. Preserva el orden
   por `orderId` y simplifica el commit (`AckMode.RECORD`).
3. **Dentro de un record:** las consultas a clients-api y products-api se ejecutan **en paralelo**
   sobre un `Executors.newVirtualThreadPerTaskExecutor()`. Hay un *deadline* por llamada (timeout
   HTTP) y uno global por pedido. Si una falla definitivamente, se cancelan las demás.
4. **Cliente HTTP:** `RestClient` (bloqueante) sobre `JdkClientHttpRequestFactory`, que es amigable con
   virtual threads.
5. La lógica de dominio no conoce hilos: recibe datos ya enriquecidos y es pura.

## Consecuencias

- ✅ Latencia de un pedido ≈ la llamada más lenta (no la suma).
- ✅ Código lineal, fácil de leer en la defensa y de depurar en producción. El MDC se propaga
  explícitamente al *fan-out*.
- ✅ La idempotencia no depende del modelo de hilos: la garantiza MongoDB (ADR-002). Si una
  re-asignación de particiones provoca que dos instancias procesen el mismo record, el resultado
  sigue siendo correcto.
- ⚠️ Un pedido lento bloquea su partición (efecto *head-of-line*). Está acotado por los timeouts y el
  presupuesto por mensaje (~10 s peor caso).
- ⚠️ Hay que vigilar *pinning*: no usar `synchronized` alrededor de I/O. Se puede detectar con
  `-Djdk.tracePinnedThreads`.
- ⚠️ El *fan-out* multiplica la presión sobre products-api: un pedido de 50 líneas genera 50 llamadas
  simultáneas. Mitigación: límite de paralelismo por pedido (semáforo configurable).

## Cuándo revisar esta decisión

- Si los pedidos crecen a cientos de líneas → endpoint *batch* en products-api
  (`POST /products:batchGet`) en lugar de *fan-out*.
- Si el lag del consumidor crece con particiones ya al máximo de instancias → evaluar
  procesamiento paralelo por *key* dentro de la partición (alternativa D con librería tipo
  *parallel-consumer*).
- Si se adopta una plataforma reactiva de extremo a extremo en la organización.
