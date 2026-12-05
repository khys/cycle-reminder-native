package jp.muse.cyclereminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** 09:00 通知アラームと日付切り替わり (00:05) アラームの登録。 */
public final class AlarmHelper {
    public static final String ACTION_NOTIFY = "jp.muse.cyclereminder.ACTION_NOTIFY";
    public static final String ACTION_ROLLOVER = "jp.muse.cyclereminder.ACTION_ROLLOVER";
    private static final int REQ_NOTIFY = 2001;
    private static final int REQ_ROLLOVER = 2002;

    private AlarmHelper() {}

    public static void scheduleAll(Context ctx) {
        schedule(ctx, ACTION_NOTIFY, REQ_NOTIFY, 9, 0);
        schedule(ctx, ACTION_ROLLOVER, REQ_ROLLOVER, 0, 5);
    }

    private static void schedule(Context ctx, String action, int req, int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        Intent i = new Intent(ctx, AlarmReceiver.class);
        i.setAction(action);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, req, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
            }
        } catch (SecurityException e) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
            } catch (Exception ignored) {}
        } catch (Exception ignored) {}
    }
}
