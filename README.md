# Plataforma de pedidos B2B

**Qué es:** una plataforma que recibe los pedidos de los distribuidores por Kafka, los valida contra
el catálogo de productos y el registro de clientes, calcula sus importes y publica **un único
resultado** por pedido: aprobado, rechazado o fallo técnico.

```
Kafka (orders.created.v1) → order-processor → products-api (Go)
                                            → clients-api (NestJS)
                                            → MongoDB
                                            → Kafka (orders.processed.v1 / orders.processing.dlt)
```

## Contenido del repositorio

| Carpeta o documento | Qué contiene |
|---|---|
| [`order-processor/`](order-processor/README.md) | El núcleo de negocio (Java 21 y Spring Boot): reglas, idempotencia, persistencia, DLT y outbox |
| [`products-api/`](products-api/README.md) | Catálogo de productos por mercado (Go) |
| [`clients-api/`](clients-api/README.md) | Registro de clientes (NestJS) |
| [`docs/architecture-proposal.md`](docs/architecture-proposal.md) | La propuesta escrita antes de implementar: supuestos, diseño, riesgos y plan |
| [`docs/adr/`](docs/adr) | Decisiones de arquitectura: modelo de concurrencia y consistencia entre MongoDB y Kafka |
| [`docs/contracts.md`](docs/contracts.md) | Contratos entre servicios: quién es dueño de cada uno y cómo evolucionan |
| [`docs/implementation-notes.md`](docs/implementation-notes.md) | En qué se apartó la implementación de la propuesta, y la deuda técnica |
| [`docs/observability.md`](docs/observability.md) | Logs, métricas propuestas y cómo investigar un pedido que "no aparece" |
| [`docs/technical-leadership.md`](docs/technical-leadership.md) | Cómo se conduciría la implementación con un equipo de cuatro personas |
| [`samples/`](samples) | Pedidos listos para publicar en Kafka |

## Requisitos

- **Para ejecutar la plataforma:** solo Docker, con Docker Compose v2.
- **Para ejecutar las pruebas sin Docker:** Java 21, Go 1.22 o superior y Node.js 22.

No hace falta ninguna credencial ni servicio externo.

## Cómo ejecutarlo

```bash
docker compose up -d --build     # la primera vez tarda unos minutos en construir las imágenes
docker compose ps                # todos los servicios en "running"; kafka, mongo y clients-api en "healthy"
docker compose logs -f order-processor
```

Para detenerlo: `docker compose down`. Agrega `-v` para borrar también los datos de MongoDB.

