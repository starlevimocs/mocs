"""Lectores de mallas 3D: FBX binario, DirectX .x (texto y binario), OBJ+MTL y glTF/GLB.

Todos devuelven una Malla con triángulos agrupados por pieza y por material.
Las texturas quedan como "pedidos" (nombre de archivo) que después resuelve quien llama,
salvo las que vienen incrustadas en el propio archivo.
"""
import io
import json
import math
import re
import struct
import zlib

import numpy as np
from PIL import Image

from nucleo import Malla


class FormatoNoSoportado(ValueError):
    pass


def leer_malla(datos, nombre=""):
    """Detecta el formato por el contenido y devuelve una Malla."""
    n = nombre.lower()
    if datos[:18] == b"Kaydara FBX Binary":
        return leer_fbx(datos)
    if datos[:4] == b"glTF":
        return leer_gltf(datos)
    if datos[:4] == b"xof ":
        return leer_x(datos)
    if n.endswith(".gltf"):
        return leer_gltf(datos)
    if n.endswith(".fbx"):
        raise FormatoNoSoportado("FBX en texto (ASCII) todavía no se lee; el original se extrae igual.")
    if n.endswith(".obj"):
        return leer_obj(datos.decode("utf-8", "ignore"))
    raise FormatoNoSoportado("Formato de malla desconocido.")


# =============================================================== utilidades
def _triangular(cuentas):
    """Índices de abanico para polígonos de 'cuentas' vértices consecutivos."""
    cuentas = np.asarray(cuentas, dtype=np.int64)
    inicios = np.concatenate([[0], np.cumsum(cuentas)[:-1]])
    tris = np.maximum(cuentas - 2, 0)
    total = int(tris.sum())
    if total == 0:
        return np.zeros((0, 3), dtype=np.int64), np.zeros(0, dtype=np.int64)
    poligono = np.repeat(np.arange(len(cuentas)), tris)
    base = np.repeat(inicios, tris)
    j = np.arange(total) - np.repeat(np.cumsum(tris) - tris, tris) + 1
    return np.stack([base, base + j, base + j + 1], axis=1), poligono


def _euler(grados, orden=0):
    """Matriz 4x4 de una rotación de Euler en grados (orden FBX: 0=XYZ ...)."""
    x, y, z = (math.radians(a) for a in grados)
    cx, sx, cy, sy, cz, sz = math.cos(x), math.sin(x), math.cos(y), math.sin(y), math.cos(z), math.sin(z)
    rx = np.array([[1, 0, 0, 0], [0, cx, -sx, 0], [0, sx, cx, 0], [0, 0, 0, 1]])
    ry = np.array([[cy, 0, sy, 0], [0, 1, 0, 0], [-sy, 0, cy, 0], [0, 0, 0, 1]])
    rz = np.array([[cz, -sz, 0, 0], [sz, cz, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1]])
    m = {"x": rx, "y": ry, "z": rz}
    secuencia = ["xyz", "xzy", "yzx", "yxz", "zxy", "zyx"][orden if 0 <= orden < 6 else 0]
    r = np.eye(4)
    for eje in secuencia:  # el primero se aplica primero
        r = m[eje] @ r
    return r


def _traslacion(v):
    m = np.eye(4)
    m[:3, 3] = v
    return m


def _escala(v):
    return np.diag([v[0], v[1], v[2], 1.0])


def _aplicar(m, puntos):
    return puntos @ m[:3, :3].T + m[:3, 3]


def imagen_de_bytes(datos):
    try:
        return Image.open(io.BytesIO(datos)).convert("RGBA")
    except Exception:
        return None


