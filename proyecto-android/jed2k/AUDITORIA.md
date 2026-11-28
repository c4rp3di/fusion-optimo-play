# Auditoría de jed2k antes de integrarlo en Optimo Play

Código revisado: `jed2k-master.zip` (repositorio `a-pavlov/jed2k`). Revisión **estática** (lectura y búsquedas en el código) más una compilación real con el JDK 21.
No se ha ejecutado nada contra la red eD2k/Kad ni se ha mirado tráfico real.

## Veredicto

- **`core` (el protocolo ED2K/Kad) se puede usar limpio.** Con los recortes de abajo compila **solo con el JDK**: sin ningún `.jar` externo, sin código GPL/LGPL, sin HTTP, sin UPnP,
  sin telemetría. Quedan 229 archivos .java (de 323) y 299 clases.
- **El resto del proyecto NO se toca:** la app `android/jdonkey` es **GPL** (derivada de FrostWire), trae las sugerencias de Google y restos de constantes de anuncios, y arrastra androidx/material/okhttp/gson.

## Estructura y licencias

| Parte | Qué es | Licencia |
|---|---|---|
| `core/` | protocolo ED2K + Kad, descarga, búsqueda | Apache-2.0 (`LICENSE.txt` del repo), con excepciones de abajo |
| `android/jdonkey/` | app «Mule on Android» (interfaz, servicio) | **GPL** (cabeceras GNU GPL) |
| `console/` | cliente de consola de pruebas | Apache-2.0 |

Dentro de `core/` hay código que **no** es Apache:
- `org.bitlet.weupnp` (UPnP): **LGPL 2.1**.
- 7 utilidades de `util/` con cabecera **GPL** (de FrostWire): `ThreadPool`, `HtmlManipulator`, `ZipUtils`, `UrlUtils`, `Ref`, `MimeDetector`, `StringUtils`.
- `org.apache.commons.lang3` y `org.apache.commons.io` copiados dentro (Apache-2.0).
Ninguno es necesario para descargar: las GPL solo las usaba el cliente HTTP; `commons-io`, solo `ZipUtils` y `Initiator`; `lang3`, nadie.

## Hallazgos (de más a menos importante)

1. **Descarga automática por HTTP sin cifrar** (`kad/Initiator.java`): si Kad necesita arrancar, baja `nodes.dat` de `http://server-met.emulefuture.de/download.php?file=nodes.dat`
   y lo repite cada 5 minutos. Quien controle tu red puede sustituir esa lista (nodos manipulados). **Eliminado.**
2. **«Storage point» de Kad** (`NodeImpl`, `DhtTracker.setStoragePoint`): si se fija una dirección, el nodo le **reenvía todas las publicaciones de claves y fuentes** y la usa como nodo de búsqueda.
   La dirección venía de un `config.json` en GitHub. Por defecto es `null` y la app lo tiene comentado («do not use it anymore»), pero es una puerta a un recolector central. **Eliminado.**
3. **Cliente HTTP con `AllX509TrustManager`** (`util/http/AbstractHttpClient`): acepta **cualquier certificado TLS**. Solo lo usaba la app (sugerencias, configuración). **Eliminado con todo `util/http`.**
4. **Telemetría en la app Android:** `SuggestionsAdapter` envía lo que escribes en el buscador a `clients1.google.com` para las sugerencias. Las constantes `AD_NETWORK_SHORTCODE_*` (AppLovin, InMobi) son
   restos sin SDK de anuncios. **Fuera de alcance** (no se integra la app).
