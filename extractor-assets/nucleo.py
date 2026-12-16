"""Lectura de mods de Minecraft y Project Zomboid y exportación a OBJ."""
import io
import json
import math
import os
import re
import zipfile

from PIL import Image

LIMITE_TRIANGULOS = 20000


# ---------------------------------------------------------------- Fuente de archivos
class Fuente:
    """Un mod: puede ser un .jar/.zip o una carpeta."""

    def __init__(self, ruta):
        self.ruta = ruta
        self.zip = None
        self.archivos = {}  # clave en minúsculas -> nombre real
        if os.path.isdir(ruta):
            for base, _, nombres in os.walk(ruta):
                for n in nombres:
                    completo = os.path.join(base, n)
                    rel = os.path.relpath(completo, ruta).replace(os.sep, "/")
                    self.archivos[rel.lower()] = completo
        else:
            self.zip = zipfile.ZipFile(ruta)
            for n in self.zip.namelist():
                if not n.endswith("/"):
                    self.archivos[n.lower()] = n

    def cerrar(self):
        if self.zip:
            self.zip.close()

    def real(self, clave):
        """Ruta con mayúsculas originales, relativa al mod."""
        r = self.archivos.get(clave.lower(), clave)
        return r if self.zip else os.path.relpath(r, self.ruta).replace(os.sep, "/")

    def leer(self, clave):
        real = self.archivos[clave.lower()]
        if self.zip:
            return self.zip.read(real)
        with open(real, "rb") as f:
            return f.read()


class Malla:
    """Triángulos agrupados por pieza y textura.

    - caras: lista de polígonos sueltos (vértices, uvs, textura, pieza), la usan los lectores de Minecraft.
    - bloques: arreglos de numpy (pos[n,3,3], uv[n,3,2], textura, pieza), los usan los lectores 3D.
    Las uv van con v hacia abajo (0 = borde de arriba de la imagen).
    """

    def __init__(self):
        self.caras = []
        self.bloques = []
        self.texturas = {}  # clave -> imagen RGBA (o None si falta resolverla)
        self.pedidos = {}  # clave -> nombre de archivo que pide el modelo
        self.avisos = []
        self.metros_por_unidad = None

    def agregar(self, pos, uv, textura, pieza):
        import numpy as np
        pos = np.asarray(pos, dtype=np.float64).reshape(-1, 3, 3)
        if len(pos):
            self.bloques.append((pos, np.asarray(uv, dtype=np.float64).reshape(-1, 3, 2), textura, str(pieza)))

    def pedir_textura(self, clave, archivo, imagen):
        if clave not in self.texturas or self.texturas[clave] is None:
            self.texturas[clave] = imagen
        if archivo and not self.pedidos.get(clave):
            self.pedidos[clave] = archivo

    def triangulos(self):
        return sum(len(c[0]) - 2 for c in self.caras) + sum(len(b[0]) for b in self.bloques)

    def todo(self):
        """Une todo en bloques de triángulos: [(pos, uv, textura, pieza)]."""
        import numpy as np
        grupos = {}
        for verts, uvs, tex, *pieza in self.caras:
            p = pieza[0] if pieza else "modelo"
            for k in range(1, len(verts) - 1):
                g = grupos.setdefault((tex, p), ([], []))
                g[0].append((verts[0], verts[k], verts[k + 1]))
                g[1].append((uvs[0], uvs[k], uvs[k + 1]))
        r = [(np.array(v, dtype=np.float64), np.array(u, dtype=np.float64), t, p) for (t, p), (v, u) in grupos.items()]
        return r + list(self.bloques)

    def piezas(self):
        cuenta = {}
        for pos, _, _, p in self.todo():
            cuenta[p] = cuenta.get(p, 0) + len(pos)
        return cuenta

    def sin(self, excluidas):
        """Copia sin las piezas indicadas."""
        m = Malla()
        m.texturas, m.pedidos, m.avisos, m.metros_por_unidad = self.texturas, self.pedidos, self.avisos, self.metros_por_unidad
        m.bloques = [b for b in self.todo() if b[3] not in excluidas]
        return m

    def una_textura(self, imagen, clave="textura"):
        """Pone la misma textura en todo el modelo (lo que hace Zomboid con 'texture =')."""
        m = Malla()
        m.avisos, m.metros_por_unidad = self.avisos, self.metros_por_unidad
        m.texturas = {clave: imagen}
        m.bloques = [(p, u, clave, pz) for p, u, _, pz in self.todo()]
        return m

    def por_pieza(self, mapa):
        """mapa: pieza -> (clave, imagen). Las piezas sin entrada conservan su textura."""
        m = Malla()
        m.avisos, m.metros_por_unidad = self.avisos, self.metros_por_unidad
        for p, u, t, pz in self.todo():
            if pz in mapa:
                clave, im = mapa[pz]
                m.texturas[clave] = im
                m.bloques.append((p, u, clave, pz))
            else:
                m.texturas[t] = self.texturas.get(t)
                m.bloques.append((p, u, t, pz))
        return m

    def caja(self):
        import numpy as np
        pts = np.concatenate([b[0].reshape(-1, 3) for b in self.todo()])
        return pts.min(axis=0), pts.max(axis=0)


