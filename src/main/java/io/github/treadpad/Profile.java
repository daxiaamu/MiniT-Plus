package io.github.treadpad;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Profile {
    static final Profile DEFAULT = new Profile("Mini T 默认", Drive.SPLIT, 45, -45, 150, 86);
    final String name;
    final int mode, positive, negative, down, up;

    Profile(String name, int mode, int positive, int negative, int down, int up) {
        this.name = name;
        this.mode = mode;
        this.positive = positive;
        this.negative = negative;
        this.down = down;
        this.up = up;
    }

    private static void check(boolean ok) {
        if (!ok) throw new IllegalArgumentException("请使用匹配的 Mini T 配置");
    }

    private static int event(JSONArray channels, int index, String type, String actuator) throws JSONException {
        JSONArray events = channels.getJSONObject(index).getJSONArray("event");
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            if (type.equals(e.getString("type")) && actuator.equals(e.getString("actuator"))
                    && e.getInt("receiver") == 1) {
                return e.getJSONArray("set_value").getInt(0);
            }
        }
        throw new IllegalArgumentException("配置缺少 " + actuator + " / " + type);
    }

    private static boolean mapping(JSONArray channels, int index, String motor, String direction)
            throws JSONException {
        JSONArray controls = channels.getJSONObject(index).getJSONArray("controls");
        for (int i = 0; i < controls.length(); i++) {
            JSONObject c = controls.getJSONObject(i);
            if (motor.equals(c.getString("actuator")) && c.getInt("receiver") == 1
                    && direction.equals(c.getString("direction"))) return true;
        }
        return false;
    }

    static Profile parse(String text) throws JSONException {
        JSONObject root = new JSONObject(text);
        check("firmware_config".equals(root.getString("type")));
        JSONArray ch = root.getJSONObject("sender").getJSONArray("channels");
        JSONObject r = root.getJSONObject("receiver_1");
        check("speed".equals(r.getJSONObject("PWM1").getString("type"))
                && "angle".equals(r.getJSONObject("PWM2").getString("type")));
        for (String device : new String[]{"MOTOR1","MOTOR2","PWM1","PWM2"}) {
            check(r.getJSONObject(device).getBoolean("en"));
        }
        check(mapping(ch, 2, "MOTOR2", "negative"));
        boolean tracks = mapping(ch, 5, "MOTOR1", "positive");
        boolean split = mapping(ch, 2, "MOTOR1", "positive")
                && mapping(ch, 4, "MOTOR1", "negative") && mapping(ch, 4, "MOTOR2", "negative");
        check(tracks != split);
        // Only recognize the three known assignment pairs. Never evaluate CODE.
        if (ch.getJSONObject(0).getJSONArray("event").length() != 0) {
            JSONArray effects = r.getJSONObject("CODE").getJSONArray("data");
            String[] types = {"gt_mid","eq_mid","lt_mid"};
            String[] keys = {"[[2,1],[1,-1]]", "[[2,1],[4,-1]]", "[[5,1]]"};
            String[] left = {"[[2,-1],[1,-1]]", "[[2,-1],[4,-1]]", "[[2,-1]]"};
            for (int i = 0; i < 3; i++) {
                int id = event(ch, 0, types[i], "CODE");
                boolean found = false;
                for (int j = 0; j < effects.length(); j++) {
                    JSONObject effect = effects.getJSONObject(j);
                    if (effect.getInt("effect") != id) continue;
                    String code = effect.getString("code").replaceAll("\\s+", "").replace('"', '\'');
                    found = code.contains("sender['m1']=" + keys[i])
                            && code.contains("sender['m2']=" + left[i]);
                }
                check(found);
            }
        }
        int pos = event(ch, 3, "gt_mid", "PWM1"), neg = event(ch, 3, "lt_mid", "PWM1");
        int down = event(ch, 6, "down", "PWM2"), up = event(ch, 6, "up", "PWM2");
        check(event(ch, 3, "eq_mid", "PWM1") == 0 && pos * neg < 0
                && pos >= -80 && pos <= 80 && neg >= -80 && neg <= 80
                && down >= 100 && down <= 160 && up >= 80 && up <= 95);
        String name = root.optString("config_name", "遥控器").replaceAll("\\p{C}", " ").trim();
        return new Profile(name.substring(0, Math.min(48, name.length())),
                tracks ? Drive.TRACKS : Drive.SPLIT, pos, neg, down, up);
    }
}
