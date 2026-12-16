import io
import os
import struct
import sys
import tempfile
import unittest
import zlib

import numpy as np

AQUI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(AQUI))

from PIL import Image  # noqa: E402

import contenido  # noqa: E402
import exportar  # noqa: E402
import formatos  # noqa: E402
import nucleo  # noqa: E402
import vista  # noqa: E402
import zomboid  # noqa: E402


def png(color, lado=8):
    b = io.BytesIO()
    Image.new("RGBA", (lado, lado), color).save(b, "PNG")
    return b.getvalue()


# ------------------------------------------------------------ FBX binario mínimo
def _prop(v):
    if isinstance(v, str):
        b = v.encode()
        return b"S" + struct.pack("<I", len(b)) + b
    if isinstance(v, bool):
        return b"C" + struct.pack("<?", v)
    if isinstance(v, int):
        return b"L" + struct.pack("<q", v)
    if isinstance(v, float):
        return b"D" + struct.pack("<d", v)
    codigo = {"float64": b"d", "int32": b"i"}[str(v.dtype)]
    comp = zlib.compress(v.tobytes())
    return codigo + struct.pack("<III", len(v), 1, len(comp)) + comp


def _nodo(nombre, props, hijos, inicio):
    pb = b"".join(_prop(p) for p in props)
    cab = 12 + 1 + len(nombre)
    cuerpo, pos = b"", inicio + cab + len(pb)
    for h in hijos:
        b = _nodo(*h, pos)
        cuerpo += b
        pos += len(b)
    if hijos:
        cuerpo += b"\0" * 13
    fin = inicio + cab + len(pb) + len(cuerpo)
    return struct.pack("<III", fin, len(props), len(pb)) + bytes([len(nombre)]) + nombre.encode() + pb + cuerpo


def fbx(nodos):
    out = b"Kaydara FBX Binary  \x00\x1a\x00" + struct.pack("<I", 7400)
    for n in nodos:
        out += _nodo(*n, len(out))
    return out + b"\0" * 13


def fbx_cuadrado():
    v = np.array([0, 0, 0, 2, 0, 0, 2, 2, 0, 0, 2, 0], dtype=np.float64)
    pvi = np.array([0, 1, 2, ~3], dtype=np.int32)
    uv = np.array([0, 0, 1, 0, 1, 1, 0, 1], dtype=np.float64)
    geo = ("Geometry", [10, "Cuad\x00\x01Geometry", "Mesh"], [
        ("Vertices", [v], []), ("PolygonVertexIndex", [pvi], []),
        ("LayerElementUV", [0], [("MappingInformationType", ["ByPolygonVertex"], []),
                                 ("ReferenceInformationType", ["Direct"], []), ("UV", [uv], [])])])
    p70 = ("Properties70", [], [("P", ["Lcl Translation", "Lcl Translation", "", "A", 0.0, 0.0, 5.0], [])])
    modelo = ("Model", [20, "Tapa\x00\x01Model", "Mesh"], [p70])
    material = ("Material", [30, "Pintura\x00\x01Material", ""], [])
    textura = ("Texture", [40, "T\x00\x01Texture", ""], [("RelativeFilename", ["C:\\otra\\pc\\madera.png"], [])])
    conex = [("C", ["OO", 10, 20], []), ("C", ["OO", 20, 0], []), ("C", ["OO", 30, 20], []),
             ("C", ["OP", 40, 30, "DiffuseColor"], [])]
    return fbx([("Objects", [], [geo, modelo, material, textura]), ("Connections", [], conex)])


# ------------------------------------------------------------ DirectX .x
X_TEXTO = """xof 0303txt 0032
Frame Raiz {
 FrameTransformMatrix { 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,2,0,1;; }
 Mesh Caja {
  4; 0;0;0;, 1;0;0;, 1;1;0;, 0;1;0;;
  1; 4;0,1,2,3;;
  MeshTextureCoords { 4; 0;0;, 1;0;, 1;1;, 0;1;; }
  MeshMaterialList { 1; 1; 0;; Material Rojo { 1;0;0;1;; 0; 0;0;0;; 0;0;0;; TextureFilename { "rojo.png"; } } }
 }
}
"""


