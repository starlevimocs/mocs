"""Exporta mallas a GLB (con texturas adentro, lo recomendado para Roblox) y a OBJ+MTL+PNG.

Cada combinación de pieza y textura sale como una malla separada: en Roblox
cada una es un MeshPart con su propia textura.
"""
import io
import json
import os
import struct

import numpy as np
from PIL import Image

from nucleo import LIMITE_TRIANGULOS, nombre_seguro

LADO_MAX_ROBLOX = 1024


def _gris():
    return Image.new("RGBA", (4, 4), (170, 170, 170, 255))


def rellenar_transparentes(im, pasos=24):
    """Pinta las zonas transparentes con el color de los píxeles visibles cercanos.

    La transparencia no cambia. Sirve porque Roblox, si no usa el canal alfa,
    muestra el color guardado ahí (casi siempre negro) y se ve un fondo oscuro.
    """
    a = np.asarray(im.convert("RGBA"), dtype=np.float32)
    visible = a[..., 3] >= 128
    if visible.all() or not visible.any():
        return im
    rgb = a[..., :3] * visible[..., None]
    peso = visible.astype(np.float32)
    lleno = visible.copy()
    for _ in range(pasos):
        if lleno.all():
            break
        suma = np.zeros_like(rgb)
        cuenta = np.zeros_like(peso)
        for dy, dx in ((0, 1), (0, -1), (1, 0), (-1, 0), (1, 1), (1, -1), (-1, 1), (-1, -1)):
            suma += np.roll(rgb * peso[..., None], (dy, dx), (0, 1))
            cuenta += np.roll(peso, (dy, dx), (0, 1))
        nuevos = ~lleno & (cuenta > 0)
        rgb[nuevos] = suma[nuevos] / cuenta[nuevos, None]
        peso = np.where(nuevos, 1.0, peso)
        lleno |= nuevos
    rgb[~lleno] = a[visible][:, :3].mean(0)
    salida = np.concatenate([np.where(visible[..., None], a[..., :3], rgb), a[..., 3:]], axis=-1)
    return Image.fromarray(np.clip(salida, 0, 255).astype(np.uint8), "RGBA")


