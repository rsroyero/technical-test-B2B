---
name: smoke-test
description: Prueba de humo de punta a punta de la plataforma de pedidos. Levanta Kafka, MongoDB, products-api y clients-api en Docker, ejecuta order-processor, publica pedidos reales (aprobado, duplicado, conflicto de revisión, JSON dañado, cliente bloqueado, fallo técnico, revisión antigua) y comprueba los tópicos de salida, la DLT, MongoDB y el outbox. Úsala después de cambiar el receptor de Kafka, los adaptadores de MongoDB o HTTP, la configuración de Spring o los contratos de eventos. También para preparar una demostración, o cuando el usuario diga "prueba de humo", "levanta todo", "pruébalo con Kafka real", "¿funciona de punta a punta?" o "smoke test".
---

# smoke-test

Comprueba que order-processor funciona **con la infraestructura real**, no solo con dobles de prueba.
Las pruebas unitarias verifican cada pieza por separado. Esta prueba verifica que Spring conecta bien
las piezas y que Kafka, MongoDB y las APIs se comportan como suponen los adaptadores.

No reemplaza a las pruebas automáticas con Testcontainers (paso 8 del plan), que corren en CI. Esta es
para comprobar a mano y para hacer demostraciones.

## Requisitos

- Docker funcionando.
- Los puertos 9092, 27017, 8081 y 8082 libres. El script se detiene si alguno está ocupado.
- Java 21. El script lo busca en `JAVA_HOME` y en las rutas habituales.

Si faltan las imágenes `products-api:local` o `clients-api:local`, el script las construye.

## Cómo usarla

```bash
python .claude/skills/smoke-test/scripts/smoke_test.py               # unos 2 minutos
python .claude/skills/smoke-test/scripts/smoke_test.py --db-outage   # además, una caída de MongoDB (+1 min)
python .claude/skills/smoke-test/scripts/smoke_test.py --keep        # deja todo encendido para explorar
```

Al terminar detiene order-processor y los contenedores, salvo con `--keep`. Los contenedores se crean
desde cero en cada ejecución, así que no quedan datos de una ejecución a otra.

## Qué comprueba

| Escenario publicado | Resultado esperado |
|---|---|
| Pedido de ejemplo del contrato | `APPROVED`, total 2100.11 y el `eventId` del ejemplo `approved.json` |
| El mismo mensaje otra vez | Ningún efecto nuevo: un solo evento publicado |
| Misma revisión con otro `eventId` | DLT `VERSION_CONFLICT` |
| JSON dañado | DLT `DESERIALIZATION`, con el mensaje original sin cambios |
| Cliente bloqueado `CLI-20417` | `REJECTED` con `CLIENT_BLOCKED` |
| Producto `PRD-FAIL-503` (fallo simulado) | 3 intentos, DLT `EXTERNAL_TRANSIENT` y pedido en `TECHNICAL_FAILURE` |
| Revisión 2 y luego la 1 | Queda la 2; la 1 se ignora |
| Evento marcado como pendiente a mano | El reenvío periódico lo publica de nuevo con el mismo `eventId` |
| MongoDB detenido (`--db-outage`) | 5 intentos sin avanzar al siguiente mensaje, luego DLT `PERSISTENCE` |

## Cómo informar el resultado

Muestra la tabla de comprobaciones. Si alguna falla:
1. Revisa el log de order-processor, que está en la carpeta "Logs" impresa al final. Está en
   formato JSON (ECS), con `orderId` y `eventId` en cada línea.
2. Identifica en qué tramo se rompió: la lectura del mensaje, la consulta a las APIs, la escritura en
   MongoDB, la publicación o la DLT.
3. Explica la causa y propón la corrección.

Si falla "Environment", el problema es del entorno (Docker, puertos, Java), no del código.

## Relación con `docker-compose.yml`

El script levanta sus propios contenedores, no los del `docker-compose.yml`: necesita controlarlos uno
por uno (por ejemplo, detener MongoDB a mitad de la prueba). Usan los mismos puertos, así que hay que
detener el `docker compose` antes de ejecutarlo. Si se cambia la configuración del compose, conviene
reflejarla también en `CONTAINERS` dentro del script.
