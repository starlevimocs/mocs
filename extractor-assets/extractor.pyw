"""Extractor de assets de mods (Minecraft y Project Zomboid) para Roblox."""
import os
import sys
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

from PIL import Image, ImageTk

import contenido
import nucleo
import vista
import zomboid

MARCA_SI, MARCA_NO = "☑", "☐"

# Se pega en la barra de comandos de Roblox Studio con los modelos seleccionados.
SCRIPT_ROBLOX = (
    'for _,m in ipairs(game.Selection:Get()) do for _,p in ipairs({m, unpack(m:GetDescendants())}) do '
    'if p:IsA("SurfaceAppearance") then p.AlphaMode = Enum.AlphaMode.Transparency '
    'elseif p:IsA("MeshPart") and p.TextureID ~= "" and not p:FindFirstChildOfClass("SurfaceAppearance") then '
    'local s = Instance.new("SurfaceAppearance") s.ColorMap = p.TextureID '
    's.AlphaMode = Enum.AlphaMode.Transparency s.Parent = p end end end')


class App:
    def __init__(self, raiz):
        self.raiz = raiz
        raiz.title("Extractor de assets para Roblox")
        raiz.geometry("1380x800")
        raiz.minsize(1100, 620)
        self.mod = None
        self.visibles = []
        self.item = None
        self.escena = None
        self.malla = None
        self.imagen = self.foto = None
        self.texto = None
        self.texturas_elegidas = {}
        self.ocultas = {}
        self.giradas = set()
        self.giro, self.inclinacion, self.zoom = 35.0, 22.0, 1.0
        self.resaltada = None
        self.vanilla = None
        self.base_pz = None
        self._pendiente = None
        self.rig = None
        self.anim = None
        self.cuadro = 0
        self.reproduciendo = False

        # ---------------- barra superior
        barra = ttk.Frame(raiz, padding=(8, 8, 8, 4))
        barra.pack(fill="x")
        ttk.Button(barra, text="Abrir mod (.jar / .zip)", command=self.abrir_archivo).pack(side="left")
        ttk.Button(barra, text="Abrir carpeta de mod", command=self.abrir_carpeta).pack(side="left", padx=4)
        ttk.Button(barra, text="Mods de Zomboid instalados", command=self.elegir_mod_instalado).pack(side="left", padx=4)
        ttk.Separator(barra, orient="vertical").pack(side="left", fill="y", padx=6)
        ttk.Button(barra, text="Juego base de Zomboid", command=self.elegir_base_pz).pack(side="left")
        ttk.Button(barra, text="Minecraft original", command=self.elegir_vanilla).pack(side="left", padx=4)
        ttk.Button(barra, text="EXTRAER TODO", command=self.extraer_todo).pack(side="right")

        self.estado = tk.StringVar(value="Abrí un mod para empezar.")
        ttk.Label(raiz, textvariable=self.estado, padding=(8, 0, 8, 6), wraplength=1340).pack(side="bottom", anchor="w")
        abajo = ttk.Frame(raiz, padding=(8, 4))
        abajo.pack(side="bottom", fill="x")
        ttk.Label(abajo, text="Studs por bloque (Minecraft):").pack(side="left")
        self.escala_mc = tk.StringVar(value="4")
        ttk.Entry(abajo, textvariable=self.escala_mc, width=5).pack(side="left", padx=(4, 14))
        ttk.Label(abajo, text="Studs por metro (Zomboid):").pack(side="left")
        self.escala_pz = tk.StringVar(value="3.57")
        ttk.Entry(abajo, textvariable=self.escala_pz, width=5).pack(side="left", padx=4)
        ttk.Button(abajo, text="Exportar seleccionados", command=self.exportar).pack(side="right")
        self.formato = tk.StringVar(value="GLB (Roblox)")
        ttk.Combobox(abajo, textvariable=self.formato, state="readonly", width=13,
                     values=["GLB (Roblox)", "FBX"]).pack(side="right", padx=(4, 8))
        ttk.Label(abajo, text="Formato:").pack(side="right")
        ttk.Button(abajo, text="Copiar script de transparencia para Roblox",
                   command=self.copiar_script).pack(side="right", padx=8)

        cuerpo = ttk.PanedWindow(raiz, orient="horizontal")
        cuerpo.pack(fill="both", expand=True, padx=8)

        # ---------------- lista
        izq = ttk.Frame(cuerpo)
        cuerpo.add(izq, weight=0)
        self.categoria = tk.StringVar(value="Todo")
        self.combo = ttk.Combobox(izq, textvariable=self.categoria, state="readonly", values=["Todo"], width=40)
        self.combo.pack(fill="x")
        self.combo.bind("<<ComboboxSelected>>", lambda _: self.filtrar())
        self.filtro = tk.StringVar()
        self.filtro.trace_add("write", lambda *_: self.filtrar())
        ttk.Entry(izq, textvariable=self.filtro).pack(fill="x", pady=4)
        marco = ttk.Frame(izq)
        marco.pack(fill="both", expand=True)
        self.lista = tk.Listbox(marco, selectmode="extended", activestyle="none", exportselection=False, width=46)
        sb = ttk.Scrollbar(marco, command=self.lista.yview)
        self.lista.config(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.lista.pack(side="left", fill="both", expand=True)
        self.lista.bind("<<ListboxSelect>>", lambda _: self.previsualizar())

        # ---------------- visor
        centro = ttk.Frame(cuerpo)
        cuerpo.add(centro, weight=1)
        self.lienzo = tk.Canvas(centro, bg="#2b2d31", highlightthickness=0)
        self.lienzo.pack(fill="both", expand=True)
        self.lienzo.bind("<Configure>", lambda _: self.dibujar())
        self.lienzo.bind("<ButtonPress-1>", lambda e: setattr(self, "raton", (e.x, e.y)))
        self.lienzo.bind("<B1-Motion>", self.arrastrar)
        self.lienzo.bind("<ButtonRelease-1>", lambda _: None if self.reproduciendo else self.dibujar())
        self.lienzo.bind("<MouseWheel>", lambda e: self.acercar(1.1 if e.delta > 0 else 1 / 1.1))
        self.lienzo.bind("<Button-4>", lambda _: self.acercar(1.1))
        self.lienzo.bind("<Button-5>", lambda _: self.acercar(1 / 1.1))
        herramientas = ttk.Frame(centro, padding=(0, 4))
        herramientas.pack(fill="x")
        ttk.Button(herramientas, text="Rotar (eje Z ↔ Y)", command=self.girar_ejes).pack(side="left")
        ttk.Button(herramientas, text="Vista inicial", command=self.vista_inicial).pack(side="left", padx=4)
        ttk.Label(herramientas, text="Arrastrá para girar, rueda para acercar.").pack(side="left", padx=8)
        fila_anim = ttk.Frame(centro, padding=(0, 0, 0, 4))
        fila_anim.pack(fill="x")
        ttk.Label(fila_anim, text="Animación:").pack(side="left")
        self.anim_nombre = tk.StringVar(value="(sin animaciones)")
        self.combo_anim = ttk.Combobox(fila_anim, textvariable=self.anim_nombre, state="disabled", width=34)
        self.combo_anim.pack(side="left", padx=4)
        self.combo_anim.bind("<<ComboboxSelected>>", lambda _: self.elegir_animacion())
        self.boton_play = ttk.Button(fila_anim, text="▶ Reproducir", command=self.reproducir, state="disabled")
        self.boton_play.pack(side="left")

        # ---------------- panel derecho
        der = ttk.Frame(cuerpo, width=380)
        cuerpo.add(der, weight=0)
        ttk.Label(der, text="Lo que forma este objeto", font=("Segoe UI", 10, "bold")).pack(anchor="w")
        self.arbol = ttk.Treeview(der, columns=("texto",), show="tree headings", height=11)
        self.arbol.heading("#0", text="Parte")
        self.arbol.heading("texto", text="Archivo / detalle")
        self.arbol.column("#0", width=110, stretch=False)
        self.arbol.column("texto", width=260)
        self.arbol.pack(fill="both", expand=True)
        self.arbol.bind("<Double-Button-1>", self.usar_componente)
        ttk.Label(der, text="Doble clic en una textura para aplicarla.", foreground="#666").pack(anchor="w")
        fila = ttk.Frame(der)
        fila.pack(fill="x", pady=4)
        ttk.Button(fila, text="Elegir textura del mod", command=self.elegir_textura).pack(side="left")
        ttk.Button(fila, text="Imagen del disco", command=self.textura_disco).pack(side="left", padx=4)
        ttk.Label(der, text="Piezas (clic: resaltar · doble clic: incluir/excluir)",
                  font=("Segoe UI", 10, "bold")).pack(anchor="w", pady=(6, 0))
        self.piezas = ttk.Treeview(der, columns=("tris",), show="tree headings", height=9)
        self.piezas.heading("#0", text="Pieza")
        self.piezas.heading("tris", text="Triángulos")
        self.piezas.column("#0", width=270)
        self.piezas.column("tris", width=80, anchor="e")
        self.piezas.pack(fill="both", expand=True)
        self.piezas.bind("<<TreeviewSelect>>", self.resaltar)
        self.piezas.bind("<Double-Button-1>", self.alternar_pieza)

        raiz.after(200, self.detectar_base)

    # ================================================== juego base / abrir
    def detectar_base(self):
        def trabajo():
            try:
                media, _ = zomboid.buscar_juego_base()
            except Exception:
                media = None
            if media and not self.base_pz:
                self.base_pz = zomboid.JuegoBase(media)
                self.raiz.after(0, lambda: self.estado.set(
                    f"Juego base de Zomboid encontrado: {media}. Abrí un mod para empezar."))
        threading.Thread(target=trabajo, daemon=True).start()

    def elegir_base_pz(self):
        ruta = filedialog.askdirectory(title="Carpeta de Project Zomboid (o su carpeta media)")
        if not ruta:
            return
        media = ruta if os.path.isdir(os.path.join(ruta, "models_X")) else os.path.join(ruta, "media")
        if not os.path.isdir(media):
            messagebox.showerror("Juego base", "Ahí no está la carpeta media de Project Zomboid.")
            return
        self.base_pz = zomboid.JuegoBase(media)
        if self.mod:
            self.mod.pz.base = self.base_pz
        self.estado.set(f"Juego base: {media}. Volvé a abrir el mod para buscar mallas del juego.")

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

    def elegir_mod_instalado(self):
        self.estado.set("Buscando mods instalados...")
        self.raiz.update()
        mods = zomboid.mods_instalados()
        if not mods:
            messagebox.showinfo("Mods", "No encontré mods de Zomboid. Usá 'Abrir carpeta de mod'.")
            return
        v = tk.Toplevel(self.raiz)
        v.title("Mods de Project Zomboid instalados")
        v.geometry("620x460")
        v.transient(self.raiz)
        lb = tk.Listbox(v)
        lb.pack(fill="both", expand=True, padx=8, pady=8)
        for nombre, carpeta in mods:
            lb.insert("end", f"{nombre}    —    {carpeta}")

        def abrir(_=None):
            if lb.curselection():
                carpeta = mods[lb.curselection()[0]][1]
                v.destroy()
                self.abrir(carpeta)

        lb.bind("<Double-Button-1>", abrir)
        ttk.Button(v, text="Abrir", command=abrir).pack(pady=(0, 8))
        self.estado.set(f"{len(mods)} mods encontrados.")

    def abrir(self, ruta):
        self.raiz.config(cursor="watch")
        self.estado.set("Leyendo el mod...")
        self.raiz.update()
        try:
            nuevo = contenido.Mod(ruta, self.vanilla, self.base_pz)
        except Exception as e:
            messagebox.showerror("No pude abrir el mod", str(e))
            return
        finally:
            self.raiz.config(cursor="")
        if self.mod:
            self.mod.cerrar()
        self.mod = nuevo
        cuenta = {}
        for i in self.mod.items:
            cuenta[i.categoria] = cuenta.get(i.categoria, 0) + 1
        self.combo.config(values=["Todo"] + [f"{c} ({cuenta[c]})" for c in contenido.CATEGORIAS if c in cuenta])
        self.categoria.set(f"Modelos 3D ({cuenta['Modelos 3D']})" if "Modelos 3D" in cuenta else "Todo")
        self.texturas_elegidas, self.ocultas, self.giradas = {}, {}, set()
        self.limpiar()
        self.filtro.set("")
        self.filtrar()
        aviso = f" {len(self.mod.avisos)} archivos no se pudieron analizar (igual se extraen)." if self.mod.avisos else ""
        base = "" if self.base_pz else " Sin juego base de Zomboid: los modelos que el mod toma del juego no se verán."
        self.estado.set(f"{len(self.mod.items)} elementos, {cuenta.get('Modelos 3D', 0)} modelos 3D.{aviso}{base}")

    def filtrar(self):
        if not self.mod:
            return
        cat = self.categoria.get().rsplit(" (", 1)[0]
        q = self.filtro.get().lower()
        self.visibles = [i for i in self.mod.items if (cat == "Todo" or i.categoria == cat) and q in i.nombre.lower()]
        self.visibles.sort(key=lambda i: (contenido.CATEGORIAS.index(i.categoria), i.nombre.lower()))
        self.lista.delete(0, "end")
        self.lista.insert("end", *[i.nombre for i in self.visibles])

    def actual(self):
        sel = self.lista.curselection()
        if not sel:
            return None
        activo = self.lista.index("active")
        return self.visibles[activo if activo in sel else sel[0]]

    # ================================================== vista previa
    def limpiar(self):
        self.item = self.escena = self.malla = self.imagen = self.texto = None
        self.rig, self.anim, self.cuadro, self.reproduciendo = None, None, 0, False
        self.combo_anim.config(values=[], state="disabled")
        self.anim_nombre.set("(sin animaciones)")
        self.boton_play.config(state="disabled", text="▶ Reproducir")
        self.resaltada = None
        self.arbol.delete(*self.arbol.get_children())
        self.piezas.delete(*self.piezas.get_children())
        self.dibujar()

    def previsualizar(self, item=None):
        item = item or self.actual()
        if not item:
            return
        cambio = item is not self.item
        self.limpiar()
        self.item = item
        if cambio:
            self.vista_inicial(dibujar=False)
        try:
            if self.mod.es_3d(item):
                textura = self.texturas_elegidas.get(id(item))
                self.malla = self.mod.malla(item, textura)
                z = self.mod.z_arriba(item) != (id(item) in self.giradas)
                self.rig = self.mod.rig(item, self.malla, textura=textura)
                if self.rig is not None:
                    self.escena = vista.Escena.desde_rig(self.rig, z)
                    if item.tipo in ("pz", "pzanim"):
                        self.malla = contenido.malla_de_rig(self.rig)
                    nombres = [a[0] for a in self.rig.animaciones]
                    if nombres:
                        self.combo_anim.config(values=["(quieto)"] + nombres, state="readonly")
                        self.anim_nombre.set(nombres[0])
                        self.anim = 0
                        self.boton_play.config(state="normal")
                else:
                    self.escena = vista.Escena(self.malla, z)
                if id(item) not in self.ocultas:
                    self.ocultas[id(item)] = self.mod.ocultas_iniciales(item, self.malla)
                t = self.escena.tamano
                avisos = " ".join(dict.fromkeys(self.malla.avisos))
                medida = ""
                if item.tipo == "pz":
                    e = item.extra["objeto"].escala
                    medida = f" Tamaño en el juego: {t[0] * e:.2f} x {t[1] * e:.2f} x {t[2] * e:.2f} m."
                anims = f" {len(self.rig.animaciones)} animaciones." if self.rig is not None and self.rig.animaciones else ""
                self.estado.set(f"{item.nombre}: {self.malla.triangulos()} triángulos, "
                                f"{len(self.escena.piezas)} piezas.{anims}{medida} {avisos}")
                self.llenar_piezas()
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
                    self.texto = datos[:4000].decode("utf-8", "replace")
                else:
                    self.texto = f"{item.categoria}: sin vista previa.\nSe extrae tal cual con 'Exportar seleccionados'."
        except Exception as e:
            self.malla = self.escena = None
            self.texto = f"No se puede mostrar:\n{e}"
            self.estado.set(f"{item.nombre}: {e}")
        self.llenar_componentes()
        self.dibujar()

    def llenar_componentes(self):
        self.arbol.delete(*self.arbol.get_children())
        if not self.item:
            return
        try:
            comps = self.mod.componentes(self.item, self.texturas_elegidas.get(id(self.item)))
        except Exception as e:
            comps = [("Error", str(e), None)]
        for rol, texto, ref in comps:
            self.arbol.insert("", "end", text=rol, values=(texto,), tags=(ref or "",))

    def llenar_piezas(self):
        self.piezas.delete(*self.piezas.get_children())
        ocultas = self.ocultas.get(id(self.item), set())
        for nombre, tris in sorted(self.malla.piezas().items()):
            marca = MARCA_NO if nombre in ocultas else MARCA_SI
            self.piezas.insert("", "end", iid=nombre, text=f"{marca} {nombre}", values=(tris,))

    def resaltar(self, _=None):
        sel = self.piezas.selection()
        self.resaltada = sel[0] if sel else None
        self.dibujar()

    def alternar_pieza(self, _=None):
        sel = self.piezas.selection()
        if not sel or not self.item:
            return
        ocultas = self.ocultas.setdefault(id(self.item), set())
        for p in sel:
            ocultas.symmetric_difference_update({p})
            marca = MARCA_NO if p in ocultas else MARCA_SI
            self.piezas.item(p, text=f"{marca} {p}")
        self.dibujar()

    def usar_componente(self, _=None):
        sel = self.arbol.selection()
        if not sel or not self.item:
            return
        rol = self.arbol.item(sel[0], "text")
        ref = (self.arbol.item(sel[0], "tags") or [""])[0]
        if rol not in ("Textura", "Ícono") or not ref:
            return
        if ref in self.mod.f.archivos:
            self.texturas_elegidas[id(self.item)] = ref
        else:
            self.texturas_elegidas[id(self.item)] = Image.open(ref).convert("RGBA")
        self.previsualizar(self.item)

    def elegir_textura(self):
        item = self.item
        if not item or not self.mod.es_3d(item):
            messagebox.showinfo("Textura", "Primero elegí un modelo 3D.")
            return
        v = tk.Toplevel(self.raiz)
        v.title("Elegí la textura")
        v.geometry("640x460")
        v.transient(self.raiz)
        q = tk.StringVar()
        ttk.Entry(v, textvariable=q).pack(fill="x", padx=8, pady=8)
        lb = tk.Listbox(v)
        lb.pack(fill="both", expand=True, padx=8, pady=(0, 8))
        todas = self.mod.texturas()

        def llenar(*_):
            lb.delete(0, "end")
            lb.insert("end", *[self.mod.f.real(t) for t in todas if q.get().lower() in t])

        def usar(_=None):
            if lb.curselection():
                visibles = [t for t in todas if q.get().lower() in t]
                self.texturas_elegidas[id(item)] = visibles[lb.curselection()[0]]
                v.destroy()
                self.previsualizar(item)

        q.trace_add("write", llenar)
        lb.bind("<Double-Button-1>", usar)
        ttk.Button(v, text="Usar esta textura", command=usar).pack(pady=(0, 8))
        llenar()

    def textura_disco(self):
        if not self.item or not self.mod.es_3d(self.item):
            messagebox.showinfo("Textura", "Primero elegí un modelo 3D.")
            return
        ruta = filedialog.askopenfilename(title="Imagen", filetypes=[("Imágenes", "*.png *.jpg *.jpeg *.tga *.bmp")])
        if ruta:
            self.texturas_elegidas[id(self.item)] = Image.open(ruta).convert("RGBA")
            self.previsualizar(self.item)

    # ================================================== animaciones
    def elegir_animacion(self):
        if not self.rig:
            return
        nombres = [a[0] for a in self.rig.animaciones]
        n = self.anim_nombre.get()
        self.anim = nombres.index(n) if n in nombres else None
        self.cuadro = 0
        self.posar()
        self.dibujar()

    def posar(self):
        if self.escena is None or self.rig is None:
            return
        import animaciones
        self.escena.posar(animaciones.pose(self.rig, self.anim, self.cuadro))

    def reproducir(self):
        self.reproduciendo = not self.reproduciendo
        self.boton_play.config(text="⏸ Pausa" if self.reproduciendo else "▶ Reproducir")
        if self.reproduciendo:
            if self.anim is None and self.rig and self.rig.animaciones:
                self.anim = 0
                self.anim_nombre.set(self.rig.animaciones[0][0])
            self._paso(self.item)
        else:
            self.dibujar()

    def _paso(self, item):
        if not self.reproduciendo or item is not self.item or self.anim is None:
            return
        import time
        t0 = time.perf_counter()
        n = len(self.rig.animaciones[self.anim][1])
        self.cuadro = (self.cuadro + 1) % n
        self.posar()
        self.dibujar(rapido=True)
        demora = int((time.perf_counter() - t0) * 1000)
        self.raiz.after(max(1, 1000 // 24 - demora), lambda: self._paso(item))

    # ================================================== dibujo
    def vista_inicial(self, dibujar=True):
        self.giro, self.inclinacion, self.zoom = 35.0, 22.0, 1.0
        if dibujar:
            self.dibujar()

    def girar_ejes(self):
        if not self.item or not self.escena:
            return
        self.giradas.symmetric_difference_update({id(self.item)})
        self.previsualizar(self.item)

    def acercar(self, f):
        self.zoom = max(0.2, min(12, self.zoom * f))
        self.dibujar(rapido=True)
        self._programar()

    def arrastrar(self, e):
        x, y = self.raton
        self.giro += (e.x - x) * 0.6
        self.inclinacion = max(-89, min(89, self.inclinacion + (e.y - y) * 0.6))
        self.raton = (e.x, e.y)
        self.dibujar(rapido=True)

    def _programar(self):
        if self.reproduciendo:
            return
        if self._pendiente:
            self.raiz.after_cancel(self._pendiente)
        self._pendiente = self.raiz.after(250, self.dibujar)

    def dibujar(self, rapido=False):
        c = self.lienzo
        c.delete("all")
        w, h = c.winfo_width(), c.winfo_height()
        if w < 10 or h < 10:
            return
        if self.escena is not None:
            f = 0.5 if rapido else 1.0
            im = self.escena.dibujar(w * f, h * f, self.giro, self.inclinacion, self.zoom, self.resaltada,
                                     self.ocultas.get(id(self.item), ()))
            if rapido:
                im = im.resize((w, h), Image.NEAREST)
            self.foto = ImageTk.PhotoImage(im)
            c.create_image(0, 0, image=self.foto, anchor="nw")
            return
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
        c.create_text(w / 2, h / 2, text="Vista previa", fill="#888")

    # ================================================== exportar
    def copiar_script(self):
        self.raiz.clipboard_clear()
        self.raiz.clipboard_append(SCRIPT_ROBLOX)
        messagebox.showinfo("Script copiado", "Para que las hojas y otras partes transparentes se vean bien:\n\n"
                            "1. En Roblox Studio, seleccioná los modelos importados.\n"
                            "2. Abrí View > Command Bar.\n"
                            "3. Pegá el script (Ctrl+V) y apretá Enter.")

    def escalas(self):
        try:
            mc = float(self.escala_mc.get().replace(",", "."))
            pz = float(self.escala_pz.get().replace(",", "."))
            assert mc > 0 and pz > 0
            return mc, pz
        except (ValueError, AssertionError):
            messagebox.showerror("Escala", "Las escalas tienen que ser números mayores que cero.")
            return None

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
        self._guardar(self.mod.items, todo=True)

    def _no_modelo(self, item):
        return not self.mod.es_3d(item) and item.clave.endswith(zomboid.EXT_MALLA)

    def _guardar(self, items, todo=False):
        esc = self.escalas()
        if not esc:
            return
        destino = filedialog.askdirectory(title="¿Dónde guardo los archivos?")
        if not destino:
            return
        hechos, errores = 0, []
        self.raiz.config(cursor="watch")
        items = [i for i in items if not self._no_modelo(i)]
        for n, item in enumerate(items):
            if n % 10 == 0:
                self.estado.set(f"Extrayendo {n + 1} de {len(items)}...")
                self.raiz.update()
            try:
                errores += self.mod.exportar(item, destino, esc[0], esc[1], self.texturas_elegidas.get(id(item)),
                                             self.ocultas.get(id(item)), id(item) in self.giradas,
                                             "fbx" if self.formato.get() == "FBX" else "glb")
                hechos += 1
            except Exception as ex:
                errores.append(f"NO SE EXPORTÓ {item.nombre}: {ex}")
        if todo:
            copiados = set()
            for i in self.mod.items:
                if i.clave and i.tipo == "archivo":
                    copiados.add(i.clave)
            fuentes_3d = {i.clave for i in self.mod.items if self.mod.es_3d(i) and i.clave}
            for clave in self.mod.f.archivos:
                if clave in copiados or clave in fuentes_3d or clave.endswith(zomboid.EXT_MALLA):
                    continue
                try:
                    ruta = contenido.ruta_segura(destino, "originales/" + self.mod.f.real(clave))
                    os.makedirs(os.path.dirname(ruta), exist_ok=True)
                    with open(ruta, "wb") as f:
                        f.write(self.mod.f.leer(clave))
                except OSError as ex:
                    errores.append(f"{clave}: {ex}")
        self.raiz.config(cursor="")
        errores = list(dict.fromkeys(errores))
        texto = f"Exporté {hechos} de {len(items)} en:\n{destino}\n\nLos modelos están en la carpeta 'modelos'; " \
                "en Roblox Studio usá File > Import 3D con el archivo .glb."
        if errores:
            texto += f"\n\nAvisos ({len(errores)}):\n" + "\n".join(errores[:12])
            if len(errores) > 12:
                texto += f"\n... y {len(errores) - 12} más."
        self.estado.set("Listo.")
        messagebox.showinfo("Listo", texto)


def autoprueba(ruta_salida):
    """La usa la compilación: confirma que el .exe abre, dibuja y exporta."""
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
        z.writestr("media/models_X/Caja.obj", "v 0 0 0\nv 1 0 0\nv 1 1 0\nvt 0 0\nvt 1 0\nvt 1 1\nf 1/1 2/2 3/3\n")
        z.writestr("media/scripts/m.txt", "module M { model Caja { mesh = Caja, texture = Caja, } }")
        z.writestr("assets/p/animations/bicho.animation.json", json.dumps({"animations": {"a.b.c": {
            "animation_length": 1, "bones": {"cuerpo": {"rotation": {"0": [0, 0, 0], "1": [0, 90, 0]}}}}}}))
    raiz = tk.Tk()
    app = App(raiz)
    raiz.geometry("1200x700")
    raiz.update()
    app.abrir(jar)
    raiz.update()
    ok = True
    for tipo in ("geo", "pz"):
        modelo = next(i for i in app.mod.items if i.tipo == tipo)
        app.previsualizar(modelo)
        raiz.update()
        ok = ok and app.escena is not None
        if tipo == "geo":
            ok = ok and app.rig is not None and len(app.rig.animaciones) == 1
            app.reproducir()
            for _ in range(5):
                raiz.update()
                raiz.after(50)
            app.reproducir()
            ok = ok and app.cuadro > 0
        app.mod.exportar(modelo, tmp)
    raiz.destroy()
    app.mod.cerrar()
    salida = [f for _, _, fs in os.walk(tmp) for f in fs if f != "p.jar"]
    ok = ok and len(salida) == 2 and all(f.endswith(".glb") for f in salida)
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
