#!/usr/bin/env python3
"""Recorta el módulo `core` de jed2k (https://github.com/a-pavlov/jed2k) a un núcleo de protocolo ED2K/Kad limpio:
sin dependencias externas (solo el JDK), sin código GPL/LGPL, sin cliente HTTP, sin UPnP y sin el «storage point» externo.

  python3 recortar_core.py <ruta a jed2k-master> <carpeta de salida>

Se puede comprobar que compila solo con el JDK:  javac -d out $(find <salida> -name '*.java')
"""
import os, re, shutil, sys

if len(sys.argv) != 3:
    sys.exit(__doc__)
origen = os.path.join(sys.argv[1], 'core/src/main/java')
destino = sys.argv[2]
if os.path.exists(destino):
    shutil.rmtree(destino)
shutil.copytree(origen, destino)
os.chdir(destino)
B = 'org/dkf/jed2k/'

def quitar(p):
    if os.path.isdir(p): shutil.rmtree(p)
    elif os.path.exists(p): os.remove(p)

def leer(p): return open(p, encoding='utf-8').read()
def escribir(p, s): open(p, 'w', encoding='utf-8').write(s)

# 1. Fuera: bibliotecas de terceros incluidas (commons-lang3/io: Apache; weupnp: LGPL) y todo el cliente HTTP
for p in ['org/apache', 'org/bitlet', B + 'util/http', B + 'util/HttpClientFactory.java', B + 'util/UserAgentGenerator.java']:
    quitar(p)
# 2. Fuera: utilidades con cabecera GPL v3 (FrostWire) que solo usaba el cliente HTTP
for f in ['ThreadPool', 'HtmlManipulator', 'ZipUtils', 'UrlUtils', 'Ref', 'MimeDetector', 'StringUtils']:
    quitar(B + 'util/' + f + '.java')
# 3. Fuera: descargas automáticas (nodes.dat por HTTP sin cifrar) y configuración desde GitHub / «storage point»
for f in ['kad/Initiator', 'GithubConfigurator', 'kad/StorageDescription', 'util/EndpointSerializer', 'util/KadIdSerializer', 'util/HashSerializer']:
    quitar(B + f + '.java')

# 4. slf4j: sustituido por un registrador vacío (no escribe nada en ningún sitio)
os.makedirs('org/slf4j', exist_ok=True)
metodos = ''.join(f'    void {n}(String m);\n    void {n}(String m, Object a);\n    void {n}(String m, Object a, Object b);\n    void {n}(String m, Object... a);\n' for n in ('trace', 'debug', 'info', 'warn', 'error'))
escribir('org/slf4j/Logger.java', 'package org.slf4j;\n\n/** Registrador vacío: sustituye a slf4j para no depender de él ni registrar nada. */\npublic interface Logger {\n' + metodos +
         '    void error(String m, Throwable t);\n    void warn(String m, Throwable t);\n    boolean isDebugEnabled();\n    boolean isTraceEnabled();\n}\n')
nop = ''.join(f' public void {n}(String m){{}} public void {n}(String m,Object a){{}} public void {n}(String m,Object a,Object b){{}} public void {n}(String m,Object... a){{}}\n' for n in ('trace', 'debug', 'info', 'warn', 'error'))
escribir('org/slf4j/LoggerFactory.java', 'package org.slf4j;\n\npublic final class LoggerFactory {\n    private static final Logger NOP = new Logger() {\n' + nop +
         ' public void error(String m,Throwable t){} public void warn(String m,Throwable t){}\n public boolean isDebugEnabled(){return false;} public boolean isTraceEnabled(){return false;}\n    };\n' +
         '    public static Logger getLogger(Class<?> c) { return NOP; }\n    public static Logger getLogger(String n) { return NOP; }\n}\n')

# 5. NodeImpl: sin gson (volcado de depuración) y sin reenvío de publicaciones Kad a un servidor externo
p = B + 'kad/NodeImpl.java'; s = leer(p)
s = s.replace('import com.google.gson.Gson;\n', '').replace('import com.google.gson.GsonBuilder;\n', '')
for l in ('EndpointSerializer', 'HashSerializer', 'KadIdSerializer'):
    s = s.replace('import org.dkf.jed2k.util.' + l + ';\n', '')
i = s.index('    public String getRoutingTableStatus() {'); j = s.index('    void setAddress(int localAddress)')
s = s[:i] + s[j:]
s, n = re.subn(r'\n        if \(storagePoint != null\) \{.*?\n        \}\n', '\n', s, flags=re.S)
assert n == 2, n   # los dos reenvíos (claves y fuentes)
escribir(p, s)
# 6. RoutingTable: anotaciones de gson (solo metadatos)
p = B + 'kad/RoutingTable.java'; s = leer(p)
s = s.replace('import com.google.gson.annotations.SerializedName;\n', ''); s = re.sub(r'\n\s*@SerializedName\("[A-Za-z]+"\)', '', s); escribir(p, s)
# 7. DhtTracker: ya no se puede fijar un «storage point»
p = B + 'kad/DhtTracker.java'; s = leer(p)
s = re.sub(r'    public synchronized void setStoragePoint\(final InetSocketAddress address\) \{.*?\n    \}\n', '', s, flags=re.S)
s = s.replace('return node.getRoutingTableStatus();', 'return "routing table: " + node.toString();'); escribir(p, s)
# 8. Session: sin UPnP (no abre puertos en el router)
p = B + 'Session.java'; s = leer(p)
for l in ['import org.bitlet.weupnp.GatewayDevice;\n', 'import org.bitlet.weupnp.GatewayDiscover;\n', 'import org.bitlet.weupnp.PortMappingEntry;\n',
          '    private ExecutorService upnpService = Executors.newSingleThreadExecutor();\n', '    private GatewayDiscover discover = new GatewayDiscover();\n',
          '    private GatewayDevice device = null;\n', '            upnpService.shutdown();\n', '            stopUPnPImpl("TCP");\n', '            stopUPnPImpl("UDP");\n']:
    assert l in s, l
    s = s.replace(l, '')
i = s.index('    public void startUPnP() throws JED2KException {'); j = s.index('    private void stopUPnPImpl(final String protocol) {')
depth = 0; pos = s.index('{', j)
while True:
    if s[pos] == '{': depth += 1
    elif s[pos] == '}':
        depth -= 1
        if depth == 0: break
    pos += 1
s = s[:i] + s[pos + 1:]
escribir(p, s)
# 9. Identificadores (Hash, KadId, Policy): aleatoriedad criptográfica en vez de java.util.Random
for f in ['protocol/Hash.java', 'protocol/kad/KadId.java', 'Policy.java']:
    s = leer(B + f); assert 'new Random()' in s, f
    escribir(B + f, s.replace('new Random()', 'new java.security.SecureRandom()'))
print('núcleo recortado en', destino, '-', sum(1 for _, _, fs in os.walk('.') for f in fs if f.endswith('.java')), 'archivos .java')
