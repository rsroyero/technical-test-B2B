---
name: verify-all
description: Compila, revisa formato y lint, y ejecuta las pruebas de los tres servicios del repositorio (products-api en Go, clients-api en NestJS, order-processor en Java 21 con Maven) y entrega un resumen en una tabla. Úsala siempre que haya que comprobar que todo sigue en verde, aunque el cambio parezca tocar un solo servicio. Por ejemplo, antes de sugerir un commit, después de un refactor, al terminar un paso del plan, después de cambiar un contrato, o cuando el usuario diga "verifica", "corre las pruebas", "¿está todo en verde?", "build", "run the tests" o "check everything".
---

# verify-all

Verifica los tres servicios con un solo comando y resume el resultado. Existe porque cada servicio
usa otra tecnología: Go, Node y Java. Además, en Windows Java 21 y Go no siempre están en el `PATH`.
El script los encuentra solo, así no hay que recordar variables de entorno ni la secuencia exacta de
cada servicio.

## Cómo usarla

Desde la raíz del repositorio:

```bash
python .claude/skills/verify-all/scripts/verify_all.py                    # los tres servicios
python .claude/skills/verify-all/scripts/verify_all.py order-processor    # solo uno o varios
```

Tarda alrededor de un minuto con los tres servicios. Verifica **los tres** cuando el cambio toca un
contrato, la documentación compartida o más de un servicio. Un solo servicio alcanza para iterar
rápido dentro de él, pero antes de dar el trabajo por terminado conviene la verificación completa.

## Qué ejecuta

| Servicio | Pasos |
|---|---|
| products-api | `gofmt -l` (falla si hay archivos sin formato), `go vet`, `go test -count=1` |
| clients-api | `npm ci` (solo si falta `node_modules`), `prettier --check`, `typecheck`, `lint` (cero advertencias), pruebas unitarias y e2e |
| order-processor | `mvnw clean verify`: compila con `-Werror`, corre todas las pruebas, incluida ArchUnit |

El script no se detiene en el primer fallo, para mostrar el estado completo de una vez. Guarda un log
por paso y, si algo falla, imprime sus últimas 40 líneas.

## Cómo informar el resultado

Muestra la tabla que imprime el script. Si todo pasa, dilo en una línea con el total de pruebas por
servicio.

Si algo falla:
1. Lee el log del paso que falló. Su ruta aparece al final de la salida.
2. Explica la causa concreta: qué prueba, qué esperaba y qué obtuvo.
3. Distingue un defecto real de una prueba intermitente; por ejemplo, una que depende de tiempos.
   Una prueba intermitente también es un defecto: propón corregirla, no reintentarla hasta que pase.
4. Propón la corrección, o aplícala si el usuario ya pidió arreglar.

No ejecutes `git commit` ni `git push`: el usuario hace los commits a mano. Si corresponde, sugiere
el comando con el formato `tipo(servicio): descripción`.

## Si el entorno no está listo

- **"Java 21 not found":** define `JAVA_HOME`. El script busca en las rutas habituales de Windows,
  macOS y Linux.
- **"Go not found" o "Node.js/npm not found":** falta instalar la herramienta o agregarla al `PATH`.
  Infórmalo; no lo instales sin preguntar.