# =============================================================== FBX binario
def _fbx_nodos(d):
    version = struct.unpack_from("<I", d, 23)[0]
    grande = version >= 7500
    cab = "<QQQ" if grande else "<III"
    tam = struct.calcsize(cab)

    def nodo(i):
        fin, nprops, _ = struct.unpack_from(cab, d, i)
        i += tam
        if fin == 0:
            return None, i
        largo = d[i]
        nombre = d[i + 1:i + 1 + largo].decode("ascii", "replace")
        i += 1 + largo
        props = []
        for _ in range(nprops):
            t = chr(d[i])
            i += 1
            if t in "fdlib":
                n, cod, clen = struct.unpack_from("<III", d, i)
                i += 12
                crudo = d[i:i + clen]
                i += clen
                if cod == 1:
                    crudo = zlib.decompress(crudo)
                tipo = {"f": "<f4", "d": "<f8", "l": "<i8", "i": "<i4", "b": "u1"}[t]
                props.append(np.frombuffer(crudo, dtype=tipo, count=n))
            elif t in "SR":
                n = struct.unpack_from("<I", d, i)[0]
                i += 4
                v = d[i:i + n]
                i += n
                props.append(v.decode("utf-8", "replace") if t == "S" else bytes(v))
            else:
                f = {"Y": "<h", "C": "<?", "I": "<i", "F": "<f", "D": "<d", "L": "<q"}[t]
                props.append(struct.unpack_from(f, d, i)[0])
                i += struct.calcsize(f)
        hijos = []
        while i < fin:
            h, i2 = nodo(i)
            if h is None:
                i = i2
                break
            hijos.append(h)
            i = i2
        return (nombre, props, hijos), fin

    raiz, i = [], 27
    while i < len(d) - tam:
        n, i = nodo(i)
        if n is None:
            break
        raiz.append(n)
    return raiz


def _hijo(nodo, nombre):
    for h in nodo[2]:
        if h[0] == nombre:
            return h
    return None


def _p70(nodo):
    r = {}
    p = _hijo(nodo, "Properties70")
    for h in (p[2] if p else []):
        if h[0] == "P" and h[1]:
            r[h[1][0]] = h[1][4:]
    return r


def _nombre_fbx(s):
    return s.split("\x00\x01")[0].split("::")[-1] if isinstance(s, str) else str(s)


