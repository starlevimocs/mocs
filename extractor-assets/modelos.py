"""Mobs y criaturas: GeckoLib/Bedrock, Blockbench y modelos escritos en Java."""
import base64
import io
import json
import math
import struct

from PIL import Image

from nucleo import Malla, falta_textura


# ------------------------------------------------------------ Cubos con UV de caja
def rotar(p, ang):
    """Rota en radianes, primero X, después Y, después Z."""
    x, y, z = p
    ax, ay, az = ang
    y, z = y * math.cos(ax) - z * math.sin(ax), y * math.sin(ax) + z * math.cos(ax)
    x, z = x * math.cos(ay) + z * math.sin(ay), -x * math.sin(ay) + z * math.cos(ay)
    x, y = x * math.cos(az) - y * math.sin(az), x * math.sin(az) + y * math.cos(az)
    return (x, y, z)


def uv_caja(u, v, dx, dy, dz, espejo=False):
    dx, dy, dz = math.floor(dx), math.floor(dy), math.floor(dz)
    r = {"east": [u, v + dz, u + dz, v + dz + dy],
         "north": [u + dz, v + dz, u + dz + dx, v + dz + dy],
         "west": [u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy],
         "south": [u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy],
         "up": [u + dz + dx, v + dz, u + dz, v],
         "down": [u + dz + 2 * dx, v, u + dz + dx, v + dz]}
    if espejo:
        r["east"], r["west"] = r["west"], r["east"]
        r = {k: [c[2], c[1], c[0], c[3]] for k, c in r.items()}
    return r


def caja(malla, desde, hasta, uvs, ancho, alto, transformar, pieza, textura="t"):
    """desde/hasta en píxeles (16 = 1 bloque); uvs en píxeles de textura."""
    x1, y1, z1 = desde
    x2, y2, z2 = hasta
    caras = {
        "north": [(x2, y2, z1), (x2, y1, z1), (x1, y1, z1), (x1, y2, z1)],
        "south": [(x1, y2, z2), (x1, y1, z2), (x2, y1, z2), (x2, y2, z2)],
        "west": [(x1, y2, z1), (x1, y1, z1), (x1, y1, z2), (x1, y2, z2)],
        "east": [(x2, y2, z2), (x2, y1, z2), (x2, y1, z1), (x2, y2, z1)],
        "up": [(x1, y2, z1), (x1, y2, z2), (x2, y2, z2), (x2, y2, z1)],
        "down": [(x1, y1, z2), (x1, y1, z1), (x2, y1, z1), (x2, y1, z2)],
    }
    for nombre, uv in uvs.items():
        verts = caras[nombre]
        # Las caras de ancho cero (alas, planos) no se exportan.
        if len(set(verts)) < 4:
            continue
        u1, v1, u2, v2 = uv[0] / ancho, uv[1] / alto, uv[2] / ancho, uv[3] / alto
        malla.caras.append(([tuple(c / 16 for c in transformar(p)) for p in verts],
                            [(u1, v1), (u1, v2), (u2, v2), (u2, v1)], textura, pieza))


def _girar_en(p, pivote, ang):
    r = rotar([p[i] - pivote[i] for i in range(3)], ang)
    return tuple(r[i] + pivote[i] for i in range(3))


# ------------------------------------------------------------ GeckoLib / Bedrock
def geometrias(datos):
    """Devuelve [(nombre, ancho, alto, huesos)] de un JSON de geometría."""
    if "minecraft:geometry" in datos:
        return [(g["description"].get("identifier", "geometria"),
                 g["description"].get("texture_width", 64), g["description"].get("texture_height", 64),
                 g.get("bones", [])) for g in datos["minecraft:geometry"]]
    return [(k, g.get("texturewidth", 64), g.get("textureheight", 64), g.get("bones", []))
            for k, g in datos.items() if k.startswith("geometry.") and isinstance(g, dict)]


