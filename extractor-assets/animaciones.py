"""Esqueletos y animaciones de criaturas (GeckoLib/Bedrock y Blockbench).

Arma un "rig": huesos con su jerarquía, la malla de cada hueso en su propio
espacio, y las animaciones muestreadas a 24 cuadros por segundo. Con eso
se escribe un GLB o un FBX animado que Blender abre directamente.

Las animaciones escritas en código Java (setupAnim) no se pueden extraer:
no son datos, son cálculos que hace el juego.
"""
import math
import re

import numpy as np

FPS = 24


# ============================================================ Molang
class _Molang:
    """Evaluador chico y seguro de expresiones Molang (solo números y funciones matemáticas)."""

    FUNCIONES = {
        "sin": lambda x: math.sin(math.radians(x)), "cos": lambda x: math.cos(math.radians(x)),
        "abs": abs, "sqrt": lambda x: math.sqrt(max(x, 0)), "floor": math.floor, "ceil": math.ceil,
        "round": round, "trunc": math.trunc, "exp": math.exp, "ln": lambda x: math.log(x) if x > 0 else 0,
        "pow": lambda a, b: a ** b if not (a < 0 and b != int(b)) else 0, "min": min, "max": max,
        "clamp": lambda v, a, b: max(a, min(b, v)), "lerp": lambda a, b, t: a + (b - a) * t,
        "mod": lambda a, b: math.fmod(a, b) if b else 0, "atan2": lambda y, x: math.degrees(math.atan2(y, x)),
        "asin": lambda x: math.degrees(math.asin(max(-1, min(1, x)))),
        "acos": lambda x: math.degrees(math.acos(max(-1, min(1, x)))), "atan": lambda x: math.degrees(math.atan(x)),
        "random": lambda a=0, b=1: (a + b) / 2, "random_integer": lambda a=0, b=1: round((a + b) / 2),
        "die_roll": lambda n, a, b: n * (a + b) / 2, "hermite_blend": lambda t: 3 * t * t - 2 * t ** 3,
        "sign": lambda x: (x > 0) - (x < 0), "pi": None,
    }

    def __init__(self, texto):
        self.fichas = re.findall(r"\d+\.?\d*|\.\d+|[A-Za-z_][\w.]*|&&|\|\||[<>=!]=|[-+*/()?:,<>!;]", texto.lower())
        self.i = 0

    def valor(self, t):
        self.t, self.i = t, 0
        v = self.ternario()
        return float(v)

    def _ver(self):
        return self.fichas[self.i] if self.i < len(self.fichas) else None

    def _tomar(self):
        f = self._ver()
        self.i += 1
        return f

    def ternario(self):
        c = self.logico()
        if self._ver() == "?":
            self._tomar()
            a = self.ternario()
            b = 0.0
            if self._ver() == ":":
                self._tomar()
                b = self.ternario()
            return a if c else b
        return c

    def logico(self):
        v = self.comparacion()
        while self._ver() in ("&&", "||"):
            op = self._tomar()
            w = self.comparacion()
            v = float(bool(v) and bool(w)) if op == "&&" else float(bool(v) or bool(w))
        return v

    def comparacion(self):
        v = self.suma()
        while self._ver() in ("<", ">", "<=", ">=", "==", "!="):
            op = self._tomar()
            w = self.suma()
            v = float({"<": v < w, ">": v > w, "<=": v <= w, ">=": v >= w, "==": v == w, "!=": v != w}[op])
        return v

    def suma(self):
        v = self.producto()
        while self._ver() in ("+", "-"):
            v = v + self.producto() if self._tomar() == "+" else v - self.producto()
        return v

    def producto(self):
        v = self.unario()
        while self._ver() in ("*", "/"):
            if self._tomar() == "*":
                v *= self.unario()
            else:
                d = self.unario()
                v = v / d if d else 0.0
        return v

    def unario(self):
        f = self._ver()
        if f == "-":
            self._tomar()
            return -self.unario()
        if f == "!":
            self._tomar()
            return float(not self.unario())
        return self.atomo()

    def atomo(self):
        f = self._tomar()
        if f is None:
            return 0.0
        if f == "(":
            v = self.ternario()
            if self._ver() == ")":
                self._tomar()
            return v
        if re.match(r"[\d.]", f):
            return float(f)
        nombre = f.split(".")[-1]
        if f.startswith("math.") and nombre in self.FUNCIONES:
            if nombre == "pi":
                return math.pi
            args = []
            if self._ver() == "(":
                self._tomar()
                while self._ver() not in (")", None):
                    args.append(self.ternario())
                    if self._ver() == ",":
                        self._tomar()
                self._tomar()
            try:
                return float(self.FUNCIONES[nombre](*args))
            except (TypeError, ValueError, OverflowError, ZeroDivisionError):
                return 0.0
        if nombre in ("anim_time", "life_time"):
            return self.t
        if self._ver() == "(":  # función desconocida: se saltean sus argumentos
            nivel = 0
            while self._ver() is not None:
                x = self._tomar()
                nivel += x == "("
                nivel -= x == ")"
                if nivel == 0:
                    break
        return 0.0


