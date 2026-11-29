package com.optimo.play

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.dkf.jed2k.EMuleLink

/**
 * eD2k: buscar en servidores y en Kad, descargar (también reproduciendo mientras baja) y gestionar los servidores y nodos que tú pones.
 * También recibe los enlaces ed2k:// (servidor, lista de servidores, lista de nodos y archivo).
 * Sin cuentas ni descargas automáticas: nada se contacta salvo lo que añadas o importes.
 */
class Ed2kActivity : Activity() {

    private lateinit var motor: MotorEd2k
    private var usando = false
    private lateinit var estadoTv: TextView
    private lateinit var panelBuscar: LinearLayout
    private lateinit var panelDescargas: LinearLayout
    private lateinit var buscador: EditText
    private lateinit var infoBusqueda: TextView
    private lateinit var listaResultados: ListView
    private lateinit var listaDescargas: ListView
    private lateinit var bBuscar: Button
    private lateinit var bDescargas: Button
    private var resultados: List<Ed2kResultado> = emptyList()
    private var descargas: List<Ed2kDescarga> = emptyList()
    private val manejador = Handler(Looper.getMainLooper())
    private var refrescando = false
    private val oyente: () -> Unit = { runOnUiThread { if (!isFinishing) refrescarDescargas() } }

    private val PETICION_SERVER_MET = 41
    private val PETICION_NODES_DAT = 42

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val raiz = LinearLayout(this)
        raiz.orientation = LinearLayout.VERTICAL
        raiz.setPadding(dp(16), dp(28), dp(16), dp(8))

        val t = TextView(this)
        t.text = "eD2k"
        t.textSize = 24f
        raiz.addView(t)

        estadoTv = TextView(this)
        estadoTv.textSize = 12f
        estadoTv.alpha = 0.7f
        estadoTv.setPadding(0, 0, 0, dp(4))
        raiz.addView(estadoTv)

