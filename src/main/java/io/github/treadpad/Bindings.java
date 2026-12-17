package io.github.treadpad;

import android.content.SharedPreferences;
import org.json.*;

/** Map screen axes to the six physical sockets, independently of actuators. */
final class Bindings {
    static final String[] PORTS={"L1","L2","L3","R1","R2","R3"};
    static final String[] SLOTS={"左肩","左摇杆横轴","左摇杆纵轴","右肩","右摇杆横轴","右摇杆纵轴"};
    static final String[] TYPES={"回中滑杆","三档开关","保持滑杆"};
    final int[] port={0,1,2,3,4,5};
    final int[] type={0,0};
    int reverse,hidden;

    void route(int slot,int index) {
        if (index<0 || index>=6) return;
        for (int i=0;i<6;i++) if (port[i]==index) {
            port[i]=port[slot];
            port[slot]=index;
            break;
        }
    }

    void read(SharedPreferences prefs) {
        for (int i=0;i<6;i++) route(i,prefs.getInt("port."+i,i));
        for (int i=0;i<2;i++) type[i]=Math.max(0,Math.min(2,prefs.getInt("type."+i,0)));
        reverse=prefs.getInt("reverse",0);
        hidden=prefs.getInt("hidden",0);
    }

    void write(SharedPreferences.Editor e) {
        for (int i=0;i<6;i++) e.putInt("port."+i,port[i]);
        for (int i=0;i<2;i++) e.putInt("type."+i,type[i]);
        e.putInt("reverse",reverse).putInt("hidden",hidden);
    }

    void copyFrom(Bindings source) {
        System.arraycopy(source.port,0,port,0,6);
        System.arraycopy(source.type,0,type,0,2);
        reverse=source.reverse;
        hidden=source.hidden;
    }

    Drive frame(float[] axes,int mask) {
        int[] values=new int[7];
        for (int i=0;i<6;i++) {
            int raw=Math.round(Math.max(-1,Math.min(1,axes[i]))*1000);
            values[port[i]]=(reverse&(1<<i))==0?raw:-raw;
        }
        values[6]=mask & ~hidden & 15;
        return new Drive(values);
    }

    // Only import transmitter metadata. Actuator mappings remain on each receiver.
    static Panel parse(String text) throws JSONException {
        JSONObject root=new JSONObject(text);
        JSONArray channels=root.getJSONObject("sender").getJSONArray("channels");
        if (channels.length()!=10) throw new JSONException("Expected six axes plus four keys");
        Panel panel=new Panel(true);
        panel.rename(Panel.TITLE,root.optString("config_name",""));
        Bindings b=panel.bind;
        boolean used=false;
        for (int side=0;side<2;side++) {
            int base=3*side, x=-1,y=-1,aux=-1;
            for (int i=base;i<base+3;i++) {
                JSONObject ch=channels.getJSONObject(i);
                if (ch.length()>0) used=true;
                JSONObject data=ch.optJSONObject("data");
                if ("joystick".equals(ch.optString("device")) && data!=null) {
                    if ("x".equalsIgnoreCase(data.optString("channel"))) x=i;
                    if ("y".equalsIgnoreCase(data.optString("channel"))) y=i;
                } else if (ch.length()>0) aux=i;
            }
            if (x>=0) b.route(base+1,x);
            if (y>=0) b.route(base+2,y);
            if (aux>=0) b.route(base,aux);
            JSONObject shoulder=channels.getJSONObject(b.port[base]);
            String device=shoulder.optString("device");
            b.type[side]="three_way_switch".equals(device)?1:
                    device.contains("knob") || device.contains("potentio")?2:0;
            panel.rename(side,shoulder.optString("name",""));
            panel.rename(Panel.LEFT+side,channels.getJSONObject(b.port[base+1]).optString("name",""));
        }
        for(int i=0;i<4;i++) {
            JSONObject key=channels.getJSONObject(6+i);
            if (key.length()>0) used=true;
            panel.rename(Panel.K1+i,key.optString("name",""));
        }
        if (!used) throw new JSONException("Empty transmitter");
        return panel;
    }
}
