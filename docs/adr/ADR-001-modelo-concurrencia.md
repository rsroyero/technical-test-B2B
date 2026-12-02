# ADR-001 — Modelo de concurrencia y procesamiento del worker

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Alcance:** order-processor

**Decisión en una línea:** código simple y secuencial, con las consultas de cada pedido en paralelo
mediante *virtual threads* de Java 21. Se descarta la programación reactiva.

## Contexto

Por cada pedido, order-processor:
1. consulta un cliente en clients-api;
2. consulta cada producto en products-api (una consulta por línea del pedido);
3. aplica las reglas de negocio;
4. guarda el resultado en MongoDB;
5. publica el resultado en Kafka.

Casi todo el tiempo se va **esperando respuestas** de otros sistemas; el cálculo en sí es mínimo.
Por eso, lo que más importa es cómo se manejan esas esperas.

Restricciones:
- **Orden:** las revisiones de un mismo pedido deben procesarse en el orden en que llegan.
- **Claridad:** el equipo debe poder leer, depurar y explicar el código con facilidad. En esta
  prueba se valora la coherencia por encima de la sofisticación.
- **Tiempo acotado:** cada pedido debe terminar mucho antes del tiempo máximo que Kafka tolera
  (`max.poll.interval.ms`, 5 minutos por defecto). Si se supera, Kafka asume que el proceso murió y
  reasigna su trabajo.

## Alternativas consideradas

| Alternativa | A favor | En contra |
|---|---|---|
| **A. Código tradicional con un grupo fijo de hilos** | Simple y conocido | Para consultar N productos en paralelo hay que dimensionar el grupo de hilos a mano. Los hilos tradicionales consumen muchos recursos si N crece |
| **B. Programación reactiva (WebFlux + Reactor Kafka)** | Máximo aprovechamiento de las esperas; control de presión nativo | Difícil de aprender y depurar. Los errores son difíciles de rastrear y el contexto de los logs se pierde con facilidad. Además, el rendimiento igual lo limita el orden por partición |
| **C. Código tradicional + virtual threads (Java 21)** | Código secuencial y legible; consultas en paralelo casi sin costo; logs y depuración normales | Hay que evitar ciertos bloqueos (`synchronized` alrededor de llamadas de red), y las librerías deben ser compatibles |
| **D. Procesar varios mensajes de una misma partición en paralelo** | Más rendimiento por partición | Rompe el orden de las revisiones de un pedido y complica confirmar qué mensajes se procesaron |

## Decisión

**C. Código tradicional + virtual threads**, organizado en tres niveles:

| Nivel | Cómo se procesa | Por qué |
|---|---|---|
| **Entre particiones** | En paralelo: un hilo de consumo por partición asignada (`concurrency` del contenedor de Spring Kafka). Para crecer, se agregan instancias o particiones | Kafka ya reparte el trabajo; no hace falta inventar otro mecanismo |
| **Dentro de una partición** | **De a un mensaje**, en orden | Respeta el orden de las revisiones de cada pedido y hace simple la confirmación de mensajes |
| **Dentro de un pedido** | Las consultas al cliente y a los productos se hacen **en paralelo**, cada una en un virtual thread. Cada consulta tiene su tiempo límite, y el pedido completo tiene un tiempo máximo. Si una consulta falla de forma definitiva, se cancelan las demás | El pedido tarda lo que tarda la consulta más lenta, no la suma de todas |

Detalles técnicos:
- El cliente HTTP es `RestClient` (bloqueante) sobre `JdkClientHttpRequestFactory`, que funciona bien
  con virtual threads.
- La lógica de dominio no conoce hilos: recibe los datos ya consultados y solo aplica reglas.

## Consecuencias

**Positivas**
- El tiempo de un pedido equivale a la consulta más lenta, no a la suma de todas.
- El código se lee de arriba hacia abajo, se explica con facilidad en la defensa y se depura en
  producción sin herramientas especiales. El contexto de los logs (`orderId`, `eventId`) se pasa de
  forma explícita a las consultas en paralelo.
- La protección contra duplicados no depende del modelo de hilos, sino de la base de datos
  (ADR-002). Si por una reasignación dos instancias procesan el mismo mensaje, el resultado sigue
  siendo correcto.

**Negativas, y cómo se controlan**
- Un pedido lento detiene a los que vienen detrás en su partición. El efecto está acotado por los
  tiempos límite: unos 10 segundos en el peor caso.
- Un bloque `synchronized` alrededor de una llamada de red le quita a los virtual threads su ventaja.
  Se evita por regla de código, y se puede detectar con `-Djdk.tracePinnedThreads`.
- Un pedido con muchas líneas genera muchas consultas simultáneas a products-api; por ejemplo, 50
  líneas son 50 consultas. Se controla con un límite configurable de consultas en paralelo por
  pedido.

## Cuándo revisar esta decisión

- Si los pedidos llegan a tener cientos de líneas: conviene que products-api ofrezca una consulta de
  varios productos a la vez, en lugar de una consulta por producto.
- Si los mensajes se acumulan aun con el máximo de instancias y particiones: evaluar el
  procesamiento en paralelo por pedido dentro de una partición (alternativa D), con una librería
  especializada.
- Si la organización adopta programación reactiva de punta a punta como estándar.
