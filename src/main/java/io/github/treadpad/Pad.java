package io.github.treadpad;

import android.content.Context;
import android.graphics.*;
import android.view.*;

final class Pad extends View {
    interface Actions {
        void connect();
        void settings();
        void mode(int index);
        void wifi();
        void edit();
        void finish(boolean save);
        void rename(int id);
    }

    static final int BG=0xff10151b, PANEL=0xff1b222b, EDGE=0xff35414e,
            TEXT=0xfff2f6fa, SUB=0xffafbecb, LIME=0xffcbf760, WARN=0xffffbe64,
            RED=0xffff655e, DARK=0xff090e13, DIAL=0xff26313c, STEEL=0xff667784;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface bold=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final Typeface brand=Typeface.create("sans-serif-black",Typeface.ITALIC);
    private final Actions actions;
    private float unit,w,c,l,r,q,ox,oy;
    private static final float Y=244;
    private final int[] owner={-1,-1,-1,-1,-1,-1,-1,-1};
    private final float[] sliders=new float[2];
    private int buttons;
    private final float[] startX=new float[2],startY=new float[2];
    private float lx,ly,rx,ry;
    private int shoulder;
    private boolean pressed;
    boolean flipTurn,flipDrive,wifi,auxiliary;
    int mode=Drive.SPLIT,limit=65,phone=-1,rssi,state;
    Profile profile=Profile.DEFAULT;
    String notice="";
    Panel panel=new Panel();
    private Panel original;
    private int selected=-1;
    private float pickX,pickY,dragX;
    private boolean dragging;
    private Canvas a;

    Pad(Context context, Actions actions) {
        super(context);
        this.actions=actions;
        setBackgroundColor(BG);
        setKeepScreenOn(true);
        setContentDescription("Mini T 遥控器");
    }

    Drive command() {
        if (editing()) return Drive.ZERO;
        if (panel.brick)
            return panel.bind.frame(new float[]{sliders[0],lx,ly,sliders[1],rx,ry},buttons);
        int pitch=panel.reversePitch ? -shoulder : shoulder;
        return Drive.mix(mode,lx,ly,rx,ry,limit,flipTurn,flipDrive,
                pitch>0 ? profile.positive : pitch<0 ? profile.negative : 0,
                pressed ? profile.down : 0,profile.up);
    }

    void reset() {
        selected=-1;
        // The UP which follows entering the editor must not hit Save.
        pickX=-1000;
        dragging=false;
        for (int i=0;i<owner.length;i++) release(i);
        sliders[0]=sliders[1]=0;
        buttons=0;
        invalidate();
    }

    private void release(int i) {
        owner[i]=-1;
        if (i==0) lx=ly=0;
        if (i==1) rx=ry=0;
        if (i>=4) buttons&=~(1<<(i-4));
        if (i>=2 && i<=3 && panel.bind.type[i-2]==0) sliders[i-2]=0;
        if (i==2) pressed=false;
        if (i==3) shoulder=0;
    }

    @Override protected void onSizeChanged(int width,int height,int oldW,int oldH) {
        reset();
        unit=Math.min(height/400f,width/720f);
        w=Math.min(width/unit,990);
        ox=(width-w*unit)/2;
        oy=(height-400*unit)/2;
        c=w/2;
        l=w*.182f;
        r=w-l;
        q=radius();
    }

    private float radius() { return Math.min(86+panel.size*12,l-21); }

    private void paint(int color,float stroke) {
        p.setColor(color);
        p.setStyle(stroke==0 ? Paint.Style.FILL : Paint.Style.STROKE);
        p.setStrokeWidth(stroke);
    }

    private void box(float x,float y,float width,float height,float corner,int color,float stroke) {
        paint(color,stroke);
        a.drawRoundRect(x-width/2,y-height/2,x+width/2,y+height/2,corner,corner,p);
    }