class Asset:
    def __init__(self, juego, nombre, clave, extra=None):
        self.juego, self.nombre, self.clave = juego, nombre, clave
        self.extra = extra or {}


def falta_textura():
    im = Image.new("RGBA", (16, 16), (255, 0, 255, 255))
    for x in range(16):
        for y in range(16):
            if (x < 8) != (y < 8):
                im.putpixel((x, y), (0, 0, 0, 255))
    return im


# ---------------------------------------------------------------- Minecraft
def _caras_cubo(mapa):
    return {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16],
                          "faces": {d: {"texture": t} for d, t in mapa.items()}}]}


_LADOS = ("north", "south", "east", "west")
# Modelos base de Minecraft que los mods usan como "parent" (no vienen en el .jar del mod).
BASICOS = {
    "block/cube": _caras_cubo({d: "#" + d for d in _LADOS + ("up", "down")}),
    "block/cube_all": _caras_cubo({d: "#all" for d in _LADOS + ("up", "down")}),
    "block/cube_column": _caras_cubo({**{d: "#side" for d in _LADOS}, "up": "#end", "down": "#end"}),
    "block/cube_bottom_top": _caras_cubo({**{d: "#side" for d in _LADOS}, "up": "#top", "down": "#bottom"}),
    "block/orientable": _caras_cubo({"north": "#front", "south": "#side", "east": "#side",
                                     "west": "#side", "up": "#top", "down": "#top"}),
}


def _partir_id(ref, ns_defecto="minecraft"):
    return tuple(ref.split(":", 1)) if ":" in ref else (ns_defecto, ref)


