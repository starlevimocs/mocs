"""Esqueletos, pieles y animaciones de archivos DirectX .x y FBX (Project Zomboid).

Devuelven un animaciones.Rig: huesos en reposo, malla con piel (cada vértice
repartido entre hasta 4 huesos) y animaciones muestreadas a 24 cuadros por segundo.
"""
import re

import numpy as np

import animaciones
import formatos
from animaciones import FPS, Hueso, Rig
from nucleo import Malla

F = np.diag([1.0, 1.0, -1.0, 1.0])  # DirectX es zurdo


def _quat(q):
    """(w, x, y, z) -> matriz 3x3 estándar."""
    w, x, y, z = q / (np.linalg.norm(q) or 1)
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def _de_x(m_fila):
    """Matriz de DirectX (vector fila, zurda) a la nuestra (vector columna, diestra)."""
    return F @ np.asarray(m_fila).T @ F


def _arbol_x(d):
    formato = d[8:12]
    if formato in (b"tzip", b"bzip"):
        d = formatos._x_descomprimir(d)
        formato = d[8:12]
    if formato == b"bin ":
        fichas = formatos._x_fichas_binarias(d, d[12:16] == b"0064")
    else:
        texto = re.sub(r"(//|#)[^\n]*", "", d[16:].decode("latin-1"))
        fichas = re.findall(r'"[^"]*"|<[^>]*>|[{}]|[^\s{};,"<>\[\]]+', texto)
    return formatos._x_arbol(fichas)[1]


