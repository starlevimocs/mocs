# Extractor de assets para Roblox

Abre mods de Minecraft y Project Zomboid, lista todo lo que traen y exporta modelos a OBJ/FBX.

## Uso

1. Abrí `ExtractorAssets.exe`.
2. **Abrir mod** (`.jar` / `.zip`), **Abrir carpeta** o **Mods de Zomboid instalados** (busca solo los del Workshop).
3. Elegí un modelo: se ve en 3D con su textura. A la derecha aparece todo lo que lo forma
   (script, malla, texturas, ítems que lo usan, ícono) y la lista de piezas.
   - Clic en una pieza la resalta; doble clic la incluye o la excluye de la exportación.
   - Doble clic en una textura del panel la aplica (por ejemplo, las variantes de una prenda).
4. **Exportar seleccionados** o **EXTRAER TODO**. Los modelos salen en `modelos/`:
   - Numerados (`1.glb`, `2.glb`...), sin nombres del mod, con las texturas adentro y cada pieza como un MeshPart.
     Si la carpeta ya tiene modelos numerados, sigue desde el último.
5. En Roblox Studio: *File > Import 3D* y elegí el `.glb`.
6. Hojas, rejas, vidrios y otras partes transparentes: tocá **Copiar script de transparencia para Roblox**,
   seleccioná los modelos en Studio, abrí *View > Command Bar*, pegá y apretá Enter.
   Roblox no activa la transparencia solo al importar.

El programa busca solo el juego base de Project Zomboid instalado por Steam, porque muchos mods
usan mallas o texturas del juego. Si no lo encuentra, usá **Juego base de Zomboid**.

## Animaciones

- **Minecraft**: criaturas GeckoLib/Bedrock (`.geo.json` + `.animation.json`) y modelos de Blockbench
  (`.bbmodel`) con animaciones adentro. Las animaciones escritas en código Java no se pueden extraer.
- **Project Zomboid**: archivos de `media/anims_X` (`.x` y `.fbx`) y modelos con esqueleto y animaciones,
  incluidas las pieles con varios huesos por vértice.
- En la ventana se elige la animación y se reproduce con **▶ Reproducir**.
- Al exportar salen con esqueleto (armature) y todas sus animaciones, en GLB o FBX.
  Blender las importa como Armature con una acción por animación, listas para pasarlas a otro esqueleto.
- Los nombres van numerados: `Hueso1`, `Animacion1`, `Material1`, `Textura1`.

## Formatos de salida

- **GLB** (por defecto): el que mejor importa Roblox Studio.
- **FBX** (binario 7.4): para Blender, Unity, Unreal y otros. Texturas incrustadas.

## Qué lee

- **Project Zomboid**: FBX binario, DirectX `.x` (texto, binario y comprimido), OBJ+MTL, glTF/GLB.
  Une cada malla con su textura según los scripts (`model`, `item`, `vehicle`), la ropa
  (`clothing/clothingItems/*.xml`) y los paquetes de Viewpoint (`package.properties`).
  Los vehículos salen completos, con las variantes de animación (rotores girados, desenfoque) desmarcadas.
- **Minecraft**: bloques y objetos (JSON), criaturas GeckoLib/Bedrock (`.geo.json`), Blockbench (`.bbmodel`)
  y modelos Java de Forge/Fabric 1.17+.
- Sprites de los `.pack` de Zomboid a PNG. Todo lo demás (sonidos, texturas, datos) se extrae tal cual.

## Escala

- Minecraft: studs por bloque (4 por defecto).
- Zomboid: studs por metro (3,57 por defecto, porque 1 stud = 0,28 m), multiplicado por el `scale` del script.

## Límites

- FBX en texto (ASCII) no se lee; el original se extrae igual.
- Modelos Java con bucles o condiciones, o de versiones 1.16 y anteriores, no se reconstruyen.
- Los `.jar` metidos dentro de otro `.jar` no se abren solos.
- Roblox admite 20.000 triángulos por malla y texturas de hasta 1024 px; el programa avisa y achica las texturas.

Usá solo assets tuyos o con permiso. Las texturas originales de Minecraft son de Mojang.

## Desarrollo

`pip install pillow numpy`, `python extractor.pyw`, pruebas con `python -m unittest discover -s tests`.