def x_binario():
    out = bytearray(b"xof 0303bin 0032")

    def nombre(s):
        out.extend(struct.pack("<HI", 1, len(s)) + s.encode())

    def enteros(*v):
        out.extend(struct.pack("<HI", 6, len(v)) + struct.pack(f"<{len(v)}I", *v))

    def flotantes(*v):
        out.extend(struct.pack("<HI", 7, len(v)) + struct.pack(f"<{len(v)}f", *v))

    def abre():
        out.extend(struct.pack("<H", 10))

    def cierra():
        out.extend(struct.pack("<H", 11))

    nombre("Mesh"), nombre("Tri"), abre()
    enteros(3), flotantes(0, 0, 0, 1, 0, 0, 0, 1, 0), enteros(1, 3, 0, 1, 2)
    nombre("MeshTextureCoords"), abre(), enteros(3), flotantes(0, 0, 1, 0, 0, 1), cierra()
    cierra()
    return bytes(out)


class Formatos(unittest.TestCase):
    def test_fbx(self):
        m = formatos.leer_malla(fbx_cuadrado(), "a.fbx")
        self.assertEqual(m.triangulos(), 2)
        self.assertEqual(list(m.piezas()), ["Tapa"])
        lo, hi = m.caja()
        np.testing.assert_allclose(lo, [0, 0, 5])
        np.testing.assert_allclose(hi, [2, 2, 5])
        self.assertEqual(m.pedidos["Pintura"], "C:\\otra\\pc\\madera.png")
        pos, uv, _, _ = m.todo()[0]
        # la esquina (2,2) tiene uv (1,1) en FBX, o sea v=0 arriba en la imagen
        i = np.argwhere((pos == [2, 2, 5]).all(-1))[0]
        np.testing.assert_allclose(uv[i[0], i[1]], [1, 0])

    def test_x_texto(self):
        m = formatos.leer_malla(X_TEXTO.encode(), "a.x")
        self.assertEqual(m.triangulos(), 2)
        self.assertEqual(m.pedidos["Rojo"], "rojo.png")
        lo, hi = m.caja()
        np.testing.assert_allclose(lo, [0, 2, 0])
        np.testing.assert_allclose(hi, [1, 3, 0])

    def test_x_binario(self):
        m = formatos.leer_malla(x_binario(), "a.x")
        self.assertEqual(m.triangulos(), 1)
        self.assertEqual(list(m.piezas()), ["Tri"])

    def test_obj_con_mtl(self):
        obj = "mtllib a.mtl\no Pata\nusemtl Madera\nv 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 1 1\nvt 0 1\n" \
              "f 1/1 2/2 3/3 4/4\n"
        m = formatos.leer_obj(obj, lambda n: "newmtl Madera\nmap_Kd -s 1 1 1 tablas.png\n")
        self.assertEqual(m.triangulos(), 2)
        self.assertEqual(m.pedidos["Madera"], "tablas.png")

    def test_glb_ida_y_vuelta(self):
        m = formatos.leer_malla(fbx_cuadrado(), "a.fbx")
        m.texturas["Pintura"] = Image.new("RGBA", (4, 4), (0, 200, 0, 255))
        with tempfile.TemporaryDirectory() as tmp:
            exportar.exportar(m, tmp, "cuadrado", escala=2.0)
            self.assertEqual(os.listdir(tmp), ["cuadrado.glb"])
            with open(os.path.join(tmp, "cuadrado.glb"), "rb") as f:
                m2 = formatos.leer_malla(f.read())
        self.assertEqual(m2.triangulos(), 2)
        lo, hi = m2.caja()
        np.testing.assert_allclose(hi - lo, [4, 4, 0], atol=1e-5)
        im = next(iter(m2.texturas.values()))
        self.assertEqual(im.getpixel((0, 0)), (0, 200, 0, 255))
        self.assertEqual(list(m2.piezas()), ["Pieza1"])

    def test_transparentes_sin_negro(self):
        a = np.zeros((16, 16, 4), np.uint8)
        a[4:8, 4:8] = (30, 200, 40, 255)
        im = exportar.rellenar_transparentes(Image.fromarray(a, "RGBA"))
        r = np.asarray(im)
        np.testing.assert_array_equal(r[..., 3], a[..., 3])
        self.assertTrue((r[..., 1] == 200).all())
        np.testing.assert_array_equal(r[4:8, 4:8], a[4:8, 4:8])

    def test_normales_suaves_en_curvas(self):
        a = np.radians(np.arange(0, 360, 20))
        anillo = np.stack([np.cos(a), np.zeros_like(a), np.sin(a)], 1)
        tris = np.array([[anillo[i], anillo[(i + 1) % len(a)], anillo[i] + [0, 1, 0]] for i in range(len(a))])
        n = exportar.normales(tris)
        self.assertLess(abs(n[0, 0, 1]), 1e-6)
        np.testing.assert_allclose(np.abs(n[0, 0]), [1, 0, 0], atol=0.02)

    def test_normales_de_cubo_planas(self):
        jar = nucleo.Malla()
        caja = {"from": [0, 0, 0], "to": [16, 16, 16], "faces": {d: {"texture": "#t"} for d in
                                                                  ("north", "south", "east", "west", "up", "down")}}
        nucleo.Minecraft(None)._cubo(caja, {}, "m", jar)
        pos = np.concatenate([b[0] for b in jar.todo()])
        n = exportar.normales(pos)
        # cada normal es perpendicular a un eje: (1,0,0), (0,1,0) ...
        self.assertTrue(np.allclose(np.sort(np.abs(n), axis=-1)[..., 2], 1, atol=1e-6))

    def test_visor_dibuja(self):
        m = formatos.leer_malla(fbx_cuadrado(), "a.fbx")
        m.texturas["Pintura"] = Image.new("RGBA", (4, 4), (250, 0, 0, 255))
        im = vista.Escena(m).dibujar(80, 60, giro=0, inclinacion=0)
        rojos = (np.asarray(im)[..., 0] > 150).sum()
        self.assertGreater(rojos, 1000)


