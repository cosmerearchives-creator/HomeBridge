package com.cosmerearchives.homebridge;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;
import org.json.JSONObject;
import static com.cosmerearchives.homebridge.HomeBridgeProtocol.*;

final class PairedDrive implements FileSource {
    record Device(String address, String name, String pin) {}
    interface Approval { boolean confirm(String name, String code) throws Exception; }
    private static final int PORT = 45871;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Device device;
    private final SSLContext tls;
    private Map<String,String> roots = Map.of();
    private Set<String> writable = Set.of();

    static List<Device> discover() throws Exception {
        byte[] random = new byte[16];
        RANDOM.nextBytes(random);
        String nonce = hex(random);
        byte[] query = ("HB1:" + nonce).getBytes(StandardCharsets.US_ASCII);
        Map<String,Device> found = new LinkedHashMap<>();
        try (var socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.send(new DatagramPacket(query, query.length, InetAddress.getByName("255.255.255.255"), PORT));
            long deadline = android.os.SystemClock.elapsedRealtime() + 3000;
            while (found.size() < 64 && android.os.SystemClock.elapsedRealtime() < deadline) {
                socket.setSoTimeout((int)Math.max(1, deadline - android.os.SystemClock.elapsedRealtime()));
                var packet = new DatagramPacket(new byte[1024], 1024);
                try { socket.receive(packet); } catch (SocketTimeoutException ex) { break; }
                if (!(packet.getAddress() instanceof Inet4Address) || !packet.getAddress().isSiteLocalAddress()) continue;
                try {
                    var json = new JSONObject(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
                    if (json.getInt("Version") != 1 || !nonce.equals(json.getString("Nonce"))) continue;
                    String name = json.getString("Name"), pin = json.getString("Fingerprint");
                    if (name.isBlank() || name.length() > 80 || !pin.matches("[A-Fa-f0-9]{64}")) continue;
                    String address = packet.getAddress().getHostAddress();
                    found.put(address, new Device(address, name, pin.toUpperCase(Locale.ROOT)));
                } catch (org.json.JSONException ignored) {}
            }
        }
        return new ArrayList<>(found.values());
    }

    PairedDrive(Device device, boolean legacy) throws Exception {
        this(device, new KeyManager[]{PhoneIdentity.load(legacy)});
    }

    static final class PinMismatch extends java.security.cert.CertificateException {}

    // Package-local seam for JVM protocol tests; the app always uses AndroidKeyStore.
    PairedDrive(Device device, KeyManager[] managers) throws Exception {
        this.device = device;
        tls = SSLContext.getInstance("TLSv1.2");
        tls.init(managers, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws java.security.cert.CertificateException {
                throw new java.security.cert.CertificateException("Unexpected client certificate.");
            }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws java.security.cert.CertificateException {
                if (chain == null || chain.length == 0) throw new java.security.cert.CertificateException("Missing peer certificate.");
                chain[0].checkValidity();
                try {
                    if (!device.pin().equals(hex(hash(chain[0].getEncoded()))))
                        throw new PinMismatch();
                } catch (NoSuchAlgorithmException e) { throw new java.security.cert.CertificateException(e); }
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, RANDOM);
    }

    static String connectionProblem(Exception failure) {
        if (failure instanceof PairingRefused) return failure.getMessage();
        Throwable cause = failure;
        for (int i = 0; i < 12 && cause != null; i++, cause = cause.getCause()) {
            if (cause instanceof PinMismatch)
                return "The PC certificate differs from its discovery reply. Connection blocked. Rediscover the PC.";
            if (cause instanceof java.security.cert.CertificateExpiredException)
                return "The PC certificate has expired. Check the dates on both devices.";
            if (cause instanceof java.security.cert.CertificateNotYetValidException)
                return "The PC certificate is not valid yet. Check the dates on both devices.";
            if (cause instanceof SocketTimeoutException || cause instanceof java.util.concurrent.TimeoutException)
                return "Connection timed out. Try again and check both screens.";
            if (cause instanceof InvalidKeyException || cause instanceof KeyStoreException
                || cause instanceof SignatureException || cause instanceof ProviderException)
                return "Android could not use its pairing key (" + cause.getClass().getSimpleName() + "). Restart the phone and retry.";
            if (cause instanceof ConnectException)
                return "PC unreachable. Open HomeBridge on the PC and check Devices → Diagnose.";
        }
        if (failure instanceof SSLException)
            return "Secure connection failed (" + failure.getClass().getSimpleName()
                + "). Check the Windows HomeBridge version and retry.";
        return "Could not open shared files (" + failure.getClass().getSimpleName()
            + "). Check that HomeBridge is running on the same network.";
    }

    private SSLSocket connect() throws Exception {
        InetAddress address = InetAddress.getByName(device.address());
        if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) throw new IOException("Choose a local PC.");
        return handshake(address, PORT);
    }

    SSLSocket handshake(InetAddress address, int port) throws Exception {
        var socket = (SSLSocket)tls.getSocketFactory().createSocket();
        try {
            socket.setSoTimeout(15000);
            socket.connect(new InetSocketAddress(address, port), 5000);
            socket.startHandshake();
            var certificates = socket.getSession().getLocalCertificates();
            if (certificates == null || certificates.length == 0)
                throw new InvalidKeyException("No phone certificate selected.");
            return socket;
        } catch (Exception ex) { socket.close(); throw ex; }
    }

    static final class PairingRefused extends IOException {
        PairingRefused(String message) { super(message); }
    }

    boolean stillPaired() throws Exception {
        try (var socket = connect()) {
            send(new DataOutputStream(socket.getOutputStream()), new JSONObject().put("Operation", "ping"));
            return receive(new DataInputStream(socket.getInputStream())).getBoolean("Success");
        }
    }

    void pair(Approval approval) throws Exception { pair("HomeBridge Android", approval); }

    void pair(String deviceName, Approval approval) throws Exception {
        try (var socket = connect()) {
            var input = new DataInputStream(socket.getInputStream());
            var output = new DataOutputStream(socket.getOutputStream());
            byte[] nonce = new byte[32];
            RANDOM.nextBytes(nonce);
            send(output, new JSONObject().put("Operation", "pair-nearby-v1")
                .put("Name", deviceName).put("Token", hex(hash(nonce))));
            var challenge = receive(input);
            if (!challenge.has("Commitment")) throw new PairingRefused("Pairing unavailable. Wait 15 seconds and retry, or choose Devices → Allow pairing on an older or paused PC.");
            send(output, new JSONObject().put("Nonce", hex(nonce)));
            byte[] remote = unhex(receive(input).getString("Nonce"));
            if (!MessageDigest.isEqual(hash(remote), unhex(challenge.getString("Commitment")))) throw new IOException("The pairing challenge changed.");
            String own = hex(hash(socket.getSession().getLocalCertificates()[0].getEncoded()));
            String code = comparisonCode(device.pin(), own, nonce, remote);
            socket.setSoTimeout(120000);
            boolean allowed = approval.confirm(challenge.getString("Name"), code);
            send(output, new JSONObject().put("Approved", allowed));
            if (!allowed || !receive(input).getBoolean("Success")) throw new PairingRefused("Pairing declined or canceled. Both devices must approve the same code.");
        }
    }

    private JSONObject request(List<String> path) throws Exception {
        String root = roots.get(path.get(0));
        if (root == null) throw new IOException("Refresh the list of shares.");
        return new JSONObject().put("Share",root).put("Path",String.join("/",path.subList(1,path.size())));
    }

    @Override public List<NetworkDrive.Entry> browse(List<String> path) throws Exception {
        try (var socket = connect()) {
            var input = new DataInputStream(socket.getInputStream());
            var output = new DataOutputStream(socket.getOutputStream());
            send(output, new JSONObject().put("Operation", path.isEmpty() ? "files-roots" : "files-list"));
            if (!path.isEmpty()) send(output,request(path));
            var reply = receive(input);
            int count = reply.getInt("Count");
            if (!reply.getBoolean("Ok") || count < 0 || count > 2000) throw new IOException("Could not list shares.");
            var result = new ArrayList<NetworkDrive.Entry>();
            var shares = new HashMap<String,String>();
            var uploads = new HashSet<String>();
            for (int i=0;i<count;i++) {
                var entry = receive(input);
                String name = entry.getString("Name");
                if (path.isEmpty()) {
                    String label = name;
                    for (int n=2; shares.containsKey(label); n++) label = name + " (" + n + ")";
                    name = label;
                    shares.put(name,entry.getString("Share"));
                    if (entry.optBoolean("Upload")) uploads.add(name);
                }
                result.add(new NetworkDrive.Entry(name,entry.getBoolean("Folder")));
            }
            if (path.isEmpty()) { roots = shares; writable = uploads; }
            return result;
        }
    }

    @Override public long copy(List<String> path, OutputStream destination, java.util.function.LongConsumer progress) throws Exception {
        try (var socket = connect()) {
            var input = new DataInputStream(socket.getInputStream());
            var output = new DataOutputStream(socket.getOutputStream());
            send(output,new JSONObject().put("Operation","files-get"));
            send(output,request(path));
            var reply = receive(input);
            long length = reply.getLong("Size");
            if (!reply.getBoolean("Ok") || length < 0 || length > 10L * 1024 * 1024 * 1024) throw new IOException("Invalid file response.");
            var buffer = new byte[65536];
            for (long done=0;done<length;) {
                int count = (int)Math.min(buffer.length,length-done);
                input.readFully(buffer,0,count);
                destination.write(buffer,0,count);
                done += count;
                progress.accept(done);
            }
            return length;
        }
    }

    private volatile SSLSocket activeOffer;
    private volatile boolean closed;
    void cancelOffer() {
        closed = true;
        var socket = activeOffer;
        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
    }

    void offer(List<FileOffer.Item> items, java.util.function.IntConsumer saved) throws Exception {
        try (var socket = connect()) {
            activeOffer = socket;
            if (closed) throw new InterruptedIOException();
            socket.setSoTimeout(140000);
            FileOffer.sendBatch(new DataInputStream(socket.getInputStream()),
                new DataOutputStream(socket.getOutputStream()), items, saved);
        } finally { activeOffer = null; }
    }

    boolean acceptsUploads(List<String> path) { return !path.isEmpty() && writable.contains(path.get(0)); }

    void upload(List<String> folder, String name, InputStream source, long size, java.util.function.LongConsumer progress) throws Exception {
        if (!acceptsUploads(folder) || size < 0 || size > 10L * 1024 * 1024 * 1024)
            throw new IOException("Choose an approved upload folder and a file with a known size of at most 10 GiB.");
        if (name.isBlank() || name.equals(".") || name.equals("..") || name.contains("/") || name.indexOf(92) >= 0)
            throw new IOException("Invalid file name.");
        var path = new ArrayList<>(folder);
        path.add(name);
        try (var socket = connect()) {
            var input = new DataInputStream(socket.getInputStream());
            var output = new DataOutputStream(socket.getOutputStream());
            send(output, new JSONObject().put("Operation", "files-put"));
            send(output, request(path).put("Size",size));
            if (!receive(input).getBoolean("Ok")) throw new IOException("Upload refused.");
            var buffer = new byte[65536];
            long done = 0;
            while (done < size) {
                int count = source.read(buffer,0,(int)Math.min(buffer.length,size-done));
                if (count < 0) throw new EOFException("Source file ended early.");
                output.write(buffer,0,count);
                done += count;
                progress.accept(done);
            }
            output.flush();
            if (!receive(input).getBoolean("Ok")) throw new IOException("Upload did not complete.");
        }
    }

    @Override public void close() {}
}
