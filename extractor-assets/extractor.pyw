"""Extractor de assets de mods (Minecraft y Project Zomboid) para Roblox."""
import math
import os
import sys
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

from PIL import Image, ImageTk

import contenido
import nucleo


class App:
    def __init__(self, raiz):
        self.raiz = raiz
        raiz.title("Extractor de assets para Roblox")
        raiz.geometry("1100x680")
        raiz.minsize(880, 520)
        self.mod = None
        self.visibles = []
        self.malla = None
        self.imagen = None
        self.foto = None
        self.texturas_elegidas = {}
        self.giro, self.inclinacion = 35.0, 25.0
        self.vanilla = None

        barra = ttk.Frame(raiz, padding=8)
        barra.pack(fill="x")
        ttk.Button(barra, text="Abrir mod (.jar / .zip)", command=self.abrir_archivo).pack(side="left")
        ttk.Button(barra, text="Abrir carpeta de mod", command=self.abrir_carpeta).pack(side="left", padx=6)
        ttk.Button(barra, text="Minecraft original (opcional)", command=self.elegir_vanilla).pack(side="left")
        ttk.Button(barra, text="EXTRAER TODO", command=self.extraer_todo).pack(side="right")

        abajo = ttk.Frame(raiz, padding=8)
        self.estado = tk.StringVar(value="Abrí un mod para empezar.")
        ttk.Label(raiz, textvariable=self.estado, padding=(8, 0, 8, 8), wraplength=1060).pack(side="bottom", anchor="w")
        abajo.pack(side="bottom", fill="x")
        ttk.Label(abajo, text="Studs por bloque:").pack(side="left")
        self.escala = tk.StringVar(value="4")
        ttk.Entry(abajo, textvariable=self.escala, width=6).pack(side="left", padx=4)
        ttk.Button(abajo, text="Elegir textura para el modelo", command=self.elegir_textura).pack(side="left", padx=8)
        ttk.Button(abajo, text="Exportar seleccionados", command=self.exportar).pack(side="right")

        cuerpo = ttk.Frame(raiz, padding=(8, 0))
        cuerpo.pack(fill="both", expand=True)
        izq = ttk.Frame(cuerpo, width=440)
        izq.pack(side="left", fill="y")
        izq.pack_propagate(False)
        self.categoria = tk.StringVar(value="Todo")
        self.combo = ttk.Combobox(izq, textvariable=self.categoria, state="readonly", values=["Todo"])
        self.combo.pack(fill="x")
        self.combo.bind("<<ComboboxSelected>>", lambda _: self.filtrar())
        ttk.Label(izq, text="Buscar:").pack(anchor="w")
        self.filtro = tk.StringVar()
        self.filtro.trace_add("write", lambda *_: self.filtrar())
        ttk.Entry(izq, textvariable=self.filtro).pack(fill="x", pady=(0, 4))
        marco = ttk.Frame(izq)
        marco.pack(fill="both", expand=True)
        self.lista = tk.Listbox(marco, selectmode="extended", activestyle="none", exportselection=False)
        sb = ttk.Scrollbar(marco, command=self.lista.yview)
        self.lista.config(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.lista.pack(side="left", fill="both", expand=True)
        self.lista.bind("<<ListboxSelect>>", lambda _: self.previsualizar())

        self.lienzo = tk.Canvas(cuerpo, bg="#2b2d31", highlightthickness=0)
        self.lienzo.pack(side="left", fill="both", expand=True, padx=(8, 0))
        self.lienzo.bind("<Configure>", lambda _: self.dibujar())
        self.lienzo.bind("<ButtonPress-1>", lambda e: setattr(self, "raton", (e.x, e.y)))
        self.lienzo.bind("<B1-Motion>", self.arrastrar)
        self.texto = None

    # -------- abrir
    def elegir_vanilla(self):
        ruta = filedialog.askopenfilename(title="client .jar de Minecraft", filetypes=[("JAR", "*.jar")])
        if ruta:
            self.vanilla = nucleo.Fuente(ruta)
            if self.mod:
                self.mod.vanilla = self.vanilla
            self.estado.set("Minecraft original cargado (completa modelos base).")

    def abrir_archivo(self):
        ruta = filedialog.askopenfilename(title="Elegí el mod", filetypes=[("Mods", "*.jar *.zip"), ("Todos", "*.*")])
        if ruta:
            self.abrir(ruta)

    def abrir_carpeta(self):
        ruta = filedialog.askdirectory(title="Elegí la carpeta del mod")
        if ruta:
            self.abrir(ruta)

    def abrir(self, ruta):
        self.raiz.config(cursor="watch")
        self.estado.set("Leyendo el mod...")
        self.raiz.update()
        try:
            nuevo = contenido.Mod(ruta, self.vanilla)
            if self.mod:
                self.mod.cerrar()
            self.mod = nuevo
        except Exception as e:
            messagebox.showerror("No pude abrir el mod", str(e))
            return
        finally:
            self.raiz.config(cursor="")
        cuenta = {}
        for i in self.mod.items:
            cuenta[i.categoria] = cuenta.get(i.categoria, 0) + 1
        self.combo.config(values=["Todo"] + [f"{c} ({cuenta[c]})" for c in contenido.CATEGORIAS if c in cuenta])
        self.categoria.set("Todo")
        self.texturas_elegidas = {}
        self.malla = self.imagen = self.texto = None
        self.filtro.set("")
        self.filtrar()
        self.dibujar()
        aviso = f" {len(self.mod.avisos)} archivos no se pudieron analizar (igual se extraen)." if self.mod.avisos else ""
        self.estado.set(f"{len(self.mod.items)} elementos encontrados.{aviso}")

    def filtrar(self):
        if not self.mod:
            return
        cat = self.categoria.get().rsplit(" (", 1)[0]
        q = self.filtro.get().lower()
        self.visibles = [i for i in self.mod.items
                         if (cat == "Todo" or i.categoria == cat) and q in i.nombre.lower()]
        self.visibles.sort(key=lambda i: (contenido.CATEGORIAS.index(i.categoria), i.nombre.lower()))
        self.lista.delete(0, "end")
        self.lista.insert("end", *[i.nombre for i in self.visibles])

    def actual(self):
        sel = self.lista.curselection()
        if not sel:
            return None
        activo = self.lista.index("active")
        return self.visibles[activo if activo in sel else sel[0]]

    def elegir_textura(self):
        item = self.actual()
        if not item or item.tipo not in ("geo", "java", "bbmodel", "pz"):
            messagebox.showinfo("Textura", "Primero elegí un modelo de criatura o de Zomboid.")
            return
        ventana = tk.Toplevel(self.raiz)
        ventana.title("Elegí la textura")
        ventana.geometry("560x420")
        ventana.transient(self.raiz)
        q = tk.StringVar()
        ttk.Entry(ventana, textvariable=q).pack(fill="x", padx=8, pady=8)
        lb = tk.Listbox(ventana)
        lb.pack(fill="both", expand=True, padx=8, pady=(0, 8))
        todas = self.mod.texturas()

        def llenar(*_):
            lb.delete(0, "end")
            lb.insert("end", *[t for t in todas if q.get().lower() in t])

        def usar(_=None):
            if lb.curselection():
                self.texturas_elegidas[id(item)] = lb.get(lb.curselection()[0])
                ventana.destroy()
                self.previsualizar(item)

        q.trace_add("write", llenar)
        lb.bind("<Double-Button-1>", usar)
        ttk.Button(ventana, text="Usar esta textura", command=usar).pack(pady=(0, 8))
        llenar()

    # -------- vista previa
    def previsualizar(self, item=None):
        item = item or self.actual()
        if not item:
            return
        self.malla = self.imagen = self.texto = None
        try:
            if item.tipo in ("mc", "pz", "geo", "bbmodel", "java"):
                self.malla = self.mod.malla(item, self.texturas_elegidas.get(id(item)))
                if self.malla is None:
                    self.texto = "FBX: no tiene vista previa.\nSe exporta tal cual y Roblox lo importa."
                    self.estado.set(item.nombre)
                else:
                    avisos = " ".join(dict.fromkeys(self.malla.avisos))
                    self.estado.set(f"{self.malla.triangulos()} triángulos. {avisos}")
            elif item.tipo == "sprite":
                self.imagen = self.mod.sprite(item)
                self.estado.set(f"Sprite {self.imagen.width}x{self.imagen.height}")
            elif item.categoria == "Texturas":
                self.imagen = self.mod.imagen(item.clave)
                self.estado.set(f"{item.nombre} · {self.imagen.width}x{self.imagen.height}")
            else:
                datos = self.mod.datos(item)
                self.estado.set(f"{item.nombre} · {len(datos):,} bytes")
                if item.categoria in ("Textos y datos", "Animaciones") and b"\0" not in datos[:4000]:
                    self.texto = datos[:3000].decode("utf-8", "replace")
                else:
                    self.texto = f"{item.categoria}: sin vista previa.\nPodés extraerlo con 'Exportar seleccionados'."
        except Exception as e:
            self.texto = "No se puede mostrar."
            self.estado.set(f"{item.nombre}: {e}")
        self.dibujar()

    def arrastrar(self, e):
        x, y = self.raton
        self.giro += (e.x - x) * 0.6
        self.inclinacion = max(-89, min(89, self.inclinacion + (e.y - y) * 0.6))
        self.raton = (e.x, e.y)
        self.dibujar()

    def dibujar(self):
        c = self.lienzo
        c.delete("all")
        w, h = c.winfo_width(), c.winfo_height()
        if self.imagen is not None:
            k = min((w - 20) / self.imagen.width, (h - 20) / self.imagen.height)
            k = max(1, int(k)) if k >= 1 else max(k, 0.01)
            tam = (max(1, int(self.imagen.width * k)), max(1, int(self.imagen.height * k)))
            self.foto = ImageTk.PhotoImage(self.imagen.resize(tam, Image.NEAREST))
            c.create_image(w / 2, h / 2, image=self.foto)
            return
        if self.texto is not None:
            c.create_text(10, 10, text=self.texto, fill="#ddd", anchor="nw", width=w - 20, font=("Consolas", 9))
            return
        if not self.malla or not self.malla.caras:
            c.create_text(w / 2, h / 2, text="Vista previa", fill="#888")
            return
        puntos = [p for cara in self.malla.caras for p in cara[0]]
        centro = [(min(p[i] for p in puntos) + max(p[i] for p in puntos)) / 2 for i in range(3)]
        radio = max(math.dist(p, centro) for p in puntos) or 1
        k = min(w, h) * 0.45 / radio
        a, b = math.radians(self.giro + 180), math.radians(self.inclinacion)

        def ver(p):
            x, y, z = (p[i] - centro[i] for i in range(3))
            x, z = x * math.cos(a) + z * math.sin(a), -x * math.sin(a) + z * math.cos(a)
            y, z = y * math.cos(b) - z * math.sin(b), y * math.sin(b) + z * math.cos(b)
            return x, y, z

        # La vista previa usa un color promedio por cara; la exportación lleva la textura completa.
        paso = max(1, len(self.malla.caras) // 4000)
        dibujo = []
        for verts, uvs, tex, *_ in self.malla.caras[::paso]:
            v = [ver(p) for p in verts]
            im = self.malla.texturas[tex]
            us, vs = [u for u, _ in uvs], [t for _, t in uvs]
            caja = (int(min(us) % 1 * im.width), int(min(vs) % 1 * im.height))
            fin = (max(caja[0] + 1, min(im.width, caja[0] + int((max(us) - min(us)) * im.width))),
                   max(caja[1] + 1, min(im.height, caja[1] + int((max(vs) - min(vs)) * im.height))))
            r, g, bl = im.crop(caja + fin).resize((1, 1)).convert("RGB").getpixel((0, 0))
            u1 = [v[1][i] - v[0][i] for i in range(3)]
            u2 = [v[2][i] - v[0][i] for i in range(3)]
            n = (u1[1] * u2[2] - u1[2] * u2[1], u1[2] * u2[0] - u1[0] * u2[2], u1[0] * u2[1] - u1[1] * u2[0])
            luz = 0.55 + 0.45 * abs(n[0] * 0.3 + n[1] * 0.6 + n[2] * 0.74) / (math.hypot(*n) or 1)
            color = "#%02x%02x%02x" % tuple(min(255, int(x * luz)) for x in (r, g, bl))
            pantalla = [co for p in v for co in (w / 2 + p[0] * k, h / 2 - p[1] * k)]
            dibujo.append((sum(p[2] for p in v) / len(v), pantalla, color))
        for _, pantalla, color in sorted(dibujo, key=lambda d: d[0]):
            c.create_polygon(pantalla, fill=color, outline=color)

    # -------- exportar
    def exportar(self):
        sel = self.lista.curselection()
        if not sel:
            messagebox.showinfo("Exportar", "Primero elegí uno o más elementos de la lista.")
            return
        self._guardar([self.visibles[i] for i in sel])

    def extraer_todo(self):
        if not self.mod:
            messagebox.showinfo("Extraer todo", "Primero abrí un mod.")
            return
        self._guardar(self.mod.items)

    def _guardar(self, items):
        try:
            escala = float(self.escala.get().replace(",", "."))
            assert escala > 0
        except (ValueError, AssertionError):
            messagebox.showerror("Escala", "La escala tiene que ser un número mayor que cero.")
            return
        destino = filedialog.askdirectory(title="¿Dónde guardo los archivos?")
        if not destino:
            return
        hechos, errores = 0, []
        self.raiz.config(cursor="watch")
        for n, item in enumerate(items):
            if n % 25 == 0:
                self.estado.set(f"Extrayendo {n + 1} de {len(items)}...")
                self.raiz.update()
            try:
                errores += self.mod.exportar(item, destino, escala, self.texturas_elegidas.get(id(item)))
                hechos += 1
            except Exception as ex:
                errores.append(f"NO SE EXPORTÓ {item.nombre}: {ex}")
        self.raiz.config(cursor="")
        errores = list(dict.fromkeys(errores))
        texto = f"Exporté {hechos} de {len(items)} en:\n{destino}"
        if errores:
            with open(os.path.join(destino, "avisos.txt"), "w", encoding="utf-8") as f:
                f.write("\n".join(errores))
            texto += f"\n\nHay {len(errores)} avisos, guardados en avisos.txt."
        self.estado.set("Listo.")
        messagebox.showinfo("Listo", texto)


def autoprueba(ruta_salida):
    """La usa la compilación: confirma que el .exe abre y exporta."""
    import json
    import shutil
    import tempfile
    import zipfile

    tmp = tempfile.mkdtemp()
    jar = os.path.join(tmp, "p.jar")
    with zipfile.ZipFile(jar, "w") as z:
        z.writestr("assets/p/geo/bicho.geo.json", json.dumps({"minecraft:geometry": [{
            "description": {"identifier": "g"},
            "bones": [{"name": "cuerpo", "cubes": [{"origin": [0, 0, 0], "size": [8, 8, 8], "uv": [0, 0]}]}]}]}))
    raiz = tk.Tk()
    app = App(raiz)
    app.abrir(jar)
    raiz.update()
    modelo = next(i for i in app.mod.items if i.tipo == "geo")
    app.previsualizar(modelo)
    app.mod.exportar(modelo, tmp)
    raiz.update()
    raiz.destroy()
    app.mod.cerrar()
    ok = any(f.endswith(".obj") for _, _, fs in os.walk(tmp) for f in fs)
    shutil.rmtree(tmp, ignore_errors=True)
    with open(ruta_salida, "w") as f:
        f.write("ok" if ok else "fallo")


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "--autoprueba":
        autoprueba(sys.argv[2])
    else:
        raiz = tk.Tk()
        App(raiz)
        raiz.mainloop()
