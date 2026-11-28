import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import org.dkf.jed2k.*;
import org.dkf.jed2k.alert.*;
import org.dkf.jed2k.protocol.*;
import org.dkf.jed2k.protocol.kad.KadNodesDat;
import org.dkf.jed2k.protocol.server.ServerMet;
import org.dkf.jed2k.protocol.server.search.SearchRequest;

/** Prueba en tiempo de ejecución del núcleo jed2k recortado + los dos parches (sugerencia de parte). Sin red. */
public class Prueba {
    static void ok(boolean c, String m) { if (!c) { System.out.println("FALLO: " + m); System.exit(1); } System.out.println("  OK  " + m); }
    static ByteBuffer le(byte[] b) { ByteBuffer x = ByteBuffer.wrap(b); x.order(ByteOrder.LITTLE_ENDIAN); return x; }

    public static void main(String[] args) throws Exception {
        System.out.println("1) Enlaces ed2k://");
        EMuleLink l = EMuleLink.fromString("ed2k://|file|Mi%20pel%C3%ADcula%20(2020).mkv|1048576000|31D6CFE0D16AE931B73C59D7E0C089C0|h=ABCDEF|/");
        ok(l.getType() == EMuleLink.LinkType.FILE && l.getNumberValue() == 1048576000L, "archivo: tamaño " + l.getNumberValue());
        ok(l.getStringValue().equals("Mi película (2020).mkv"), "nombre decodificado: " + l.getStringValue());
        ok(l.getHash().toString().equalsIgnoreCase("31D6CFE0D16AE931B73C59D7E0C089C0"), "hash: " + l.getHash());
        ok(EMuleLink.fromString("ed2k://|server|1.2.3.4|4661|/").getType() == EMuleLink.LinkType.SERVER, "enlace de servidor");
        ok(EMuleLink.fromString("ed2k://|serverlist|https://ejemplo.org/server.met|/").getType() == EMuleLink.LinkType.SERVERS, "serverlist");
        ok(EMuleLink.fromString("ed2k://|nodeslist|https://ejemplo.org/nodes.dat|/").getType() == EMuleLink.LinkType.NODES, "nodeslist");
        boolean malo = false; try { EMuleLink.fromString("ed2k://|file|x|/"); } catch (Exception e) { malo = true; }
        ok(malo, "enlace malformado rechazado");

        System.out.println("2) nodes.dat y server.met");
        KadNodesDat nd = new KadNodesDat(); nd.get(le(Files.readAllBytes(new File("nodes.dat").toPath())));
        ok(nd.getContacts().size() > 0, "nodes.dat: " + nd.getContacts().size() + " contactos, versión " + nd.getVersion());
        ServerMet sm = new ServerMet(); sm.get(le(Files.readAllBytes(new File("server.met").toPath())));
        ok(sm.getServers().size() > 0, "server.met: " + sm.getServers().size() + " servidores, p.ej. " + sm.getServers().get(0).getHost() + ":" + sm.getServers().get(0).getPort());

        System.out.println("3) Selector de partes con sugerencia (parche)");
        PiecePicker pp = new PiecePicker(10, 50);
        ok(pp.chooseNextPiece() && pp.chooseNextPiece(), "por defecto pide en orden: 0, 1");
        pp.setStartHint(7);
        ok(pp.chooseNextPiece() && !pp.havePieceIndex(7), "tras sugerir la 7 sigue pidiendo (7, 8, 9, luego da la vuelta)");
        PiecePicker p2 = new PiecePicker(10, 50);
        p2.setStartHint(7); p2.chooseNextPiece();
        java.lang.reflect.Field f = PiecePicker.class.getDeclaredField("pieceStatus"); f.setAccessible(true);
        byte[] st = (byte[]) f.get(p2);
        int pedida = -1; for (int i = 0; i < st.length; i++) if (st[i] != 0) pedida = i;
        ok(pedida == 7, "con sugerencia 7 la primera parte pedida es la " + pedida);
        PiecePicker p3 = new PiecePicker(10, 50); p3.setStartHint(99); p3.chooseNextPiece();
        st = (byte[]) f.get(p3); pedida = -1; for (int i = 0; i < st.length; i++) if (st[i] != 0) pedida = i;
        ok(pedida == 0, "sugerencia fuera de rango → se ignora (empieza en " + pedida + ")");

        System.out.println("4) Petición de búsqueda");
        SearchRequest sr = SearchRequest.makeRequest(0, 0, 0, 0, "", "", "", 0, 0, "ubuntu iso");
        ok(sr != null, "SearchRequest.makeRequest");

        System.out.println("5) Sesión real: arrancar, añadir descarga, sugerir parte, pausar, quitar, parar (sin red)");
        Settings s = new Settings(); s.listenPort = 24661; s.udpPort = 24662;
        Session ses = new Session(s); ses.start();
        Thread.sleep(400);
        File tmp = File.createTempFile("ed2k-prueba", ".bin"); tmp.delete();
        long tam = 3L * 9728000L + 1234;          // 4 partes (la última pequeña)
        Hash h = Hash.fromString("31D6CFE0D16AE931B73C59D7E0C089C0");
        TransferHandle th = ses.addTransfer(h, tam, tmp);
        ok(th.isValid(), "descarga añadida, tamaño " + th.getSize() + ", archivo " + th.getFile().getName());
        th.setStartHint(2);
        ok(true, "TransferHandle.setStartHint(2) sin error");
        TransferStatus ts = th.getStatus();
        ok(ts.pieces.size() == 4 && ts.numPieces == 0, "mapa de partes: " + ts.pieces.size() + " partes, " + ts.numPieces + " completas, progreso " + ts.progress);
        boolean alertas = false; for (int i = 0; i < 20; i++) { Alert a = ses.popAlert(); if (a != null) { alertas = true; System.out.println("      alerta: " + a.getClass().getSimpleName()); } Thread.sleep(50); }
        th.pause(); ok(th.isPaused(), "pausa");
        th.resume(); ok(!th.isPaused(), "reanudar");
        ses.removeTransfer(h, true);
        ses.abort(); ses.join(5000);
        ok(!ses.isAlive(), "sesión parada limpiamente");
        tmp.delete();
        System.out.println("TODO OK");
    }
}
