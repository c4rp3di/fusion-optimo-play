package com.optimo.play

import android.content.Context
import org.dkf.jed2k.AddTransferParams
import org.dkf.jed2k.EMuleLink
import org.dkf.jed2k.Session
import org.dkf.jed2k.Settings
import org.dkf.jed2k.TransferHandle
import org.dkf.jed2k.alert.Alert
import org.dkf.jed2k.alert.ListenAlert
import org.dkf.jed2k.alert.SearchResultAlert
import org.dkf.jed2k.alert.ServerConectionClosed
import org.dkf.jed2k.alert.ServerConnectionAlert
import org.dkf.jed2k.alert.ServerIdAlert
import org.dkf.jed2k.alert.ServerStatusAlert
import org.dkf.jed2k.alert.TransferDiskIOErrorAlert
import org.dkf.jed2k.alert.TransferFinishedAlert
import org.dkf.jed2k.alert.TransferResumeDataAlert
import org.dkf.jed2k.disk.DesktopFileHandler
import org.dkf.jed2k.kad.DhtTracker
import org.dkf.jed2k.kad.NodeEntry
import org.dkf.jed2k.protocol.Container
import org.dkf.jed2k.protocol.Hash
import org.dkf.jed2k.protocol.SearchEntry
import org.dkf.jed2k.protocol.UInt32
import org.dkf.jed2k.protocol.kad.KadId
import org.dkf.jed2k.protocol.kad.KadNodesDat
import org.dkf.jed2k.protocol.server.ServerMet
import org.dkf.jed2k.protocol.server.search.SearchRequest
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Enlaces ed2k://. El análisis lo hace el propio núcleo (EMuleLink). */
object Ed2kEnlace {
    fun esEd2k(uri: String?): Boolean = uri != null && uri.trim().startsWith("ed2k://", ignoreCase = true)

