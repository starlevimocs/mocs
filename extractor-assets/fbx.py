"""Escritor de FBX binario 7.4 con texturas incrustadas y animaciones.

Cada hueso del rig es un Model (Null o Mesh) con su malla; las animaciones
son curvas sobre la traslación, rotación y escala de cada uno.
"""
import io
import struct
import time
import zlib

import numpy as np

VERSION = 7400
SEGUNDO = 46186158000  # unidades de tiempo de FBX por segundo


class L(int):
    """Entero de 64 bits."""


class I(int):  # noqa: E742
    """Entero de 32 bits."""


def _prop(v):
    if isinstance(v, bool):
        return b"C" + struct.pack("<?", v)
    if isinstance(v, L):
        return b"L" + struct.pack("<q", v)
    if isinstance(v, I):
        return b"I" + struct.pack("<i", v)
    if isinstance(v, int):
        return (b"I" + struct.pack("<i", v)) if -2 ** 31 <= v < 2 ** 31 else (b"L" + struct.pack("<q", v))
    if isinstance(v, float):
        return b"D" + struct.pack("<d", v)
    if isinstance(v, str):
        b = v.encode("utf-8")
        return b"S" + struct.pack("<I", len(b)) + b
    if isinstance(v, (bytes, bytearray)):
        return b"R" + struct.pack("<I", len(v)) + bytes(v)
    if isinstance(v, np.ndarray):
        tipo = {"float64": b"d", "float32": b"f", "int32": b"i", "int64": b"l"}[str(v.dtype)]
        crudo = np.ascontiguousarray(v).tobytes()
        if len(crudo) > 128:
            comp = zlib.compress(crudo, 6)
            return tipo + struct.pack("<III", v.size, 1, len(comp)) + comp
        return tipo + struct.pack("<III", v.size, 0, len(crudo)) + crudo
    raise TypeError(type(v))


class Nodo:
    def __init__(self, nombre, *props, hijos=None):
        self.nombre, self.props, self.hijos = nombre, list(props), list(hijos or [])

    def add(self, nombre, *props):
        h = Nodo(nombre, *props)
        self.hijos.append(h)
        return h

    def escribir(self, out):
        inicio = out.tell()
        out.write(b"\0" * 12)
        nb = self.nombre.encode()
        out.write(bytes([len(nb)]) + nb)
        pi = out.tell()
        for p in self.props:
            out.write(_prop(p))
        largo_props = out.tell() - pi
        for h in self.hijos:
            h.escribir(out)
        if self.hijos or not self.props:
            out.write(b"\0" * 13)
        fin = out.tell()
        out.seek(inicio)
        out.write(struct.pack("<III", fin, len(self.props), largo_props))
        out.seek(fin)


def _p70(*ps):
    n = Nodo("Properties70")
    for p in ps:
        n.add("P", *p)
    return n


def _sello():
    t = time.gmtime()
    n = Nodo("CreationTimeStamp")
    n.add("Version", 1000)
    for k, v in (("Year", t.tm_year), ("Month", t.tm_mon), ("Day", t.tm_mday), ("Hour", t.tm_hour),
                 ("Minute", t.tm_min), ("Second", t.tm_sec), ("Millisecond", 0)):
        n.add(k, v)
    return n