_CACHE = {}


def molang(v, t):
    if isinstance(v, (int, float)):
        return float(v)
    s = str(v).strip()
    try:
        return float(s)
    except ValueError:
        pass
    if s not in _CACHE:
        _CACHE[s] = _Molang(s)
    try:
        return _CACHE[s].valor(t)
    except (RecursionError, IndexError):
        return 0.0


def _vec(v):
    """Lo que venga (número, texto, lista) como lista de 3 valores sin evaluar."""
    if isinstance(v, dict):
        v = v.get("vector", v.get("post", v.get("pre", [0, 0, 0])))
    if isinstance(v, (list, tuple)):
        v = list(v) + [0] * (3 - len(v))
        return v[:3]
    return [v, v, v]


# ============================================================ claves y muestreo
class Canal:
    """Claves de un canal (rotación, posición o escala) de un hueso."""

    def __init__(self, claves):
        # claves: [(tiempo, antes[3], despues[3], interpolacion)]
        self.claves = sorted(claves, key=lambda c: c[0])

    def en(self, t):
        c = self.claves
        if not c:
            return np.zeros(3)
        if len(c) == 1 or t <= c[0][0]:
            k = c[0]
            return np.array([molang(x, t) for x in (k[1] if t < k[0] else k[2])])
        if t >= c[-1][0]:
            return np.array([molang(x, t) for x in c[-1][2]])
        j = max(i for i in range(len(c)) if c[i][0] <= t)
        a, b = c[j], c[j + 1]
        u = (t - a[0]) / (b[0] - a[0]) if b[0] > a[0] else 0.0
        p1 = np.array([molang(x, t) for x in a[2]])
        p2 = np.array([molang(x, t) for x in b[1]])
        modo = a[3] if a[3] != "linear" else b[3]
        if a[3] == "step":
            return p1
        if modo == "catmullrom":
            p0 = np.array([molang(x, t) for x in c[j - 1][2]]) if j > 0 else p1
            p3 = np.array([molang(x, t) for x in c[j + 2][1]]) if j + 2 < len(c) else p2
            u2, u3 = u * u, u * u * u
            return 0.5 * ((2 * p1) + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2
                          + (-p0 + 3 * p1 - 3 * p2 + p3) * u3)
        return p1 + (p2 - p1) * u

    def duracion(self):
        return self.claves[-1][0] if self.claves else 0.0


def canal_bedrock(v):
    """Un canal de un .animation.json en cualquiera de sus formas."""
    if isinstance(v, dict) and not ("vector" in v or "pre" in v or "post" in v):
        claves = []
        for k, x in v.items():
            try:
                t = float(k)
            except ValueError:
                continue
            if isinstance(x, dict):
                antes = _vec(x.get("pre", x.get("post", x.get("vector", [0, 0, 0]))))
                despues = _vec(x.get("post", x.get("pre", x.get("vector", [0, 0, 0]))))
                modo = x.get("lerp_mode", x.get("easing", "linear"))
                modo = "catmullrom" if modo == "catmullrom" else "step" if modo == "step" else "linear"
            else:
                antes = despues = _vec(x)
                modo = "linear"
            claves.append((t, antes, despues, modo))
        return Canal(claves)
    return Canal([(0.0, _vec(v), _vec(v), "linear")])


def leer_bedrock(datos):
    """[(nombre, duracion, bucle, {hueso: {canal: Canal}})] de un .animation.json."""
    r = []
    for nombre, a in (datos.get("animations") or {}).items():
        huesos = {}
        for hueso, canales in (a.get("bones") or {}).items():
            if not isinstance(canales, dict):
                continue
            h = {}
            for c in ("rotation", "position", "scale"):
                if c in canales:
                    h[c] = canal_bedrock(canales[c])
            if h:
                huesos[hueso] = h
        dur = float(a.get("animation_length") or 0) or max(
            [c.duracion() for h in huesos.values() for c in h.values()] or [0])
        r.append((nombre, dur, bool(a.get("loop")), huesos))
    return r


