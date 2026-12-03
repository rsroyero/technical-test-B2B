# Cómo conduciría la implementación con un equipo de cuatro personas

**Para qué sirve este documento:** es el plan concreto para que cuatro personas construyan esta
plataforma en paralelo sin perder coherencia. Responde a la sección 15 del enunciado.

**Supuesto:** el Tech Lead es una de las cuatro personas y también programa. Un líder que solo revisa
se convierte en un cuello de botella.

---

## 1. División inicial del trabajo y ownership

Cada persona es dueña de un **componente** y, además, de un **escenario de punta a punta**. El
componente da autonomía. El escenario evita que alguien entregue "su parte" sin que el flujo completo
funcione.

| Persona | Componente | Escenario de punta a punta |
|---|---|---|
| **A — Tech Lead (Java)** | Dominio y caso de uso de order-processor | Un pedido válido termina aprobado o rechazado con los importes exactos del enunciado |
| **B — Java** | Adaptadores de order-processor: Kafka, MongoDB, outbox y DLT | Un mismo pedido nunca produce dos efectos: duplicados, revisiones y concurrencia |
| **C — Go** | products-api y la simulación de fallos | Un fallo de una API termina en reintento, fallo técnico y DLT, nunca en un rechazo falso |
| **D — Node** | clients-api, `docker-compose`, CI y observabilidad | Cualquiera clona el repositorio, ejecuta todo con un comando y puede investigar un pedido |

Los escenarios cruzan componentes a propósito. Por ejemplo, C necesita el cliente HTTP de B para
cerrar el suyo, y eso los obliga a acordar la clasificación de errores, no solo a entregar piezas
sueltas.

## 2. Dependencias y orden de integración

```
Día 1      Contratos acordados (punto 3)                          ← nadie programa antes
Días 2-4   A: dominio  │ B: adaptadores con dobles │ C: products-api │ D: clients-api + compose
Día 5      Integración: order-processor contra las APIs reales en docker-compose
Días 6-7   Pruebas de concurrencia y fallos contra infraestructura real; observabilidad
```

- **Nadie espera a nadie:** con los contratos acordados, B prueba el cliente HTTP contra WireMock
  mientras C y D construyen las APIs reales. A prueba el dominio sin ninguna tecnología.
- **La integración es temprana (día 5), no al final.** Los problemas de integración son los más caros
  de descubrir tarde.

## 3. Contratos que acordaría antes de programar

| Contrato | Qué se fija | Quién lo aprueba |
|---|---|---|
| `orders.created.v1` | Campos obligatorios, que `eventVersion` sea obligatorio, formato de identificadores y ejemplos válidos e inválidos | A y B, más el sistema emisor |
| `orders.processed.v1` | Contenido mínimo, forma de los motivos de rechazo y cómo se calcula el `eventId` estable | A y B |
| `orders.processing.dlt` | Categorías de error y encabezados | B y D (operación) |
| products-api y clients-api (OpenAPI) | Campos, valores posibles, **formato común de error** con `code` e identificadores que simulan fallos | C, D y B (consumidor) |

Las decisiones que se aplican a todos los servicios se estandarizan **una sola vez**: el formato de
error, los logs JSON con `orderId`/`eventId` y el healthcheck. Lo demás queda a criterio de cada
equipo: estructura interna, librerías y estilo de pruebas. Así se evita que los tres servicios copien
las mismas abstracciones sin necesitarlas. No hay una librería compartida entre servicios: con tres
lenguajes distintos, compartir código costaría más que repetir las pocas convenciones.

## 4. Branches, pull requests y code review

- **Ramas cortas desde `main`**, de dos días como máximo. Una rama larga es una integración tardía
  disfrazada.
- **PRs pequeños**, de unas 400 líneas como máximo. Si no se puede revisar en 30 minutos, se divide.
- **Una aprobación** para cualquier cambio. Un cambio de contrato necesita además la aprobación del
  **consumidor**, configurada con `CODEOWNERS`.
- **La revisión se enfoca en el riesgo, no en el estilo**: el estilo lo resuelven el formateador y el
  linter en CI. Las preguntas de revisión son:
  - ¿Qué pasa si este mensaje llega dos veces?
  - ¿Este error es de negocio o técnico?
  - ¿Hay una prueba del caso que falla, no solo del que funciona?
- **Mensajes de commit** con el formato `tipo(servicio): descripción`, para que el historial cuente la
  evolución.

## 5. Controles mínimos de CI

Cada PR debe pasar, por servicio afectado:

| Control | products-api | clients-api | order-processor |
|---|---|---|---|
| Formato y lint | `gofmt`, `go vet` | Prettier, ESLint con 0 advertencias | Compilación con advertencias como errores |
| Tipos | — | `tsc --noEmit` | — |
| Pruebas | `go test` | Unitarias y e2e | Unitarias, de arquitectura (ArchUnit) y con contenedores |
| Imagen Docker | Se construye | Se construye | Se construye |

Si algo falla, no se integra. Es exactamente lo que ejecuta `verify-all` en local (`.claude/skills/`).

**Siguiente paso, no obligatorio:** comparar automáticamente cada contrato con su versión anterior para
detectar cambios incompatibles.