def leer_fbx(datos):
    nodos = _fbx_nodos(datos)
    top = {n[0]: n for n in nodos}
    objetos = top.get("Objects", ("", [], []))[2]
    conexiones = top.get("Connections", ("", [], []))[2]
    ajustes = _p70(top["GlobalSettings"]) if "GlobalSettings" in top else {}

    por_id = {}
    for o in objetos:
        if o[1]:
            por_id[o[1][0]] = o
    padres, hijos_de = {}, {}
    for c in conexiones:
        if c[0] != "C" or len(c[1]) < 3:
            continue
        src, dst = c[1][1], c[1][2]
        padres.setdefault(src, []).append(dst)
        hijos_de.setdefault(dst, []).append((src, c[1][3] if len(c[1]) > 3 else None))

    # ---- transformaciones de los nodos Model
    cache = {}

    def mundo(mid):
        if mid in cache:
            return cache[mid]
        m = por_id.get(mid)
        if m is None or m[0] != "Model":
            return np.eye(4)
        p = _p70(m)
        orden = int(p.get("RotationOrder", [0])[0]) if "RotationOrder" in p else 0
        v = lambda k, d=(0, 0, 0): [float(x) for x in p.get(k, d)[:3]]  # noqa: E731
        local = (_traslacion(v("Lcl Translation")) @ _traslacion(v("RotationOffset")) @ _traslacion(v("RotationPivot"))
                 @ _euler(v("PreRotation")) @ _euler(v("Lcl Rotation"), orden) @ np.linalg.inv(_euler(v("PostRotation")))
                 @ _traslacion([-x for x in v("RotationPivot")]) @ _traslacion(v("ScalingOffset"))
                 @ _traslacion(v("ScalingPivot")) @ _escala(v("Lcl Scaling", (1, 1, 1)))
                 @ _traslacion([-x for x in v("ScalingPivot")]))
        padre = next((x for x in padres.get(mid, []) if x in por_id and por_id[x][0] == "Model"), None)
        cache[mid] = r = (mundo(padre) if padre is not None else np.eye(4)) @ local
        return r

    def geometrica(mid):
        p = _p70(por_id[mid])
        v = lambda k, d=(0, 0, 0): [float(x) for x in p.get(k, d)[:3]]  # noqa: E731
        return (_traslacion(v("GeometricTranslation")) @ _euler(v("GeometricRotation"))
                @ _escala(v("GeometricScaling", (1, 1, 1))))

    # ---- ejes: se pasa todo a Y arriba
    def eje(k, signo, defecto):
        i = int(ajustes.get(k, [defecto])[0])
        s = int(ajustes.get(signo, [1])[0])
        e = np.zeros(3)
        e[i] = s
        return e

    arriba, frente, lado = eje("UpAxis", "UpAxisSign", 1), eje("FrontAxis", "FrontAxisSign", 2), eje("CoordAxis", "CoordAxisSign", 0)
    ejes = np.eye(4)
    ejes[:3, :3] = np.stack([lado, arriba, frente])
    if np.linalg.det(ejes[:3, :3]) < 0:
        ejes[2, :3] *= -1

    malla = Malla()
    malla.esquinas_fbx = []  # (geometría, vértice de control de cada esquina), en el orden de malla.bloques
    unidad = float(ajustes.get("UnitScaleFactor", [1.0])[0] or 1.0)
    malla.metros_por_unidad = unidad / 100.0

    # ---- texturas por material
    def textura_de_material(mat_id):
        for src, _prop in hijos_de.get(mat_id, []):
            t = por_id.get(src)
            if t is None or t[0] != "Texture":
                continue
            archivo = ""
            for k in ("RelativeFilename", "FileName"):
                h = _hijo(t, k)
                if h and h[1] and h[1][0]:
                    archivo = h[1][0]
                    break
            for vsrc, _ in hijos_de.get(src, []):
                v = por_id.get(vsrc)
                if v is not None and v[0] == "Video":
                    c = _hijo(v, "Content")
                    if c and c[1] and isinstance(c[1][0], bytes) and len(c[1][0]) > 16:
                        im = imagen_de_bytes(c[1][0])
                        if im is not None:
                            return archivo or "incrustada", im
            return archivo, None
        return "", None

    for gid, g in por_id.items():
        if g[0] != "Geometry" or len(g[1]) < 3 or g[1][2] != "Mesh":
            continue
        vh, ph = _hijo(g, "Vertices"), _hijo(g, "PolygonVertexIndex")
        if not vh or not ph:
            continue
        v = np.asarray(vh[1][0], dtype=np.float64).reshape(-1, 3)
        pvi = np.asarray(ph[1][0], dtype=np.int64)
        fin = pvi < 0
        indices = np.where(fin, ~pvi, pvi)
        ends = np.nonzero(fin)[0]
        cuentas = np.diff(np.concatenate([[-1], ends]))
        tris, poligono = _triangular(cuentas)
        if not len(tris):
            continue

        uv = np.zeros((len(pvi), 2))
        capa = _hijo(g, "LayerElementUV")
        if capa:
            datos_uv = np.asarray(_hijo(capa, "UV")[1][0], dtype=np.float64).reshape(-1, 2)
            mapeo = (_hijo(capa, "MappingInformationType") or ("", [""]))[1][0]
            ref = (_hijo(capa, "ReferenceInformationType") or ("", [""]))[1][0]
            idx_uv = _hijo(capa, "UVIndex")
            sel = np.arange(len(pvi)) if mapeo == "ByPolygonVertex" else indices
            if ref == "IndexToDirect" and idx_uv:
                sel = np.asarray(idx_uv[1][0], dtype=np.int64)[sel]
            sel = np.clip(sel, 0, len(datos_uv) - 1)
            uv = datos_uv[sel].copy()
            uv[:, 1] = 1 - uv[:, 1]

        mats = np.zeros(len(cuentas), dtype=np.int64)
        capa = _hijo(g, "LayerElementMaterial")
        if capa and _hijo(capa, "Materials"):
            m = np.asarray(_hijo(capa, "Materials")[1][0], dtype=np.int64)
            modo = (_hijo(capa, "MappingInformationType") or ("", [""]))[1][0]
            if modo == "ByPolygon" and len(m) == len(cuentas):
                mats = m
            elif len(m):
                mats[:] = m[0]

        for mid in [x for x in padres.get(gid, []) if x in por_id and por_id[x][0] == "Model"] or [None]:
            transf = ejes @ (mundo(mid) @ geometrica(mid) if mid is not None else np.eye(4))
            pos = _aplicar(transf, v)[indices]
            pieza = _nombre_fbx(por_id[mid][1][1]) if mid is not None else _nombre_fbx(g[1][1])
            materiales = [s for s, _ in hijos_de.get(mid, []) if s in por_id and por_id[s][0] == "Material"]
            for k in np.unique(mats[poligono]):
                sel = tris[mats[poligono] == k]
                clave = f"{pieza}#{k}"
                if 0 <= k < len(materiales):
                    archivo, im = textura_de_material(materiales[k])
                    nombre_mat = _nombre_fbx(por_id[materiales[k]][1][1])
                else:
                    archivo, im, nombre_mat = "", None, "material"
                clave = nombre_mat or clave
                malla.pedir_textura(clave, archivo, im)
                malla.agregar(pos[sel], uv[sel], clave, pieza)
                malla.esquinas_fbx.append((gid, indices[sel]))
    if not malla.bloques:
        raise FormatoNoSoportado("El FBX no tiene mallas (puede ser solo un esqueleto o una animación).")
    return malla


