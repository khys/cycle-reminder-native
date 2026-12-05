package jp.muse.cyclereminder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;

/**
 * 周期リマインダーの純粋ロジック (Android 非依存、JVM テスト可能)。
 *
 * 日付はすべて epoch day (1970-01-01 = 0、端末ローカル日付) で扱い、
 * タイムゾーン起因のずれを避ける。
 *
 * 中核ルール: 次の目標日 = 前回完了日 + 間隔日数。
 * 遅れて完了しても次の間隔は圧縮されない (完了日が常に起点)。
 */
public final class CycleLogic {
    private CycleLogic() {}

    // ---------- model ----------
    public static class Completion {
        public String id;
        public long dateEpochDay;
        public long recordedAt; // 記録した時刻 (millis)。マージの競合解決に使う
    }

    public static class TaskData {
        public String id;
        public String name;
        public int intervalDays;
        public long updatedAt;          // name/interval の最終更新 (millis)
        public long baseTargetEpochDay; // 完了記録が無い場合の目標日
        public ArrayList<Completion> completions = new ArrayList<>();
    }

    public static class Data {
        public ArrayList<TaskData> tasks = new ArrayList<>();
        /** taskId -> 削除時刻 (millis) */
        public HashMap<String, Long> taskTombstones = new HashMap<>();
        /** completionId -> 削除時刻 (millis) */
        public HashMap<String, Long> completionTombstones = new HashMap<>();
    }

