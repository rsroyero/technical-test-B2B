# products-api

**Qué es:** el servicio que responde si un producto **se vende en un mercado** y con qué condiciones:
su estado (activo o descontinuado) y su categoría fiscal. order-processor lo consulta por cada línea
de un pedido.

- **Contrato:** [`api/openapi.yaml`](api/openapi.yaml)
- **Convenciones comunes** (errores, identificadores, versionado): [`docs/contracts.md`](../docs/contracts.md)

## Cómo ejecutarlo

Requisito: Go 1.22 o superior.

```bash
go run ./cmd/products-api                     # escucha en http://localhost:8081
curl "http://localhost:8081/products/PRD-001?market=MX"
curl "http://localhost:8081/health"
```

Con Docker:

```bash
docker build -t products-api .
docker run --rm -p 8081:8081 products-api
```

## Cómo probarlo

```bash
go test ./...      # pruebas unitarias y de handler
go vet ./...       # análisis estático
```

| Qué se prueba | Dónde |
|---|---|
| Validación de parámetros, producto encontrado o no, cancelación | `internal/product/service_test.go` |
| Datos de ejemplo: al menos 10 productos, 3 mercados, todas las categorías y estados | `internal/product/memory/repository_test.go` |
| Respuestas HTTP según el contrato: `200`, `400`, `404`, `500`, `503` y formato de error | `internal/httpapi/products_test.go` |
| Healthcheck `UP` / `DOWN` y protección ante fallas inesperadas | `internal/httpapi/health_test.go`, `middleware_test.go` |
| Simulación de fallos | `internal/faults/faults_test.go` |
| Configuración y apagado controlado | `cmd/products-api/*_test.go` |

## Configuración

Por variables de entorno. Todas tienen un valor por defecto.

| Variable | Por defecto | Para qué sirve |
|---|---|---|
| `PORT` | `8081` | Puerto HTTP |
| `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo para terminar las peticiones en curso al apagarse |
| `SHUTDOWN_DRAIN_DELAY` | `0s` | Tiempo que `/health` responde `DOWN` antes de dejar de aceptar conexiones. En un orquestador (por ejemplo, Kubernetes) se configura para que el balanceador deje de enviar tráfico antes del cierre |
| `FAULT_INJECTION_ENABLED` | `false` | Activa la simulación de fallos (ver abajo). **Nunca en producción** |
| `FAULT_SLOW_DELAY` | `5s` | Cuánto tarda en responder `PRD-SLOW` |
| `LOG_LEVEL` | `info` | `debug`, `info`, `warn` o `error` |

Si alguna variable tiene un valor inválido, el servicio no arranca e informa **todos** los errores
juntos.

## Cómo está organizado

La regla central es que **las reglas del catálogo no dependen de ninguna tecnología**. HTTP y el
almacenamiento dependen del catálogo, nunca al revés. Es el principio de Clean Architecture aplicado
con la organización habitual de Go: por responsabilidad, no por capa técnica.

```
cmd/products-api ──▶ httpapi ──▶ product ◀── product/memory
                                   ▲
                    (product no importa a ningún otro paquete)
