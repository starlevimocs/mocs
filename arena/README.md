# Arena (Forge 1.20.1)

Arena de los Hunger Games de dúos: un mapa de 384 x 384 con los niveles de Backrooms Found Footage en una grilla de 3 x 3, todos conectados.
Lo tienen que tener **el servidor y todos los jugadores** (trae los bloques de Found Footage).

| | | |
|---|---|---|
| Nivel 2 (Pipe Dreams) | Nivel 0 | Nivel 0 |
| Campo de Pasto | Poolrooms (con el gran salón) | Nivel 324 (estación) |
| Campo de Pasto | Nivel 1 (Zona Habitable) | Nivel 1 |

Todos los escenarios son los del mod original (sus salas y su forma de generarlas). Lo agregado: loot, papeles y vidrios de Survivor Arsenal, autos de Survivor Arsenal en la estación.

## Comandos (operador)
- `/arena generar [semilla]`: construye el mapa en su propia dimensión (tarda unos segundos, avisa el progreso). La misma semilla da el mismo mapa.
- `/arena ir`: al centro. `/arena spawn <1-16>`: a una aparición.
- `/arena loot`: vuelve a llenar todos los contenedores. `/arena info`.
- `/arena zonas`: las 9 casillas numeradas.
- `/arena luces apagar <0-9>` / `encender <0-9>`: apagón o luces por casilla (0 = todas), con el sonido y la alarma del mod.
- `/arena luces parpadeo <true|false>`: parpadeos sueltos cerca de los jugadores.

## Justicia
- 2 apariciones por nivel exterior (16).
- Las zonas del mismo tipo (esquinas y bordes) tienen la misma cantidad de contenedores de cada nivel de loot y la misma mezcla de tipos.
- Loot por distancia al centro: bajo, medio, alto y élite. Muchas vendas de Visceral.

Vista previa sin abrir el juego: `tools/Preview.java`. Créditos en `NOTICE.md`.
