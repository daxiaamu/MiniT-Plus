package io.github.treadpad;

import android.content.SharedPreferences;

/** Logical controls retain their bindings when the user moves them. */
final class Panel {
    static final int BUTTON=0, ROCKER=1, MODE=2, LEFT=5, RIGHT=6, TITLE=7, CH1=8, CH2=9;
    static final String[] DEFAULT={"飞盘发射","炮塔俯仰","单摇杆","分控","双履带",
            "左摇杆","右摇杆","Mini T 履带车","转向","动力"};
    static final int K1=10;
    static final String[] BRICK={"左肩","右肩","","","","左摇杆","右摇杆","Mini T 十通道","","",
            "按键 A","按键 B","按键 C","按键 D"};
    final Bindings bind=new Bindings();
    final boolean brick;
    final String[] names;
    String[] defaults() { return brick ? BRICK : DEFAULT; }
    boolean swapKeys,swapSticks,hideButton,hideRocker,reversePitch;
    int size=1;

    Panel() { this(false); }
    Panel(boolean brick) { this.brick=brick; names=defaults().clone(); }

    Panel(SharedPreferences prefs) { this(prefs,false); }
    Panel(SharedPreferences prefs, boolean brick) {
        this(brick);
        bind.read(prefs);
        for (int i=0;i<names.length;i++) rename(i,prefs.getString("label."+i,defaults()[i]));
        // Version 0.4.0 persisted default labels when any layout edit was saved.
        if (!brick && !prefs.contains("reversePitch") && names[ROCKER].equals("炮塔旋转"))
            names[ROCKER]=DEFAULT[ROCKER];
        reversePitch=prefs.getBoolean("reversePitch",false);
        swapKeys=prefs.getBoolean("swapKeys",false);
        swapSticks=prefs.getBoolean("swapSticks",false);
        hideButton=prefs.getBoolean("hideButton",false);
        hideRocker=prefs.getBoolean("hideRocker",false);
        size=Math.max(0,Math.min(2,prefs.getInt("stickSize",1)));
    }

    Panel copy() {
        Panel p=new Panel(brick);
        p.bind.copyFrom(bind);
        System.arraycopy(names,0,p.names,0,names.length);
        p.swapKeys=swapKeys;
        p.swapSticks=swapSticks;
        p.hideButton=hideButton;
        p.hideRocker=hideRocker;
        p.reversePitch=reversePitch;
        p.size=size;
        return p;
    }

    void rename(int id,String text) {
        String clean=text.replaceAll("[\\p{Cc}\\p{Cf}]","").trim();
        names[id]=clean.isEmpty()?defaults()[id]:clean.substring(0,clean.offsetByCodePoints(0,Math.min(12,clean.codePointCount(0,clean.length()))));
    }

    void save(SharedPreferences prefs) {
        SharedPreferences.Editor e=prefs.edit();
        bind.write(e);
        for (int i=0;i<names.length;i++) e.putString("label."+i,names[i]);
        e.putBoolean("swapKeys",swapKeys).putBoolean("swapSticks",swapSticks)
                .putBoolean("hideButton",hideButton).putBoolean("hideRocker",hideRocker)
                .putBoolean("reversePitch",reversePitch).putInt("stickSize",size).apply();
    }
}
