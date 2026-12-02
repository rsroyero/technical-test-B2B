# Contratos de eventos de order-processor

Esta carpeta contiene los contratos de los mensajes que order-processor **recibe** y **publica**.
Quién es dueño de cada uno, qué se decidió y por qué está en [docs/contracts.md](../../docs/contracts.md).

## Contenido

| Archivo | Qué es |
|---|---|
| `orders.created.v1.schema.json` | Formato del pedido que llega (copia del consumidor) |
| `orders.processed.v1.schema.json` | Formato del resultado que se publica |
| `orders.processing.dlt.md` | Formato de los mensajes que no se pudieron procesar |
| `examples/<contrato>/valid/` | Ejemplos que el contrato **acepta** |
| `examples/<contrato>/invalid/` | Ejemplos que el contrato **rechaza**, uno por regla incumplida |

Los esquemas usan el estándar JSON Schema. Las pruebas de order-processor usan estos ejemplos para
comprobar que el servicio se comporta como dice el contrato.

## Lo que debe saber quien consuma `orders.processed.v1`

1. **Un mismo resultado puede llegar más de una vez.** Kafka garantiza que el mensaje llega, pero no
   que llegue una sola vez. Cada resultado trae un identificador (`eventId`) que se repite en todos
   los reenvíos: si ya se procesó ese identificador, se ignora.
2. **Un pedido puede corregirse.** Si llega un resultado con una revisión (`eventVersion`) menor que
   la última aplicada para ese pedido, es antiguo y se ignora.
3. **Los importes son exactos.** Deben leerse como decimales exactos (por ejemplo, `BigDecimal` en
   Java), nunca como números de punto flotante, para no perder centavos.
4. **Los motivos de rechazo pueden crecer.** Si llega un código de motivo desconocido, se trata como
   un rechazo genérico. Lo que define el resultado es el campo `status`.