    private void dot(float x,float y,float rad,int color,float stroke) {
        paint(color,stroke);
        a.drawCircle(x,y,rad,p);
    }

    private void line(float x,float y,float xx,float yy,int color,float stroke) {
        paint(color,stroke);
        a.drawLine(x,y,xx,yy,p);
    }

    private void label(String s,float x,float y,float size,int color) {
        paint(color,0);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size);
        p.setTypeface(bold);
        a.drawText(s,x,y-(p.ascent()+p.descent())/2,p);
    }

    private void battery(float x,String title,int value) {
        int ink=value<0 ? SUB : value<20 ? WARN : LIME;
        box(x-37,27,21,12,2,ink,1.6f);
        box(x-24,27,2,6,1,ink,0);
        if (value>0) box(x-45+value*.08f,27,value*.16f,7,1,ink,0);
        label(title+" "+(value<0?"—":value+"%"),x+14,27,14,TEXT);
    }

    private void fit(String s,float x,float y,float size,float width,int ink) {
        p.setTextSize(size);
        p.setTypeface(bold);
        float adjusted=Math.max(12,Math.min(size,size*width/Math.max(1,p.measureText(s))));
        p.setTextSize(adjusted);
        if (p.measureText(s)>width) {
            int end=p.breakText(s,true,width-p.measureText("…"),null);
            s=s.substring(0,end)+"…";
        }
        label(s,x,y,adjusted,ink);
    }

    private void pen(float x,float y,int color) {
        a.save();
        a.rotate(45,x,y);
        box(x,y-1,5,14,1,color,1.6f);
        line(x-2.5f,y-5,x+2.5f,y-5,color,1.5f);
        line(x-2.5f,y+6,x,y+10,color,1.6f);
        line(x+2.5f,y+6,x,y+10,color,1.6f);
        a.restore();
    }

    enum Signal {
        OFFLINE("未连接", SUB, 0),
        NONE("信号无", 0xffff626c, 0),
        WEAK("信号弱", 0xffffda55, 2),
        GOOD("信号良好", 0xff65b4ff, 3),
        EXCELLENT("信号优", 0xff53df91, 4);

        final String text;
        final int color, bars;
        Signal(String text,int color,int bars) {
            this.text=text;
            this.color=color;
            this.bars=bars;
        }

        static Signal of(boolean wifi,int state,int rssi) {
            if (!wifi || state==Link.OFF || state==Link.STARTING) return OFFLINE;
            if (rssi>=0 || rssi < -78) return NONE;
            if (rssi>=-55) return EXCELLENT;
            return rssi>=-67 ? GOOD : WEAK;
        }
    }

    private void header() {
        line(20,54,w-20,54,EDGE,1);
        if (editing()) {
            pen(31,26,LIME);
            label("编辑布局",89,26,18,TEXT);
            label("点控件改名，左右拖动互换位置",250,26,14,SUB);
            label("恢复默认",w-236,26,15,SUB);
            label("取消",w-149,26,16,TEXT);
            box(w-65,27,90,35,11,LIME,0);
            label("保存",w-65,27,16,BG);
            return;
        }
        float k=w<800 ? .83f : 1;
        a.save();
        a.scale(k,1);
        for (int i=0;i<3;i++) line(24+i*9,36,32+i*9,17,LIME,6);
        paint(TEXT,0);
        p.setTypeface(brand);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(23);
        a.drawText("Mini T",64,35,p);
        a.restore();
        int status=state==Link.LIVE ? LIME : state==Link.STARTING ? WARN : SUB;
        String title=switch(state) {
            case Link.LIVE -> "车端已确认";
            case Link.STARTING -> "正在连接";
            default -> wifi ? "Wi-Fi 就绪" : "";
        };
        float x=148*k+53;
        if (!title.isEmpty()) {
            box(x,27,106,31,16,PANEL,0);
            dot(x-39,27,4,status,0);
            label(title,x+7,27,14,status);
        }
        Signal level=Signal.of(wifi,state,rssi);
        for (int i=0;i<4;i++)
            box(w-372+i*6,34-i*2,4,5+i*4,1,i<level.bars?level.color:STEEL,0);
        if (level==Signal.NONE) line(w-374,36,w-352,17,level.color,2);
        label(level.text,w-313,27,14,level.color);
        battery(w-213,"手机",phone);
        line(w-148,15,w-148,39,EDGE,1);
        for (int i=0;i<3;i++) {
            float sx=w-122+(i==1?5:-5),y=20+i*7;
            line(w-134,y,w-110,y,TEXT,1.8f);
            dot(sx,y,3,BG,0);
            dot(sx,y,2.7f,TEXT,1.6f);
        }
        box(w-56,27,42,36,11,DIAL,0);
        a.save();
        a.scale(1.23f,1.23f,w-56,27);
        pen(w-56,27,LIME);
        a.restore();
    }

    private float keyX(int key) {
        return (key==Panel.BUTTON)^panel.swapKeys ? l:r;
    }

    private float stickX(int side) {
        return (side==0)^panel.swapSticks ? l:r;
    }

    private float keyCenter(int index) { return c+(index%2==0?-54:54); }
    private float keyRow(int index) { return index<2?165:231; }

    private void brickControls() {
        Bindings b=panel.bind;
        if (editing()) {
            box(c,94,212,46,12,DIAL,0);
            pen(c+87,94,LIME);
        }
        fit(panel.names[Panel.TITLE],c,94,19,158,TEXT);
        for (int side=0;side<2;side++) {
            float x=keyX(side);
            int slot=side*3;
            boolean hidden=side==0?panel.hideButton:panel.hideRocker;
            if (!hidden || editing()) {
                box(x,95,208,60,14,PANEL,0);
                box(x,95,208,60,14,editing()?LIME:EDGE,1);
                label(Bindings.PORTS[b.port[slot]],x-78,83,14,SUB);
                fit(panel.names[side],x,83,15,119,TEXT);
                if (editing()) pen(x+80,83,LIME);
                else label(Math.round(sliders[side]*100)+"%",x+78,83,13,SUB);
                if (hidden) line(x-66,83,x+66,83,WARN,2);
                box(x,107,166,5,2,EDGE,0);
                for (int j=-1;j<=1;j++) dot(x+j*82,107,4,STEEL,0);
                dot(x+82*sliders[side],107,8,LIME,0);
            }
        }
        for (int i=0;i<4;i++) {
            float x=keyCenter(i),y=keyRow(i);
            boolean hidden=(b.hidden&(1<<i))!=0;
            if (hidden && !editing()) continue;
            boolean on=(buttons&(1<<i))!=0;
            box(x,y,99,57,13,on?LIME:PANEL,0);
            box(x,y,99,57,13,editing()?LIME:EDGE,1);
            label("K"+(i+1),x,y-11,12,on?BG:LIME);
            fit(panel.names[Panel.K1+i],x,y+10,16,88,on?BG:TEXT);
            if (hidden) line(x-37,y+10,x+37,y+10,WARN,2);
        }
        label(editing()?"摇杆尺寸":"6 路模拟  ·  4 路按键",c,282,14,SUB);
    }

    private int brickHit(float x,float y) {
        if (Math.abs(y-95)<=31) {
            for (int i=0;i<2;i++) if (Math.abs(x-keyX(i))<105) return i;
            if (Math.abs(x-c)<108) return Panel.TITLE;
        }
        for (int i=0;i<4;i++) if (Math.abs(x-keyCenter(i))<51 && Math.abs(y-keyRow(i))<=30)
            return Panel.K1+i;
        for (int i=0;i<2;i++) if (Math.abs(x-stickX(i))<=110 && y>=130 && y<400) return Panel.LEFT+i;
        return -1;
    }

    private void brickMove(int slot,float x,float y) {
        if (slot>=4) {
            int i=slot-4;
            if (Math.abs(x-keyCenter(i))>54 || Math.abs(y-keyRow(i))>34) release(slot);
            else buttons|=1<<i;
        } else if (slot>=2) {
            int side=slot-2;
            float v=Math.max(-1,Math.min(1,(x-keyX(side))/82));
            if (Math.abs(v)>.98f) v=Math.signum(v);
            if (Math.abs(v)<.04f) v=0;
            sliders[side]=panel.bind.type[side]==1 ? Math.round(v):v;
        } else {
            float dx=Math.max(-1,Math.min(1,(x-startX[slot])/(q-35)));
            float dy=Math.max(-1,Math.min(1,(startY[slot]-y)/(q-35)));
            if (slot==0) { lx=dx; ly=dy; }
            else { rx=dx; ry=dy; }
        }
    }

    private void shoulders() {
        boolean allowed=state==Link.OFF || auxiliary;
        int ink=allowed ? TEXT : STEEL;
        float bx=keyX(0),rx=keyX(1);
        if (!panel.hideButton || editing()) {
            box(bx,94,184,46,13,pressed ? LIME : PANEL,0);
            box(bx,94,184,46,13,editing()?LIME:EDGE,1);
            dot(bx-62,94,10,pressed?BG:ink,1.7f);
            dot(bx-62,94,4,pressed?BG:ink,0);
            fit(panel.names[0],bx+11,94,16,110,pressed ? BG : ink);
            if (editing()) pen(bx+75,94,LIME);
            if (panel.hideButton) line(bx-75,94,bx+69,94,WARN,2);
        }
        if (!panel.hideRocker || editing()) {
            box(rx,94,206,46,13,PANEL,0);
            box(rx,94,206,46,13,editing()?LIME:EDGE,1);
            if (shoulder!=0) box(rx-shoulder*71,94,59,42,11,LIME,0);
            for (int i=-1;i<=1;i+=2) {
                float x=rx+71*i;
                int col=shoulder==-i ? BG : ink;
                float tip=94+9*i;
                line(x,94-9*i,x,tip,col,2.6f);
                line(x-7,tip-7*i,x,tip,col,2.6f);
                line(x+7,tip-7*i,x,tip,col,2.6f);
            }
            fit(panel.names[1],rx,94,16,114,ink);
            if (panel.hideRocker) line(rx-75,94,rx+75,94,WARN,2);
        }
        box(c,94,234,46,14,DARK,0);
        box(c,94,234,46,14,editing()?LIME:EDGE,1);
        for (int i=0;i<3;i++) {
            float x=c+76*(i-1);
            if (i==mode) box(x,94,76,38,10,LIME,0);
            fit(panel.names[Panel.MODE+i],x,94,16,68,i==mode ? BG : SUB);
        }
    }

    private void stick(int side,float x,float dx,float dy,String title) {
        boolean vertical=panel.brick || side==0 || mode==Drive.TRACKS;
        boolean horizontal=panel.brick || (side==0 ? mode==Drive.SINGLE : mode==Drive.SPLIT);
        boolean live=owner[side]!=-1;
        int accent=vertical||horizontal ? LIME : STEEL;
        dot(x,Y,q,PANEL,0);
        dot(x,Y,q,editing()?LIME:live?accent:EDGE,1.5f);
        a.save();
        a.translate(x,Y);
        for (int i=0;i<72;i++) {
            int color=i%18==0 && (i%36==0 ? vertical : horizontal) ? LIME : i%3==0?STEEL:EDGE;
            line(0,-q+5,0,-q+(i%3==0 ? 14 : 9),color,i%18==0?3:1.4f);
            a.rotate(5);
        }
        a.restore();
        dot(x,Y,q-19,DARK,0);
        dot(x,Y,q-19,EDGE,1);
        dot(x,Y,q-41,PANEL,1);
        if (vertical) line(x,Y-q+23,x,Y+q-23,EDGE,1);
        if (horizontal) line(x-q+23,Y,x+q-23,Y,EDGE,1);
        for (int i=0;i<4;i++) {
            if (i%2==0 ? !vertical : !horizontal) continue;
            a.save();
            a.rotate(i*90,x,Y);
            float tip=Y-q+26;
            line(x-7,tip+7,x,tip,accent,2.3f);
            line(x+7,tip+7,x,tip,accent,2.3f);
            a.restore();
        }
        float scale=(q-52)/(float)Math.max(1,Math.hypot(dx,dy));
        float tx=x+dx*scale,ty=Y-dy*scale;
        dot(tx,ty+3,36,BG,0);
        dot(tx,ty,35,DIAL,0);
        dot(tx,ty,35,live?LIME:STEEL,1.6f);
        dot(tx,ty,29,EDGE,1);
        for (int i=-1;i<=1;i++) for (int j=-1;j<=1;j++)
            dot(tx+i*8,ty+j*8,1.8f,live?LIME:SUB,0);
        if (editing()) {
            box(x,375,184,34,11,DIAL,0);
            pen(x+71,375,LIME);
        }
        if (panel.brick && !editing()) {
            int[] ports=panel.bind.port;
            label(Bindings.PORTS[ports[side*3+1]]+" / "+Bindings.PORTS[ports[side*3+2]],x-51,375,13,SUB);
            fit(title,x+33,375,16,101,TEXT);
        } else fit(title,x,375,16,130,accent==STEEL && !editing() ? SUB : TEXT);
    }

    private void channels(Drive d) {
        float span=Math.min(198,c-l-q-17);
        // The labels and bars reflect the same signed channels that are sent.
        float width=Math.min(202,span*2);
        if (editing()) box(c,148,width+6,34,9,DIAL,0);
        fit(panel.names[Panel.TITLE],c,148,18,width-22,TEXT);
        if (editing()) pen(c+width/2-11,147,LIME);
        for (int i=0;i<2;i++) {
            int value=Math.round((i==0?d.steer:d.throttle)/5f);
            float y=188+i*50;
            label("CH"+(i+1),c-width/2+16,y,13,SUB);
            fit(panel.names[Panel.CH1+i],c-7,y,15,width-91,editing()?LIME:TEXT);
            label((value>0?"+":"")+value+"%",c+width/2-20,y,15,value==0?SUB:LIME);
            float v=value*width/200;
            box(c,y+17,width,8,4,EDGE,0);
            if (value!=0) box(c+v/2,y+17,Math.abs(v),8,3,LIME,0);
            box(c+v,y+17,4,14,2,LIME,0);
        }
        label(editing()?"摇杆尺寸":"动力上限  "+limit+"%",c,282,14,SUB);
    }

    private void editBar() {
        box(c,328,212,44,13,PANEL,0);
        for (int i=0;i<3;i++) {
            float x=c+68*(i-1);
            if (panel.size==i) box(x,328,67,36,10,LIME,0);
            label(i==0?"小":i==1?"中":"大",x,328,16,panel.size==i?BG:TEXT);
        }
        label("已暂停遥控",c,377,14,WARN);
        if (dragging) {
            float target=selected<=1 ? keyX(1-selected) : stickX(1-(selected-Panel.LEFT));
            float y=selected<=1 ? 94:Y;
            box(target,y,210,selected<=1?52:150,18,LIME,2);
            float x=Math.max(80,Math.min(w-80,dragX));
            box(x,y,150,42,14,LIME,0);
            fit(panel.names[selected],x,y,16,138,BG);
        }
    }

    boolean editing() { return original!=null; }

    void beginEdit() {
        if (editing()) return;
        reset();
        original=panel;
        panel=panel.copy();
        state=Link.OFF;
    }

    void finishEdit(boolean keep) {
        if (!editing()) return;
        if (!keep) panel=original;
        original=null;
        reset();
    }

    private int hit(float x,float y) {
        if (panel.brick) return brickHit(x,y);
        if (Math.abs(y-94)<27) {
            if (Math.abs(x-c)<117) return Panel.MODE+(x<c-38?0:x>c+38?2:1);
            for (int i=0;i<2;i++) if (Math.abs(x-keyX(i))<105) return i;
        }
        if (y>=128 && y<400) {
            for (int i=0;i<2;i++) if (Math.abs(x-stickX(i))<=110) return Panel.LEFT+i;
            if (Math.abs(x-c)<108 && y<269) return y<166 ? Panel.TITLE : y<218 ? Panel.CH1:Panel.CH2;
        }
        return -1;
    }

    private void editTouch(MotionEvent event) {
        int action=event.getActionMasked();
        float x=(event.getX()-ox)/unit, y=(event.getY()-oy)/unit;
        if (action==MotionEvent.ACTION_DOWN) {
            selected=hit(x,y);
            dragX=pickX=x;
            pickY=y;
            dragging=false;
        } else if (action==MotionEvent.ACTION_MOVE && selected>=0) {
            dragX=x;
            if (selected<=1 || selected==Panel.LEFT || selected==Panel.RIGHT)
                dragging=Math.abs(x-pickX)>14;
        } else if (action==MotionEvent.ACTION_UP) {
            boolean tap=Math.hypot(x-pickX,y-pickY)<14;
            if (tap && y<54 && pickY<54) {
                if (x>w-114) actions.finish(true);
                else if (x>w-186) actions.finish(false);
                else if (x>w-291) panel=new Panel(panel.brick);
            } else if (tap && Math.abs(x-c)<106 && Math.abs(y-328)<25) {
                panel.size=x<c-34?0:x>c+34?2:1;
            } else if (selected>=0) {
                int destination=hit(x,y);
                if (tap && destination==selected) actions.rename(selected);
                else if (selected<=1 && destination==1-selected) panel.swapKeys=!panel.swapKeys;
                else if ((selected==Panel.LEFT || selected==Panel.RIGHT)
                        && destination==Panel.LEFT+Panel.RIGHT-selected) panel.swapSticks=!panel.swapSticks;
            }
            selected=-1;
            dragging=false;
        } else if (action!=MotionEvent.ACTION_MOVE) {
            selected=-1;
            pickX=-1000;
            dragging=false;
        }
        invalidate();
    }

    private String stickLabel(int side) {
        int id=Panel.LEFT+side;
        if (editing() || panel.brick || !panel.names[id].equals(Panel.DEFAULT[id])) return panel.names[id];
        return switch(mode) {
            case Drive.SINGLE -> side==0 ? "前进 / 转向" : "未启用";
            case Drive.TRACKS -> side==0 ? "左履带" : "右履带";
            default -> side==0 ? "前进 / 后退" : "左转 / 右转";
        };
    }

    @Override protected void onDraw(Canvas canvas) {
        a=canvas;
        a.save();
        a.translate(ox,oy);
        a.scale(unit,unit);
        header();
        if (panel.brick) brickControls(); else shoulders();
        q=radius();
        stick(0,stickX(0),lx,ly,stickLabel(0));
        stick(1,stickX(1),rx,ry,stickLabel(1));
        if (!panel.brick) channels(command());
        if (editing()) {
            editBar();
            a.restore();
            a=null;
            return;
        }
        boolean active=state!=Link.OFF;
        box(c,332,205,54,15,active ? RED : LIME,0);
        if (active) box(c-47,332,17,17,3,BG,0);
        else {
            dot(c-54,332,9,BG,2);
            dot(c-54,332,3,BG,0);
        }
        label(active ? "急 停" : wifi ? "开启遥控" : "连接 Wi-Fi",c+12,332,20,BG);
        String hint=switch(state) {
            case Link.LIVE -> panel.brick ? "十通道 · 已连接" : auxiliary ? "俯仰与发射可用" : "肩键已锁定";
            case Link.STARTING -> "请保持摇杆回中";
            default -> notice.isEmpty() ? "离线试控 · 不发送指令" : notice;
        };
        label(hint,c,380,14,SUB);
        a.restore();
        a=null;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (editing()) { editTouch(e); return true; }
        int action=e.getActionMasked(),i=e.getActionIndex();
        if (action==MotionEvent.ACTION_CANCEL) { reset(); return true; }
        if (action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN)
            down(e.getPointerId(i),(e.getX(i)-ox)/unit,(e.getY(i)-oy)/unit);
        for (int slot=0;slot<owner.length;slot++) {
            if (owner[slot]==-1) continue;
            int index=e.findPointerIndex(owner[slot]);
            if (index<0 || action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP && index==i)
                release(slot);
            else move(slot,(e.getX(index)-ox)/unit,(e.getY(index)-oy)/unit);
        }
        invalidate();
        return true;
    }

    private void down(int id,float x,float y) {
        if (Math.abs(x-c)<105 && Math.abs(y-332)<30) {
            reset();
            actions.connect();
            return;
        }
        if (y<55) {
            reset();
            if (x>w-99) actions.edit();
            else if (x>w-150) actions.settings();
            else if ((state==Link.OFF && x>w-388 && x<w-272) ||
                    (wifi && x>(w<800?122:148) && x<(w<800?229:254))) actions.wifi();
            return;
        }
        if (state==Link.STARTING) return;
        if (panel.brick) {
            int control=brickHit(x,y);
            if (control<=1 && control>=0) {
                if (!(control==0?panel.hideButton:panel.hideRocker) && owner[2+control]<0)
                    owner[2+control]=id;
                return;
            }
            if (control>=Panel.K1) {
                int key=control-Panel.K1;
                if ((panel.bind.hidden&(1<<key))==0 && owner[key+4]<0) owner[key+4]=id;
                return;
            }
        } else if (Math.abs(y-94)<26) {
            if (Math.abs(x-c)<117) {
                reset();
                mode=x<c-38 ? 0 : x>c+38 ? 2 : 1;
                actions.mode(mode);
            } else if (state==Link.OFF || auxiliary) {
                if (!panel.hideButton && Math.abs(x-keyX(0))<94 && owner[2]<0) owner[2]=id;
                if (!panel.hideRocker && Math.abs(x-keyX(1))<105 && owner[3]<0) owner[3]=id;
            }
            return;
        }
        int side=(x<c)^panel.swapSticks ? 0 : 1;
        float distance=(float)Math.hypot(stickX(side)-x,Y-y);
        if (owner[side]<0 && distance<=q && (panel.brick || side==0 || mode!=0)) {
            // Require a deliberate centre pickup while connected.
            if (state==Link.OFF || distance<=q*.43f) {
                owner[side]=id;
                startX[side]=state==Link.OFF ? stickX(side) : x;
                startY[side]=state==Link.OFF ? Y : y;
            }
        }
    }

    private void move(int slot,float x,float y) {
        if (panel.brick) { brickMove(slot,x,y); return; }
        if (slot==2) {
            if (Math.abs(x-keyX(0))>99 || Math.abs(y-94)>30) release(slot);
            else pressed=true;
        } else if (slot==3) {
            if (Math.abs(x-keyX(1))>111 || Math.abs(y-94)>30) release(slot);
            else shoulder=x<keyX(1)-27 ? 1 : x>keyX(1)+27 ? -1 : 0;
        } else {
            float dx=(x-startX[slot])/(q-35),dy=(startY[slot]-y)/(q-35);
            if (slot==0 && mode!=0 || slot==1 && mode==2) dx=0;
            if (slot==1 && mode==1) dy=0;
            float n=(float)Math.max(1,Math.hypot(dx,dy));
            if (slot==0) { lx=dx/n; ly=dy/n; }
            else { rx=dx/n; ry=dy/n; }
        }
    }
}
