"""Project Zomboid: lee scripts, ropa y vehículos para saber qué malla va con qué textura.

Un "objeto" junta todo lo que forma una cosa del juego: la malla, sus texturas,
el script que los une, los ítems que lo usan y su ícono. La malla o la textura
pueden estar en el mod o en el juego base (muchos mods solo cambian la textura).
"""
import os
import re
import xml.etree.ElementTree as ET

import formatos
from nucleo import nombre_seguro

EXT_MALLA = (".x", ".fbx", ".glb", ".gltf", ".obj")
EXT_IMAGEN = (".png", ".jpg", ".jpeg", ".tga", ".dds", ".bmp")
METROS_POR_STUD = 0.28


def normalizar(ruta):
    r = ruta.strip().replace("\\", "/")
    r = re.sub(r"/+", "/", r).strip("/").lower()
    for prefijo in ("media/", "models_x/", "models/", "textures/"):
        if r.startswith(prefijo):
            r = r[len(prefijo):]
    raiz, ext = os.path.splitext(r)
    return raiz if ext in EXT_MALLA + EXT_IMAGEN else r


def _prioridad(clave):
    """Entre copias del mismo archivo (Build 41/42) se prefiere la de 42."""
    if re.search(r"/42(\.[\d.]+)?/", clave):
        return 0
    if "/common/" in clave:
        return 1
    return 2


def _relativa(clave, carpetas):
    for c in carpetas:
        i = clave.rfind("media/" + c + "/")
        if i >= 0:
            return clave[i + len(c) + 7:]
    return None


