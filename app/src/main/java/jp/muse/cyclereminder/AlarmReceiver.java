package jp.muse.cyclereminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.ArrayList;

/**
 * 09:00: 期限当日・期限切れのタスクがあれば通知する (消してもタスクには影響しない)。
 * 00:05: 日付が変わったのでウィジェットを更新する。
 * どちらの場合も次回のアラームを張り直す。
 */
public class AlarmReceiver extends BroadcastReceiver {
    private static final String CHANNEL_ID = "due_tasks";
    private static final int NOTIF_ID = 3001;

    @Override public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (AlarmHelper.ACTION_NOTIFY.equals(action)) {
            postDueNotification(ctx);
        }
        TaskWidgetProvider.requestUpdate(ctx);
        AlarmHelper.scheduleAll(ctx);
    }

    static void postDueNotification(Context ctx) {
        CycleLogic.Data data = Store.load(ctx);
        long today = Store.todayEpochDay();
        ArrayList<String> dueNames = new ArrayList<>();
        for (CycleLogic.TaskData t : CycleLogic.sortedByTarget(data)) {
            long target = CycleLogic.targetDay(t);
            if (target <= today) {
                dueNames.add(t.name + "（" + CycleLogic.relativeStatus(target, today) + "）");
            }
        }
        if (dueNames.isEmpty()) return;

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "期限のお知らせ", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("目標日が来たタスクを 09:00 にお知らせします");
            nm.createNotificationChannel(ch);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dueNames.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(dueNames.get(i));
        }
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("周期リマインダー：期限のタスクが " + dueNames.size() + " 件あります")
            .setContentText(sb.toString())
            .setStyle(new Notification.BigTextStyle().bigText(sb.toString()))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build();
        try {
            nm.notify(NOTIF_ID, n);
        } catch (SecurityException ignored) {
            // 通知許可が無い場合は静かに諦める (ウィジェットが本命のリマインダー)
        }
    }
}
