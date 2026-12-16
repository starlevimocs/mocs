# Extractor de assets para Roblox

Abre mods de Minecraft y Project Zomboid, lista todo lo que traen y exporta modelos a OBJ/FBX.

## Uso

1. Abrí `ExtractorAssets.exe`.
2. **Abrir mod** (`.jar` / `.zip`) o **Abrir carpeta**. Los mods de Zomboid del Workshop suelen estar en
   `Steam\steamapps\workshop\content\108600`.
3. Elegí elementos y tocá **Exportar seleccionados**, o **EXTRAER TODO**.
4. En Roblox Studio: *File > Import 3D* y elegí el `.obj` o `.fbx`.

## Qué convierte

- Bloques y objetos de Minecraft (JSON).
- Criaturas GeckoLib/Bedrock (`.geo.json`), Blockbench (`.bbmodel`) y modelos Java de Forge/Fabric 1.17+.
- Modelos de Zomboid: `.x` de texto y `.obj` a OBJ; `.fbx` se copia con su textura.
- Sprites de los `.pack` de Zomboid a PNG.
- Todo lo demás (sonidos, texturas, datos, animaciones) se extrae tal cual.

## Límites

- Las criaturas salen quietas y en piezas separadas; las animaciones no se convierten a Roblox.
- Modelos Java con bucles o condiciones, o de versiones 1.16 y anteriores, no se reconstruyen.
- `.x` binarios y OBJ de Forge no se convierten (el original se extrae igual).
- Los `.jar` metidos dentro de otro `.jar` no se abren solos.
- Roblox admite 20.000 triángulos por malla.

Usá solo assets tuyos o con permiso. Las texturas originales de Minecraft son de Mojang.

## Desarrollo

`pip install pillow`, `python extractor.pyw`, pruebas con `python -m unittest discover -s tests`.