        val fila = LinearLayout(this)
        fila.orientation = LinearLayout.HORIZONTAL
        bBuscar = Button(this)
        bBuscar.text = "Buscar"
        bBuscar.setOnClickListener { cambiarModo(0) }
        fila.addView(bBuscar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bDescargas = Button(this)
        bDescargas.text = "Descargas"
        bDescargas.setOnClickListener { cambiarModo(1) }
        fila.addView(bDescargas, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val bAjustes = Button(this)
        bAjustes.text = "Servidores y Kad"
        bAjustes.setOnClickListener { menuServidores() }
        fila.addView(bAjustes, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        raiz.addView(fila)

        // ---- panel de búsqueda
        panelBuscar = LinearLayout(this)
        panelBuscar.orientation = LinearLayout.VERTICAL
        buscador = EditText(this)
        buscador.hint = "Buscar en eD2k (palabras del nombre)"
        buscador.setSingleLine(true)
        buscador.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        buscador.imeOptions = EditorInfo.IME_ACTION_SEARCH
        buscador.setOnEditorActionListener { v, _, _ ->
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(v.windowToken, 0)
            buscarAhora()
            true
        }
        panelBuscar.addView(buscador, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        infoBusqueda = TextView(this)
        infoBusqueda.alpha = 0.7f
        infoBusqueda.setPadding(0, dp(4), 0, dp(4))
        infoBusqueda.text = "Escribe y pulsa buscar en el teclado. Los resultados vienen de los servidores y nodos que hayas añadido."
        panelBuscar.addView(infoBusqueda)
        listaResultados = ListView(this)
        listaResultados.setOnItemClickListener { _, _, i, _ -> resultados.getOrNull(i)?.let { menuResultado(it) } }
        panelBuscar.addView(listaResultados, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(panelBuscar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- panel de descargas
        panelDescargas = LinearLayout(this)
        panelDescargas.orientation = LinearLayout.VERTICAL
        panelDescargas.visibility = View.GONE
        listaDescargas = ListView(this)
        listaDescargas.setOnItemClickListener { _, _, i, _ -> descargas.getOrNull(i)?.let { menuDescarga(it) } }
        panelDescargas.addView(listaDescargas, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(panelDescargas, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(raiz)
        manejarIntent(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        manejarIntent(i)
    }

    override fun onStart() {
        super.onStart()
        motor = MotorEd2k.obtener(this)
        motor.usar(+1)
        usando = true
        arrancarEnSegundoPlano()
        motor.oyentes.add(oyente)
        motor.alResultados = { runOnUiThread { if (!isFinishing) mostrarResultados() } }
        refrescando = true
        refrescar()
    }

    override fun onStop() {
        super.onStop()
        refrescando = false
        manejador.removeCallbacksAndMessages(null)
        motor.oyentes.remove(oyente)
        motor.alResultados = null
        if (usando) {
            usando = false
            motor.usar(-1)
            motor.pararSiInactivo()
        }
    }

    // ---------------------------------------------------------------- refresco

    private fun refrescar() {
        if (!refrescando) return
        // Si algo paró el motor (p. ej. al cancelar descargas desde el reproductor) se vuelve a arrancar.
        if (!motor.enMarcha) arrancarEnSegundoPlano()
        val kad = motor.nodosKad()
        estadoTv.text = motor.estadoServidor +
            (if (motor.usuariosServidor > 0) " · " + motor.usuariosServidor + " usuarios, " + motor.archivosServidor + " archivos" else "") +
            " · Kad: " + (if (kad != null) "$kad nodos" else "sin nodos") +
            (motor.errorPuerto?.let { "\n$it" } ?: "")
        refrescarDescargas()
        manejador.postDelayed({ refrescar() }, 900)
    }

    private var arrancando = false

    /** Arrancar el motor abre sockets y puede resolver nombres: en Android eso no se puede hacer en el hilo principal. */
    private fun arrancarEnSegundoPlano() {
        if (arrancando) return
        arrancando = true
        Thread {
            val err = motor.arrancar()
            arrancando = false
            if (err != null) runOnUiThread { if (!isFinishing) Toast.makeText(this, "No se pudo arrancar eD2k: $err", Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun cambiarModo(m: Int) {
        panelBuscar.visibility = if (m == 0) View.VISIBLE else View.GONE
        panelDescargas.visibility = if (m == 1) View.VISIBLE else View.GONE
        if (m == 1) refrescarDescargas()
    }

    private fun refrescarDescargas() {
        descargas = motor.descargasActuales()
        bDescargas.text = if (descargas.isEmpty()) "Descargas" else "Descargas (" + descargas.size + ")"
        if (panelDescargas.visibility != View.VISIBLE) return
        val a = listaDescargas.adapter
        if (a is BaseAdapter) {
            a.notifyDataSetChanged()
        } else {
            listaDescargas.adapter = object : BaseAdapter() {
                override fun getCount(): Int = descargas.size
                override fun getItem(position: Int): Any = descargas[position]
                override fun getItemId(position: Int): Long = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                    val v = convertView as? LinearLayout ?: LinearLayout(this@Ed2kActivity).also { fila ->
                        fila.orientation = LinearLayout.VERTICAL
                        fila.addView(layoutInflater.inflate(android.R.layout.simple_list_item_2, fila, false))
                        fila.addView(MapaPartes(this@Ed2kActivity).also { m ->
                            m.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).also { lp ->
                                lp.setMargins(dp(16), 0, dp(16), 0)
                            }
                        })
                        fila.addView(TextView(this@Ed2kActivity).also { t ->
                            t.textSize = 12f
                            t.setPadding(dp(16), dp(2), dp(16), dp(8))
                        })
                    }
                    val d = descargas[position]
                    v.findViewById<TextView>(android.R.id.text1).text = d.nombre
                    v.findViewById<TextView>(android.R.id.text2).text = textoEstado(d)
                    val mapa = v.getChildAt(1) as MapaPartes
                    val info = v.getChildAt(2) as TextView
                    val enCurso = d.error == null && !d.terminada && !d.copiando && d.rutaDescargas == null
                    val partes = if (enCurso) motor.estado(d).partes else BooleanArray(0)
                    if (partes.isEmpty()) {
                        mapa.visibility = View.GONE
                        info.visibility = View.GONE
                    } else {
                        mapa.partes = partes
                        mapa.visibility = View.VISIBLE
                        info.text = textoReproduccion(d, partes)
                        info.visibility = View.VISIBLE
                    }
                    return v
                }
            }
        }
    }

    /** Cuánto se puede reproducir ya: las partes completas seguidas desde el principio (y la final, en los formatos con el índice al final). */
    private fun textoReproduccion(d: Ed2kDescarga, partes: BooleanArray): String {
        var seguidas = 0
        while (seguidas < partes.size && partes[seguidas]) seguidas++
        val hechas = partes.count { it }
        val seguidosBytes = minOf(seguidas.toLong() * Ed2kPartes.PARTE, d.tam)
        val parteFinal = partes.isNotEmpty() && partes[partes.size - 1]
        val resumen = "Partes: " + hechas + "/" + partes.size + " · seguidas desde el inicio: " + seguidas + " (" + Utiles.tam(seguidosBytes) + ")"
        val veredicto = when {
            seguidas == 0 -> "✗ Aún no se puede reproducir: falta la primera parte."
            Ed2kPartes.necesitaElFinal(d.nombre) && !parteFinal -> "◐ Falta la parte final (el índice del vídeo): puede que no arranque aún."
            else -> "✓ Ya se puede reproducir hasta los " + Utiles.tam(seguidosBytes) + " (luego se pararía esperando más partes)."
        }
        return resumen + "\n" + veredicto
    }

    private fun textoEstado(d: Ed2kDescarga): String {
        if (d.error != null) return "✗ " + d.error
        if (d.copiando) return "Copiando a Descargas…"
        if (d.rutaDescargas != null) return "✓ En Descargas/OptimoPlay/" + d.rutaDescargas + " · " + Utiles.tam(d.tam)
        if (d.terminada) return "✓ Terminada · " + Utiles.tam(d.tam)
        val e = motor.estado(d)
        val pct = (e.progreso * 100).toInt()
        return (if (e.pausada) "⏸ En pausa · " else "") + pct + " % de " + Utiles.tam(d.tam) + " · " +
            Utiles.tam(e.velocidad.toLong()) + "/s · " + e.pares + " fuente(s)"
    }

    // ---------------------------------------------------------------- búsqueda

    private fun buscarAhora() {
        val q = buscador.text.toString().trim()
        if (q.isEmpty()) return
        infoBusqueda.text = "Buscando «$q»…"
        resultados = emptyList()
        mostrarResultados()
        Thread {
            val err = motor.buscar(q, "")
            if (err != null) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    infoBusqueda.text = err
                    resultados = emptyList()
                    listaResultados.adapter = null
                }
            }
        }.start()
    }

    private fun mostrarResultados() {
        val nuevos = motor.resultadosActuales().sortedByDescending { it.fuentes }
        resultados = nuevos
        if (nuevos.isNotEmpty()) infoBusqueda.text = nuevos.size.toString() + (if (nuevos.size == 1) " resultado" else " resultados") + " (ordenados por fuentes)"
        listaResultados.adapter = object : BaseAdapter() {
            override fun getCount(): Int = resultados.size
            override fun getItem(position: Int): Any = resultados[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val v = convertView ?: layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
                val r = resultados[position]
                v.findViewById<TextView>(android.R.id.text1).text = r.nombre
                v.findViewById<TextView>(android.R.id.text2).text =
                    Utiles.tam(r.tam) + " · " + r.fuentes + " fuente(s)" + (if (r.fuentesCompletas > 0) " (" + r.fuentesCompletas + " completas)" else "") +
                        (if (r.deKad) " · Kad" else "")
                return v
            }
        }
    }

    private fun menuResultado(r: Ed2kResultado) {
        val et = ArrayList<String>()
        val ac = ArrayList<() -> Unit>()
        et.add("Reproducir mientras baja"); ac.add { empezar(r.nombre, r.tam, r.hash, true) }
        et.add("Solo descargar"); ac.add { empezar(r.nombre, r.tam, r.hash, false) }
        et.add("Copiar el enlace ed2k"); ac.add { copiar(Ed2kEnlace.enlaceDe(r.nombre, r.tam, r.hash)) }
        AlertDialog.Builder(this).setTitle(r.nombre).setItems(et.toTypedArray()) { _, i -> ac[i]() }.show()
    }

    // ---------------------------------------------------------------- descargas

    private fun copiar(texto: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ed2k", texto))
        Toast.makeText(this, "Enlace copiado", Toast.LENGTH_SHORT).show()
    }

    /** Pone en marcha la descarga (y mantiene la app en primer plano para que siga con la pantalla apagada) y, si se pide, la reproduce. */
    private fun empezar(nombre: String, tam: Long, hash: String, reproducir: Boolean) {
        val h = try { org.dkf.jed2k.protocol.Hash.fromString(hash) } catch (e: Exception) { null }
        if (h == null) {
            Toast.makeText(this, "Enlace no válido", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            var fallo: String? = motor.arrancar()
            if (fallo == null) {
                try {
                    if (motor.servidores().isEmpty() && !motor.nodosGuardados) {
                        fallo = "No hay servidores ni nodos Kad: añade o importa alguno en «Servidores y Kad»"
                    } else {
                        motor.descargar(nombre, tam, h)
                    }
                } catch (e: Exception) {
                    fallo = e.message ?: "No se pudo iniciar la descarga"
                }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (fallo != null) {
                    Toast.makeText(this, fallo, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                mantenerEnPrimerPlano()
                if (reproducir) {
                    val i = Intent(this, PlayerActivity::class.java)
                    i.action = Intent.ACTION_VIEW
                    i.data = Uri.parse(Ed2kEnlace.enlaceDe(nombre, tam, hash))
                    i.putExtra("title", nombre)
                    startActivity(i)
                } else {
                    Toast.makeText(this, "Descargando… mira la pestaña Descargas", Toast.LENGTH_SHORT).show()
                    cambiarModo(1)
                }
            }
        }.start()
    }

    /** El servicio de reproducción hace de servicio en primer plano (notificación con el progreso) mientras haya descargas. */
    private fun mantenerEnPrimerPlano() {
        try {
            startForegroundService(Intent(this, PlaybackService::class.java).putExtra("ed2k", true))
        } catch (e: Exception) {
            // Sin servicio en primer plano las descargas siguen mientras la app esté abierta.
        }
    }

    private fun menuDescarga(d: Ed2kDescarga) {
        val et = ArrayList<String>()
        val ac = ArrayList<() -> Unit>()
        if (d.rutaDescargas == null) {
            et.add("Reproducir mientras baja"); ac.add {
                mantenerEnPrimerPlano()
                val i = Intent(this, PlayerActivity::class.java)
                i.action = Intent.ACTION_VIEW
                i.data = Uri.parse(Ed2kEnlace.enlaceDe(d.nombre, d.tam, d.clave))
                i.putExtra("title", d.nombre)
                startActivity(i)
            }
        } else {
            et.add("Abrir la carpeta Descargas"); ac.add { startActivity(Intent(this, DescargasActivity::class.java)) }
        }
        if (!d.terminada && d.error == null) {
            val pausada = motor.estado(d).pausada
            et.add(if (pausada) "Reanudar" else "Pausar"); ac.add { motor.pausar(d, !pausada) }
        }
        et.add("Copiar el enlace ed2k"); ac.add { copiar(Ed2kEnlace.enlaceDe(d.nombre, d.tam, d.clave)) }
        et.add(if (d.terminada) "Quitar de la lista" else "Cancelar y borrar lo descargado")
        ac.add {
            AlertDialog.Builder(this)
                .setMessage(if (d.terminada) "¿Quitar «" + d.nombre + "» de la lista? Lo ya guardado en Descargas no se borra." else "¿Cancelar «" + d.nombre + "» y borrar lo descargado?")
                .setPositiveButton("Sí") { _, _ ->
                    motor.quitar(d)
                    refrescarDescargas()
                }
                .setNegativeButton("No", null)
                .show()
        }
        AlertDialog.Builder(this).setTitle(d.nombre).setItems(et.toTypedArray()) { _, i -> ac[i]() }.show()
    }

    // ---------------------------------------------------------------- enlaces ed2k:// recibidos

    private fun manejarIntent(i: Intent?) {
        if (i == null) return
        val uri = i.data?.toString() ?: return
        if (!Ed2kEnlace.esEd2k(uri)) return
        i.data = null // para no repetir el diálogo al girar la pantalla
        val l = Ed2kEnlace.analizar(uri)
        if (l == null) {
            Toast.makeText(this, "Enlace ed2k no válido", Toast.LENGTH_LONG).show()
            return
        }
        when (l.type) {
            EMuleLink.LinkType.FILE -> {
                val h = l.hash.toString()
                AlertDialog.Builder(this)
                    .setTitle(l.stringValue)
                    .setMessage(Utiles.tam(l.numberValue) + "\n\n¿Qué quieres hacer con este enlace?")
                    .setPositiveButton("Reproducir mientras baja") { _, _ -> empezar(l.stringValue, l.numberValue, h, true) }
                    .setNeutralButton("Solo descargar") { _, _ -> empezar(l.stringValue, l.numberValue, h, false) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            EMuleLink.LinkType.SERVER -> {
                val host = l.stringValue
                val puerto = l.numberValue.toInt()
                AlertDialog.Builder(this)
                    .setTitle("Añadir servidor")
                    .setMessage("$host:$puerto\n\nLos servidores ven lo que buscas y tu dirección IP: añádelo solo si te fías.")
                    .setPositiveButton("Añadir") { _, _ ->
                        val ok = MotorEd2k.obtener(this).anadirServidor(host, puerto, "")
                        Toast.makeText(this, if (ok) "Servidor añadido" else "Ya estaba o no es válido", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            EMuleLink.LinkType.SERVERS, EMuleLink.LinkType.NODES -> {
                val url = l.stringValue
                val servidores = l.type == EMuleLink.LinkType.SERVERS
                if (!url.startsWith("https://", ignoreCase = true)) {
                    AlertDialog.Builder(this)
                        .setTitle("Dirección sin cifrar")
                        .setMessage("Este enlace pide bajar una lista desde una dirección que no es HTTPS:\n\n$url\n\nPor seguridad no se baja (alguien en tu red podría cambiarla). Descárgala tú y usa «Servidores y Kad › Importar desde archivo».")
                        .setPositiveButton("Entendido", null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(if (servidores) "Importar servidores" else "Importar nodos Kad")
                        .setMessage(url)
                        .setPositiveButton("Importar") { _, _ -> importarDesdeUrl(url, servidores) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            else -> Toast.makeText(this, "Tipo de enlace no soportado", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- servidores y Kad (los pones tú)

    private fun menuServidores() {
        val et = ArrayList<String>()
        val ac = ArrayList<() -> Unit>()
        et.add("Añadir un servidor (dirección:puerto)"); ac.add { dialogoAnadirServidor() }
        et.add("Importar server.met desde un archivo"); ac.add { elegirArchivo(PETICION_SERVER_MET) }
        et.add("Importar nodes.dat (Kad) desde un archivo"); ac.add { elegirArchivo(PETICION_NODES_DAT) }
        et.add("Importar server.met desde una dirección HTTPS"); ac.add { dialogoUrl(true) }
        et.add("Importar nodes.dat desde una dirección HTTPS"); ac.add { dialogoUrl(false) }
        et.add("Quitar un servidor (" + motor.servidores().size + ")"); ac.add { dialogoQuitarServidor() }
        et.add("Estado y ayuda"); ac.add { dialogoEstado() }
        AlertDialog.Builder(this).setTitle("Servidores y Kad").setItems(et.toTypedArray()) { _, i -> ac[i]() }.show()
    }

    private fun dialogoAnadirServidor() {
        val campo = EditText(this)
        campo.hint = "dirección:puerto  (p. ej. 1.2.3.4:4661)"
        campo.setSingleLine(true)
        AlertDialog.Builder(this)
            .setTitle("Añadir servidor")
            .setMessage("Los servidores ven lo que buscas y tu dirección IP: añade solo los que te fíes.")
            .setView(campo)
            .setPositiveButton("Añadir") { _, _ ->
                val txt = campo.text.toString().trim()
                val host = txt.substringBeforeLast(':', "")
                val puerto = txt.substringAfterLast(':', "").toIntOrNull()
                val ok = puerto != null && host.isNotEmpty() && motor.anadirServidor(host, puerto, "")
                Toast.makeText(this, if (ok) "Servidor añadido" else "Formato no válido o ya estaba", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun dialogoQuitarServidor() {
        val lista = motor.servidores()
        if (lista.isEmpty()) {
            Toast.makeText(this, "No hay servidores", Toast.LENGTH_SHORT).show()
            return
        }
        val nombres = lista.map { it.host + ":" + it.puerto + (if (it.nombre.isNotBlank()) "  " + it.nombre else "") }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Quitar servidor").setItems(nombres) { _, i ->
            motor.quitarServidor(lista[i])
            Toast.makeText(this, "Servidor quitado", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun dialogoUrl(servidores: Boolean) {
        val campo = EditText(this)
        campo.hint = "https://…"
        campo.setSingleLine(true)
        campo.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        AlertDialog.Builder(this)
            .setTitle(if (servidores) "Importar server.met" else "Importar nodes.dat")
            .setMessage("Solo direcciones HTTPS. Elige tú el origen: cualquiera que lo controle decide qué servidores o nodos usarás.")
            .setView(campo)
            .setPositiveButton("Importar") { _, _ ->
                val u = campo.text.toString().trim()
                if (!u.startsWith("https://", ignoreCase = true)) {
                    Toast.makeText(this, "Solo se admiten direcciones https://", Toast.LENGTH_LONG).show()
                } else {
                    importarDesdeUrl(u, servidores)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun importarDesdeUrl(url: String, servidores: Boolean) {
        Toast.makeText(this, "Descargando…", Toast.LENGTH_SHORT).show()
        val appCtx = applicationContext
        Thread {
            val resultado = try {
                val c = Red.abrir(url, null, null)
                if (c.responseCode >= 400) throw java.io.IOException("El servidor respondió " + c.responseCode)
                if (!c.url.protocol.equals("https", true)) throw java.io.IOException("La dirección acabó en una que no es HTTPS")
                val datos = c.inputStream.use { Red.leerBytes(it, 4_000_000) }
                importarBytes(datos, servidores)
            } catch (e: Exception) {
                "No se pudo importar: " + (e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread { if (!isFinishing) Toast.makeText(appCtx, resultado, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun importarBytes(datos: ByteArray, servidores: Boolean): String = try {
        if (servidores) {
            val n = motor.importarServerMet(datos)
            "Servidores importados: $n nuevos"
        } else {
            val n = motor.importarNodesDat(datos)
            "Nodos Kad importados: $n"
        }
    } catch (e: Exception) {
        "El archivo no tiene el formato esperado (" + (e.message ?: e.javaClass.simpleName) + ")"
    }

    private fun elegirArchivo(codigo: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        @Suppress("DEPRECATION")
        startActivityForResult(i, codigo)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK || (requestCode != PETICION_SERVER_MET && requestCode != PETICION_NODES_DAT)) return
        val appCtx = applicationContext
        Thread {
            val resultado = try {
                val datos = contentResolver.openInputStream(uri)?.use { Red.leerBytes(it, 4_000_000) } ?: throw java.io.IOException("No se pudo leer el archivo")
                importarBytes(datos, requestCode == PETICION_SERVER_MET)
            } catch (e: Exception) {
                "No se pudo importar: " + (e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread { if (!isFinishing) Toast.makeText(appCtx, resultado, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun dialogoEstado() {
        val kad = motor.nodosKad()
        val txt = "Servidor: " + motor.estadoServidor + "\n" +
            "Servidores en tu lista: " + motor.servidores().size + "\n" +
            "Kad: " + (if (kad != null) "$kad nodos" else "sin nodos") + (if (motor.nodosGuardados) " (nodes.dat importado)" else " (sin nodes.dat)") + "\n" +
            (motor.errorPuerto?.let { "$it\n" } ?: "") + "\n" +
            "• Optimo no trae servidores ni nodos: los pones tú (así nada se contacta por su cuenta).\n" +
            "• Es un cliente solo de descarga: no publica ni sube archivos, así que los demás te darán menos prioridad en sus colas.\n" +
            "• Sin puertos abiertos tendrás «ID bajo»: llegas a menos fuentes.\n" +
            "• Los demás usuarios y los servidores ven tu dirección IP, como en los torrents.\n" +
            "• Hay archivos mal etiquetados o con virus: desconfía de los ejecutables."
        AlertDialog.Builder(this).setTitle("Estado de eD2k").setMessage(txt).setPositiveButton("Cerrar", null).show()
    }
}

/** Barra con una casilla por parte: verde = completa, gris = falta. Si hay más partes que píxeles, mezcla (verde claro = parcial). */
class MapaPartes(c: Context) : View(c) {
    var partes: BooleanArray = BooleanArray(0)
        set(v) {
            field = v
            invalidate()
        }
    private val p = android.graphics.Paint()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val n = partes.size
        val w = width
        val h = height.toFloat()
        p.color = Color.parseColor("#444444")
        canvas.drawRect(0f, 0f, w.toFloat(), h, p)
        if (n == 0 || w == 0) return
        for (x in 0 until w) {
            val a = (x.toLong() * n / w).toInt()
            val b = maxOf(a + 1, ((x + 1).toLong() * n / w).toInt()).coerceAtMost(n)
            var hechas = 0
            for (i in a until b) if (partes[i]) hechas++
            if (hechas == 0) continue
            p.color = if (hechas == b - a) Color.parseColor("#2ECC71") else Color.parseColor("#1E7A46")
            canvas.drawRect(x.toFloat(), 0f, x + 1f, h, p)
        }
    }
}
