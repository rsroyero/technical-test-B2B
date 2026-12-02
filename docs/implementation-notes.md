# Notas de implementación

**Para qué sirve este documento:** registra en qué se apartó la implementación de la
[propuesta inicial](architecture-proposal.md) y por qué, además de la deuda técnica asumida, lo que
quedó pendiente y lo que haríamos con más tiempo. Se actualiza al terminar cada paso.

La estructura sigue los seis puntos que pide el enunciado para este documento (página 13).

---

## 1. Diferencias entre la propuesta y la implementación

### 1.1 Dónde viven los contratos

| | |
|---|---|
| **Propuesta (§8.1)** | Todos los contratos en una carpeta central `contracts/` |
| **Implementación** | Cada contrato vive en la carpeta de su servicio dueño. Un índice general está en [contracts.md](contracts.md) |
| **Por qué** | La propuesta buscaba dejar claro quién es dueño de cada contrato. Con la carpeta central, eso dependía de una configuración aparte (`CODEOWNERS`). Con cada contrato en su servicio, la propia estructura del repositorio lo muestra. |

### 1.2 Formato común de errores

| | |
|---|---|
| **Propuesta (§8.1)** | Un archivo compartido con el formato de error, usado por todas las APIs |
| **Implementación** | Una **convención** documentada (estándar RFC 9457). Cada API la declara en su propio contrato |
| **Por qué** | Lo que debe ser común es la regla, no un archivo. Un archivo compartido ata a los tres servicios a un mismo artefacto; la regla documentada logra lo mismo sin esa dependencia. |

### 1.3 Validación de contratos en CI

| | |
|---|---|
| **Propuesta (§8.2)** | Revisión automática de los archivos de contrato y comparación contra la versión anterior en CI |
| **Implementación** | Cada servicio comprueba su parte del contrato con sus propias pruebas. La comparación automática queda como opcional |
| **Por qué** | El enunciado pide *definir* cómo se validan los contratos en CI, y pone las pruebas de contrato automáticas entre las funcionalidades opcionales (§18). Una herramienta dedicada habría sumado una cuarta tecnología (Node.js) solo para esto. |

### 1.4 Healthcheck de clients-api

| | |
|---|---|
| **Contrato inicial** | `/health` responde `503 DOWN` cuando el servicio inicia un apagado controlado |
| **Implementación** | clients-api no implementa apagado controlado, así que `/health` siempre responde `200 UP`. El contrato conserva `503` como reservado |
| **Por qué** | El enunciado exige apagado controlado solo para products-api. En clients-api se decidió no agregarlo para mantener el servicio mínimo. Conservar `503` en el contrato permite agregarlo después sin un cambio incompatible |

---

## 2. Nueva evidencia o restricciones encontradas

Al escribir los contratos aparecieron puntos que la propuesta no fijaba. Se resolvieron así (detalle
en [contracts.md §2](contracts.md#2-qué-viene-del-enunciado-y-qué-decidimos)):

| # | Punto abierto | Cómo se resolvió |
|---|---|---|
| D1 | ¿El número de revisión del pedido es obligatorio? El enunciado no lo incluye entre los campos obligatorios | Sí, es obligatorio. Sin él no se puede proteger el pedido contra datos viejos |
| D2 | ¿Cómo se informa un rechazo? El ejemplo del enunciado solo muestra `"reason": null` | Con todos los motivos, cada uno con un código |
| D3 | ¿Un rechazo lleva importes? | No: puede faltar información para calcularlos |
| D4 | ¿El resultado incluye más que el mínimo del enunciado? | Solo el identificador del cliente. El detalle de cada línea se guarda, pero no se publica |
| D5 | ¿Qué formato tienen los identificadores? | Letras, números, guion y guion bajo; máximo 64 caracteres (**supuesto** basado en los ejemplos del enunciado) |
| D6 | ¿Qué pasa con un producto que no se vende en el mercado del pedido? | Se responde como no encontrado |

---

## 3. Deuda técnica consciente

| Deuda | Riesgo que deja | Cómo se mitiga hoy |
|---|---|---|
| No hay comparación automática del contrato nuevo contra el anterior | Un cambio incompatible podría pasar sin detectarse | Las pruebas de cada servicio y la aprobación obligatoria del consumidor en cada cambio de contrato |
| No hay autenticación entre servicios | Cualquiera dentro de la red podría consultar las APIs | **Supuesto:** red interna protegida. Fuera del alcance del enunciado |

---

## 4. Funcionalidades no terminadas

_(se completa al cerrar la implementación)_

## 5. Riesgos residuales

_(se completa al cerrar la implementación)_

## 6. Siguiente cambio con más tiempo

_(se completa al cerrar la implementación)_