def cargar_geo(datos, textura):
    malla = Malla()
    malla.texturas["t"] = textura or falta_textura()
    for _, ancho, alto, huesos in geometrias(datos):
        por_nombre = {h["name"]: h for h in huesos}
        for h in huesos:
            cadena, actual, vistos = [], h, set()
            while actual and actual["name"] not in vistos:
                vistos.add(actual["name"])
                rot = actual.get("rotation") or actual.get("bind_pose_rotation")
                if rot:
                    px, py, pz = actual.get("pivot", [0, 0, 0])
                    cadena.append(((-px, py, pz), [math.radians(-rot[0]), math.radians(-rot[1]), math.radians(rot[2])]))
                actual = por_nombre.get(actual.get("parent"))
            if h.get("poly_mesh"):
                malla.avisos.append("Hay piezas tipo poly_mesh que todavía no se leen.")
            for c in h.get("cubes", []):
                ox, oy, oz = c.get("origin", [0, 0, 0])
                dx, dy, dz = c.get("size", [0, 0, 0])
                inf = c.get("inflate", h.get("inflate", 0))
                propia = []
                if c.get("rotation"):
                    px, py, pz = c.get("pivot", [0, 0, 0])
                    r = c["rotation"]
                    propia = [((-px, py, pz), [math.radians(-r[0]), math.radians(-r[1]), math.radians(r[2])])]
                uv = c.get("uv", [0, 0])
                if isinstance(uv, list):
                    uvs = uv_caja(uv[0], uv[1], dx, dy, dz, c.get("mirror", h.get("mirror", False)))
                else:
                    uvs = {}
                    for cara, d in uv.items():
                        u, v = d["uv"]
                        w, t = d.get("uv_size", [0, 0])
                        if cara in ("up", "down"):
                            uvs[cara] = [u + w, v + t, u, v]
                        else:
                            uvs[cara] = [u, v, u + w, v + t]

                def tr(p, transformaciones=propia + cadena):
                    for pivote, ang in transformaciones:
                        p = _girar_en(p, pivote, ang)
                    return p

                caja(malla, (-ox - dx - inf, oy - inf, oz - inf), (-ox + inf, oy + dy + inf, oz + dz + inf),
                     uvs, ancho, alto, tr, h["name"])
    return malla


# ------------------------------------------------------------ Blockbench (.bbmodel)
def cargar_bbmodel(datos, textura=None):
    malla = Malla()
    res = datos.get("resolution", {"width": 16, "height": 16})
    medidas = []
    for i, t in enumerate(datos.get("textures", [])):
        fuente = t.get("source", "")
        if textura is None and fuente.startswith("data:"):
            malla.texturas[str(i)] = Image.open(io.BytesIO(base64.b64decode(fuente.split(",", 1)[1]))).convert("RGBA")
        medidas.append((t.get("uv_width") or res["width"], t.get("uv_height") or res["height"]))
    cadenas, piezas = {}, {}
    grupos = {g["uuid"]: g for g in datos.get("groups", []) if "uuid" in g}

    def recorrer(nodos, cadena, pieza):
        for n in nodos:
            if isinstance(n, str):
                cadenas[n], piezas[n] = cadena, pieza
                continue
            g = {**grupos.get(n.get("uuid"), {}), **n}
            propia = cadena
            if any(g.get("rotation", [0, 0, 0])):
                propia = [(g.get("origin", [0, 0, 0]), [math.radians(a) for a in g["rotation"]])] + cadena
            recorrer(g.get("children", []), propia, g.get("name", pieza))

    recorrer(datos.get("outliner", []), [], "modelo")
    for e in datos.get("elements", []):
        if e.get("type", "cube") != "cube" or "from" not in e:
            malla.avisos.append("Hay elementos tipo mesh o locator que se omiten.")
            continue
        transformaciones = list(cadenas.get(e.get("uuid"), []))
        if any(e.get("rotation", [0, 0, 0])):
            transformaciones.insert(0, (e.get("origin", [0, 0, 0]), [math.radians(a) for a in e["rotation"]]))

        def tr(p, t=transformaciones):
            for pivote, ang in t:
                p = _girar_en(p, pivote, ang)
            return p

        inf = e.get("inflate", 0)
        desde = [c - inf for c in e["from"]]
        hasta = [c + inf for c in e["to"]]
        for cara, f in e.get("faces", {}).items():
            if f.get("texture", 0) is None or "uv" not in f:
                continue
            i = f.get("texture", 0)
            i = i if isinstance(i, int) else 0
            ancho, alto = medidas[i] if i < len(medidas) else (res["width"], res["height"])
            clave = str(i)
            if clave not in malla.texturas:
                malla.texturas[clave] = textura or falta_textura()
            antes = len(malla.caras)
            caja(malla, desde, hasta, {cara: f["uv"]}, ancho, alto, tr, piezas.get(e.get("uuid"), "modelo"), clave)
            giro = int(f.get("rotation", 0)) // 90 % 4
            if giro and len(malla.caras) > antes:
                v, uv, t, p = malla.caras[-1]
                malla.caras[-1] = (v, [uv[(k + giro) % 4] for k in range(4)], t, p)
    usadas = {c[2] for c in malla.caras}
    malla.texturas = {k: v for k, v in malla.texturas.items() if k in usadas}
    return malla


