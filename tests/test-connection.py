"""Run extracted Java receiver validation and UDP responder on loopback only."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
phone = (root / 'phone-app/src/com/ysk/hackuracast/MainActivity.java').read_text()
car = (root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/MirrorReceiver.java').read_text()
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
service = (root / 'phone-app/src/com/ysk/hackuracast/CastService.java').read_text()
subnet = service[service.index('    private static boolean sameSubnet'):service.index('    // Some Wi-Fi Direct')]
code = """
import java.io.*;
import java.net.*;
class Check {
    volatile DatagramSocket discoverySocket;
    volatile boolean stopping;
    static String TAG = "";
    static class Log {
        static void i(String tag, String msg) {}
        static void w(String tag, String msg) { throw new AssertionError(msg); }
    }
    static class SystemClock { static void sleep(int n) {} }
    String pickIpMatchingSender(InetAddress addr) {return "192.168.1.30";}
""" + subnet + car[car.index('    public static final int PORT'):car.index('    public static final int MAGIC')] + phone[phone.index('    private static boolean validReceiver'):phone.index('    private String discoverReceiver')] + car[car.index('    private void discoveryLoop'):car.index('    private void acceptLoop')].replace('new InetSocketAddress(DISCOVERY_PORT)', 'new InetSocketAddress("127.0.0.1", 0)') + """
    public static void main(String[] args) throws Exception {
        for (String ip: new String[]{"192.168.49.1","192.168.1.30","10.0.0.1","172.18.0.54"})
            if (!validReceiver(ip)) throw new AssertionError(ip);
        for (String ip: new String[]{"","1.2.3.","1.2.3","1.2.3.4.5","127.0.0.1","0.0.0.0","224.0.0.1","1.2.3.256","1.2.03.4","1.2.3.a","::1"})
            if (validReceiver(ip)) throw new AssertionError(ip);
        InetAddress local = InetAddress.getByName("192.168.1.214");
        for (String row: new String[]{"192.168.49.1 16 true","192.168.49.1 24 false",
                "192.168.1.1 25 false","192.168.1.135 25 true","192.168.1.214 24 false",
                "192.168.1.215 31 true","192.168.1.215 32 false","192.168.0.1 23 true",
                "10.0.0.1 0 false","::1 16 false"}) {
            String[] args1 = row.split(" ");
            if (sameSubnet(local, InetAddress.getByName(args1[0]), Integer.parseInt(args1[1]))
                    != Boolean.parseBoolean(args1[2])) throw new AssertionError(row);
        }
        System.out.println("10 network prefix cases OK");
        Check c = new Check();
        Thread t = new Thread(c::discoveryLoop);
        t.setDaemon(true);
        t.start();
        for(int i=0; i<100 && c.discoverySocket==null; i++) Thread.sleep(10);
        try (DatagramSocket socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            socket.setSoTimeout(1000);
            byte[] query = "HKMR_DISCOVER".getBytes("UTF-8");
            socket.send(new DatagramPacket(query, query.length, c.discoverySocket.getLocalSocketAddress()));
            DatagramPacket result = new DatagramPacket(new byte[256],256);
            socket.receive(result);
            String payload = new String(result.getData(),0,result.getLength(),"UTF-8");
            if (!"HKMR_HERE|192.168.1.30|5299|AcuraRDX".equals(payload)) throw new AssertionError(payload);
            System.out.println("15 IPv4 cases + loopback discovery OK");
        } finally {
            c.stopping=true;
            c.discoverySocket.close();
            t.join(1000);
            if (t.isAlive()) throw new AssertionError("UDP teardown");
        }
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    src = Path(tmp) / 'Check.java'
    src.write_text(code)
    subprocess.run([jdk / 'java', src], check=True, timeout=10)

# Exercise the real route selection with Android networking and sockets replaced by local fixtures.
guide = (root / 'phone-app/src/com/ysk/hackuracast/ConnectionGuide.java').read_text()
connect = service[service.index('    static Socket connectOverLocalWifi(Context'):service.index('    // Some Wi-Fi Direct')]
routes = """
import java.io.*;
import java.net.*;
class Routes {
    static class Context {
        static final String CONNECTIVITY_SERVICE="net";
        Object getSystemService(String key){return new ConnectivityManager();}
    }
    static InetAddress wifi, direct;
    static boolean vpn;
    static InetAddress findLocalIpv4ForPrefix(InetAddress target){
        return sameSubnet(direct,target,24) ? direct : null;
    }
    static class ConnectivityManager {
        Network[] getAllNetworks(){return wifi==null?new Network[0]:new Network[]{new Network()};}
        NetworkCapabilities getNetworkCapabilities(Network n){return new NetworkCapabilities();}
        LinkProperties getLinkProperties(Network n){return new LinkProperties();}
    }
    static class NetworkCapabilities {
        static final int TRANSPORT_VPN=1, TRANSPORT_WIFI=2;
        boolean hasTransport(int t){return t==TRANSPORT_WIFI || vpn;}
    }
    static class LinkProperties {
        String getInterfaceName(){return "wlan0";}
        LinkAddress[] getLinkAddresses(){return new LinkAddress[]{new LinkAddress()};}
    }
    static class LinkAddress {
        InetAddress getAddress(){return wifi;}
        int getPrefixLength(){return 24;}
    }
    static class Network { void bindSocket(Socket s){s.source=wifi;} }
    static class Socket {
        InetAddress source;
        void setTcpNoDelay(boolean on){}
        void bind(InetSocketAddress local){source=local.getAddress();}
        void connect(InetSocketAddress dest,int timeout) throws IOException {
            if(source==null || dest.getPort()!=5299)throw new AssertionError("unexpected route");
        }
    }
    static void closeQuietly(Socket s){}
""" + connect + """
    static void check(String network,String local,String receiver,String expected) throws Exception {
        wifi=network==null?null:InetAddress.getByName(network);
        direct=local==null?null:InetAddress.getByName(local);
        try {
            Socket s=connectOverLocalWifi(new Context(), receiver,5299);
            if(!s.source.getHostAddress().equals(expected))throw new AssertionError(receiver);
        } catch(IOException e){if(expected!=null)throw e;}
    }
    public static void main(String[] args) throws Exception {
        check(null,null,"192.168.49.1",null); // Bluetooth only
        check(null,"192.168.49.4","192.168.49.1","192.168.49.4"); // Wi-Fi Direct
        check("10.0.0.70",null,"10.0.0.12","10.0.0.70"); // shared Wi-Fi
        check(null,"10.232.235.1","10.232.235.24","10.232.235.1"); // phone hotspot
        check("10.0.0.70","10.232.235.1","10.232.235.24","10.232.235.1"); // dongle + hotspot
        check(null,"10.0.0.70","10.232.235.24",null); // stale IP
        vpn=true;
        check("10.0.0.70",null,"10.0.0.12",null); // VPN interface excluded
        if(!ConnectionGuide.BUILT_IN.steps.contains("Hotspot OFF")
            || !ConnectionGuide.DONGLE.steps.contains("Hotspot ON")
            || !ConnectionGuide.USB.steps.contains("Hotspot ON")
            || ConnectionGuide.values().length != 4
            || !ConnectionGuide.AUTO.failure(true,false,true).contains("VPN")
            || ConnectionGuide.AUTO.failure(false,true,false).contains("VPN")) throw new AssertionError();
        java.util.Set<String> hints=new java.util.HashSet<>();
        for(ConnectionGuide g: ConnectionGuide.values())
            if(!hints.add(g.failure(true,true,false))) throw new AssertionError(g);
        if(!ConnectionGuide.BUILT_IN.failure(true,true,false).contains("hotspot off"))
            throw new AssertionError("wrong hotspot advice");
        System.out.println("7 simulated network routes and guidance OK");
    }
}
""" + guide[guide.index('enum ConnectionGuide'):]
with tempfile.TemporaryDirectory() as tmp:
    src = Path(tmp) / 'Routes.java'
    src.write_text(routes)
    subprocess.run([jdk / 'java', src], check=True, timeout=10)