    // ---------- civil date conversion (Howard Hinnant's algorithms) ----------
    public static long daysFromCivil(int y, int m, int d) {
        int yy = (m <= 2) ? y - 1 : y;
        long era = Math.floorDiv(yy, 400);
        long yoe = yy - era * 400;                       // [0, 399]
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    /** returns {year, month, day} */
    public static int[] civilFromDays(long z) {
        long zz = z + 719468;
        long era = Math.floorDiv(zz, 146097);
        long doe = zz - era * 146097;                    // [0, 146096]
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp + (mp < 10 ? 3 : -9);
        if (m <= 2) y += 1;
        return new int[]{(int) y, (int) m, (int) d};
    }

    public static String formatMonthDay(long epochDay) {
        int[] ymd = civilFromDays(epochDay);
        return ymd[1] + "月" + ymd[2] + "日";
    }

    // ---------- core rules ----------
    /** 最新の完了日 (epoch day)。記録が無ければ null。 */
    public static Long lastCompletionDay(TaskData t) {
        Long best = null;
        for (Completion c : t.completions) {
            if (best == null || c.dateEpochDay > best) best = c.dateEpochDay;
        }
        return best;
    }

    /** 目標日 = 前回完了日 + 間隔。完了記録が無ければ baseTarget。 */
    public static long targetDay(TaskData t) {
        Long last = lastCompletionDay(t);
        return last != null ? last + t.intervalDays : t.baseTargetEpochDay;
    }

    public static final int STATUS_OVERDUE = -1, STATUS_TODAY = 0, STATUS_FUTURE = 1;

    public static int statusKind(long targetDay, long today) {
        if (targetDay < today) return STATUS_OVERDUE;
        if (targetDay == today) return STATUS_TODAY;
        return STATUS_FUTURE;
    }

    /** 相対ステータス: 「N日遅れ」「今日」「明日」「あとN日」 */
    public static String relativeStatus(long targetDay, long today) {
        long diff = targetDay - today;
        if (diff < 0) return (-diff) + "日遅れ";
        if (diff == 0) return "今日";
        if (diff == 1) return "明日";
        return "あと" + diff + "日";
    }

    /** 目標日の昇順に並べたコピーを返す。 */
    public static ArrayList<TaskData> sortedByTarget(Data data) {
        ArrayList<TaskData> copy = new ArrayList<>(data.tasks);
        Collections.sort(copy, new Comparator<TaskData>() {
            @Override public int compare(TaskData a, TaskData b) {
                long ta = targetDay(a), tb = targetDay(b);
                if (ta != tb) return ta < tb ? -1 : 1;
                return a.name.compareTo(b.name);
            }
        });
        return copy;
    }

    // ---------- merge (同期ファイルとのマージ) ----------
    /**
     * 2つの状態をマージする。
     * - タスク: UUID で union。name/interval/baseTarget は updatedAt が新しい方。
     * - 完了記録: 記録 UUID で union (別端末のさかのぼり記録も残る)。
     * - 削除: tombstone の削除時刻が、対象の最終更新/記録時刻以上なら削除が勝つ。
     * - tombstone 自体も union (時刻は新しい方)。
     */
    public static Data merge(Data a, Data b) {
        Data out = new Data();
        // tombstones union (newer wins)
        out.taskTombstones.putAll(a.taskTombstones);
        for (String k : b.taskTombstones.keySet()) {
            Long cur = out.taskTombstones.get(k);
            long v = b.taskTombstones.get(k);
            if (cur == null || v > cur) out.taskTombstones.put(k, v);
        }
        out.completionTombstones.putAll(a.completionTombstones);
        for (String k : b.completionTombstones.keySet()) {
            Long cur = out.completionTombstones.get(k);
            long v = b.completionTombstones.get(k);
            if (cur == null || v > cur) out.completionTombstones.put(k, v);
        }

        HashMap<String, TaskData> byId = new HashMap<>();
        for (TaskData t : a.tasks) byId.put(t.id, cloneTaskShell(t));
        for (TaskData t : b.tasks) {
            TaskData cur = byId.get(t.id);
            if (cur == null) {
                byId.put(t.id, cloneTaskShell(t));
            } else if (t.updatedAt > cur.updatedAt) {
                cur.name = t.name;
                cur.intervalDays = t.intervalDays;
                cur.baseTargetEpochDay = t.baseTargetEpochDay;
                cur.updatedAt = t.updatedAt;
            }
        }
        // completions union
        HashMap<String, HashMap<String, Completion>> compByTask = new HashMap<>();
        collectCompletions(compByTask, a);
        collectCompletions(compByTask, b);
        for (TaskData t : byId.values()) {
            HashMap<String, Completion> m = compByTask.get(t.id);
            if (m != null) t.completions.addAll(m.values());
        }

        // apply tombstones
        ArrayList<TaskData> kept = new ArrayList<>();
        for (TaskData t : byId.values()) {
            Long del = out.taskTombstones.get(t.id);
            if (del != null) {
                long lastTouch = t.updatedAt;
                for (Completion c : t.completions) lastTouch = Math.max(lastTouch, c.recordedAt);
                if (del >= lastTouch) continue; // 削除が勝つ
            }
            ArrayList<Completion> cs = new ArrayList<>();
            for (Completion c : t.completions) {
                Long cdel = out.completionTombstones.get(c.id);
                if (cdel != null && cdel >= c.recordedAt) continue;
                cs.add(c);
            }
            t.completions = cs;
            kept.add(t);
        }
        out.tasks = kept;
        return out;
    }

    private static void collectCompletions(HashMap<String, HashMap<String, Completion>> into, Data d) {
        for (TaskData t : d.tasks) {
            HashMap<String, Completion> m = into.get(t.id);
            if (m == null) { m = new HashMap<>(); into.put(t.id, m); }
            for (Completion c : t.completions) {
                if (!m.containsKey(c.id)) {
                    Completion cc = new Completion();
                    cc.id = c.id; cc.dateEpochDay = c.dateEpochDay; cc.recordedAt = c.recordedAt;
                    m.put(c.id, cc);
                }
            }
        }
    }

    private static TaskData cloneTaskShell(TaskData t) {
        TaskData c = new TaskData();
        c.id = t.id; c.name = t.name; c.intervalDays = t.intervalDays;
        c.updatedAt = t.updatedAt; c.baseTargetEpochDay = t.baseTargetEpochDay;
        return c;
    }

    /** 2つの状態が (順序を除き) 等しいか。同期ファイルの差分検出用。 */
    public static boolean equalsData(Data a, Data b) {
        if (a.tasks.size() != b.tasks.size()) return false;
        if (!a.taskTombstones.equals(b.taskTombstones)) return false;
        if (!a.completionTombstones.equals(b.completionTombstones)) return false;
        HashMap<String, TaskData> mb = new HashMap<>();
        for (TaskData t : b.tasks) mb.put(t.id, t);
        for (TaskData t : a.tasks) {
            TaskData o = mb.get(t.id);
            if (o == null) return false;
            if (!t.name.equals(o.name) || t.intervalDays != o.intervalDays
                || t.updatedAt != o.updatedAt || t.baseTargetEpochDay != o.baseTargetEpochDay) return false;
            HashSet<String> sa = new HashSet<>(), sb = new HashSet<>();
            for (Completion c : t.completions) sa.add(c.id + ":" + c.dateEpochDay + ":" + c.recordedAt);
            for (Completion c : o.completions) sb.add(c.id + ":" + c.dateEpochDay + ":" + c.recordedAt);
            if (!sa.equals(sb)) return false;
        }
        return true;
    }
}
