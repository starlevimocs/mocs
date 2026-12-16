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
    """El número que sigue a los .glb numerados que ya hay en la carpeta."""
    try:
        hechos = [int(f[:-4]) for f in os.listdir(carpeta) if f.endswith(".glb") and f[:-4].isdigit()]
    except OSError:
        hechos = []
    return max(hechos, default=0) + 1


def exportar(malla, carpeta, nombre, escala=1.0, z_arriba=False, pixelado=False, excluidas=()):
    """Escribe solo carpeta/nombre.glb, con las texturas adentro. Devuelve los avisos."""
    if excluidas:
        malla = malla.sin(set(excluidas))
    if not malla.triangulos():
        raise ValueError("No quedó ninguna pieza para exportar.")
    os.makedirs(carpeta, exist_ok=True)
    gs = exportar_glb(malla, os.path.join(carpeta, str(nombre) + ".glb"), escala, z_arriba, pixelado)
    avisos = list(dict.fromkeys(malla.avisos))
    for n, pos, _, _ in gs:
        if len(pos) > LIMITE_TRIANGULOS:
            avisos.append(f"{n} tiene {len(pos)} triángulos; Roblox admite {LIMITE_TRIANGULOS} por malla "
                          "y la va a simplificar.")
    if any(im is None for im in malla.texturas.values()):
        avisos.append("Alguna pieza salió sin textura (gris).")
    return avisos
