package dev.arkadaslan;

import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Küçük bir UPnP IGD istemcisi. Minecraft sınıflarına bağlı değildir. */
public final class Upnp {
    private static final String DESCRIPTION = "ArkadasLAN";

    private final URL control;
    private final String service;
    private final String localIp;

    private Upnp(URL control, String service, String localIp) {
        this.control = control;
        this.service = service;
        this.localIp = localIp;
    }

    public static Upnp discover() throws IOException {
        InetSocketAddress multicast = new InetSocketAddress("239.255.255.250", 1900);
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!nic.isUp() || nic.isLoopback()) continue;
            for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                if (!(address instanceof Inet4Address)) continue;
                try {
                    Upnp found = search(address, multicast);
                    if (found != null) return found;
                } catch (IOException ignored) {
                    // Bu ağ kartında yönlendirici yok, sıradakini dene.
                }
            }
        }
        throw new IOException("UPnP destekleyen yönlendirici bulunamadı");
    }

    static Upnp search(InetAddress bind, InetSocketAddress target) throws IOException {
        String request = "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n";
        byte[] data = request.getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(bind, 0))) {
            socket.setSoTimeout(2500);
            socket.send(new DatagramPacket(data, data.length, target));
            long end = System.currentTimeMillis() + 4000;
            byte[] buffer = new byte[2048];
            while (System.currentTimeMillis() < end) {
                DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(reply);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String text = new String(buffer, 0, reply.getLength(), StandardCharsets.US_ASCII);
                for (String line : text.split("\r\n")) {
                    if (!line.regionMatches(true, 0, "location:", 0, 9)) continue;
                    try {
                        return fromDescription(URI.create(line.substring(9).trim()).toURL());
                    } catch (Exception ignored) {
                        // Geçersiz yanıt, diğerlerini bekle.
                    }
                }
            }
        }
        return null;
    }

    private static Upnp fromDescription(URL location) throws Exception {
        HttpURLConnection connection = open(location);
        Document document;
        try (InputStream in = connection.getInputStream()) {
            document = parse(in);
        }
        NodeList services = document.getElementsByTagName("service");
        for (int i = 0; i < services.getLength(); i++) {
            Element element = (Element) services.item(i);
            String type = text(element, "serviceType");
            if (type == null || !(type.contains(":WANIPConnection:") || type.contains(":WANPPPConnection:"))) continue;
            URL control = location.toURI().resolve(text(element, "controlURL")).toURL();
            try (Socket socket = new Socket()) {
                int port = control.getPort() == -1 ? 80 : control.getPort();
                socket.connect(new InetSocketAddress(control.getHost(), port), 3000);
                return new Upnp(control, type, socket.getLocalAddress().getHostAddress());
            }
        }
        throw new IOException("Yönlendiricide port açma hizmeti yok");
    }

    public void addMapping(int port) throws IOException {
        call("AddPortMapping", "<NewRemoteHost></NewRemoteHost>"
                + "<NewExternalPort>" + port + "</NewExternalPort>"
                + "<NewProtocol>TCP</NewProtocol>"
                + "<NewInternalPort>" + port + "</NewInternalPort>"
                + "<NewInternalClient>" + localIp + "</NewInternalClient>"
                + "<NewEnabled>1</NewEnabled>"
                + "<NewPortMappingDescription>" + DESCRIPTION + "</NewPortMappingDescription>"
                + "<NewLeaseDuration>0</NewLeaseDuration>");
    }

    public void removeMapping(int port) throws IOException {
        call("DeletePortMapping", "<NewRemoteHost></NewRemoteHost>"
                + "<NewExternalPort>" + port + "</NewExternalPort>"
                + "<NewProtocol>TCP</NewProtocol>");
    }

    public String externalIp() throws IOException {
        Document document = call("GetExternalIPAddress", "");
        String ip = text(document.getDocumentElement(), "NewExternalIPAddress");
        return ip == null ? "" : ip.trim();
    }

    private Document call(String action, String arguments) throws IOException {
        String body = "<?xml version=\"1.0\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + service + "\">" + arguments + "</u:" + action + ">"
                + "</s:Body></s:Envelope>";
        HttpURLConnection connection = open(control);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
        connection.setRequestProperty("SOAPAction", "\"" + service + "#" + action + "\"");
        connection.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        int status = connection.getResponseCode();
        if (status != 200) throw new IOException(action + " reddedildi (HTTP " + status + ")");
        try (InputStream in = connection.getInputStream()) {
            return parse(in);
        } catch (Exception e) {
            throw new IOException(action + " yanıtı okunamadı", e);
        }
    }

    private static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        return connection;
    }

    private static Document parse(InputStream in) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(in);
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent().trim();
    }

    /** Adres internetten doğrudan erişilemeyen bir aralıkta mı (CGNAT, ev ağı vb.). */
    public static boolean isPrivate(String ip) {
        String[] parts = ip.split("\\.");
        if (parts.length != 4) return true;
        int a, b;
        try {
            a = Integer.parseInt(parts[0]);
            b = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return true;
        }
        return a == 0 || a == 10 || a == 127
                || (a == 100 && b >= 64 && b <= 127)
                || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168);
    }
}
