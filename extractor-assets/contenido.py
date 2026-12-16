"""Recorre TODO lo que trae un mod y decide cómo ver y exportar cada cosa."""
import io
import os
import re
import struct

from PIL import Image

import modelos
import nucleo

PNG = b"\x89PNG\r\n\x1a\n"
CATEGORIAS = ["Modelos 3D", "Texturas", "Sprites", "Sonidos", "Animaciones", "Textos y datos", "Código", "Otros"]


class Item:
    def __init__(self, categoria, nombre, clave, tipo="archivo", extra=None):
        self.categoria, self.nombre, self.clave, self.tipo = categoria, nombre, clave, tipo
        self.extra = extra or {}


def categoria_de(clave):
    ext = os.path.splitext(clave)[1]
    if ext in (".png", ".jpg", ".jpeg", ".tga", ".dds", ".bmp"):
        return "Texturas"
    if ext in (".ogg", ".wav", ".mp3", ".bank"):
        return "Sonidos"
    if "animation" in clave or "/anims" in clave:
        return "Animaciones"
    if ext in (".fbx", ".x", ".obj", ".gltf", ".glb", ".bbmodel"):
        return "Modelos 3D"
    if ext in (".json", ".txt", ".lua", ".xml", ".toml", ".properties", ".info", ".mcmeta", ".lang", ".mtl", ".cfg"):
        return "Textos y datos"
    if ext in (".class", ".java", ".jar"):
        return "Código"
    return "Otros"


# ------------------------------------------------------------ .pack de Project Zomboid
def leer_pack(datos):
    """[(nombre, inicio_png, fin_png, (x, y, ancho, alto, ox, oy, total_x, total_y))]"""
    i = 0

    def entero():
        nonlocal i
        v = struct.unpack_from("<i", datos, i)[0]
        i += 4
        return v

    def texto():
        nonlocal i
        largo = entero()
        if not 0 <= largo < 1024:
            raise ValueError("Formato .pack no reconocido")
        s = datos[i:i + largo].decode("utf-8", "replace")
        i += largo
        return s

    if datos[:4] == b"PZPK":
        i = 8
    sprites = []
    for _ in range(entero()):
        texto()
        cantidad = entero()
        entero()
        entradas = [(texto(), tuple(entero() for _ in range(8))) for _ in range(cantidad)]
        if datos[i:i + 8] != PNG:
            i += 4  # tamaño del PNG (formato nuevo)
        if datos[i:i + 8] != PNG:
            raise ValueError("Formato .pack no reconocido")
        inicio = i
        i += 8
        while True:
            largo = struct.unpack_from(">I", datos, i)[0]
            tipo = datos[i + 4:i + 8]
            i += 12 + largo
            if tipo == b"IEND":
                break
        fin = i
        if datos[i:i + 4] == b"\xef\xbe\xad\xde":
            i += 4
        sprites += [(n, inicio, fin, r) for n, r in entradas]
    return sprites