Al arrancar, order-processor crea los tópicos y los índices de MongoDB. No hay que hacer ningún paso
manual. Las dos APIs arrancan con la **simulación de fallos activada**, para poder demostrar los
reintentos y la DLT (ver [products-api](products-api/README.md#simulación-de-fallos)).

| Servicio | Puerto en el equipo |
|---|---|
| Kafka | `9092` |
| MongoDB | `27017` |
| products-api | `8081` (por ejemplo, `curl "localhost:8081/products/PRD-001?market=MX"`) |
| clients-api | `8082` (por ejemplo, `curl localhost:8082/clients/CLI-99821`) |

## Cómo publicar un pedido de ejemplo

Cada archivo de [`samples/`](samples) tiene un mensaje en el formato `clave|valor`. La clave es el
`orderId`, para que todas las revisiones de un pedido vayan a la misma partición.

| Archivo | Qué demuestra | Resultado esperado |
|---|---|---|
| `01-approved.txt` | El ejemplo del enunciado | `APPROVED`, total **2100.11** |
| `02-rejected.txt` | Cliente bloqueado y producto descontinuado | `REJECTED` con los **dos** motivos |
| `03-technical-failure.txt` | products-api responde `503` | 3 intentos, luego `TECHNICAL_FAILURE` y el mensaje en la DLT |
| `04-correction.txt` | Revisión 2 del pedido de `01` | Reemplaza a la revisión 1: `APPROVED`, total 1198.34 |

Para publicar un archivo (el comando es igual en bash y en PowerShell):

```bash
docker compose exec kafka sh -c "/opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic orders.created.v1 --property parse.key=true --property key.separator='|' < /samples/01-approved.txt"
```

Para probar la idempotencia, publica el mismo archivo otra vez: no aparece un segundo resultado. Si
publicas `01` después de `04`, también se ignora, porque es una revisión anterior a la guardada.

> **Git Bash en Windows:** antepón `MSYS_NO_PATHCONV=1` a los comandos con rutas como `/opt/...`.
> Si no, Git Bash las convierte en rutas de Windows.

## Cómo verificar el resultado

**Evento de salida** (`orders.processed.v1`):

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic orders.processed.v1 --from-beginning --timeout-ms 5000
```

**Pedidos con fallo** (`orders.processing.dlt`). Los encabezados `x-*` dicen la categoría, la causa,
los intentos y el pedido:

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic orders.processing.dlt --from-beginning --timeout-ms 5000 --property print.headers=true
```

**MongoDB.** Cada pedido se guarda con su estado, la revisión, el historial de revisiones y el
estado de publicación (`outbox`):

```bash
docker compose exec mongo mongosh orders --quiet --eval "db.orders.findOne({_id: 'ORD-MX-000147'})"
docker compose exec mongo mongosh orders --quiet --eval "db.orders.find({}, {status: 1, eventVersion: 1, 'outbox.status': 1}).toArray()"
```

**Logs.** Son JSON, con `orderId` y `eventId` en cada línea. Por ejemplo, para seguir un pedido:

```bash
docker compose logs order-processor | grep ORD-MX-000147
```

## Cómo ejecutar las pruebas

Cada servicio tiene sus pruebas y se ejecutan por separado:

```bash
cd products-api    && go test ./...
cd clients-api     && npm ci && npm test && npm run test:e2e
cd order-processor && ./mvnw verify          # en Windows: mvnw.cmd verify
```

Para verificar los tres servicios de una vez, con formato, lint y un resumen en tabla:

```bash
python .claude/skills/verify-all/scripts/verify_all.py
```

Hay además una prueba de punta a punta con Kafka y MongoDB reales. Necesita los puertos de la tabla
anterior libres; si el `docker compose` está levantado, detenlo antes:

```bash
python .claude/skills/smoke-test/scripts/smoke_test.py
```

En el README de cada servicio está el detalle de qué cubre cada prueba.

## Configuración

Todo se configura con variables de entorno. Todas tienen un valor por defecto para la ejecución local.

| Servicio | Variable | Para qué sirve |
|---|---|---|
| order-processor | `KAFKA_BOOTSTRAP_SERVERS` | Dirección de Kafka |
| order-processor | `MONGODB_URI` | Conexión a MongoDB, con tiempos límite cortos |
| order-processor | `PRODUCTS_API_URL`, `CLIENTS_API_URL` | Dirección de cada API |
| order-processor | `LISTENER_CONCURRENCY` | Hilos de consumo; uno por partición (3) |
| order-processor | `LOG_FORMAT` | Formato de los logs; por defecto `ecs` (JSON) |
| products-api y clients-api | `PORT` | Puerto HTTP |
| products-api y clients-api | `FAULT_INJECTION_ENABLED` | Activa la simulación de fallos. **Nunca en producción** |
| products-api y clients-api | `LOG_LEVEL` | Nivel de log |

Los tiempos límite, los reintentos y el outbox de order-processor están en su
[`application.yml`](order-processor/src/main/resources/application.yml). Su efecto se explica en el
[README de order-processor](order-processor/README.md#configuración).

## Limitaciones conocidas

- **Sin autenticación entre servicios.** El enunciado no la pide. **Supuesto:** los servicios corren
  en una red interna protegida.
- **Los datos de las APIs están en memoria**, cargados desde los datos de ejemplo. Cada README
  explica cómo se reemplazaría por una base de datos.
- **order-processor crea los tópicos.** Es útil en local, pero en producción las particiones y
  réplicas las define la infraestructura.
- **Un solo nodo** de Kafka y de MongoDB, sin réplicas: el entorno es para ejecución local.
- **No hay *circuit breaker*.** Si una API cae por mucho tiempo, cada pedido agota sus reintentos
  (unos 10 s en el peor caso) antes de quedar en fallo técnico.
- **No hay comparación automática** del contrato nuevo contra el anterior para detectar cambios
  incompatibles.

La lista completa, con el riesgo que deja cada punto, está en
[`docs/implementation-notes.md`](docs/implementation-notes.md#3-deuda-técnica-consciente).

## Uso de herramientas de inteligencia artificial

**Herramienta:** Claude Code (modelo Claude Opus), en la terminal, sobre este repositorio.

**Para qué se usó:**
- Redactar y ordenar la documentación a partir de las decisiones tomadas en cada paso.
- Escribir código y pruebas, paso a paso según el plan de la propuesta (sección 12). Cada paso se revisaba
  antes de pasar al siguiente.
- Revisar el código y reducir comentarios y nombres poco claros.
- Crear tres *skills* de Claude en [`.claude/skills/`](.claude/skills), con instrucciones reutilizables:
  - `verify-all`: verifica los tres servicios;
  - `smoke-test`: prueba de punta a punta con Docker;
  - `contract-change`: guía para cambiar un contrato.

**Qué se verificó personalmente:**
- Las reglas de negocio contra el enunciado. El ejemplo del enunciado produce exactamente
  1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11.
- Los contratos y sus ejemplos. Las pruebas exigen que el servicio produzca **exactamente** los
  eventos de ejemplo.
- El comportamiento con infraestructura real, ejecutando los escenarios de este README: aprobado,
  rechazado, duplicado, revisión antigua, fallo técnico y caída de MongoDB.
- Cada decisión registrada en la propuesta, los ADR y las notas de implementación.
- Los commits, que se hicieron a mano después de revisar cada cambio.

**Sugerencia descartada:** un plan de cierre con más alcance. Proponía métricas reales con Micrometer, CI con
`CODEOWNERS` y pruebas de integración de todos los escenarios. Se descartó porque esas
funcionalidades son opcionales (sección 18) y el enunciado valora *"elegir una solución simple cuando es
suficiente"*. Las métricas quedan como propuesta concreta, y las pruebas con contenedores se
limitan a los casos que las pruebas unitarias no pueden demostrar, como la concurrencia contra
MongoDB real.