class Minecraft:
    def __init__(self, fuente, vanilla=None):
        self.f = fuente
        self.vanilla = vanilla  # opcional: client .jar de Minecraft

    def listar(self):
        lista = []
        for clave in sorted(self.f.archivos):
            m = re.match(r"(?:.*/)?assets/([^/]+)/models/((?:block|item)/.+)\.json$", clave)
            if not m:
                continue
            try:
                datos = json.loads(self.f.leer(clave).decode("utf-8-sig"))
            except Exception:
                continue
            # Solo modelos con geometría propia o heredada de otro modelo del mod.
            if self._resolver(datos, m.group(1))[0]:
                lista.append(Asset("minecraft", f"{m.group(1)}:{m.group(2)}", clave, {"ns": m.group(1)}))
        return lista

    def _buscar(self, ruta):
        for fuente in (self.f, self.vanilla):
            if fuente and ruta.lower() in fuente.archivos:
                return fuente.leer(ruta)
        return None

    def _resolver(self, datos, ns):
        """Sigue la cadena de 'parent' y junta elementos y texturas."""
        texturas, elementos, vistos = {}, None, set()
        while datos is not None:
            for k, v in datos.get("textures", {}).items():
                if isinstance(v, dict):
                    v = v.get("sprite", "")
                texturas.setdefault(k, v)
            if elementos is None and datos.get("elements"):
                elementos = datos["elements"]
            padre = datos.get("parent")
            if not padre or elementos is not None and not padre:
                break
            pns, pruta = _partir_id(padre)
            if (pns, pruta) in vistos:
                break
            vistos.add((pns, pruta))
            crudo = self._buscar(f"assets/{pns}/models/{pruta}.json")
            if crudo:
                datos = json.loads(crudo.decode("utf-8-sig"))
            elif pns == "minecraft":
                datos = BASICOS.get(pruta)
            else:
                datos = None
        return elementos, texturas

    def _textura(self, ref, texturas, ns, malla):
        vistos = set()
        while ref.startswith("#") and ref not in vistos:
            vistos.add(ref)
            ref = texturas.get(ref[1:], "")
        if not ref or ref.startswith("#"):
            nombre = "sin_textura"
            malla.texturas.setdefault(nombre, falta_textura())
            return nombre
        tns, truta = _partir_id(ref)
        nombre = f"{tns}:{truta}"
        if nombre not in malla.texturas:
            ruta = f"assets/{tns}/textures/{truta}.png"
            crudo = self._buscar(ruta)
            if crudo:
                im = Image.open(io.BytesIO(crudo)).convert("RGBA")
                # Textura animada: se usa solo el primer cuadro.
                animada = self._buscar(ruta + ".mcmeta") is not None
                if animada and im.height > im.width:
                    im = im.crop((0, 0, im.width, im.width))
            else:
                im = falta_textura()
                malla.avisos.append(f"Falta la textura {nombre} (se ve rosa y negro).")
            if tns == "minecraft":
                malla.avisos.append(f"{nombre} es una textura de Mojang: no la subas a Roblox.")
            malla.texturas[nombre] = im
        return nombre

    def cargar(self, asset):
        datos = json.loads(self.f.leer(asset.clave).decode("utf-8-sig"))
        ns = asset.extra["ns"]
        elementos, texturas = self._resolver(datos, ns)
        malla = Malla()
        for el in elementos or []:
            self._cubo(el, texturas, ns, malla)
        if any("tintindex" in f for el in elementos or [] for f in el.get("faces", {}).values()):
            malla.avisos.append("Hay caras que el juego tiñe de color; acá salen con la textura original.")
        return malla

    def _cubo(self, el, texturas, ns, malla):
        x1, y1, z1 = el["from"]
        x2, y2, z2 = el["to"]
        # Orden de cada cara: arriba-izq, abajo-izq, abajo-der, arriba-der (vista de frente).
        caras = {
            "north": [(x2, y2, z1), (x2, y1, z1), (x1, y1, z1), (x1, y2, z1)],
            "south": [(x1, y2, z2), (x1, y1, z2), (x2, y1, z2), (x2, y2, z2)],
            "west": [(x1, y2, z1), (x1, y1, z1), (x1, y1, z2), (x1, y2, z2)],
            "east": [(x2, y2, z2), (x2, y1, z2), (x2, y1, z1), (x2, y2, z1)],
            "up": [(x1, y2, z1), (x1, y2, z2), (x2, y2, z2), (x2, y2, z1)],
            "down": [(x1, y1, z2), (x1, y1, z1), (x2, y1, z1), (x2, y1, z2)],
        }
        uv_defecto = {
            "north": (16 - x2, 16 - y2, 16 - x1, 16 - y1),
            "south": (x1, 16 - y2, x2, 16 - y1),
            "west": (z1, 16 - y2, z2, 16 - y1),
            "east": (16 - z2, 16 - y2, 16 - z1, 16 - y1),
            "up": (x1, z1, x2, z2),
            "down": (x1, 16 - z2, x2, 16 - z1),
        }
        for direccion, cara in el.get("faces", {}).items():
            if direccion not in caras:
                continue
            u1, v1, u2, v2 = [c / 16 for c in cara.get("uv", uv_defecto[direccion])]
            uvs = [(u1, v1), (u1, v2), (u2, v2), (u2, v1)]
            giro = int(cara.get("rotation", 0)) // 90 % 4
            uvs = [uvs[(i + giro) % 4] for i in range(4)]
            verts = [self._rotar(p, el.get("rotation")) for p in caras[direccion]]
            tex = self._textura(cara.get("texture", ""), texturas, ns, malla)
            # 16 unidades = 1 bloque, centrado en X y Z, apoyado en el piso.
            malla.caras.append(([((x - 8) / 16, y / 16, (z - 8) / 16) for x, y, z in verts], uvs, tex))

    @staticmethod
    def _rotar(p, rot):
        if not rot or not rot.get("angle"):
            return p
        o = rot.get("origin", [8, 8, 8])
        a = math.radians(rot["angle"])
        eje = "xyz".index(rot.get("axis", "y"))
        i, j = [(1, 2), (2, 0), (0, 1)][eje]
        v = [p[k] - o[k] for k in range(3)]
        vi, vj = v[i], v[j]
        v[i] = vi * math.cos(a) - vj * math.sin(a)
        v[j] = vi * math.sin(a) + vj * math.cos(a)
        if rot.get("rescale"):
            esc = 1 / math.cos(a)
            v[i] *= esc
            v[j] *= esc
        return tuple(v[k] + o[k] for k in range(3))


# ---------------------------------------------------------------- Exportación
def nombre_seguro(texto):
    return re.sub(r"[^A-Za-z0-9_\-]+", "_", texto).strip("_")[:60] or "modelo"