# =============================================================== DirectX .x
_BIN = {10: "{", 11: "}", 12: "(", 13: ")", 14: "[", 15: "]", 16: "<", 17: ">", 18: ".", 19: ",", 20: ";",
        31: "template", 40: "WORD", 41: "DWORD", 42: "FLOAT", 43: "DOUBLE", 44: "CHAR", 45: "UCHAR",
        46: "SWORD", 47: "SDWORD", 48: "VOID", 49: "LPSTR", 50: "UNICODE", 51: "CSTRING", 52: "array"}


def _x_descomprimir(d):
    """Formato tzip/bzip (MSZIP): bloques deflate que usan el anterior como diccionario."""
    i, salida, previo = 16 + 6, bytearray(), b""
    while i + 6 <= len(d):
        _, comp = struct.unpack_from("<HH", d, i)
        if d[i + 4:i + 6] != b"CK":
            raise FormatoNoSoportado(".x comprimido con formato desconocido.")
        dec = zlib.decompressobj(-15, zdict=previo) if previo else zlib.decompressobj(-15)
        bloque = dec.decompress(d[i + 6:i + 4 + comp])
        salida += bloque
        previo = bloque[-32768:]
        i += 4 + comp
    return d[:8] + d[8:12].replace(b"zip", b"xt ").replace(b"tzip", b"txt ").replace(b"bzip", b"bin ") + d[12:16] + bytes(salida)


def _x_fichas_binarias(d, doble):
    fichas, i, f = [], 16, "<d" if doble else "<f"
    tf = 8 if doble else 4
    while i + 2 <= len(d):
        t = struct.unpack_from("<H", d, i)[0]
        i += 2
        if t == 1:
            n = struct.unpack_from("<I", d, i)[0]
            fichas.append(d[i + 4:i + 4 + n].decode("ascii", "replace"))
            i += 4 + n
        elif t == 2:
            n = struct.unpack_from("<I", d, i)[0]
            fichas.append('"' + d[i + 4:i + 4 + n].decode("latin-1") + '"')
            i += 4 + n + 2
        elif t == 3:
            fichas.append(str(struct.unpack_from("<I", d, i)[0]))
            i += 4
        elif t == 5:
            i += 16
        elif t == 6:
            n = struct.unpack_from("<I", d, i)[0]
            fichas += [str(x) for x in struct.unpack_from(f"<{n}I", d, i + 4)]
            i += 4 + 4 * n
        elif t == 7:
            n = struct.unpack_from("<I", d, i)[0]
            fichas += [repr(x) for x in struct.unpack_from(f"<{n}{f[1]}", d, i + 4)]
            i += 4 + tf * n
        elif t in (10, 11):
            fichas.append(_BIN[t])
        elif t in _BIN:
            if t >= 31:
                fichas.append(_BIN[t])
        else:
            raise FormatoNoSoportado(f".x binario con dato desconocido ({t}).")
    return fichas


