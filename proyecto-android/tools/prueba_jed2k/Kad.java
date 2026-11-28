import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import org.dkf.jed2k.*;
import org.dkf.jed2k.kad.*;
import org.dkf.jed2k.protocol.*;
import org.dkf.jed2k.protocol.kad.*;

/** Kad como lo usa MotorEd2k: id aleatorio guardable, nodes.dat, estado guardado y vuelta a cargarlo. Sin red. */
public class Kad {
    static ByteBuffer le(byte[] b) { ByteBuffer x = ByteBuffer.wrap(b); x.order(ByteOrder.LITTLE_ENDIAN); return x; }
    public static void main(String[] a) throws Exception {
        KadId id = new KadId(Hash.random(false));
        KadId otra = KadId.fromString(id.toString());
        if (!id.toString().equals(otra.toString())) { System.out.println("FALLO: id no se conserva"); System.exit(1); }
        System.out.println("  OK  id de Kad aleatorio y recuperable: " + id);
        Settings st = new Settings(); st.listenPort = 44661;
        DhtTracker t = new DhtTracker(st.listenPort, id, null); t.start(); Thread.sleep(300);
        KadNodesDat nd = new KadNodesDat(); nd.get(le(Files.readAllBytes(new File("/tmp/j100test/nodes.dat").toPath())));
        t.addKadEntries(nd.getContacts()); Thread.sleep(500);
        System.out.println("  OK  nodes.dat cargado en Kad: " + nd.getContacts().size() + " contactos; tabla de rutas: " + t.getRoutingTableSize().left + "/" + t.getRoutingTableSize().right);
        Container<UInt32, NodeEntry> estado = t.getTrackerState();
        ByteBuffer b = ByteBuffer.allocate(estado.bytesCount()); b.order(ByteOrder.LITTLE_ENDIAN); estado.put(b);
        System.out.println("  OK  estado guardado: " + estado.size() + " nodos, " + b.array().length + " bytes");
        Container<UInt32, NodeEntry> c2 = Container.makeInt(NodeEntry.class); c2.get(le(b.array()));
        if (c2.size() != estado.size()) { System.out.println("FALLO: " + c2.size() + " != " + estado.size()); System.exit(1); }
        System.out.println("  OK  estado leído de vuelta: " + c2.size() + " nodos");
        t.abort(); Thread.sleep(300);
        System.out.println("KAD OK");
    }
}