def escribir(rig, ruta, preparar_imagen):
    """rig: animaciones.Rig ya escalado (1 unidad = 1 metro)."""
    ids = iter(range(3_000_000_000, 4_000_000_000))
    objetos, conexiones = Nodo("Objects"), Nodo("Connections")
    cuenta = {"Model": 0, "Geometry": 0, "Material": 0, "Texture": 0, "Video": 0,
              "AnimationStack": 0, "AnimationLayer": 0, "AnimationCurveNode": 0, "AnimationCurve": 0}

    def conectar(tipo, a, b, prop=None):
        conexiones.add("C", tipo, L(a), L(b), *( [prop] if prop else []))

    # ---- materiales (uno por textura)
    materiales = {}
    for i, (clave, im) in enumerate(sorted(rig.texturas.items(), key=lambda x: str(x[0])), 1):
        b = io.BytesIO()
        preparar_imagen(im).save(b, "PNG")
        archivo = f"Textura{i}.png"
        mid, tid, vid = next(ids), next(ids), next(ids)
        m = objetos.add("Material", L(mid), f"Material{i}\x00\x01Material", "")
        m.add("Version", 102)
        m.add("ShadingModel", "phong")
        m.add("MultiLayer", 0)
        m.hijos.append(_p70(("DiffuseColor", "Color", "", "A", 1.0, 1.0, 1.0),
                            ("TransparencyFactor", "Number", "", "A", 0.0)))
        t = objetos.add("Texture", L(tid), f"Textura{i}\x00\x01Texture", "")
        t.add("Type", "TextureVideoClip")
        t.add("Version", 202)
        t.add("TextureName", f"Textura{i}\x00\x01Texture")
        t.hijos.append(_p70(("UseMaterial", "bool", "", "", 1)))
        t.add("Media", f"Textura{i}\x00\x01Video")
        t.add("FileName", archivo)
        t.add("RelativeFilename", archivo)
        t.add("ModelUVTranslation", 0.0, 0.0)
        t.add("ModelUVScaling", 1.0, 1.0)
        t.add("Texture_Alpha_Source", "None")
        t.add("Cropping", 0, 0, 0, 0)
        v = objetos.add("Video", L(vid), f"Textura{i}\x00\x01Video", "Clip")
        v.add("Type", "Clip")
        v.hijos.append(_p70(("Path", "KString", "XRefUrl", "", archivo)))
        v.add("UseMipMap", 0)
        v.add("Filename", archivo)
        v.add("RelativeFilename", archivo)
        v.add("Content", b.getvalue())
        conectar("OO", vid, tid)
        conectar("OP", tid, mid, "DiffuseColor")
        materiales[clave] = mid
        cuenta["Material"] += 1
        cuenta["Texture"] += 1
        cuenta["Video"] += 1

    # ---- huesos
    piel = bool(rig.animaciones) or bool(rig.piel)
    modelos = []
    for i, h in enumerate(rig.huesos):
        mid = next(ids)
        modelos.append(mid)
        tipo = "LimbNode" if piel else ("Mesh" if h.mallas else "Null")
        nombre = f"Hueso{i + 1}" if piel else f"Pieza{i + 1}"
        m = objetos.add("Model", L(mid), f"{nombre}\x00\x01Model", tipo)
        m.add("Version", 232)
        m.hijos.append(_p70(
            ("RotationActive", "bool", "", "", 1),
            ("InheritType", "enum", "", "", 1),
            ("Lcl Translation", "Lcl Translation", "", "A", *map(float, h.t)),
            ("Lcl Rotation", "Lcl Rotation", "", "A", *map(float, np.degrees(h.rotacion))),
            ("Lcl Scaling", "Lcl Scaling", "", "A", 1.0, 1.0, 1.0)))
        m.add("Shading", True)
        m.add("Culling", "CullingOff")
        cuenta["Model"] += 1
        if piel:
            aid = next(ids)
            at = objetos.add("NodeAttribute", L(aid), "\x00\x01NodeAttribute", "LimbNode")
            at.add("TypeFlags", "Skeleton")
            at.hijos.append(_p70(("Size", "double", "Number", "", 0.1)))
            conectar("OO", aid, mid)
            cuenta["NodeAttribute"] = cuenta.get("NodeAttribute", 0) + 1
        elif h.mallas:
            _geometria(objetos, h.mallas, f"Pieza{i + 1}", mid, next(ids), materiales, conectar)
            cuenta["Geometry"] += 1
    for i, h in enumerate(rig.huesos):
        conectar("OO", modelos[i], modelos[h.padre] if h.padre is not None else 0)
    if piel:
        _piel(rig, objetos, modelos, ids, materiales, conectar, cuenta)

    # ---- animaciones
    for k_anim, (_, tiempos, canales) in enumerate(rig.animaciones, 1):
        nombre = f"Animacion{k_anim}"
        sid, lid = next(ids), next(ids)
        fin = L(int(round(tiempos[-1] * SEGUNDO)))
        s = objetos.add("AnimationStack", L(sid), f"{nombre}\x00\x01AnimStack", "")
        s.hijos.append(_p70(("LocalStop", "KTime", "Time", "", fin), ("ReferenceStop", "KTime", "Time", "", fin)))
        objetos.add("AnimationLayer", L(lid), "BaseLayer\x00\x01AnimLayer", "")
        conectar("OO", lid, sid)
        cuenta["AnimationStack"] += 1
        cuenta["AnimationLayer"] += 1
        claves = np.round(tiempos * SEGUNDO).astype(np.int64)
        for i, c in canales.items():
            for k, prop, valores in (("t", "Lcl Translation", c["t"]), ("r", "Lcl Rotation", np.degrees(c["r"])),
                                     ("s", "Lcl Scaling", c["s"])):
                nid = next(ids)
                n = objetos.add("AnimationCurveNode", L(nid), f"{k.upper()}\x00\x01AnimCurveNode", "")
                n.hijos.append(_p70(*[(f"d|{e}", "Number", "", "A", float(valores[0, j])) for j, e in enumerate("XYZ")]))
                conectar("OO", nid, lid)
                conectar("OP", nid, modelos[i], prop)
                cuenta["AnimationCurveNode"] += 1
                for j, e in enumerate("XYZ"):
                    cid = next(ids)
                    cv = objetos.add("AnimationCurve", L(cid), "\x00\x01AnimCurve", "")
                    cv.add("Default", float(valores[0, j]))
                    cv.add("KeyVer", 4009)
                    cv.add("KeyTime", claves)
                    cv.add("KeyValueFloat", valores[:, j].astype(np.float32))
                    cv.add("KeyAttrFlags", np.array([0x104], dtype=np.int32))  # lineal
                    cv.add("KeyAttrDataFloat", np.array([0, 0, 0, 0], dtype=np.float32))
                    cv.add("KeyAttrRefCount", np.array([len(claves)], dtype=np.int32))
                    conectar("OP", cid, nid, f"d|{e}")
                    cuenta["AnimationCurve"] += 1

    # ---- archivo
    cab = Nodo("FBXHeaderExtension")
    cab.add("FBXHeaderVersion", 1003)
    cab.add("FBXVersion", VERSION)
    cab.add("EncryptionType", 0)
    cab.hijos.append(_sello())
    ajustes = Nodo("GlobalSettings")
    ajustes.add("Version", 1000)
    ajustes.hijos.append(_p70(
        ("UpAxis", "int", "Integer", "", 1), ("UpAxisSign", "int", "Integer", "", 1),
        ("FrontAxis", "int", "Integer", "", 2), ("FrontAxisSign", "int", "Integer", "", 1),
        ("CoordAxis", "int", "Integer", "", 0), ("CoordAxisSign", "int", "Integer", "", 1),
        ("OriginalUpAxis", "int", "Integer", "", 1), ("OriginalUpAxisSign", "int", "Integer", "", 1),
        ("UnitScaleFactor", "double", "Number", "", 100.0), ("OriginalUnitScaleFactor", "double", "Number", "", 100.0),
        ("TimeMode", "enum", "", "", 11), ("CustomFrameRate", "double", "Number", "", 24.0)))
    docs = Nodo("Documents")
    docs.add("Count", 1)
    d = docs.add("Document", L(next(ids)), "", "Scene")
    d.hijos.append(_p70(("SourceObject", "object", "", "")))
    d.add("RootNode", L(0))
    defs = Nodo("Definitions")
    defs.add("Version", 100)
    usados = {k: v for k, v in cuenta.items() if v}
    defs.add("Count", sum(usados.values()) + 1)
    defs.add("ObjectType", "GlobalSettings").add("Count", 1)
    for k, v in usados.items():
        defs.add("ObjectType", k).add("Count", v)
    tomas = Nodo("Takes")
    tomas.add("Current", "Animacion1" if rig.animaciones else "")

    out = io.BytesIO()
    out.write(b"Kaydara FBX Binary  \x00\x1a\x00" + struct.pack("<I", VERSION))
    for n in (cab, Nodo("FileId", bytes(range(16))), Nodo("CreationTime", "1970-01-01 10:00:00:000"),
              ajustes, docs, Nodo("References"), defs, objetos, conexiones, tomas):
        n.escribir(out)
    out.write(b"\0" * 13)
    out.write(b"\xfa\xbc\xab\x09\xd0\xc8\xd4\x66\xb1\x76\xfb\x83\x1c\xf7\x26\x7e")
    out.write(b"\0" * ((16 - out.tell() % 16) % 16 or 16))
    out.write(b"\0" * 4 + struct.pack("<I", VERSION) + b"\0" * 120)
    out.write(b"\xf8\x5a\x8c\x6a\xde\xf5\xd9\x7e\xec\xe9\x0c\xe3\x75\x8f\x29\x0b")
    with open(ruta, "wb") as f:
        f.write(out.getvalue())


