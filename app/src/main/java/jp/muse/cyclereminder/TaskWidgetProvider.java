package jp.muse.cyclereminder;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.view.View;
import android.widget.RemoteViews;

import java.util.ArrayList;

/**
 * ホーム画面ウィジェット: 残っている全タスクを目標日順に
 * 「名前　目標日　相対ステータス」で表示する (前回日は出さない)。
 * 通知と違い、完了するまで残り続けるのが目的。
 * 行数はレイアウト固定の MAX_ROWS 行まで、それ以上はフッターに「他 N 件」。
 */
public class TaskWidgetProvider extends AppWidgetProvider {
    static final int MAX_ROWS = 8;
    private static final int[] ROW_IDS = {
        R.id.row1, R.id.row2, R.id.row3, R.id.row4,
        R.id.row5, R.id.row6, R.id.row7, R.id.row8
    };
    private static final int OVERDUE = Color.rgb(198, 40, 40);
    private static final int TODAY_C = Color.rgb(0, 105, 92);
    private static final int NORMAL = Color.rgb(33, 37, 41);

    static void requestUpdate(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, TaskWidgetProvider.class));
        if (ids.length == 0) return;
        Intent i = new Intent(ctx, TaskWidgetProvider.class);
        i.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        ctx.sendBroadcast(i);
    }

    @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        RemoteViews views = buildViews(ctx);
        for (int id : ids) mgr.updateAppWidget(id, views);
    }

    private RemoteViews buildViews(Context ctx) {
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_tasks);
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.widgetRoot, pi);

        CycleLogic.Data data = Store.load(ctx);
        long today = Store.todayEpochDay();
        ArrayList<CycleLogic.TaskData> sorted = CycleLogic.sortedByTarget(data);
        v.setTextViewText(R.id.widgetTitle,
            sorted.isEmpty() ? "周期リマインダー" : "周期リマインダー（" + sorted.size() + "件）");
        for (int i = 0; i < MAX_ROWS; i++) {
            if (i < sorted.size()) {
                CycleLogic.TaskData t = sorted.get(i);
                long target = CycleLogic.targetDay(t);
                v.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                v.setTextViewText(ROW_IDS[i],
                    t.name + "　" + CycleLogic.formatMonthDay(target)
                        + "　" + CycleLogic.relativeStatus(target, today));
                int kind = CycleLogic.statusKind(target, today);
                v.setTextColor(ROW_IDS[i],
                    kind == CycleLogic.STATUS_OVERDUE ? OVERDUE
                        : kind == CycleLogic.STATUS_TODAY ? TODAY_C : NORMAL);
            } else {
                v.setViewVisibility(ROW_IDS[i], View.GONE);
            }
        }
        if (sorted.isEmpty()) {
            v.setTextViewText(R.id.widgetFooter, "タスクがありません");
            v.setViewVisibility(R.id.widgetFooter, View.VISIBLE);
        } else if (sorted.size() > MAX_ROWS) {
            v.setTextViewText(R.id.widgetFooter, "他 " + (sorted.size() - MAX_ROWS) + " 件（タップで開く）");
            v.setViewVisibility(R.id.widgetFooter, View.VISIBLE);
        } else {
            v.setViewVisibility(R.id.widgetFooter, View.GONE);
        }
        return v;
    }
}
