import io
import json
import os
import struct
import sys
import tempfile
import unittest
import zipfile

AQUI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(AQUI))

from PIL import Image  # noqa: E402

import contenido  # noqa: E402


def png(color=(200, 40, 40, 255), lado=16):
    b = io.BytesIO()
    Image.new("RGBA", (lado, lado), color).save(b, "PNG")
    return b.getvalue()


def cadena(s):
    return struct.pack("<i", len(s)) + s.encode()


def pack():
    p = png(lado=32)
    cabeza = struct.pack("<i", 1) + cadena("pagina") + struct.pack("<ii", 1, 1)
    cabeza += cadena("sillon_0") + struct.pack("<8i", 0, 0, 8, 8, 2, 2, 16, 16)
    return b"PZPK" + struct.pack("<i", 1) + cabeza + struct.pack("<i", len(p)) + p


class Prueba(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        ruta = os.path.join(cls.tmp.name, "mod.jar")
        with open(os.path.join(AQUI, "datos", "BichoModel.class"), "rb") as f:
            clase = f.read()
        cubo = {"from": [0, 0, 0], "to": [16, 8, 16], "faces": {"up": {"texture": "#t"}, "north": {"texture": "#t"}}}
        geo = {"minecraft:geometry": [{"description": {"identifier": "g", "texture_width": 64, "texture_height": 64},
               "bones": [{"name": "cuerpo", "pivot": [0, 0, 0], "cubes": [{"origin": [-4, 0, -4], "size": [8, 8, 8], "uv": [0, 0]}]},
                         {"name": "cabeza", "parent": "cuerpo", "pivot": [0, 8, 0], "rotation": [20, 0, 0],
                          "cubes": [{"origin": [-2, 8, -2], "size": [4, 4, 4], "uv": {"north": {"uv": [0, 0], "uv_size": [4, 4]}}}]}]}]}
        with zipfile.ZipFile(ruta, "w") as z:
            z.writestr("assets/m/models/block/sillon.json", json.dumps({"textures": {"t": "m:block/tela"}, "elements": [cubo]}))
            z.writestr("assets/m/textures/block/tela.png", png())
            z.writestr("assets/m/geo/zombie.geo.json", json.dumps(geo))
            z.writestr("assets/m/textures/entity/zombie.png", png(lado=64))
            z.writestr("assets/m/textures/entity/bicho.png", png(lado=64))
            z.writestr("assets/m/animations/zombie.animation.json", "{}")
            z.writestr("assets/m/sounds/grr.ogg", b"OggS")
            z.writestr("prueba/BichoModel.class", clase)
            z.writestr("media/texturepacks/m.pack", pack())
            z.writestr("../../fuera.txt", "x")
        cls.mod = contenido.Mod(ruta)

    @classmethod
    def tearDownClass(cls):
        cls.mod.cerrar()
        cls.tmp.cleanup()

    def uno(self, tipo):
        return next(i for i in self.mod.items if i.tipo == tipo)

    def test_lista_todo(self):
        claves = {i.clave for i in self.mod.items}
        self.assertEqual(set(self.mod.f.archivos), claves)
        self.assertEqual(self.mod.avisos, [])

    def test_bloque(self):
        self.assertEqual(self.mod.malla(self.uno("mc")).triangulos(), 4)

    def test_geckolib(self):
        m = self.mod.malla(self.uno("geo"))
        self.assertEqual(m.triangulos(), 14)
        self.assertEqual({c[3] for c in m.caras}, {"cuerpo", "cabeza"})

    def test_java(self):
        item = self.uno("java")
        m = self.mod.malla(item)
        self.assertEqual({c[3] for c in m.caras}, {"body", "head", "leg"})
        self.assertEqual(m.triangulos(), 36)
        ys = [v[1] * 16 for c in m.caras for v in c[0]]
        self.assertAlmostEqual(min(ys), 0)        # las patas tocan el piso
        self.assertAlmostEqual(max(ys), 17.25)    # cabeza inflada

    def test_sprite(self):
        s = self.mod.sprite(self.uno("sprite"))
        self.assertEqual(s.size, (16, 16))
        self.assertEqual(s.getpixel((2, 2))[3], 255)
        self.assertEqual(s.getpixel((0, 0))[3], 0)

    def test_extraer_todo_sin_salirse(self):
        destino = os.path.join(self.tmp.name, "a", "b", "salida")
        os.makedirs(destino)
        for item in self.mod.items:
            self.mod.exportar(item, destino)
        self.assertFalse(os.path.exists(os.path.join(self.tmp.name, "a", "fuera.txt")))
        self.assertTrue(os.path.exists(os.path.join(destino, "originales", "fuera.txt")))
        self.assertTrue(os.path.exists(os.path.join(destino, "originales", "assets", "m", "sounds", "grr.ogg")))
        import formatos
        glbs = sorted(os.listdir(os.path.join(destino, "modelos")), key=lambda f: int(f[:-4]))
        self.assertEqual(glbs, [f"{i}.glb" for i in range(1, len(glbs) + 1)])
        piezas = set()
        for g in glbs:
            with open(os.path.join(destino, "modelos", g), "rb") as f:
                piezas |= set(formatos.leer_malla(f.read()).piezas())
        self.assertNotIn("cabeza", piezas)

    def test_blockbench_del_repo(self):
        ruta = os.path.join(AQUI, "..", "..", "starnpcs", "src", "main", "resources")
        if not os.path.isdir(ruta):
            self.skipTest("sin el mod de ejemplo")
        mod = contenido.Mod(ruta)
        item = next(i for i in mod.items if i.tipo == "bbmodel")
        self.assertGreater(mod.malla(item).triangulos(), 50)


if __name__ == "__main__":
    unittest.main()
