"""Recorre TODO lo que trae un mod y decide cómo ver y exportar cada cosa."""
import copy
import io
import os
import re
import struct

from PIL import Image

import animaciones
import esqueletos
import exportar
import formatos
import modelos
import nucleo
import zomboid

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


TIPOS_3D = ("mc", "geo", "bbmodel", "java", "pz", "pzanim")
ETIQUETAS_PZ = {"modelo": "zomboid", "ropa": "ropa", "viewpoint": "viewpoint", "malla": "malla 3D", "vehículo": "vehículo"}


class Mod:
    def __init__(self, ruta, vanilla=None, base_pz=None):
        self.ruta = ruta
        self.f = nucleo.Fuente(ruta)
        self.vanilla = vanilla
        self.pz = zomboid.Zomboid(self.f, base_pz)
        self.avisos = []
        self._packs = {}
        self.items = self._listar()

    def cerrar(self):
        self.f.cerrar()

    # -------- índice
    def _listar(self):
        items = []
        mc = nucleo.Minecraft(self.f, self.vanilla)
        hechos = set()
        for a in mc.listar():
            items.append(Item("Modelos 3D", f"[bloque/objeto] {a.nombre}", a.clave, "mc", {"asset": a}))
        try:
            objetos = self.pz.objetos()
        except Exception as e:
            objetos = []
            self.avisos.append(f"scripts de Zomboid: {e}")
        for o in objetos:
            items.append(Item("Modelos 3D", f"[{ETIQUETAS_PZ[o.etiqueta]}] {o.nombre}",
                              o.malla.clave if o.malla and o.malla.clave else "", "pz", {"objeto": o}))
            if o.malla and o.malla.clave:
                hechos.add(o.malla.clave)
        for clave in sorted(self.f.archivos):
            if re.search(r"(^|/)media/anims(_x)?/", clave) and clave.endswith((".x", ".fbx")):
                items.append(Item("Animaciones", f"[animación zomboid] {self.f.real(clave)}", clave, "pzanim"))
                hechos.add(clave)
        for clave in sorted(self.f.archivos):
            try:
                if clave.endswith(".json") and ("geo" in clave or "models/entity" in clave):
                    if modelos.geometrias(modelos.leer_json(self.f.leer(clave))):
                        items.append(Item("Modelos 3D", f"[criatura] {self.f.real(clave)}", clave, "geo"))
                        hechos.add(clave)
                elif clave.endswith(".bbmodel"):
                    items.append(Item("Modelos 3D", f"[blockbench] {self.f.real(clave)}", clave, "bbmodel"))
                    hechos.add(clave)
                elif clave.endswith(".class"):
                    for metodo, raiz, _, _ in modelos.modelos_java(self.f.leer(clave)):
                        real = self.f.real(clave).rsplit("/", 1)[-1][:-6]
                        marca = " (no convertible)" if isinstance(raiz, str) else ""
                        items.append(Item("Modelos 3D", f"[java] {real} · {metodo}{marca}", clave, "java",
                                          {"metodo": metodo}))
                elif clave.endswith(".pack"):
                    self._packs[clave] = datos = self.f.leer(clave)
                    for n, ini, fin, r in leer_pack(datos):
                        items.append(Item("Sprites", n, clave, "sprite", {"png": (ini, fin), "rect": r}))
            except Exception as e:
                self.avisos.append(f"{clave}: {e}")
            if clave not in hechos:
                items.append(Item(categoria_de(clave), self.f.real(clave), clave))
        return items

    # -------- texturas
    def texturas(self):
        return sorted(c for c in self.f.archivos if c.endswith((".png", ".jpg", ".jpeg", ".tga")))

    def imagen(self, clave):
        return Image.open(io.BytesIO(self.f.leer(clave))).convert("RGBA")

    def adivinar_textura(self, item):
        base = item.clave.rsplit("/", 1)[-1].split(".")[0]
        if item.tipo == "java":
            base = base.split("$")[0]
        limpio = re.sub(r"(geo|model|renderer|entity)$", "", base.replace("_", "")) or base
        mejor, puntos = None, 0
        for c in self.texturas():
            n = c.rsplit("/", 1)[-1].rsplit(".", 1)[0]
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
    def es_3d(self, item):
        return item.tipo in TIPOS_3D

    def z_arriba(self, item):
        if item.tipo == "pzanim":
            return False
        return item.tipo == "pz" and item.extra["objeto"].z_arriba

    def malla(self, item, textura=None):
        """Malla 3D del elemento. textura: clave de una imagen del mod, o una imagen PIL."""
        if item.tipo == "mc":
            return nucleo.Minecraft(self.f, self.vanilla).cargar(item.extra["asset"])
        imagen = textura if isinstance(textura, Image.Image) else None
        clave_tex = textura if isinstance(textura, str) else None
        if item.tipo == "pzanim":
            rig = self.rig(item)
            if rig is None:
                raise ValueError("No encontré un esqueleto en este archivo.")
            return malla_de_rig(rig)
        if item.tipo == "pz":
            o = item.extra["objeto"]
            m = self.pz.cargar(o, zomboid.Ref(clave=clave_tex) if clave_tex else None)
            return m.una_textura(imagen, "elegida") if imagen is not None else m
        if item.tipo not in TIPOS_3D:
            return None
        elegida = clave_tex or (None if item.tipo == "bbmodel" or imagen is not None else self.adivinar_textura(item))
        im = imagen or (self.imagen(elegida) if elegida else None)
        datos = self.f.leer(item.clave)
        if item.tipo == "geo":
            m = modelos.cargar_geo(modelos.leer_json(datos), im)
        elif item.tipo == "bbmodel":
            m = modelos.cargar_bbmodel(modelos.leer_json(datos), im)
        else:
            m = modelos.cargar_java(datos, item.extra["metodo"], im)
        if item.tipo != "bbmodel" and imagen is None:
            if elegida:
                m.avisos.append(f"Textura adivinada: {elegida.rsplit('/', 1)[-1]} (podés cambiarla).")
            else:
                m.avisos.append("No adiviné la textura: usá 'Elegir textura'.")
        return m

    def ocultas_iniciales(self, item, malla):
        if item.tipo == "pz" and item.extra["objeto"].etiqueta == "vehículo":
            return zomboid.variantes(list(malla.piezas()))
        return set()

    # -------- animaciones
    def animaciones_de(self, item):
        """[(clave del archivo, [animaciones])] que corresponden a una criatura."""
        if item.tipo == "bbmodel":
            datos = modelos.leer_json(self.f.leer(item.clave))
            a = animaciones.leer_bbmodel(datos)
            return [(item.clave, a)] if a else []
        if item.tipo != "geo":
            return []
        if not hasattr(self, "_anims"):
            self._anims = {}
            for c in self.f.archivos:
                if c.endswith(".json") and ("animation" in c or "/animations/" in c):
                    try:
                        a = animaciones.leer_bedrock(modelos.leer_json(self.f.leer(c)))
                    except Exception:
                        continue
                    if a:
                        self._anims[c] = a
        geo = modelos.leer_json(self.f.leer(item.clave))
        huesos = {h["name"] for _, _, _, hs in modelos.geometrias(geo) for h in hs}
        base = animaciones.nombre_base(item.clave)
        r = []
        for c, a in sorted(self._anims.items()):
            usados = {b for _, _, _, hs in a for b in hs}
            if animaciones.nombre_base(c) == base or (usados and len(usados & huesos) >= max(1, len(usados) * 0.8)
                                                       and len(usados & huesos) >= 2):
                r.append((c, a))
        return r

    def rig(self, item, malla=None, excluidas=(), textura=None):
        """Esqueleto con animaciones (sin escalar), o None si el elemento no tiene."""
        clave_cache = (id(item), tuple(sorted(excluidas)), id(textura) if not isinstance(textura, str) else textura)
        if not hasattr(self, "_rigs"):
            self._rigs = {}
        if clave_cache in self._rigs:
            return self._rigs[clave_cache]
        rig = None
        if item.tipo in ("geo", "bbmodel"):
            encontradas = self.animaciones_de(item)
            if encontradas:
                malla = malla or self.malla(item, textura)
                datos = modelos.leer_json(self.f.leer(item.clave))
                if item.tipo == "bbmodel":
                    rig = animaciones.rig_bbmodel(datos, malla, excluidas)
                else:
                    rig = animaciones.rig_geo(datos, malla, excluidas)
                vistas = set()
                for _, lista in encontradas:
                    nuevas = [a for a in lista if a[0] not in vistas]
                    vistas |= {a[0] for a in nuevas}
                    animaciones.animar(rig, nuevas)
        elif item.tipo in ("pz", "pzanim"):
            o = item.extra.get("objeto")
            ref = o.malla if o else zomboid.Ref(clave=item.clave)
            if ref:
                try:
                    datos = self.pz.leer(ref)
                    rig = esqueletos.rig_de(datos)
                except Exception:
                    rig = None
                if rig is not None and item.tipo == "pz" and not rig.animaciones:
                    rig = None
                if rig is not None:
                    self._texturas_rig(rig, item, o, textura)
                    if not rig.piel and not any(h.mallas for h in rig.huesos):
                        animaciones.esqueleto_visible(rig, Image.new("RGBA", (4, 4), (200, 200, 205, 255)))
        self._rigs[clave_cache] = rig
        return rig

    def _texturas_rig(self, rig, item, o, textura):
        """Las texturas de un rig de Zomboid: la elegida, la del script o la que pide el archivo."""
        imagen = None
        if isinstance(textura, Image.Image):
            imagen = textura
        elif isinstance(textura, str):
            imagen = self.imagen(textura)
        elif o is not None:
            ref = next((t for _, t in o.texturas if t), None)
            if ref is not None:
                imagen = formatos.imagen_de_bytes(self.pz.leer(ref))
        usadas = {p[2] for p in rig.piel}
        if imagen is not None:
            rig.piel = [(p, u, "textura", j, w) for p, u, _, j, w in rig.piel]
            rig.texturas = {k: v for k, v in rig.texturas.items() if k == "hueso"}
            rig.texturas["textura"] = imagen
            return
        for k in usadas:
            if rig.texturas.get(k) is not None:
                continue
            pedido = rig.pedidos.get(k, "")
            r = self.pz.buscar_textura(pedido.replace("\\", "/").rsplit("/", 1)[-1]) if pedido else None
            rig.texturas[k] = formatos.imagen_de_bytes(self.pz.leer(r)) if r else None

    def componentes(self, item, textura=None):
        """[(rol, texto, clave o ruta o None)] de lo que forma el elemento."""
        if item.tipo == "pz":
            r = []
            for rol, texto, ref in item.extra["objeto"].componentes:
                r.append((rol, texto, (ref.clave or ref.ruta) if ref else None))
            if item.extra["objeto"].nota:
                r.append(("Nota", item.extra["objeto"].nota, None))
            rig = self.rig(item, textura=textura)
            if rig is not None:
                r.append(("Esqueleto", f"{len(rig.huesos)} huesos", None))
                for nombre, tiempos, _ in rig.animaciones:
                    r.append(("Animación", f"{nombre} ({tiempos[-1]:.2f} s)", None))
            return r
        r = [("Archivo", self.f.real(item.clave) if item.clave else item.nombre, item.clave or None)]
        if item.tipo == "pzanim":
            rig = self.rig(item)
            if rig is not None:
                r.append(("Esqueleto", f"{len(rig.huesos)} huesos", None))
                for nombre, tiempos, _ in rig.animaciones:
                    r.append(("Animación", f"{nombre} ({tiempos[-1]:.2f} s)", None))
            return r
        if item.tipo in ("geo", "java"):
            t = textura if isinstance(textura, str) else self.adivinar_textura(item)
            if t:
                r.append(("Textura", self.f.real(t), t))
        elif item.tipo == "mc":
            for k in self.malla(item).texturas:
                r.append(("Textura", k, None))
        try:
            for clave, lista in self.animaciones_de(item):
                if item.tipo != "bbmodel":
                    r.append(("Animaciones", self.f.real(clave), clave))
                for nombre, dur, bucle, _ in lista:
                    r.append(("Animación", f"{nombre.split('.')[-1]} ({dur:.2f} s{', en bucle' if bucle else ''})", None))
        except Exception as e:
            r.append(("Animaciones", f"no se pudieron leer: {e}", None))
        return r

    def texturas_de(self, item):
        """Texturas que el propio mod propone para este elemento (variantes de ropa, etc.)."""
        if item.tipo != "pz":
            return []
        return [(t, ref.clave or ref.ruta) for t, ref in item.extra["objeto"].texturas if ref]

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
    def nombre_limpio(self, item):
        n = re.sub(r"^\[[^\]]+\]\s*", "", item.nombre).replace("assets/", "")
        return nucleo.nombre_seguro(n.rsplit("/", 1)[-1] if item.tipo == "pz" else n)

    def exportar(self, item, destino, studs_bloque=4.0, studs_metro=1 / zomboid.METROS_POR_STUD,
                 textura=None, excluidas=None, girar=False, formato="glb"):
        """Convierte a algo que Roblox importe. Devuelve avisos."""
        if item.tipo in TIPOS_3D:
            m = self.malla(item, textura)
            if excluidas is None:
                excluidas = self.ocultas_iniciales(item, m)
            carpeta = os.path.join(destino, "modelos")
            numero = exportar.siguiente_numero(carpeta)
            if item.tipo == "pz":
                escala = studs_metro * item.extra["objeto"].escala
            elif item.tipo == "pzanim":
                escala = studs_metro
            else:
                escala = studs_bloque
            z = self.z_arriba(item) != bool(girar)
            rig = self.rig(item, m, excluidas or (), textura)
            if rig is not None:
                rig = copy.deepcopy(rig)
                rig.escalar(escala)
            avisos = exportar.exportar(m, carpeta, numero, escala, z, pixelado=item.tipo not in ("pz", "pzanim"),
                                       excluidas=excluidas, formato=formato, rig=rig)
            return [f"{numero}.glb ({item.nombre}): {a}" for a in avisos]
        if item.tipo == "sprite":
            ruta = ruta_segura(destino, f"sprites/{item.nombre}.png")
        else:
            ruta = ruta_segura(destino, "originales/" + item.nombre)
        os.makedirs(os.path.dirname(ruta), exist_ok=True)
        with open(ruta, "wb") as f:
            f.write(self.datos(item))
        return []

def malla_de_rig(rig):
    """Malla quieta (en reposo) de un rig, para la vista previa y el conteo de piezas."""
    m = nucleo.Malla()
    for p, u, t, _, _, pz in animaciones.esquinas(rig):
        m.agregar(p, u, t, pz)
    m.texturas = dict(rig.texturas)
    return m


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