def _geometria(objetos, mallas, nombre, mid, gid, materiales, conectar, grupo=None):
    """mallas: [(pos, uv, textura)]. grupo: datos extra por esquina (huesos y pesos) para no unir
    vértices que se mueven distinto. Devuelve, por vértice de control, su primera esquina."""
    from exportar import normales
    pos = np.concatenate([p for p, _, _ in mallas])
    uv = np.concatenate([u for _, u, _ in mallas])
    claves = []
    for _, _, t in mallas:
        if t not in claves:
            claves.append(t)
    mats = np.concatenate([np.full(len(p), claves.index(t), dtype=np.int32) for p, _, t in mallas])
    verts = pos.reshape(-1, 3)
    clave = np.round(verts * 1e5).astype(np.int64)
    if grupo is not None:
        clave = np.concatenate([clave, np.round(np.asarray(grupo) * 1e4).astype(np.int64)], axis=1)
    unicos, primero, inv = np.unique(clave, axis=0, return_index=True, return_inverse=True)
    inv = inv.reshape(-1).astype(np.int32)
    pvi = inv.copy()
    pvi[2::3] = ~pvi[2::3]
    uvs = uv.reshape(-1, 2).copy()
    uvs[:, 1] = 1 - uvs[:, 1]
    g = objetos.add("Geometry", L(gid), f"{nombre}\x00\x01Geometry", "Mesh")
    g.hijos.append(Nodo("Properties70"))
    g.add("GeometryVersion", 124)
    g.add("Vertices", verts[primero].astype(np.float64).reshape(-1))
    g.add("PolygonVertexIndex", pvi)
    n = g.add("LayerElementNormal", 0)
    n.add("Version", 101)
    n.add("Name", "")
    n.add("MappingInformationType", "ByPolygonVertex")
    n.add("ReferenceInformationType", "Direct")
    n.add("Normals", normales(pos).reshape(-1).astype(np.float64))
    u = g.add("LayerElementUV", 0)
    u.add("Version", 101)
    u.add("Name", "UVMap")
    u.add("MappingInformationType", "ByPolygonVertex")
    u.add("ReferenceInformationType", "IndexToDirect")
    u.add("UV", uvs.reshape(-1).astype(np.float64))
    u.add("UVIndex", np.arange(len(uvs), dtype=np.int32))
    m = g.add("LayerElementMaterial", 0)
    m.add("Version", 101)
    m.add("Name", "")
    m.add("MappingInformationType", "ByPolygon")
    m.add("ReferenceInformationType", "IndexToDirect")
    m.add("Materials", mats)
    capa = g.add("Layer", 0)
    capa.add("Version", 100)
    for tipo in ("LayerElementNormal", "LayerElementMaterial", "LayerElementUV"):
        e = capa.add("LayerElement")
        e.add("Type", tipo)
        e.add("TypedIndex", 0)
    conectar("OO", gid, mid)
    for t in claves:
        if t in materiales:
            conectar("OO", materiales[t], mid)
    return primero


