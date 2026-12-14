# Arena (Forge 1.20.1)

Arena interior para los Hunger Games de dúos. Va en el servidor (en un solo jugador, en tu instancia); los jugadores no lo necesitan.

## Comandos (operador)
- `/arena generar [semilla]`: construye la arena en su propia dimensión y borra la anterior. La misma semilla da siempre el mismo edificio.
- `/arena ir`: te lleva al centro.
- `/arena spawn <1-16>`: te lleva a un punto de aparición.
- `/arena loot`: vacía y vuelve a llenar todos los contenedores.
- `/arena info`: semilla y cantidades.

## Cómo es
- 129 x 129 bloques, 8 x 8 celdas de 16 bloques, un piso.
- Simetría de rotación: los cuatro cuartos tienen la misma forma, cobertura y loot, girados. Cada uno con otra temática: oficinas, hospital, depósito militar y estacionamiento. El centro es una sala grande con loot de élite.
- 16 puntos de aparición repartidos por el borde.
- Loot por anillos: bajo en el borde, medio, alto y élite en el centro. Cada arma de TACZ viene cargada y con munición de su calibre.
- Dimensión sin luz natural: solo iluminan las lámparas. Algunas salas están en penumbra u oscuras, igual en los cuatro cuartos.

Para ver el plano sin abrir el juego: `tools/Preview.java`.