def _completar_pieles(rig, mallas):
    """mallas: [(pos_bind[n,3,3], uv, tex, juntas[n,3,4], pesos[n,3,4], bind[B,4,4])].

    Lleva cada malla del pose en que fue unida (bind) al reposo del esqueleto,
    así la pose de reposo y la de unión coinciden al exportar.
    """
    mundo = animaciones.pose(rig, None, 0)
    for pos, uv, tex, j, w, bind in mallas:
        piel = mundo @ np.linalg.inv(bind)
        v = np.concatenate([pos.reshape(-1, 3), np.ones((pos.size // 3, 1))], axis=1)
        jj, ww = j.reshape(-1, 4), w.reshape(-1, 4)
        sin_huesos = ww.sum(1) < 1e-6
        out = np.zeros((len(v), 3))
        for k in range(4):
            out += ww[:, k, None] * np.einsum("nij,nj->ni", piel[jj[:, k]], v)[:, :3]
        out[sin_huesos] = v[sin_huesos, :3]
        rig.piel.append((out.reshape(-1, 3, 3), uv, tex, j, w))


def _top4(pares, n):
    """pares: por vértice, lista de (hueso, peso) -> juntas[n,4], pesos[n,4] normalizados."""
    j = np.zeros((n, 4), np.int64)
    w = np.zeros((n, 4))
    for i, lista in enumerate(pares):
        lista = sorted(lista, key=lambda x: -x[1])[:4]
        s = sum(p for _, p in lista) or 1
        for k, (b, p) in enumerate(lista):
            j[i, k], w[i, k] = b, p / s
    return j, w


# =============================================================== DirectX .x
def rig_x(datos):
    hijos = _arbol_x(datos)
    rig = Rig()
    nombres, mundo_fila, mallas_x = {}, [], []

    def recorrer(nodos, padre, m_padre):
        for tipo, nombre, dd, hh in nodos:
            if tipo != "Frame":
                continue
            m = np.eye(4)
            for t2, _, d2, _ in hh:
                if t2 == "FrameTransformMatrix":
                    m = np.array([float(x) for x in d2[:16]]).reshape(4, 4)
            t, e, s = animaciones.descomponer(_de_x(m)[None])
            h = Hueso(nombre or f"frame{len(rig.huesos)}", padre, (0, 0, 0), e[0])
            h.t, h.escala = t[0], s[0]
            rig.huesos.append(h)
            i = len(rig.huesos) - 1
            nombres[h.nombre] = i
            w = m @ m_padre
            mundo_fila.append(w)
            for t2, n2, d2, h2 in hh:
                if t2 == "Mesh":
                    mallas_x.append((n2, d2, h2, w))
            recorrer(hh, i, w)

    recorrer(hijos, None, np.eye(4))
    for tipo, n2, d2, h2 in hijos:
        if tipo == "Mesh":
            mallas_x.append((n2, d2, h2, np.eye(4)))
    if not rig.huesos:
        raise formatos.FormatoNoSoportado("El .x no tiene esqueleto.")

    # ---- mallas con piel
    pieles = []
    materiales = {n: (d, h) for t, n, d, h in hijos if t == "Material"}
    for nombre, dd, hh, w_frame in mallas_x:
        temp = Malla()
        formatos._x_malla(nombre or "malla", dd, hh, np.eye(4), temp, materiales)
        pesos = [t for t in hh if t[0] == "SkinWeights"]
        # vértices originales (para saber qué esquina es qué vértice)
        it = iter(dd)
        n = int(float(next(it)))
        v = np.array([float(next(it)) for _ in range(n * 3)]).reshape(n, 3)
        pares = [[] for _ in range(n)]
        bind = np.array([np.eye(4)] * len(rig.huesos))
        for _, _, d2, _ in pesos:
            hueso = d2[0].strip('"')
            if hueso not in nombres:
                continue
            k = int(float(d2[1]))
            idx = [int(float(x)) for x in d2[2:2 + k]]
            ws = [float(x) for x in d2[2 + k:2 + 2 * k]]
            off = np.array([float(x) for x in d2[2 + 2 * k:18 + 2 * k]]).reshape(4, 4)
            b = nombres[hueso]
            bind[b] = np.linalg.inv(_de_x(off))
            for a, p in zip(idx, ws):
                if 0 <= a < n and p > 0:
                    pares[a].append((b, p))
        if not pesos:
            # malla rígida: sigue al frame que la contiene
            fila = next((i for i, m in enumerate(mundo_fila) if m is w_frame), None)
            for p, u, t, _ in temp.todo():
                pos = p.reshape(-1, 3) @ _de_x(w_frame)[:3, :3].T + _de_x(w_frame)[:3, 3]
                j = np.full((len(p), 3, 4), fila or 0)
                w = np.zeros((len(p), 3, 4))
                w[..., 0] = 1
                pieles.append((pos.reshape(-1, 3, 3), u, t, j, w, animaciones.pose(rig, None, 0)))
            rig.pedidos.update(temp.pedidos)
            continue
        jv, wv = _top4(pares, n)
        # cada esquina de triángulo -> índice de vértice: se busca por posición
        vc = v.copy()
        vc[:, 2] *= -1
        clave = {tuple(np.round(p, 5)): i for i, p in enumerate(vc)}
        for p, u, t, _ in temp.todo():
            idx = np.array([clave.get(tuple(np.round(q, 5)), 0) for q in p.reshape(-1, 3)]).reshape(-1, 3)
            pieles.append((p, u, t, jv[idx], wv[idx], bind))
        rig.pedidos.update(temp.pedidos)
    _completar_pieles(rig, pieles)

    # ---- animaciones
    ticks = 4800.0
    for tipo, _, dd, _ in hijos:
        if tipo == "AnimTicksPerSecond" and dd:
            ticks = float(dd[0]) or 4800.0
    for tipo, nombre, dd, hh in hijos:
        if tipo == "AnimationSet":
            a = _animacion_x(rig, nombres, hh, ticks)
            if a:
                rig.animaciones.append((nombre or f"anim{len(rig.animaciones) + 1}", *a))
    return rig


def _claves_x(dd):
    it = iter(dd)
    tipo = int(float(next(it)))
    n = int(float(next(it)))
    tiempos, valores = [], []
    for _ in range(n):
        tiempos.append(float(next(it)))
        k = int(float(next(it)))
        valores.append([float(next(it)) for _ in range(k)])
    return tipo, np.array(tiempos), np.array(valores)


def _interp(tiempos, valores, t, quat=False):
    if len(tiempos) == 1 or t <= tiempos[0]:
        return valores[0]
    if t >= tiempos[-1]:
        return valores[-1]
    j = np.searchsorted(tiempos, t) - 1
    u = (t - tiempos[j]) / (tiempos[j + 1] - tiempos[j])
    a, b = valores[j], valores[j + 1]
    if quat and np.dot(a, b) < 0:
        b = -b
    return a + (b - a) * u


def _animacion_x(rig, nombres, hh, ticks):
    pistas, fin = {}, 0.0
    for tipo, _, dd, h2 in hh:
        if tipo != "Animation":
            continue
        ref = next((d2[0] for t2, _, d2, _ in h2 if t2 == "" and d2), None)
        ref = ref or next((n2 for t2, n2, _, _ in h2 if t2 not in ("AnimationKey", "AnimationOptions") and n2), None)
        if ref not in nombres:
            continue
        claves = {}
        for t2, _, d2, _ in h2:
            if t2 == "AnimationKey" and d2:
                k, ts, vs = _claves_x(d2)
                claves[k] = (ts / ticks, vs)
                fin = max(fin, ts.max() / ticks)
        pistas[nombres[ref]] = claves
    if not pistas:
        return None
    tiempos = np.arange(max(1, int(round(fin * FPS)) + 1)) / FPS
    canales = {}
    for i, claves in pistas.items():
        h = rig.huesos[i]
        reposo = np.linalg.inv(F) @ animaciones.matriz_local(h.t, h.rotacion, h.escala) @ np.linalg.inv(F)
        reposo_fila = reposo.T
        s0 = np.linalg.norm(reposo_fila[:3, :3], axis=1)
        r0 = reposo_fila[:3, :3] / s0[:, None]
        mats = []
        for t in tiempos:
            if 4 in claves:
                m = _interp(*claves[4], t).reshape(4, 4)
            else:
                m = np.eye(4)
                r = _quat(_interp(*claves[0], t, True)) if 0 in claves else r0
                s = _interp(*claves[1], t) if 1 in claves else s0
                m[:3, :3] = np.diag(s) @ r
                m[3, :3] = _interp(*claves[2], t) if 2 in claves else reposo_fila[3, :3]
            mats.append(_de_x(m))
        tr, ro, es = animaciones.descomponer(np.array(mats))
        canales[i] = {"t": tr, "r": ro, "s": es}
    return tiempos, canales


# =============================================================== FBX
def rig_fbx(datos):
    nodos = formatos._fbx_nodos(datos)
    top = {n[0]: n for n in nodos}
    objetos = top.get("Objects", ("", [], []))[2]
    conexiones = top.get("Connections", ("", [], []))[2]
    ajustes = formatos._p70(top["GlobalSettings"]) if "GlobalSettings" in top else {}
    por_id = {o[1][0]: o for o in objetos if o[1]}
    padres, hijos = {}, {}
    for c in conexiones:
        if c[0] == "C" and len(c[1]) >= 3:
            padres.setdefault(c[1][1], []).append((c[1][2], c[1][3] if len(c[1]) > 3 else None))
            hijos.setdefault(c[1][2], []).append((c[1][1], c[1][3] if len(c[1]) > 3 else None))

    def es_modelo(i):
        return i in por_id and por_id[i][0] == "Model"

    def subtipo(i):
        return por_id[i][1][2] if len(por_id[i][1]) > 2 else ""

    huesos = [i for i in por_id if es_modelo(i) and subtipo(i) in ("LimbNode", "Root", "Skeleton")]
    if not huesos:
        raise formatos.FormatoNoSoportado("El FBX no tiene esqueleto.")
    # se suman los padres Null de los huesos (suelen ser la raíz del esqueleto)
    conjunto = set(huesos)
    for b in list(huesos):
        p = next((x for x, _ in padres.get(b, []) if es_modelo(x)), None)
        while p is not None and p not in conjunto and subtipo(p) == "Null":
            conjunto.add(p)
            p = next((x for x, _ in padres.get(p, []) if es_modelo(x)), None)
    orden = []

    def agregar(i):
        if i in orden:
            return
        p = next((x for x, _ in padres.get(i, []) if x in conjunto), None)
        if p is not None:
            agregar(p)
        orden.append(i)

    for i in sorted(conjunto):
        agregar(i)
    idx = {m: k for k, m in enumerate(orden)}

    def eje(k, signo, defecto):
        e = np.zeros(3)
        e[int(ajustes.get(k, [defecto])[0])] = int(ajustes.get(signo, [1])[0])
        return e

    ejes = np.eye(4)
    ejes[:3, :3] = np.stack([eje("CoordAxis", "CoordAxisSign", 0), eje("UpAxis", "UpAxisSign", 1),
                             eje("FrontAxis", "FrontAxisSign", 2)])
    if np.linalg.det(ejes[:3, :3]) < 0:
        ejes[2, :3] *= -1

    cache_p70 = {}

    def local(mid, cambios=None):
        if mid not in cache_p70:
            cache_p70[mid] = formatos._p70(por_id[mid])
        p = cache_p70[mid]
        cambios = cambios or {}

        def v(k, d=(0, 0, 0)):
            return [float(x) for x in cambios.get(k, p.get(k, d)[:3])]

        orden_rot = int(p.get("RotationOrder", [0])[0]) if "RotationOrder" in p else 0
        T, E, S = formatos._traslacion, formatos._euler, formatos._escala
        return (T(v("Lcl Translation")) @ T(v("RotationOffset")) @ T(v("RotationPivot")) @ E(v("PreRotation"))
                @ E(v("Lcl Rotation"), orden_rot) @ np.linalg.inv(E(v("PostRotation")))
                @ T([-x for x in v("RotationPivot")]) @ T(v("ScalingOffset")) @ T(v("ScalingPivot"))
                @ S(v("Lcl Scaling", (1, 1, 1))) @ T([-x for x in v("ScalingPivot")]))

    rig = Rig()
    for m in orden:
        p = next((x for x, _ in padres.get(m, []) if x in conjunto), None)
        lm = local(m)
        if p is None:
            lm = ejes @ _mundo_fbx(m, por_id, padres, local) @ np.linalg.inv(local(m)) @ lm
        t, e, s = animaciones.descomponer(lm[None])
        h = Hueso(formatos._nombre_fbx(por_id[m][1][1]), idx[p] if p is not None else None, (0, 0, 0), e[0])
        h.t, h.escala = t[0], s[0]
        rig.huesos.append(h)

    # ---- piel
    malla = formatos.leer_fbx(datos) if any(o[0] == "Geometry" for o in objetos) else None
    if malla is not None and getattr(malla, "esquinas_fbx", None):
        bloques = malla.todo()
        pieles = []
        for (pos, uv, tex, _), (gid, cp) in zip(bloques, malla.esquinas_fbx):
            n = int(cp.max()) + 1 if cp.size else 0
            pares = [[] for _ in range(n)]
            bind = np.array([np.eye(4)] * len(rig.huesos))
            piel = next((s for s, _ in hijos.get(gid, []) if s in por_id and por_id[s][0] == "Deformer"), None)
            for cl, _ in hijos.get(piel, []) if piel else []:
                hueso = next((b for b, _ in hijos.get(cl, []) if b in idx), None)
                c = por_id.get(cl)
                if hueso is None or c is None:
                    continue
                ind = formatos._hijo(c, "Indexes")
                ws = formatos._hijo(c, "Weights")
                tl = formatos._hijo(c, "TransformLink")
                if tl is not None:
                    bind[idx[hueso]] = ejes @ np.asarray(tl[1][0], dtype=np.float64).reshape(4, 4).T
                if ind is None or ws is None:
                    continue
                for a, p in zip(np.asarray(ind[1][0]), np.asarray(ws[1][0])):
                    if 0 <= a < n and p > 0:
                        pares[int(a)].append((idx[hueso], float(p)))
            if piel is None:
                continue
            jv, wv = _top4(pares, n)
            pieles.append((pos, uv, tex, jv[cp], wv[cp], bind))
            rig.pedidos.update(malla.pedidos)
        rig.texturas.update({k: v for k, v in malla.texturas.items() if v is not None})
        _completar_pieles(rig, pieles)

    # ---- animaciones
    for pila in [o for o in objetos if o[0] == "AnimationStack"]:
        capas = [s for s, _ in hijos.get(pila[1][0], []) if s in por_id and por_id[s][0] == "AnimationLayer"]
        curvas, fin = {}, 0.0
        for capa in capas[:1]:
            for cn, _ in hijos.get(capa, []):
                if cn not in por_id or por_id[cn][0] != "AnimationCurveNode":
                    continue
                destino = next(((m, pr) for m, pr in padres.get(cn, []) if m in idx and pr), None)
                if not destino:
                    continue
                defecto = formatos._p70(por_id[cn])
                for cv, prop in hijos.get(cn, []):
                    c = por_id.get(cv)
                    if c is None or c[0] != "AnimationCurve" or not prop:
                        continue
                    kt = formatos._hijo(c, "KeyTime")
                    kv = formatos._hijo(c, "KeyValueFloat")
                    if kt is None or kv is None:
                        continue
                    ts = np.asarray(kt[1][0], dtype=np.float64) / 46186158000
                    eje_i = "XYZ".index(prop[-1]) if prop[-1] in "XYZ" else 0
                    curvas.setdefault(destino, {})[eje_i] = (ts, np.asarray(kv[1][0], dtype=np.float64))
                    fin = max(fin, ts.max() if len(ts) else 0)
                for k in range(3):
                    d = defecto.get(f"d|{'XYZ'[k]}")
                    if d is not None and k not in curvas.get(destino, {}):
                        curvas.setdefault(destino, {})[k] = (np.array([0.0]), np.array([float(d[0])]))
        if not curvas:
            continue
        inicio = min(ts.min() for e in curvas.values() for ts, _ in e.values() if len(ts))
        tiempos = np.arange(max(1, int(round((fin - inicio) * FPS)) + 1)) / FPS
        canales = {}
        for m in {mm for mm, _ in curvas}:
            local(m)
            p = cache_p70[m]
            n = len(tiempos)
            valores = {}
            for prop, defecto in (("Lcl Translation", (0, 0, 0)), ("Lcl Rotation", (0, 0, 0)), ("Lcl Scaling", (1, 1, 1))):
                base = np.tile([float(x) for x in p.get(prop, defecto)[:3]], (n, 1))
                for k, (ts, vs) in curvas.get((m, prop), {}).items():
                    base[:, k] = np.interp(tiempos + inicio, ts, vs)
                valores[prop] = base
            mats = _locales_fbx(p, valores)
            if rig.huesos[idx[m]].padre is None:
                mats = (ejes @ _mundo_fbx(m, por_id, padres, local) @ np.linalg.inv(local(m))) @ mats
            tr, ro, es = animaciones.descomponer(mats)
            canales[idx[m]] = {"t": tr, "r": ro, "s": es}
        for i, h in enumerate(rig.huesos):
            if i not in canales:
                n = len(tiempos)
                canales[i] = {"t": np.tile(h.t, (n, 1)), "r": np.tile(h.rotacion, (n, 1)), "s": np.tile(h.escala, (n, 1))}
        nombre = formatos._nombre_fbx(pila[1][1]) or f"anim{len(rig.animaciones) + 1}"
        rig.animaciones.append((nombre, tiempos, canales))
    return rig


def _rot_lote(grados, orden):
    x, y, z = (np.radians(grados[:, i]) for i in range(3))
    n = len(x)
    def base(c, s, eje):
        m = np.zeros((n, 4, 4))
        m[:, 3, 3] = 1
        i, j = [(1, 2), (0, 2), (0, 1)][eje]
        k = 3 - i - j
        m[:, k, k] = 1
        m[:, i, i] = c
        m[:, j, j] = c
        m[:, i, j] = -s if eje != 1 else s
        m[:, j, i] = s if eje != 1 else -s
        return m
    rx, ry, rz = base(np.cos(x), np.sin(x), 0), base(np.cos(y), np.sin(y), 1), base(np.cos(z), np.sin(z), 2)
    m = {"x": rx, "y": ry, "z": rz}
    r = np.tile(np.eye(4), (n, 1, 1))
    for e in ["xyz", "xzy", "yzx", "yxz", "zxy", "zyx"][orden if 0 <= orden < 6 else 0]:
        r = m[e] @ r
    return r


def _locales_fbx(p, valores):
    """Matrices locales de un Model para muchos cuadros a la vez."""
    def v(k, d=(0, 0, 0)):
        return [float(x) for x in p.get(k, d)[:3]]

    T, E = formatos._traslacion, formatos._euler
    orden = int(p.get("RotationOrder", [0])[0]) if "RotationOrder" in p else 0
    a = T(v("RotationOffset")) @ T(v("RotationPivot")) @ E(v("PreRotation"))
    b = (np.linalg.inv(E(v("PostRotation"))) @ T([-x for x in v("RotationPivot")]) @ T(v("ScalingOffset"))
         @ T(v("ScalingPivot")))
    c = T([-x for x in v("ScalingPivot")])
    n = len(valores["Lcl Translation"])
    tr = np.tile(np.eye(4), (n, 1, 1))
    tr[:, :3, 3] = valores["Lcl Translation"]
    es = np.tile(np.eye(4), (n, 1, 1))
    es[:, [0, 1, 2], [0, 1, 2]] = valores["Lcl Scaling"]
    return tr @ a @ _rot_lote(valores["Lcl Rotation"], orden) @ b @ es @ c


def _mundo_fbx(m, por_id, padres, local):
    """Matriz de mundo del padre de m (lo que queda arriba del esqueleto)."""
    p = next((x for x, _ in padres.get(m, []) if x in por_id and por_id[x][0] == "Model"), None)
    acumulada = np.eye(4)
    while p is not None:
        acumulada = local(p) @ acumulada
        p = next((x for x, _ in padres.get(p, []) if x in por_id and por_id[x][0] == "Model"), None)
    return acumulada @ local(m)


def rig_de(datos, nombre=""):
    """Rig de un archivo de Zomboid, o None si no tiene esqueleto."""
    try:
        if datos[:4] == b"xof ":
            return rig_x(datos)
        if datos[:18] == b"Kaydara FBX Binary":
            return rig_fbx(datos)
    except formatos.FormatoNoSoportado:
        return None
    return None