class Mod:
    def __init__(self, ruta, vanilla=None):
        self.f = nucleo.Fuente(ruta)
        self.vanilla = vanilla
        self.avisos = []
        self._packs = {}
        self.items = self._listar()

    def cerrar(self):
        self.f.cerrar()

    # -------- índice
    def _listar(self):
        items = []
        mc = nucleo.Minecraft(self.f, self.vanilla)
        pz = nucleo.Zomboid(self.f)
        hechos = set()
        for a in mc.listar():
            items.append(Item("Modelos 3D", f"[bloque/objeto] {a.nombre}", a.clave, "mc", {"asset": a}))
        for a in pz.listar():
            items.append(Item("Modelos 3D", f"[zomboid] {a.nombre}", a.clave, "pz", {"asset": a}))
            hechos.add(a.clave)
        for clave in sorted(self.f.archivos):
            try:
                if clave.endswith(".json") and ("geo" in clave or "models/entity" in clave):
                    if modelos.geometrias(modelos.leer_json(self.f.leer(clave))):
                        items.append(Item("Modelos 3D", f"[criatura] {clave}", clave, "geo"))
                elif clave.endswith(".bbmodel"):
                    items.append(Item("Modelos 3D", f"[blockbench] {clave}", clave, "bbmodel"))
                    hechos.add(clave)
                elif clave.endswith(".class"):
                    for metodo, raiz, _, _ in modelos.modelos_java(self.f.leer(clave)):
                        corto = clave.rsplit("/", 1)[-1][:-6]
                        real = self.f.archivos[clave].rsplit("/", 1)[-1].rsplit(os.sep, 1)[-1][:-6]
                        marca = " (no convertible)" if isinstance(raiz, str) else ""
                        items.append(Item("Modelos 3D", f"[java] {real or corto} · {metodo}{marca}", clave, "java",
                                          {"metodo": metodo}))
                elif clave.endswith(".pack"):
                    self._packs[clave] = datos = self.f.leer(clave)
                    for n, ini, fin, r in leer_pack(datos):
                        items.append(Item("Sprites", n, clave, "sprite", {"png": (ini, fin), "rect": r}))
            except Exception as e:
                self.avisos.append(f"{clave}: {e}")
            if clave not in hechos:
                items.append(Item(categoria_de(clave), self.f.archivos[clave] if self.f.zip else clave, clave))
        return items

    # -------- texturas
    def texturas(self):
        return sorted(c for c in self.f.archivos if c.endswith(".png"))

    def imagen(self, clave):
        return Image.open(io.BytesIO(self.f.leer(clave))).convert("RGBA")

    def adivinar_textura(self, item):
        base = item.clave.rsplit("/", 1)[-1].split(".")[0]
        if item.tipo == "java":
            base = base.split("$")[0]
        limpio = re.sub(r"(geo|model|renderer|entity)$", "", base.replace("_", "")) or base
        mejor, puntos = None, 0
        for c in self.texturas():
            n = c.rsplit("/", 1)[-1][:-4]
            m = n.replace("_", "")
            p = 100 if n == base else 90 if m == limpio else 0
            if not p and len(limpio) > 2 and (m.startswith(limpio) or limpio.startswith(m) and len(m) > 2):
                p = 50
            if p and "/entity" in c:
                p += 5
            if c.endswith(("_glowmask.png", "_e.png", "_n.png", "_s.png")):
                p -= 8
            if p > puntos:
                mejor, puntos = c, p
        return mejor

    # -------- abrir un elemento
    def malla(self, item, textura=None):
        """Malla 3D del elemento, o None si no es un modelo que se pueda dibujar."""
        if item.tipo == "mc":
            return nucleo.Minecraft(self.f, self.vanilla).cargar(item.extra["asset"])
        if item.tipo == "pz":
            a = item.extra["asset"]
            if textura:
                a = nucleo.Asset("zomboid", a.nombre, a.clave, {**a.extra, "textura": textura})
            m = nucleo.Zomboid(self.f).cargar(a)
            return m
        if item.tipo not in ("geo", "bbmodel", "java"):
            return None
        elegida = textura or (None if item.tipo == "bbmodel" else self.adivinar_textura(item))
        im = self.imagen(elegida) if elegida else None
        datos = self.f.leer(item.clave)
        if item.tipo == "geo":
            m = modelos.cargar_geo(modelos.leer_json(datos), im)
        elif item.tipo == "bbmodel":
            m = modelos.cargar_bbmodel(modelos.leer_json(datos), im)
        else:
            m = modelos.cargar_java(datos, item.extra["metodo"], im)
        if item.tipo != "bbmodel":
            if elegida:
                m.avisos.append(f"Textura usada: {elegida.rsplit('/', 1)[-1]} (podés cambiarla).")
            else:
                m.avisos.append("No adiviné la textura: usá 'Elegir textura'.")
        return m

    def datos(self, item):
        """Bytes originales (o el sprite recortado, como PNG)."""
        if item.tipo != "sprite":
            return self.f.leer(item.clave)
        salida = io.BytesIO()
        self.sprite(item).save(salida, "PNG")
        return salida.getvalue()

    def sprite(self, item):
        ini, fin = item.extra["png"]
        x, y, w, h, ox, oy, tx, ty = item.extra["rect"]
        hoja = Image.open(io.BytesIO(self._packs[item.clave][ini:fin])).convert("RGBA")
        lienzo = Image.new("RGBA", (max(tx, ox + w), max(ty, oy + h)), (0, 0, 0, 0))
        lienzo.paste(hoja.crop((x, y, x + w, y + h)), (ox, oy))
        return lienzo

    # -------- exportar
    def exportar(self, item, destino, escala=4.0, textura=None):
        """Convierte a algo que Roblox importe. Devuelve avisos."""
        if item.tipo in ("mc", "pz", "geo", "bbmodel", "java"):
            if item.tipo == "pz" and item.extra["asset"].extra["ext"] == ".fbx":
                a = item.extra["asset"]
                if textura:
                    a = nucleo.Asset("zomboid", a.nombre, a.clave, {**a.extra, "textura": textura})
                return nucleo.exportar_fbx(nucleo.Zomboid(self.f), a, os.path.join(destino, "modelos"))
            m = self.malla(item, textura)
            nombre = nucleo.nombre_seguro(re.sub(r"^\[[^\]]+\]\s*|\s+\((x|obj)\)$", "", item.nombre)
                                          .replace("assets/", ""))
            return nucleo.exportar_obj(m, os.path.join(destino, "modelos", nombre), nombre,
                                       1.0 if item.tipo == "pz" else escala)
        if item.tipo == "sprite":
            ruta = ruta_segura(destino, f"sprites/{item.nombre}.png")
        else:
            ruta = ruta_segura(destino, "originales/" + item.nombre)
        os.makedirs(os.path.dirname(ruta), exist_ok=True)
        with open(ruta, "wb") as f:
            f.write(self.datos(item))
        return []


RESERVADOS = {"con", "prn", "aux", "nul", *(f"com{i}" for i in range(10)), *(f"lpt{i}" for i in range(10))}


def ruta_segura(destino, relativa):
    """Evita que un mod escriba fuera de la carpeta elegida."""
    partes = []
    for p in re.split(r"[\\/]+", relativa):
        p = re.sub(r'[<>:"|?*\x00-\x1f]', "_", p).rstrip(" .")
        if not p or p in (".", ".."):
            continue
        if p.split(".")[0].lower() in RESERVADOS:
            p = "_" + p
        partes.append(p[:120])
    return os.path.join(destino, *partes)