# ------------------------------------------------------------ Modelos en Java (.class)
# Se lee el bytecode del método que arma el modelo. No se ejecuta nada del mod.
NOMBRES = {
    "builder": ("/CubeListBuilder", "/class_5606"),
    "pose": ("/PartPose", "/class_5603"),
    "parte": ("/PartDefinition", "/class_5610"),
    "capa": ("/LayerDefinition", "/class_5607"),
    "deform": ("/CubeDeformation", "/class_5605"),
    "malla": ("/MeshDefinition", "/class_5609"),
}


def _tipo(nombre):
    for k, finales in NOMBRES.items():
        if nombre.endswith(finales):
            return k
    return None


class Clase:
    def __init__(self, datos):
        if datos[:4] != b"\xca\xfe\xba\xbe":
            raise ValueError("No es una clase de Java.")
        self.d, self.i = datos, 8
        n = self._u(2)
        self.cp = [None] * n
        k = 1
        while k < n:
            tag = self._u(1)
            if tag == 1:
                largo = self._u(2)
                self.cp[k] = (tag, self.d[self.i:self.i + largo].decode("utf-8", "replace"))
                self.i += largo
            elif tag in (3, 4):
                self.cp[k] = (tag, struct.unpack(">i" if tag == 3 else ">f", self._b(4))[0])
            elif tag in (5, 6):
                self.cp[k] = (tag, struct.unpack(">q" if tag == 5 else ">d", self._b(8))[0])
                k += 1
            elif tag in (7, 8, 16, 19, 20):
                self.cp[k] = (tag, self._u(2))
            elif tag == 15:
                self.cp[k] = (tag, self._b(3))
            else:
                self.cp[k] = (tag, (self._u(2), self._u(2)))
            k += 1
        self._b(6)
        self._b(2 * self._u(2))
        for _ in range(self._u(2)):
            self._b(6)
            self._atributos()
        self.metodos = []
        for _ in range(self._u(2)):
            self._b(2)
            nombre, desc = self.cp[self._u(2)][1], self.cp[self._u(2)][1]
            codigo = None
            for atr, cuerpo in self._atributos():
                if atr == "Code":
                    largo = struct.unpack(">I", cuerpo[4:8])[0]
                    codigo = cuerpo[8:8 + largo]
            self.metodos.append((nombre, desc, codigo))

    def _b(self, n):
        r = self.d[self.i:self.i + n]
        self.i += n
        return r

    def _u(self, n):
        return int.from_bytes(self._b(n), "big")

    def _atributos(self):
        r = []
        for _ in range(self._u(2)):
            nombre = self.cp[self._u(2)][1]
            r.append((nombre, self._b(self._u(4))))
        return r

    def texto(self, i):
        tag, v = self.cp[i]
        return self.texto(v) if tag in (7, 8) else v

    def referencia(self, i):
        _, (clase, nt) = self.cp[i]
        nombre, desc = self.cp[nt][1]
        return self.texto(clase), self.texto(nombre), self.texto(desc)


def _parametros(desc):
    r, i = [], 1
    while desc[i] != ")":
        j = i
        while desc[i] == "[":
            i += 1
        i = desc.index(";", i) + 1 if desc[i] == "L" else i + 1
        r.append(desc[j:i])
    return r, desc[i + 1:]


