import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.dkf.jed2k.*;
import org.dkf.jed2k.alert.*;
import org.dkf.jed2k.disk.DesktopFileHandler;
import org.dkf.jed2k.protocol.Hash;

/** Guardar los datos de reanudación como hace MotorEd2k (buffer little-endian) y recrear la descarga a partir de ellos. */
public class Reanudar {
    public static void main(String[] a) throws Exception {
        Settings st = new Settings(); st.listenPort = 34661; st.udpPort = 34662;
        Session ses = new Session(st); ses.start(); Thread.sleep(300);
        File f = new File(System.getProperty("java.io.tmpdir"), "ed2k-reanudar-" + System.nanoTime() + ".bin");
        Hash h = Hash.fromString("31D6CFE0D16AE931B73C59D7E0C089C0");
        long tam = 2L * 9728000L + 777;
        ses.addTransfer(h, tam, f);
        Thread.sleep(300);
        ses.saveResumeData();
        byte[] guardado = null;
        for (int i = 0; i < 40 && guardado == null; i++) {
            Alert al = ses.popAlert();
            if (al instanceof TransferResumeDataAlert) {
                AddTransferParams atp = ((TransferResumeDataAlert) al).trd;
                ByteBuffer b = ByteBuffer.allocate(atp.bytesCount()); b.order(ByteOrder.LITTLE_ENDIAN); atp.put(b);
                guardado = b.array();
            } else Thread.sleep(50);
        }
        if (guardado == null) { System.out.println("FALLO: no llegó TransferResumeDataAlert"); System.exit(1); }
        System.out.println("  OK  datos de reanudación guardados: " + guardado.length + " bytes");
        ses.removeTransfer(h, false); ses.abort(); ses.join(5000);

        // Nueva sesión: recrear la descarga con esos datos, igual que MotorEd2k.reanudar()
        Session s2 = new Session(st); s2.start(); Thread.sleep(300);
        ByteBuffer rb = ByteBuffer.wrap(guardado); rb.order(ByteOrder.LITTLE_ENDIAN);
        AddTransferParams atp = new AddTransferParams(); atp.get(rb);
        System.out.println("  OK  leídos: hash=" + atp.getHash() + " tamaño=" + atp.getSize() + " archivo=" + new File(atp.getFilepath().asString()).getName());
        if (!atp.getHash().equals(h) || atp.getSize().longValue() != tam) { System.out.println("FALLO: no coincide"); System.exit(1); }
        atp.setExternalFileHandler(new DesktopFileHandler(new File(atp.getFilepath().asString())));
        TransferHandle th = s2.addTransfer(atp);
        System.out.println("  OK  descarga recreada: válida=" + th.isValid() + " tamaño=" + th.getSize());
        if (!th.isValid() || th.getSize() != tam) { System.out.println("FALLO"); System.exit(1); }
        s2.removeTransfer(h, true); s2.abort(); s2.join(5000); f.delete();
        System.out.println("REANUDAR OK");
    }
}