## 6. Criterios para aprobar o rechazar una decisión técnica

Una decisión se aprueba si responde **sí** a estas preguntas, en este orden:

1. ¿Resuelve un problema concreto del enunciado o de un riesgo identificado?
2. ¿Hay evidencia, como una prueba, una medición o un caso real, y no solo preferencia?
3. ¿Es la opción más simple que lo resuelve?
4. ¿Se puede revertir? Si no se puede, requiere un ADR con la condición bajo la cual se revisaría.
5. ¿Es coherente con los estándares compartidos (punto 3)?

**Ejemplos de esta solución:**
- **Aprobado:** el outbox dentro del documento del pedido. Resuelve la consistencia entre MongoDB y
  Kafka sin transacciones distribuidas (ADR-002).
- **Pospuesto:** el *circuit breaker*. No hay evidencia de que los tiempos límite actuales sean
  insuficientes, y agrega estados difíciles de probar.

## 7. Plan de entrega incremental y rollback

**Entrega:**
1. Las APIs primero. No tienen consumidores todavía, así que no hay riesgo.
2. order-processor con **una instancia**. Se observan las métricas durante un día: tasa de DLT,
   eventos pendientes en el outbox y latencia.
3. Se escala a tres instancias, una por partición.

**Rollback:**
- **Los servicios no guardan estado propio:** volver atrás es desplegar la imagen anterior.
- **Reprocesar es seguro** porque el procesamiento es idempotente: el mismo pedido produce el mismo
  `eventId`, y los consumidores descartan el repetido.
- **Los contratos y los documentos de MongoDB solo cambian agregando campos.** Una versión anterior
  sigue leyendo lo que escribió la nueva. Un cambio incompatible va en un tópico nuevo (`v2`) que
  convive con el anterior.
- **Se vuelve atrás si**, después de desplegar, crece la DLT por `UNEXPECTED` o `VALIDATION`, el outbox
  acumula eventos pendientes o el p99 supera 10 s (`docs/observability.md`).

## 8. Principales riesgos técnicos y responsables

| Riesgo | Impacto | Mitigación | Responsable |
|---|---|---|---|
| Dos instancias procesan el mismo pedido | Dos resultados distintos publicados | Escritura condicional y pruebas de concurrencia contra MongoDB real | B |
| Error de redondeo o de regla fiscal | Importes incorrectos para el cliente | Pruebas por mercado, categoría y régimen, más el ejemplo del enunciado como prueba de aceptación | A |
| Una API lenta bloquea el procesamiento | Los pedidos se acumulan | Tiempos límite cortos, reintentos acotados y límite de tiempo por pedido | C |
| Un contrato cambia sin avisar | Pedidos en fallo técnico | Contratos versionados, ejemplos probados y `CODEOWNERS` | A |
| Resultado guardado pero no publicado | El consumidor nunca se entera | Outbox con reenvío periódico y alerta de eventos pendientes | B |
| No se puede explicar qué pasó con un pedido | Incidentes largos | Logs por transición y guía de investigación | D |

## 9. Cómo manejaría un desacuerdo técnico entre dos integrantes

1. **Separar el problema de la solución.** Primero se acuerda qué problema se está resolviendo; muchas
   discusiones son en realidad sobre eso.
2. **Cada uno escribe su opción en media página**, con los criterios del punto 6: qué resuelve, qué
   evidencia tiene, qué cuesta y si se puede revertir.
3. **Si la evidencia falta, se consigue con un límite de tiempo**, por ejemplo una prueba de concepto
   de medio día. No se discute en abstracto.
4. **Si sigue empatado, decide el Tech Lead.** La decisión se registra en un ADR, con la opción
   descartada y la condición para revisarla. Quien no estuvo de acuerdo puede reabrirla si aparece esa
   condición.
5. **Se discute la idea, no a la persona**, y una vez decidido, el equipo se compromete con la decisión.

**Ejemplo con una decisión de esta solución:** si dos integrantes defendieran una transacción de MongoDB
frente al outbox dentro del documento, el criterio "lo más simple que resuelve el problema" decide. Un
documento por pedido permite una escritura atómica sin transacciones ni *replica set*. La condición
para revisarlo está escrita en ADR-002.

## 10. Definición de terminado para la primera versión productiva

- [ ] Todas las reglas del enunciado probadas, incluido el ejemplo del enunciado como prueba de aceptación.
- [ ] Duplicados, revisiones antiguas y concurrencia probados contra MongoDB real.
- [ ] Cada tipo de fallo termina donde dice el diseño: rechazo, fallo técnico o DLT.
- [ ] Contratos versionados, con ejemplos que forman parte de las pruebas.
- [ ] CI en verde y bloqueante.
- [ ] Logs por transición, métricas implementadas y alertas configuradas.
- [ ] Procedimiento documentado para reprocesar la DLT.
- [ ] Rollback probado al menos una vez en un entorno previo.
- [ ] Sin secretos en el repositorio; la configuración se lee de variables de entorno.
- [ ] Deuda técnica y riesgos residuales escritos y aceptados por el equipo.

**Estado actual de esta entrega:** no se cumplen los puntos de métricas, CI, reprocesamiento de la DLT y
rollback. Están registrados en `docs/implementation-notes.md`, sección 4.
