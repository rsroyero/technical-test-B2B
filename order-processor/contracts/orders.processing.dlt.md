# Contrato — Pedidos con fallo (`orders.processing.dlt`)

**Qué es:** el tópico donde order-processor deja los mensajes que **no pudo procesar**, junto con el
motivo, para que soporte los revise y, si corresponde, los vuelva a procesar.
*DLT* significa *Dead Letter Topic*: el equivalente a una bandeja de "correo no entregado".

| | |
|---|---|
| **Dueño** | order-processor |
| **Quién lo usa** | Soporte / operación |
| **Cuándo se envía un mensaje aquí** | En los casos de la tabla *"Categorías de error"* |

## Qué pide el enunciado

La DLT debe conservar el mensaje original e incluir al menos: `orderId` y `eventId` (si pudieron
obtenerse), la categoría del error, la causa resumida, la cantidad de intentos, la fecha y hora, y el
componente que reportó el fallo. No debe registrar secretos ni datos sensibles innecesarios
(página 10).

## Cómo lo resolvemos

### El mensaje original se guarda sin ningún cambio

El contenido se copia **exactamente** como llegó, con la misma clave (`orderId`). Hay dos razones:

1. Si el mensaje llegó dañado (por ejemplo, un JSON mal formado), cualquier transformación perdería
   la evidencia de qué se recibió realmente.
2. Para reprocesarlo, basta con volver a publicar ese mismo mensaje en `orders.created.v1`. No hay
   riesgo de duplicar el pedido, porque order-processor ignora lo que ya procesó.

### La información del fallo viaja en los encabezados del mensaje

Kafka permite adjuntar encabezados (*headers*) a cada mensaje, separados del contenido. Ahí va el
diagnóstico:

| Encabezado | Contenido | ¿Siempre presente? |
|---|---|---|
| `x-order-id` | Identificador del pedido | Solo si se pudo leer del mensaje |
| `x-event-id` | Identificador del evento | Solo si se pudo leer del mensaje |
| `x-error-category` | Categoría del error (tabla siguiente) | Sí |
| `x-error-cause` | Causa resumida, en una frase (máx. 512 caracteres) | Sí |
| `x-attempts` | Cuántas veces se intentó procesar | Sí |
| `x-failed-at` | Fecha y hora del fallo (UTC, formato ISO-8601) | Sí |
| `x-component` | Servicio que reportó el fallo: `order-processor` | Sí |
| `kafka_dlt-original-topic`, `kafka_dlt-original-partition`, `kafka_dlt-original-offset` | Dónde estaba el mensaje original. Los agrega Spring Kafka automáticamente | Sí |

## Categorías de error

| Categoría | Qué pasó | ¿Tiene sentido reprocesarlo? |
|---|---|---|
| `DESERIALIZATION` | El mensaje no se pudo leer (no es un JSON válido) | No. Quien envió el mensaje debe corregirlo |
| `VALIDATION` | El mensaje se leyó, pero no cumple el contrato (falta un campo, cantidad en cero, moneda que no corresponde al mercado, etc.) | No. Quien envió el mensaje debe corregirlo |
| `EXTERNAL_TRANSIENT` | La consulta de clientes o productos falló por un problema temporal y se agotaron los reintentos. El pedido quedó en fallo técnico | **Sí**, cuando el servicio se recupere |
| `EXTERNAL_PERMANENT` | La consulta de clientes o productos devolvió un error que no se resuelve reintentando, o una respuesta que no cumple su contrato. El pedido quedó en fallo técnico | Sí, después de corregir la causa |
| `VERSION_CONFLICT` | Llegaron dos pedidos distintos con el mismo número de pedido y la misma revisión. Se conservó el primero | No. Es un error de quien envió el pedido y hay que investigarlo |
| `PERSISTENCE` | No se pudo guardar en la base de datos después de varios intentos | **Sí** |
| `UNEXPECTED` | Un error no previsto (por ejemplo, un defecto del propio servicio) que persistió después de varios intentos | Sí, después de corregir la causa |

## Lo que nunca se registra

Contraseñas o credenciales, respuestas completas de otros servicios, trazas técnicas de error ni
datos personales del cliente.
