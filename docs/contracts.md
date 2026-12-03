# Contratos entre servicios

**Para qué sirve este documento:** explica qué acuerdos de comunicación existen entre los servicios
de la plataforma, quién es responsable de cada uno y cómo se cambian sin afectar a los demás.
Responde a lo que pide el enunciado en la sección 6, *"Ownership del contrato"*.

**Cómo leerlo:** cada sección distingue lo que **pide el enunciado** de lo que **decidimos nosotros**.
Cuando algo no lo dice el enunciado y lo asumimos, se marca como **Supuesto**.

---

## 1. Qué contratos existen

Un contrato es el acuerdo sobre **qué información intercambian dos servicios y en qué formato**.
Mientras ambas partes lo respeten, cada equipo puede cambiar su código sin coordinarse con el otro.

| Contrato | Qué comunica | Dueño (quien lo define) | Quién lo usa | Archivo |
|---|---|---|---|---|
| Consulta de productos | Si un producto se vende en un mercado, si está activo y su categoría fiscal | products-api | order-processor | `products-api/api/openapi.yaml` |
| Consulta de clientes | Si un cliente existe y su estado, segmento, régimen fiscal y mercado | clients-api | order-processor | `clients-api/api/openapi.yaml` |
| Pedido creado (`orders.created.v1`) | Un distribuidor envió o corrigió un pedido | El sistema que recibe los pedidos de los distribuidores. **Supuesto:** el enunciado no dice quién lo publica | order-processor | `order-processor/contracts/orders.created.v1.schema.json` |
| Pedido procesado (`orders.processed.v1`) | El resultado: aprobado con sus importes, o rechazado con sus motivos | order-processor | Sistemas posteriores. **Supuesto:** el enunciado no los nombra | `order-processor/contracts/orders.processed.v1.schema.json` |
| Pedidos con fallo (`orders.processing.dlt`) | Mensajes que no se pudieron procesar, con el motivo, para que soporte los revise | order-processor | Soporte / operación | `order-processor/contracts/orders.processing.dlt.md` |

**Regla de ubicación:** cada contrato vive en la carpeta de su servicio dueño. El contrato de
*Pedido creado* lo guarda order-processor como copia, porque su dueño está fuera de este repositorio.

---

## 2. Qué viene del enunciado y qué decidimos

### Lo que fija el enunciado (no se modifica)

- Los campos y valores posibles de cada contrato (páginas 4, 5, 8 y 9).
- Las validaciones mínimas del pedido: campos obligatorios, al menos una línea, productos sin
  repetir, cantidades mayores que cero, precios no negativos, mercados MX/CO/PE y su moneda.
- Los errores que pueden devolver las APIs: `404`, `429`, `500`, `502`, `503` y timeout.

### Lo que decidimos nosotros

| # | Decisión | Por qué |
|---|---|---|
| D1 | Todo pedido debe indicar su **número de revisión** (`eventVersion`) | El enunciado no lo exige, pero sin él no podemos saber si un pedido es una corrección más nueva o una copia vieja, y podríamos reemplazar datos correctos por datos viejos. Un pedido sin revisión se trata como inválido. |
| D2 | Un pedido rechazado informa **todos** los motivos, cada uno con un código | El distribuidor corrige todo en un solo intento, y los sistemas posteriores actúan según el código sin interpretar texto. |
| D3 | Un pedido rechazado **no trae importes** | Puede faltar información para calcularlos; por ejemplo, un producto que no existe no tiene categoría fiscal. |
| D4 | El resultado publica el mínimo del enunciado **más el identificador del cliente** (`clientId`). El detalle de cada línea se guarda en la base de datos, pero no se publica | Todo dato publicado hay que mantenerlo: agregar un dato después es un cambio compatible, pero quitarlo no lo es. Por eso se publica lo mínimo, y se agrega más cuando un consumidor real lo pida. El cliente sí se incluye porque casi cualquier sistema posterior necesita saber de quién es el pedido. |
| D5 | Los identificadores (pedido, cliente, producto) solo usan letras, números, guion y guion bajo, con un máximo de 64 caracteres. **Supuesto:** el enunciado no define el formato; la regla sale de sus ejemplos (`ORD-MX-000147`, `CLI-99821`, `PRD-001`) | Viajan dentro de direcciones web (URL). Una sola regla para todos evita errores y usos malintencionados. Empezar con una regla estricta es la opción segura: relajarla después es compatible, endurecerla no. |
| D6 | Un producto que no se vende en el mercado del pedido se responde como **no encontrado** | Para el pedido el efecto es el mismo: no se puede vender ahí (supuesto S4 de la propuesta). |

---

## 3. Errores de las APIs: cuáles se reintentan y cómo afectan al pedido

El enunciado pide definir qué errores se reintentan, cuáles son definitivos y cómo afectan el estado
del pedido (página 5).