def escribir(ruta, datos):
    with open(ruta, "wb") as f:
        f.write(datos if isinstance(datos, bytes) else datos.encode())


class Animaciones(unittest.TestCase):
    def test_molang(self):
        import animaciones
        self.assertAlmostEqual(animaciones.molang("math.sin(query.anim_time * 90) * 10", 1.0), 10.0)
        self.assertAlmostEqual(animaciones.molang("q.anim_time > 0.5 ? 3 : -2", 1.0), 3.0)
        self.assertEqual(animaciones.molang("variable.x + __import__('os')", 0), 0.0)
        self.assertEqual(animaciones.molang("-(2+3)*2", 0), -10.0)

    def test_criatura_animada_glb_y_fbx(self):
        import json
        import zipfile
        geo = {"minecraft:geometry": [{"description": {"identifier": "geometry.bicho", "texture_width": 16,
                                                       "texture_height": 16},
               "bones": [{"name": "cuerpo", "pivot": [0, 0, 0], "cubes": [{"origin": [-2, 0, -2], "size": [4, 4, 4], "uv": [0, 0]}]},
                         {"name": "brazo", "parent": "cuerpo", "pivot": [0, 4, 0],
                          "cubes": [{"origin": [-1, 4, -1], "size": [2, 6, 2], "uv": [0, 0]}]}]}]}
        anim = {"animations": {"animation.bicho.saludar": {"loop": True, "animation_length": 1.0, "bones": {
            "brazo": {"rotation": {"0.0": [0, 0, 0], "1.0": [0, 0, 90]}}}}}}
        with tempfile.TemporaryDirectory() as tmp:
            jar = os.path.join(tmp, "m.jar")
            with zipfile.ZipFile(jar, "w") as z:
                z.writestr("assets/x/geo/bicho.geo.json", json.dumps(geo))
                z.writestr("assets/x/animations/bicho.animation.json", json.dumps(anim))
                z.writestr("assets/x/textures/entity/bicho.png", png((10, 200, 10, 255), 16))
            mod = contenido.Mod(jar)
            item = next(i for i in mod.items if i.tipo == "geo")
            self.assertIn("Animación", [r for r, _, _ in mod.componentes(item)])
            rig = mod.rig(item, mod.malla(item))
            _, tiempos, canales = rig.animaciones[0]
            self.assertEqual(len(tiempos), 25)
            np.testing.assert_allclose(np.degrees(canales[1]["r"][-1]), [0, 0, 90], atol=1e-6)
            dest = os.path.join(tmp, "salida")
            mod.exportar(item, dest, formato="glb")
            mod.exportar(item, dest, formato="fbx")
            mod.cerrar()
            carpeta = os.path.join(dest, "modelos")
            self.assertEqual(sorted(os.listdir(carpeta)), ["1.glb", "2.fbx"])
            for f in ("1.glb", "2.fbx"):
                with open(os.path.join(carpeta, f), "rb") as fh:
                    crudo = fh.read()
                for palabra in (b"bicho", b"brazo", b"cuerpo", b"saludar"):
                    self.assertNotIn(palabra, crudo)
            with open(os.path.join(carpeta, "1.glb"), "rb") as fh:
                crudo = fh.read()
            js = json.loads(crudo[20:20 + struct.unpack_from("<I", crudo, 12)[0]])
            self.assertEqual(len(js["skins"][0]["joints"]), 2)
            self.assertEqual(js["animations"][0]["name"], "Animacion1")
            with open(os.path.join(carpeta, "2.fbx"), "rb") as fh:
                m = formatos.leer_malla(fh.read())
            self.assertEqual(m.triangulos(), 24)