def _es_numero(s):
    try:
        float(s)
        return True
    except ValueError:
        return False


def _x_arbol(fichas):
    it = iter(fichas)

    def bloque():
        datos, hijos, previas = [], [], []
        for f in it:
            if f == "{":
                # Cabecera = hasta dos identificadores (no números ni textos) antes de "{".
                k = 0
                while k < 2 and k < len(previas) and not _es_numero(previas[-1 - k]) and not previas[-1 - k].startswith('"'):
                    k += 1
                cab = previas[len(previas) - k:]
                datos += previas[:len(previas) - k]
                previas = []
                tipo = cab[0] if cab else ""
                nombre = cab[1] if len(cab) > 1 else ""
                d, h = bloque()
                hijos.append((tipo, nombre, d, h))
            elif f == "}":
                break
            else:
                previas.append(f)
        datos += previas
        return datos, hijos

    return bloque()


def _mat_x(datos):
    m = np.array([float(x) for x in datos[:16]]).reshape(4, 4)
    return m  # DirectX: vector fila, traslación en la última fila


def leer_x(d):
    formato = d[8:12]
    if formato in (b"tzip", b"bzip"):
        d = _x_descomprimir(d)
        formato = d[8:12]
    if formato == b"bin ":
        fichas = _x_fichas_binarias(d, d[12:16] == b"0064")
    else:
        texto = d[16:].decode("latin-1")
        texto = re.sub(r"(//|#)[^\n]*", "", texto)
        fichas = re.findall(r'"[^"]*"|<[^>]*>|[{}]|[^\s{};,"<>\[\]]+', texto)
    datos, hijos = _x_arbol(fichas)
    malla = Malla()
    materiales = {}
    for tipo, nombre, dd, hh in hijos:
        if tipo == "Material":
            materiales[nombre] = (dd, hh)

    def recorrer(nodos, matriz, marco):
        for tipo, nombre, dd, hh in nodos:
            if tipo == "Frame":
                m = matriz
                for t2, _, d2, _ in hh:
                    if t2 == "FrameTransformMatrix":
                        m = _mat_x(d2) @ matriz
                recorrer(hh, m, nombre or marco)
            elif tipo == "Mesh":
                _x_malla(nombre or marco, dd, hh, matriz, malla, materiales)

    recorrer(hijos, np.eye(4), "modelo")
    if not malla.bloques:
        raise FormatoNoSoportado("El .x no tiene mallas.")
    return malla


def _x_malla(pieza, datos, hijos, m, malla, materiales):
    it = iter(datos)
    n = int(float(next(it)))
    v = np.array([float(next(it)) for _ in range(n * 3)]).reshape(n, 3)
    v = v @ m[:3, :3] + m[3, :3]
    v[:, 2] *= -1  # DirectX es zurdo
    caras, cuentas = [], []
    for _ in range(int(float(next(it)))):
        k = int(float(next(it)))
        cara = [int(float(next(it))) for _ in range(k)]
        caras += cara[::-1]
        cuentas.append(k)
    caras = np.array(caras, dtype=np.int64)
    uv = np.zeros((n, 2))
    mats = np.zeros(len(cuentas), dtype=np.int64)
    lista = []
    for tipo, _, dd, hh in hijos:
        if tipo == "MeshTextureCoords":
            k = int(float(dd[0]))
            uv = np.array([float(x) for x in dd[1:1 + 2 * k]]).reshape(k, 2)
        elif tipo == "MeshMaterialList":
            nmat, nidx = int(float(dd[0])), int(float(dd[1]))
            idx = [int(float(x)) for x in dd[2:2 + nidx]]
            if idx:
                mats = np.array((idx * len(cuentas))[:len(cuentas)] if len(idx) < len(cuentas) else idx[:len(cuentas)])
            for t2, n2, d2, h2 in hh:
                if t2 == "Material":
                    lista.append((n2, d2, h2))
                elif t2 == "" and d2:
                    ref = d2[0]
                    lista.append((ref, *materiales.get(ref, ([], []))))
            lista = lista[:nmat] if nmat else lista
    tris, poligono = _triangular(cuentas)
    if not len(tris):
        return
    for k in np.unique(mats[poligono]):
        sel = caras[tris[mats[poligono] == k]]
        if 0 <= k < len(lista):
            nombre_mat, _, hh = lista[k]
            archivo = ""
            for t2, _, d2, _ in hh:
                if t2 == "TextureFilename" and d2:
                    archivo = d2[0].strip('"')
            clave = nombre_mat or f"{pieza}#{k}"
        else:
            archivo, clave = "", f"{pieza}#{k}"
        malla.pedir_textura(clave, archivo, None)
        malla.agregar(v[sel], uv[np.clip(sel, 0, len(uv) - 1)], clave, pieza)