def _matriz(m):
    """numpy (vector columna) a FBX (16 valores, traslación al final)."""
    return np.asarray(m, dtype=np.float64).T.reshape(-1)


def _piel(rig, objetos, modelos, ids, materiales, conectar, cuenta):
    """Una sola malla, pegada al esqueleto: cada vértice sigue a su hueso con peso 1."""
    import animaciones
    mundo = [rig.mundo(i) for i in range(len(rig.huesos))]
    esq = animaciones.esquinas(rig)
    mallas = [(p, u, t) for p, u, t, _, _, _ in esq]
    juntas = np.concatenate([j.reshape(-1, 4) for _, _, _, j, _, _ in esq]) if esq else np.zeros((0, 4))
    pesos = np.concatenate([w.reshape(-1, 4) for _, _, _, _, w, _ in esq]) if esq else np.zeros((0, 4))
    if not mallas:
        return
    mid, gid = next(ids), next(ids)
    m = objetos.add("Model", L(mid), "Modelo\x00\x01Model", "Mesh")
    m.add("Version", 232)
    m.hijos.append(_p70(("InheritType", "enum", "", "", 1)))
    m.add("Shading", True)
    m.add("Culling", "CullingOff")
    conectar("OO", mid, 0)
    extra = np.concatenate([juntas, np.round(pesos, 4)], axis=1)
    primero = _geometria(objetos, mallas, "Modelo", mid, gid, materiales, conectar, extra)
    jc, wc = juntas[primero].astype(np.int64), pesos[primero]
    cuenta["Model"] += 1
    cuenta["Geometry"] += 1
    sid = next(ids)
    sk = objetos.add("Deformer", L(sid), "\x00\x01Deformer", "Skin")
    sk.add("Version", 101)
    sk.add("Link_DeformAcuracy", 50.0)
    conectar("OO", sid, gid)
    pose_id = next(ids)
    pose = objetos.add("Pose", L(pose_id), "\x00\x01Pose", "BindPose")
    pose.add("Type", "BindPose")
    pose.add("Version", 100)
    pose.add("NbPoseNodes", len(rig.huesos) + 1)
    pn = pose.add("PoseNode")
    pn.add("Node", L(mid))
    pn.add("Matrix", _matriz(np.eye(4)))
    for i in range(len(rig.huesos)):
        pn = pose.add("PoseNode")
        pn.add("Node", L(modelos[i]))
        pn.add("Matrix", _matriz(mundo[i]))
        w_i = (wc * (jc == i)).sum(1)
        indices = np.nonzero(w_i > 0)[0].astype(np.int32)
        cid = next(ids)
        cl = objetos.add("Deformer", L(cid), "\x00\x01SubDeformer", "Cluster")
        cl.add("Version", 100)
        cl.add("UserData", "", "")
        cl.add("Indexes", indices)
        cl.add("Weights", w_i[indices].astype(np.float64))
        cl.add("Transform", _matriz(np.linalg.inv(mundo[i])))
        cl.add("TransformLink", _matriz(mundo[i]))
        conectar("OO", cid, sid)
        conectar("OO", modelos[i], cid)
    cuenta["Deformer"] = len(rig.huesos) + 1
    cuenta["Pose"] = 1