X_ANIMADO = """xof 0303txt 0032
AnimTicksPerSecond { 100; }
Frame Raiz {
 FrameTransformMatrix { 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1;; }
 Frame Brazo {
  FrameTransformMatrix { 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,1,0,1;; }
 }
 Mesh Cuerpo {
  3; 0;0;0;, 0;1;0;, 1;1;0;;
  1; 3;0,1,2;;
  MeshTextureCoords { 3; 0;0;, 0;1;, 1;1;; }
  SkinWeights { "Brazo"; 2; 1,2; 1.0,0.5; 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,-1,0,1;; }
  SkinWeights { "Raiz"; 2; 0,2; 1.0,0.5; 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1;; }
 }
}
AnimationSet Saludo {
 Animation { { Brazo } AnimationKey { 2; 2; 0;3;0,1,0;;, 100;3;2,1,0;;; } }
}
"""


class AnimacionesZomboid(unittest.TestCase):
    def test_x_con_piel_y_animacion(self):
        import animaciones
        import esqueletos
        rig = esqueletos.rig_de(X_ANIMADO.encode())
        self.assertEqual([h.nombre for h in rig.huesos], ["Raiz", "Brazo"])
        self.assertEqual(len(rig.piel), 1)
        self.assertEqual(rig.animaciones[0][0], "Saludo")
        self.assertEqual(len(rig.animaciones[0][1]), 25)
        pos, _, _, j, w = rig.piel[0]
        # el vértice 2 se reparte mitad y mitad entre los dos huesos
        k = [tuple(np.round(p, 4)) for p in pos.reshape(-1, 3)].index((1.0, 1.0, 0.0))
        self.assertAlmostEqual(float(w.reshape(-1, 4)[k].max()), 0.5)
        mundo = animaciones.pose(rig, 0, 24)
        np.testing.assert_allclose(mundo[1][:3, 3], [2, 1, 0], atol=1e-6)

    def test_mod_con_anims(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = os.path.join(tmp, "M", "media", "anims_X")
            os.makedirs(r)
            escribir(os.path.join(r, "Saludo.x"), X_ANIMADO)
            mod = contenido.Mod(os.path.join(tmp, "M"))
            items = [i for i in mod.items if i.tipo == "pzanim"]
            self.assertEqual(len(items), 1)
            self.assertFalse([i for i in mod.items if i.nombre.startswith("[malla 3D]")])
            dest = os.path.join(tmp, "salida")
            for f in ("glb", "fbx"):
                mod.exportar(items[0], dest, formato=f)
            mod.cerrar()
            for f in ("1.glb", "2.fbx"):
                with open(os.path.join(dest, "modelos", f), "rb") as fh:
                    crudo = fh.read()
                for palabra in (b"Saludo", b"Brazo", b"Raiz", b"Cuerpo"):
                    self.assertNotIn(palabra, crudo)


class Zomboid(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        r = os.path.join(self.tmp.name, "MiMod", "42", "media")
        for d in ("models_X/Vehicles", "models_X/Skinned/Clothes", "textures/Vehicles", "textures/Clothes",
                  "scripts", "clothing/clothingItems"):
            os.makedirs(os.path.join(r, d))
        piezas = ""
        for i, nombre in enumerate(["Body", "Rotor0", "Rotor45", "Rotor90", "Blur"]):
            b = 4 * i
            piezas += f"o {nombre}\nv 0 {i} 0\nv 1 {i} 0\nv 1 {i + 1} 0\nv 0 {i + 1} 0\nf {b + 1} {b + 2} {b + 3} {b + 4}\n"
        escribir(os.path.join(r, "models_X/Vehicles/Auto.obj"), piezas)
        escribir(os.path.join(r, "models_X/Skinned/Clothes/Saco.fbx"), fbx_cuadrado())
        escribir(os.path.join(r, "textures/Vehicles/Piel.png"), png((0, 0, 255, 255)))
        escribir(os.path.join(r, "textures/Vehicles/Rotor.png"), png((255, 255, 0, 255)))
        escribir(os.path.join(r, "textures/Clothes/Saco_Rojo.png"), png((255, 0, 0, 255)))
        escribir(os.path.join(r, "textures/Item_Saco.png"), png((9, 9, 9, 255)))
        escribir(os.path.join(r, "scripts/autos.txt"), """module Base {
            model AutoBody { mesh = Vehicles//Auto|Body, scale = 0.5, }
            model AutoRotor0 { mesh = Vehicles/Auto|Rotor0, texture = Vehicles/Rotor, }
            vehicle Auto { model { file = AutoBody, } skin { texture = Vehicles/Piel, } }
            item Saco { DisplayName = Saco largo, ClothingItem = Saco, Icon = Saco, }
        }""")
        escribir(os.path.join(r, "clothing/clothingItems/Saco.xml"), 
            "<clothingItem><m_MaleModel>Skinned\\Clothes\\Saco</m_MaleModel>"
            "<textureChoices>Clothes\\Saco_Rojo</textureChoices></clothingItem>")
        self.mod = contenido.Mod(os.path.join(self.tmp.name, "MiMod"))
        self.obj = {i.extra["objeto"].nombre: i for i in self.mod.items if i.tipo == "pz"}

    def tearDown(self):
        self.mod.cerrar()
        self.tmp.cleanup()

    def test_objetos(self):
        self.assertEqual(set(self.obj), {"AutoBody", "AutoRotor0", "Auto", "Saco"})

    def test_submalla_y_piel(self):
        m = self.mod.malla(self.obj["AutoBody"])
        self.assertEqual(list(m.piezas()), ["Body"])
        im = next(iter(m.texturas.values()))
        self.assertEqual(im.getpixel((0, 0)), (0, 0, 255, 255))

    def test_vehiculo_completo(self):
        item = self.obj["Auto"]
        m = self.mod.malla(item)
        self.assertEqual(len(m.piezas()), 5)
        colores = {b[3]: m.texturas[b[2]].getpixel((0, 0)) for b in m.todo()}
        self.assertEqual(colores["Rotor0"], (255, 255, 0, 255))
        self.assertEqual(colores["Body"], (0, 0, 255, 255))
        self.assertEqual(self.mod.ocultas_iniciales(item, m), {"Rotor45", "Rotor90", "Blur"})

    def test_ropa(self):
        item = self.obj["Saco"]
        m = self.mod.malla(item)
        self.assertEqual(next(iter(m.texturas.values())).getpixel((0, 0)), (255, 0, 0, 255))
        roles = {r for r, _, _ in self.mod.componentes(item)}
        self.assertTrue({"Definición", "Malla", "Textura", "Usado por", "Ícono"} <= roles)

    def test_fbx_estatico(self):
        with tempfile.TemporaryDirectory() as dest:
            self.mod.exportar(self.obj["Saco"], dest, formato="fbx")
            with open(os.path.join(dest, "modelos", "1.fbx"), "rb") as f:
                crudo = f.read()
            self.assertNotIn(b"Saco", crudo)
            m = formatos.leer_malla(crudo)
            self.assertEqual(m.triangulos(), 2)
            im = next(v for v in m.texturas.values() if v is not None)
            self.assertEqual(im.getpixel((0, 0)), (255, 0, 0, 255))

    def test_exportar_con_originales(self):
        with tempfile.TemporaryDirectory() as dest:
            self.mod.exportar(self.obj["Auto"], dest)
            carpeta = os.path.join(dest, "modelos")
            self.assertEqual(os.listdir(carpeta), ["1.glb"])
            with open(os.path.join(carpeta, "1.glb"), "rb") as f:
                crudo = f.read()
            self.assertNotIn(b"generator", crudo)
            for palabra in (b"Auto", b"Body", b"Rotor", b"Piel"):
                self.assertNotIn(palabra, crudo)
            self.mod.exportar(self.obj["Saco"], dest)
            self.assertEqual(sorted(os.listdir(carpeta)), ["1.glb", "2.glb"])
            with open(os.path.join(carpeta, "1.glb"), "rb") as f:
                m = formatos.leer_malla(f.read())
            self.assertEqual(set(m.piezas()), {"Pieza1", "Pieza2"})
            lo, hi = m.caja()
            self.assertAlmostEqual(float(hi[1] - lo[1]), 2 * 0.5 / zomboid.METROS_POR_STUD, places=4)

    def test_parser_de_scripts(self):
        a = zomboid.parsear_script("module X { /* c */ model A { mesh = w//b/c, attachment world { offset = 0 1 2, } } }")
        m = next(b for b in a.recorrer() if b.tipo == "model")
        self.assertEqual(m.nombre, "A")
        self.assertEqual(m.get("mesh"), "w//b/c")
        self.assertEqual(zomboid.normalizar("media\\models_X\\w//b/C.FBX"), "w/b/c")


if __name__ == "__main__":
    unittest.main()
