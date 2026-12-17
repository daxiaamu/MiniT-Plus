package io.github.treadpad;

import android.content.SharedPreferences;

/** Numeric LAN address only. No DNS queries or mobile-data fallback. */
final class Endpoint {
    static final int MINI=0, BRICK=1;
    static final String[] OPTIONS={"Mini T 车端增强模块","十通道桥接（实验性）"};
    final int type,port;
    final String host;
    final byte[] address=new byte[4];

    // Preserve the stored IDs used by 0.4.0. Old single-direction modes migrate to Mini T.
    Endpoint(SharedPreferences p) {
        this(p.getString("host","192.168.4.1"),p.getInt("port",6188),p.getInt("protocol",2)==3 ? BRICK : MINI);
    }

    Endpoint(String host,int port,int type) {
        if (!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || type<0 || type>=OPTIONS.length
                || port<1 || port>65535) throw new IllegalArgumentException();
        String[] fields=host.split("\\.");
        for (int i=0;i<4;i++) {
            int value=Integer.parseInt(fields[i]);
            if (value>255 || !Integer.toString(value).equals(fields[i])) throw new IllegalArgumentException();
            address[i]=(byte)value;
        }
        int a=address[0]&255,b=address[1]&255;
        if (!(a==10 || a==172 && b>=16 && b<=31 || a==192 && b==168))
            throw new IllegalArgumentException();
        this.host=host;
        this.port=port;
        this.type=type;
    }

    private static int number(byte[] ip) {
        return (ip[0]&255)<<24 | (ip[1]&255)<<16 | (ip[2]&255)<<8 | (ip[3]&255);
    }

    boolean reachable(byte[] local,int prefix) {
        if (local.length!=4 || prefix<=0 || prefix>30) return false;
        int mask=-1<<(32-prefix),target=number(address),source=number(local);
        return target!=source && (target&mask)==(source&mask)
                && (target&~mask)!=0 && (target&~mask)!=~mask;
    }

    void save(SharedPreferences.Editor editor) {
        editor.putString("host",host).putInt("port",port).putInt("protocol",type==BRICK ? 3 : 2).apply();
    }
}