5. **UPnP** (`Session.startUPnP`, weupnp LGPL): abre puertos en tu router (SSDP + SOAP) solo si la app lo pide; el núcleo no lo hace solo. **Eliminado** (menos superficie y sin LGPL).
6. **Aleatoriedad:** `Hash`, `KadId` y `Policy` generaban ids con `java.util.Random` (predecible). **Cambiado a `SecureRandom`.**
7. **Listas de servidores incrustadas** (`server.met`, `server2.met`, en `core/src/main/resources`): datos antiguos con servidores eD2k; no se usan en la ejecución (solo ayudantes/tests). **No incluidos.**
8. **Dependencias declaradas de `core`:** `slf4j-jdk14`, `gson`, `okhttp 2.7.5` (+`okio`) y `re2j`. `re2j` **no la usa ningún código**; `okhttp` solo el cliente HTTP; `gson` solo un volcado de depuración y
   anotaciones inertes; `slf4j` para registros (sustituido por un registrador vacío). El repositorio de dependencias es `jcenter()` (retirado).

## Lo que NO he encontrado
Firebase, Crashlytics, Analytics, Play Services, AdMob/redes de anuncios (como SDK), identificadores del dispositivo (IMEI, ANDROID_ID, ID de publicidad), carga dinámica de código
(`DexClassLoader`, `Runtime.exec`, `Class.forName` dudoso), código nativo (JNI), claves o secretos, ni binarios ejecutables (`.jar`, `.so`, `.dex`, `.apk`) en el repositorio.
Solo hay datos: `.dat` de pruebas e imágenes. Esto es una búsqueda estática: **no es una garantía**; ver «Tras integrar».

## Comportamiento de red del núcleo (ya recortado)
- Conexiones **eD2k** a los servidores y pares que se le indiquen y **Kad** por UDP.
- Escucha conexiones entrantes (por defecto TCP 4661 / UDP 4662).
- Se identifica ante pares y servidores como cliente eMule con nombre de mod «jed2k» (se puede cambiar).
- El `userHash` es aleatorio (no sale del dispositivo).
- **Solo descarga:** no publica archivos a los servidores y a las peticiones de archivo de otros pares responde cerrando la conexión. No sube nada.
  Contrapartida: los pares con colas por «crédito» te darán menos prioridad.
- Elige primero las **primeras y últimas partes** (para ver una vista previa), según su README: útil para reproducir mientras baja.

## Qué hace el script `recortar_core.py`
Parte del `core/` original y: quita `org/apache`, `org/bitlet`, `util/http`, `HttpClientFactory`, `UserAgentGenerator`, las 7 utilidades GPL, `Initiator`, `GithubConfigurator`, `StorageDescription` y los 3 serializadores gson;
sustituye slf4j por un registrador vacío; quita el volcado gson, las anotaciones, el reenvío al storage point y el UPnP; cambia `Random` por `SecureRandom`. Se puede **repetir y comparar** sobre el zip original.

Verificado: compila solo con el JDK 21 (`javac`, sin classpath), 0 archivos GPL/LGPL, 0 referencias a `com.google`, `okhttp`, `gson`, `re2j`, `weupnp`, `emulefuture`, `google.com`, `HttpURLConnection`.

## Pendiente / límites
- **Sin arranque automático:** al quitar `Initiator`, Kad y los servidores necesitan que **tú aportes** `nodes.dat` / `server.met` (importar un archivo o una URL **HTTPS** que elijas). Sin eso no hay nada con qué empezar.
- **Sin UPnP:** sin puertos abiertos serás «ID bajo» (menos fuentes alcanzables). Se podría añadir como opción activada por ti.
- **20 clases sin usar** quedan en el recorte (restos como `UDPConnection`, `ResourceFile`, `SessionTrial`…): inofensivas, pero se pueden quitar.
- **No probado contra la red real** ni en un móvil. No se han ejecutado los tests del proyecto (necesitan JUnit/Mockito).

## Tras integrar (cómo comprobarlo)
1. Compilar y ejecutar con un cortafuegos por app que muestre las conexiones: solo deben salir conexiones a **servidores y pares eD2k/Kad**. Cualquier otro destino es un fallo.
2. Revisar `AndroidManifest.xml` de Optimo: solo `INTERNET` y lo que ya tiene.
3. Confirmar que el tráfico a servidores/nodos no incluye nada más que protocolo eD2k/Kad.