    /**
     * Los enlaces de archivo se analizan aquí (decodificando el nombre **una** vez): EMuleLink lo decodifica dos veces y rechaza nombres
     * con «%» (p. ej. «100% real»). El resto (servidor, lista de servidores, lista de nodos) lo analiza el núcleo.
     */
    fun analizar(uri: String): EMuleLink? {
        val u = uri.trim()
        return try {
            val p = u.split('|')
            if (p.size >= 6 && p[0].equals("ed2k://", ignoreCase = true) && p[1] == "file") {
                val nombre = try { URLDecoder.decode(p[2], "UTF-8") } catch (e: IllegalArgumentException) { p[2] }
                EMuleLink(Hash.fromString(p[4]), p[3].toLong(), nombre, EMuleLink.LinkType.FILE)
            } else {
                EMuleLink.fromString(u)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** ed2k://|file|nombre|tamaño|hash|/ para copiar o compartir un resultado. */
    fun enlaceDe(nombre: String, tam: Long, hash: String): String =
        "ed2k://|file|" + URLEncoder.encode(nombre, "UTF-8").replace("+", "%20") + "|" + tam + "|" + hash + "|/"
}

class Ed2kServidor(val host: String, val puerto: Int, val nombre: String)

class Ed2kResultado(
    val hash: String, val nombre: String, val tam: Long, val fuentes: Int, val fuentesCompletas: Int, val deKad: Boolean
)

/** Una descarga eD2k: el archivo va a la carpeta de la app y, al acabar, se copia a Descargas/OptimoPlay/eD2k. */
class Ed2kDescarga(val hash: Hash, val nombre: String, val tam: Long, val archivo: File) {
    @Volatile var handle: TransferHandle? = null
    @Volatile var terminada = false
    @Volatile var error: String? = null
    @Volatile var copiando = false
    /** Ruta dentro de Descargas/OptimoPlay una vez copiada (null mientras no). */
    @Volatile var rutaDescargas: String? = null
    val clave: String get() = hash.toString()
}

class Ed2kEstado(
    val progreso: Float, val velocidad: Int, val pares: Int, val hecho: Long, val pausada: Boolean, val partes: BooleanArray
)

/**
 * Motor eD2k/Kad de Optimo sobre el núcleo jed2k (módulo `jed2k`, solo depende del JDK).
 *
 * - **Sin cuentas y sin descargas automáticas:** los servidores y los nodos Kad los pones tú (añadirlos, importar un server.met / nodes.dat
 *   de un archivo o de una URL HTTPS, o con un enlace ed2k://|serverlist|…|/). Nada se baja ni se contacta por su cuenta.
 * - **Solo descarga:** no publica ni sube archivos (el núcleo responde cerrando la conexión a las peticiones de otros).
 * - **Vive mientras se use:** se arranca al buscar o descargar y se para cuando no queda ninguna pantalla, reproducción ni descarga usándolo.
 */
class MotorEd2k private constructor(private val ctx: Context) {

    companion object {
        @Volatile private var inst: MotorEd2k? = null

        fun obtener(ctx: Context): MotorEd2k =
            inst ?: synchronized(this) { inst ?: MotorEd2k(ctx.applicationContext).also { inst = it } }

        fun existente(): MotorEd2k? = inst

        /** Nombre válido como archivo (sin separadores ni caracteres que el sistema de archivos no admita). */
        fun nombreSeguro(n: String): String = MegaGuardado.limpiarNombre(n).take(120)
    }

    private val datos = File(ctx.filesDir, "ed2k").also { it.mkdirs() }
    private val dirReanudar = File(datos, "reanudar").also { it.mkdirs() }
    val carpetaDescargas: File = (ctx.getExternalFilesDir("ed2k") ?: File(ctx.filesDir, "ed2k_descargas")).also { it.mkdirs() }

    @Volatile private var sesion: Session? = null
    @Volatile private var dht: DhtTracker? = null
    @Volatile private var hilo: Thread? = null
    private val descargas = LinkedHashMap<String, Ed2kDescarga>()

    /** Cuántas pantallas o reproducciones están usando el motor (si es 0 y no hay descargas en curso, se para). */
    @Volatile var usuarios = 0
        private set

    @Synchronized
    fun usar(delta: Int) {
        usuarios = maxOf(0, usuarios + delta)
    }

    /** Quien quiera enterarse de cambios (pantalla de eD2k, notificación del servicio). */
    val oyentes = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    private fun cambio() {
        for (o in oyentes) try { o() } catch (e: Exception) { /* nada */ }
    }

    @Volatile var estadoServidor = "Sin servidor"
    @Volatile var servidorActual: String? = null
    @Volatile var usuariosServidor = 0
    @Volatile var archivosServidor = 0
    @Volatile var errorPuerto: String? = null

    /** Resultados de la búsqueda en curso (sin repetidos) y aviso a la pantalla cuando llegan más. */
    private val resultados = LinkedHashMap<String, Ed2kResultado>()
    @Volatile var alResultados: (() -> Unit)? = null

    private var indiceServidor = 0
    private var ultimoIntentoServidor = 0L

    val enMarcha: Boolean get() = sesion != null

    // ---------------------------------------------------------------- ciclo de vida

    @Synchronized
    fun arrancar(): String? {
        if (sesion != null) return null
        try {
            val st = Settings()
            val s = Session(st)
            s.start()
            sesion = s
            iniciarKad(st)
            hilo = Thread { bucle() }.also {
                it.isDaemon = true
                it.start()
            }
            cargarDescargas(s)
            conectarServidor()
            return null
        } catch (e: Throwable) {
            RegistroMega.error("No se pudo arrancar el motor eD2k", e)
            try { sesion?.abort() } catch (x: Exception) { /* nada */ }
            sesion = null
            return e.message ?: e.javaClass.simpleName
        }
    }

    /** Para el motor si nadie lo usa y no hay descargas en curso (en un hilo aparte: parar tarda y toca la red). */
    fun pararSiInactivo() {
        Thread {
            synchronized(this) {
                if (sesion != null && usuarios <= 0 && pendientes() == 0) {
                    parar()
                    limpiarCopiados()
                }
            }
        }.also { it.isDaemon = true }.start()
    }

    /** Pausa todas las descargas en curso (se conservan para seguir luego) y para el motor. */
    fun detenerTodo() {
        Thread {
            synchronized(this) {
                for (d in descargasActuales()) {
                    if (!d.terminada) try { d.handle?.pause() } catch (e: Exception) { /* nada */ }
                }
                parar()
            }
            cambio()
        }.also { it.isDaemon = true }.start()
    }

    @Synchronized
    fun parar() {
        val s = sesion ?: return
        try { s.saveResumeData() } catch (e: Exception) { /* nada */ }
        try { Thread.sleep(400) } catch (e: InterruptedException) { /* nada */ }
        sesion = null // el bucle de alertas termina
        procesarAlertasPendientes(s)
        guardarKad()
        try { dht?.abort() } catch (e: Exception) { /* nada */ }
        dht = null
        try { s.abort() } catch (e: Exception) { /* nada */ }
        servidorActual = null
        estadoServidor = "Sin servidor"
        synchronized(descargas) { for (d in descargas.values) d.handle = null }
    }

    // ---------------------------------------------------------------- servidores y Kad (los pones tú)

    private fun ficheroServidores() = File(datos, "servidores.txt")

    fun servidores(): List<Ed2kServidor> {
        val f = ficheroServidores()
        if (!f.isFile) return emptyList()
        val salida = ArrayList<Ed2kServidor>()
        for (l in f.readLines()) {
            val p = l.split('|')
            val puerto = p.getOrNull(1)?.toIntOrNull() ?: continue
            if (p[0].isBlank() || puerto !in 1..65535) continue
            salida.add(Ed2kServidor(p[0].trim(), puerto, p.getOrNull(2) ?: ""))
        }
        return salida
    }

    private fun guardarServidores(lista: List<Ed2kServidor>) {
        ficheroServidores().writeText(lista.joinToString("\n") { it.host + "|" + it.puerto + "|" + it.nombre.replace("|", " ").replace("\n", " ") })
    }

    @Synchronized
    fun anadirServidor(host: String, puerto: Int, nombre: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || puerto !in 1..65535) return false
        val lista = servidores().toMutableList()
        if (lista.any { it.host.equals(h, true) && it.puerto == puerto }) return false
        lista.add(Ed2kServidor(h, puerto, nombre))
        guardarServidores(lista)
        return true
    }

    @Synchronized
    fun quitarServidor(s: Ed2kServidor) {
        guardarServidores(servidores().filterNot { it.host == s.host && it.puerto == s.puerto })
    }

    private fun leLe(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).also { it.order(ByteOrder.LITTLE_ENDIAN) }

    /** Importa un server.met (el formato de eMule). Devuelve cuántos servidores nuevos se añadieron. */
    @Synchronized
    fun importarServerMet(bytes: ByteArray): Int {
        val met = ServerMet()
        met.get(leLe(bytes))
        val lista = servidores().toMutableList()
        var nuevos = 0
        for (e in met.servers) {
            val host = e.host
            if (host.isNullOrBlank() || e.port !in 1..65535) continue
            if (lista.any { it.host.equals(host, true) && it.port == e.port }) continue
            lista.add(Ed2kServidor(host, e.port, e.name ?: ""))
            nuevos++
        }
        guardarServidores(lista)
        return nuevos
    }

    /** Importa un nodes.dat (nodos Kad). Devuelve cuántos contactos trae. */
    @Synchronized
    fun importarNodesDat(bytes: ByteArray): Int {
        val nd = KadNodesDat()
        nd.get(leLe(bytes))
        File(datos, "nodes.dat").writeBytes(bytes)
        dht?.addKadEntries(nd.contacts)
        return nd.contacts.size
    }

    val nodosGuardados: Boolean get() = File(datos, "nodes.dat").isFile

    /** Nodos que conoce ahora el enrutador de Kad (par «nodos vivos/en espera»), o null si Kad no está activo. */
    fun nodosKad(): String? = try {
        dht?.routingTableSize?.let { "${it.left}/${it.right}" }
    } catch (e: Exception) {
        null
    }

    private fun iniciarKad(st: Settings) {
        val idFile = File(datos, "kad_id.txt")
        val id: KadId = try {
            if (idFile.isFile) KadId.fromString(idFile.readText().trim()) else null
        } catch (e: Exception) {
            null
        } ?: KadId(Hash.random(false)).also { idFile.writeText(it.toString()) }
        val t = DhtTracker(st.listenPort, id, null)
        t.start()
        dht = t
        sesion?.setDhtTracker(t)
        // Primero el estado guardado de la vez anterior; si no hay, el nodes.dat que importaste.
        var cargado = false
        val estado = File(datos, "kad_estado.bin")
        if (estado.isFile) {
            try {
                val c = Container.makeInt(NodeEntry::class.java)
                c.get(leLe(estado.readBytes()))
                t.addEntries(ArrayList(c))
                cargado = c.size() > 0
            } catch (e: Exception) {
                estado.delete()
            }
        }
        val nodes = File(datos, "nodes.dat")
        if (!cargado && nodes.isFile) {
            try {
                val nd = KadNodesDat()
                nd.get(leLe(nodes.readBytes()))
                t.addKadEntries(nd.contacts)
            } catch (e: Exception) {
                // nodes.dat dañado: se ignora.
            }
        }
    }

    private fun guardarKad() {
        val t = dht ?: return
        try {
            val c: Container<UInt32, NodeEntry> = t.trackerState
            val b = ByteBuffer.allocate(c.bytesCount())
            b.order(ByteOrder.LITTLE_ENDIAN)
            c.put(b)
            File(datos, "kad_estado.bin").writeBytes(b.array())
        } catch (e: Exception) {
            // Sin estado guardado: la próxima vez se arranca desde nodes.dat.
        }
    }

    private fun conectarServidor() {
        val s = sesion ?: return
        val lista = servidores()
        if (lista.isEmpty()) {
            estadoServidor = "Sin servidores: añade o importa uno"
            return
        }
        val sv = lista[indiceServidor % lista.size]
        indiceServidor++
        ultimoIntentoServidor = System.currentTimeMillis()
        servidorActual = sv.host + ":" + sv.puerto
        estadoServidor = "Conectando con " + (if (sv.nombre.isNotBlank()) sv.nombre else sv.host) + "…"
        try {
            s.connectoTo(sv.host + ":" + sv.puerto, sv.host, sv.puerto)
        } catch (e: Exception) {
            estadoServidor = "No se pudo conectar: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    // ---------------------------------------------------------------- alertas

    private fun bucle() {
        var ultimoGuardado = System.currentTimeMillis()
        while (true) {
            val s = sesion ?: break
            procesarAlertasPendientes(s)
            val ahora = System.currentTimeMillis()
            if (ahora - ultimoGuardado > 60_000) {
                ultimoGuardado = ahora
                try { s.saveResumeData() } catch (e: Exception) { /* nada */ }
                guardarKad()
            }
            // Sin servidor conectado y con servidores en la lista: se prueba el siguiente cada 20 s.
            if (servidorActual == null || (estadoServidor.startsWith("Sin conexión") && ahora - ultimoIntentoServidor > 20_000)) {
                if (ahora - ultimoIntentoServidor > 20_000 && servidores().isNotEmpty()) conectarServidor()
            }
            try { Thread.sleep(250) } catch (e: InterruptedException) { break }
        }
    }

    private fun procesarAlertasPendientes(s: Session) {
        var n = 0
        var a: Alert? = s.popAlert()
        while (a != null && n++ < 200) {
            try { procesar(a) } catch (e: Exception) { RegistroMega.error("eD2k: alerta " + a.javaClass.simpleName, e) }
            a = s.popAlert()
        }
    }

    private fun procesar(a: Alert) {
        when (a) {
            is ListenAlert -> errorPuerto = if (a.details.isNullOrEmpty()) null else "No se puede escuchar en el puerto " + a.port + ": " + a.details
            is ServerConnectionAlert -> estadoServidor = "Conectado, iniciando sesión…"
            is ServerIdAlert -> estadoServidor = "Conectado (" + (if ((a.userId.toLong() and 0xFFFFFFFFL) < 0x1000000L) "ID bajo" else "ID alto") + ")"
            is ServerStatusAlert -> {
                usuariosServidor = a.usersCount
                archivosServidor = a.filesCount
            }
            is ServerConectionClosed -> {
                estadoServidor = "Sin conexión (" + (a.code?.description ?: "cerrada") + ")"
                servidorActual = null
            }
            is SearchResultAlert -> recibirResultados(a)
            is TransferResumeDataAlert -> guardarReanudar(a)
            is TransferFinishedAlert -> {
                val d = synchronized(descargas) { descargas[a.hash.toString()] }
                if (d != null && !d.terminada) {
                    d.terminada = true
                    // Se copia a Descargas en otro hilo (puede tardar con archivos grandes) para no frenar las alertas.
                    d.copiando = true
                    Thread {
                        copiarADescargas(d)
                    }.also { it.isDaemon = true }.start()
                }
            }
            is TransferDiskIOErrorAlert -> {
                val d = synchronized(descargas) { descargas[a.hash.toString()] }
                d?.error = "Error de disco: " + (a.ec?.description ?: "desconocido")
            }
        }
        cambio()
    }

    // ---------------------------------------------------------------- búsqueda

    fun resultadosActuales(): List<Ed2kResultado> = synchronized(resultados) { ArrayList(resultados.values) }

    /** Busca por palabras en el servidor conectado y en Kad (lo que esté disponible). Devuelve null si va bien o el motivo si no. */
    fun buscar(texto: String, tipo: String): String? {
        val s = sesion ?: return "El motor eD2k no está en marcha"
        val q = texto.trim()
        if (q.isEmpty()) return "Escribe algo que buscar"
        synchronized(resultados) { resultados.clear() }
        var algo = false
        try {
            if (estadoServidor.startsWith("Conectado")) {
                s.search(SearchRequest.makeRequest(0, 0, 0, 0, tipo, "", "", 0, 0, q))
                algo = true
            }
        } catch (e: Exception) {
            RegistroMega.error("eD2k: búsqueda en servidor", e)
        }
        try {
            if (dht != null && nodosKad() != null) {
                s.searchDhtKeyword(q, 0, 0, 0, 0)
                algo = true
            }
        } catch (e: Exception) {
            RegistroMega.error("eD2k: búsqueda en Kad", e)
        }
        return if (algo) null else "Sin servidor conectado ni nodos Kad: añade un servidor o importa un nodes.dat"
    }

    private fun recibirResultados(a: SearchResultAlert) {
        val nuevos = ArrayList<SearchEntry>(a.results)
        synchronized(resultados) {
            for (e in nuevos) {
                val h = e.hash?.toString() ?: continue
                val nombre = e.fileName ?: continue
                val previo = resultados[h]
                // El mismo archivo puede llegar del servidor y de Kad: se queda el que tenga más fuentes.
                if (previo == null || e.sources > previo.fuentes) {
                    resultados[h] = Ed2kResultado(h, nombre, e.fileSize, e.sources, e.completeSources, e.source == SearchEntry.SOURCE_KAD)
                }
            }
        }
        alResultados?.invoke()
    }

    // ---------------------------------------------------------------- descargas

    private fun ficheroLista() = File(datos, "descargas.txt")

    private fun guardarLista() {
        val l = synchronized(descargas) {
            descargas.values.joinToString("\n") {
                it.clave + "|" + it.tam + "|" + URLEncoder.encode(it.nombre, "UTF-8") + "|" + URLEncoder.encode(it.archivo.absolutePath, "UTF-8") +
                    "|" + (it.rutaDescargas?.let { r -> URLEncoder.encode(r, "UTF-8") } ?: "")
            }
        }
        ficheroLista().writeText(l)
    }

    private fun cargarDescargas(s: Session) {
        val f = ficheroLista()
        if (!f.isFile) return
        for (l in f.readLines()) {
            val p = l.split('|')
            if (p.size < 4) continue
            try {
                val hash = Hash.fromString(p[0])
                val tam = p[1].toLong()
                val nombre = URLDecoder.decode(p[2], "UTF-8")
                val archivo = File(URLDecoder.decode(p[3], "UTF-8"))
                val d = Ed2kDescarga(hash, nombre, tam, archivo)
                val ruta = p.getOrNull(4)?.let { if (it.isEmpty()) null else URLDecoder.decode(it, "UTF-8") }
                if (ruta != null) {
                    d.terminada = true
                    d.rutaDescargas = ruta
                } else {
                    d.handle = reanudar(s, d)
                }
                synchronized(descargas) { descargas[d.clave] = d }
            } catch (e: Exception) {
                RegistroMega.error("eD2k: no se pudo restaurar una descarga", e)
            }
        }
    }

    /** Vuelve a poner en marcha una descarga con sus datos de reanudación (si los hay). */
    private fun reanudar(s: Session, d: Ed2kDescarga): TransferHandle? {
        val rf = File(dirReanudar, d.clave + ".dat")
        if (rf.isFile && d.archivo.exists()) {
            try {
                val b = leLe(rf.readBytes())
                val atp = AddTransferParams()
                atp.get(b)
                atp.setExternalFileHandler(DesktopFileHandler(File(atp.filepath.asString())))
                return s.addTransfer(atp)
            } catch (e: Exception) {
                RegistroMega.error("eD2k: datos de reanudación dañados", e)
                rf.delete()
            }
        }
        return s.addTransfer(d.hash, d.tam, d.archivo)
    }

    private fun guardarReanudar(a: TransferResumeDataAlert) {
        try {
            val atp = a.trd
            val b = ByteBuffer.allocate(atp.bytesCount())
            b.order(ByteOrder.LITTLE_ENDIAN)
            atp.put(b)
            File(dirReanudar, a.hash.toString() + ".dat").writeBytes(b.array())
        } catch (e: Exception) {
            // Sin datos de reanudación: se rehace la comprobación al volver.
        }
    }

    fun descargasActuales(): List<Ed2kDescarga> = synchronized(descargas) { ArrayList(descargas.values) }

    fun buscarDescarga(hash: String): Ed2kDescarga? = synchronized(descargas) { descargas[hash.uppercase()] ?: descargas[hash] }

    /** Empieza (o devuelve la que ya hay) una descarga. */
    @Synchronized
    fun descargar(nombre: String, tam: Long, hash: Hash): Ed2kDescarga {
        val clave = hash.toString()
        synchronized(descargas) { descargas[clave]?.let { return it } }
        val s = sesion ?: throw IllegalStateException("El motor eD2k no está en marcha")
        val f = File(carpetaDescargas, clave.take(8) + "_" + nombreSeguro(nombre))
        val d = Ed2kDescarga(hash, nombre, tam, f)
        d.handle = s.addTransfer(hash, tam, f)
        synchronized(descargas) { descargas[clave] = d }
        guardarLista()
        cambio()
        return d
    }

    fun estado(d: Ed2kDescarga): Ed2kEstado {
        val h = d.handle
        if (d.terminada || h == null) {
            return Ed2kEstado(if (d.terminada) 1f else 0f, 0, 0, if (d.terminada) d.tam else 0L, false, BooleanArray(0))
        }
        return try {
            val st = h.status
            val n = st.pieces?.size() ?: 0
            val partes = BooleanArray(n) { st.pieces.getBit(it) }
            Ed2kEstado(st.progress, st.downloadPayloadRate, st.numPeers, st.totalDone, st.paused, partes)
        } catch (e: Exception) {
            Ed2kEstado(0f, 0, 0, 0L, false, BooleanArray(0))
        }
    }

    fun pausar(d: Ed2kDescarga, pausa: Boolean) {
        val h = d.handle ?: return
        if (pausa) h.pause() else h.resume()
        cambio()
    }

    /** Quita la descarga (y borra el archivo de la carpeta de la app; lo ya copiado a Descargas no se toca). */
    @Synchronized
    fun quitar(d: Ed2kDescarga) {
        try { sesion?.removeTransfer(d.hash, true) } catch (e: Exception) { /* nada */ }
        synchronized(descargas) { descargas.remove(d.clave) }
        try { d.archivo.delete() } catch (e: Exception) { /* nada */ }
        File(dirReanudar, d.clave + ".dat").delete()
        guardarLista()
        cambio()
    }

    /** Sugiere desde qué parte seguir pidiendo (para reproducir mientras baja, tras un salto de posición). */
    fun sugerirParte(d: Ed2kDescarga, parte: Int) {
        d.handle?.setStartHint(parte)
    }

    fun pendientes(): Int = synchronized(descargas) {
        descargas.values.count { it.copiando || (!it.terminada && it.error == null && !(it.handle?.isPaused ?: false)) }
    }

    /** «2 descargas · 37 %» para la notificación (vacío si no hay nada en curso). */
    fun resumen(): String {
        val copiando = synchronized(descargas) { descargas.values.firstOrNull { it.copiando } }
        if (copiando != null) return "eD2k: copiando a Descargas · " + copiando.nombre
        val activas = synchronized(descargas) { descargas.values.filter { !it.terminada && it.error == null && it.handle != null } }
        if (activas.isEmpty()) return ""
        var tot = 0L
        var hecho = 0L
        var vel = 0
        for (d in activas) {
            val e = estado(d)
            tot += d.tam
            hecho += e.hecho
            vel += e.velocidad
        }
        val pct = if (tot > 0) (hecho * 100 / tot).toInt() else 0
        return "eD2k: " + (if (activas.size == 1) "1 descarga" else activas.size.toString() + " descargas") + " · " + pct + " % · " + Utiles.tam(vel.toLong()) + "/s"
    }

    /** Copia lo que ya terminó a Descargas/OptimoPlay/eD2k (el archivo grande se borra de la carpeta de la app al acabar). */
    fun copiarADescargas(d: Ed2kDescarga, cancelado: () -> Boolean = { false }): String? {
        if (d.rutaDescargas != null) return null
        d.copiando = true
        try {
            if (!d.archivo.isFile) return "No se encuentra el archivo descargado"
            val ruta = "eD2k/" + nombreSeguro(d.nombre)
            val err = Exportar.aDescargas(ctx, d.archivo, ruta, cancelado)
            if (err == null) {
                d.rutaDescargas = ruta
                guardarLista()
            } else {
                d.error = err
            }
            return err
        } finally {
            d.copiando = false
            cambio()
        }
    }

    /** Borra de la carpeta de la app los archivos ya copiados a Descargas (los que no se estén leyendo). */
    fun limpiarCopiados() {
        for (d in descargasActuales()) {
            if (d.rutaDescargas != null && d.archivo.exists() && d.handle == null) {
                try { d.archivo.delete() } catch (e: Exception) { /* nada */ }
            }
        }
    }
}