class Parte:
    def __init__(self, nombre="root", cubos=(), pose=(0,) * 6):
        self.nombre, self.cubos, self.pose, self.hijos = nombre, list(cubos), pose, {}


class Constructor:
    def __init__(self):
        self.cubos, self.uv, self.espejo = [], (0, 0), False


class _Desconocido(Exception):
    pass


def _ejecutar(cl, codigo):
    """Intérprete mínimo de bytecode en línea recta."""
    pila, locales, i = [], {}, 0

    def n(k, signo=False):
        nonlocal i
        v = int.from_bytes(codigo[i:i + k], "big", signed=signo)
        i += k
        return v

    while i < len(codigo):
        op = n(1)
        if op == 0x00:
            pass
        elif op == 0x01:
            pila.append(None)
        elif 0x02 <= op <= 0x08:
            pila.append(op - 0x03)
        elif 0x0b <= op <= 0x0d:
            pila.append(float(op - 0x0b))
        elif op in (0x0e, 0x0f):
            pila.append(float(op - 0x0e))
        elif op == 0x10:
            pila.append(n(1, True))
        elif op == 0x11:
            pila.append(n(2, True))
        elif op in (0x12, 0x13, 0x14):
            k = n(1 if op == 0x12 else 2)
            tag, v = cl.cp[k]
            pila.append(cl.texto(k) if tag == 8 else v)
        elif 0x15 <= op <= 0x19:
            pila.append(locales.get(n(1)))
        elif 0x1a <= op <= 0x2d:
            pila.append(locales.get((op - 0x1a) % 4))
        elif 0x36 <= op <= 0x3a:
            locales[n(1)] = pila.pop()
        elif 0x3b <= op <= 0x4e:
            locales[(op - 0x3b) % 4] = pila.pop()
        elif op == 0x57:
            pila.pop()
        elif op == 0x59:
            pila.append(pila[-1])
        elif op in (0x62, 0x66, 0x6a, 0x6e, 0x63, 0x67, 0x6b, 0x6f, 0x60, 0x64, 0x68):
            b, a = pila.pop(), pila.pop()
            f = {0x60: a.__add__, 0x64: a.__sub__, 0x68: a.__mul__}.get(op)
            if f is None:
                f = [a.__add__, a.__sub__, a.__mul__, a.__truediv__][(op - 0x62) // 4]
            pila.append(f(b))
        elif op in (0x76, 0x77, 0x74):
            pila.append(-pila.pop())
        elif op in (0x86, 0x87, 0x8d, 0x90):
            pila.append(float(pila.pop()))
        elif op == 0xc0:
            n(2)
        elif op == 0xbb:
            nombre = cl.texto(n(2))
            pila.append({"nuevo": _tipo(nombre)})
        elif op == 0xb2:
            clase, _, desc = cl.referencia(n(2))
            pila.append((0,) * 6 if _tipo(clase) == "pose" and _tipo(desc[1:-1]) == "pose" else None)
        elif op in (0xb6, 0xb7, 0xb8, 0xb9):
            clase, nombre, desc = cl.referencia(n(2))
            if op == 0xb9:
                n(2)
            tipos, ret = _parametros(desc)
            args = [pila.pop() for _ in tipos][::-1]
            objeto = pila.pop() if op != 0xb8 else None
            resultado = _llamar(_tipo(clase), _tipo(ret[1:-1]) if ret.startswith("L") else None,
                                objeto, nombre, tipos, args)
            if ret != "V":
                pila.append(resultado)
        elif op == 0xb0:
            return pila.pop()
        else:
            raise _Desconocido(f"usa bucles o condiciones (instrucción 0x{op:02x})")
    return None


def _llamar(clase, ret, objeto, nombre, tipos, args):
    numeros = [a for a, t in zip(args, tipos) if t in ("F", "I")]
    if nombre == "<init>":
        if clase == "deform" and isinstance(objeto, dict):
            objeto["inflar"] = numeros[0] if numeros else 0
        return None
    if ret == "builder":
        if objeto is None:
            return Constructor()
        b = objeto
        if len(numeros) >= 6:  # addBox
            x, y, z, dx, dy, dz = numeros[:6]
            uv = tuple(numeros[6:8]) if len(numeros) >= 8 else b.uv
            inflar = 0
            for a in args:
                if isinstance(a, dict):
                    inflar = a.get("inflar", 0)
            espejo = bool(args[-1]) if tipos and tipos[-1] == "Z" else b.espejo
            b.cubos.append((x, y, z, dx, dy, dz, uv, inflar, espejo))
        elif len(numeros) == 2:
            b.uv = tuple(numeros)
        elif tipos == ["Z"]:
            b.espejo = bool(args[0])
        elif not tipos:
            b.espejo = True
        return b
    if ret == "pose":
        v = [float(a) for a in numeros]
        if len(v) == 6:
            return tuple(v)
        if len(v) == 3:
            es_giro = nombre in ("rotation", "m_171430_")
            return (0, 0, 0, *v) if es_giro else (*v, 0, 0, 0)
        return (0,) * 6
    if ret == "parte":
        if len(args) == 3 and isinstance(objeto, Parte):  # addOrReplaceChild
            nom, b, pose = args
            hijo = Parte(nom, b.cubos if isinstance(b, Constructor) else [], pose or (0,) * 6)
            if nom in objeto.hijos:
                hijo.hijos = objeto.hijos[nom].hijos
            objeto.hijos[nom] = hijo
            return hijo
        if len(args) == 1 and isinstance(objeto, Parte):  # getChild
            return objeto.hijos.setdefault(args[0], Parte(args[0]))
        if not args:  # getRoot
            if isinstance(objeto, dict):
                return objeto.setdefault("raiz", Parte())
            return Parte()
    if ret == "capa" and len(numeros) == 2:
        mallas = [a for a in args if isinstance(a, dict)]
        return ("capa", mallas[0].get("raiz") if mallas else None, numeros[0], numeros[1])
    if ret == "malla":
        return {"nuevo": "malla"}
    return None


def modelos_java(datos):
    """[(método, raíz, ancho, alto)] de una clase; lista vacía si no define modelos."""
    if not any(f.encode() in datos for k in ("capa",) for f in NOMBRES[k]):
        return []
    cl = Clase(datos)
    r = []
    for nombre, desc, codigo in cl.metodos:
        ret = desc.split(")")[1]
        if not codigo or not ret.startswith("L") or _tipo(ret[1:-1]) != "capa":
            continue
        try:
            capa = _ejecutar(cl, codigo)
        except (_Desconocido, IndexError, TypeError, AttributeError, KeyError) as e:
            r.append((nombre, str(e) or "código no reconocido", 0, 0))
            continue
        if capa and capa[1]:
            r.append((nombre, capa[1], capa[2], capa[3]))
    return r


def cargar_java(datos, metodo, textura):
    malla = Malla()
    malla.texturas["t"] = textura or falta_textura()
    for nombre, raiz, ancho, alto in modelos_java(datos):
        if nombre != metodo:
            continue
        if isinstance(raiz, str):
            raise ValueError(f"Este modelo no se puede reconstruir: {raiz}.")

        def recorrer(parte, cadena):
            # Java usa Y hacia abajo y el piso en Y=24; se pasa al sistema de Blockbench.
            x, y, z, rx, ry, rz = parte.pose
            cadena = [((-x, -y, z), (-rx, -ry, rz))] + cadena

            def tr(p, t=cadena):
                for desplazar, ang in t:
                    p = rotar(p, ang)
                    p = tuple(p[i] + desplazar[i] for i in range(3))
                return (p[0], p[1] + 24, p[2])

            for x0, y0, z0, dx, dy, dz, (u, v), inf, espejo in parte.cubos:
                caja(malla, (-x0 - dx - inf, -y0 - dy - inf, z0 - inf), (-x0 + inf, -y0 + inf, z0 + dz + inf),
                     uv_caja(u, v, dx, dy, dz, espejo), ancho, alto, tr, parte.nombre)
            for h in parte.hijos.values():
                recorrer(h, cadena)

        recorrer(raiz, [])
    return malla


def leer_json(crudo):
    return json.loads(crudo.decode("utf-8-sig"))
