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