# =============================================================== OBJ + MTL
def leer_mtl(texto):
    """{material: archivo de textura}"""
    r, actual = {}, None
    for linea in texto.splitlines():
        p = linea.strip().split()
        if not p:
            continue
        if p[0] == "newmtl":
            actual = " ".join(p[1:])
            r.setdefault(actual, "")
        elif p[0].lower() == "map_kd" and actual is not None:
            r[actual] = p[-1]
    return r


def leer_obj(texto, mtl=None):
    """mtl: función que recibe el nombre de un .mtl y devuelve su texto (o None)."""
    v, vt, malla = [], [], Malla()
    materiales, mat, pieza = {}, "material", "modelo"
    grupos = {}
    for linea in texto.splitlines():
        p = linea.split()
        if not p:
            continue
        c = p[0]
        if c == "v":
            v.append([float(x) for x in p[1:4]])
        elif c == "vt":
            vt.append([float(p[1]), 1 - float(p[2]) if len(p) > 2 else 0.0])
        elif c == "f":
            iv, it = [], []
            for punta in p[1:]:
                campos = punta.split("/")
                i = int(campos[0])
                iv.append(i - 1 if i > 0 else len(v) + i)
                if len(campos) > 1 and campos[1]:
                    j = int(campos[1])
                    it.append(j - 1 if j > 0 else len(vt) + j)
                else:
                    it.append(-1)
            g = grupos.setdefault((pieza, mat), ([], [], []))
            g[0].extend(iv)
            g[1].extend(it)
            g[2].append(len(iv))
        elif c in ("o", "g") and len(p) > 1:
            pieza = " ".join(p[1:])
        elif c == "usemtl":
            mat = " ".join(p[1:]) or "material"
        elif c == "mtllib" and mtl:
            texto_mtl = mtl(" ".join(p[1:]))
            if texto_mtl:
                materiales.update(leer_mtl(texto_mtl))
    v = np.array(v or [[0, 0, 0]], dtype=np.float64)
    vt = np.array(vt + [[0, 0]], dtype=np.float64)  # el último sirve para "sin UV"
    for (pz, mt), (iv, it, cuentas) in grupos.items():
        tris, _ = _triangular(cuentas)
        if not len(tris):
            continue
        iv, it = np.array(iv), np.array(it)
        it[it < 0] = len(vt) - 1
        malla.pedir_textura(mt, materiales.get(mt, ""), None)
        malla.agregar(v[iv[tris]], vt[it[tris]], mt, pz)
    if not malla.bloques:
        raise FormatoNoSoportado("El OBJ no tiene caras.")
    return malla


# =============================================================== glTF / GLB
_COMP = {5120: "i1", 5121: "u1", 5122: "<i2", 5123: "<u2", 5125: "<u4", 5126: "<f4"}
_TAM = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}


