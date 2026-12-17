package io.github.treadpad;

import android.net.*;
import android.net.wifi.WifiInfo;
import android.os.SystemClock;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

final class Link {
    static final int OFF=0, STARTING=1, BASIC=2, LIVE=3;
    private volatile Endpoint endpoint;
    private final ConnectivityManager cm;
    private final android.net.wifi.WifiManager legacyWifi;
    private final int loopbackPort;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    volatile int state, rssi;
    volatile boolean auxiliary, wifi;
    volatile String notice="";
    private volatile long pulse;
    private volatile Drive command=Drive.ZERO;
    private int taps;
    private Network network;
    private DatagramSocket socket;
    private boolean brick;
    private int seq, warm, acknowledged;
    private long lastAck, checkAt, lastSend;
    private final byte[] buffer = new byte[64];

    Link(android.content.Context context) {
        this(context,0,new Endpoint(context.getSharedPreferences("pad",0)));
    }

    // Instrumentation can exercise real UDP without connecting to any vehicle.
    Link(android.content.Context context, int loopbackPort, Endpoint endpoint) {
        this.endpoint=endpoint;
        this.loopbackPort=loopbackPort;
        cm=context.getSystemService(ConnectivityManager.class);
        legacyWifi=context.getSystemService(android.net.wifi.WifiManager.class);
        worker.scheduleWithFixedDelay(this::tick, 0, 45, TimeUnit.MILLISECONDS);
    }

    // UI thread owns input. Even a stationary held stick needs a live UI heartbeat.
    synchronized void update(Drive motion) {
        if (state==LIVE && endpoint.type==Endpoint.BRICK) taps|=motion.keys() & ~command.keys();
        command=state >= BASIC ? motion : Drive.ZERO;
        pulse=SystemClock.elapsedRealtime();
    }

    void configure(Endpoint target) {
        if (state!=OFF) stop();
        endpoint=target;
        wifi=false;
        worker.execute(()->checkAt=0);
    }

    void start() {
        if (state!=OFF) return;
        taps=0;
        notice="";
        update(Drive.ZERO);
        state=STARTING;
    }

    synchronized void stop() {
        state=OFF;
        taps=0;
        command=Drive.ZERO;
        if (!worker.isShutdown()) worker.execute(this::disconnect);
    }

    void close() {
        stop();
        worker.shutdown();
    }

    private Network find() {
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            LinkProperties lp=cm.getLinkProperties(n);
            if (caps==null || lp==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            for (LinkAddress a : lp.getLinkAddresses()) {
                byte[] ip=a.getAddress().getAddress();
                if (!endpoint.reachable(ip,a.getPrefixLength())) continue;
                int signal;
                if (android.os.Build.VERSION.SDK_INT>=31) {
                    signal=caps.getTransportInfo() instanceof WifiInfo w ? w.getRssi() : caps.getSignalStrength();
                } else {
                    WifiInfo info=legacyWifi.getConnectionInfo();
                    signal=info==null ? 0 : info.getRssi();
                }
                rssi=signal<0 && signal>-127 ? signal : 0;
                return n;
            }
        }
        rssi=0;
        return null;
    }

