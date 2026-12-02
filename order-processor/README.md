# order-processor

**Qué es:** el servicio que convierte cada pedido recibido por Kafka en **un único resultado**:
aprobado (con sus importes), rechazado (con sus motivos) o fallo técnico. Es el núcleo de negocio de
la plataforma.

- **Contratos que publica y consume:** [`contracts/`](contracts/README.md)
- **Diseño completo:** [`docs/architecture-proposal.md`](../docs/architecture-proposal.md)

> **Estado actual:** está implementado el **dominio**, es decir, las reglas de negocio. La conexión con
> Kafka, MongoDB y las APIs (paso 7) y la ejecución local (paso 9) se agregan en los pasos siguientes.

## Cómo probarlo

Requisito: Java 21. Maven no hace falta: el proyecto trae su propio lanzador (`mvnw`).

```bash
./mvnw verify        # Linux / macOS / Git Bash
mvnw.cmd verify      # Windows (cmd o PowerShell)
```

El código se compila con todas las advertencias activadas, y **cualquier advertencia hace fallar el
build**.

| Qué se prueba | Dónde |
|---|---|
| El ejemplo del enunciado produce exactamente su salida de ejemplo (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11) | `OrderPricerTest.StatementExampleAcceptance` |
| Impuesto por mercado y categoría fiscal (las 9 combinaciones) | `TaxPolicyTest`, `OrderPricerTest.TaxByMarketAndCategory` |
| Exención por régimen del cliente | `TaxPolicyTest`, `OrderPricerTest.TaxByMarketAndCategory` |
| Descuento mayorista: 19, 20 y 21 unidades, por línea, nunca para minoristas | `DiscountPolicyTest`, `OrderPricerTest.WholesaleDiscount` |
| Redondeo HALF_UP en cada importe y totales como suma de líneas ya redondeadas | `MoneyTest`, `OrderPricerTest.Rounding` |
| Reglas de elegibilidad y reporte de todos los motivos | `EligibilityPolicyTest`, `OrderEvaluatorTest` |
| Validaciones del pedido de entrada y casos límite | `OrderValidatorTest` |
| Que el dominio no dependa de ninguna tecnología | `DomainIsolationTest` (ArchUnit) |

## Cómo está organizado el dominio

```
com.b2b.orders.domain
├── OrderEvaluator      Punto de entrada de las reglas: decide aprobar o rechazar
├── OrderDecision       El resultado de negocio: Approved (con importes) o Rejected (con motivos)
├── validation          OrderValidator: del mensaje recibido a un pedido válido, o la lista de errores
├── eligibility         EligibilityPolicy: cliente activo, del mismo mercado, productos activos
├── pricing             TaxPolicy, DiscountPolicy, OrderPricer: el cálculo de importes
└── model               Order, OrderItem, Market, Money, ClientSnapshot, ProductSnapshot,
                        CatalogData, RejectionReason, Violation
```

**Regla:** el dominio solo usa Java. No conoce Spring, Kafka, MongoDB, HTTP ni Jackson. La prueba
`DomainIsolationTest` **hace fallar el build** si alguna clase del dominio importa otra cosa.

### Cómo se decide un pedido

```
mensaje recibido ──▶ OrderValidator ──▶ Order válido ──▶ (consultas a clients-api y products-api) ──▶ CatalogData
                          │                                                                         │
                          ▼                                                                         ▼
                 InvalidOrderException                                                   OrderEvaluator
                 (todos los errores → DLT)                                     ┌──────────────┴──────────────┐
                                                                     EligibilityPolicy             OrderPricer
                                                                     ¿hay motivos? → Rejected      → Approved
```

Las consultas a las APIs no son parte del dominio. Si alguna falla técnicamente, el pedido no llega a
`OrderEvaluator`: queda en fallo técnico, porque un rechazo debe basarse en información completa
(supuesto S6). Por eso el dominio solo conoce dos resultados, aprobado y rechazado.

### Decisiones que conviene conocer

- **`Money` redondea al crearse.** Todo importe se redondea a dos decimales con HALF_UP en el momento
  en que se calcula. Así "redondear cada importe" lo garantiza el tipo y no depende de que alguien lo
  recuerde.
- **Los totales se suman, nunca se recalculan.** Cada total del pedido es la suma de los importes de
  las líneas, ya redondeados. Hay una prueba que muestra que recalcular sobre el total daría otro
  resultado (0.49 en vez de 0.48).
- **El precio unitario no se redondea.** Se respeta tal como lo envió el distribuidor, porque es la
  fuente de verdad del precio (supuesto S3). Se redondea el subtotal de la línea.
- **El mensaje se valida completo y se informan todos los errores.** `OrderSubmission` representa el
  pedido tal como llegó: cualquier campo puede faltar o venir mal. Los números se leen como decimales
  exactos para que, por ejemplo, una cantidad `1.5` llegue al validador y se informe como inválida, en
  lugar de truncarse en silencio al leer el mensaje.
- **El rechazo informa todos los motivos** (supuesto S7), siempre en el mismo orden: primero los del
  cliente y luego los de cada producto, en el orden de las líneas.
- **El modelo se protege solo.** Aunque alguien se salte el validador, no se puede crear un `Order`
  sin líneas ni un `OrderItem` con cantidad cero.
- **Sin interfaces innecesarias.** Las políticas de impuestos y descuentos son clases concretas: hay
  una sola implementación de cada una y las reglas vienen fijas en el enunciado. Una interfaz no
  resolvería ningún problema actual.

### Reglas de negocio implementadas

| Regla | Dónde |
|---|---|
| Campos obligatorios; al menos una línea; producto sin repetir; cantidad entera mayor que cero; precio mayor o igual a cero | `OrderValidator` |
| Solo MX, CO y PE; la moneda debe corresponder al mercado (MXN, COP, PEN) | `OrderValidator` |
| `eventVersion` obligatorio (D1); formato de identificadores (D5) | `OrderValidator` |
| Cliente existente y `ACTIVE`; mismo mercado que el pedido; productos existentes en el mercado (D6) y `ACTIVE` | `EligibilityPolicy` |
| Impuesto por mercado y categoría; 0 % si el cliente es `EXEMPT` | `TaxPolicy` |
| 3 % de descuento para `WHOLESALE` en líneas de 20 unidades o más | `DiscountPolicy` |
| Orden de cálculo, redondeo HALF_UP por importe, totales como suma de líneas | `OrderPricer`, `Money`, `Totals` |