| Situación | Respuesta | ¿Se reintenta? | Resultado para el pedido |
|---|---|---|---|
| El cliente o el producto no existe | `404` | No: reintentar no cambia nada | **Rechazado**, con el motivo |
| La consulta es inválida | `400` | No | **Fallo técnico**: indica un error de nuestro lado, no del distribuidor |
| El servicio está saturado | `429` | Sí, esperando lo que indique el servicio | Fallo técnico si se agotan los intentos |
| Error interno o servicio no disponible | `500`, `502`, `503` | Sí, con esperas crecientes | Fallo técnico si se agotan los intentos |
| El servicio no responde a tiempo | timeout | Sí | Fallo técnico si se agotan los intentos |

Un pedido en **fallo técnico** (`TECHNICAL_FAILURE`) se guarda y se envía a *Pedidos con fallo*, para
reprocesarlo cuando el servicio se recupere. La cantidad de intentos y los tiempos de espera están en
la propuesta de arquitectura (sección 5.3).

### Formato del error

Ambas APIs responden los errores con el mismo formato. Usamos el estándar público **RFC 9457
(*Problem Details*)** en lugar de inventar uno propio:

```json
{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "code": "PRODUCT_NOT_FOUND",
  "detail": "Product PRD-999 is not available in market MX"
}
```

- El programa que consume la API decide solo con el **código HTTP** (`404`) y el campo **`code`**.
  Los textos (`title`, `detail`) son para personas y pueden cambiar.
- Un `502` normalmente lo genera un intermediario de red y no la API, así que puede llegar sin este
  formato. Por eso la decisión se toma con el código HTTP, no con el contenido.

---

## 4. Cómo se versionan los cambios incompatibles

| Tipo de cambio | Ejemplos | Qué se hace |
|---|---|---|
| **Compatible** | Agregar un dato opcional; agregar un motivo de rechazo nuevo | Se publica en la misma versión. Quien no conoce el dato nuevo lo ignora. |
| **Incompatible** | Quitar o renombrar un dato; volver obligatorio uno opcional; cambiar su significado; agregar un valor nuevo con efecto de negocio (por ejemplo, un nuevo estado de pedido) | Se publica una **versión nueva**: en eventos, un tópico nuevo (`orders.created.v2`); en APIs, una ruta nueva (`/v2/...`). Las dos versiones conviven hasta que todos los consumidores migran. |

Regla que no tiene excepciones: **nunca se cambia el significado de un dato existente.**

---

## 5. Cómo se coordina un cambio entre equipos

1. El **dueño** propone el cambio del contrato **antes** de tocar el código.
2. El **consumidor** revisa y aprueba la propuesta. Sin su aprobación no se integra.
3. Con el contrato aprobado, ambos equipos implementan en paralelo.
4. Si el cambio es incompatible, se sigue la sección 4: versiones en paralelo y retiro coordinado de
   la anterior.

---

## 6. Cómo se validan los contratos en CI

Cada servicio comprueba **su parte** del contrato con sus propias pruebas. La propuesta es ejecutarlas en
cada cambio (*pull request*):

| Servicio | Qué comprueba |
|---|---|
| products-api | Que responde exactamente lo que dice su contrato: datos, códigos de error y formato |
| clients-api | Lo mismo para la consulta de clientes |
| order-processor | Que acepta los pedidos válidos y rechaza los inválidos de los ejemplos; que el resultado que publica cumple su contrato; y que sabe manejar cada respuesta de las APIs |

Además, cualquier cambio a un archivo de contrato requeriría la aprobación del equipo consumidor, que
se configura en GitHub con `CODEOWNERS`.

**Estado actual:** el repositorio todavía no tiene CI ni `CODEOWNERS`. Las mismas pruebas se ejecutan
en local con un solo comando (`verify-all`, ver el README). El plan de CI está en
[technical-leadership.md, sección 5](technical-leadership.md#5-controles-mínimos-de-ci).

**No incluido (opcional según la sección 18 del enunciado):** pruebas automáticas que comparen el contrato
nuevo con el anterior para detectar cambios incompatibles. Queda como siguiente paso.

---

## 7. Qué información no debe salir de cada servicio

| Servicio | Comparte | No comparte |
|---|---|---|
| products-api | Existencia, estado, nombre, SKU y categoría fiscal del producto | Cualquier otro dato del catálogo. No expone precios: el precio viaja en el pedido (supuesto S3 de la propuesta) |
| clients-api | Nombre, estado, segmento, régimen fiscal y mercado del cliente | Cualquier otro dato del cliente, como contactos o datos tributarios |
| order-processor (resultado) | Estado, importes, motivos de rechazo e identificador del cliente | Datos del cliente más allá de su identificador |

Ningún error devuelve detalles internos del sistema (trazas de error, nombres de servidores).

---

## Limitaciones conocidas

- **Sin autenticación entre servicios.** El enunciado no la pide. **Supuesto:** los servicios se
  comunican dentro de una red interna protegida. En producción se agregaría.
