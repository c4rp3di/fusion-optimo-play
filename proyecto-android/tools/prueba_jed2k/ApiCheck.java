import java.io.File;
import java.nio.ByteBuffer;
import java.util.*;
import org.dkf.jed2k.*;
import org.dkf.jed2k.alert.*;
import org.dkf.jed2k.disk.DesktopFileHandler;
import org.dkf.jed2k.kad.DhtTracker;
import org.dkf.jed2k.kad.NodeEntry;
import org.dkf.jed2k.protocol.*;
import org.dkf.jed2k.protocol.kad.*;
import org.dkf.jed2k.protocol.server.ServerMet;
import org.dkf.jed2k.protocol.server.search.SearchRequest;

/** Replica, llamada a llamada, de lo que MotorEd2k.kt / ServidorEd2k.kt / PlaybackService.kt usan del núcleo. Solo compila (no se ejecuta). */
public class ApiCheck {
    void usar(Session s, DhtTracker t, ByteBuffer b, File f) throws Exception {
        // --- sesión
        Settings st = new Settings(); int lp = st.listenPort;
        Session ses = new Session(st); ses.start();
        ses.connectoTo("1.2.3.4:4661", "1.2.3.4", 4661);
        ses.search(SearchRequest.makeRequest(0, 0, 0, 0, "", "", "", 0, 0, "q"));
        ses.searchDhtKeyword("q", 0, 0, 0, 0);
        Hash h = Hash.fromString("31D6CFE0D16AE931B73C59D7E0C089C0");
        TransferHandle th = ses.addTransfer(h, 123L, f);
        ses.removeTransfer(h, true);
        ses.saveResumeData();
        Alert a = ses.popAlert();
        ses.setDhtTracker(t);
        ses.abort();
        // --- kad
        KadId id = KadId.fromString("00112233445566778899AABBCCDDEEFF"); String ids = id.toString();
        KadId id2 = new KadId(Hash.random(false));
        DhtTracker nt = new DhtTracker(st.listenPort, id2, null); nt.start();
        Container<UInt32, NodeEntry> c = Container.makeInt(NodeEntry.class); c.get(b);
        nt.addEntries(new ArrayList<NodeEntry>(c));
        KadNodesDat nd = new KadNodesDat(); nd.get(b);
        nt.addKadEntries(nd.getContacts()); int n = nd.getContacts().size();
        Container<UInt32, NodeEntry> estado = nt.getTrackerState(); int bc = estado.bytesCount(); estado.put(b);
        Pair<Integer, Integer> rt = nt.getRoutingTableSize(); int l = rt.left, r = rt.right;
        nt.abort();
        // --- servidores
        ServerMet met = new ServerMet(); met.get(b);
        for (Object e : met.getServers()) { }
        // --- estado
        TransferStatus ts = th.getStatus(); float p = ts.progress; int v = ts.downloadPayloadRate; int pe = ts.numPeers; long td = ts.totalDone; boolean ps = ts.paused;
        BitField pieces = ts.pieces; int sz = pieces.size(); boolean bit = pieces.getBit(0);
        th.pause(); th.resume(); boolean pausado = th.isPaused(); th.setStartHint(3);
        // --- alertas
        if (a instanceof ListenAlert) { ListenAlert la = (ListenAlert) a; String d = la.details; int po = la.port; }
        if (a instanceof ServerIdAlert) { long u = ((ServerIdAlert) a).userId; }
        if (a instanceof ServerStatusAlert) { ServerStatusAlert sa = (ServerStatusAlert) a; int uc = sa.usersCount; int fc = sa.filesCount; }
        if (a instanceof ServerConectionClosed) { ServerConectionClosed cc = (ServerConectionClosed) a; String ds = cc.code.getDescription(); }
        if (a instanceof ServerConnectionAlert) { }
        if (a instanceof SearchResultAlert) {
            SearchResultAlert sr = (SearchResultAlert) a;
            List<SearchEntry> res = new ArrayList<SearchEntry>(sr.getResults());
            for (SearchEntry e : res) { Hash eh = e.getHash(); String nm = e.getFileName(); long fs = e.getFileSize(); int so = e.getSources(); int cs = e.getCompleteSources(); int src = e.getSource(); boolean k = (src == SearchEntry.SOURCE_KAD); }
        }
        if (a instanceof TransferResumeDataAlert) {
            TransferResumeDataAlert ra = (TransferResumeDataAlert) a; AddTransferParams atp = ra.trd; int bcount = atp.bytesCount(); atp.put(b); String hs = ra.hash.toString();
        }
        if (a instanceof TransferFinishedAlert) { String hs = ((TransferFinishedAlert) a).hash.toString(); }
        if (a instanceof TransferDiskIOErrorAlert) { TransferDiskIOErrorAlert da = (TransferDiskIOErrorAlert) a; String hs = da.hash.toString(); String d = da.ec.getDescription(); }
        // --- reanudar
        AddTransferParams atp2 = new AddTransferParams(); atp2.get(b);
        atp2.setExternalFileHandler(new DesktopFileHandler(new File(atp2.getFilepath().asString())));
        ses.addTransfer(atp2);
        // --- enlaces y piezas
        EMuleLink el = new EMuleLink(h, 5L, "n", EMuleLink.LinkType.FILE);
        EMuleLink.fromString("ed2k://|server|1.2.3.4|4661|/");
        long ps2 = Constants.PIECE_SIZE;
    }
}
