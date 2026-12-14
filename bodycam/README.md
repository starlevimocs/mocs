# Bodycam (Forge 1.20.1)

Efecto de cámara corporal, solo cliente. No depende de otros mods.

- Pasos, respiración al cansarse, aire al correr y ambiente. Créditos en `NOTICE.md`.
- Puntería libre (solo con armas de TACZ, arco y ballesta): el arma se mueve dentro de una zona y la cámara la sigue al llegar al borde. Las balas usan la rotación real del jugador, la misma que recibe el servidor.
- Filtro de cámara propio, sin Oculus: lente, nitidez, desenfoque al girar, niebla por distancia, resplandor de luces, color de cámara, grano y sello de fecha y hora.
- Tecla **B**: activar o desactivar.
- `config/bodycam-client.toml`: temblor, inclinación, retraso y filtro.
- Intensidad del lente, grano y viñeta: `values` en `assets/bodycam/shaders/program/bodycam.json`.

Compilar: `gradle -p bodycam build` (Java 17, Gradle 8.8).