# =============================================================== juego base
def buscar_juego_base():
    """Busca la carpeta media de Project Zomboid instalada por Steam."""
    candidatos = []
    try:
        import winreg  # solo en Windows
        for raiz, sub in ((winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam"),
                          (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\Valve\Steam")):
            try:
                with winreg.OpenKey(raiz, sub) as k:
                    for nombre in ("SteamPath", "InstallPath"):
                        try:
                            candidatos.append(winreg.QueryValueEx(k, nombre)[0])
                        except OSError:
                            pass
            except OSError:
                pass
    except ImportError:
        pass
    candidatos += [r"C:\Program Files (x86)\Steam", r"C:\Program Files\Steam", os.path.expanduser("~/.steam/steam")]
    bibliotecas = []
    for s in candidatos:
        bibliotecas.append(s)
        vdf = os.path.join(s, "steamapps", "libraryfolders.vdf")
        try:
            with open(vdf, encoding="utf-8", errors="ignore") as f:
                bibliotecas += [p.replace("\\\\", "\\") for p in re.findall(r'"path"\s+"([^"]+)"', f.read())]
        except OSError:
            pass
    vistos = []
    for b in bibliotecas:
        if b in vistos:
            continue
        vistos.append(b)
        media = os.path.join(b, "steamapps", "common", "ProjectZomboid", "media")
        if os.path.isdir(os.path.join(media, "models_X")) or os.path.isdir(os.path.join(media, "models_x")):
            return media, [os.path.join(x, "steamapps", "workshop", "content", "108600") for x in vistos]
    return None, [os.path.join(x, "steamapps", "workshop", "content", "108600") for x in vistos]


def mods_instalados():
    """[(nombre, carpeta)] de los mods del Workshop y de la carpeta Zomboid del usuario."""
    _, talleres = buscar_juego_base()
    raices = [t for t in talleres if os.path.isdir(t)]
    casa = os.path.expanduser("~/Zomboid")
    raices += [os.path.join(casa, "mods"), os.path.join(casa, "Workshop")]
    r, vistos = [], set()
    for raiz in raices:
        if not os.path.isdir(raiz):
            continue
        for base, dirs, archivos in os.walk(raiz):
            if base.count(os.sep) - raiz.count(os.sep) > 5:
                dirs[:] = []
                continue
            if "mod.info" in archivos and "media" not in base.split(os.sep):
                carpeta = base
                if re.fullmatch(r"(42(\.[\d.]+)?|common|41)", os.path.basename(base)):
                    carpeta = os.path.dirname(base)
                if carpeta in vistos:
                    continue
                vistos.add(carpeta)
                nombre = os.path.basename(carpeta)
                try:
                    with open(os.path.join(base, "mod.info"), encoding="utf-8", errors="ignore") as f:
                        m = re.search(r"^name\s*=\s*(.+)$", f.read(), re.M)
                        nombre = m.group(1).strip() if m else nombre
                except OSError:
                    pass
                dirs[:] = []
                r.append((nombre, carpeta))
    return sorted(r, key=lambda x: x[0].lower())


class JuegoBase:
    """Índice perezoso de mallas y texturas del juego instalado."""

    def __init__(self, media):
        self.media = media
        self._mallas = self._texturas = None

    def _indexar(self, carpetas, exts):
        r = {}
        for c in carpetas:
            raiz = os.path.join(self.media, c)
            for base, _, archivos in os.walk(raiz):
                for a in archivos:
                    if a.lower().endswith(exts):
                        completo = os.path.join(base, a)
                        rel = os.path.relpath(completo, raiz).replace(os.sep, "/").lower()
                        r.setdefault(os.path.splitext(rel)[0], completo)
        return r

    def malla(self, rel):
        if self._mallas is None:
            self._mallas = self._indexar(["models_X", "models_x", "models"], EXT_MALLA)
        return self._mallas.get(rel)

    def textura(self, rel):
        if self._texturas is None:
            self._texturas = self._indexar(["textures"], EXT_IMAGEN)
            self._por_nombre = {}
            for k, v in self._texturas.items():
                self._por_nombre.setdefault(k.rsplit("/", 1)[-1], v)
        return self._texturas.get(rel) or self._por_nombre.get(rel.rsplit("/", 1)[-1])


# =============================================================== scripts
class Bloque:
    def __init__(self, tipo, nombre):
        self.tipo, self.nombre, self.props, self.hijos = tipo, nombre, {}, []

    def get(self, k, defecto=""):
        return self.props.get(k.lower(), defecto)

    def recorrer(self):
        yield self
        for h in self.hijos:
            yield from h.recorrer()


def parsear_script(texto):
    texto = re.sub(r"/\*.*?\*/", "", texto, flags=re.S)
    texto = re.sub(r"(^|[\s,{])//[^\n]*", r"\1", texto)
    raiz = Bloque("raiz", "")
    pila, pendiente = [raiz], None
    for tok in re.findall(r"\{|\}|[^{},\n]+", texto):
        tok = tok.strip()
        if not tok:
            continue
        if tok == "{":
            partes = (pendiente or "").split(None, 1)
            b = Bloque(partes[0].lower() if partes else "", partes[1].strip() if len(partes) > 1 else "")
            pila[-1].hijos.append(b)
            pila.append(b)
            pendiente = None
        elif tok == "}":
            if len(pila) > 1:
                pila.pop()
            pendiente = None
        elif "=" in tok:
            k, v = tok.split("=", 1)
            pila[-1].props.setdefault(k.strip().lower(), v.strip())
            pendiente = None
        else:
            pendiente = tok
    return raiz


# =============================================================== objetos
class Ref:
    """Un archivo que puede estar en el mod (clave) o en el juego base (ruta)."""
    fuente = None

    def __init__(self, clave=None, ruta=None):
        self.clave, self.ruta = clave, ruta

    def nombre(self):
        if self.clave:
            r = Ref.fuente.real(self.clave) if Ref.fuente else self.clave
            i = r.lower().rfind("media/")
            return r[i:] if i >= 0 else r
        return "[juego base] " + self.ruta.replace("\\", "/").split("/media/", 1)[-1]

    def __bool__(self):
        return bool(self.clave or self.ruta)


class Objeto:
    def __init__(self, nombre, etiqueta):
        self.nombre, self.etiqueta = nombre, etiqueta
        self.malla = None  # Ref
        self.submalla = ""
        self.texturas = []  # [(etiqueta, Ref)]
        self.escala = 1.0
        self.componentes = []  # [(rol, texto, Ref o None)]
        self.z_arriba = False
        self.nota = ""
        self.por_pieza = {}  # submalla en minúsculas -> Ref de su textura (vehículos)


def variantes(piezas):
    """Piezas que son variantes de animación (rotor a 0/45/90°, desenfoque): se dejan solo la primera."""
    grupos = {}
    for p in piezas:
        m = re.match(r"(.*?)(\d+)$", p)
        if m:
            grupos.setdefault(m.group(1).lower(), []).append((int(m.group(2)), p))
    fuera = {p for p in piezas if "blur" in p.lower()}
    for lista in grupos.values():
        if len(lista) >= 3:
            fuera |= {p for _, p in sorted(lista)[1:]}
    return fuera


class Zomboid:
    def __init__(self, fuente, base=None):
        self.f = fuente
        self.base = base
        Ref.fuente = fuente
        self.mallas, self.texturas, self.por_nombre = {}, {}, {}
        for clave in fuente.archivos:
            rel = _relativa(clave, ("models_x", "models"))
            ext = os.path.splitext(clave)[1]
            if rel is not None and ext in EXT_MALLA:
                k = normalizar(rel)
                if k not in self.mallas or _prioridad(clave) < _prioridad(self.mallas[k]):
                    self.mallas[k] = clave
            if ext in EXT_IMAGEN:
                rel = _relativa(clave, ("textures",))
                if rel is not None:
                    k = normalizar(rel)
                    if k not in self.texturas or _prioridad(clave) < _prioridad(self.texturas[k]):
                        self.texturas[k] = clave
                stem = os.path.splitext(clave.rsplit("/", 1)[-1])[0]
                self.por_nombre.setdefault(stem, clave)

    # ---- búsquedas
    def buscar_malla(self, ruta):
        k = normalizar(ruta)
        if k in self.mallas:
            return Ref(clave=self.mallas[k])
        if self.base:
            p = self.base.malla(k)
            if p:
                return Ref(ruta=p)
        return None

    def buscar_textura(self, ruta, junto_a=None):
        if not ruta:
            return None
        k = normalizar(ruta)
        if junto_a:
            carpeta = junto_a.rsplit("/", 1)[0] + "/" if "/" in junto_a else ""
            for ext in ("", ".png", ".jpg", ".tga"):
                c = (carpeta + k.rsplit("/", 1)[-1] + ext).lower()
                if c in self.f.archivos:
                    return Ref(clave=c)
        if k in self.texturas:
            return Ref(clave=self.texturas[k])
        stem = k.rsplit("/", 1)[-1]
        if stem in self.por_nombre:
            return Ref(clave=self.por_nombre[stem])
        if self.base:
            p = self.base.textura(k)
            if p:
                return Ref(ruta=p)
        return None

    def leer(self, ref):
        if ref.clave:
            return self.f.leer(ref.clave)
        with open(ref.ruta, "rb") as fh:
            return fh.read()

    # ---- armar la lista de objetos
    def objetos(self):
        scripts = []
        for clave in sorted(self.f.archivos):
            if "/scripts/" in "/" + clave and clave.endswith(".txt") or clave.endswith("spritemodels.txt"):
                try:
                    scripts.append((clave, parsear_script(self.f.leer(clave).decode("utf-8", "ignore"))))
                except Exception:
                    pass
        modelos, usos, iconos, piel = {}, {}, {}, {}
        vehiculos = []
        tiles = {}
        for clave, arbol in scripts:
            for b in arbol.recorrer():
                if b.tipo == "model" and b.nombre and b.get("mesh"):
                    modelos[b.nombre.lower()] = (b, clave)
                elif b.tipo == "item" and b.nombre:
                    nombre = b.get("displayname") or b.nombre
                    icono = b.get("icon") or b.get("iconsfortexture").split(";")[0].strip()
                    for k, v in b.props.items():
                        if ("model" in k or "weaponsprite" in k) and v:
                            for m in re.split(r"[;,]", v):
                                m = m.strip().split(".")[-1].lower()
                                if m:
                                    usos.setdefault(m, []).append(f"ítem {b.nombre} ({nombre})")
                                    if icono:
                                        iconos.setdefault(m, icono)
                    if b.get("clothingitem"):
                        ropa = "ropa:" + b.get("clothingitem").lower()
                        usos.setdefault(ropa, []).append(f"ítem {b.nombre} ({nombre})")
                        if icono:
                            iconos.setdefault(ropa, icono)
                elif b.tipo == "vehicle":
                    vehiculos.append((b, clave))
                    textura = ""
                    for h in b.recorrer():
                        if h.tipo == "skin" and h.get("texture"):
                            textura = textura or h.get("texture")
                    for h in b.recorrer():
                        if h.get("file"):
                            m = h.get("file").split(".")[-1].lower()
                            usos.setdefault(m, []).append(f"vehículo {b.nombre}")
                            if textura:
                                piel.setdefault(m, (textura, b.nombre))
                elif b.tipo == "tile" and b.get("modelscript"):
                    m = b.get("modelscript").split(".")[-1].lower()
                    tiles.setdefault(m, []).append(b.get("xy"))

        r, usadas = [], set()
        for nombre_l, (b, clave_script) in sorted(modelos.items()):
            o = Objeto(b.nombre, "modelo")
            malla, _, sub = b.get("mesh").partition("|")
            o.submalla = sub.strip()
            o.malla = self.buscar_malla(malla)
            try:
                o.escala = float(b.get("scale", "1") or 1)
            except ValueError:
                pass
            o.componentes.append(("Script", f"{self.f.real(clave_script)} (model {b.nombre})", Ref(clave=clave_script)))
            o.componentes.append(("Malla", (o.malla.nombre() if o.malla else f"NO ENCONTRADA: {malla}")
                                  + (f" | submalla {o.submalla}" if o.submalla else ""), o.malla))
            tex = b.get("texture")
            if not tex and nombre_l in piel:
                tex, veh = piel[nombre_l]
                o.componentes.append(("Nota", f"La textura viene de la piel del vehículo {veh}", None))
            if tex:
                ref = self.buscar_textura(tex)
                o.texturas.append((tex, ref))
                o.componentes.append(("Textura", ref.nombre() if ref else f"NO ENCONTRADA: {tex}", ref))
            for u in sorted(set(usos.get(nombre_l, [])))[:12]:
                o.componentes.append(("Usado por", u, None))
            if tiles.get(nombre_l):
                o.componentes.append(("Tiles", f"{len(tiles[nombre_l])} tiles del mapa usan este modelo", None))
            self._icono(o, iconos.get(nombre_l))
            if o.malla and o.malla.clave:
                usadas.add(o.malla.clave)
            r.append(o)

        for b, clave_script in vehiculos:
            o = self._vehiculo(b, clave_script, modelos, piel)
            if o:
                r.append(o)

        for clave in sorted(self.f.archivos):
            if "clothing/clothingitems/" in clave and clave.endswith(".xml"):
                o = self._ropa(clave, usos, iconos)
                if o:
                    if o.malla and o.malla.clave:
                        usadas.add(o.malla.clave)
                    r.append(o)

        for clave in sorted(self.f.archivos):
            if clave.endswith("package.properties") or (clave.endswith(".properties") and "voxel-studio" in clave):
                r += self._viewpoint(clave, usadas)

        for clave in sorted(self.f.archivos):
            if os.path.splitext(clave)[1] in EXT_MALLA and clave not in usadas \
                    and not re.search(r"(^|/)media/anims(_x)?/", clave):
                rel = _relativa(clave, ("models_x", "models"))
                if rel is not None and self.mallas.get(normalizar(rel)) not in (clave, None):
                    continue  # copia de otra versión (41/42)
                o = Objeto(os.path.splitext(self.f.real(clave).rsplit("/", 1)[-1])[0], "malla")
                o.malla = Ref(clave=clave)
                o.z_arriba = "voxel-studio" in clave
                o.componentes.append(("Malla", o.malla.nombre(), o.malla))
                o.nota = "Ningún script la usa: la textura sale de lo que pide el archivo o de un nombre parecido."
                r.append(o)
        return r

    def _vehiculo(self, b, clave_script, modelos, piel):
        """El vehículo completo: todas las submallas de su archivo, cada una con su textura."""
        principal = next((h.get("file") for h in b.hijos if h.tipo == "model" and h.get("file")), "")
        m = modelos.get(principal.split(".")[-1].lower())
        if not m:
            return None
        archivo = m[0].get("mesh").partition("|")[0]
        o = Objeto(b.nombre, "vehículo")
        o.malla = self.buscar_malla(archivo)
        try:
            o.escala = float(m[0].get("scale", "1") or 1)
        except ValueError:
            pass
        o.componentes.append(("Script", f"{self.f.real(clave_script)} (vehicle {b.nombre})", Ref(clave=clave_script)))
        o.componentes.append(("Malla", o.malla.nombre() if o.malla else f"NO ENCONTRADA: {archivo}", o.malla))
        piel_ref = None
        for h in b.recorrer():
            if h.tipo == "skin" and h.get("texture"):
                ref = self.buscar_textura(h.get("texture"))
                piel_ref = piel_ref or ref
                o.texturas.append((h.get("texture"), ref))
                o.componentes.append(("Textura", (ref.nombre() if ref else "NO ENCONTRADA: " + h.get("texture"))
                                      + " (piel)", ref))
        for nombre_l, (mb, _) in sorted(modelos.items()):
            arch, _, sub = mb.get("mesh").partition("|")
            if normalizar(arch) != normalizar(archivo) or not sub:
                continue
            tex = mb.get("texture")
            ref = self.buscar_textura(tex) if tex else None
            o.por_pieza[sub.strip().lower()] = ref or piel_ref
            if ref and all(t.nombre() != ref.nombre() for _, t in o.texturas if t):
                o.componentes.append(("Textura", f"{ref.nombre()} (para {sub.strip()})", ref))
        o.componentes.append(("Nota", "Las piezas incluyen variantes de animación (rotores girados, etc.): "
                                      "desmarcá las que no quieras.", None))
        return o

    def _icono(self, o, icono):
        if not icono:
            return
        ref = self.buscar_textura("Item_" + icono)
        o.componentes.append(("Ícono", ref.nombre() if ref else f"Item_{icono} (en un .pack o en el juego base)", ref))

    def _ropa(self, clave, usos, iconos):
        try:
            raiz = ET.fromstring(self.f.leer(clave).decode("utf-8", "ignore").strip().lstrip("\ufeff"))
        except ET.ParseError:
            return None
        nombre = os.path.splitext(self.f.real(clave).rsplit("/", 1)[-1])[0]
        o = Objeto(nombre, "ropa")
        o.componentes.append(("Definición", self.f.real(clave), Ref(clave=clave)))
        malla = (raiz.findtext("m_MaleModel") or raiz.findtext("m_FemaleModel") or "").strip()
        mujer = (raiz.findtext("m_FemaleModel") or "").strip()
        if malla:
            o.malla = self.buscar_malla(malla)
            o.componentes.append(("Malla", o.malla.nombre() if o.malla else f"NO ENCONTRADA: {malla}", o.malla))
            if mujer and normalizar(mujer) != normalizar(malla):
                ref = self.buscar_malla(mujer)
                o.componentes.append(("Malla (mujer)", ref.nombre() if ref else mujer, ref))
        elif (raiz.findtext("m_Static") or "").strip().lower() == "true":
            o.nota = "Prenda estática: la forma la define un modelo del script."
        texturas = [t.text.strip() for t in raiz.iter() if t.tag in ("textureChoices", "m_BaseTextures") and t.text]
        for t in texturas:
            ref = self.buscar_textura(t)
            o.texturas.append((t, ref))
            o.componentes.append(("Textura", ref.nombre() if ref else f"NO ENCONTRADA: {t}", ref))
        if raiz.findtext("m_AllowRandomTint", "").strip().lower() == "true":
            o.componentes.append(("Nota", "El juego la tiñe de colores al azar", None))
        for u in sorted(set(usos.get("ropa:" + nombre.lower(), [])))[:12]:
            o.componentes.append(("Usado por", u, None))
        self._icono(o, iconos.get("ropa:" + nombre.lower()))
        return o

    def _viewpoint(self, clave, usadas):
        """Paquetes de Viewpoint/Voxel Studio: model.NOMBRE=archivo.obj"""
        carpeta = clave.rsplit("/", 1)[0] + "/"
        r = []
        for linea in self.f.leer(clave).decode("utf-8", "ignore").splitlines():
            m = re.match(r"\s*model\.([^=]+)=(.+\.obj)\s*$", linea, re.I)
            if not m:
                continue
            ruta = (carpeta + m.group(2).strip().replace("\\", "/")).lower()
            if ruta not in self.f.archivos:
                continue
            o = Objeto(m.group(1).strip(), "viewpoint")
            o.malla = Ref(clave=ruta)
            o.z_arriba = True
            o.componentes.append(("Paquete", self.f.real(clave), Ref(clave=clave)))
            o.componentes.append(("Malla", o.malla.nombre(), o.malla))
            usadas.add(ruta)
            r.append(o)
        return r

    # ---- cargar
    def cargar(self, o, textura=None):
        """Malla con texturas resueltas. textura: Ref para forzar una."""
        if not o.malla:
            raise ValueError("No encontré la malla de este objeto" +
                             ("" if self.base else " (puede estar en el juego base: elegí su carpeta)") + ".")
        datos = self.leer(o.malla)
        nombre = o.malla.clave or o.malla.ruta
        if nombre.lower().endswith(".obj"):
            carpeta = nombre.replace("\\", "/").rsplit("/", 1)[0] + "/"

            def mtl(n):
                ref = Ref(clave=(carpeta + n).lower()) if o.malla.clave else Ref(ruta=os.path.join(os.path.dirname(nombre), n))
                try:
                    return self.leer(ref).decode("utf-8", "ignore")
                except (KeyError, OSError):
                    return None

            malla = formatos.leer_obj(datos.decode("utf-8", "ignore"), mtl)
        elif nombre.lower().endswith(".gltf"):
            carpeta = nombre.replace("\\", "/").rsplit("/", 1)[0] + "/"
            malla = formatos.leer_gltf(datos, lambda u: self.leer(Ref(clave=(carpeta + u).lower())))
        else:
            malla = formatos.leer_malla(datos, nombre)

        if o.submalla:
            buscada = o.submalla.lower()
            piezas = [p for p in malla.piezas() if p.lower() == buscada or p.lower().endswith(buscada)]
            if piezas:
                malla = malla.sin(set(malla.piezas()) - set(piezas))
            else:
                malla.avisos.append(f"No encontré la submalla {o.submalla}; muestro todo el archivo.")

        if o.por_pieza and not textura:
            cache, mapa = {}, {}
            for pieza in malla.piezas():
                ref = o.por_pieza.get(pieza.lower()) or next((t for _, t in o.texturas if t), None)
                if ref is not None:
                    if ref.nombre() not in cache:
                        cache[ref.nombre()] = formatos.imagen_de_bytes(self.leer(ref))
                    mapa[pieza] = (nombre_seguro(ref.nombre().rsplit("/", 1)[-1]), cache[ref.nombre()])
            return malla.por_pieza(mapa)
        ref = textura or next((t for _, t in o.texturas if t), None)
        if ref:
            im = formatos.imagen_de_bytes(self.leer(ref))
            if im is not None:
                return malla.una_textura(im, nombre_seguro(ref.nombre().rsplit("/", 1)[-1]))
        if o.texturas and not ref:
            malla.avisos.append("La textura que pide el script no está en el mod ni en el juego base.")
        for clave, im in list(malla.texturas.items()):
            if im is None:
                pedido = malla.pedidos.get(clave, "")
                r = self.buscar_textura(pedido.replace("\\", "/").rsplit("/", 1)[-1], junto_a=o.malla.clave) if pedido else None
                if r is None and not o.texturas:
                    r = self.buscar_textura(os.path.splitext(nombre.replace("\\", "/").rsplit("/", 1)[-1])[0])
                if r is not None:
                    malla.texturas[clave] = formatos.imagen_de_bytes(self.leer(r))
                    if all(t.nombre() != r.nombre() for _, t in o.texturas if t):
                        o.texturas.append((pedido or "por nombre", r))
                        o.componentes.append(("Textura", r.nombre(), r))
        if any(v is None for v in malla.texturas.values()):
            malla.avisos.append("Falta alguna textura: usá 'Elegir textura'.")
        return malla

    def metros(self, o):
        return o.escala
