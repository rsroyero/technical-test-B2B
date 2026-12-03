---
name: contract-change
description: Guía para cambiar cualquier contrato entre servicios del repositorio, ya sean eventos (orders.created.v1, orders.processed.v1), la DLT (orders.processing.dlt) o las APIs HTTP (products-api, clients-api). Clasifica el cambio como compatible o incompatible, y actualiza el contrato, los ejemplos, las pruebas del proveedor y del consumidor, y la documentación en el orden correcto. Úsala cuando el usuario quiera agregar, quitar o renombrar un campo, un código de error, un estado, una categoría de la DLT o un valor posible, o cambiar una validación de un contrato. También cuando pregunte "¿esto rompe el contrato?", aunque solo mencione el código (por ejemplo, "agrega el campo X al evento").
---

# contract-change

Un contrato es un acuerdo entre equipos: cambiarlo sin método rompe a quien lo consume, y el error
aparece en producción, no en las pruebas del que lo cambió. Esta skill asegura dos cosas. Primero, que
el cambio se clasifique **antes** de tocar código. Segundo, que el contrato, sus ejemplos, las pruebas
de ambos lados y la documentación queden coherentes entre sí.

Las reglas de fondo están en `docs/contracts.md`: la sección 4 para la compatibilidad y la sección 5 para la coordinación.
Esta skill las aplica a este repositorio.

## 1. Identificar el contrato y su dueño

| Contrato | Archivo (en la carpeta del dueño) | Pruebas del proveedor | Pruebas del consumidor |
|---|---|---|---|
| Consulta de productos | `products-api/api/openapi.yaml` | `products-api/internal/httpapi/products_test.go` | `order-processor`: `ProductsApiClient`, `CatalogHttpClientsTest` |
| Consulta de clientes | `clients-api/api/openapi.yaml` | `clients-api/test/clients.e2e-spec.ts` | `order-processor`: `ClientsApiClient`, `CatalogHttpClientsTest` |
| `orders.created.v1` | `order-processor/contracts/orders.created.v1.schema.json` (copia; el dueño está fuera del repositorio) | — | `OrderMessageJsonTest`, `OrderValidatorTest` |
| `orders.processed.v1` | `order-processor/contracts/orders.processed.v1.schema.json` | `OrderMessageJsonTest` (compara con los ejemplos) | Sistemas externos |
| DLT | `order-processor/contracts/orders.processing.dlt.md` | `DeadLetterHeadersTest` | Soporte / operación |

## 2. Clasificar el cambio antes de escribir código

| Compatible: misma versión | Incompatible: versión nueva |
|---|---|
| Agregar un dato **opcional** | Quitar o renombrar un dato |
| Agregar un código de rechazo (el consumidor trata un código desconocido como rechazo genérico) | Volver obligatorio un dato opcional |
| Agregar una categoría a la DLT | Cambiar el significado o el tipo de un dato |
| Relajar una validación | Endurecer una validación |
| | Agregar un valor **con efecto de negocio** a una lista; por ejemplo, un segmento nuevo. order-processor trata un valor desconocido como fallo técnico `EXTERNAL_PERMANENT`, sin adivinar |

Un cambio **incompatible** se publica como versión nueva, y ambas versiones conviven hasta retirar la
anterior de forma coordinada. En eventos es un tópico nuevo (`orders.created.v2`); en APIs, una ruta
nueva (`/v2/...`). Antes de implementar algo incompatible, **explica la clasificación al usuario y
espera su confirmación**: es una decisión que involucra a otros equipos (sección 5), no un detalle de
implementación.

Si la clasificación es dudosa, trátalo como incompatible y explica por qué.

## 3. Orden de los cambios

El orden importa: el contrato es la fuente de verdad, y el código se adapta a él, no al revés.

1. **El contrato:** el esquema JSON, el OpenAPI o el `.md` de la DLT. Actualiza también las
   descripciones de los campos, que son la documentación que lee el consumidor.
2. **Los ejemplos** (en eventos, `contracts/examples/<contrato>/`):
   - un ejemplo válido que use el dato nuevo, si corresponde;
   - un ejemplo inválido **por cada regla nueva**, con un nombre que diga qué incumple; por ejemplo,
     `negative-price.json`.
3. **El proveedor:** la implementación y sus pruebas.
4. **El consumidor:** el mapeo y sus pruebas, incluido lo que pasa ante un valor desconocido.
5. **La documentación:**
   - `docs/contracts.md`, si cambia una decisión (tabla D1, D2, …) o la lista de contratos;
   - `docs/implementation-notes.md`: una fila en la sección 2 (siguiente número D) o una sección nueva dentro de la sección 1 si se
     aparta de la propuesta;
   - el README de la carpeta de contratos, si cambia lo que debe saber el consumidor.

## 4. Trampas conocidas de este repositorio

- **El `eventId` de salida depende del `$id` del esquema** de `orders.processed.v1`. El espacio de
  nombres del UUID v5 se calcula a partir de ese `$id`. Cambiarlo cambia **todos** los `eventId` y
  rompe la eliminación de duplicados de los consumidores. No lo cambies sin una versión nueva.
- **Los ejemplos de `orders.processed.v1` llevan el `eventId` real.** `OrderMessageJsonTest` exige
  que el servicio produzca exactamente `approved.json` y `rejected.json`. Para un ejemplo nuevo,
  calcula el `eventId` así:
  ```bash
  python -c "import uuid,sys; ns=uuid.uuid5(uuid.NAMESPACE_URL,'https://contracts.b2b-orders.local/events/orders.processed.v1.schema.json'); print(uuid.uuid5(ns, sys.argv[1]))" <sourceEventId>
  ```
- **Un campo nuevo en el evento de salida** requiere cambios en tres lugares:
  - `OrderProcessedEvent` (aplicación);
  - `OrderMessageJson.OrderProcessedMessage` (formato del mensaje);
  - `OrderDocuments.outbox` y `toEvent` (MongoDB). Si falta este último, el reenvío del outbox publica
    el evento sin el campo nuevo.
- **Los errores de las APIs siguen RFC 9457 con `code`.** Un código nuevo de "no encontrado" debe
  agregarse en el cliente HTTP de order-processor. Si no, ese 404 se trata como fallo técnico (D8).

## 5. Verificar e informar

1. Ejecuta la skill `verify-all` sobre **todos** los servicios: un contrato siempre involucra al
   menos dos.
2. Si cambió un evento o la DLT, considera ejecutar también la skill `smoke-test`.
3. Informa al usuario, en español:
   - la clasificación (compatible o incompatible) y por qué;
   - los archivos cambiados, agrupados por paso;
   - los supuestos, marcados como **Supuesto**.
4. No hagas commits. Sugiere el comando, con el servicio dueño como *scope*; por ejemplo:
   `feat(order-processor): add channel to orders.processed.v1`.