def leer_bbmodel(datos):
    """Animaciones guardadas dentro de un .bbmodel."""
    grupos = {}

    def recorrer(nodos):
        for n in nodos:
            if isinstance(n, dict):
                grupos[n.get("uuid")] = n.get("name")
                recorrer(n.get("children", []))

    recorrer(datos.get("outliner", []))
    for g in datos.get("groups", []):
        grupos.setdefault(g.get("uuid"), g.get("name"))
    r = []
    for a in datos.get("animations", []):
        huesos = {}
        for uuid, an in (a.get("animators") or {}).items():
            if an.get("type", "bone") != "bone":
                continue
            nombre = an.get("name") or grupos.get(uuid)
            canales = {}
            for k in an.get("keyframes", []):
                puntos = [[p.get("x", 0), p.get("y", 0), p.get("z", 0)] for p in k.get("data_points", [])] or [[0, 0, 0]]
                modo = k.get("interpolation", "linear")
                canales.setdefault(k.get("channel"), []).append(
                    (float(k.get("time", 0)), puntos[0], puntos[-1], modo if modo in ("catmullrom", "step") else "linear"))
            h = {c: Canal(v) for c, v in canales.items() if c in ("rotation", "position", "scale")}
            if h and nombre:
                huesos[nombre] = h
        dur = float(a.get("length") or 0) or max([c.duracion() for h in huesos.values() for c in h.values()] or [0])
        r.append((a.get("name", "animacion"), dur, a.get("loop") == "loop", huesos))
    return r


# ============================================================ rig
def _rot(e):
    """Matriz 3x3 de Euler en radianes, primero X, luego Y, luego Z (como Blockbench)."""
    x, y, z = e
    cx, sx, cy, sy, cz, sz = math.cos(x), math.sin(x), math.cos(y), math.sin(y), math.cos(z), math.sin(z)
    rx = np.array([[1, 0, 0], [0, cx, -sx], [0, sx, cx]])
    ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]])
    rz = np.array([[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]])
    return rz @ ry @ rx


class Hueso:
    def __init__(self, nombre, padre, pivote, rotacion):
        self.nombre, self.padre = nombre, padre
        self.pivote = np.asarray(pivote, dtype=np.float64)  # en bloques, espacio del modelo
        self.rotacion = np.asarray(rotacion, dtype=np.float64)  # radianes
        self.escala = np.ones(3)
        self.t = None  # traslación local respecto del padre
        self.mallas = []  # [(pos[n,3,3], uv[n,3,2], textura)]


class Rig:
    def __init__(self):
        self.huesos = []
        self.texturas = {}
        self.animaciones = []  # [(nombre, tiempos, {i_hueso: {"t","r","s": arr[n,3]}})]
        self.piel = []  # [(pos[n,3,3] en reposo, uv[n,3,2], textura, juntas[n,3,4], pesos[n,3,4])]
        self.pedidos = {}  # textura -> archivo que pide el modelo

    def indice(self, nombre):
        for i, h in enumerate(self.huesos):
            if h.nombre == nombre:
                return i
        return None

    def preparar(self):
        for h in self.huesos:
            base = self.huesos[h.padre].pivote if h.padre is not None else np.zeros(3)
            h.t = h.pivote - base

    def mundo(self, i):
        h = self.huesos[i]
        m = np.eye(4)
        m[:3, :3] = _rot(h.rotacion) @ np.diag(h.escala)
        m[:3, 3] = h.t
        return (self.mundo(h.padre) if h.padre is not None else np.eye(4)) @ m

    def escalar(self, f):
        for h in self.huesos:
            h.pivote = h.pivote * f
            h.t = h.t * f
            h.mallas = [(p * f, u, t) for p, u, t in h.mallas]
        self.piel = [(p * f, u, t, j, w) for p, u, t, j, w in self.piel]
        for _, _, canales in self.animaciones:
            for c in canales.values():
                c["t"] = c["t"] * f


