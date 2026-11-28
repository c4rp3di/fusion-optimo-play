package com.optimo.play

import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Cuentas de partes del eD2k (9 728 000 bytes cada una; la última, más corta). */
object Ed2kPartes {
    const val PARTE: Long = 9_728_000L

    fun numPartes(tam: Long): Int = if (tam <= 0) 0 else ((tam + PARTE - 1) / PARTE).toInt()

    fun parteDe(pos: Long): Int = (pos / PARTE).toInt()

    /** Último byte (incluido) de la parte [p] en un archivo de [tam] bytes. */
    fun finDe(p: Int, tam: Long): Long = minOf((p + 1) * PARTE - 1, tam - 1)

    /** Los formatos con el índice al final (hace falta esa parte para empezar a reproducir). */
    fun necesitaElFinal(nombre: String): Boolean {
        val n = nombre.lowercase()
        return n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mov") || n.endsWith(".avi") || n.endsWith(".3gp") || n.endsWith(".divx")
    }
}

/**
 * Servidor HTTP mínimo en 127.0.0.1 que le sirve a libVLC una descarga eD2k **mientras se está bajando**.
 *
 * Solo entrega partes ya completas y verificadas (las no descargadas no se sirven nunca: el archivo está relleno de ceros hasta
 * entonces). Si libVLC pide una zona cuya parte falta, se le sugiere al motor que siga pidiendo desde esa parte
 * ([MotorEd2k.sugerirParte]) y se espera a que llegue. La ruta lleva un token aleatorio: otra app del móvil no puede leerlo sin conocerlo.
 */
class ServidorEd2k(private val motor: MotorEd2k, private val alError: (String) -> Unit) {

    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val token = UUID.randomUUID().toString().replace("-", "").take(12)
    private val descargas = ConcurrentHashMap<String, Ed2kDescarga>()
    @Volatile private var activo = false

    @Synchronized
    fun iniciar(): Int {
        val actual = ss
        if (actual != null) return actual.localPort
        val s = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        ss = s
        activo = true
        val t = Thread {
            try {
                while (activo) {
                    val c = s.accept()
                    pool.execute { atender(c) }
                }
            } catch (e: Exception) {
                // Servidor cerrado.
            }
        }
        t.isDaemon = true
        t.start()
        return s.localPort
    }

    fun url(d: Ed2kDescarga): String {
        descargas[d.clave] = d
        return "http://127.0.0.1:${iniciar()}/$token/${d.clave}/${Uri.encode(d.nombre)}"
    }

    @Synchronized
    fun detener() {
        activo = false
        try { ss?.close() } catch (e: Exception) { /* nada */ }
        ss = null
        pool.shutdownNow()
    }

    private fun responder(c: Socket, codigo: Int, texto: String) {
        try {
            c.getOutputStream().write("HTTP/1.1 $codigo $texto\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            c.getOutputStream().flush()
        } catch (e: Exception) {
            // Cliente cerrado.
        }
    }

    /** Partes completas ahora (se vuelve a pedir al motor como mucho cada 250 ms). */
    private class Cache(var cuando: Long = 0L, var partes: BooleanArray = BooleanArray(0))

    private fun parteLista(d: Ed2kDescarga, p: Int, cache: Cache): Boolean {
        if (d.terminada) return true
        val ahora = System.currentTimeMillis()
        if (ahora - cache.cuando > 250) {
            cache.partes = motor.estado(d).partes
            cache.cuando = ahora
        }
        return p < cache.partes.size && cache.partes[p]
    }

    private fun atender(c: Socket) {
        try {
            c.soTimeout = 15000
            val ent = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val linea = ent.readLine() ?: return
            val partes = linea.split(" ")
            if (partes.size < 2) return
            val metodo = partes[0]
            val ruta = partes[1]
            var rango: String? = null
            while (true) {
                val l = ent.readLine() ?: break
                if (l.isEmpty()) break
                if (l.startsWith("range:", true)) rango = l.substring(6).trim()
            }
            val seg = ruta.substringBefore('?').split("/").filter { it.isNotEmpty() }
            if (seg.size < 2 || seg[0] != token) {
                responder(c, 403, "Forbidden")
                return
            }
            val d = descargas[seg[1]]
            if (d == null) {
                responder(c, 404, "Not Found")
                return
            }
            val total = d.tam
            if (total <= 0L) {
                responder(c, 416, "Range Not Satisfiable")
                return
            }
            var ini = 0L
            var fin = total - 1
            var parcial = false
            if (rango != null) {
                val m = Regex("bytes=(\\d*)-(\\d*)").find(rango)
                if (m != null) {
                    val g1 = m.groupValues[1]
                    val g2 = m.groupValues[2]
                    if (g1.isNotEmpty()) {
                        ini = g1.toLong()
                        if (g2.isNotEmpty()) fin = minOf(g2.toLong(), total - 1)
                    } else if (g2.isNotEmpty()) {
                        ini = maxOf(0L, total - g2.toLong())
                    }
                    parcial = true
                }
            }
            if (ini >= total || ini > fin) {
                responder(c, 416, "Range Not Satisfiable")
                return
            }
            c.soTimeout = 0
            val sal = BufferedOutputStream(c.getOutputStream(), 65536)
            val cab = StringBuilder()
            cab.append(if (parcial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            cab.append("Content-Type: ").append(Utiles.tipoMime(d.nombre)).append("\r\n")
            cab.append("Accept-Ranges: bytes\r\n")
            cab.append("Content-Length: ").append(fin - ini + 1).append("\r\n")
            if (parcial) cab.append("Content-Range: bytes $ini-$fin/$total\r\n")
            cab.append("Connection: close\r\n\r\n")
            sal.write(cab.toString().toByteArray(Charsets.ISO_8859_1))
            sal.flush()
            if (metodo == "HEAD") return
            enviar(d, sal, ini, fin)
        } catch (e: Exception) {
            // Lo normal: libVLC cierra la conexión al saltar de posición.
        } finally {
            try { c.close() } catch (e: Exception) { /* nada */ }
        }
    }

    /** Escribe [ini, fin] esperando, parte a parte, a que cada una esté completa. */
    private fun enviar(d: Ed2kDescarga, sal: BufferedOutputStream, ini: Long, fin: Long) {
        val cache = Cache()
        val buf = ByteArray(65536)
        var pos = ini
        var raf: RandomAccessFile? = null
        try {
            while (pos <= fin && activo) {
                val p = Ed2kPartes.parteDe(pos)
                // Espera a que la parte esté completa, pidiéndola con prioridad; sin avance en 10 minutos se rinde.
                var espera = 0
                while (!parteLista(d, p, cache)) {
                    if (!activo || d.error != null) return
                    motor.sugerirParte(d, p)
                    if (++espera > 2400) { // 2400 × 250 ms = 10 min
                        alError("Sin fuentes para la parte " + (p + 1) + " de " + Ed2kPartes.numPartes(d.tam))
                        return
                    }
                    Thread.sleep(250)
                }
                val finParte = minOf(fin, Ed2kPartes.finDe(p, d.tam))
                if (raf == null) raf = RandomAccessFile(d.archivo, "r")
                raf.seek(pos)
                var restante = finParte - pos + 1
                while (restante > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), restante).toInt())
                    if (n < 0) return
                    sal.write(buf, 0, n)
                    restante -= n
                    pos += n
                }
            }
            sal.flush()
        } finally {
            try { raf?.close() } catch (e: Exception) { /* nada */ }
        }
    }
}