def leer_gltf(datos, externo=None):
    """externo: función que devuelve los bytes de un archivo referenciado por 'uri'."""
    binario = b""
    if datos[:4] == b"glTF":
        i, js = 12, None
        while i + 8 <= len(datos):
            largo, tipo = struct.unpack_from("<I4s", datos, i)
            trozo = datos[i + 8:i + 8 + largo]
            if tipo == b"JSON":
                js = json.loads(trozo.decode("utf-8"))
            elif tipo == b"BIN\x00":
                binario = trozo
            i += 8 + largo
    else:
        js = json.loads(datos.decode("utf-8-sig"))

    buffers = []
    for b in js.get("buffers", []):
        uri = b.get("uri")
        if uri is None:
            buffers.append(binario)
        elif uri.startswith("data:"):
            import base64
            buffers.append(base64.b64decode(uri.split(",", 1)[1]))
        else:
            buffers.append(externo(uri) if externo else b"")

    def vista(i):
        bv = js["bufferViews"][i]
        o = bv.get("byteOffset", 0)
        return buffers[bv["buffer"]][o:o + bv["byteLength"]], bv.get("byteStride")

    def accesor(i):
        a = js["accessors"][i]
        comps = _TAM[a["type"]]
        dt = np.dtype(_COMP[a["componentType"]])
        if "bufferView" not in a:
            return np.zeros((a["count"], comps))
        crudo, paso = vista(a["bufferView"])
        o = a.get("byteOffset", 0)
        paso = paso or dt.itemsize * comps
        arr = np.ndarray((a["count"], comps), dtype=dt, buffer=crudo, offset=o, strides=(paso, dt.itemsize))
        arr = arr.astype(np.float64)
        if a.get("normalized"):
            arr /= float(np.iinfo(dt).max)
        return arr

    def imagen(i):
        img = js["images"][i]
        if "bufferView" in img:
            return imagen_de_bytes(bytes(vista(img["bufferView"])[0])), img.get("name", f"imagen{i}")
        uri = img.get("uri", "")
        if uri.startswith("data:"):
            import base64
            return imagen_de_bytes(base64.b64decode(uri.split(",", 1)[1])), f"imagen{i}"
        return None, uri

    def material(i):
        if i is None:
            return "material", "", None
        m = js["materials"][i]
        nombre = m.get("name") or f"material{i}"
        pbr = m.get("pbrMetallicRoughness", {})
        t = pbr.get("baseColorTexture")
        if t is not None:
            src = js["textures"][t["index"]].get("source")
            if src is not None:
                im, archivo = imagen(src)
                return nombre, archivo, im
        color = pbr.get("baseColorFactor", [0.8, 0.8, 0.8, 1])
        return nombre, "", Image.new("RGBA", (4, 4), tuple(int(max(0, min(1, c)) * 255) for c in color))

    malla = Malla()

    def matriz(n):
        if "matrix" in n:
            return np.array(n["matrix"], dtype=np.float64).reshape(4, 4).T
        t = n.get("translation", [0, 0, 0])
        x, y, z, w = n.get("rotation", [0, 0, 0, 1])
        r = np.eye(4)
        r[:3, :3] = [[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]]
        return _traslacion(t) @ r @ _escala(n.get("scale", [1, 1, 1]))

    def recorrer(i, padre):
        n = js["nodes"][i]
        m = padre @ matriz(n)
        if "mesh" in n:
            me = js["meshes"][n["mesh"]]
            pieza = n.get("name") or me.get("name") or f"pieza{i}"
            for p in me.get("primitives", []):
                if p.get("mode", 4) != 4 or "POSITION" not in p["attributes"]:
                    continue
                pos = _aplicar(m, accesor(p["attributes"]["POSITION"])[:, :3])
                uv = accesor(p["attributes"]["TEXCOORD_0"]) if "TEXCOORD_0" in p["attributes"] else np.zeros((len(pos), 2))
                idx = accesor(p["indices"])[:, 0].astype(np.int64) if "indices" in p else np.arange(len(pos))
                idx = idx[: len(idx) // 3 * 3].reshape(-1, 3)
                nombre, archivo, im = material(p.get("material"))
                malla.pedir_textura(nombre, archivo, im)
                malla.agregar(pos[idx], uv[idx], nombre, pieza)
        for h in n.get("children", []):
            recorrer(h, m)

    escena = js.get("scenes", [{}])[js.get("scene", 0)] if js.get("scenes") else {"nodes": range(len(js.get("nodes", [])))}
    for i in escena.get("nodes", []):
        recorrer(i, np.eye(4))
    if not malla.bloques:
        raise FormatoNoSoportado("El glTF no tiene mallas.")
    return malla