def _poner_mallas(rig, malla, excluidas):
    """Pasa la malla estática (en espacio del modelo) al espacio de cada hueso."""
    for pos, uv, tex, pieza in malla.todo():
        if pieza in excluidas:
            continue
        i = rig.indice(pieza)
        if i is None:
            rig.huesos.append(Hueso(pieza, None, (0, 0, 0), (0, 0, 0)))
            rig.huesos[-1].t = np.zeros(3)
            i = len(rig.huesos) - 1
        inv = np.linalg.inv(rig.mundo(i))
        local = pos.reshape(-1, 3) @ inv[:3, :3].T + inv[:3, 3]
        rig.huesos[i].mallas.append((local.reshape(-1, 3, 3), uv, tex))
    rig.texturas = dict(malla.texturas)


def rig_geo(datos, malla, excluidas=()):
    """Rig de un .geo.json; 'malla' es la que ya armó modelos.cargar_geo (con texturas)."""
    import modelos
    rig = Rig()
    for _, _, _, huesos in modelos.geometrias(datos):
        nombres = [h["name"] for h in huesos]
        base = len(rig.huesos)
        for h in huesos:
            px, py, pz = h.get("pivot", [0, 0, 0])
            r = h.get("rotation") or h.get("bind_pose_rotation") or [0, 0, 0]
            padre = base + nombres.index(h["parent"]) if h.get("parent") in nombres else None
            rig.huesos.append(Hueso(h["name"], padre, (-px / 16, py / 16, pz / 16),
                                    (math.radians(-r[0]), math.radians(-r[1]), math.radians(r[2]))))
        break
    rig.preparar()
    _poner_mallas(rig, malla, set(excluidas))
    return rig


def rig_bbmodel(datos, malla, excluidas=()):
    rig = Rig()
    grupos = {g["uuid"]: g for g in datos.get("groups", []) if "uuid" in g}

    def recorrer(nodos, padre):
        for n in nodos:
            if not isinstance(n, dict):
                continue
            g = {**grupos.get(n.get("uuid"), {}), **n}
            o = g.get("origin", [0, 0, 0])
            r = g.get("rotation", [0, 0, 0])
            rig.huesos.append(Hueso(g.get("name", "grupo"), padre, [c / 16 for c in o], [math.radians(a) for a in r]))
            recorrer(g.get("children", []), len(rig.huesos) - 1)

    recorrer(datos.get("outliner", []), None)
    rig.preparar()
    _poner_mallas(rig, malla, set(excluidas))
    return rig


def animar(rig, animaciones, signo_x=True):
    """Muestrea las animaciones sobre el rig. Bedrock y Blockbench usan el mismo criterio de signos."""
    for nombre, dur, _, huesos in animaciones:
        n = max(1, int(round(dur * FPS)) + 1)
        tiempos = np.arange(n) / FPS
        canales = {}
        for i, h in enumerate(rig.huesos):
            an = huesos.get(h.nombre, {})
            rot = np.tile(h.rotacion, (n, 1))
            tr = np.tile(h.t, (n, 1))
            esc = np.ones((n, 3))
            if "rotation" in an:
                v = np.array([an["rotation"].en(t) for t in tiempos])
                rot = rot + np.radians(v * np.array([-1, -1, 1]))
            if "position" in an:
                v = np.array([an["position"].en(t) for t in tiempos])
                tr = tr + v * np.array([-1, 1, 1]) / 16
            if "scale" in an:
                esc = np.array([an["scale"].en(t) for t in tiempos])
            canales[i] = {"t": tr, "r": rot, "s": esc}
        rig.animaciones.append((nombre.split(".")[-1] if nombre.startswith("animation.") else nombre, tiempos, canales))
    return rig


def cuaternion(e):
    """Euler (X, luego Y, luego Z) a cuaternión [x, y, z, w]."""
    x, y, z = e[..., 0] / 2, e[..., 1] / 2, e[..., 2] / 2
    cx, sx, cy, sy, cz, sz = np.cos(x), np.sin(x), np.cos(y), np.sin(y), np.cos(z), np.sin(z)
    # q = qz * qy * qx
    w = cz * cy * cx + sz * sy * sx
    qx = cz * cy * sx - sz * sy * cx
    qy = cz * sy * cx + sz * cy * sx
    qz = sz * cy * cx - cz * sy * sx
    q = np.stack([qx, qy, qz, w], axis=-1)
    # sin saltos de signo entre cuadros (si no, la interpolación da vueltas)
    for i in range(1, len(q) if q.ndim > 1 else 0):
        if (q[i] * q[i - 1]).sum() < 0:
            q[i] = -q[i]
    return q


def nombre_base(clave):
    n = clave.rsplit("/", 1)[-1].lower()
    for fin in (".geo.json", ".animation.json", ".animations.json", ".json", ".bbmodel"):
        if n.endswith(fin):
            n = n[: -len(fin)]
            break
    return re.sub(r"[._-]?(geo|model|anim|animation|animations)$", "", n)


