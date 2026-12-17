package io.github.treadpad;

import android.app.*;
import android.content.*;
import android.graphics.Insets;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class MainActivity extends Activity implements Pad.Actions {
    private Pad pad;
    private Link link;
    private Endpoint endpoint;
    private SharedPreferences prefs;
    private boolean resumed,focused;
    private long checkBattery;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        prefs=getSharedPreferences("pad",MODE_PRIVATE);
        link=new Link(getApplicationContext());
        pad=new Pad(this,this);
        endpoint=new Endpoint(prefs);
        pad.panel=loadLayout();
        pad.profile=new Profile(prefs.getString("name",Profile.DEFAULT.name),prefs.getInt("initial",1),
                prefs.getInt("pos",45),prefs.getInt("neg",-45),prefs.getInt("down",150),prefs.getInt("up",86));
        pad.mode=prefs.getInt("mode",pad.profile.mode);
        pad.flipDrive=prefs.getBoolean("drive",false);
        pad.flipTurn=prefs.getBoolean("turn",false);
        pad.limit=prefs.getInt("limit",65);
        FrameLayout frame=new FrameLayout(this);
        frame.setBackgroundColor(Pad.BG);
        frame.addView(pad);
        if (Build.VERSION.SDK_INT>=30) frame.setOnApplyWindowInsetsListener((v,i)->{
            Insets safe=i.getInsets(WindowInsets.Type.displayCutout());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            return i;
        });
        setContentView(frame);
    }

    private final Runnable refresh=new Runnable() {
        public void run() {
            if (!resumed) return;
            if (pad.state!=link.state || pad.auxiliary!=link.auxiliary) pad.reset();
            pad.state=link.state;
            pad.wifi=link.wifi;
            pad.auxiliary=link.auxiliary;
            pad.rssi=link.rssi;
            pad.notice=link.notice;
            long now=SystemClock.elapsedRealtime();
            if (now>=checkBattery) {
                int value=getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                pad.phone=value>=0 && value<=100 ? value : -1;
                checkBattery=now+5000;
            }
            if (focused && !pad.editing()) link.update(pad.command());
            pad.invalidate();
            pad.postDelayed(this,pad.state==Link.OFF ? 250 : 32);
        }
    };

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        boolean result=super.dispatchTouchEvent(e);
        if (focused && resumed && link!=null && !pad.editing()) link.update(pad.command());
        return result;
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        focused=hasFocus;
        if (!hasFocus) { halt(); return; }
        if (Build.VERSION.SDK_INT>=30) {
            WindowInsetsController bars=getWindow().getInsetsController();
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        refresh.run();
    }

    private void halt() {
        if (pad==null) return;
        pad.reset();
        if (link.state!=Link.OFF) link.stop();
        pad.state=Link.OFF;
    }

    @Override protected void onPause() {
        resumed=false;
        pad.removeCallbacks(refresh);
        halt();
        super.onPause();
    }

    @Override protected void onDestroy() {
        link.close();
        super.onDestroy();
    }

    @Override public void connect() {
        if (pad.editing()) return;
        if (link.state!=Link.OFF || pad.state!=Link.OFF) {
            halt();
            link.notice="已急停 · 遥控已关闭";
        } else if (!link.wifi) wifi();
        else if (focused && resumed) {
            link.start();
            pad.state=Link.STARTING;
            pad.removeCallbacks(refresh);
            refresh.run();
        }
    }

    @Override public void edit() {
        halt();
        pad.beginEdit();
    }

    @Override public void finish(boolean save) {
        if (!pad.editing()) return;
        pad.finishEdit(save);
        if (save) pad.panel.save(layoutPrefs());
        link.notice=save ? "布局已保存 · 遥控已关闭" : "已取消编辑";
    }

    private LinearLayout column() {
        LinearLayout wrap=new LinearLayout(this);
        int d=(int)getResources().getDisplayMetrics().density;
        wrap.setPadding(22*d,4*d,22*d,4*d);
        wrap.setOrientation(LinearLayout.VERTICAL);
        return wrap;
    }

    private EditText field(LinearLayout parent,String value,String hint,int max) {
        EditText input=new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        input.setText(value);
        input.setSelectAllOnFocus(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        parent.addView(input);
        return input;
    }

    private SharedPreferences layoutPrefs() {
        return endpoint.type==Endpoint.BRICK ? getSharedPreferences("brick-layout",MODE_PRIVATE) : prefs;
    }

    private Panel loadLayout() {
        return new Panel(layoutPrefs(),endpoint.type==Endpoint.BRICK);
    }

    private Spinner options(LinearLayout parent,String[] items,int index) {
        Spinner spinner=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(index);
        parent.addView(spinner);
        return spinner;
    }

    @Override public void rename(int id) {
        if (!pad.editing()) return;
        Panel draft=pad.panel;
        LinearLayout col=column();
        ScrollView scroll=new ScrollView(this);
        scroll.addView(col);
        EditText input=field(col,draft.names[id],draft.defaults()[id],12);
        boolean shoulder=id==Panel.BUTTON || id==Panel.ROCKER;
        boolean stick=id==Panel.LEFT || id==Panel.RIGHT;
        boolean key=id>=Panel.K1;
        CheckBox hidden=new CheckBox(this);
        if (shoulder || key) {
            hidden.setText("在遥控界面隐藏");
            hidden.setChecked(key ? (draft.bind.hidden&(1<<(id-Panel.K1)))!=0 :
                    id==Panel.BUTTON?draft.hideButton:draft.hideRocker);
            col.addView(hidden);
        }
        CheckBox pitchReverse=new CheckBox(this);
        if (!draft.brick && id==Panel.ROCKER) {
            pitchReverse.setText("反转炮塔俯仰方向");
            pitchReverse.setChecked(draft.reversePitch);
            col.addView(pitchReverse);
        }
        Bindings b=draft.bind;
        Spinner type=draft.brick && shoulder ? options(col,Bindings.TYPES,b.type[id]) : null;
        int base=shoulder?id*3:1+3*(id-Panel.LEFT);
        int count=!draft.brick?0:stick?2:shoulder?1:0;
        Spinner[] ports=new Spinner[count];
        CheckBox[] reverse=new CheckBox[count];
        for (int i=0;i<count;i++) {
            LinearLayout row=new LinearLayout(this);
            col.addView(row);
            ports[i]=options(row,Bindings.PORTS,b.port[base+i]);
            CheckBox box=reverse[i]=new CheckBox(this);
            box.setText((shoulder?"滑杆":i==0?"横轴":"纵轴")+"反向");
            box.setChecked((b.reverse&(1<<(base+i)))!=0);
            row.addView(box);
        }
        if (count>0) {
            TextView help=new TextView(this);
            help.setText("选用其他控件的端口时，两个端口会互换。");
            col.addView(help);
        }
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("编辑 · "+draft.defaults()[id])
            .setView(scroll).setNegativeButton("取消",null)
            .setNeutralButton("默认名称",(d,n)->{ draft.rename(id,""); pad.invalidate(); })
            .setPositiveButton("应用",null).create();
        input.setOnEditorActionListener((v,action,e)->{
            if (action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if (count==2 && ports[0].getSelectedItemPosition()==ports[1].getSelectedItemPosition()) {
                Toast.makeText(this,"横轴和纵轴应使用不同端口",Toast.LENGTH_SHORT).show();
                return;
            }
            draft.rename(id,input.getText().toString());
            if (id==Panel.BUTTON) draft.hideButton=hidden.isChecked();
            if (id==Panel.ROCKER) draft.hideRocker=hidden.isChecked();
            if (!draft.brick && id==Panel.ROCKER) draft.reversePitch=pitchReverse.isChecked();
            if (key) {
                int bit=1<<(id-Panel.K1);
                b.hidden=hidden.isChecked()?b.hidden|bit:b.hidden&~bit;
            }
            if (type!=null) b.type[id]=type.getSelectedItemPosition();
            for (int i=0;i<count;i++) {
                b.route(base+i,ports[i].getSelectedItemPosition());
                int flag=1<<(base+i);
                b.reverse=reverse[i].isChecked()?b.reverse|flag:b.reverse&~flag;
            }
            pad.invalidate();
            dialog.dismiss();
        });
        input.requestFocus();
        input.selectAll();
    }

    private void deviceSettings() {
        LinearLayout fields=column();
        ScrollView scroll=new ScrollView(this);
        scroll.addView(fields);
        Spinner protocols=options(fields,Endpoint.OPTIONS,endpoint.type);
        EditText host=field(fields,endpoint.host,"车端 IPv4",15);
        host.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        EditText port=field(fields,Integer.toString(endpoint.port),"UDP 端口",5);
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        TextView hint=new TextView(this);
        hint.setText("先安装车端增强模块。连接车端 Wi-Fi（默认 ESP_ 开头），密码见 minit_settings.py 的 AP_PASSWORD。系统提示无互联网时选择继续使用。\n\n默认地址 192.168.4.1，UDP 端口 6188。返回主界面点「开启遥控」，等到「车端已确认」再操作。");
        fields.addView(hint);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("车端连接").setView(scroll)
                .setPositiveButton("保存",null).setNegativeButton("取消",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try {
                Endpoint next=new Endpoint(host.getText().toString().trim(),
                        Integer.parseInt(port.getText().toString()),protocols.getSelectedItemPosition());
                next.save(prefs.edit());
                endpoint=next;
                pad.panel=loadLayout();
                link.configure(next);
                link.notice="连接设置已保存";
                dialog.dismiss();
            } catch (IllegalArgumentException bad) {
                Toast.makeText(this,"请填写私有 IPv4 地址和 1–65535 之间的端口",Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override public void mode(int index) {
        link.update(Drive.ZERO);
        prefs.edit().putInt("mode",index).apply();
    }

    @Override public void wifi() {
        halt();
        startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
    }

    private void use(Profile p) {
        halt();
        pad.profile=p;
        pad.mode=p.mode;
        prefs.edit().putString("name",p.name).putInt("initial",p.mode).putInt("mode",p.mode)
                .putInt("pos",p.positive).putInt("neg",p.negative).putInt("down",p.down)
                .putInt("up",p.up).apply();
        link.notice="已载入 · "+pad.panel.names[Panel.MODE+p.mode];
    }

    @Override public void settings() {
        halt();
        Profile p=pad.profile;
        boolean brick=pad.panel.brick;
        String[] items={"车端连接  ·  "+endpoint.host+"  /  "+endpoint.port,
                "导入 Mini T 配置  ·  JSON / rc_config","恢复 Mini T 驾驶与舵机参数",
                "动力上限  ·  "+pad.limit+"%","反转转向  ·  "+(pad.flipTurn?"开":"关"),
                "反转前进  ·  "+(pad.flipDrive?"开":"关"),"连接与按键说明"};
        if (brick) items=new String[]{items[0],items[1],"恢复十通道布局",items[6]};
        String title=Endpoint.OPTIONS[endpoint.type];
        if (endpoint.type==Endpoint.MINI) title+="\n发射 "+p.down+"°  ·  释放 "+p.up+"°";
        new AlertDialog.Builder(this).setTitle(title)
            .setItems(items,(dialog,item)->{
                if (brick && item==2) {
                    pad.panel=new Panel(true);
                    pad.panel.save(layoutPrefs());
                    link.notice="已恢复十通道布局";
                    return;
                }
                switch(brick && item==3 ? 5:item-1) {
                    case -1 -> deviceSettings();
                    case 0 -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),1);
                    case 1 -> use(Profile.DEFAULT);
                    case 2 -> new AlertDialog.Builder(this).setTitle("动力上限")
                            .setItems(new String[]{"35%","50%","65%","80%","100%"},(d,n)->{
                                pad.limit=new int[]{35,50,65,80,100}[n];
                                prefs.edit().putInt("limit",pad.limit).apply();
                            }).show();
                    case 3 -> prefs.edit().putBoolean("turn",pad.flipTurn=!pad.flipTurn).apply();
                    case 4 -> prefs.edit().putBoolean("drive",pad.flipDrive=!pad.flipDrive).apply();
                    case 5 -> new AlertDialog.Builder(this).setTitle("第一次使用")
                            .setMessage(brick ? "十通道需在接收板安装 CB1 桥接模块。先关闭实体遥控器，连接专用热点。手机模拟 6 路模拟输入和 4 个按键，执行动作由接收板配置决定。\n\n点编辑可改名、调整端口、反向、设置三档开关。导入只读取遥控器布局。停止遥控不会自动撤销接收端自定义脚本产生的动作。\n\n首次操作前请固定设备，确保所有机构可安全动作。"
                                    : "取出飞盘，架空履带，关闭实体遥控器。先安装车端增强模块，单独下发三档配置不能启用手机遥控。\n\n点「连接 Wi-Fi」或顶栏的「未连接」，选择车端热点。密码见 minit_settings.py 的 AP_PASSWORD。保留无互联网连接，返回 APP。\n\n在「车端连接」选 Mini T 车端增强模块，默认 192.168.4.1 / UDP 6188。点「开启遥控」，等待「车端已确认」。\n\n单摇杆用左杆驾驶。分控用左杆控制前后、右杆转向。双履带用两杆分别控制左右履带。\n\n肩键可用时，按住 ↑ 抬高炮塔，按住 ↓ 降低，松手停止。方向相反可点铅笔图标反转俯仰方向。左肩发射飞盘，使用前核对舵机角度。点急停结束手机遥控。")
                            .setPositiveButton("知道了",null).show();
                }
            }).setNegativeButton("返回",null).show();
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=1 || result!=RESULT_OK || data==null || data.getData()==null) return;
        Endpoint importing=endpoint;
        new Thread(()->{
            try (InputStream in=getContentResolver().openInputStream(data.getData())) {
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buf=new byte[4096];
                int n;
                while ((n=in.read(buf))!=-1) {
                    if (out.size()+n>256*1024) throw new IOException("size");
                    out.write(buf,0,n);
                }
                String text=new String(out.toByteArray(),StandardCharsets.UTF_8);
                if (importing.type==Endpoint.BRICK) {
                    Panel loaded=Bindings.parse(text);
                    runOnUiThread(()->{
                        if (isDestroyed() || endpoint!=importing || pad.editing()) return;
                        halt();
                        pad.panel=loaded;
                        loaded.save(layoutPrefs());
                        link.notice="已导入十通道布局";
                    });
                } else {
                    Profile p=Profile.parse(text);
                    runOnUiThread(()->{ if (!isDestroyed() && endpoint==importing && !pad.editing()) use(p); });
                }
            } catch (Exception | StackOverflowError error) {
                runOnUiThread(()->Toast.makeText(this,"未导入，请检查协议及配置格式（最大 256 KB）",Toast.LENGTH_LONG).show());
            }
        },"profile").start();
    }
}
