"""Lectura de mods de Minecraft y Project Zomboid y exportación a OBJ."""
import io
import json
import math
import os
import re
import shutil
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

    def leer(self, clave):
        real = self.archivos[clave.lower()]
        if self.zip:
            return self.zip.read(real)
        with open(real, "rb") as f:
            return f.read()


class Malla:
    def __init__(self):
        self.caras = []  # (vertices, uvs con v hacia abajo, textura[, pieza])
        self.texturas = {}  # nombre -> imagen RGBA
        self.avisos = []

    def triangulos(self):
        return sum(len(c[0]) - 2 for c in self.caras)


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


# ---------------------------------------------------------------- Project Zomboid
EXT_PZ = (".x", ".fbx", ".obj")


class Zomboid:
    def __init__(self, fuente):
        self.f = fuente

    def _scripts(self):
        """Lee los bloques 'model' de media/scripts: qué textura usa cada malla."""
        info = {}
        for clave in self.f.archivos:
            if "media/scripts/" not in clave or not clave.endswith(".txt"):
                continue
            texto = self.f.leer(clave).decode("utf-8", "ignore")
            texto = re.sub(r"/\*.*?\*/", "", texto, flags=re.S)
            for m in re.finditer(r"\bmodel\s+[\w.\-]+\s*\{([^{}]*(?:\{[^{}]*\}[^{}]*)*)\}", texto):
                props = dict(re.findall(r"^\s*(\w+)\s*=\s*([^,\r\n]+)", m.group(1), re.M))
                props = {k.lower(): v.strip() for k, v in props.items()}
                if "mesh" in props:
                    malla = props["mesh"].split("|")[0].replace("\\", "/").lower()
                    info.setdefault(malla, props.get("texture", "").replace("\\", "/"))
        return info

    def _png(self, nombre):
        if not nombre:
            return None
        objetivo = "textures/" + nombre.lower() + ".png"
        for clave in self.f.archivos:
            if clave.endswith("/" + objetivo) or clave == objetivo:
                return clave
        return None

    def listar(self):
        info, lista = self._scripts(), []
        for clave in sorted(self.f.archivos):
            ext = os.path.splitext(clave)[1]
            if ext not in EXT_PZ or "models" not in clave:
                continue
            rel = re.sub(r"^.*?models(_x)?/", "", clave)
            rel = os.path.splitext(rel)[0]
            textura = self._png(info.get(rel, "")) or self._png(os.path.basename(rel))
            lista.append(Asset("zomboid", f"{rel}  ({ext[1:]})", clave, {"textura": textura, "ext": ext}))
        return lista

    def textura(self, asset):
        t = asset.extra.get("textura")
        return Image.open(io.BytesIO(self.f.leer(t))).convert("RGBA") if t else None

    def cargar(self, asset):
        """Devuelve la malla de un .x u .obj; los .fbx se copian sin abrir."""
        ext = asset.extra["ext"]
        if ext == ".fbx":
            return None
        texto = self.f.leer(asset.clave)
        if ext == ".x" and texto[8:12] != b"txt ":
            raise ValueError("Este .x está en formato binario o comprimido y todavía no se puede leer.")
        texto = texto.decode("utf-8", "ignore")
        malla = Malla()
        im = self.textura(asset)
        if im is None:
            im = Image.new("RGBA", (16, 16), (180, 180, 180, 255))
            malla.avisos.append("No encontré la textura; sale en gris.")
        malla.texturas["pz"] = im
        (leer_x if ext == ".x" else leer_obj)(texto, malla)
        return malla


def leer_obj(texto, malla):
    v, vt = [], []
    for linea in texto.splitlines():
        p = linea.split()
        if not p:
            continue
        if p[0] == "v":
            v.append(tuple(map(float, p[1:4])))
        elif p[0] == "vt":
            vt.append((float(p[1]), 1 - float(p[2])))
        elif p[0] == "f":
            verts, uvs = [], []
            for punta in p[1:]:
                campos = punta.split("/")
                i = int(campos[0])
                verts.append(v[i - 1 if i > 0 else i])
                if len(campos) > 1 and campos[1]:
                    j = int(campos[1])
                    uvs.append(vt[j - 1 if j > 0 else j])
                else:
                    uvs.append((0, 0))
            malla.caras.append((verts, uvs, "pz"))


# Lector de DirectX .x en texto
def _arbol_x(texto):
    texto = re.sub(r"(//|#)[^\n]*", "", texto[16:])
    fichas = iter(re.findall(r'"[^"]*"|<[^>]*>|[{}]|[^\s{};,"<>]+', texto))

    def bloque():
        hijos, datos, previas = [], [], []
        for f in fichas:
            if f == "{":
                # Las dos últimas fichas pueden ser "Tipo Nombre".
                if len(previas) >= 2 and not _es_numero(previas[-2]):
                    tipo = previas[-2]
                    datos.extend(previas[:-2])
                else:
                    tipo = previas[-1] if previas else ""
                    datos.extend(previas[:-1])
                previas = []
                hijos.append((tipo, bloque()))
            elif f == "}":
                break
            else:
                previas.append(f)
        datos.extend(previas)
        return datos, hijos

    return bloque()


def _es_numero(s):
    try:
        float(s)
        return True
    except ValueError:
        return False


def _mat_mul(a, b):
    return [sum(a[f * 4 + k] * b[k * 4 + c] for k in range(4)) for f in range(4) for c in range(4)]