# ============================================================ utilidades de matrices
def euler_de(r):
    """Inversa de _rot: R = Rz·Ry·Rx -> (x, y, z) en radianes. r: [..., 3, 3]."""
    y = np.arcsin(np.clip(-r[..., 2, 0], -1, 1))
    x = np.arctan2(r[..., 2, 1], r[..., 2, 2])
    z = np.arctan2(r[..., 1, 0], r[..., 0, 0])
    return np.stack([x, y, z], axis=-1)


def descomponer(m):
    """Matrices locales [n,4,4] -> traslación, Euler (sin saltos) y escala."""
    m = np.asarray(m, dtype=np.float64)
    t = m[:, :3, 3]
    a = m[:, :3, :3]
    s = np.linalg.norm(a, axis=1)
    s[s < 1e-12] = 1e-12
    r = a / s[:, None, :]
    neg = np.linalg.det(r) < 0
    s[neg, 0] *= -1
    r[neg, :, 0] *= -1
    e = np.unwrap(euler_de(r), axis=0) if len(r) > 1 else euler_de(r)
    return t, e, s


def matriz_local(t, r, s):
    m = np.eye(4)
    m[:3, :3] = _rot(r) @ np.diag(s)
    m[:3, 3] = t
    return m


def pose(rig, anim, k):
    """Matrices de mundo [B,4,4] del cuadro k de la animación 'anim' (None = reposo)."""
    canales = rig.animaciones[anim][2] if anim is not None else {}
    n = len(rig.huesos)
    local = []
    for i, h in enumerate(rig.huesos):
        c = canales.get(i)
        if c is not None:
            j = min(k, len(c["t"]) - 1)
            local.append(matriz_local(c["t"][j], c["r"][j], c["s"][j]))
        else:
            local.append(matriz_local(h.t, h.rotacion, h.escala))
    mundo = [None] * n

    def calc(i):
        if mundo[i] is None:
            p = rig.huesos[i].padre
            mundo[i] = (calc(p) if p is not None else np.eye(4)) @ local[i]
        return mundo[i]

    return np.array([calc(i) for i in range(n)]) if n else np.zeros((0, 4, 4))


def esquinas(rig):
    """Todas las esquinas de triángulos en reposo: [(pos[n,3,3], uv, textura, juntas[n,3,4], pesos[n,3,4], pieza)]."""
    mundo = pose(rig, None, 0)
    r = []
    for i, h in enumerate(rig.huesos):
        for p, u, t in h.mallas:
            w = p.reshape(-1, 3) @ mundo[i][:3, :3].T + mundo[i][:3, 3]
            j = np.zeros((len(p), 3, 4), np.int64)
            j[..., 0] = i
            pe = np.zeros((len(p), 3, 4))
            pe[..., 0] = 1
            r.append((w.reshape(-1, 3, 3), u, t, j, pe, h.nombre))
    for p, u, t, j, pe in rig.piel:
        r.append((p, u, t, j, pe, "malla"))
    return r


def esqueleto_visible(rig, imagen):
    """Para animaciones sin malla: una barra por hueso, así se ve el movimiento."""
    largos = [np.linalg.norm(h.t) for h in rig.huesos if np.linalg.norm(h.t) > 1e-6]
    grosor = (np.median(largos) if largos else 0.1) * 0.12
    for i, h in enumerate(rig.huesos):
        hijos = [o for o in rig.huesos if o.padre == i]
        destinos = [o.t for o in hijos if np.linalg.norm(o.t) > 1e-6] or [np.array([0, grosor * 1.5, 0])]
        tris = []
        for d in destinos:
            d = np.asarray(d, dtype=np.float64)
            eje = d / np.linalg.norm(d)
            a = np.cross(eje, [0, 1, 0] if abs(eje[1]) < 0.9 else [1, 0, 0])
            a = a / np.linalg.norm(a) * grosor
            b = np.cross(eje, a)
            c = [o + da + db for o in (np.zeros(3), d) for da in (a, -a) for db in (b, -b)]
            for q in ((0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)):
                tris += [(c[q[0]], c[q[1]], c[q[2]]), (c[q[0]], c[q[2]], c[q[3]])]
        if tris:
            h.mallas.append((np.array(tris), np.full((len(tris), 3, 2), 0.5), "hueso"))
    rig.texturas["hueso"] = imagen