    private void tick() {
        try {
            long now=SystemClock.elapsedRealtime();
            if (now>=checkAt || (state==STARTING && socket==null)) {
                Network candidate=loopbackPort==0 ? find() : null;
                wifi=candidate!=null || loopbackPort!=0;
                checkAt=now+(state==OFF ? 750 : 220);
                if (state!=OFF && (!wifi || network!=null && !network.equals(candidate)))
                    throw new IOException("Wi-Fi changed");
                if (state==STARTING && socket==null && wifi) {
                    network=candidate;
                    socket=new DatagramSocket();
                    if (loopbackPort!=0) {
                        socket.connect(InetAddress.getLoopbackAddress(),loopbackPort);
                    } else {
                        network.bindSocket(socket);
                        Endpoint target=endpoint;
                        socket.connect(InetAddress.getByAddress(target.address),target.port);
                    }
                    brick=endpoint.type==Endpoint.BRICK;
                    socket.setSoTimeout(2);
                    warm=seq=acknowledged=0;
                    lastSend=now;
                }
            }
            if (state==OFF || socket==null) return;
            if (now-pulse>240 || now-lastSend>250) throw new IOException("Stale input");
            lastSend=now;
            if (brick || endpoint.type==Endpoint.AUTO && state!=BASIC) receive(now);
            if (brick) {
                // A ten-channel session must never silently fall back to a vehicle protocol.
                if (state==STARTING) {
                    if (++warm>18) throw new IOException("No CB1 receiver");
                    send(Drive.ZERO.brick(++seq));
                    synchronized (this) {
                        if (state==STARTING && acknowledged>=2 && warm>=5) state=LIVE;
                    }
                } else if (state==LIVE) {
                    if (now-lastAck>300) throw new IOException("Missing CB1 reply");
                    byte[] frame;
                    synchronized (this) {
                        if (state!=LIVE) return;
                        frame=command.brick(++seq,taps);
                        taps=0;
                    }
                    send(frame);
                }
                return;
            }
            if (state==STARTING) {
                // Both endpoints accept ordinary V7RC neutral. A TP1 neutral probe
                // cannot be interpreted as motion by a legacy receiver.
                if (endpoint.type!=Endpoint.AUTO || warm<3 || warm>=7 && acknowledged==0) send(Drive.ZERO.packet(-1));
                else send(Drive.ZERO.packet(++seq));
                synchronized (this) {
                    if (++warm>=(endpoint.type==Endpoint.AUTO ? 11:5) && state==STARTING) {
                        if (endpoint.type==Endpoint.FOUR) auxiliary=true;
                        state=acknowledged>0 ? LIVE : BASIC;
                    }
                }
            } else if (state==LIVE) {
                if (now-lastAck>300) throw new IOException("Lost telemetry");
                send(command.packet(++seq));
            } else if (state==BASIC) {
                send(endpoint.type==Endpoint.FOUR ? command.fourChannels() : command.packet(-1));
            }
        } catch (IOException | RuntimeException e) {
            notice=brick && state==STARTING ? "十通道接收端未响应" : "通信中断，请重新连接";
            state=OFF;
            disconnect();
        }
    }

    private void receive(long now) throws IOException {
        for (int i=0;i<4;i++) {
            DatagramPacket reply=new DatagramPacket(buffer,buffer.length);
            try { socket.receive(reply); } catch (SocketTimeoutException done) { break; }
            String[] p=new String(buffer,0,reply.getLength(),StandardCharsets.US_ASCII).split(":");
            if (brick ? p.length!=2 || !"CB1".equals(p[0]) : p.length!=4 || !"TP1".equals(p[0])) continue;
            try {
                int id=Integer.parseInt(p[1]);
                if (id<=acknowledged || id>seq || seq-id>5) continue;
                if (!brick) {
                    if (!"0".equals(p[3]) && !"1".equals(p[3])) continue;
                    auxiliary="1".equals(p[3]);
                }
                acknowledged=id;
                lastAck=now;
            } catch (NumberFormatException ignored) { }
        }
    }

    private void send(byte[] data) throws IOException {
        socket.send(new DatagramPacket(data,data.length));
    }

    private void disconnect() {
        if (socket!=null) {
            try {
                for (int i=0;i<3;i++) send(brick
                        ? ("CB1:"+(++seq)+":STOP").getBytes(StandardCharsets.US_ASCII)
                        : Drive.ZERO.packet(acknowledged>0 ? ++seq : -1));
            } catch (IOException | RuntimeException ignored) { }
            socket.close();
        }
        socket=null;
        network=null;
        auxiliary=false;
        brick=false;
    }
}
