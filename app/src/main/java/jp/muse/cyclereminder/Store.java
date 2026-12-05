package jp.muse.cyclereminder;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Iterator;

/** 内部ストレージ (filesDir/data.json) への保存と JSON 変換。 */
public final class Store {
    private Store() {}

    public static long todayEpochDay() {
        Calendar cal = Calendar.getInstance();
        return CycleLogic.daysFromCivil(
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    private static File file(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), "data.json");
    }

    public static CycleLogic.Data load(Context ctx) {
        try {
            File f = file(ctx);
            if (!f.exists()) return new CycleLogic.Data();
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, r;
                while ((r = in.read(buf, off, buf.length - off)) > 0) off += r;
            }
            return fromJson(new String(buf, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new CycleLogic.Data();
        }
    }

    public static void save(Context ctx, CycleLogic.Data data) {
        try {
            File f = file(ctx);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(toJson(data).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    public static String toJson(CycleLogic.Data data) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "cycle-reminder");
        root.put("version", 1);
        JSONArray ta = new JSONArray();
        for (CycleLogic.TaskData t : data.tasks) {
            JSONObject j = new JSONObject();
            j.put("id", t.id);
            j.put("name", t.name);
            j.put("intervalDays", t.intervalDays);
            j.put("updatedAt", t.updatedAt);
            j.put("baseTargetEpochDay", t.baseTargetEpochDay);
            JSONArray ca = new JSONArray();
            for (CycleLogic.Completion c : t.completions) {
                JSONObject cj = new JSONObject();
                cj.put("id", c.id);
                cj.put("dateEpochDay", c.dateEpochDay);
                cj.put("recordedAt", c.recordedAt);
                ca.put(cj);
            }
            j.put("completions", ca);
            ta.put(j);
        }
        root.put("tasks", ta);
        JSONObject tt = new JSONObject();
        for (String k : data.taskTombstones.keySet()) tt.put(k, data.taskTombstones.get(k));
        root.put("taskTombstones", tt);
        JSONObject ct = new JSONObject();
        for (String k : data.completionTombstones.keySet()) ct.put(k, data.completionTombstones.get(k));
        root.put("completionTombstones", ct);
        return root.toString();
    }

    public static CycleLogic.Data fromJson(String s) throws Exception {
        CycleLogic.Data data = new CycleLogic.Data();
        JSONObject root = new JSONObject(s);
        JSONArray ta = root.optJSONArray("tasks");
        if (ta != null) {
            for (int i = 0; i < ta.length(); i++) {
                JSONObject j = ta.getJSONObject(i);
                CycleLogic.TaskData t = new CycleLogic.TaskData();
                t.id = j.getString("id");
                t.name = j.optString("name", "");
                t.intervalDays = j.optInt("intervalDays", 14);
                t.updatedAt = j.optLong("updatedAt", 0);
                t.baseTargetEpochDay = j.optLong("baseTargetEpochDay", todayEpochDay());
                JSONArray ca = j.optJSONArray("completions");
                if (ca != null) {
                    for (int k = 0; k < ca.length(); k++) {
                        JSONObject cj = ca.getJSONObject(k);
                        CycleLogic.Completion c = new CycleLogic.Completion();
                        c.id = cj.getString("id");
                        c.dateEpochDay = cj.getLong("dateEpochDay");
                        c.recordedAt = cj.optLong("recordedAt", 0);
                        t.completions.add(c);
                    }
                }
                data.tasks.add(t);
            }
        }
        readTombstones(root.optJSONObject("taskTombstones"), data.taskTombstones);
        readTombstones(root.optJSONObject("completionTombstones"), data.completionTombstones);
        return data;
    }

    private static void readTombstones(JSONObject j, java.util.HashMap<String, Long> into) {
        if (j == null) return;
        Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            into.put(k, j.optLong(k, 0));
        }
    }
}
