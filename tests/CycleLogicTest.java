import jp.muse.cyclereminder.CycleLogic;

import java.util.ArrayList;

/** CycleLogic の JVM テスト。epoch day: 2026-12-05 を基準に組み立てる。 */
public class CycleLogicTest {
    static int passed = 0, failed = 0;

    static void check(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (ok) { passed++; System.out.println("PASS: " + name); }
        else { failed++; System.out.println("FAIL: " + name + " expected=" + expected + " actual=" + actual); }
    }

    static long day(int y, int m, int d) { return CycleLogic.daysFromCivil(y, m, d); }

    static CycleLogic.TaskData task(String name, int interval, long baseTarget) {
        CycleLogic.TaskData t = new CycleLogic.TaskData();
        t.id = "t-" + name;
        t.name = name;
        t.intervalDays = interval;
        t.baseTargetEpochDay = baseTarget;
        t.updatedAt = 1000;
        return t;
    }

    static CycleLogic.Completion comp(String id, long date, long recordedAt) {
        CycleLogic.Completion c = new CycleLogic.Completion();
        c.id = id; c.dateEpochDay = date; c.recordedAt = recordedAt;
        return c;
    }

    public static void main(String[] args) {
        long dec5 = day(2026, 12, 5);

        // civil conversion sanity
        check("civil roundtrip 2026-12-05", "2026,12,5",
            CycleLogic.civilFromDays(dec5)[0] + "," + CycleLogic.civilFromDays(dec5)[1] + "," + CycleLogic.civilFromDays(dec5)[2]);
        check("formatMonthDay", "12月5日", CycleLogic.formatMonthDay(dec5));

        // (a) 目標日に完了 → 次 = 完了日 + 間隔
        {
            CycleLogic.TaskData t = task("a", 14, dec5);
            t.completions.add(comp("c1", dec5, 1));
            check("(a) complete on target", dec5 + 14, CycleLogic.targetDay(t));
        }
        // (b) 7日遅れて完了 → 次 = 完了日 + 間隔 (目標日 + 間隔ではない)
        {
            CycleLogic.TaskData t = task("b", 14, dec5);
            long completedLate = dec5 + 7;
            t.completions.add(comp("c1", completedLate, 1));
            check("(b) complete 7d late", completedLate + 14, CycleLogic.targetDay(t));
        }
        // (c) さかのぼり完了 (昨日やった) → 次 = 昨日 + 間隔
        {
            CycleLogic.TaskData t = task("c", 14, dec5);
            long yesterday = dec5 - 1;
            t.completions.add(comp("c1", yesterday, 9999)); // recordedAt は今日でも完了日は昨日
            check("(c) backdated completion", yesterday + 14, CycleLogic.targetDay(t));
        }
        // (d) 最新の完了記録を削除 → 前の記録から再計算
        {
            CycleLogic.TaskData t = task("d", 14, dec5);
            CycleLogic.Completion old = comp("c-old", dec5 - 20, 1);
            CycleLogic.Completion latest = comp("c-new", dec5 - 1, 2);
            t.completions.add(old);
            t.completions.add(latest);
            check("(d) before delete", (dec5 - 1) + 14, CycleLogic.targetDay(t));
            t.completions.remove(latest);
            check("(d) after delete latest", (dec5 - 20) + 14, CycleLogic.targetDay(t));
            t.completions.remove(old);
            check("(d) after delete all -> baseTarget", dec5, CycleLogic.targetDay(t));
        }
        // (e) 相対ステータス
        check("(e) overdue 3d", "3日遅れ", CycleLogic.relativeStatus(dec5 - 3, dec5));
        check("(e) overdue 1d", "1日遅れ", CycleLogic.relativeStatus(dec5 - 1, dec5));
        check("(e) today", "今日", CycleLogic.relativeStatus(dec5, dec5));
        check("(e) tomorrow", "明日", CycleLogic.relativeStatus(dec5 + 1, dec5));
        check("(e) future 3d", "あと3日", CycleLogic.relativeStatus(dec5 + 3, dec5));
        check("(e) kind overdue", CycleLogic.STATUS_OVERDUE, CycleLogic.statusKind(dec5 - 1, dec5));
        check("(e) kind today", CycleLogic.STATUS_TODAY, CycleLogic.statusKind(dec5, dec5));
        check("(e) kind future", CycleLogic.STATUS_FUTURE, CycleLogic.statusKind(dec5 + 2, dec5));

        // (f) マージ: 別端末のさかのぼり記録が union で残り、tombstone 削除が伝播する
        {
            CycleLogic.Data local = new CycleLogic.Data();
            CycleLogic.TaskData lt = task("f", 14, dec5);
            lt.completions.add(comp("c-local", dec5 - 10, 100));
            local.tasks.add(lt);

            CycleLogic.Data remote = new CycleLogic.Data();
            CycleLogic.TaskData rt = task("f", 14, dec5);
            rt.completions.add(comp("c-remote", dec5 - 2, 200)); // 別端末でさかのぼり記録
            remote.tasks.add(rt);
            remote.completionTombstones.put("c-local", 300L);   // c-local は削除済み

            CycleLogic.Data merged = CycleLogic.merge(local, remote);
            check("(f) merged task count", 1, merged.tasks.size());
            CycleLogic.TaskData mt = merged.tasks.get(0);
            check("(f) merged completions survive remote only", 1, mt.completions.size());
            check("(f) merged target from remote record", (dec5 - 2) + 14, CycleLogic.targetDay(mt));

            // タスク削除の tombstone が新しい方に勝つ
            CycleLogic.Data remote2 = new CycleLogic.Data();
            remote2.taskTombstones.put("t-f", 5000L); // updatedAt(1000)・recordedAt(<=300) より新しい削除
            CycleLogic.Data merged2 = CycleLogic.merge(merged, remote2);
            check("(f) task tombstone deletes task", 0, merged2.tasks.size());
        }

        // (g) ソート: 目標日昇順
        {
            CycleLogic.Data d = new CycleLogic.Data();
            d.tasks.add(task("future", 14, dec5 + 5));
            d.tasks.add(task("overdue", 14, dec5 - 2));
            d.tasks.add(task("today", 14, dec5));
            ArrayList<CycleLogic.TaskData> s = CycleLogic.sortedByTarget(d);
            check("(g) sort order", "overdue,today,future",
                s.get(0).name + "," + s.get(1).name + "," + s.get(2).name);
        }

        // (h) 誤って完了 → 元に戻す と完全に元の状態に戻る (具体例)
        {
            long nov25 = day(2026, 11, 25);
            long dec9 = day(2026, 12, 9);
            CycleLogic.TaskData t = task("h", 14, nov25 + 14);
            t.completions.add(comp("c-nov25", nov25, 100));
            check("(h) initial target = Nov25+14", dec9, CycleLogic.targetDay(t));
            check("(h) initial last = Nov25", nov25, CycleLogic.lastCompletionDay(t));
            // 12月5日に誤って完了を押す
            CycleLogic.Completion mistake = comp("c-mistake", dec5, 200);
            t.completions.add(mistake);
            check("(h) after mistaken complete target = Dec5+14", day(2026, 12, 19), CycleLogic.targetDay(t));
            check("(h) after mistaken complete last = Dec5", dec5, CycleLogic.lastCompletionDay(t));
            // 元に戻す = その記録を取り消す (Undo / 履歴削除と同じ操作)
            t.completions.remove(mistake);
            check("(h) after undo target back to Dec9", dec9, CycleLogic.targetDay(t));
            check("(h) after undo last back to Nov25", nov25, CycleLogic.lastCompletionDay(t));
            check("(h) after undo status vs Dec5", "あと4日",
                CycleLogic.relativeStatus(CycleLogic.targetDay(t), dec5));
            check("(h) history visible records = 1", 1, t.completions.size());
        }

        // (i) 完了記録ゼロのタスクで誤って初回完了 → 取り消すと作成時の初期目標日に戻る
        {
            long createdDay = day(2026, 12, 1);   // 作成日
            long initialTarget = day(2026, 12, 3); // 作成時に決めた初期目標日
            CycleLogic.TaskData t = task("i", 14, initialTarget);
            check("(i) no completions target = initial", initialTarget, CycleLogic.targetDay(t));
            check("(i) no completions last = null", null, CycleLogic.lastCompletionDay(t));
            // 12月5日に誤って初回完了
            CycleLogic.Completion mistake = comp("c-first", dec5, 300);
            t.completions.add(mistake);
            check("(i) after mistaken complete target = Dec5+14", day(2026, 12, 19), CycleLogic.targetDay(t));
            // 取り消し: 目標日は「今日」で再計算されず、保持された初期目標日に戻る
            t.completions.remove(mistake);
            check("(i) after undo target back to initial (not today-based)", initialTarget, CycleLogic.targetDay(t));
            check("(i) after undo last = null", null, CycleLogic.lastCompletionDay(t));
            // 日付が進んでも初期目標日は変わらないこと
            check("(i) initial target stable regardless of today", initialTarget, CycleLogic.targetDay(t));
        }

        System.out.println("----");
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
