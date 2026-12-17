package io.github.treadpad;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.MotionEvent;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public final class PadTests extends Instrumentation implements Pad.Actions {
    private int stops, checks;
    private Pad pad;
    public void connect() { stops++; }
    public void mode(int i) {}
    public void wifi() {}
    public void settings() {}
    public void edit() { pad.beginEdit(); }
    public void finish(boolean save) { pad.finishEdit(save); }
    public void rename(int id) { pad.panel.rename(id,"自定义"+id); }

    private void tap(int x,int y) {
        touch(0,x,y);
        touch(1,x,y);
    }

    private void layoutChecks() {
        pad.state=Link.LIVE;
        touch(0,160,244);
        touch(2,160,175);
        check(!pad.command().idle());
        touch(261,160,175,821,27);
        touch(1,160,175);
        check(pad.editing() && pad.command().idle());
        tap(160,94);
        tap(720,94);
        tap(364,94);
        tap(440,94);
        tap(516,94);
        tap(160,244);
        tap(720,244);
        tap(440,148);
        tap(440,188);
        tap(440,238);
        for(int i=0;i<Panel.DEFAULT.length;i++) check(pad.panel.names[i].equals("自定义"+i));
        touch(0,160,94);
        touch(2,710,94);
        touch(1,720,94);
        touch(0,160,244);
        touch(2,710,244);
        touch(1,720,244);
        tap(374,328);
        check(pad.panel.size==0 && pad.panel.swapSticks && pad.panel.swapKeys);
        check(pad.command().idle());
        tap(810,27);
        check(!pad.editing());
        tap(810,27);
        check(pad.editing());
        tap(732,27);
        check(!pad.editing());
        android.content.SharedPreferences store=getTargetContext().getSharedPreferences("test_panel",0);
        pad.panel.save(store);
        pad.panel=new Panel(store);
        check(pad.panel.swapSticks && pad.panel.swapKeys && pad.panel.names[7].equals("自定义7"));
        pad.mode=1;
        touch(0,720,168);
        check(pad.command().throttle<0);
        touch(1,720,168);
        touch(0,720,94);
        check(pad.command().press>0);
        touch(1,720,94);
        tap(824,27);
        tap(640,27);
        check(!pad.panel.swapKeys);
        tap(732,27);
        check(!pad.editing() && pad.panel.swapKeys);
        tap(824,27);
        tap(640,27);
        tap(810,27);
        check(!pad.editing() && !pad.panel.swapKeys && pad.panel.names[1].equals("炮塔俯仰"));
        store.edit().clear().putString("label.1","炮塔旋转").commit();
        check(new Panel(store).names[Panel.ROCKER].equals("炮塔俯仰"));
        store.edit().putString("label.1","自定义升降").commit();
        check(new Panel(store).names[Panel.ROCKER].equals("自定义升降"));
        pad.panel.reversePitch=true;
        pad.panel.copy().save(store);
        pad.panel=new Panel(store);
        check(pad.panel.reversePitch);
        touch(0,650,94);
        check(pad.command().turret==-45);
        touch(2,720,94);
        check(pad.command().idle());
        touch(2,790,94);
        check(pad.command().turret==45);
        touch(1,790,94);
        check(pad.command().idle());
        pad.panel.reversePitch=false;
        check(pad.panel.names[0].equals("飞盘发射") && !pad.panel.brick);
        android.content.SharedPreferences defaults=getTargetContext().getSharedPreferences("test_minit",0);
        defaults.edit().clear().commit();
        Endpoint first=new Endpoint(defaults);
        check(first.type==Endpoint.MINI && first.port==6188 && first.host.equals("192.168.4.1"));
        new Endpoint("192.168.4.1",6188,Endpoint.BRICK).save(defaults.edit());
        check(new Endpoint(defaults).type==Endpoint.BRICK);
        defaults.edit().putInt("protocol",1).commit();
        check(new Endpoint(defaults).type==Endpoint.MINI);
        Endpoint ep=new Endpoint("10.2.3.1",8080,Endpoint.MINI);
        check(ep.reachable(new byte[]{10,2,3,7},24));
        check(!ep.reachable(new byte[]{10,2,1,7},24));
        check(!ep.reachable(new byte[]{10,2,3,1},24));
        try { new Endpoint("8.8.8.8",6188,0); throw new AssertionError(); }
        catch (IllegalArgumentException good) { check(true); }
    }

    @Override public void onCreate(Bundle options) { start(); }

    private void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("check #"+checks);
    }

    private void touch(int action,float... xy) {
        int n=xy.length/2;
        var prop=new MotionEvent.PointerProperties[n];
        var coords=new MotionEvent.PointerCoords[n];
        for (int i=0;i<n;i++) {
            prop[i]=new MotionEvent.PointerProperties();
            prop[i].id=i;
            coords[i]=new MotionEvent.PointerCoords();
            coords[i].x=xy[i*2];
            coords[i].y=xy[i*2+1];
        }
        MotionEvent e=MotionEvent.obtain(0,1,action,n,prop,coords,0,0,1,1,0,0,0,0);
        pad.onTouchEvent(e);
        e.recycle();
    }

    private void render(String name,int width,int height) throws IOException {
        pad.layout(0,0,width,height);
        Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        pad.draw(new Canvas(bitmap));
        try (OutputStream out=getTargetContext().openFileOutput(name+".png",Context.MODE_PRIVATE)) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));
        }
    }

    private void checkSignal() throws IOException {
        check(Pad.Signal.of(false,Link.LIVE,-40)==Pad.Signal.OFFLINE);
        check(Pad.Signal.of(true,Link.OFF,-40)==Pad.Signal.OFFLINE);
        check(Pad.Signal.of(true,Link.STARTING,-60)==Pad.Signal.OFFLINE);
        check(Pad.Signal.of(true,Link.LIVE,-55)==Pad.Signal.EXCELLENT);
        check(Pad.Signal.of(true,Link.LIVE,-56)==Pad.Signal.GOOD);
        check(Pad.Signal.of(true,Link.LIVE,-67)==Pad.Signal.GOOD);
        check(Pad.Signal.of(true,Link.LIVE,-68)==Pad.Signal.WEAK);
        check(Pad.Signal.of(true,Link.LIVE,-78)==Pad.Signal.WEAK);
        check(Pad.Signal.of(true,Link.LIVE,-79)==Pad.Signal.NONE);
        check(Pad.Signal.of(true,Link.LIVE,0)==Pad.Signal.NONE);
        check(Pad.Signal.of(true,Link.LIVE,-127)==Pad.Signal.NONE);
        pad.wifi=true;
        pad.state=Link.LIVE;
        for (int rssi:new int[]{-45,-60,-73,-83}) {
            pad.rssi=rssi;
            render("signal"+rssi,1280,720);
        }
        pad.rssi=0;
        pad.wifi=false;
        pad.state=Link.OFF;
    }

    private void verify() throws Exception {
        pad=new Pad(getTargetContext(),this);
        pad.phone=78;
        checkSignal();
        render("preview",1744,800);
        render("compact",1280,720);
        pad.layout(0,0,880,400);
        check(new String(Drive.ZERO.packet(1),StandardCharsets.US_ASCII).equals("TP1:1:0:0:0:0:86"));
        pad.state=Link.LIVE;
        touch(0,160,155);
        check(pad.command().idle());
        touch(1,160,155);
        touch(0,160,208);
        check(pad.command().idle());
        touch(1,160,208);
        touch(0,160,244);
        touch(2,160,160);
        check(pad.command().throttle==-325);
        touch(261,160,160,720,244);
        touch(2,160,160,795,244);
        check(pad.command().steer<0 && pad.command().throttle<0);
        touch(262,160,160,795,244);
        check(pad.command().steer==0 && pad.command().throttle==-325);
        touch(3,160,160);
        check(pad.command().idle());
        touch(0,160,94);
        check(pad.command().press==0);
        touch(1,160,94);
        pad.state=Link.LIVE;
        pad.auxiliary=true;
        touch(0,160,94);
        check(pad.command().press==150);
        touch(261,160,94,650,94);
        check(pad.command().turret==45);
        touch(517,160,94,650,94,440,332);
        check(pad.command().idle() && stops==1);
        touch(0,516,94);
        check(pad.mode==2);
        touch(0,160,244);
        touch(2,160,160);
        check(pad.command().steer==pad.command().throttle && pad.command().steer<0);
        touch(1,160,160);
        check(pad.command().idle());
        for (int i=-10;i<=10;i++) for (int j=-10;j<=10;j++) {
            Drive d=Drive.mix(1,0,i/10f,j/10f,0,65,false,false,0,0,86);
            check(Math.abs(d.steer)+Math.abs(d.throttle)<=325 && d.packet(1).length<64);
        }
        layoutChecks();
        tenChannels();
        try { Profile.parse("{}"); throw new AssertionError(); } catch (org.json.JSONException expected) {}
        for (String file:getContext().getAssets().list("")) {
            if (!file.endsWith(".json")) continue;
            try (InputStream in=getContext().getAssets().open(file)) {
                byte[] buf=new byte[65536];
                int n=in.read(buf);
                String json=new String(buf,0,n,StandardCharsets.UTF_8);
                Panel layout=Bindings.parse(json);
                check(layout.bind.type[0]==1 && layout.bind.port[1]==1 && layout.bind.port[5]==5);
                check(layout.names[Panel.K1].startsWith("L Shoulder"));
                Profile p=Profile.parse(json);
                check(p.down==Integer.parseInt(file.substring(0,3)));
                check(p.mode==(file.equals("150.json") ? Drive.TRACKS : Drive.SPLIT));
                check(p.up==86 && p.positive==45 && p.negative==-45);
            }
        }
    }

    private void tenChannels() throws Exception {
        pad.panel=new Panel(true);
        pad.state=Link.OFF;
        pad.layout(0,0,880,400);
        check(pad.command().idle());
        touch(0,160,244);
        touch(261,209,195,720,244);
        touch(2,226,178,654,310);
        String axes=new String(pad.command().brick(8),StandardCharsets.US_ASCII);
        check(axes.equals("CB1:8:0:1000:1000:0:-1000:-1000:0"));
        touch(3,160,244);
        for(int i=0;i<4;i++) {
            int x=i%2==0?386:494, y=i<2?165:231;
            touch(0,x,y);
            check(new String(pad.command().brick(9),StandardCharsets.US_ASCII).endsWith(":"+(1<<i)));
            touch(1,x,y);
            check(pad.command().idle());
        }
        pad.panel.bind.type[0]=1;
        tap(242,107);
        check(new String(pad.command().brick(1),StandardCharsets.US_ASCII).startsWith("CB1:1:1000:"));
        pad.reset();
        check(pad.command().idle());
        touch(0,638,107);
        check(new String(pad.command().brick(1),StandardCharsets.US_ASCII).contains(":0:0:0:-1000:"));
        touch(1,638,107);
        check(pad.command().idle());
        tap(820,27);
        tap(386,165);
        check(pad.editing() && pad.panel.names[10].equals("自定义10") && pad.command().idle());
        tap(810,27);
        Panel parsed=Bindings.parse("{'config_name':'Crane','sender':{'channels':["
                +"{'device':'joystick','data':{'channel':'y'}},{'device':'three_way_switch'},"
                +"{'device':'joystick','data':{'channel':'x'}},{},{},{},{'name':'Lift'},{},{},{}]}}");
        check(parsed.bind.port[0]==1 && parsed.bind.port[1]==2 && parsed.bind.port[2]==0);
        check(parsed.bind.type[0]==1 && parsed.names[10].equals("Lift"));
        check(parsed.names[7].equals("Crane"));
        parsed.bind.reverse=1;
        parsed.bind.hidden=1;
        check(new String(parsed.bind.frame(new float[]{1,0,0,0,0,0},3).brick(7),StandardCharsets.US_ASCII)
                .equals("CB1:7:0:-1000:0:0:0:0:2"));
        try { Bindings.parse("{'sender':{'channels':[]}}"); throw new AssertionError(); }
        catch(org.json.JSONException expected) { check(true); }
    }

    private void brickUDP(boolean reply) throws Exception {
        try (DatagramSocket server=new DatagramSocket(0,InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(1750);
            Link link=new Link(getTargetContext(),server.getLocalPort(),new Endpoint("192.168.4.1",6188,Endpoint.BRICK));
            try {
                Drive motion=new Drive(new int[]{300,700,-200,0,0,-400,9});
                link.start();
                boolean moving=false, stopped=false;
                for(int i=0;i<35;i++) {
                    link.update(motion);
                    DatagramPacket pkt=new DatagramPacket(new byte[128],128);
                    server.receive(pkt);
                    String data=new String(pkt.getData(),0,pkt.getLength(),StandardCharsets.US_ASCII);
                    if (!data.startsWith("CB1:")) throw new AssertionError(data);
                    if (data.endsWith(":STOP")) { stopped=true; break; }
                    if (!data.endsWith(":0:0:0:0:0:0:0")) {
                        if (!reply || !data.endsWith(":300:700:-200:0:0:-400:9")) throw new AssertionError(data);
                        moving=true;
                    }
                    if (reply && !moving) {
                        byte[] response=("CB1:"+data.split(":")[1]).getBytes(StandardCharsets.US_ASCII);
                        server.send(new DatagramPacket(response,response.length,pkt.getSocketAddress()));
                    }
                }
                check(stopped && moving==reply && link.state==Link.OFF);
            } finally { link.close(); }
        }
    }

    private void udp(boolean replyEnabled, boolean dropHeartbeat) throws Exception {
        try (DatagramSocket server=new DatagramSocket(0,InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(1800);
            Link link=new Link(getTargetContext(),server.getLocalPort(),
                    new Endpoint("192.168.4.1",6188,Endpoint.MINI));
            try {
                Drive motion=new Drive(-130,-180,45,158,86);
                link.start();
                int moving=0;
                boolean stopped=false;
                for (int i=0;i<36;i++) {
                    if (!dropHeartbeat || moving<3) link.update(motion);
                    DatagramPacket packet=new DatagramPacket(new byte[128],128);
                    server.receive(packet);
                    String data=new String(packet.getData(),0,packet.getLength(),StandardCharsets.US_ASCII);
                    check(data.startsWith("TP1:"));
                    if (data.endsWith(":0:0:0:0:86")) {
                        if (link.state==Link.OFF) { stopped=true; break; }
                    } else {
                        check(replyEnabled && link.state==Link.LIVE && link.auxiliary);
                        check(data.endsWith(":-130:-180:45:158:86"));
                        moving++;
                    }
                    if (replyEnabled && (moving<3 || dropHeartbeat)) {
                        byte[] reply=("TP1:"+data.split(":")[1]+":-1:1").getBytes(StandardCharsets.US_ASCII);
                        server.send(new DatagramPacket(reply,reply.length,packet.getSocketAddress()));
                    }
                }
                check(stopped && link.state==Link.OFF);
                check(replyEnabled ? moving>=3 : moving==0 && link.notice.contains("车端未响应"));
            } finally { link.close(); }
        }
    }

    @Override public void onStart() {
        Bundle result=new Bundle();
        runOnMainSync(()->{
            try { verify(); result.putString("report","PASS "+checks); }
            catch(Throwable t) { result.putString("report",android.util.Log.getStackTraceString(t)); }
        });
        if (result.getString("report").startsWith("PASS")) {
            try { udp(true,false); udp(true,true); udp(false,false); brickUDP(true); brickUDP(false); result.putString("report","PASS "+checks); }
            catch(Throwable t) { result.putString("report",android.util.Log.getStackTraceString(t)); }
        }
        finish(result.getString("report").startsWith("PASS") ? -1 : 1,result);
    }
}
