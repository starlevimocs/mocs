"""Visor 3D por software: dibuja la malla con su textura usando numpy.

No necesita placa de video ni OpenGL. Resuelve la profundidad por píxel,
aplica la textura con su transparencia y puede resaltar una pieza.
"""
import math

import numpy as np
from PIL import Image

FONDO_ARRIBA = np.array([52, 55, 62], dtype=np.float32)
FONDO_ABAJO = np.array([30, 31, 35], dtype=np.float32)
RESALTE = np.array([255, 150, 40], dtype=np.float32)
MAX_FRAGMENTOS = 3_000_000


def _gris():
    return np.full((4, 4, 4), (170, 170, 170, 255), dtype=np.uint8)


class Escena:
    """Prepara una malla una sola vez para dibujarla muchas veces."""

    def __init__(self, malla, z_arriba=False, lado_textura=512):
        self._armar(malla.todo(), malla.texturas, z_arriba, lado_textura)

    @classmethod
    def desde_rig(cls, rig, z_arriba=False, lado_textura=512):
        """Escena que se puede posar con las animaciones del rig."""
        import animaciones
        esq = animaciones.esquinas(rig)
        e = cls.__new__(cls)
        e._armar([(p, u, t, pz) for p, u, t, _, _, pz in esq], rig.texturas, z_arriba, lado_textura)
        orden = sorted(range(len(esq)), key=lambda k: (esq[k][5], str(esq[k][2])))
        e.juntas = np.concatenate([esq[k][3] for k in orden]).reshape(-1, 4) if esq else np.zeros((0, 4), int)
        e.pesos = np.concatenate([esq[k][4] for k in orden]).reshape(-1, 4).astype(np.float32) if esq else np.zeros((0, 4))
        e.reposo = np.concatenate([e.pos.reshape(-1, 3), np.ones((e.pos.size // 3, 1), np.float32)], axis=1)
        e.bind_inv = np.linalg.inv(animaciones.pose(rig, None, 0)).astype(np.float32)
        e.z_arriba = z_arriba
        return e

    def posar(self, mundo):
        """mundo: matrices de los huesos [B,4,4] (de animaciones.pose)."""
        if not hasattr(self, "juntas") or not len(self.reposo):
            return
        piel = np.asarray(mundo, np.float32) @ self.bind_inv
        out = np.zeros((len(self.reposo), 3), np.float32)
        for k in range(4):
            w = self.pesos[:, k]
            usar = w > 0
            if usar.any():
                m = piel[self.juntas[usar, k]]
                out[usar] += w[usar, None] * np.einsum("nij,nj->ni", m, self.reposo[usar])[:, :3]
        sin = self.pesos.sum(1) <= 0
        out[sin] = self.reposo[sin, :3]
        if self.z_arriba:
            out = out[:, [0, 2, 1]] * np.array([1, 1, -1], np.float32)
        self.pos = out.reshape(-1, 3, 3)

    def _armar(self, bloques, texturas, z_arriba=False, lado_textura=512):
        bloques = sorted(bloques, key=lambda b: (b[3], str(b[2])))
        claves = sorted({b[2] for b in bloques}, key=str)
        self.texturas = []
        for k in claves:
            im = texturas.get(k)
            if im is None:
                self.texturas.append(_gris())
                continue
            if max(im.size) > lado_textura:
                f = lado_textura / max(im.size)
                im = im.resize((max(1, int(im.width * f)), max(1, int(im.height * f))), Image.BILINEAR)
            self.texturas.append(np.asarray(im.convert("RGBA"), dtype=np.uint8))
        self.piezas = sorted({b[3] for b in bloques})
        pos, uv, tex, pz = [], [], [], []
        for p, u, t, n in bloques:
            pos.append(p)
            uv.append(u)
            tex.append(np.full(len(p), claves.index(t)))
            pz.append(np.full(len(p), self.piezas.index(n)))
        self.pos = np.concatenate(pos).astype(np.float32) if pos else np.zeros((0, 3, 3), np.float32)
        self.uv = np.concatenate(uv).astype(np.float32) if uv else np.zeros((0, 3, 2), np.float32)
        self.tex = np.concatenate(tex) if tex else np.zeros(0, int)
        self.pieza = np.concatenate(pz) if pz else np.zeros(0, int)
        if z_arriba and len(self.pos):
            self.pos = self.pos[..., [0, 2, 1]] * np.array([1, 1, -1], np.float32)
        if len(self.pos):
            pts = self.pos.reshape(-1, 3)
            lo, hi = pts.min(0), pts.max(0)
            self.centro = (lo + hi) / 2
            self.radio = float(np.linalg.norm(pts - self.centro, axis=1).max()) or 1.0
            self.tamano = hi - lo
        else:
            self.centro, self.radio, self.tamano = np.zeros(3), 1.0, np.zeros(3)

    def dibujar(self, ancho, alto, giro=35.0, inclinacion=25.0, zoom=1.0, resaltar=None, ocultas=()):
        ancho, alto = max(8, int(ancho)), max(8, int(alto))
        t = np.linspace(0, 1, alto, dtype=np.float32)[:, None]
        fondo = (FONDO_ARRIBA * (1 - t) + FONDO_ABAJO * t)[:, None, :].repeat(ancho, 1)
        img = fondo.reshape(-1, 3).copy()
        visibles = np.ones(len(self.pos), bool)
        for o in ocultas:
            if o in self.piezas:
                visibles &= self.pieza != self.piezas.index(o)
        if not visibles.any():
            return Image.fromarray(fondo.astype(np.uint8))

        a, b = math.radians(giro + 180), math.radians(inclinacion)
        ry = np.array([[math.cos(a), 0, math.sin(a)], [0, 1, 0], [-math.sin(a), 0, math.cos(a)]], np.float32)
        rx = np.array([[1, 0, 0], [0, math.cos(b), -math.sin(b)], [0, math.sin(b), math.cos(b)]], np.float32)
        r = rx @ ry
        p = (self.pos[visibles] - self.centro) @ r.T
        escala = min(ancho, alto) * 0.45 / self.radio * zoom
        sx = ancho / 2 + p[..., 0] * escala
        sy = alto / 2 - p[..., 1] * escala
        z = p[..., 2]

        n = np.cross(p[:, 1] - p[:, 0], p[:, 2] - p[:, 0])
        n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-12
        luz = 0.42 + 0.58 * np.abs(n @ np.array([0.35, 0.55, 0.76], np.float32))

        uv, tex, pieza = self.uv[visibles], self.tex[visibles], self.pieza[visibles]
        x0 = np.clip(np.floor(sx.min(1)), 0, ancho - 1).astype(np.int64)
        x1 = np.clip(np.ceil(sx.max(1)), 0, ancho - 1).astype(np.int64)
        y0 = np.clip(np.floor(sy.min(1)), 0, alto - 1).astype(np.int64)
        y1 = np.clip(np.ceil(sy.max(1)), 0, alto - 1).astype(np.int64)
        area = (sx[:, 1] - sx[:, 0]) * (sy[:, 2] - sy[:, 0]) - (sx[:, 2] - sx[:, 0]) * (sy[:, 1] - sy[:, 0])
        util = (np.abs(area) > 1e-9) & (x1 >= x0) & (y1 >= y0) & (sx.max(1) >= 0) & (sx.min(1) < ancho) \
            & (sy.max(1) >= 0) & (sy.min(1) < alto)
        bw = (x1 - x0 + 1)
        bh = (y1 - y0 + 1)
        cubo = np.maximum(1, 2 ** np.ceil(np.log2(np.maximum(bw, 1)))).astype(np.int64) * 10000 \
            + np.maximum(1, 2 ** np.ceil(np.log2(np.maximum(bh, 1)))).astype(np.int64)

        frag_pix, frag_z, frag_col = [], [], []
        total = 0
        for k in np.unique(cubo[util]):
            idx = np.nonzero(util & (cubo == k))[0]
            w, h = int(k // 10000), int(k % 10000)
            paso = max(1, MAX_FRAGMENTOS // 3 // (w * h))
            for i in range(0, len(idx), paso):
                parte = idx[i:i + paso]
                gx, gy = np.meshgrid(np.arange(w), np.arange(h))
                px = x0[parte, None] + gx.reshape(1, -1)
                py = y0[parte, None] + gy.reshape(1, -1)
                cx, cy = px + 0.5, py + 0.5
                ax, ay = sx[parte], sy[parte]
                ar = area[parte][:, None]
                w0 = ((ax[:, 1, None] - cx) * (ay[:, 2, None] - cy) - (ax[:, 2, None] - cx) * (ay[:, 1, None] - cy)) / ar
                w1 = ((ax[:, 2, None] - cx) * (ay[:, 0, None] - cy) - (ax[:, 0, None] - cx) * (ay[:, 2, None] - cy)) / ar
                w2 = 1 - w0 - w1
                dentro = (w0 >= -1e-4) & (w1 >= -1e-4) & (w2 >= -1e-4) & (px <= x1[parte, None]) \
                    & (py <= y1[parte, None]) & (px < ancho) & (py < alto)
                fi, fj = np.nonzero(dentro)
                if not len(fi):
                    continue
                t_ = parte[fi]
                b0, b1, b2 = w0[fi, fj], w1[fi, fj], w2[fi, fj]
                zz = b0 * z[t_, 0] + b1 * z[t_, 1] + b2 * z[t_, 2]
                u = b0 * uv[t_, 0, 0] + b1 * uv[t_, 1, 0] + b2 * uv[t_, 2, 0]
                v = b0 * uv[t_, 0, 1] + b1 * uv[t_, 1, 1] + b2 * uv[t_, 2, 1]
                col = np.empty((len(t_), 4), np.float32)
                for ti in np.unique(tex[t_]):
                    s = tex[t_] == ti
                    im = self.texturas[ti]
                    hh, ww = im.shape[:2]
                    iu = (np.mod(u[s], 1.0) * ww).astype(np.int64).clip(0, ww - 1)
                    iv = (np.mod(v[s], 1.0) * hh).astype(np.int64).clip(0, hh - 1)
                    col[s] = im[iv, iu]
                keep = col[:, 3] >= 100
                if not keep.any():
                    continue
                c = col[keep, :3] * luz[t_[keep], None]
                if resaltar is not None and resaltar in self.piezas:
                    sel = pieza[t_[keep]] == self.piezas.index(resaltar)
                    c[sel] = c[sel] * 0.45 + RESALTE * 0.55
                    c[~sel] *= 0.6
                frag_pix.append(py[fi, fj][keep] * ancho + px[fi, fj][keep])
                frag_z.append(zz[keep])
                frag_col.append(c)
                total += int(keep.sum())
        if total:
            pix = np.concatenate(frag_pix)
            zz = np.concatenate(frag_z)
            col = np.concatenate(frag_col)
            orden = np.lexsort((zz, pix))
            pix, col = pix[orden], col[orden]
            ultimo = np.r_[pix[1:] != pix[:-1], True]
            img[pix[ultimo]] = col[ultimo]
        return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8).reshape(alto, ancho, 3))