def _preparar_imagen(im, pixelado):
    im = (im or _gris()).convert("RGBA")
    lado = max(im.size)
    if lado > LADO_MAX_ROBLOX:
        f = LADO_MAX_ROBLOX / lado
        im = im.resize((max(1, round(im.width * f)), max(1, round(im.height * f))), Image.LANCZOS)
    elif pixelado and lado < 256:
        f = max(1, 256 // lado)
        im = im.resize((im.width * f, im.height * f), Image.NEAREST)
    return rellenar_transparentes(im)


def grupos(malla, escala=1.0, z_arriba=False):
    """[(nombre, pos[n,3,3], uv[n,3,2], clave_textura)] ya escalados y con Y arriba.

    Las piezas se llaman Pieza1, Pieza2... para no arrastrar nombres del mod.
    """
    r = []
    for i, (pos, uv, tex, _) in enumerate(sorted(malla.todo(), key=lambda b: (b[3], str(b[2]))), 1):
        p = pos * escala
        if z_arriba:
            p = p[..., [0, 2, 1]] * np.array([1, 1, -1])
        r.append((f"Pieza{i}", p, uv, tex))
    return r


def normales(pos, angulo=50):
    """Normales por esquina: se promedian solo las caras vecinas con ángulo parecido.

    Así una esfera queda suave y un cubo conserva sus caras planas.
    """
    cara = np.cross(pos[:, 1] - pos[:, 0], pos[:, 2] - pos[:, 0])
    unit = cara / (np.linalg.norm(cara, axis=1, keepdims=True) + 1e-20)
    esquinas = pos.reshape(-1, 3)
    n_esq = len(esquinas)
    clave = np.round(esquinas / (np.abs(esquinas).max() + 1e-9) * 1e5).astype(np.int64)
    _, inv = np.unique(clave, axis=0, return_inverse=True)
    inv = inv.reshape(-1)
    cara_de = np.repeat(np.arange(len(pos)), 3)
    cuenta = np.bincount(inv)
    tope = int(cuenta.max())
    resultado = np.repeat(unit, 3, axis=0)
    if tope > 1:
        orden = np.argsort(inv, kind="stable")
        inicio = np.concatenate([[0], np.cumsum(cuenta)[:-1]])
        rango = np.arange(tope)
        limite = np.cos(np.radians(angulo))
        for i in range(0, n_esq, 20000):
            c = np.arange(i, min(i + 20000, n_esq))
            g = inv[c]
            idx = inicio[g][:, None] + rango[None, :]
            valido = rango[None, :] < cuenta[g][:, None]
            miembros = cara_de[orden[np.minimum(idx, n_esq - 1)]]
            propios = unit[cara_de[c]]
            parecido = (unit[miembros] * propios[:, None, :]).sum(-1) >= limite
            suma = (cara[miembros] * (valido & parecido)[..., None]).sum(1)
            largo = np.linalg.norm(suma, axis=1, keepdims=True)
            resultado[c] = np.where(largo > 1e-20, suma / np.maximum(largo, 1e-20), propios)
    vacias = np.linalg.norm(resultado, axis=1) < 0.5
    resultado[vacias] = [0, 1, 0]
    return resultado.reshape(-1, 3, 3)


def _indexar(pos, uv, nrm):
    datos = np.concatenate([pos.reshape(-1, 3), uv.reshape(-1, 2), nrm.reshape(-1, 3)], axis=1)
    q = np.round(datos * 1e5).astype(np.int64)
    _, primero, inv = np.unique(q, axis=0, return_index=True, return_inverse=True)
    return datos[primero].astype(np.float32), inv.reshape(-1).astype(np.uint32)


def exportar_glb(malla, ruta, escala=1.0, z_arriba=False, pixelado=False):
    gs = grupos(malla, escala, z_arriba)
    claves = sorted({g[3] for g in gs}, key=str)
    binario = bytearray()
    vistas, accesores, mallas, nodos, imagenes, materiales = [], [], [], [], [], []

    def vista(datos, objetivo=None):
        while len(binario) % 4:
            binario.append(0)
        v = {"buffer": 0, "byteOffset": len(binario), "byteLength": len(datos)}
        if objetivo:
            v["target"] = objetivo
        binario.extend(datos)
        vistas.append(v)
        return len(vistas) - 1

    for k in claves:
        im = _preparar_imagen(malla.texturas.get(k), pixelado)
        b = io.BytesIO()
        im.save(b, "PNG")
        imagenes.append({"bufferView": vista(b.getvalue()), "mimeType": "image/png"})
        alfa = np.asarray(im)[..., 3]
        mat = {"name": f"Material{len(materiales) + 1}", "doubleSided": True,
               "pbrMetallicRoughness": {"baseColorTexture": {"index": len(materiales)},
                                        "metallicFactor": 0.0, "roughnessFactor": 1.0}}
        if alfa.min() < 250:
            mat["alphaMode"] = "MASK"
            mat["alphaCutoff"] = 0.5
        materiales.append(mat)

    for nombre, pos, uv, tex in gs:
        verts, idx = _indexar(pos, uv, normales(pos))
        p, t, n = verts[:, :3], verts[:, 3:5], verts[:, 5:8]
        base = len(accesores)
        for arr, tipo, objetivo in ((p, "VEC3", 34962), (n, "VEC3", 34962), (t, "VEC2", 34962)):
            a = {"bufferView": vista(np.ascontiguousarray(arr).tobytes(), objetivo), "componentType": 5126,
                 "count": len(arr), "type": tipo}
            if tipo == "VEC3" and objetivo and arr is p:
                a["min"] = p.min(0).tolist()
                a["max"] = p.max(0).tolist()
            accesores.append(a)
        accesores.append({"bufferView": vista(idx.tobytes(), 34963), "componentType": 5125,
                          "count": len(idx), "type": "SCALAR"})
        mallas.append({"name": nombre, "primitives": [{
            "attributes": {"POSITION": base, "NORMAL": base + 1, "TEXCOORD_0": base + 2},
            "indices": base + 3, "material": claves.index(tex)}]})
        nodos.append({"name": nombre, "mesh": len(mallas) - 1})

    muestreo = {"magFilter": 9728, "minFilter": 9728} if pixelado else {"magFilter": 9729, "minFilter": 9987}
    js = {"asset": {"version": "2.0"},
          "scene": 0, "scenes": [{"nodes": list(range(len(nodos)))}], "nodes": nodos, "meshes": mallas,
          "materials": materiales, "textures": [{"source": i, "sampler": 0} for i in range(len(imagenes))],
          "samplers": [muestreo], "images": imagenes, "accessors": accesores, "bufferViews": vistas,
          "buffers": [{"byteLength": len(binario)}]}
    while len(binario) % 4:
        binario.append(0)
    j = json.dumps(js, separators=(",", ":")).encode()
    j += b" " * (-len(j) % 4)
    with open(ruta, "wb") as f:
        f.write(struct.pack("<4sII", b"glTF", 2, 12 + 8 + len(j) + 8 + len(binario)))
        f.write(struct.pack("<I4s", len(j), b"JSON") + j)
        f.write(struct.pack("<I4s", len(binario), b"BIN\x00") + bytes(binario))
    return gs


def exportar_obj(malla, carpeta, nombre, escala=1.0, z_arriba=False, pixelado=False):
    gs = grupos(malla, escala, z_arriba)
    claves = sorted({g[3] for g in gs}, key=str)
    nombres_tex = {}
    for k in claves:
        n = nombre + ("" if len(claves) == 1 else "_" + nombre_seguro(str(k)))
        _preparar_imagen(malla.texturas.get(k), pixelado).save(os.path.join(carpeta, n + ".png"))
        nombres_tex[k] = n
    lineas, cuenta = [f"mtllib {nombre}.mtl"], 1
    for n_obj, pos, uv, tex in gs:
        nrm = normales(pos)
        lineas += [f"o {n_obj}", f"usemtl {nombres_tex[tex]}"]
        lineas += [f"v {x:.5f} {y:.5f} {z:.5f}" for x, y, z in pos.reshape(-1, 3)]
        lineas += [f"vt {u:.6f} {1 - v:.6f}" for u, v in uv.reshape(-1, 2)]
        lineas += [f"vn {x:.4f} {y:.4f} {z:.4f}" for x, y, z in nrm.reshape(-1, 3)]
        for i in range(len(pos)):
            a = cuenta + 3 * i
            lineas.append(f"f {a}/{a}/{a} {a + 1}/{a + 1}/{a + 1} {a + 2}/{a + 2}/{a + 2}")
        cuenta += 3 * len(pos)
    with open(os.path.join(carpeta, nombre + ".obj"), "w") as f:
        f.write("\n".join(lineas) + "\n")
    with open(os.path.join(carpeta, nombre + ".mtl"), "w") as f:
        for k in claves:
            f.write(f"newmtl {nombres_tex[k]}\nKd 1 1 1\nmap_Kd {nombres_tex[k]}.png\n\n")


def siguiente_numero(carpeta):
    """El número que sigue a los modelos numerados (.glb o .fbx) que ya hay en la carpeta."""
    try:
        hechos = [int(os.path.splitext(f)[0]) for f in os.listdir(carpeta)
                  if f.endswith((".glb", ".fbx")) and os.path.splitext(f)[0].isdigit()]
    except OSError:
        hechos = []
    return max(hechos, default=0) + 1


def rig_estatico(malla, escala=1.0, z_arriba=False):
    """Un 'rig' sin huesos: cada pieza en el origen, para el escritor de FBX."""
    import animaciones
    rig = animaciones.Rig()
    for nombre, pos, uv, tex in grupos(malla, escala, z_arriba):
        h = animaciones.Hueso(nombre, None, (0, 0, 0), (0, 0, 0))
        h.t = np.zeros(3)
        h.mallas = [(pos, uv, tex)]
        rig.huesos.append(h)
    rig.texturas = dict(malla.texturas)
    return rig


def exportar_glb_rig(rig, ruta, pixelado=False):
    """GLB con esqueleto (skin) y animaciones; los nombres van numerados."""
    import animaciones
    claves = sorted(rig.texturas, key=str)
    binario = bytearray()
    vistas, accesores = [], []

    def vista(datos, objetivo=None):
        while len(binario) % 4:
            binario.append(0)
        v = {"buffer": 0, "byteOffset": len(binario), "byteLength": len(datos)}
        if objetivo:
            v["target"] = objetivo
        binario.extend(datos)
        vistas.append(v)
        return len(vistas) - 1

    def accesor(arr, tipo, comp=5126, objetivo=None, limites=False):
        a = {"bufferView": vista(np.ascontiguousarray(arr).tobytes(), objetivo), "componentType": comp,
             "count": len(arr), "type": tipo}
        if limites:
            a["min"] = np.asarray(arr).min(0).reshape(-1).tolist()
            a["max"] = np.asarray(arr).max(0).reshape(-1).tolist()
        accesores.append(a)
        return len(accesores) - 1

    imagenes, materiales = [], []
    for k in claves:
        im = _preparar_imagen(rig.texturas.get(k), pixelado)
        b = io.BytesIO()
        im.save(b, "PNG")
        imagenes.append({"bufferView": vista(b.getvalue()), "mimeType": "image/png"})
        mat = {"name": f"Material{len(materiales) + 1}", "doubleSided": True,
               "pbrMetallicRoughness": {"baseColorTexture": {"index": len(materiales)},
                                        "metallicFactor": 0.0, "roughnessFactor": 1.0}}
        if np.asarray(im)[..., 3].min() < 250:
            mat["alphaMode"] = "MASK"
            mat["alphaCutoff"] = 0.5
        materiales.append(mat)

    n_h = len(rig.huesos)
    mundo = [rig.mundo(i) for i in range(n_h)]
    nodos = [{"name": "Modelo", "mesh": 0, "skin": 0}]
    for i, h in enumerate(rig.huesos):
        nd = {"name": f"Hueso{i + 1}", "translation": h.t.tolist(),
              "rotation": animaciones.cuaternion(np.asarray(h.rotacion)[None])[0].tolist()}
        hijos = [j + 1 for j, o in enumerate(rig.huesos) if o.padre == i]
        if hijos:
            nd["children"] = hijos
        nodos.append(nd)
    raices = [0] + [i + 1 for i, h in enumerate(rig.huesos) if h.padre is None]

    primitivas = []
    por_tex = {}
    for pos, uv, t, j, w, _ in animaciones.esquinas(rig):
        por_tex.setdefault(t, []).append((pos, uv, j, w))
    for t, partes in por_tex.items():
        pos = np.concatenate([p for p, _, _, _ in partes])
        uv = np.concatenate([u for _, u, _, _ in partes])
        jj = np.concatenate([j for _, _, j, _ in partes]).reshape(-1, 4).astype(np.float64)
        ww = np.concatenate([w for _, _, _, w in partes]).reshape(-1, 4)
        nrm = normales(pos)
        datos = np.concatenate([pos.reshape(-1, 3), uv.reshape(-1, 2), nrm.reshape(-1, 3), jj, ww], axis=1)
        q = np.round(datos * 1e5).astype(np.int64)
        _, primero, inv = np.unique(q, axis=0, return_index=True, return_inverse=True)
        v = datos[primero]
        juntas = v[:, 8:12].round().astype(np.uint16)
        pesos = v[:, 12:16].astype(np.float32)
        pesos /= np.maximum(pesos.sum(1, keepdims=True), 1e-9)
        v = v.astype(np.float32)
        primitivas.append({"attributes": {
            "POSITION": accesor(v[:, :3], "VEC3", objetivo=34962, limites=True),
            "NORMAL": accesor(v[:, 5:8], "VEC3", objetivo=34962),
            "TEXCOORD_0": accesor(v[:, 3:5], "VEC2", objetivo=34962),
            "JOINTS_0": accesor(juntas, "VEC4", 5123, objetivo=34962),
            "WEIGHTS_0": accesor(pesos, "VEC4", objetivo=34962)},
            "indices": accesor(inv.reshape(-1).astype(np.uint32), "SCALAR", 5125, objetivo=34963),
            "material": claves.index(t)})
    ibm = np.stack([np.linalg.inv(m).T.reshape(-1) for m in mundo]).astype(np.float32)
    if not primitivas:
        raise ValueError("No quedó ninguna pieza para exportar.")
    skin = {"joints": list(range(1, n_h + 1)), "inverseBindMatrices": accesor(ibm, "MAT4")}
    raiz_esq = [i + 1 for i, h in enumerate(rig.huesos) if h.padre is None]
    if len(raiz_esq) == 1:
        skin["skeleton"] = raiz_esq[0]

    anims = []
    for k, (_, tiempos, canales) in enumerate(rig.animaciones, 1):
        entrada = accesor(tiempos.astype(np.float32)[:, None], "SCALAR", limites=True)
        muestras, chs = [], []
        for i, c in canales.items():
            for camino, valores, tipo in (("translation", c["t"], "VEC3"),
                                          ("rotation", animaciones.cuaternion(c["r"]), "VEC4"),
                                          ("scale", c["s"], "VEC3")):
                muestras.append({"input": entrada, "output": accesor(np.asarray(valores, np.float32), tipo),
                                 "interpolation": "LINEAR"})
                chs.append({"sampler": len(muestras) - 1, "target": {"node": i + 1, "path": camino}})
        anims.append({"name": f"Animacion{k}", "samplers": muestras, "channels": chs})

    muestreo = {"magFilter": 9728, "minFilter": 9728} if pixelado else {"magFilter": 9729, "minFilter": 9987}
    js = {"asset": {"version": "2.0"}, "scene": 0, "scenes": [{"nodes": raices}], "nodes": nodos,
          "meshes": [{"name": "Modelo", "primitives": primitivas}], "skins": [skin], "materials": materiales,
          "textures": [{"source": i, "sampler": 0} for i in range(len(imagenes))], "samplers": [muestreo],
          "images": imagenes, "accessors": accesores, "bufferViews": vistas,
          "buffers": [{"byteLength": len(binario)}]}
    if anims:
        js["animations"] = anims
    while len(binario) % 4:
        binario.append(0)
    j = json.dumps(js, separators=(",", ":")).encode()
    j += b" " * (-len(j) % 4)
    with open(ruta, "wb") as f:
        f.write(struct.pack("<4sII", b"glTF", 2, 12 + 8 + len(j) + 8 + len(binario)))
        f.write(struct.pack("<I4s", len(j), b"JSON") + j)
        f.write(struct.pack("<I4s", len(binario), b"BIN\x00") + bytes(binario))


def exportar(malla, carpeta, nombre, escala=1.0, z_arriba=False, pixelado=False, excluidas=(), formato="glb",
             rig=None):
    """Escribe solo carpeta/nombre.glb (o .fbx), con las texturas adentro. Devuelve los avisos.

    rig: animaciones.Rig ya escalado; si viene, se exporta con esqueleto y animaciones.
    """
    import animaciones
    if excluidas:
        malla = malla.sin(set(excluidas))
    if not malla.triangulos() and rig is None:
        raise ValueError("No quedó ninguna pieza para exportar.")
    os.makedirs(carpeta, exist_ok=True)
    ruta = os.path.join(carpeta, f"{nombre}.{formato}")
    if rig is not None and formato == "glb":
        exportar_glb_rig(rig, ruta, pixelado)
        gs = [(f"Pieza{k + 1}", e[0], None, None) for k, e in enumerate(animaciones.esquinas(rig))]
    elif formato == "fbx":
        import fbx
        rig = rig or rig_estatico(malla, escala, z_arriba)
        fbx.escribir(rig, ruta, lambda im: _preparar_imagen(im, pixelado))
        gs = [(f"Pieza{k + 1}", e[0], None, None) for k, e in enumerate(animaciones.esquinas(rig))]
    else:
        gs = exportar_glb(malla, ruta, escala, z_arriba, pixelado)
    avisos = list(dict.fromkeys(malla.avisos))
    for n, pos, _, _ in gs:
        if len(pos) > LIMITE_TRIANGULOS:
            avisos.append(f"{n} tiene {len(pos)} triángulos; Roblox admite {LIMITE_TRIANGULOS} por malla "
                          "y la va a simplificar.")
    if any(im is None for im in malla.texturas.values()):
        avisos.append("Alguna pieza salió sin textura (gris).")
    return avisos