```

| Paquete | Responsabilidad | Equivalente en Clean Architecture |
|---|---|---|
| `internal/product` | Qué es un producto, qué mercados existen, qué consultas son válidas, y la interfaz `Repository` que necesita | Entidades y casos de uso |
| `internal/product/memory` | Los datos de ejemplo, en memoria | Adaptador de almacenamiento |
| `internal/httpapi` | Rutas, lectura de parámetros, respuestas y errores HTTP, healthcheck, logs | Adaptador de transporte |
| `internal/faults` | Simulación de fallos, solo para pruebas y demos | Adaptador de transporte (opcional) |
| `cmd/products-api` | Configuración, armado de las piezas, inicio y apagado del servidor | Punto de arranque |

**Por qué no hay más capas:** el servicio tiene un solo endpoint y ninguna regla de negocio compleja.
Separar más (casos de uso, *presenters*, estructuras por capa) agregaría traducciones del mismo dato
sin ningún beneficio. La profundidad arquitectónica está en order-processor, donde hay reglas reales.

**Por qué no hay framework web:** desde Go 1.22, la librería estándar ya enruta por método y ruta
(`GET /products/{productId}`). Para un endpoint, un framework solo agregaría una dependencia. El
servicio no tiene dependencias externas.

### Cómo se reemplazaría la memoria por una base de datos

1. Crear un paquete nuevo, por ejemplo `internal/product/postgres`, que implemente
   `product.Repository` (un solo método: `FindInMarket`).
2. Cambiar una línea en `cmd/products-api/main.go`: `memory.NewSeeded()` por el nuevo repositorio.

No cambian el catálogo, el transporte HTTP ni el contrato, así que los consumidores no se enteran.

## Comportamiento

### Disponibilidad por mercado

Cada producto se registra **por mercado**, con su propio estado y su categoría fiscal. Un producto
que no se vende en el mercado consultado responde `404 PRODUCT_NOT_FOUND`, igual que uno inexistente
(decisión D6 de [`docs/contracts.md`](../docs/contracts.md)).

### Datos de ejemplo

| Mercado | Producto | Nombre | Estado | Categoría fiscal |
|---|---|---|---|---|
| MX | PRD-001 | Bebida 600 ml | ACTIVE | STANDARD |
| MX | PRD-002 | Agua 1 L | ACTIVE | EXEMPT |
| MX | PRD-003 | Leche 1 L | ACTIVE | REDUCED |
| MX | PRD-008 | Jugo 1 L | ACTIVE | STANDARD |
| MX | PRD-009 | Refresco 2 L | DISCONTINUED | STANDARD |
| CO | PRD-001 | Bebida 600 ml | ACTIVE | STANDARD |
| CO | PRD-101 | Café 500 g | ACTIVE | REDUCED |
| CO | PRD-102 | Arroz 1 kg | ACTIVE | EXEMPT |
| CO | PRD-104 | Galletas 200 g | DISCONTINUED | STANDARD |
| PE | PRD-201 | Quinua 500 g | ACTIVE | REDUCED |
| PE | PRD-202 | Aceite 1 L | ACTIVE | STANDARD |
| PE | PRD-203 | Pan de molde 500 g | ACTIVE | EXEMPT |

PRD-001 y PRD-008 son los productos del ejemplo del enunciado. PRD-001 no se vende en Perú.

### Tiempos límite y cancelación

- **Servidor:** límites para leer la petición (5 s), escribir la respuesta (10 s) y mantener una
  conexión inactiva (60 s). Así, un cliente lento no puede bloquear el servicio.
- **Cada consulta:** si el cliente cancela o se le agota el tiempo, la consulta se detiene (se
  propaga con `context.Context`).

### Apagado controlado

Al recibir la señal de apagado (SIGTERM o Ctrl+C):

1. `/health` pasa a responder `503 DOWN`.
2. Después de `SHUTDOWN_DRAIN_DELAY`, el servidor deja de aceptar conexiones nuevas.
3. Las peticiones en curso tienen hasta `SHUTDOWN_TIMEOUT` para terminar.

### Simulación de fallos

Con `FAULT_INJECTION_ENABLED=true`, estos identificadores provocan fallos. Sirven para demostrar los
reintentos, el fallo técnico y la DLT de order-processor con un pedido real:

| Identificador | Respuesta |
|---|---|
| `PRD-FAIL-500` | `500 INTERNAL_ERROR` |
| `PRD-FAIL-503` | `503 SERVICE_UNAVAILABLE` con `Retry-After: 1` |
| `PRD-FAIL-429` | `429 RATE_LIMITED` con `Retry-After: 1` |
| `PRD-SLOW` | Tarda `FAULT_SLOW_DELAY` en responder (más que el tiempo límite de order-processor) |

La simulación vive en su propio paquete y se activa al arrancar. El catálogo no sabe que existe.

**Limitación conocida:** el servicio no tiene un límite real de peticiones. El `429` solo aparece
con la simulación. El enunciado indica que la API *puede* responder `429`, no que deba limitar.

### Logs

Una línea JSON por petición, con método, ruta, parámetros, status y duración. Las fallas inesperadas
se registran con su detalle técnico, que **nunca** se envía al cliente.