IDENTIDAD = [1.0 if i % 5 == 0 else 0.0 for i in range(16)]


def leer_x(texto, malla):
    def recorrer(nodo, matriz):
        for tipo, (datos, hijos) in nodo[1]:
            if tipo == "template":
                continue
            if tipo == "Frame":
                m = matriz
                for t2, (d2, _) in hijos:
                    if t2 == "FrameTransformMatrix":
                        m = _mat_mul([float(x) for x in d2[:16]], matriz)
                recorrer((datos, hijos), m)
            elif tipo == "Mesh":
                _malla_x(datos, hijos, matriz, malla)

    recorrer(_arbol_x(texto), IDENTIDAD)


def _malla_x(datos, hijos, m, malla):
    it = iter(datos)
    n = int(float(next(it)))
    verts = []
    for _ in range(n):
        x, y, z = float(next(it)), float(next(it)), float(next(it))
        p = [x * m[0 + c] + y * m[4 + c] + z * m[8 + c] + m[12 + c] for c in range(3)]
        verts.append((p[0], p[1], -p[2]))  # DirectX es zurdo: se invierte Z
    uvs = [(0.0, 0.0)] * n
    for tipo, (d, _) in hijos:
        if tipo == "MeshTextureCoords":
            nums = [float(x) for x in d[1:]]
            uvs = [(nums[i * 2], nums[i * 2 + 1]) for i in range(int(float(d[0])))]
    for _ in range(int(float(next(it)))):
        k = int(float(next(it)))
        idx = [int(float(next(it))) for _ in range(k)][::-1]
        malla.caras.append(([verts[i] for i in idx], [uvs[i] for i in idx], "pz"))


# ---------------------------------------------------------------- Exportación
def nombre_seguro(texto):
    return re.sub(r"[^A-Za-z0-9_\-]+", "_", texto).strip("_")[:60] or "modelo"


def _atlas(malla):
    """Junta las texturas en una sola imagen (Roblox usa una textura por MeshPart)."""
    nombres = sorted(malla.texturas)
    if len(nombres) == 1:
        im = malla.texturas[nombres[0]]
        lado = max(im.size)
        if lado < 256:
            f = 256 // lado
            im = im.resize((im.width * f, im.height * f), Image.NEAREST)
        return im, {nombres[0]: (0, 0, 1, 1)}
    columnas = math.ceil(math.sqrt(len(nombres)))
    filas = math.ceil(len(nombres) / columnas)
    celda = min(max(max(i.size) for i in malla.texturas.values()), 1024 // columnas)
    celda = celda * max(1, min(256, 1024 // columnas) // celda)
    hoja = Image.new("RGBA", (columnas * celda, filas * celda), (0, 0, 0, 0))
    zonas = {}
    for i, n in enumerate(nombres):
        x, y = i % columnas * celda, i // columnas * celda
        hoja.paste(malla.texturas[n].resize((celda, celda), Image.NEAREST), (x, y))
        zonas[n] = (x / hoja.width, y / hoja.height, celda / hoja.width, celda / hoja.height)
    return hoja, zonas


def exportar_obj(malla, carpeta, nombre, escala=1.0):
    if not malla.caras:
        raise ValueError("El modelo no tiene geometría.")
    os.makedirs(carpeta, exist_ok=True)
    nombre = nombre_seguro(nombre)
    hoja, zonas = _atlas(malla)
    hoja.save(os.path.join(carpeta, nombre + ".png"))
    obj = [f"mtllib {nombre}.mtl"]
    n, actual = 1, None
    # Cada pieza (cabeza, brazo, etc.) va como objeto aparte para poder animarla en Roblox.
    for verts, uvs, tex, *pieza in sorted(malla.caras, key=lambda c: c[3] if len(c) > 3 else ""):
        parte = nombre_seguro(pieza[0]) if pieza else nombre
        if parte != actual:
            actual = parte
            obj += [f"o {parte}", f"usemtl {nombre}"]
        zx, zy, zw, zh = zonas[tex]
        for x, y, z in verts:
            obj.append(f"v {x * escala:.5f} {y * escala:.5f} {z * escala:.5f}")
        for u, v in uvs:
            obj.append(f"vt {zx + u * zw:.6f} {1 - (zy + v * zh):.6f}")
        obj.append("f " + " ".join(f"{i}/{i}" for i in range(n, n + len(verts))))
        n += len(verts)
    with open(os.path.join(carpeta, nombre + ".obj"), "w") as f:
        f.write("\n".join(obj) + "\n")
    with open(os.path.join(carpeta, nombre + ".mtl"), "w") as f:
        f.write(f"newmtl {nombre}\nKd 1 1 1\nmap_Kd {nombre}.png\n")
    avisos = list(dict.fromkeys(malla.avisos))
    if malla.triangulos() > LIMITE_TRIANGULOS:
        avisos.append(f"Tiene {malla.triangulos()} triángulos; Roblox admite {LIMITE_TRIANGULOS} por malla.")
    return avisos


def exportar_fbx(zomboid, asset, carpeta):
    os.makedirs(carpeta, exist_ok=True)
    nombre = nombre_seguro(asset.nombre.rsplit("  (", 1)[0])
    with open(os.path.join(carpeta, nombre + ".fbx"), "wb") as f:
        f.write(zomboid.f.leer(asset.clave))
    im = zomboid.textura(asset)
    if im:
        im.save(os.path.join(carpeta, nombre + ".png"))
        return []
    return ["No encontré la textura de este FBX; buscala en media/textures."]
